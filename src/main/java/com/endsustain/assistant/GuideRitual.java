package com.endsustain.assistant;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Optional, server-side bridge from the guide helper to Goety's real dark-altar ritual. */
@Mod.EventBusSubscriber(modid = "endsustain", bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class GuideRitual {
    private static final String GOETY = "com.Polarice3.Goety.";
    private static final String ALTAR = GOETY + "common.blocks.entities.DarkAltarBlockEntity";
    private static final String PEDESTAL = GOETY + "common.blocks.entities.PedestalBlockEntity";
    private static final String CAGE = GOETY + "common.blocks.entities.CursedCageBlockEntity";
    private static final String RECIPE = GOETY + "common.crafting.RitualRecipe";
    private static final String RITUALS = GOETY + "common.ritual.RitualRequirements";
    private static final String RECIPE_SERIALIZERS = GOETY + "common.crafting.ModRecipeSerializer";
    private static final String GOETY_RESEARCH = GOETY + "common.research.ResearchList";
    private static final String GOETY_HELPERS = GOETY + "utils.SEHelper";
    private static final ResourceLocation DARK_ALTARS = new ResourceLocation("goety", "dark_altars");
    private static final ResourceLocation CURSED_CAGE = new ResourceLocation("goety", "cursed_cage");

    private static final Map<GlobalPos, Pending> PENDING = new HashMap<>();
    private static final Set<UUID> BUSY = new HashSet<>();

    private GuideRitual() {}

    private record Candidate(Object recipe, ItemStack result, Ingredient activation,
                             List<Ingredient> ingredients, String craftType, int soulCost,
                             int duration, String id) {}

    /** A position/UUID-only record: it does not keep players, chunks, or block entities loaded. */
    private record Pending(UUID player, ItemStack expected, String recipeId) {
        private Pending {
            expected = expected.copy();
        }
    }

    /** True while this player's Goety ritual is being started or its result is pending. */
    public static synchronized boolean busy(ServerPlayer player) {
        UUID id = player.getUUID();
        if (BUSY.contains(id)) return true;
        return PENDING.values().stream().anyMatch(pending -> pending.player().equals(id));
    }

    /**
     * Starts a matching Goety craft ritual using real nearby-store debits, the real altar,
     * its soul cage, and real Goety pedestals. A null return means no Goety craft recipe
     * produces the requested stack.
     */
    public static String start(ServerPlayer player, ItemStack wanted, Nearby stores) {
        return stores == null ? null : select(player, wanted, new GuideWork(stores, false, null));
    }

    static String select(ServerPlayer player, ItemStack wanted, GuideWork stores) {
        if (player == null || wanted == null || wanted.isEmpty() || stores == null || player.level().isClientSide) {
            return null;
        }
        if (!ModList.get().isLoaded("goety") || !classAvailable(RECIPE)) return null;
        if (busy(player)) return "你已有一场 Goety 仪式正在进行或等待领取。";
        if (!guideEquipped(player)) return "请先装备小蘸酱，再委托 Goety 仪式。";

        ServerLevel level = player.serverLevel();
        List<Candidate> candidates;
        try {
            candidates = findCandidates(level, wanted);
        } catch (Throwable error) {
            log("读取 Goety 仪式配方失败", error);
            return "暂时无法读取 Goety 仪式配方，请稍后重试。";
        }
        if (candidates.isEmpty()) return null;

        String lastFailure = "附近没有满足条件的 Goety 暗黑祭坛、结构、灵魂或台座。";
        for (BlockEntity blockEntity : stores.blocks()) {
            if (blockEntity == null || blockEntity.isRemoved() || blockEntity.getLevel() != level
                    || !isInstance(blockEntity, ALTAR)) continue;
            BlockPos altarPos = blockEntity.getBlockPos();
            if (!Nearby.allowed(player, altarPos) || !level.hasChunkAt(altarPos)
                    || !level.getBlockState(altarPos).is(BlockTags.create(DARK_ALTARS))) {
                continue;
            }
            try {
                if (call(blockEntity, "getCurrentRitualRecipe") != null) {
                    lastFailure = "这个 Goety 暗黑祭坛正在进行另一场仪式。";
                    continue;
                }
                Object altarHandler = itemHandler(blockEntity);
                if (altarHandler == null || slots(altarHandler) < 1 || !stackInSlot(altarHandler, 0).isEmpty()) {
                    lastFailure = "Goety 暗黑祭坛的物品槽必须为空。";
                    continue;
                }
                BlockPos cagePos = altarPos.below();
                Block cursedCageBlock = ForgeRegistries.BLOCKS.getValue(CURSED_CAGE);
                if (cursedCageBlock == null || !Nearby.allowed(player, cagePos) || !level.hasChunkAt(cagePos)
                        || !level.getBlockState(cagePos).is(cursedCageBlock)) {
                    lastFailure = "暗黑祭坛下方需要一个可交互的 Goety 诅咒笼。";
                    continue;
                }
                BlockEntity cage = level.getBlockEntity(cagePos);
                if (!isInstance(cage, CAGE)) {
                    lastFailure = "没有找到暗黑祭坛下方的 Goety 诅咒笼。";
                    continue;
                }
                ItemStack cageItem = (ItemStack) call(cage, "getItem");
                int souls = ((Number) call(cage, "getSouls")).intValue();
                if (cageItem.isEmpty() || souls <= 0) {
                    lastFailure = "Goety 诅咒笼必须装有灵魂容器并存有灵魂。";
                    continue;
                }

                List<Candidate> usable = candidates.stream()
                        .sorted(Comparator.comparing(Candidate::id))
                        .toList();
                for (Candidate candidate : usable) {
                    String validation = validateCandidate(player, level, blockEntity, altarPos, cage,
                            souls, candidate);
                    if (validation != null) {
                        lastFailure = validation;
                        continue;
                    }
                    Object ritual = call(candidate.recipe(), "getRitual");
                    @SuppressWarnings("unchecked")
                    List<BlockEntity> pedestals = (List<BlockEntity>) call(ritual, "getPedestals", level, altarPos);
                    if (pedestals == null) {
                        lastFailure = "无法读取 Goety 仪式台座。";
                        continue;
                    }
                    List<BlockEntity> writablePedestals = new ArrayList<>();
                    boolean safePedestals = true;
                    for (BlockEntity pedestal : pedestals) {
                        BlockPos pedestalPos = pedestal.getBlockPos();
                        if (pedestal.isRemoved() || !Nearby.allowed(player, pedestalPos)
                                || !level.hasChunkAt(pedestalPos) || level.getBlockEntity(pedestalPos) != pedestal) {
                            safePedestals = false;
                            break;
                        }
                        Object handler = itemHandler(pedestal);
                        if (handler == null || slots(handler) < 1) {
                            safePedestals = false;
                            break;
                        }
                        // Keep Goety's exact pedestal matching deterministic: no pre-existing
                        // matching or unrelated stack can be silently consumed by its ritual.
                        for (int slot = 0; slot < slots(handler); slot++) {
                            if (!stackInSlot(handler, slot).isEmpty()) {
                                safePedestals = false;
                                break;
                            }
                        }
                        if (!safePedestals) break;
                        writablePedestals.add(pedestal);
                    }
                    if (!safePedestals || writablePedestals.size() < candidate.ingredients().size()) {
                        lastFailure = "Goety 仪式需要足够且为空、可访问的台座；请清空仪式范围内的台座。";
                        continue;
                    }

                    List<Ingredient> needs = new ArrayList<>(candidate.ingredients().size() + 1);
                    needs.add(candidate.activation());
                    needs.addAll(candidate.ingredients());
                    var preview = stores.match(needs);
                    long cost = Math.max(1L, (long) candidate.soulCost() * candidate.duration());
                    if (preview == null || !stores.select(blockEntity, "暗黑祭坛 · 灵魂 " + cost,
                            candidate.id(), preview, candidate.result())) {
                        lastFailure = "可用来源缺少该 Goety 配方的启动物品或台座材料。";
                        continue;
                    }
                    // Native validity depends on real staged pedestals and runs only on a confirmed order.
                    if (stores.preview()) return "Goety 暗黑祭坛";
                    Nearby.Take take = stores.take();
                    if (take == null) {
                        lastFailure = "可用来源缺少该 Goety 配方的启动物品或台座材料。";
                        continue;
                    }
                    boolean committed = false;
                    List<BlockEntity> staged = new ArrayList<>();
                    ItemStack originalMainHand = player.getMainHandItem();
                    // Resolve whether Goety accepted the ritual before closing the debit on exceptions.
                    try {
                        List<ItemStack> actual = take.items();
                        boolean exactDebits = actual.size() == needs.size() && !actual.isEmpty()
                                && actual.get(0) != null && actual.get(0).getCount() == 1
                                && candidate.activation().test(actual.get(0));
                        for (int i = 0; exactDebits && i < candidate.ingredients().size(); i++) {
                            ItemStack supplied = actual.get(i + 1);
                            exactDebits = supplied != null && supplied.getCount() == 1
                                    && candidate.ingredients().get(i).test(supplied);
                        }
                        if (!exactDebits) {
                            lastFailure = "附近储存返回的 Goety 材料与原生配方不符，已退回。";
                            continue;
                        }
                        boolean insertedAll = true;
                        for (int i = 0; i < candidate.ingredients().size(); i++) {
                            BlockEntity pedestal = writablePedestals.get(i);
                            Object handler = itemHandler(pedestal);
                            ItemStack supplied = actual.get(i + 1).copyWithCount(1);
                            ItemStack simulatedRemainder = insert(handler, 0, supplied.copy(), true);
                            if (!simulatedRemainder.isEmpty()) {
                                insertedAll = false;
                                break;
                            }
                            // Track before the real insert in case a modded handler throws
                            // after mutating its slot.
                            staged.add(pedestal);
                            ItemStack remainder = insert(handler, 0, supplied.copy(), false);
                            if (!remainder.isEmpty() || !ItemStack.isSameItemSameTags(stackInSlot(handler, 0), supplied)) {
                                insertedAll = false;
                                break;
                            }
                            pedestal.setChanged();
                        }
                        if (!insertedAll) {
                            clearStaged(staged);
                            lastFailure = "Goety 台座无法安全接收材料，材料已退回。";
                            continue;
                        }

                        ItemStack activationStack = actual.get(0).copyWithCount(1);
                        ItemStack simulatedActivationRemainder = insert(altarHandler, 0, activationStack.copy(), true);
                        if (!simulatedActivationRemainder.isEmpty()) {
                            clearStaged(staged);
                            lastFailure = "Goety 暗黑祭坛无法接收启动物品，材料已退回。";
                            continue;
                        }
                        Object ritualRecipe = candidate.recipe();
                        if (!activationMatchesFirst(level, altarPos, player, activationStack, ritualRecipe)) {
                            clearStaged(staged);
                            lastFailure = "多个 Goety 配方共用该启动物品；请先用 Goety 原生方式选择配方。";
                            continue;
                        }
                        if (!nativeValidity(player, level, blockEntity, altarPos, candidate, activationStack)) {
                            clearStaged(staged);
                            lastFailure = "Goety 原生仪式检查未通过：请核对配方材料、结构、研究和召唤限制。";
                            continue;
                        }

                        GlobalPos key = GlobalPos.of(level.dimension(), altarPos);
                        synchronized (GuideRitual.class) {
                            if (BUSY.contains(player.getUUID()) || PENDING.containsKey(key)) {
                                clearStaged(staged);
                                lastFailure = "小蘸酱正在处理另一场 Goety 仪式。";
                                continue;
                            }
                            BUSY.add(player.getUUID());
                            PENDING.put(key, new Pending(player.getUUID(), candidate.result(), candidate.id()));
                        }

                        boolean started = false;
                        try {
                            player.setItemInHand(InteractionHand.MAIN_HAND, activationStack.copy());
                            Object activated = call(blockEntity, "activate", level, altarPos, player,
                                    InteractionHand.MAIN_HAND, Direction.UP);
                            started = call(blockEntity, "getCurrentRitualRecipe") == ritualRecipe;
                            if (started && !Boolean.TRUE.equals(activated)) {
                                log("Goety activate 返回 false，但原生祭坛已进入仪式状态", new IllegalStateException());
                            }
                        } catch (Throwable activationError) {
                            // If Goety threw after installing the recipe, treat it as started;
                            // refunding in that state would duplicate the real altar inputs.
                            started = call(blockEntity, "getCurrentRitualRecipe") == ritualRecipe;
                            if (!started) {
                                if (activationError instanceof RuntimeException runtime) throw runtime;
                                if (activationError instanceof Error fatal) throw fatal;
                                throw new IllegalStateException(activationError);
                            }
                            log("Goety 启动回调抛错但原生仪式已生效", activationError);
                        } finally {
                            // Goety consumes the temporary activation stack. Restore the exact
                            // caller inventory slot; the debited copy is now in the real altar.
                            player.setItemInHand(InteractionHand.MAIN_HAND, originalMainHand);
                        }
                        if (!started) {
                            synchronized (GuideRitual.class) {
                                PENDING.remove(key);
                                BUSY.remove(player.getUUID());
                            }
                            clearStaged(staged);
                            lastFailure = "Goety 未能启动该原生仪式；附近材料已退回。";
                            continue;
                        }
                        take.commit();
                        committed = true;
                        return "已向 Goety 暗黑祭坛提交真实仪式：" + candidate.result().getHoverName().getString()
                                + "。完成后小蘸酱会取回祭坛实际产物。";
                    } catch (Throwable error) {
                        boolean ritualStarted = false;
                        try {
                            ritualStarted = call(blockEntity, "getCurrentRitualRecipe") == candidate.recipe();
                        } catch (Throwable ignored) {
                            // Preserve normal rollback if the altar can no longer be inspected.
                        }
                        if (ritualStarted) {
                            // The native altar owns the activation stack and staged ingredients;
                            // never refund them after Goety has accepted the ritual.
                            take.commit();
                            committed = true;
                            log("Goety 仪式已开始，后续回调失败", error);
                            return "已向 Goety 暗黑祭坛提交真实仪式：" + candidate.result().getHoverName().getString()
                                    + "。完成后小蘸酱会取回祭坛实际产物。";
                        }
                        if (!committed) clearStaged(staged);
                        synchronized (GuideRitual.class) {
                            GlobalPos key = GlobalPos.of(level.dimension(), altarPos);
                            if (PENDING.containsKey(key) && PENDING.get(key).player().equals(player.getUUID())) {
                                PENDING.remove(key);
                                BUSY.remove(player.getUUID());
                            }
                        }
                        log("启动 Goety 原生仪式失败", error);
                        lastFailure = "Goety 仪式启动失败，未生成物品；请检查祭坛并重试。";
                    } finally {
                        take.close();
                    }
                }
            } catch (Throwable error) {
                log("检查 Goety 暗黑祭坛失败", error);
                lastFailure = "读取 Goety 暗黑祭坛失败，请确认祭坛和台座仍已加载。";
            }
        }
        return lastFailure;
    }

    private static List<Candidate> findCandidates(ServerLevel level, ItemStack wanted) throws Exception {
        Class<?> serializerClass = Class.forName(RECIPE_SERIALIZERS);
        Object registryObject = staticField(serializerClass, "RITUAL_TYPE");
        Object recipeTypeObject = call(registryObject, "get");
        if (!(recipeTypeObject instanceof RecipeType<?> recipeType)) return List.of();
        var recipes = level.getRecipeManager().getRecipes().stream().filter(r -> r.getType() == recipeType).toList();
        List<Candidate> found = new ArrayList<>();
        for (Object recipe : recipes) {
            if (!isInstance(recipe, RECIPE)) continue;
            Object ritualType = call(recipe, "getRitualType");
            if (ritualType == null || !"goety:craft".equals(ritualType.toString())) continue;
            Object ritual = call(recipe, "getRitual");
            if (!isInstance(ritual, GOETY + "common.ritual.CraftItemRitual")
                    || Boolean.TRUE.equals(call(recipe, "requiresSacrifice"))) continue;
            ItemStack result = recipeResult(recipe);
            if (result.isEmpty() || result.getCount() < wanted.getCount()
                    || !ItemStack.isSameItemSameTags(result, wanted)) continue;
            Object activationObject = call(recipe, "getActivationItem");
            if (!(activationObject instanceof Ingredient activation)) continue;
            Object ingredientsObject = call(recipe, new String[]{"getIngredients", "m_7527_"});
            if (!(ingredientsObject instanceof List<?> list)) continue;
            List<Ingredient> ingredients = new ArrayList<>(list.size());
            boolean valid = true;
            for (Object ingredient : list) {
                if (!(ingredient instanceof Ingredient value) || value.isEmpty()) {
                    valid = false;
                    break;
                }
                ingredients.add(value);
            }
            if (!valid) continue;
            String craftType = String.valueOf(call(recipe, "getCraftType"));
            int soulCost = ((Number) call(recipe, "getSoulCost")).intValue();
            int duration = ((Number) call(recipe, "getDuration")).intValue();
            String id = String.valueOf(call(recipe, new String[]{"getId", "m_6423_"}));
            found.add(new Candidate(recipe, result, activation, List.copyOf(ingredients), craftType,
                    soulCost, duration, id));
        }
        return found;
    }

    private static String validateCandidate(ServerPlayer player, ServerLevel level, BlockEntity altar,
                                             BlockPos altarPos, BlockEntity cage, int souls,
                                             Candidate candidate) throws Exception {
        if (candidate.duration() <= 0 || candidate.soulCost() < 0) {
            return "该 Goety 仪式没有有限的正时长，自动合成不会代为启动。";
        }
        long totalSoulCost = Math.max(1L, (long) candidate.soulCost() * candidate.duration());
        if (souls < totalSoulCost) return "Goety 诅咒笼灵魂不足：该配方完成至少需要 " + totalSoulCost + " 点。";
        Object rangeValue = staticField(Class.forName(GOETY + "common.ritual.Ritual"), "PEDESTAL_RANGE");
        int range = ((Number) rangeValue).intValue();
        int minChunkX = (altarPos.getX() - range) >> 4;
        int maxChunkX = (altarPos.getX() + range) >> 4;
        int minChunkZ = (altarPos.getZ() - range) >> 4;
        int maxChunkZ = (altarPos.getZ() + range) >> 4;
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                if (level.getChunkSource().getChunkNow(chunkX, chunkZ) == null) {
                    return "Goety 仪式范围内有未加载区块，请先加载完整结构和台座。";
                }
            }
        }
        Class<?> requirements = Class.forName(RITUALS);
        Object validStructure = callStatic(requirements, "getProperStructure", candidate.craftType(),
                player, altar, altarPos, level);
        if (!Boolean.TRUE.equals(validStructure)) return "Goety 的“" + candidate.craftType() + "”仪式结构不完整。";
        Object cageSouls = call(cage, "getSouls");
        if (((Number) cageSouls).intValue() < totalSoulCost) return "Goety 诅咒笼灵魂不足。";
        return null;
    }

    private static boolean nativeValidity(ServerPlayer player, ServerLevel level, BlockEntity altar,
                                          BlockPos altarPos, Candidate candidate,
                                          ItemStack activationStack) throws Exception {
        Object ritual = call(candidate.recipe(), "getRitual");
        Object valid = call(ritual, "isValid", level, altarPos, altar, player, activationStack,
                candidate.ingredients());
        if (!Boolean.TRUE.equals(valid)) return false;
        // Goety's activate() also gates research. Keep the native policy when the
        // optional research API is present; absent research IDs are valid in Goety.
        String research = String.valueOf(call(candidate.recipe(), "getResearch"));
        if (research.equals("null") || research.isBlank()) return true;
        Class<?> researchList = Class.forName(GOETY_RESEARCH);
        Object researchObject = callStatic(researchList, "getResearch", research);
        if (researchObject == null) return true;
        Object hasResearch = callStatic(Class.forName(GOETY_HELPERS), "hasResearch", player, researchObject);
        return Boolean.TRUE.equals(hasResearch);
    }

    private static boolean activationMatchesFirst(ServerLevel level, BlockPos altarPos, ServerPlayer player,
                                                  ItemStack activation, Object expectedRecipe) throws Exception {
        Class<?> serializerClass = Class.forName(RECIPE_SERIALIZERS);
        Object recipeType = call(staticField(serializerClass, "RITUAL_TYPE"), "get");
        if (!(recipeType instanceof RecipeType<?> type)) return false;
        for (var recipe : level.getRecipeManager().getRecipes()) {
            if (recipe.getType() != type) continue;
            if (!isInstance(recipe, RECIPE)) continue;
            if (Boolean.TRUE.equals(call(recipe, "matches", level, altarPos, player, activation))) {
                return recipe == expectedRecipe;
            }
        }
        return false;
    }

    private static ItemStack recipeResult(Object recipe) throws Exception {
        Class<?> parent = Class.forName(GOETY + "common.crafting.ModShapelessRecipe");
        Object result = field(parent, recipe, "result");
        return result instanceof ItemStack stack ? stack.copy() : ItemStack.EMPTY;
    }

    private static Object itemHandler(BlockEntity blockEntity) throws Exception {
        Object lazy = field(blockEntity.getClass(), blockEntity, "itemStackHandler");
        if (lazy == null) return null;
        return call(lazy, "orElse", new Object[]{null});
    }

    private static int slots(Object handler) throws Exception {
        return ((Number) call(handler, "getSlots")).intValue();
    }

    private static ItemStack stackInSlot(Object handler, int slot) throws Exception {
        Object stack = call(handler, "getStackInSlot", slot);
        return stack instanceof ItemStack item ? item : ItemStack.EMPTY;
    }

    private static ItemStack insert(Object handler, int slot, ItemStack stack, boolean simulate) throws Exception {
        Object remainder = call(handler, "insertItem", slot, stack, simulate);
        return remainder instanceof ItemStack item ? item : stack;
    }

    private static void clearStaged(List<BlockEntity> staged) {
        for (int i = staged.size() - 1; i >= 0; i--) {
            BlockEntity pedestal = staged.get(i);
            try {
                Object handler = itemHandler(pedestal);
                if (handler != null && slots(handler) > 0) call(handler, "extractItem", 0, 1, false);
                pedestal.setChanged();
            } catch (Throwable error) {
                log("无法清理未提交的 Goety 台座投料", error);
            }
        }
        staged.clear();
    }

    private static boolean guideEquipped(ServerPlayer player) {
        try {
            Class<?> service = Class.forName("com.endsustain.assistant.GuideService");
            Object result = callStatic(service, "equipped", player);
            return Boolean.TRUE.equals(result);
        } catch (Throwable error) {
            log("读取小蘸酱装备状态失败", error);
            return false;
        }
    }

    private static void tell(ServerPlayer player, String message) {
        try {
            Class<?> service = Class.forName("com.endsustain.assistant.GuideService");
            callStatic(service, "tell", player, message);
        } catch (Throwable unavailable) {
            player.displayClientMessage(Component.literal(message), false);
        }
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        processPending(event.getServer(), null);
    }

    @SubscribeEvent
    public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) processPending(player.getServer(), player);
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        synchronized (GuideRitual.class) {
            PENDING.entrySet().removeIf(entry -> entry.getValue().player().equals(player.getUUID()));
            BUSY.remove(player.getUUID());
        }
        // Any eventual output remains a real stack in the persistent Goety altar.
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var chunkPos = event.getChunk().getPos();
        synchronized (GuideRitual.class) {
            List<Pending> removed = new ArrayList<>();
            Iterator<Map.Entry<GlobalPos, Pending>> iterator = PENDING.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<GlobalPos, Pending> entry = iterator.next();
                GlobalPos altar = entry.getKey();
                if (altar.dimension().equals(level.dimension())
                        && (altar.pos().getX() >> 4) == chunkPos.x
                        && (altar.pos().getZ() >> 4) == chunkPos.z) {
                    removed.add(entry.getValue());
                    iterator.remove();
                }
            }
            for (Pending pending : removed) releaseBusyIfUnused(pending.player());
        }
        // Goety persists the actual altar inventory; clearing only drops transient tracking.
    }

    @SubscribeEvent
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        GlobalPos key = GlobalPos.of(level.dimension(), event.getPos());
        synchronized (GuideRitual.class) {
            Pending removed = PENDING.remove(key);
            if (removed != null) releaseBusyIfUnused(removed.player());
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        synchronized (GuideRitual.class) {
            PENDING.clear();
            BUSY.clear();
        }
    }

    private static void processPending(MinecraftServer server, ServerPlayer onlyPlayer) {
        if (server == null) return;
        List<Map.Entry<GlobalPos, Pending>> entries;
        synchronized (GuideRitual.class) {
            entries = new ArrayList<>(PENDING.entrySet());
        }
        for (Map.Entry<GlobalPos, Pending> entry : entries) {
            GlobalPos key = entry.getKey();
            Pending pending = entry.getValue();
            if (onlyPlayer != null && !pending.player().equals(onlyPlayer.getUUID())) continue;
            ServerLevel level = server.getLevel(key.dimension());
            if (level == null) {
                removePending(key, pending);
                continue;
            }
            BlockPos pos = key.pos();
            if (!level.hasChunkAt(pos)) continue;
            BlockEntity altar = level.getBlockEntity(pos);
            if (!isInstance(altar, ALTAR)) {
                removePending(key, pending);
                continue;
            }
            try {
                Object activeRecipe = call(altar, "getCurrentRitualRecipe");
                if (activeRecipe != null) {
                    String id = String.valueOf(call(activeRecipe, new String[]{"getId", "m_6423_"}));
                    if (!pending.recipeId().equals(id)) removePending(key, pending);
                    continue;
                }
                ServerPlayer recipient = server.getPlayerList().getPlayer(pending.player());
                if (recipient == null) continue; // leave the actual Goety result in its altar slot
                Object handler = itemHandler(altar);
                if (handler == null || slots(handler) < 1) {
                    removePending(key, pending);
                    continue;
                }
                ItemStack preview = stackInSlot(handler, 0);
                if (preview.isEmpty()) {
                    // Goety stopped or interrupted the ritual. It produced no altar result.
                    removePending(key, pending);
                    continue;
                }
                if (!ItemStack.isSameItem(preview, pending.expected())
                        || preview.getCount() != pending.expected().getCount()) {
                    // Never deliver a guessed item or one left by an unrelated ritual.
                    removePending(key, pending);
                    continue;
                }
                ItemStack actual = (ItemStack) call(handler, "extractItem", 0, pending.expected().getCount(), false);
                if (actual.isEmpty() || !ItemStack.isSameItem(actual, pending.expected())
                        || actual.getCount() != pending.expected().getCount()) {
                    if (!actual.isEmpty()) Nearby.give(recipient, actual);
                    removePending(key, pending);
                    continue;
                }
                altar.setChanged();
                Nearby.give(recipient, actual);
                tell(recipient, "Goety 原生仪式已完成，小蘸酱已取回实际产物：" + actual.getHoverName().getString()
                        + " ×" + actual.getCount() + "。配方：" + pending.recipeId() + "。");
                removePending(key, pending);
            } catch (Throwable error) {
                log("收取 Goety 仪式实际产物失败", error);
            }
        }
    }

    private static void removePending(GlobalPos key, Pending pending) {
        synchronized (GuideRitual.class) {
            if (PENDING.remove(key, pending)) releaseBusyIfUnused(pending.player());
        }
    }

    private static void releaseBusyIfUnused(UUID player) {
        boolean stillPending = PENDING.values().stream().anyMatch(value -> value.player().equals(player));
        if (!stillPending) BUSY.remove(player);
    }

    private static boolean classAvailable(String name) {
        try {
            Class.forName(name, false, GuideRitual.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isInstance(Object value, String className) {
        if (value == null) return false;
        try {
            return Class.forName(className, false, GuideRitual.class.getClassLoader()).isInstance(value);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Object staticField(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = findField(type, name);
        field.setAccessible(true);
        return field.get(null);
    }

    private static Object field(Class<?> type, Object instance, String name) throws ReflectiveOperationException {
        Field field = findField(type, name);
        field.setAccessible(true);
        return field.get(instance);
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // Continue through Goety's superclass hierarchy.
            }
        }
        throw new NoSuchFieldException(type.getName() + "." + name);
    }

    private static Object call(Object target, String name, Object... arguments) throws ReflectiveOperationException {
        return call(target, new String[]{name}, arguments);
    }

    private static Object call(Object target, String[] names, Object... arguments) throws ReflectiveOperationException {
        if (target == null) throw new NullPointerException("reflection target is null");
        Class<?> type = target instanceof Class<?> clazz ? clazz : target.getClass();
        Method selected = null;
        for (Class<?> current = type; current != null && selected == null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!named(names, method.getName()) || method.getParameterCount() != arguments.length
                        || target instanceof Class<?> && !Modifier.isStatic(method.getModifiers())
                        || !(target instanceof Class<?>) && Modifier.isStatic(method.getModifiers())) continue;
                Class<?>[] parameters = method.getParameterTypes();
                boolean matches = true;
                for (int i = 0; i < parameters.length; i++) {
                    if (!assignable(parameters[i], arguments[i])) {
                        matches = false;
                        break;
                    }
                }
                if (matches) {
                    selected = method;
                    break;
                }
            }
        }
        if (selected == null) throw new NoSuchMethodException(type.getName() + "." + String.join("/", names));
        selected.setAccessible(true);
        try {
            return selected.invoke(target instanceof Class<?> ? null : target, arguments);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            if (cause instanceof Error fatal) throw fatal;
            throw new ReflectiveOperationException(cause);
        }
    }

    private static Object callStatic(Class<?> type, String name, Object... arguments) throws ReflectiveOperationException {
        return call(type, new String[]{name}, arguments);
    }

    private static boolean named(String[] names, String candidate) {
        for (String name : names) if (name.equals(candidate)) return true;
        return false;
    }

    private static boolean assignable(Class<?> parameter, Object argument) {
        if (argument == null) return !parameter.isPrimitive();
        if (!parameter.isPrimitive()) return parameter.isAssignableFrom(argument.getClass());
        return (parameter == boolean.class && argument instanceof Boolean)
                || (parameter == int.class && argument instanceof Integer)
                || (parameter == long.class && argument instanceof Long)
                || (parameter == float.class && argument instanceof Float)
                || (parameter == double.class && argument instanceof Double)
                || (parameter == short.class && argument instanceof Short)
                || (parameter == byte.class && argument instanceof Byte)
                || (parameter == char.class && argument instanceof Character);
    }

    private static void log(String message, Throwable error) {
        try {
            com.endsustain.EndSustain.LOGGER.warn("[小蘸酱] {}: {}", message, error.toString());
        } catch (Throwable ignored) {
            // Optional compatibility failures must not take down the server tick.
        }
    }
}
