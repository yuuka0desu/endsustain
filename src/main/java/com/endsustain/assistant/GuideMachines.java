package com.endsustain.assistant;

import com.endsustain.EndSustain;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.CampfireCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.SmokerBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.items.IItemHandlerModifiable;

/**
 * 小蘸酱的真实机器加工桥。这里只接管会在原方块实体内随 tick 完成的加工；找不到
 * 本类支持的配方时返回 {@code null}，让工作台、切石机、祭坛等其它分支继续处理。
 */
@Mod.EventBusSubscriber(modid = EndSustain.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class GuideMachines {
    private static final String IRON_FURNACE_BASE = "ironfurnaces.tileentity.furnaces.BlockIronFurnaceTileBase";
    private static final String COOKING_POT = "vectorwing.farmersdelight.common.block.entity.CookingPotBlockEntity";
    private static final String COOKING_RECIPE = "vectorwing.farmersdelight.common.crafting.CookingPotRecipe";
    private static final int POT_MEAL_SLOT = 6;
    private static final int POT_CONTAINER_SLOT = 7;
    private static final int POT_OUTPUT_SLOT = 8;
    private static final int POT_SIZE = 9;
    private static final int CAMPFIRE_DROP_GRACE = 40;

    private static final Map<UUID, Job> JOBS = new ConcurrentHashMap<>();
    private static final Map<MachineKey, UUID> MACHINES = new ConcurrentHashMap<>();
    private static final java.util.Set<UUID> STARTING = ConcurrentHashMap.newKeySet();

    private GuideMachines() {
    }

    /** 启动一次真实加工。成功、缺料或明确拒绝均返回中文；无本类匹配时返回 null。 */
    public static String start(ServerPlayer player, ItemStack wanted, Nearby stores) {
        return stores == null ? null : select(player, wanted, new GuideWork(stores, false, null));
    }

    static String select(ServerPlayer player, ItemStack wanted, GuideWork stores) {
        if (player == null || wanted == null || wanted.isEmpty() || stores == null) return null;
        if (!player.getServer().isSameThread()) return "加工只能在服务器主线程启动，已拒绝异步改动物品。";
        UUID owner = player.getUUID();
        if (JOBS.containsKey(owner) || !STARTING.add(owner)) return "小蘸酱正在替你看守另一台机器，请等它完成。";
        try {
            if (JOBS.containsKey(owner)) return "小蘸酱正在替你看守另一台机器，请等它完成。";
            String failure = null;
            for (BlockEntity machine : stores.blocks()) {
                if (machine == null || machine.isRemoved() || machine.getLevel() != player.serverLevel()) continue;
                BlockPos pos = machine.getBlockPos();
                if (!Nearby.allowed(player, pos)) continue;
                Attempt attempt;
                if (machine instanceof FurnaceBlockEntity furnace) {
                    attempt = startFurnace(player, wanted, stores, furnace, RecipeType.SMELTING, Kind.FURNACE);
                } else if (machine instanceof SmokerBlockEntity smoker) {
                    attempt = startFurnace(player, wanted, stores, smoker, RecipeType.SMOKING, Kind.SMOKER);
                } else if (machine instanceof BlastFurnaceBlockEntity blast) {
                    attempt = startFurnace(player, wanted, stores, blast, RecipeType.BLASTING, Kind.BLAST_FURNACE);
                } else if (machine instanceof BrewingStandBlockEntity brewing) {
                    attempt = startBrewing(player, wanted, stores, brewing);
                } else if (machine instanceof CampfireBlockEntity campfire) {
                    attempt = startCampfire(player, wanted, stores, campfire);
                } else if (isIronFurnace(machine)) {
                    attempt = startIronFurnace(player, wanted, stores, machine);
                } else if (isCookingPot(machine)) {
                    attempt = startCookingPot(player, wanted, stores, machine);
                } else {
                    continue;
                }
                if (attempt.started) return attempt.feedback;
                if (attempt.matched && failure == null) failure = attempt.feedback;
            }
            return failure;
        } finally {
            STARTING.remove(owner);
        }
    }

    /** 本类是否正在为该玩家看守机器。 */
    public static boolean busy(ServerPlayer player) {
        return player != null && (STARTING.contains(player.getUUID()) || JOBS.containsKey(player.getUUID()));
    }

    private static Attempt startIronFurnace(ServerPlayer player, ItemStack wanted, GuideWork stores, BlockEntity machine) {
        try {
            boolean factory = callBoolean(machine, "isFactory");
            boolean generator = callBoolean(machine, "isGenerator");
            boolean furnace = callBoolean(machine, "isFurnace");
            boolean burning = callBoolean(machine, "isBurning");
            RecipeType<? extends AbstractCookingRecipe> type = ironRecipeType(machine);
            if (!hasCookingOutput(player.serverLevel(), type, wanted)) return Attempt.none();
            if (!furnace || factory || generator) {
                return Attempt.fail("检测到 Iron Furnaces 的工厂或发电模式；该模式暂不支持，已拒绝伪造产出。");
            }
            if (!(machine instanceof Container container)) {
                return Attempt.fail("检测到不兼容的 Iron Furnaces 容器接口，已拒绝自动加工。 ");
            }
            return startFurnace(player, wanted, stores, machine, container, type, Kind.IRON_FURNACE, burning);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
            EndSustain.LOGGER.debug("[小蘸酱] Iron Furnaces 4.1.6 接口不兼容", exception);
            return Attempt.fail("检测到 Iron Furnaces，但当前版本接口无法安全核验，已明确拒绝加工。 ");
        }
    }

    private static <T extends AbstractCookingRecipe> Attempt startFurnace(ServerPlayer player, ItemStack wanted,
            GuideWork stores, AbstractFurnaceBlockEntity machine, RecipeType<T> type, Kind kind) {
        var state = machine.getBlockState();
        boolean burning = state.hasProperty(AbstractFurnaceBlock.LIT) && state.getValue(AbstractFurnaceBlock.LIT);
        return startFurnace(player, wanted, stores, machine, machine, type, kind, burning);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Attempt startFurnace(ServerPlayer player, ItemStack wanted, GuideWork stores, BlockEntity machine,
            Container inventory, RecipeType<? extends AbstractCookingRecipe> type, Kind kind, boolean residualBurn) {
        ServerLevel level = player.serverLevel();
        List<AbstractCookingRecipe> recipes = (List) level.getRecipeManager().getAllRecipesFor((RecipeType) type);
        boolean matched = false;
        String failure = null;
        for (AbstractCookingRecipe recipe : recipes) {
            ItemStack advertised = recipe.getResultItem(level.registryAccess());
            if (!wantedMatches(wanted, advertised)) continue;
            matched = true;
            if (inventory.getContainerSize() < 3 || !inventory.getItem(0).isEmpty()
                    || !inventory.getItem(1).isEmpty() || !inventory.getItem(2).isEmpty()) {
                failure = first(failure, "找到可用配方，但对应炉子的输入、燃料或产物槽不是空的。 ");
                continue;
            }
            if (recipe.getIngredients().isEmpty() || recipe.getIngredients().get(0).isEmpty()) continue;
            for (ItemStack fuelSample : stores.items()) {
                if (!stores.tryCombination()) return Attempt.fail("燃料候选过多，请减少附近材料种类。");
                int burn = ForgeHooks.getBurnTime(fuelSample, type);
                if (burn <= 0) continue;
                int fuelCount = Math.max(1, (recipe.getCookingTime() + burn - 1) / burn);
                int slotLimit = Math.min(fuelSample.getMaxStackSize(), inventory.getMaxStackSize());
                if (fuelCount > slotLimit || fuelCount > 255) continue;
                Attempt attempt = installFurnaceRecipe(player, wanted, stores, machine, inventory, type, kind,
                        recipe.getIngredients().get(0), fuelSample, fuelCount);
                if (attempt.started) return attempt;
                if (attempt.matched) failure = first(failure, attempt.feedback);
            }
            if (residualBurn) {
                Attempt attempt = installFurnaceRecipe(player, wanted, stores, machine, inventory, type, kind,
                        recipe.getIngredients().get(0), ItemStack.EMPTY, 0);
                if (attempt.started) return attempt;
                if (attempt.matched) failure = first(failure, attempt.feedback);
            }
            failure = first(failure, "有可用炉子配方，但可用来源缺少原料或足够的真实燃料。 ");
        }
        return matched ? Attempt.fail(failure) : Attempt.none();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Attempt installFurnaceRecipe(ServerPlayer player, ItemStack wanted, GuideWork stores,
            BlockEntity machine, Container inventory, RecipeType<? extends AbstractCookingRecipe> type, Kind kind,
            Ingredient inputNeed, ItemStack fuelSample, int fuelCount) {
        List<java.util.function.Predicate<ItemStack>> needs = new ArrayList<>();
        needs.add(inputNeed);
        for (int i = 0; i < fuelCount; i++) needs.add(s -> exact(s, fuelSample));
        var samples = stores.match(needs);
        if (samples == null) return Attempt.fail("可用来源缺少该炉子配方所需的原料或燃料。 ");
        var level = player.serverLevel();
        var trial = new SimpleContainer(samples.get(0).copy());
        Object match = level.getRecipeManager().getRecipeFor((RecipeType) type, trial, level).orElse(null);
        if (!(match instanceof AbstractCookingRecipe chosen)) return Attempt.none();
        var product = chosen.assemble(trial, level.registryAccess());
        if (!wantedMatches(wanted, product) || MACHINES.containsKey(key(machine))
                || !inventory.canPlaceItem(0, samples.get(0))
                || fuelCount > 0 && (!inventory.canPlaceItem(1, fuelSample.copyWithCount(fuelCount))
                || (long) fuelCount * ForgeHooks.getBurnTime(fuelSample, type) < chosen.getCookingTime())
                || !stores.select(machine, kind.label + (fuelCount == 0 ? " · 余火" : ""),
                chosen.getId().toString(), samples, product)) return Attempt.none();
        if (stores.preview()) return Attempt.started(kind.label);
        Nearby.Take take = stores.take();
        if (take == null) return Attempt.fail("可用来源缺少该炉子配方所需的原料或燃料。 ");
        MachineKey key = key(machine);
        if (!claim(key, player.getUUID())) {
            take.close();
            return Attempt.fail("这台机器正由另一项加工任务看守。 ");
        }
        boolean installed = false;
        try (take) {
            List<ItemStack> actual = take.items();
            if (actual.size() != 1 + fuelCount) return Attempt.fail("取出的炉子材料数量与配方不符，事务已回滚。 ");
            SimpleContainer input = new SimpleContainer(actual.get(0).copyWithCount(1));
            Object selected = player.serverLevel().getRecipeManager().getRecipeFor((RecipeType) type, input,
                    player.serverLevel()).orElse(null);
            if (!(selected instanceof AbstractCookingRecipe actualRecipe))
                return Attempt.fail("原机器没有为这份实际原料选中加工配方，未放料。 ");
            ItemStack expected = actualRecipe.assemble(input, player.serverLevel().registryAccess());
            if (!wantedMatches(wanted, expected))
                return Attempt.fail("同一原料会被原机器优先加工成别的产物，已拒绝伪造目标。 ");
            ItemStack fuelStack = ItemStack.EMPTY;
            long totalBurn = 0;
            if (fuelCount > 0) {
                fuelStack = actual.get(1).copyWithCount(fuelCount);
                for (int i = 1; i < actual.size(); i++) {
                    if (!exact(actual.get(i), fuelStack))
                        return Attempt.fail("短燃料无法在同一燃料槽安全堆叠，事务已回滚。 ");
                    totalBurn += Math.max(0, ForgeHooks.getBurnTime(actual.get(i), type));
                }
                if (totalBurn < actualRecipe.getCookingTime())
                    return Attempt.fail("取得的真实燃料不足以覆盖完整加工时间，事务已回滚。 ");
            }
            if (!machineStillUsable(player, machine) || !inventory.getItem(0).isEmpty()
                    || !inventory.getItem(1).isEmpty() || !inventory.getItem(2).isEmpty()
                    || !inventory.canPlaceItem(0, actual.get(0))
                    || fuelCount > 0 && !inventory.canPlaceItem(1, fuelStack))
                return Attempt.fail("炉子在放料前发生变化，事务已回滚。 ");
            // Mark the empty machine before the first write: a handler can throw after mutation.
            installed = true;
            inventory.setItem(0, actual.get(0).copyWithCount(1));
            if (fuelCount > 0) inventory.setItem(1, fuelStack.copy());
            inventory.setChanged();
            if (!ItemStack.matches(inventory.getItem(0), actual.get(0)) || !ItemStack.matches(inventory.getItem(1), fuelStack))
                return Attempt.fail("炉子未能接收完整材料，已取消加工。");
            long now = player.serverLevel().getGameTime();
            Job job = Job.furnace(player, key, kind, expected, actual.get(0), fuelStack,
                    now + actualRecipe.getCookingTime(), now + timeoutTicks(actualRecipe.getCookingTime()));
            JOBS.put(player.getUUID(), job);
            take.commit();
            return Attempt.started(fuelCount == 0
                    ? "已把原料放入仍有余火的" + kind.label + "，等待原机器完成；余火不足时会停止且不伪造产物。 "
                    : "已把原料和 " + fuelCount + " 份真实燃料放入" + kind.label + "，正在等待原机器完成。 ");
        } catch (RuntimeException exception) {
            EndSustain.LOGGER.warn("[小蘸酱] 炉子放料失败", exception);
            return Attempt.fail("炉子在放料时发生变化，事务已回滚。 ");
        } finally {
            if (!JOBS.containsKey(player.getUUID())) {
                if (installed) rollbackFurnaceInsertion(inventory);
                release(key, player.getUUID());
            }
        }
    }

    private static Attempt startBrewing(ServerPlayer player, ItemStack wanted, GuideWork stores,
            BrewingStandBlockEntity machine) {
        boolean outputMatched = false;
        String failure = null;
        List<ItemStack> samples = stores.items();
        for (ItemStack base : samples) for (ItemStack reagent : samples) {
            if (!machine.canPlaceItem(0, base)) break;
            if (!stores.tryCombination()) return Attempt.fail("酿造候选过多，请减少附近材料种类。");
            ItemStack expected = brewOutput(base, reagent);
            if (!wantedMatches(wanted, expected)) continue;
            outputMatched = true;
            if (!allEmpty(machine, 5)) {
                failure = first(failure, "找到酿造配方，但酿造台并非完全空闲。 ");
                continue;
            }
            var inputs = stores.match(List.of(s -> exact(s, base), s -> exact(s, reagent),
                    s -> s.is(Items.BLAZE_POWDER)));
            if (inputs == null || MACHINES.containsKey(key(machine)) || !machine.canPlaceItem(3, reagent)
                    || !machine.canPlaceItem(4, inputs.get(2))
                    || !stores.select(machine, Kind.BREWING.label, "brewing", inputs, expected)) continue;
            if (stores.preview()) return Attempt.started(Kind.BREWING.label);
            Nearby.Take take = stores.take();
            if (take == null) {
                failure = first(failure, "有可用酿造配方，但缺少基础药水、催化剂或烈焰粉燃料。 ");
                continue;
            }
            MachineKey key = key(machine);
            if (!claim(key, player.getUUID())) {
                take.close();
                failure = first(failure, "这台酿造台正由另一项加工任务看守。 ");
                continue;
            }
            boolean installed = false;
            try (take) {
                List<ItemStack> actual = take.items();
                if (actual.size() != 3 || !actual.get(2).is(Items.BLAZE_POWDER)) continue;
                expected = brewOutput(actual.get(0), actual.get(1));
                if (!wantedMatches(wanted, expected) || !machineStillUsable(player, machine) || !allEmpty(machine, 5)
                        || !machine.canPlaceItem(0, actual.get(0)) || !machine.canPlaceItem(3, actual.get(1))
                        || !machine.canPlaceItem(4, actual.get(2))) continue;
                installed = true;
                machine.setItem(0, actual.get(0).copyWithCount(1));
                machine.setItem(3, actual.get(1).copyWithCount(1));
                machine.setItem(4, actual.get(2).copyWithCount(1));
                machine.setChanged();
                if (!ItemStack.matches(machine.getItem(0), actual.get(0)) || !ItemStack.matches(machine.getItem(3), actual.get(1))
                        || !ItemStack.matches(machine.getItem(4), actual.get(2))) continue;
                long now = player.serverLevel().getGameTime();
                Job job = Job.brewing(player, key, expected, actual.get(0), actual.get(1), actual.get(2),
                        now + 400, now + timeoutTicks(400));
                JOBS.put(player.getUUID(), job);
                take.commit();
                return Attempt.started("已把基础药水、催化剂和烈焰粉放入酿造台，等待原版酿造完成。 ");
            } catch (RuntimeException exception) {
                EndSustain.LOGGER.warn("[小蘸酱] 酿造台放料失败", exception);
                failure = first(failure, "酿造台在放料时发生变化，事务已回滚。 ");
            } finally {
                if (!JOBS.containsKey(player.getUUID())) {
                    if (installed) rollbackBrewingInsertion(machine);
                    release(key, player.getUUID());
                }
            }
        }
        return outputMatched ? Attempt.fail(failure) : Attempt.none();
    }

    private static Attempt startCampfire(ServerPlayer player, ItemStack wanted, GuideWork stores,
            CampfireBlockEntity machine) {
        ServerLevel level = player.serverLevel();
        boolean matched = false;
        String failure = null;
        for (CampfireCookingRecipe recipe : level.getRecipeManager().getAllRecipesFor(RecipeType.CAMPFIRE_COOKING)) {
            ItemStack advertised = recipe.getResultItem(level.registryAccess());
            if (!wantedMatches(wanted, advertised)) continue;
            matched = true;
            if (!machine.getBlockState().hasProperty(CampfireBlock.LIT)
                    || !machine.getBlockState().getValue(CampfireBlock.LIT)) {
                failure = first(failure, "找到营火配方，但营火没有点燃；本次不会伪造熟食。 ");
                continue;
            }
            if (machine.getItems().stream().anyMatch(stack -> !stack.isEmpty())) {
                failure = first(failure, "找到营火配方，但四个烤位都必须空闲。 ");
                continue;
            }
            var samples = stores.match(List.of(recipe.getIngredients().get(0)));
            if (samples == null || MACHINES.containsKey(key(machine))) continue;
            var trial = new SimpleContainer(samples.get(0).copy());
            var chosen = level.getRecipeManager().getRecipeFor(RecipeType.CAMPFIRE_COOKING, trial, level).orElse(null);
            if (chosen == null) continue;
            var product = chosen.assemble(trial, level.registryAccess());
            if (!wantedMatches(wanted, product) || !stores.select(machine, Kind.CAMPFIRE.label,
                    chosen.getId().toString(), samples, product)) continue;
            if (stores.preview()) return Attempt.started(Kind.CAMPFIRE.label);
            Nearby.Take take = stores.take();
            if (take == null) {
                failure = first(failure, "有可用营火配方，但可用来源缺少原料。 ");
                continue;
            }
            MachineKey key = key(machine);
            if (!claim(key, player.getUUID())) {
                take.close();
                failure = first(failure, "这处营火正由另一项加工任务看守。 ");
                continue;
            }
            boolean installed = false;
            try (take) {
                List<ItemStack> actual = take.items();
                if (actual.size() != 1) continue;
                SimpleContainer input = new SimpleContainer(actual.get(0).copyWithCount(1));
                CampfireCookingRecipe actualRecipe = level.getRecipeManager()
                        .getRecipeFor(RecipeType.CAMPFIRE_COOKING, input, level).orElse(null);
                if (actualRecipe == null) continue;
                ItemStack expected = actualRecipe.assemble(input, level.registryAccess());
                if (!wantedMatches(wanted, expected) || !machineStillUsable(player, machine)
                        || !machine.getBlockState().getValue(CampfireBlock.LIT)
                        || machine.getItems().stream().anyMatch(s -> !s.isEmpty())) continue;
                ItemStack insertion = actual.get(0).copyWithCount(1);
                installed = true;
                if (!machine.placeFood(null, insertion, actualRecipe.getCookingTime())) continue;
                machine.setChanged();
                long now = level.getGameTime();
                Job job = Job.campfire(player, key, expected, actual.get(0), now + actualRecipe.getCookingTime(),
                        now + timeoutTicks(actualRecipe.getCookingTime()));
                JOBS.put(player.getUUID(), job);
                take.commit();
                return Attempt.started("已把原料放上点燃的营火，正在等待营火自然烤熟并接取掉落物。 ");
            } catch (RuntimeException exception) {
                EndSustain.LOGGER.warn("[小蘸酱] 营火放料失败", exception);
                failure = first(failure, "营火在放料时发生变化，事务已回滚。 ");
            } finally {
                if (!JOBS.containsKey(player.getUUID())) {
                    if (installed) rollbackCampfireInsertion(machine);
                    release(key, player.getUUID());
                }
            }
        }
        return matched ? Attempt.fail(failure) : Attempt.none();
    }

    private static Attempt startCookingPot(ServerPlayer player, ItemStack wanted, GuideWork stores, BlockEntity machine) {
        ServerLevel level = player.serverLevel();
        List<Recipe<?>> recipes = cookingPotRecipes(level, wanted);
        if (recipes.isEmpty()) return Attempt.none();
        String failure = null;
        try {
            IItemHandlerModifiable inventory = potInventory(machine);
            if (inventory == null || inventory.getSlots() < POT_SIZE) {
                return Attempt.fail("检测到农夫乐事锅，但当前版本库存接口不兼容，已拒绝加工。 ");
            }
            if (!callBoolean(machine, "isHeated")) {
                return Attempt.fail("找到农夫乐事锅配方，但锅下方没有有效热源；本次不会伪造产出。 ");
            }
            for (Recipe<?> recipe : recipes) {
                if (!allEmpty(inventory, POT_SIZE)) {
                    failure = first(failure, "找到农夫乐事锅配方，但锅内原料、餐食、容器和输出槽必须全空。 ");
                    continue;
                }
                List<Ingredient> needs = new ArrayList<>();
                for (Ingredient ingredient : recipe.getIngredients()) if (!ingredient.isEmpty()) needs.add(ingredient);
                ItemStack serving = callStack(recipe, "getOutputContainer");
                if (!serving.isEmpty()) needs.add(Ingredient.of(serving.copyWithCount(1)));
                if (needs.isEmpty() || needs.size() > 7) {
                    failure = first(failure, "该农夫乐事锅配方的原料结构暂不支持，已拒绝加工。 ");
                    continue;
                }
                var samples = stores.match(needs);
                if (samples == null || MACHINES.containsKey(key(machine))
                        || needs.size() - (serving.isEmpty() ? 0 : 1) > 6
                        || !stores.select(machine, Kind.COOKING_POT.label, recipe.getId().toString(),
                        samples, recipe.getResultItem(level.registryAccess()))) {
                    failure = first(failure, "锅内缺少原料、出餐容器或已被占用。 ");
                    continue;
                }
                if (stores.preview()) return Attempt.started(Kind.COOKING_POT.label);
                Nearby.Take take = stores.take();
                if (take == null) {
                    failure = first(failure, "有可用农夫乐事锅配方，但缺少原料或出餐容器。 ");
                    continue;
                }
                MachineKey key = key(machine);
                if (!claim(key, player.getUUID())) {
                    take.close();
                    failure = first(failure, "这口锅正由另一项加工任务看守。 ");
                    continue;
                }
                boolean installed = false;
                try (take) {
                    List<ItemStack> actual = take.items();
                    int inputCount = needs.size() - (serving.isEmpty() ? 0 : 1);
                    if (actual.size() != needs.size() || inputCount > 6 || !machineStillUsable(player, machine)
                            || !allEmpty(inventory, POT_SIZE)) continue;
                    if (!callBoolean(machine, "isHeated")) continue;
                    installed = true;
                    for (int i = 0; i < inputCount; i++) inventory.setStackInSlot(i, actual.get(i).copyWithCount(1));
                    ItemStack actualContainer = ItemStack.EMPTY;
                    if (!serving.isEmpty()) {
                        actualContainer = actual.get(actual.size() - 1).copyWithCount(1);
                        inventory.setStackInSlot(POT_CONTAINER_SLOT, actualContainer.copy());
                    }
                    machine.setChanged();
                    for (int i = 0; i < inputCount; i++)
                        if (!ItemStack.matches(inventory.getStackInSlot(i), actual.get(i)))
                            throw new IllegalStateException("锅未能接收完整原料");
                    if (!ItemStack.matches(inventory.getStackInSlot(POT_CONTAINER_SLOT), actualContainer))
                        throw new IllegalStateException("锅未能接收出餐容器");
                    ItemStack expected = recipe.getResultItem(level.registryAccess()).copy();
                    int cookTime = callInt(recipe, "getCookTime");
                    List<ItemStack> inputs = actual.subList(0, inputCount).stream()
                            .map(stack -> stack.copyWithCount(1)).toList();
                    List<ItemStack> remainders = new ArrayList<>();
                    for (ItemStack input : inputs) {
                        ItemStack remainder = expectedRemainder(input);
                        if (!remainder.isEmpty()) remainders.add(remainder);
                    }
                    long now = level.getGameTime();
                    Job job = Job.pot(player, key, expected, inputs, actualContainer, remainders,
                            now + Math.max(1, cookTime), now + timeoutTicks(cookTime));
                    JOBS.put(player.getUUID(), job);
                    take.commit();
                    return Attempt.started("已把原料" + (serving.isEmpty() ? "" : "和出餐容器")
                            + "放入农夫乐事锅，正在等待锅使用现有热源完成。 ");
                } catch (RuntimeException exception) {
                    EndSustain.LOGGER.warn("[小蘸酱] 农夫乐事锅放料失败", exception);
                    failure = first(failure, "农夫乐事锅在放料时发生变化，事务已回滚。 ");
                } finally {
                    if (!JOBS.containsKey(player.getUUID())) {
                        if (installed) rollbackPotInsertion(inventory, machine);
                        release(key, player.getUUID());
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
            EndSustain.LOGGER.debug("[小蘸酱] Farmers Delight 1.2.5 接口不兼容", exception);
            return Attempt.fail("检测到农夫乐事锅，但当前版本接口无法安全核验，已明确拒绝加工。 ");
        }
        return Attempt.fail(failure);
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || JOBS.isEmpty()) return;
        for (Job job : List.copyOf(JOBS.values())) {
            ServerPlayer player = event.getServer().getPlayerList().getPlayer(job.player);
            if (player == null) continue;
            if (job.cancelReason != null || !player.isAlive() || !GuideService.equipped(player)) {
                job.cancelReason = job.cancelReason == null ? "你已摘下小蘸酱或当前状态不允许继续加工" : job.cancelReason;
                cancelWhenLoaded(job, player);
                continue;
            }
            ServerLevel level = event.getServer().getLevel(job.machine.dimension);
            if (level == null || !level.hasChunkAt(job.machine.pos)) continue;
            BlockEntity machine = level.getBlockEntity(job.machine.pos);
            if (machine == null || machine.isRemoved() || !kindMatches(job.kind, machine)) {
                removeJob(job);
                GuideService.tell(player, "加工机器已被移除或替换，任务停止；没有伪造任何产物。 ");
                continue;
            }
            long now = level.getGameTime();
            if (now % 20 == 0 && !Nearby.allowed(player, job.machine.pos)) {
                cancel(job, player, machine, "你已离开范围或失去机器权限");
                continue;
            }
            if (now > job.deadline) {
                cancel(job, player, machine, "原机器在安全时限内没有完成");
                continue;
            }
            switch (job.kind) {
                case FURNACE, SMOKER, BLAST_FURNACE, IRON_FURNACE -> tickFurnace(job, player, machine);
                case BREWING -> tickBrewing(job, player, (BrewingStandBlockEntity) machine);
                case CAMPFIRE -> tickCampfire(job, player, (CampfireBlockEntity) machine, level);
                case COOKING_POT -> tickPot(job, player, machine, level);
            }
        }
    }

    @SubscribeEvent
    public static void onItemSpawn(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() || !(event.getLevel() instanceof ServerLevel level)
                || !(event.getEntity() instanceof ItemEntity entity) || JOBS.isEmpty()) return;
        ItemStack stack = entity.getItem();
        for (Job job : List.copyOf(JOBS.values())) {
            if (!job.machine.dimension.equals(level.dimension()) || level.getGameTime() + 5 < job.readyAt
                    || entity.distanceToSqr(job.machine.pos.getX() + 0.5, job.machine.pos.getY() + 0.7,
                    job.machine.pos.getZ() + 0.5) > 3.0) continue;
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(job.player);
            if (player == null) continue;
            if (job.kind == Kind.CAMPFIRE && stack.getCount() == job.expected.getCount()
                    && exact(stack, job.expected)
                    && level.getBlockEntity(job.machine.pos) instanceof CampfireBlockEntity campfire
                    && campfire.getItems().stream().noneMatch(item -> exact(item, job.input))) {
                removeJob(job);
                event.setCanceled(true);
                Nearby.give(player, stack.copy());
                GuideService.tell(player, "营火加工完成，熟食已接住并交付。 ");
                return;
            }
            if (job.kind == Kind.COOKING_POT) {
                int index = indexOfExact(job.remainders, stack);
                if (index >= 0 && stack.getCount() == job.remainders.get(index).getCount()) {
                    job.remainders.remove(index);
                    event.setCanceled(true);
                    Nearby.give(player, stack.copy());
                    return;
                }
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) requestCancel(player, "你已退出服务器");
    }

    @SubscribeEvent
    public static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) requestCancel(player, "你已离开机器所在维度");
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) requestCancel(player, "你已死亡");
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level) || JOBS.isEmpty()) return;
        int chunkX = event.getChunk().getPos().x;
        int chunkZ = event.getChunk().getPos().z;
        for (Job job : List.copyOf(JOBS.values())) {
            if (!job.machine.dimension.equals(level.dimension()) || job.machine.pos.getX() >> 4 != chunkX
                    || job.machine.pos.getZ() >> 4 != chunkZ) continue;
            ServerPlayer player = level.getServer().getPlayerList().getPlayer(job.player);
            if (player == null) {
                job.cancelReason = "机器区块已卸载";
                continue;
            }
            BlockEntity machine = level.getBlockEntity(job.machine.pos);
            if (machine != null) cancel(job, player, machine, "机器区块即将卸载");
            else job.cancelReason = "机器区块已卸载";
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        for (Job job : List.copyOf(JOBS.values())) {
            ServerPlayer player = event.getServer().getPlayerList().getPlayer(job.player);
            ServerLevel level = event.getServer().getLevel(job.machine.dimension);
            if (player != null && level != null && level.hasChunkAt(job.machine.pos)) {
                BlockEntity machine = level.getBlockEntity(job.machine.pos);
                if (machine != null) cancel(job, player, machine, "服务器正在停止");
            }
        }
        JOBS.clear();
        MACHINES.clear();
        STARTING.clear();
    }

    private static void tickFurnace(Job job, ServerPlayer player, BlockEntity machine) {
        if (!(machine instanceof Container inventory) || inventory.getContainerSize() < 3) {
            cancel(job, player, machine, "炉子库存接口发生变化");
            return;
        }
        ItemStack output = inventory.getItem(2);
        if (!output.isEmpty() && !exact(output, job.expected)) {
            cancel(job, player, machine, "炉子产物槽被外部物品占用");
            return;
        }
        if (exact(output, job.expected) && output.getCount() >= job.expected.getCount()) {
            ItemStack delivered = inventory.removeItem(2, job.expected.getCount());
            List<ItemStack> returns = new ArrayList<>();
            add(returns, removeKnown(inventory, 0, job.input, 1));
            add(returns, removeKnownFuel(inventory, 1, job.fuel));
            inventory.setChanged();
            removeJob(job);
            award(machine, player, delivered);
            Nearby.give(player, delivered);
            returns.forEach(stack -> Nearby.give(player, stack));
            GuideService.tell(player, job.kind.label + "加工完成，产物和燃料容器已交付。 ");
            return;
        }
        if (machine.getLevel() != null && machine.getLevel().getGameTime() >= job.readyAt
                && inventory.getItem(0).isEmpty()) {
            cancel(job, player, machine, "炉子产物已被外部管道或玩家取走");
        }
    }

    private static void tickBrewing(Job job, ServerPlayer player, BrewingStandBlockEntity machine) {
        ItemStack bottle = machine.getItem(0);
        if (exact(bottle, job.expected)) {
            ItemStack delivered = machine.removeItem(0, job.expected.getCount());
            List<ItemStack> returns = new ArrayList<>();
            add(returns, removeKnown(machine, 3, job.catalyst, 1));
            add(returns, removeKnown(machine, 3, expectedRemainder(job.catalyst), 1));
            add(returns, removeKnown(machine, 4, job.fuel, 1));
            machine.setChanged();
            removeJob(job);
            Nearby.give(player, delivered);
            returns.forEach(stack -> Nearby.give(player, stack));
            GuideService.tell(player, "酿造完成，药水、未用燃料及催化剂容器已交付。 ");
            return;
        }
        if (bottle.isEmpty()) {
            cancel(job, player, machine, "药水瓶已被外部取走");
        } else if (!exact(bottle, job.input)) {
            cancel(job, player, machine, "酿造台中的药水被外部改动");
        }
    }

    private static void tickCampfire(Job job, ServerPlayer player, CampfireBlockEntity machine, ServerLevel level) {
        boolean inputPresent = machine.getItems().stream().anyMatch(stack -> exact(stack, job.input));
        if (!inputPresent && level.getGameTime() >= job.readyAt) {
            ItemEntity drop = findDrop(level, job.machine.pos, job.expected);
            if (drop != null) {
                ItemStack delivered = drop.getItem().copy();
                drop.discard();
                removeJob(job);
                Nearby.give(player, delivered);
                GuideService.tell(player, "营火加工完成，熟食已接住并交付。 ");
            } else if (level.getGameTime() > job.readyAt + CAMPFIRE_DROP_GRACE) {
                cancel(job, player, machine, "营火产物已被外部取走或改变");
            }
        }
    }

    private static void tickPot(Job job, ServerPlayer player, BlockEntity machine, ServerLevel level) {
        try {
            IItemHandlerModifiable inventory = potInventory(machine);
            if (inventory == null || inventory.getSlots() < POT_SIZE) {
                cancel(job, player, machine, "农夫乐事锅库存接口发生变化");
                return;
            }
            ItemStack output = inventory.getStackInSlot(POT_OUTPUT_SLOT);
            if (!output.isEmpty() && !exact(output, job.expected)) {
                cancel(job, player, machine, "农夫乐事锅输出槽被外部物品占用");
                return;
            }
            if (exact(output, job.expected) && output.getCount() >= job.expected.getCount()) {
                capturePotRemainders(job, player, level);
                ItemStack delivered = inventory.extractItem(POT_OUTPUT_SLOT, job.expected.getCount(), false);
                List<ItemStack> returns = new ArrayList<>();
                for (int i = 0; i < job.potInputs.size(); i++)
                    add(returns, removeKnown(inventory, i, job.potInputs.get(i), 1));
                add(returns, removeKnown(inventory, POT_CONTAINER_SLOT, job.container, 1));
                machine.setChanged();
                removeJob(job);
                award(machine, player, delivered);
                Nearby.give(player, delivered);
                returns.forEach(stack -> Nearby.give(player, stack));
                if (job.remainders.isEmpty()) {
                    GuideService.tell(player, "农夫乐事锅加工完成，餐食、容器副产物和余料已交付。 ");
                } else {
                    GuideService.tell(player, "农夫乐事锅加工完成；餐食已交付，但部分副产物已由原锅弹出且无法安全认领。 ");
                }
                return;
            }
            if (level.getGameTime() >= job.readyAt && inventory.getStackInSlot(POT_MEAL_SLOT).isEmpty()) {
                boolean missing = false;
                for (int i = 0; i < job.potInputs.size(); i++)
                    if (inventory.getStackInSlot(i).isEmpty()) { missing = true; break; }
                if (missing) cancel(job, player, machine, "锅中原料或产物已被外部取走");
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
            EndSustain.LOGGER.debug("[小蘸酱] 农夫乐事锅轮询失败", exception);
            cancel(job, player, machine, "农夫乐事锅接口在加工中失效");
        }
    }

    private static void requestCancel(ServerPlayer player, String reason) {
        Job job = JOBS.get(player.getUUID());
        if (job == null) return;
        job.cancelReason = reason;
        cancelWhenLoaded(job, player);
    }

    private static void cancelWhenLoaded(Job job, ServerPlayer player) {
        ServerLevel level = player.getServer().getLevel(job.machine.dimension);
        if (level == null || !level.hasChunkAt(job.machine.pos)) return;
        BlockEntity machine = level.getBlockEntity(job.machine.pos);
        if (machine == null) {
            removeJob(job);
            GuideService.tell(player, job.cancelReason + "，且机器已不存在；没有伪造任何产物。 ");
        } else {
            cancel(job, player, machine, job.cancelReason);
        }
    }

    private static void cancel(Job job, ServerPlayer player, BlockEntity machine, String reason) {
        removeJob(job);
        switch (job.kind) {
            case FURNACE, SMOKER, BLAST_FURNACE, IRON_FURNACE -> {
                if (machine instanceof Container container)
                    removeKnownFurnaceContents(container, player, job.input, job.fuel, job.expected);
            }
            case BREWING -> {
                if (machine instanceof BrewingStandBlockEntity brewing) refundBrewing(brewing, player, job);
            }
            case CAMPFIRE -> {
                if (machine instanceof CampfireBlockEntity campfire) refundCampfire(campfire, player, job);
            }
            case COOKING_POT -> {
                try {
                    IItemHandlerModifiable inventory = potInventory(machine);
                    if (inventory != null) refundPot(inventory, machine, player, job);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
                    EndSustain.LOGGER.debug("[小蘸酱] 取消锅任务时无法退料", exception);
                }
            }
        }
        GuideService.tell(player, reason + "，加工已停止；机器中仍可确认属于本次任务的物品已退回。 ");
    }

    private static void rollbackFurnaceInsertion(Container inventory) {
        inventory.setItem(0, ItemStack.EMPTY);
        inventory.setItem(1, ItemStack.EMPTY);
        inventory.setChanged();
    }

    private static void rollbackBrewingInsertion(BrewingStandBlockEntity machine) {
        machine.setItem(0, ItemStack.EMPTY);
        machine.setItem(3, ItemStack.EMPTY);
        machine.setItem(4, ItemStack.EMPTY);
        machine.setChanged();
    }

    private static void rollbackCampfireInsertion(CampfireBlockEntity machine) {
        NonNullList<ItemStack> items = machine.getItems();
        for (int i = 0; i < items.size(); i++) items.set(i, ItemStack.EMPTY);
        machine.setChanged();
        if (machine.getLevel() instanceof ServerLevel level)
            level.sendBlockUpdated(machine.getBlockPos(), machine.getBlockState(), machine.getBlockState(), 3);
    }

    private static void rollbackPotInsertion(IItemHandlerModifiable inventory, BlockEntity machine) {
        for (int i = 0; i < Math.min(POT_SIZE, inventory.getSlots()); i++)
            inventory.setStackInSlot(i, ItemStack.EMPTY);
        machine.setChanged();
    }

    private static void removeKnownFurnaceContents(Container inventory, ServerPlayer player,
            ItemStack input, ItemStack fuel, ItemStack expected) {
        List<ItemStack> returns = new ArrayList<>();
        add(returns, removeKnown(inventory, 0, input, 1));
        add(returns, removeKnownFuel(inventory, 1, fuel));
        add(returns, removeKnown(inventory, 2, expected, expected.getCount()));
        inventory.setChanged();
        returns.forEach(stack -> Nearby.give(player, stack));
    }

    private static void refundBrewing(BrewingStandBlockEntity machine, ServerPlayer player, Job job) {
        List<ItemStack> returns = new ArrayList<>();
        if (job != null) {
            add(returns, removeKnown(machine, 0, job.input, 1));
            add(returns, removeKnown(machine, 0, job.expected, job.expected.getCount()));
            add(returns, removeKnown(machine, 3, job.catalyst, 1));
            add(returns, removeKnown(machine, 3, expectedRemainder(job.catalyst), 1));
            add(returns, removeKnown(machine, 4, job.fuel, 1));
        } else {
            for (int slot : new int[]{0, 3, 4}) add(returns, machine.removeItemNoUpdate(slot));
        }
        machine.setChanged();
        returns.forEach(stack -> Nearby.give(player, stack));
    }

    private static void refundCampfire(CampfireBlockEntity machine, ServerPlayer player, Job job) {
        NonNullList<ItemStack> items = machine.getItems();
        for (int i = 0; i < items.size(); i++) {
            ItemStack stack = items.get(i);
            if (job == null || exact(stack, job.input)) {
                items.set(i, ItemStack.EMPTY);
                Nearby.give(player, stack);
                break;
            }
        }
        machine.setChanged();
        if (machine.getLevel() instanceof ServerLevel level)
            level.sendBlockUpdated(machine.getBlockPos(), machine.getBlockState(), machine.getBlockState(), 3);
    }

    private static void refundPot(IItemHandlerModifiable inventory, BlockEntity machine, ServerPlayer player, Job job) {
        List<ItemStack> returns = new ArrayList<>();
        if (job == null) {
            for (int i = 0; i < POT_SIZE; i++) add(returns, inventory.extractItem(i, 64, false));
        } else {
            for (int i = 0; i < job.potInputs.size(); i++)
                add(returns, removeKnown(inventory, i, job.potInputs.get(i), 1));
            add(returns, removeKnown(inventory, POT_CONTAINER_SLOT, job.container, 1));
            add(returns, removeKnown(inventory, POT_OUTPUT_SLOT, job.expected, job.expected.getCount()));
        }
        machine.setChanged();
        returns.forEach(stack -> Nearby.give(player, stack));
    }

    private static void capturePotRemainders(Job job, ServerPlayer player, ServerLevel level) {
        if (job.remainders.isEmpty()) return;
        AABB box = new AABB(job.machine.pos).inflate(1.75);
        for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class, box, e -> e.tickCount <= 40)) {
            int index = indexOfExact(job.remainders, entity.getItem());
            if (index < 0 || entity.getItem().getCount() != job.remainders.get(index).getCount()) continue;
            ItemStack stack = entity.getItem().copy();
            job.remainders.remove(index);
            entity.discard();
            Nearby.give(player, stack);
            if (job.remainders.isEmpty()) return;
        }
    }

    private static ItemEntity findDrop(ServerLevel level, BlockPos pos, ItemStack expected) {
        AABB box = new AABB(pos).inflate(1.75);
        for (ItemEntity entity : level.getEntitiesOfClass(ItemEntity.class, box, e -> e.tickCount <= 40))
            if (entity.getItem().getCount() == expected.getCount() && exact(entity.getItem(), expected)) return entity;
        return null;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void award(BlockEntity machine, ServerPlayer player, ItemStack result) {
        try {
            if (machine instanceof AbstractFurnaceBlockEntity furnace) {
                furnace.awardUsedRecipesAndPopExperience(player);
            } else if (isIronFurnace(machine)) {
                machine.getClass().getMethod("unlockRecipes", ServerPlayer.class).invoke(machine, player);
            } else if (isCookingPot(machine)) {
                Object value = machine.getClass().getMethod("getUsedRecipesAndPopExperience", Level.class, Vec3.class)
                        .invoke(machine, player.level(), player.position());
                if (value instanceof Collection recipes) player.awardRecipes(recipes);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
            EndSustain.LOGGER.debug("[小蘸酱] 机器经验或配方解锁发放失败", exception);
        }
    }

    private static boolean machineStillUsable(ServerPlayer player, BlockEntity machine) {
        return !machine.isRemoved() && machine.getLevel() == player.serverLevel()
                && player.serverLevel().getBlockEntity(machine.getBlockPos()) == machine
                && Nearby.allowed(player, machine.getBlockPos());
    }

    private static boolean claim(MachineKey key, UUID player) {
        return MACHINES.putIfAbsent(key, player) == null;
    }

    private static void release(MachineKey key, UUID player) {
        MACHINES.remove(key, player);
    }

    private static void removeJob(Job job) {
        JOBS.remove(job.player, job);
        release(job.machine, job.player);
    }

    private static MachineKey key(BlockEntity machine) {
        return new MachineKey(machine.getLevel().dimension(), machine.getBlockPos().immutable());
    }

    private static boolean kindMatches(Kind kind, BlockEntity machine) {
        return switch (kind) {
            case FURNACE -> machine instanceof FurnaceBlockEntity;
            case SMOKER -> machine instanceof SmokerBlockEntity;
            case BLAST_FURNACE -> machine instanceof BlastFurnaceBlockEntity;
            case BREWING -> machine instanceof BrewingStandBlockEntity;
            case CAMPFIRE -> machine instanceof CampfireBlockEntity;
            case IRON_FURNACE -> isIronFurnace(machine);
            case COOKING_POT -> isCookingPot(machine);
        };
    }

    private static boolean allEmpty(Container inventory, int slots) {
        if (inventory.getContainerSize() < slots) return false;
        for (int i = 0; i < slots; i++) if (!inventory.getItem(i).isEmpty()) return false;
        return true;
    }

    private static boolean allEmpty(IItemHandlerModifiable inventory, int slots) {
        if (inventory.getSlots() < slots) return false;
        for (int i = 0; i < slots; i++) if (!inventory.getStackInSlot(i).isEmpty()) return false;
        return true;
    }

    private static ItemStack removeKnown(Container inventory, int slot, ItemStack template, int maximum) {
        if (template == null || template.isEmpty() || slot >= inventory.getContainerSize()) return ItemStack.EMPTY;
        ItemStack present = inventory.getItem(slot);
        return exact(present, template) ? inventory.removeItem(slot, Math.min(maximum, present.getCount())) : ItemStack.EMPTY;
    }

    private static ItemStack removeKnown(IItemHandlerModifiable inventory, int slot, ItemStack template, int maximum) {
        if (template == null || template.isEmpty() || slot >= inventory.getSlots()) return ItemStack.EMPTY;
        ItemStack present = inventory.getStackInSlot(slot);
        return exact(present, template) ? inventory.extractItem(slot, Math.min(maximum, present.getCount()), false) : ItemStack.EMPTY;
    }

    private static ItemStack removeKnownFuel(Container inventory, int slot, ItemStack fuel) {
        if (fuel == null || fuel.isEmpty()) return ItemStack.EMPTY;
        ItemStack result = removeKnown(inventory, slot, fuel, Math.max(1, fuel.getCount()));
        if (!result.isEmpty()) return result;
        return removeKnown(inventory, slot, expectedRemainder(fuel), 1);
    }

    private static void add(Collection<ItemStack> stacks, ItemStack stack) {
        if (stack != null && !stack.isEmpty()) stacks.add(stack);
    }

    static boolean exact(ItemStack actual, ItemStack expected) {
        return actual != null && expected != null && !actual.isEmpty() && !expected.isEmpty()
                && ItemStack.isSameItemSameTags(actual, expected);
    }

    private static boolean wantedMatches(ItemStack wanted, ItemStack output) {
        return exact(wanted, output) && output.getCount() >= wanted.getCount();
    }

    static int timeoutTicks(int workTicks) {
        long value = Math.max(2400L, Math.max(1, workTicks) * 4L + 1200L);
        return (int) Math.min(24000L, value);
    }

    static ItemStack brewOutput(ItemStack input, ItemStack ingredient) {
        if (input == null || ingredient == null || input.isEmpty() || ingredient.isEmpty()) return ItemStack.EMPTY;
        try {
            ItemStack output = BrewingRecipeRegistry.getOutput(input, ingredient);
            if (!output.isEmpty()) return output.copy();
        } catch (RuntimeException | LinkageError ignored) {
        }
        return PotionBrewing.hasMix(input, ingredient) ? PotionBrewing.mix(ingredient, input).copy() : ItemStack.EMPTY;
    }

    static ItemStack expectedRemainder(ItemStack input) {
        if (input == null || input.isEmpty()) return ItemStack.EMPTY;
        if (input.hasCraftingRemainingItem()) return input.getCraftingRemainingItem().copyWithCount(1);
        try {
            Class<?> type = Class.forName(COOKING_POT, false, GuideMachines.class.getClassLoader());
            Field field = type.getField("INGREDIENT_REMAINDER_OVERRIDES");
            Object map = field.get(null);
            if (map instanceof Map<?, ?> remainders && remainders.get(input.getItem()) instanceof Item item)
                return new ItemStack(item);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
        }
        return ItemStack.EMPTY;
    }

    static boolean isIronFurnaceClass(Class<?> type) {
        return hasSuperclass(type, IRON_FURNACE_BASE);
    }

    static boolean isCookingPotClass(Class<?> type) {
        return hasSuperclass(type, COOKING_POT);
    }

    private static boolean isIronFurnace(BlockEntity machine) {
        return machine != null && isIronFurnaceClass(machine.getClass());
    }

    private static boolean isCookingPot(BlockEntity machine) {
        return machine != null && isCookingPotClass(machine.getClass());
    }

    private static boolean hasSuperclass(Class<?> type, String name) {
        for (Class<?> cursor = type; cursor != null; cursor = cursor.getSuperclass())
            if (cursor.getName().equals(name)) return true;
        return false;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static RecipeType<? extends AbstractCookingRecipe> ironRecipeType(BlockEntity machine)
            throws ReflectiveOperationException {
        Object value = machine.getClass().getField("recipeType").get(machine);
        return value instanceof RecipeType<?> type ? (RecipeType) type : RecipeType.SMELTING;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean hasCookingOutput(ServerLevel level, RecipeType<? extends AbstractCookingRecipe> type,
            ItemStack wanted) {
        for (AbstractCookingRecipe recipe : (List<AbstractCookingRecipe>) (List)
                level.getRecipeManager().getAllRecipesFor((RecipeType) type))
            if (wantedMatches(wanted, recipe.getResultItem(level.registryAccess()))) return true;
        return false;
    }

    private static List<Recipe<?>> cookingPotRecipes(ServerLevel level, ItemStack wanted) {
        List<Recipe<?>> matches = new ArrayList<>();
        for (Recipe<?> recipe : level.getRecipeManager().getRecipes()) {
            if (hasSuperclass(recipe.getClass(), COOKING_RECIPE)
                    && wantedMatches(wanted, recipe.getResultItem(level.registryAccess()))) matches.add(recipe);
        }
        return matches;
    }

    private static IItemHandlerModifiable potInventory(BlockEntity machine) throws ReflectiveOperationException {
        Object inventory = machine.getClass().getMethod("getInventory").invoke(machine);
        return inventory instanceof IItemHandlerModifiable handler ? handler : null;
    }

    private static boolean callBoolean(Object target, String method) throws ReflectiveOperationException {
        return Boolean.TRUE.equals(target.getClass().getMethod(method).invoke(target));
    }

    private static int callInt(Object target, String method) throws ReflectiveOperationException {
        Object result = target.getClass().getMethod(method).invoke(target);
        return result instanceof Number number ? number.intValue() : 0;
    }

    private static ItemStack callStack(Object target, String method) throws ReflectiveOperationException {
        Object result = target.getClass().getMethod(method).invoke(target);
        return result instanceof ItemStack stack ? stack.copy() : ItemStack.EMPTY;
    }

    private static int indexOfExact(List<ItemStack> stacks, ItemStack wanted) {
        for (int i = 0; i < stacks.size(); i++) if (exact(stacks.get(i), wanted)) return i;
        return -1;
    }

    private static String first(String current, String candidate) {
        return current == null ? candidate : current;
    }

    private enum Kind {
        FURNACE("熔炉"), SMOKER("烟熏炉"), BLAST_FURNACE("高炉"), IRON_FURNACE("Iron Furnaces 炉"),
        CAMPFIRE("营火"), BREWING("酿造台"), COOKING_POT("农夫乐事锅");

        final String label;

        Kind(String label) {
            this.label = label;
        }
    }

    private record MachineKey(ResourceKey<Level> dimension, BlockPos pos) {
    }

    private record Attempt(boolean matched, boolean started, String feedback) {
        static Attempt none() {
            return new Attempt(false, false, null);
        }

        static Attempt fail(String feedback) {
            return new Attempt(true, false, feedback == null ? "找到配方，但当前没有可安全使用的机器或材料。 " : feedback);
        }

        static Attempt started(String feedback) {
            return new Attempt(true, true, feedback);
        }
    }

    private static final class Job {
        final UUID player;
        final MachineKey machine;
        final Kind kind;
        final ItemStack expected;
        final ItemStack input;
        final ItemStack fuel;
        final ItemStack catalyst;
        final ItemStack container;
        final List<ItemStack> potInputs;
        final List<ItemStack> remainders;
        final long readyAt;
        final long deadline;
        volatile String cancelReason;

        private Job(UUID player, MachineKey machine, Kind kind, ItemStack expected, ItemStack input, ItemStack fuel,
                ItemStack catalyst, ItemStack container, List<ItemStack> potInputs, List<ItemStack> remainders,
                long readyAt, long deadline) {
            this.player = player;
            this.machine = machine;
            this.kind = kind;
            this.expected = expected.copy();
            this.input = input == null ? ItemStack.EMPTY : input.copyWithCount(1);
            this.fuel = fuel == null ? ItemStack.EMPTY : fuel.copy();
            this.catalyst = catalyst == null ? ItemStack.EMPTY : catalyst.copyWithCount(1);
            this.container = container == null ? ItemStack.EMPTY : container.copyWithCount(1);
            this.potInputs = new ArrayList<>(potInputs);
            this.remainders = new ArrayList<>(remainders);
            this.readyAt = readyAt;
            this.deadline = deadline;
        }

        static Job furnace(ServerPlayer player, MachineKey machine, Kind kind, ItemStack expected, ItemStack input,
                ItemStack fuel, long readyAt, long deadline) {
            return new Job(player.getUUID(), machine, kind, expected, input, fuel, null, null,
                    List.of(), List.of(), readyAt, deadline);
        }

        static Job brewing(ServerPlayer player, MachineKey machine, ItemStack expected, ItemStack input,
                ItemStack catalyst, ItemStack fuel, long readyAt, long deadline) {
            return new Job(player.getUUID(), machine, Kind.BREWING, expected, input, fuel, catalyst, null,
                    List.of(), List.of(), readyAt, deadline);
        }

        static Job campfire(ServerPlayer player, MachineKey machine, ItemStack expected, ItemStack input,
                long readyAt, long deadline) {
            return new Job(player.getUUID(), machine, Kind.CAMPFIRE, expected, input, null, null, null,
                    List.of(), List.of(), readyAt, deadline);
        }

        static Job pot(ServerPlayer player, MachineKey machine, ItemStack expected, List<ItemStack> inputs,
                ItemStack container, List<ItemStack> remainders, long readyAt, long deadline) {
            return new Job(player.getUUID(), machine, Kind.COOKING_POT, expected, null, null, null, container,
                    inputs, remainders, readyAt, deadline);
        }
    }
}
