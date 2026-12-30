package com.endsustain.assistant;

import com.endsustain.EndSustain;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.TransientCraftingContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.crafting.IShapedRecipe;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.fml.ModList;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;
import static com.endsustain.assistant.CraftPlanner.*;
import static com.endsustain.assistant.GuideFlow.Key;

/** A request selects an output, never a client-supplied recipe, input or result. */
final class GuideCraft {
    private GuideCraft() {}
    static final String CHANGED = "配方、材料或设施已变化，请重新预览。";

    static boolean matches(ItemStack target, ItemStack result) {
        return !result.isEmpty() && result.is(target.getItem())
                && (!target.hasTag() || ItemStack.isSameItemSameTags(target, result));
    }

    /** Synchronous only: the service retains just flow, never the execution closure. */
    record Proposal(GuideFlow flow, String failure, Supplier<String> execute) {
        static Proposal fail(String reason) { return new Proposal(null, reason, null); }
    }

    /** Compatibility entry for trusted server callers. Network orders always require a prior quote. */
    static String run(ServerPlayer player, ItemStack target, Nearby stores) {
        var proposal = prepare(player, target, stores, 1);
        return proposal.flow == null ? proposal.failure : proposal.execute.get();
    }

    static Proposal prepare(ServerPlayer player, ItemStack target, Nearby stores, int batches) {
        if (!player.getServer().isSameThread() || target.isEmpty() || batches < 1 || batches > MAX_BATCHES)
            return Proposal.fail("合成请求无效。");
        boolean goety = ModList.get().isLoaded("goety");
        if (GuideMachines.busy(player) || goety && GuideRitual.busy(player))
            return Proposal.fail("还有一份委托正在加工，请稍后再试。");
        var stock = stores.stock();
        if (stock.size() > Nearby.MAX_PLAN_SLOTS) return Proposal.fail("附近库存过大，请减少来源后再试。");
        var book = new Catalog(player, stores);
        var planner = new CraftPlanner<>(stock.stream().map(GuideFlow::amount).toList(), book::rules);
        var plan = planner.plan(k -> matches(target, k.stack()), batches);
        if (plan != null) return new Proposal(GuideFlow.manual(plan), null, () -> book.execute(plan));

        // A native machine owns real input until a later tick. Never synthesize its output as an intermediate.
        var probe = new GuideWork(stores, true, null);
        String ritual = goety ? GuideRitual.select(player, target, probe) : null;
        String machine = ritual == null ? GuideMachines.select(player, target, probe) : null;
        var flow = probe.offer();
        if (flow != null) {
            if (batches != 1) return Proposal.fail("真实设备和仪式需等待加工完成，请选择 1 批。");
            return new Proposal(flow, null, () -> {
                var confirmed = new GuideWork(stores, false, flow);
                String message = ritual != null ? GuideRitual.select(player, target, confirmed)
                        : GuideMachines.select(player, target, confirmed);
                return message == null ? CHANGED : message;
            });
        }
        if (ritual != null || machine != null) return Proposal.fail(ritual != null ? ritual : machine);
        if (book.limited || planner.limited()) return Proposal.fail("合成链超出安全上限，请减少批次或先准备中间材料。");
        return Proposal.fail(book.failure != null ? book.failure : "缺少匹配材料、配方或设备，未扣料。");
    }

    private static final class Catalog {
        private final ServerPlayer player;
        private final Nearby stores;
        private final List<Entry> entries = new ArrayList<>();
        private final Map<Item, List<Entry>> byOutput = new IdentityHashMap<>();
        private final Map<Ingredient, IngredientNeed> needsByIngredient = new IdentityHashMap<>();
        private final Map<Recipe<?>, Optional<Rule<Key>>> cache = new IdentityHashMap<>();
        private record IngredientNeed(Ingredient ingredient) implements Predicate<Key> {
            @Override public boolean test(Key key) { return ingredient.test(key.stack()); }
        }
        private Predicate<Key> need(Ingredient ingredient) {
            return needsByIngredient.computeIfAbsent(ingredient, IngredientNeed::new);
        }
        private List<Runnable> events;
        private int checks;
        private boolean limited;
        private String failure;
        private record Entry(Recipe<?> recipe, Key output) {}

        Catalog(ServerPlayer player, Nearby stores) {
            this.player = player;
            this.stores = stores;
            var manager = player.serverLevel().getRecipeManager();
            index(manager.getAllRecipesFor(RecipeType.CRAFTING));
            index(manager.getAllRecipesFor(RecipeType.STONECUTTING));
            index(manager.getAllRecipesFor(RecipeType.SMITHING));
        }

        private void index(List<? extends Recipe<?>> recipes) {
            for (var recipe : recipes) {
                if (entries.size() >= 65536) { limited = true; return; }
                try {
                    if (recipe instanceof CraftingRecipe && recipe.isSpecial()) continue;
                    var output = recipe.getResultItem(player.serverLevel().registryAccess());
                    if (!output.isEmpty()) {
                        var entry = new Entry(recipe, new Key(output));
                        entries.add(entry);
                        byOutput.computeIfAbsent(output.getItem(), ignored -> new ArrayList<>()).add(entry);
                    }
                } catch (RuntimeException | LinkageError e) {
                    EndSustain.LOGGER.debug("小蘸酱跳过无法读取的配方 {}", recipe.getId(), e);
                }
            }
        }

        private List<Entry> candidates(Predicate<Key> wanted) {
            // Custom predicates (notably smithing and NBT-sensitive Forge ingredients) need the full test.
            if (!(wanted instanceof IngredientNeed need) || need.ingredient.getClass() != Ingredient.class) return entries;
            var alternatives = need.ingredient.getItems();
            if (alternatives.length > 256) return entries;
            var found = new ArrayList<Entry>();
            var seen = new HashSet<Item>();
            for (var item : alternatives) if (seen.add(item.getItem()))
                found.addAll(byOutput.getOrDefault(item.getItem(), List.of()));
            return found;
        }

        List<Rule<Key>> rules(Predicate<Key> wanted) {
            var rules = new ArrayList<Rule<Key>>();
            for (var entry : candidates(wanted)) {
                if (++checks > 1_500_000 || rules.size() >= 128) { limited = true; break; }
                if (!wanted.test(entry.output)) continue;
                cache.computeIfAbsent(entry.recipe, r -> Optional.ofNullable(rule(entry))).ifPresent(rules::add);
            }
            return rules;
        }

        private Rule<Key> rule(Entry entry) {
            var level = player.serverLevel();
            String id = entry.recipe.getId().toString();
            if (entry.recipe instanceof CraftingRecipe recipe) {
                if (level.getGameRules().getBoolean(GameRules.RULE_LIMITED_CRAFTING) && !player.getRecipeBook().contains(recipe)) {
                    failure = "需要尚未解锁的配方。";
                    return null;
                }
                int size = recipe.canCraftInDimensions(2, 2) ? 2 : 3;
                if (!recipe.canCraftInDimensions(size, size)) return null;
                if (size == 3 && stores.station(Blocks.CRAFTING_TABLE).isEmpty()) {
                    failure = "32 格内没有可用的工作台。";
                    return null;
                }
                int stride = recipe instanceof IShapedRecipe<?> shaped ? shaped.getRecipeWidth() : size;
                var needs = new ArrayList<Predicate<Key>>();
                var layout = new ArrayList<Integer>();
                var ingredients = recipe.getIngredients();
                if (stride < 1 || stride > size || ingredients.size() > size * size) return null;
                for (int i = 0; i < ingredients.size(); i++) {
                    var ingredient = ingredients.get(i);
                    if (ingredient.isEmpty()) continue;
                    needs.add(need(ingredient));
                    layout.add(i / stride * size + i % stride);
                }
                if (needs.isEmpty() || layout.get(layout.size() - 1) >= size * size) return null;
                return new Rule<>(id, size == 2 ? "随身合成" : "工作台", entry.output, needs, keys -> {
                    var grid = new TransientCraftingContainer(new SilentMenu(), size, size);
                    for (int i = 0; i < layout.size(); i++) grid.setItem(layout.get(i), keys.get(i).stack().copy());
                    return assemble(recipe, grid, true);
                });
            }
            if (entry.recipe instanceof StonecutterRecipe recipe) {
                if (stores.station(Blocks.STONECUTTER).isEmpty()) {
                    failure = "32 格内没有可用的切石机。";
                    return null;
                }
                if (recipe.getIngredients().size() != 1) return null;
                return new Rule<>(id, "切石机", entry.output, List.of(need(recipe.getIngredients().get(0))),
                        keys -> assemble(recipe, container(keys), false));
            }
            if (entry.recipe instanceof SmithingRecipe recipe) {
                if (stores.station(Blocks.SMITHING_TABLE).isEmpty()) {
                    failure = "32 格内没有可用的锻造台。";
                    return null;
                }
                return new Rule<>(id, "锻造台", entry.output, List.of(k -> recipe.isTemplateIngredient(k.stack()),
                        k -> recipe.isBaseIngredient(k.stack()), k -> recipe.isAdditionIngredient(k.stack())),
                        keys -> assemble(recipe, container(keys), false));
            }
            return null;
        }

        private static SimpleContainer container(List<Key> keys) {
            return new SimpleContainer(keys.stream().map(k -> k.stack().copy()).toArray(ItemStack[]::new));
        }

        private <C extends Container> Yield<Key> assemble(Recipe<C> recipe, C input, boolean crafting) {
            var level = player.serverLevel();
            var previous = ForgeHooks.getCraftingPlayer();
            try {
                ForgeHooks.setCraftingPlayer(player);
                if (!recipe.matches(input, level)) return null;
                var output = recipe.assemble(input, level.registryAccess()).copy();
                if (output.isEmpty() || !output.isItemEnabled(level.enabledFeatures())) return null;
                var rest = recipe.getRemainingItems(input).stream().filter(s -> !s.isEmpty()).map(GuideFlow::amount).toList();
                var result = new Yield<>(GuideFlow.amount(output), rest);
                if (events != null) events.add(() -> {
                    output.onCraftedBy(level, player, output.getCount());
                    if (crafting) ForgeEventFactory.firePlayerCraftingEvent(player, output, input);
                    player.awardRecipes(List.of(recipe));
                });
                return result;
            } finally {
                ForgeHooks.setCraftingPlayer(previous);
            }
        }

        private String execute(Plan<Key> plan) {
            try (var take = stores.takePlan(plan.debit())) {
                if (take == null) return CHANGED;
                events = new ArrayList<>();
                var results = CraftPlanner.replay(plan, take.items().stream().map(Key::new).toList());
                if (results == null || !player.isAlive() || player.isSpectator() || !GuideService.equipped(player)) return CHANGED;
                var delivery = new ArrayList<ItemStack>();
                for (var result : results) {
                    var stack = result.item().stack();
                    int limit = Math.max(1, Math.min(64, stack.getMaxStackSize()));
                    for (int n = result.count(); n > 0; n -= limit) {
                        if (delivery.size() >= 512) return "产出超过安全交付上限，请减少批次。";
                        delivery.add(stack.copyWithCount(Math.min(n, limit)));
                    }
                }
                int amount = plan.steps().stream().filter(Step::terminal).mapToInt(s -> s.result().output().count()).sum();
                String name = delivery.get(0).getHoverName().getString();
                take.commit();
                // An advancement or integration throwing after commit must not void the player's order.
                try {
                    for (var event : events) try { event.run(); }
                    catch (RuntimeException | LinkageError ex) { EndSustain.LOGGER.warn("小蘸酱合成回调异常", ex); }
                } finally {
                    delivery.forEach(stack -> Nearby.give(player, stack));
                }
                return "已合成 " + name + " × " + amount + "，余料已返还。";
            }
        }
    }

    private static final class SilentMenu extends AbstractContainerMenu {
        private SilentMenu() { super(null, -1); }
        @Override public boolean stillValid(Player p) { return false; }
        @Override public ItemStack quickMoveStack(Player p, int i) { return ItemStack.EMPTY; }
    }
}
