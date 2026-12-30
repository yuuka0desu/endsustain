package com.endsustain.assistant;

import com.endsustain.EndSustain;
import com.endsustain.item.ModItems;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 小蘸酱的食物压缩入口。存储跟随实际佩戴的饰品 ItemStack，不写玩家永久数据。
 */
public final class GuideFood {
    public static final int CAPACITY = 18;
    public static final int CANDIDATE_LIMIT = 256;
    public static final int MAX_BISCUIT_BYTES = 24 * 1024;
    public static final int MAX_STORAGE_BYTES = 48 * 1024;
    public static final int MAX_GUIDE_BYTES = 64 * 1024;

    static final String STORAGE_KEY = "endsustain:compressed_biscuits";

    private static volatile SolCarrotBridge solCarrot;

    private GuideFood() {
    }

    public static String compress(ServerPlayer player, Nearby nearby) {
        if (player == null || nearby == null) return "小蘸酱没有找到可用的食物来源。";
        ItemStack guide = GuideService.guide(player);
        if (!isGuide(guide)) return "请先在向导栏佩戴小蘸酱。";
        if (!storageValid(guide)) return "小蘸酱内部数据异常，为避免丢失饼干已停止压缩。";

        List<ItemStack> stored = readStored(guide);
        if (stored.size() >= CAPACITY) return "小蘸酱的饼干仓已满（18/18）。";

        List<ItemStack> samples;
        try {
            samples = nearby.items();
        } catch (RuntimeException exception) {
            EndSustain.LOGGER.warn("[小蘸酱] 读取附近食物样本失败", exception);
            return "小蘸酱没能读取附近的食物。";
        }
        if (samples == null || samples.isEmpty()) return "背包、附近存储和可拾取的掉落物中没有可压缩的食物。";

        Set<Item> recorded = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ItemStack biscuit : stored) {
            for (ItemStack food : CompressedBiscuitItem.foods(biscuit)) recorded.add(food.getItem());
        }

        Map<Item, ItemStack> selected = new LinkedHashMap<>();
        for (ItemStack sample : samples) {
            if (!eligible(sample) || recorded.contains(sample.getItem()) || selected.containsKey(sample.getItem())) continue;
            if (solCarrot().hasEaten(player, sample.getItem())) continue;
            ItemStack request = sample.copy();
            request.setCount(1);
            selected.put(request.getItem(), request);
        }
        if (selected.isEmpty()) return "附近没有未吃过且尚未收录的食物。";

        if (selected.size() > CANDIDATE_LIMIT) return "本次未吃食物超过256种，单块饼干无法安全收录，未进行提取。";
        List<ItemStack> wanted = List.copyOf(selected.values());
        ItemStack preview = CompressedBiscuitItem.create(wanted);
        if (preview.isEmpty()) return "这些食物的数据过大或无效，未进行提取。";

        List<ItemStack> next = new ArrayList<>(stored);
        next.add(preview);
        CompoundTag prepared = prepareStorage(guide, next);
        if (prepared == null) return "加入这块饼干会超过小蘸酱的NBT容量，未进行提取。";

        Nearby.Take taken;
        try {
            taken = nearby.takeExact(wanted);
        } catch (RuntimeException exception) {
            EndSustain.LOGGER.warn("[小蘸酱] 提取附近食物失败", exception);
            return "食物提取失败，没有消耗物品。";
        }
        if (taken == null) return "食物数量发生变化，没有消耗物品。";

        try (taken) {
            List<ItemStack> actual = taken.items();
            if (!matchesExtraction(wanted, actual)) return "实际提取结果不一致，食物已退回。";
            ItemStack biscuit = CompressedBiscuitItem.create(actual);
            if (biscuit.isEmpty()) return "实际食物数据过大或无效，食物已退回。";
            next.set(next.size() - 1, biscuit);
            prepared = prepareStorage(guide, next);
            if (prepared == null) return "实际食物会超过小蘸酱的NBT容量，食物已退回。";

            CompoundTag before = guide.hasTag() ? guide.getTag().copy() : null;
            guide.setTag(prepared.isEmpty() ? null : prepared);
            try {
                taken.commit();
            } catch (RuntimeException exception) {
                guide.setTag(before);
                EndSustain.LOGGER.warn("[小蘸酱] 提交食物压缩事务失败", exception);
                return "压缩提交失败，食物已退回。";
            }
            syncMenus(player);
            return "小蘸酱压好了1块饼干，收录" + actual.size() + "种食物。";
        } catch (RuntimeException exception) {
            EndSustain.LOGGER.warn("[小蘸酱] 食物提取事务异常", exception);
            return "食物提取事务异常，已尝试退还物品。";
        }
    }

    public static String withdraw(ServerPlayer player, int slot) {
        if (player == null) return "无法找到玩家。";
        ItemStack guide = GuideService.guide(player);
        if (!isGuide(guide)) return "请先在向导栏佩戴小蘸酱。";
        if (!storageValid(guide)) return "小蘸酱内部数据异常，暂时无法安全取出。";

        List<ItemStack> stored = readStored(guide);
        if (slot < 0 || slot >= stored.size()) return "该饼干格为空。";
        ItemStack biscuit = stored.remove(slot);
        CompoundTag prepared = prepareStorage(guide, stored);
        if (prepared == null) return "小蘸酱的内部数据异常，暂时无法取出。";

        guide.setTag(prepared.isEmpty() ? null : prepared);
        Nearby.give(player, biscuit.copy());
        syncMenus(player);
        return "已取出第" + (slot + 1) + "格小蘸酱压缩饼干。";
    }

    public static List<ItemStack> contents(ServerPlayer player) {
        if (player == null) return List.of();
        ItemStack guide = GuideService.guide(player);
        if (!isGuide(guide) || !storageValid(guide)) return List.of();
        List<ItemStack> result = readStored(guide);
        result.replaceAll(ItemStack::copy);
        return List.copyOf(result);
    }

    static boolean storageValid(ItemStack guide) {
        if (guide == null || guide.isEmpty()) return false;
        if (!guide.hasTag()) return true;
        if (CompressedBiscuitItem.nbtBytes(guide.save(new CompoundTag())) > MAX_GUIDE_BYTES) return false;
        CompoundTag root = guide.getTag();
        if (!root.contains(STORAGE_KEY)) return true;
        if (!root.contains(STORAGE_KEY, Tag.TAG_LIST)) return false;
        Tag storedTag = root.get(STORAGE_KEY);
        if (!(storedTag instanceof ListTag encoded)
                || (!encoded.isEmpty() && encoded.getElementType() != Tag.TAG_COMPOUND)
                || encoded.size() > CAPACITY) return false;
        for (int i = 0; i < encoded.size(); i++) {
            ItemStack biscuit;
            try {
                biscuit = ItemStack.of(encoded.getCompound(i));
            } catch (RuntimeException exception) {
                return false;
            }
            if (!(biscuit.getItem() instanceof CompressedBiscuitItem) || biscuit.getCount() != 1
                    || CompressedBiscuitItem.foods(biscuit).isEmpty()
                    || CompressedBiscuitItem.nbtBytes(biscuit.save(new CompoundTag())) > MAX_BISCUIT_BYTES) return false;
        }
        return true;
    }

    static List<ItemStack> readStored(ItemStack guide) {
        if (!storageValid(guide) || !guide.hasTag()) return new ArrayList<>();
        ListTag encoded = guide.getTag().getList(STORAGE_KEY, Tag.TAG_COMPOUND);
        List<ItemStack> result = new ArrayList<>(encoded.size());
        for (int i = 0; i < encoded.size() && result.size() < CAPACITY; i++) {
            ItemStack stack;
            try {
                stack = ItemStack.of(encoded.getCompound(i));
            } catch (RuntimeException ignored) {
                continue;
            }
            if (!(stack.getItem() instanceof CompressedBiscuitItem)
                    || stack.getCount() != 1
                    || CompressedBiscuitItem.foods(stack).isEmpty()
                    || CompressedBiscuitItem.nbtBytes(stack.save(new CompoundTag())) > MAX_BISCUIT_BYTES) continue;
            result.add(stack);
        }
        return result;
    }

    static CompoundTag prepareStorage(ItemStack guide, List<ItemStack> biscuits) {
        if (guide == null || guide.isEmpty() || biscuits == null || biscuits.size() > CAPACITY) return null;
        ListTag encoded = new ListTag();
        for (ItemStack biscuit : biscuits) {
            if (biscuit == null || biscuit.isEmpty() || !(biscuit.getItem() instanceof CompressedBiscuitItem)
                    || biscuit.getCount() != 1 || CompressedBiscuitItem.foods(biscuit).isEmpty()) return null;
            CompoundTag saved = biscuit.save(new CompoundTag());
            if (CompressedBiscuitItem.nbtBytes(saved) > MAX_BISCUIT_BYTES) return null;
            encoded.add(saved);
        }

        CompoundTag storageProbe = new CompoundTag();
        storageProbe.put(STORAGE_KEY, encoded.copy());
        if (CompressedBiscuitItem.nbtBytes(storageProbe) > MAX_STORAGE_BYTES) return null;

        CompoundTag root = guide.hasTag() ? guide.getTag().copy() : new CompoundTag();
        if (encoded.isEmpty()) root.remove(STORAGE_KEY);
        else root.put(STORAGE_KEY, encoded);

        ItemStack probe = guide.copy();
        probe.setTag(root.isEmpty() ? null : root.copy());
        if (CompressedBiscuitItem.nbtBytes(probe.save(new CompoundTag())) > MAX_GUIDE_BYTES) return null;
        return root;
    }

    private static boolean matchesExtraction(List<ItemStack> wanted, List<ItemStack> actual) {
        if (actual == null || actual.size() != wanted.size()) return false;
        Set<Item> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < wanted.size(); i++) {
            ItemStack expected = wanted.get(i);
            ItemStack received = actual.get(i);
            if (received == null || received.isEmpty() || received.getCount() != 1
                    || !eligible(received) || !seen.add(received.getItem())
                    || !ItemStack.isSameItemSameTags(expected, received)) return false;
        }
        return true;
    }

    private static boolean eligible(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.isEdible()
                && !(stack.getItem() instanceof CompressedBiscuitItem);
    }

    private static boolean isGuide(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.is(ModItems.SMALL_ZHANJIANG.get());
    }

    static void syncEaten(ServerPlayer player) {
        solCarrot().sync(player);
    }

    static Boolean solCarrotHasEaten(ServerPlayer player, Item item) {
        return solCarrot().hasEatenStrict(player, item);
    }

    static void reconcileSolCarrotFood(ServerPlayer player, Item item, Boolean recordedBeforeFinish) {
        if (player == null) return;
        solCarrot().reconcileFood(player, item, recordedBeforeFinish);
    }

    static boolean solCarrotBridgeAvailable() {
        return solCarrot().canReconcileFood();
    }

    interface SolCarrotFoodAccess {
        Boolean hasEaten(Item item);
        void addFoodAndUpdateHealth(Item item);
    }

    static boolean reconcileSolCarrotFood(Boolean recordedBeforeFinish, boolean playerAlive,
                                           boolean playerDeadOrDying, boolean limitToSurvival,
                                           boolean creative, Item item, SolCarrotFoodAccess access) {
        if (!Boolean.FALSE.equals(recordedBeforeFinish) || !playerAlive || playerDeadOrDying
                || (limitToSurvival && creative) || access == null
                || !Boolean.FALSE.equals(access.hasEaten(item))) return false;
        access.addFoodAndUpdateHealth(item);
        return true;
    }

    private static SolCarrotBridge solCarrot() {
        SolCarrotBridge bridge = solCarrot;
        if (bridge != null) return bridge;
        synchronized (GuideFood.class) {
            if (solCarrot == null) solCarrot = SolCarrotBridge.create();
            return solCarrot;
        }
    }

    private static void syncMenus(ServerPlayer player) {
        try {
            player.inventoryMenu.broadcastChanges();
            if (player.containerMenu != player.inventoryMenu) player.containerMenu.broadcastChanges();
        } catch (RuntimeException exception) {
            EndSustain.LOGGER.debug("[小蘸酱] 容器同步延后到下一游戏刻", exception);
        }
    }

    private record SolCarrotBridge(Method getCapability, Method hasEaten, Method syncFoodList,
                                   Method limitProgressionToSurvival, Method addFood,
                                   Method updateFoodHPModifier) {
        static SolCarrotBridge create() {
            ClassLoader loader = GuideFood.class.getClassLoader();
            try {
                Class<?> api = Class.forName("com.cazsius.solcarrot.api.SOLCarrotAPI", false, loader);
                Class<?> capability = Class.forName("com.cazsius.solcarrot.api.FoodCapability", false, loader);
                Method getCapability = api.getMethod("getFoodCapability", Player.class);
                Method hasEaten = capability.getMethod("hasEaten", Item.class);
                Method syncFoodList = api.getMethod("syncFoodList", Player.class);
                Method limitProgressionToSurvival = optionalMethod(
                        "com.cazsius.solcarrot.SOLCarrotConfig", loader, "limitProgressionToSurvival");
                Method addFood = optionalMethod(
                        "com.cazsius.solcarrot.tracking.FoodList", loader, "addFood", Item.class);
                Method updateFoodHPModifier = optionalMethod(
                        "com.cazsius.solcarrot.tracking.MaxHealthHandler", loader,
                        "updateFoodHPModifier", Player.class);
                return new SolCarrotBridge(getCapability, hasEaten, syncFoodList,
                        limitProgressionToSurvival, addFood, updateFoodHPModifier);
            } catch (ReflectiveOperationException | LinkageError ignored) {
                return new SolCarrotBridge(null, null, null, null, null, null);
            }
        }

        private static Method optionalMethod(String className, ClassLoader loader, String methodName,
                                             Class<?>... parameterTypes) {
            try {
                return Class.forName(className, false, loader).getMethod(methodName, parameterTypes);
            } catch (ReflectiveOperationException | LinkageError ignored) {
                return null;
            }
        }

        boolean canReconcileFood() {
            return getCapability != null && hasEaten != null && syncFoodList != null
                    && limitProgressionToSurvival != null && addFood != null && updateFoodHPModifier != null;
        }

        Boolean hasEatenStrict(ServerPlayer player, Item item) {
            if (getCapability == null || hasEaten == null) return null;
            try {
                Object capability = getCapability.invoke(null, player);
                return capability == null ? null : Boolean.TRUE.equals(hasEaten.invoke(capability, item));
            } catch (ReflectiveOperationException | LinkageError exception) {
                EndSustain.LOGGER.debug("[小蘸酱] solcarrot 能力查询不可用", exception);
                return null;
            }
        }

        boolean hasEaten(ServerPlayer player, Item item) {
            Boolean tracked = hasEatenStrict(player, item);
            if (tracked != null) return tracked;
            return player.getStats().getValue(Stats.ITEM_USED.get(item)) > 0;
        }

        void reconcileFood(ServerPlayer player, Item item, Boolean recordedBeforeFinish) {
            if (!canReconcileFood() || !Boolean.FALSE.equals(recordedBeforeFinish)
                    || !player.isAlive() || player.isDeadOrDying()) return;
            try {
                boolean survivalOnly = Boolean.TRUE.equals(limitProgressionToSurvival.invoke(null));
                Object capability = getCapability.invoke(null, player);
                if (capability == null) return;
                GuideFood.reconcileSolCarrotFood(recordedBeforeFinish, true, false,
                        survivalOnly, player.isCreative(), item, new SolCarrotFoodAccess() {
                            @Override
                            public Boolean hasEaten(Item candidate) {
                                try {
                                    return Boolean.TRUE.equals(SolCarrotBridge.this.hasEaten.invoke(capability, candidate));
                                } catch (ReflectiveOperationException exception) {
                                    throw new IllegalStateException(exception);
                                }
                            }

                            @Override
                            public void addFoodAndUpdateHealth(Item candidate) {
                                try {
                                    SolCarrotBridge.this.addFood.invoke(capability, candidate);
                                    SolCarrotBridge.this.updateFoodHPModifier.invoke(null, player);
                                } catch (ReflectiveOperationException exception) {
                                    throw new IllegalStateException(exception);
                                }
                            }
                        });
            } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
                EndSustain.LOGGER.debug("[小蘸酱] solcarrot 漏记补偿不可用", exception);
            }
        }

        void sync(ServerPlayer player) {
            if (syncFoodList == null) return;
            try {
                syncFoodList.invoke(null, player);
            } catch (ReflectiveOperationException | LinkageError exception) {
                EndSustain.LOGGER.debug("[小蘸酱] solcarrot 食物记录同步不可用", exception);
            }
        }
    }
}
