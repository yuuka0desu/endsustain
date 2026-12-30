package com.endsustain.compat.goety;

import com.endsustain.EndSustain;
import com.endsustain.entity.boss.FinaleClaims;
import com.endsustain.entity.boss.FinaleEndsustainEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.EntityTravelToDimensionEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.PlayerMainInvWrapper;

import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Server-thread only. The overworld owns both the live receipts and the outstanding deliveries. */
@Mod.EventBusSubscriber(modid = EndSustain.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ClosingRitualReceipts extends SavedData {
    private record Encounter(UUID boss, UUID encounter) {}
    private record Receipt(UUID boss, UUID encounter, UUID caster, ListTag items) {
        Encounter key() { return new Encounter(boss, encounter); }

        FinaleClaims.Status register(MinecraftServer server) {
            return FinaleClaims.receipt(server, boss, encounter, caster, items.copy());
        }

        CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("Boss", boss);
            tag.putUUID("Encounter", encounter);
            tag.putUUID("Caster", caster);
            tag.put("Items", items.copy());
            return tag;
        }

        static Receipt load(CompoundTag tag) {
            ListTag items = tag.getList("Items", Tag.TAG_COMPOUND);
            if (!tag.hasUUID("Boss") || !tag.hasUUID("Encounter") || !tag.hasUUID("Caster") || items.isEmpty()) return null;
            return new Receipt(tag.getUUID("Boss"), tag.getUUID("Encounter"), tag.getUUID("Caster"), items.copy());
        }
    }

    // Indices always refer to the full extraction order, even for identical stacks. Never compact Items.
    private static final class Refund {
        final Receipt receipt;
        final BitSet remaining = new BitSet();
        final BitSet review = new BitSet();
        boolean verified; // Session only: a saved queue is not authority to deliver.

        Refund(Receipt receipt) { this.receipt = receipt; }

        CompoundTag save() {
            CompoundTag tag = receipt.save();
            tag.putIntArray("Remaining", remaining.stream().toArray());
            tag.putIntArray("Review", review.stream().toArray());
            return tag;
        }

        boolean restore(CompoundTag tag) {
            if (!tag.contains("Remaining", Tag.TAG_INT_ARRAY) || !tag.contains("Review", Tag.TAG_INT_ARRAY)) return false;
            for (int i : tag.getIntArray("Remaining")) {
                if (i < 0 || i >= receipt.items.size() || remaining.get(i)) return false;
                remaining.set(i);
            }
            for (int i : tag.getIntArray("Review")) {
                if (i < 0 || i >= receipt.items.size() || remaining.get(i) || review.get(i)) return false;
                review.set(i);
            }
            return !remaining.isEmpty() || !review.isEmpty();
        }
    }

    private final Map<UUID, Receipt> active = new HashMap<>();
    private final Map<Encounter, Refund> mail = new HashMap<>();
    private final ListTag quarantine = new ListTag();
    private final ListTag legacyPending = new ListTag();
    private boolean checkLoaded, delivering;

    // Only valid within the server tick. No entity references or incomplete summons go to disk.
    private record Finish(BlockPos pos, UUID caster, ItemStack activation, List<?> consumed, ListTag items) {}
    private Finish finishing;
    private final Map<FinaleEndsustainEntity, Finish> candidates = new IdentityHashMap<>();
    private final Set<UUID> transferring = new HashSet<>();
    private final Map<UUID, ResourceKey<Level>> portalTargets = new HashMap<>();

    static ClosingRitualReceipts get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(ClosingRitualReceipts::load,
                ClosingRitualReceipts::new, "endsustain_closing_rituals");
    }

    /** Phase hint before end-of-tick validation, not permission to refund. */
    public static boolean ritualProjection(FinaleEndsustainEntity boss) {
        if (!(boss.level() instanceof ServerLevel level) || !level.getServer().isSameThread()) return false;
        var data=get(level.getServer());
        return data.candidates.containsKey(boss) || data.matches(boss);
    }

    boolean awaiting(ItemStack activation) {
        return finishing != null && finishing.activation == activation;
    }

    void expect(BlockPos pos, UUID caster, ItemStack activation, List<?> consumed, ListTag items) {
        finishing = new Finish(pos, caster, activation, consumed, items);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void constructing(EntityEvent.EntityConstructing event) {
        if (!(event.getEntity() instanceof FinaleEndsustainEntity boss) || !(boss.level() instanceof ServerLevel level)
                || level.dimension() != Level.END || !level.getServer().isSameThread()) return;
        ClosingRitualReceipts data = get(level.getServer());
        Finish finish = data.finishing;
        // SummonRitual creates the mob synchronously AFTER shrink(1); stopRitual clears the
        // original consumedIngredients list on return. Capture identity before summon triggers run.
        if (finish == null || !finish.activation.isEmpty() || finish.consumed.isEmpty()) return;
        data.finishing = null;
        data.candidates.put(boss, finish);
    }

    private Refund confirm(FinaleEndsustainEntity boss) {
        Finish finish = candidates.remove(boss);
        if (finish == null || !(boss.level() instanceof ServerLevel level) || level.dimension() != Level.END
                || !boss.isAddedToWorld() || boss.isRemoved() || level.getEntity(boss.getUUID()) != boss
                || boss.getSpawnType() != MobSpawnType.MOB_SUMMONED) return null;
        // Ritual.prepareLivingEntityForSpawn uses float coordinates, even at the world border.
        BlockPos pos = finish.pos;
        if (boss.getX() != pos.getX() + 0.5F || boss.getY() != pos.getY() + 1.0F || boss.getZ() != pos.getZ() + 0.5F) return null;
        Receipt receipt = new Receipt(boss.getUUID(), boss.encounterId(), finish.caster, finish.items.copy());
        if (active.putIfAbsent(boss.getUUID(), receipt) != null) return null;
        setDirty();
        Refund refund = reconcile(level.getServer(), receipt);
        ClosingRitualCompat.confirmed(level, pos, finish.caster, boss);
        return refund;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void portalTravel(EntityTravelToDimensionEvent event) {
        if (!(event.getEntity() instanceof FinaleEndsustainEntity boss) || !(boss.level() instanceof ServerLevel level)
                || !level.getServer().isSameThread()) return;
        // Unlike teleportTo, vanilla portal travel adds the restored copy BEFORE removing the source.
        ClosingRitualReceipts data = get(level.getServer());
        if (data.matches(boss)) data.portalTargets.put(boss.getUUID(), event.getDimension());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void joining(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() || !(event.getEntity() instanceof FinaleEndsustainEntity boss)
                || !(event.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        ClosingRitualReceipts data = get(level.getServer());
        Receipt receipt = data.active.get(boss.getUUID());
        // UUID uniqueness in vanilla is per loaded level. Don't allow a fresh /summon to
        // impersonate even an unloaded ritual boss by copying BOTH identifiers into its NBT.
        if (receipt == null) {
            for (FinaleEndsustainEntity candidate : data.candidates.keySet()) {
                if (candidate != boss && candidate.getUUID().equals(boss.getUUID())) event.setCanceled(true);
            }
            return;
        }
        if (!receipt.encounter.equals(boss.encounterId()) || (data.portalTargets.get(boss.getUUID()) != level.dimension()
                && !data.transferring.remove(boss.getUUID()))) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void leaving(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof FinaleEndsustainEntity boss) || !(event.getLevel() instanceof ServerLevel level)
                || !level.getServer().isSameThread()) return;
        Entity.RemovalReason reason = boss.getRemovalReason();
        if (reason == null) return; // No longer tracked, not necessarily removed.
        ClosingRitualReceipts data = get(level.getServer());
        // An unsolicited detach must not consume the receipt before the server audit.
        if (reason.shouldDestroy() && (boss.isCombatDeathTailResolved() || boss.isDeviceExit())) data.forget(boss);
        else if (reason == Entity.RemovalReason.CHANGED_DIMENSION && data.matches(boss)) {
            // Entity.teleportTo removes the original immediately before adding the restored copy.
            if (data.portalTargets.remove(boss.getUUID()) == null) data.transferring.add(boss.getUUID());
        }
    }

    private boolean matches(FinaleEndsustainEntity boss) {
        Receipt receipt = active.get(boss.getUUID());
        return receipt != null && receipt.encounter.equals(boss.encounterId());
    }

    void forget(FinaleEndsustainEntity boss) {
        candidates.remove(boss);
        // A restored entity or an unavailable ledger must not erase a newer refund decision.
        if (matches(boss) && boss.level() instanceof ServerLevel level) {
            reconcile(level.getServer(), active.get(boss.getUUID()));
        }
    }

    boolean refund(FinaleEndsustainEntity boss) {
        if (!(boss.level() instanceof ServerLevel level) || !boss.hasRefundAuthority()) return false;
        // Also handle a permanent removal in the summon tick, after successful insertion.
        Refund refund = matches(boss) ? reconcile(level.getServer(), active.get(boss.getUUID())) : confirm(boss);
        if (refund == null) return false;
        deliver(level.getServer(), refund, true);
        return true;
    }

    private Refund reconcile(MinecraftServer server, Receipt receipt) {
        FinaleClaims.Status status = receipt.register(server);
        if (status == FinaleClaims.Status.ACTIVE || status == FinaleClaims.Status.UNAVAILABLE) return null;
        if (!active.remove(receipt.boss, receipt)) return null;
        transferring.remove(receipt.boss);
        portalTargets.remove(receipt.boss);
        setDirty(); // Consume the receipt before any inventory or message callbacks.
        if (status == FinaleClaims.Status.CLOSED) return null;
        if (status != FinaleClaims.Status.REFUND) {
            quarantine(receipt.save(), "凭证登记冲突或超限");
            return null;
        }
        Refund refund = new Refund(receipt);
        refund.remaining.set(0, receipt.items.size());
        refund.verified = true;
        if (mail.putIfAbsent(receipt.key(), refund) != null) {
            // Never refill a partially delivered encounter from a second copy of the receipt.
            quarantine(receipt.save(), "已有同场待领记录");
            return null;
        }
        return refund;
    }

    private static boolean available(MinecraftServer server, ServerPlayer player) {
        return player != null && !player.hasDisconnected() && player.isAlive() && !player.isRemoved()
                && server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private void deliver(MinecraftServer server, Refund refund, boolean notify) {
        Receipt receipt = refund.receipt;
        if (delivering || refund.remaining.isEmpty() || mail.get(receipt.key()) != refund) return;
        ServerPlayer player = server.getPlayerList().getPlayer(receipt.caster);
        if (!available(server, player)) return;
        if (!refund.verified) {
            FinaleClaims.Status status = receipt.register(server);
            if (status == FinaleClaims.Status.UNAVAILABLE || status == FinaleClaims.Status.ACTIVE) return;
            if (status != FinaleClaims.Status.REFUND) {
                mail.remove(receipt.key());
                quarantine(refund.save(), "待领与账本裁定不符：" + status);
                return;
            }
            refund.verified = true;
        }
        // Inventory sync may trigger other game events. A nested refund can enqueue, but not deliver twice.
        delivering = true;
        try {
            PlayerMainInvWrapper inventory = new PlayerMainInvWrapper(player.getInventory());
            // Each entry represents one extracted unit. Unlike Inventory.add, this does not void
            // items in creative mode. Retain unresolved mod items and full-inventory remainders.
            for (int i = refund.remaining.nextSetBit(0); i >= 0; i = refund.remaining.nextSetBit(i + 1)) {
                if (!available(server, player)) break;
                ItemStack stack = ItemStack.of(receipt.items.getCompound(i).copy());
                if (stack.getCount() != 1 || !ItemHandlerHelper.insertItemStacked(inventory, stack.copy(), true).isEmpty()) continue;
                if (!available(server, player)) break;
                if (!claim(server, refund, i, player, inventory, stack)) break;
                notify = true;
            }
            if (refund.remaining.isEmpty()) {
                mail.remove(receipt.key());
                if (!refund.review.isEmpty()) quarantine.add(refund.save());
                setDirty();
            }
            if ((notify || player.tickCount <= 20) && available(server, player)) {
                int left = refund.remaining.cardinality(), review = refund.review.cardinality();
                String message = left > 0 ? "还有 " + left + " 件材料待领取，请留出背包空间，稍后将自动发放。" : "";
                if (review > 0) message += review + " 件材料需人工核对。";
                if (message.isEmpty()) message = "材料退款已处理。";
                player.sendSystemMessage(Component.literal("落幕仪式：" + message));
            }
        } finally {
            delivering = false;
        }
    }

    private boolean claim(MinecraftServer server, Refund refund, int index, ServerPlayer player,
                          PlayerMainInvWrapper inventory, ItemStack stack) {
        Receipt receipt = refund.receipt;
        FinaleClaims.Status status = FinaleClaims.refund(server, receipt.boss, receipt.encounter, receipt.caster,
                receipt.items.copy(), index, () -> {
                    // Go has persisted the grant. A reentrant save must already see an uncertain outcome.
                    if (!refund.remaining.get(index)) return false;
                    refund.remaining.clear(index);
                    refund.review.set(index);
                    setDirty();
                    return available(server, player) && ItemHandlerHelper.insertItemStacked(inventory, stack, false).isEmpty();
                });
        if (status == FinaleClaims.Status.UNAVAILABLE && !refund.review.get(index)) return false;
        refund.remaining.clear(index);
        if (status == FinaleClaims.Status.DELIVERED) {
            // Also covers a successful receipt replayed after a world or player rollback.
            refund.review.clear(index);
        } else {
            refund.review.set(index);
            EndSustain.LOGGER.warn("落幕仪式材料需人工核对，停止自动重发：boss={} encounter={} caster={} index={}",
                    receipt.boss, receipt.encounter, receipt.caster, index);
        }
        setDirty();
        return true;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void afterEndTick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.level instanceof ServerLevel level)
                || level.dimension() != Level.END) return;
        ClosingRitualReceipts data = get(level.getServer());
        data.finishing = null;
        // After cancellation/UUID insertion, but before the server's periodic save.
        if (!data.candidates.isEmpty()) List.copyOf(data.candidates.keySet()).forEach(data::confirm);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        ClosingRitualReceipts data = get(server);
        data.transferring.clear();
        data.portalTargets.clear();
        // A rolled-back receipt may be the only local evidence left after Go committed CHEATED.
        // Import old receipts without waiting for an entity load; retry disconnected/missing encounters slowly.
        if (data.checkLoaded || server.getTickCount() % 100 == 0) {
            data.checkLoaded = false;
            for (Receipt receipt : List.copyOf(data.active.values())) data.reconcile(server, receipt);
        }
        if (!data.mail.isEmpty() && server.getTickCount() % 20 == 0) {
            for (Refund refund : List.copyOf(data.mail.values())) data.deliver(server, refund, false);
        }
    }

    private void quarantine(CompoundTag tag, String reason) {
        quarantine.add(tag.copy());
        setDirty();
        EndSustain.LOGGER.warn("落幕仪式记录已隔离待核对：{} boss={} encounter={} caster={}", reason,
                tag.hasUUID("Boss") ? tag.getUUID("Boss") : null,
                tag.hasUUID("Encounter") ? tag.getUUID("Encounter") : null,
                tag.hasUUID("Caster") ? tag.getUUID("Caster") : null);
    }

    @Override
    public CompoundTag save(CompoundTag root) {
        ListTag receipts = new ListTag();
        for (Receipt receipt : active.values()) receipts.add(receipt.save());
        root.put("Receipts", receipts);
        ListTag refunds = new ListTag();
        for (Refund refund : mail.values()) refunds.add(refund.save());
        root.put("Refunds", refunds);
        root.put("Quarantine", quarantine.copy());
        root.put("LegacyPending", legacyPending.copy());
        root.remove("Pending");
        return root;
    }

    private static ClosingRitualReceipts load(CompoundTag root) {
        ClosingRitualReceipts data = new ClosingRitualReceipts();
        data.quarantine.addAll(root.getList("Quarantine", Tag.TAG_COMPOUND).copy());
        data.legacyPending.addAll(root.getList("LegacyPending", Tag.TAG_COMPOUND).copy());
        ListTag pending = root.getList("Pending", Tag.TAG_COMPOUND);
        if (!pending.isEmpty()) {
            // Old mail merged different encounters by caster. Neither ownership nor indices can be inferred.
            data.legacyPending.addAll(pending.copy());
            data.setDirty();
            EndSustain.LOGGER.warn("落幕仪式旧 Pending 缺少遭遇和原始下标，已隔离 {} 条供人工核对，不自动投递。", pending.size());
        }
        for (Tag entry : root.getList("Refunds", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) entry;
            Receipt receipt = Receipt.load(tag);
            if (receipt == null) {
                data.quarantine(tag, "待领缺少完整凭证");
                continue;
            }
            Refund refund = new Refund(receipt);
            if (!refund.restore(tag)) {
                data.quarantine(tag, "待领下标无效");
            } else if (refund.remaining.isEmpty()) {
                // A save from inside the final inventory callback can precede the acknowledgment.
                data.quarantine(tag, "投递结果待核对，原始下标：" + refund.review);
            } else if (data.mail.putIfAbsent(receipt.key(), refund) != null) {
                data.quarantine(tag, "待领场次重复");
            }
        }
        for (Tag entry : root.getList("Receipts", Tag.TAG_COMPOUND)) {
            CompoundTag tag = (CompoundTag) entry;
            Receipt receipt = Receipt.load(tag);
            if (receipt == null || data.mail.containsKey(receipt.key()) || data.active.putIfAbsent(receipt.boss, receipt) != null) {
                data.quarantine(tag, "凭证不完整或重复");
            }
        }
        data.checkLoaded = !data.active.isEmpty();
        return data;
    }
}
