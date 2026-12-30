package com.endsustain.assistant;

import com.endsustain.EndSustain;
import com.endsustain.combat.TimeStopManager;
import com.endsustain.item.ModItems;
import com.endsustain.network.EndSustainNetwork;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import top.theillusivec4.curios.api.CuriosApi;

import java.util.WeakHashMap;
import static net.minecraft.commands.Commands.*;

@Mod.EventBusSubscriber(modid = EndSustain.MOD_ID)
public final class GuideService {
    private GuideService() {}
    // Preserve the original packet ordinals. CRAFT (including legacy value 0) is preview only.
    public enum Action { STATUS, ATTRIBUTES, ADJUST, CRAFT, COMPRESS, TAKE, ORDER, CANCEL }
    public static final int MAX_BATCHES = CraftPlanner.MAX_BATCHES;
    private record Quote(ItemStack target, int batches, ResourceLocation dimension, GuideFlow flow) {}
    private static final GuideOrders<ServerPlayer, Quote> ORDERS = new GuideOrders<>();
    private static final WeakHashMap<ServerPlayer, int[]> NEXT = new WeakHashMap<>();

    public static ItemStack worn(Player p) {
        if (p == null) return ItemStack.EMPTY;
        var inventory = CuriosApi.getCuriosInventory(p).resolve().orElse(null);
        var slot = inventory == null ? null : inventory.getStacksHandler("guide").orElse(null);
        if (slot != null) {
            var stacks = slot.getStacks();
            for (int i = 0; i < stacks.getSlots(); i++) {
                var stack = stacks.getStackInSlot(i);
                if (stack.is(ModItems.SMALL_ZHANJIANG.get())) return stack;
            }
        }
        return ItemStack.EMPTY;
    }
    public static ItemStack guide(ServerPlayer p) { return worn(p); }
    public static boolean equipped(ServerPlayer p) { return !guide(p).isEmpty(); }
    public static void attributes() { EndSustainNetwork.requestGuide(Action.ATTRIBUTES, "", 0, null); }
    public static void adjust(String key, double ratio) { EndSustainNetwork.requestGuide(Action.ADJUST, key, ratio, null); }
    public static void tell(ServerPlayer p, String message) {
        if (message == null || message.isEmpty()) return;
        p.sendSystemMessage(Component.literal("[小蘸酱] " + message));
        var response = new CompoundTag();
        response.putString("feedback", message);
        EndSustainNetwork.sendGuide(p, response);
    }
    private static void contents(ServerPlayer p) {
        var response = new CompoundTag();
        var slots = new ListTag();
        GuideFood.contents(p).forEach(s -> slots.add(s.save(new CompoundTag())));
        response.put("biscuits", slots);
        EndSustainNetwork.sendGuide(p, response);
    }
    public static int handle(ServerPlayer p, Action action, String key, double value, CompoundTag filter) {
        if (!p.getServer().isSameThread() || key == null || key.length() > 256 || !Double.isFinite(value)) return 0;
        int now = p.getServer().getTickCount();
        if (action == Action.CANCEL) return ORDERS.consume(p, key, now) == null ? 0 : 1;
        if (!p.isAlive() || p.isSpectator() || p.isRemoved() || TimeStopManager.isFrozen(p)) {
            ORDERS.clear(p);
            return 0;
        }
        int[] next = NEXT.computeIfAbsent(p, ignored -> new int[Action.values().length]);
        if (next[action.ordinal()] > now) {
            if (action == Action.CRAFT || action == Action.ORDER) {
                var response = new CompoundTag();
                response.putString("request", key);
                response.putString("feedback", "请求过快，请稍后重新预览。");
                EndSustainNetwork.sendGuide(p, response);
            }
            return 0;
        }
        next[action.ordinal()] = now + switch (action) {
            case CRAFT, COMPRESS -> 8;
            case TAKE, STATUS, ATTRIBUTES, ORDER -> 2;
            case ADJUST, CANCEL -> 1;
        };
        if (!equipped(p)) {
            ORDERS.clear(p);
            tell(p, "请先在向导栏佩戴小蘸酱。");
            return 0;
        }
        try {
            switch (action) {
                case STATUS -> contents(p);
                case ATTRIBUTES, ADJUST -> {
                    if (value < 0 || value > 1) return 0;
                    var result = action == Action.ADJUST ? GuideAttributes.set(p, key, value) : null;
                    var snapshot = GuideAttributes.snapshot(p);
                    if (result != null) snapshot.putString("message", result.message());
                    var data = new CompoundTag();
                    data.put("attributes", snapshot);
                    EndSustainNetwork.sendGuide(p, data);
                    return result == null || result.accepted() ? 1 : 0;
                }
                case TAKE, COMPRESS -> {
                    if (action == Action.TAKE && (value != Math.floor(value) || value < 0 || value >= GuideFood.CAPACITY)) return 0;
                    int before = GuideFood.contents(p).size();
                    tell(p, action == Action.COMPRESS ? GuideFood.compress(p, new Nearby(p)) : GuideFood.withdraw(p, (int) value));
                    contents(p);
                    return GuideFood.contents(p).size() != before ? 1 : 0;
                }
                case CRAFT -> {
                    ORDERS.clear(p);
                    int split = key.indexOf('|');
                    if (value == 0 && split < 0) value = 1;
                    if (value != Math.floor(value) || value < 1 || value > MAX_BATCHES
                            || filter != null && filter.sizeInBytes() > 24576) return 0;
                    var id = ResourceLocation.tryParse(key.substring(split + 1));
                    if (id == null || !ForgeRegistries.ITEMS.containsKey(id)) return 0;
                    var target = new ItemStack(ForgeRegistries.ITEMS.getValue(id));
                    if (target.isEmpty() || !target.isItemEnabled(p.level().enabledFeatures())) return 0;
                    // A client tag is only a matching filter, never part of a delivered stack.
                    if (filter != null && !filter.isEmpty()) target.setTag(filter.copy());
                    var proposal = GuideCraft.prepare(p, target, new Nearby(p), (int) value);
                    var response = new CompoundTag();
                    response.putString("request", key);
                    var flow = proposal.flow();
                    var display = flow == null ? null : flow.display();
                    if (display == null) {
                        response.putString("feedback", flow == null ? proposal.failure() : "合成流程过大，请减少批次。");
                    } else {
                        var quote = new Quote(target, (int) value, p.level().dimension().location(), flow);
                        response.putString("token", ORDERS.issue(p, now, quote));
                        response.put("flow", display);
                    }
                    EndSustainNetwork.sendGuide(p, response);
                    return display == null ? 0 : 1;
                }
                case ORDER -> {
                    var quote = ORDERS.consume(p, key, now);
                    if (value != 0 || filter != null || quote == null || !quote.dimension.equals(p.level().dimension().location())
                            || !quote.target.isItemEnabled(p.level().enabledFeatures())) {
                        return receipt(p, key, "委托已过期或已处理，请重新预览。", false);
                    }
                    var sources = new Nearby(p);
                    var fresh = GuideCraft.prepare(p, quote.target, sources, quote.batches);
                    if (!quote.flow.equals(fresh.flow())) return receipt(p, key, GuideCraft.CHANGED, false);
                    String message = fresh.execute().get();
                    return receipt(p, key, message, sources.committed());
                }
            }
            return 1;
        } catch (RuntimeException | LinkageError ex) {
            EndSustain.LOGGER.warn("小蘸酱处理 {} 时出错", action, ex);
            String error = "操作中止，请检查材料、设备和模组兼容性。";
            if (action == Action.CRAFT || action == Action.ORDER) return receipt(p, key, error, false);
            tell(p, error);
            return 0;
        }
    }

    private static int receipt(ServerPlayer p, String key, String message, boolean accepted) {
        var data = new CompoundTag();
        data.putString("request", key);
        data.putString("feedback", message);
        data.putBoolean("accepted", accepted);
        EndSustainNetwork.sendGuide(p, data);
        p.sendSystemMessage(Component.literal("[小蘸酱] " + message));
        return accepted ? 1 : 0;
    }

    @SubscribeEvent public static void logout(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) ORDERS.clear(p);
    }
    @SubscribeEvent public static void dimension(net.minecraftforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) ORDERS.clear(p);
    }

    /** The test harness drives the same code path as the buttons. Disabled outside QA. */
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        if (!Boolean.getBoolean("endsustain.guideQA")) return;
        var root = literal("endsustain_guide").requires(s -> s.hasPermission(2));
        for (var a : new Action[]{Action.STATUS, Action.COMPRESS})
            root.then(literal(a.name().toLowerCase(java.util.Locale.ROOT)).executes(c ->
                    handle(c.getSource().getPlayerOrException(), a, "", 0, null)));
        root.then(literal("craft").then(argument("id", ResourceLocationArgument.id()).executes(c ->
                handle(c.getSource().getPlayerOrException(), Action.CRAFT, ResourceLocationArgument.getId(c,"id").toString(), 0, null))
                .then(argument("batches", IntegerArgumentType.integer(1, MAX_BATCHES)).executes(c ->
                        handle(c.getSource().getPlayerOrException(), Action.CRAFT, ResourceLocationArgument.getId(c,"id").toString(),
                                IntegerArgumentType.getInteger(c,"batches"), null)))));
        for (var action : new Action[]{Action.ORDER, Action.CANCEL}) {
            root.then(literal(action.name().toLowerCase(java.util.Locale.ROOT)).executes(c -> {
                var p = c.getSource().getPlayerOrException();
                return handle(p, action, ORDERS.current(p), 0, null);
            }));
        }
        root.then(literal("take").then(argument("slot", IntegerArgumentType.integer(0)).executes(c ->
                handle(c.getSource().getPlayerOrException(), Action.TAKE, "", IntegerArgumentType.getInteger(c,"slot"), null))));
        root.then(literal("adjust").then(argument("id", ResourceLocationArgument.id()).then(argument("ratio", DoubleArgumentType.doubleArg(0,1)).executes(c ->
                handle(c.getSource().getPlayerOrException(), Action.ADJUST, ResourceLocationArgument.getId(c,"id").toString(),
                        DoubleArgumentType.getDouble(c,"ratio"), null)))));
        root.then(literal("reset").executes(c -> handle(c.getSource().getPlayerOrException(), Action.ADJUST, "", 1, null)));
        event.getDispatcher().register(root);
    }
}
