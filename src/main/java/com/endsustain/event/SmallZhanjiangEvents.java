package com.endsustain.event;

import com.endsustain.EndSustain;
import com.endsustain.effect.ModEffects;
import com.endsustain.entity.ModEntities;
import com.endsustain.entity.companion.SmallZhanjiangCompanionEntity;
import com.endsustain.item.ModItems;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import top.theillusivec4.curios.api.CuriosApi;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

@Mod.EventBusSubscriber(modid = EndSustain.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SmallZhanjiangEvents {
    private static final UUID CURIO_SLOT = UUID.fromString("0f6e1d13-61e6-473c-94ce-d25db9d62491");
    private static final UUID BACK_SLOT = UUID.fromString("2ab076b4-2a2c-4351-a9bd-80528c561625");
    private static final UUID BELT_SLOT = UUID.fromString("f174b985-d31a-47e0-bbab-d1d710794de5");
    public static final String ACTIVE = "SmallZhanjiangActive";
    private static final String COMPANION = "SmallZhanjiangCompanion";
    private static final String FIRST_SPAWN_GIFT = "EndsustainReceivedFirstSmallZhanjiang";
    private static final String FIRST_SPAWN_GIFT_VERSION = "EndsustainFirstSmallZhanjiangGiftVersion";
    private static final int CURRENT_GIFT_VERSION = 2;
    private static final Set<UUID> INITIALIZED_SESSIONS = new HashSet<>();

    private SmallZhanjiangEvents() {}

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.player.level().isClientSide
                || !(event.player instanceof ServerPlayer player)) return;
        if (!player.isAlive() || player.isRemoved()) {
            discardCompanion(player, player.serverLevel());
            return;
        }
        grantFirstSpawnGift(player);
        // 在饰品回调全部结束后只读一次实际功能槽；背包、装饰槽和残留的增益均不算佩戴。
        boolean equipped = CuriosApi.getCuriosInventory(player).map(handler ->
                handler.getStacksHandler("guide").map(guide -> {
                    var stacks = guide.getStacks();
                    for (int i = 0; i < stacks.getSlots(); i++) {
                        if (stacks.getStackInSlot(i).is(ModItems.SMALL_ZHANJIANG.get())) return true;
                    }
                    return false;
                }).orElse(false)).orElse(false);
        // 瞬时栏位修饰符不会跨登录保留；每次新会话必须重建一次。
        if (INITIALIZED_SESSIONS.add(player.getUUID()) || equipped != player.getPersistentData().getBoolean(ACTIVE)) {
            setExtraSlots(player, equipped);
            player.getPersistentData().putBoolean(ACTIVE, equipped);
        }
        updateCompanion(player, equipped);
        if (equipped && player.tickCount % 20 == 0) com.endsustain.progress.FinalePathProgress.scanInventory(player);
    }

    private static void setExtraSlots(ServerPlayer player, boolean add) {
        CuriosApi.getCuriosInventory(player).ifPresent(handler -> {
            if (add) {
                handler.addTransientSlotModifier("curio", CURIO_SLOT, "小蘸酱额外栏位", 1.0D, AttributeModifier.Operation.ADDITION);
                handler.addTransientSlotModifier("back", BACK_SLOT, "小蘸酱额外栏位", 1.0D, AttributeModifier.Operation.ADDITION);
                handler.addTransientSlotModifier("belt", BELT_SLOT, "小蘸酱额外栏位", 1.0D, AttributeModifier.Operation.ADDITION);
            } else {
                handler.removeSlotModifier("curio", CURIO_SLOT);
                handler.removeSlotModifier("back", BACK_SLOT);
                handler.removeSlotModifier("belt", BELT_SLOT);
            }
        });
    }

    public static boolean isBound(Player player, SmallZhanjiangCompanionEntity companion) {
        var data = player.getPersistentData();
        return player.getUUID().equals(companion.getOwnerUuid()) && data.hasUUID(COMPANION)
                && companion.getUUID().equals(data.getUUID(COMPANION));
    }

    private static SmallZhanjiangCompanionEntity boundCompanion(ServerPlayer player, ServerLevel level) {
        var data = player.getPersistentData();
        if (!data.hasUUID(COMPANION)) return null;
        Entity entity = level.getEntity(data.getUUID(COMPANION));
        if (entity instanceof SmallZhanjiangCompanionEntity companion && !companion.isRemoved()
                && isBound(player, companion)) return companion;
        // 失效或指向其他玩家时只解除自己的引用，不动对方的实体。
        data.remove(COMPANION);
        return null;
    }

    private static void updateCompanion(ServerPlayer player, boolean equipped) {
        ServerLevel level = player.serverLevel();
        SmallZhanjiangCompanionEntity companion = boundCompanion(player, level);
        if (companion == null) {
            if (!equipped) return;
            companion = new SmallZhanjiangCompanionEntity(ModEntities.SMALL_ZHANJIANG_COMPANION.get(), level);
            companion.startFlight(player);
            if (level.addFreshEntity(companion)) {
                player.getPersistentData().putUUID(COMPANION, companion.getUUID());
            }
            return;
        }
        // 一次玩家 tick 只推进一步；保留绑定直到真正飞离，以便中途重新佩戴。
        companion.advanceFlight(player, equipped);
        if (companion.isRemoved() && isBound(player, companion)) player.getPersistentData().remove(COMPANION);
    }

    private static void discardCompanion(ServerPlayer player, ServerLevel level) {
        SmallZhanjiangCompanionEntity companion = boundCompanion(player, level);
        if (companion == null) return;
        player.getPersistentData().remove(COMPANION);
        companion.discard();
    }

    @SubscribeEvent
    public static void onPickup(net.minecraftforge.event.entity.player.EntityItemPickupEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            com.endsustain.progress.FinalePathProgress.witness(player, event.getItem().getItem());
        }
    }

    private static void grantFirstSpawnGift(ServerPlayer player) {
        if (player.tickCount < 40
                || player.getPersistentData().getInt(FIRST_SPAWN_GIFT_VERSION) >= CURRENT_GIFT_VERSION) return;
        boolean alreadyOwned = player.getInventory().contains(new ItemStack(ModItems.SMALL_ZHANJIANG.get()))
                || CuriosApi.getCuriosInventory(player)
                .map(handler -> handler.findFirstCurio(ModItems.SMALL_ZHANJIANG.get()).isPresent()).orElse(false);
        if (!alreadyOwned) {
            ItemStack gift = new ItemStack(ModItems.SMALL_ZHANJIANG.get());
            boolean inserted = player.getInventory().add(gift);
            if (!inserted && !gift.isEmpty()) player.drop(gift, false);
            EndSustain.LOGGER.info("首次出生小蘸酱已发放给 {}，放入背包={}",
                    player.getGameProfile().getName(), inserted);
            player.sendSystemMessage(Component.literal("小蘸酱来到了你的身边。"));
        }
        player.getPersistentData().putBoolean(FIRST_SPAWN_GIFT, true);
        player.getPersistentData().putInt(FIRST_SPAWN_GIFT_VERSION, CURRENT_GIFT_VERSION);
        player.inventoryMenu.broadcastChanges();
    }

    @SubscribeEvent
    public static void onLogout(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        INITIALIZED_SESSIONS.remove(player.getUUID());
        discardCompanion(player, player.serverLevel());
    }

    @SubscribeEvent
    public static void onDimensionChange(net.minecraftforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        ServerLevel previous = player.serverLevel().getServer().getLevel(event.getFrom());
        if (previous != null) discardCompanion(player, previous);
    }

    @SubscribeEvent
    public static void onClone(net.minecraftforge.event.entity.player.PlayerEvent.Clone event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        INITIALIZED_SESSIONS.remove(player.getUUID());
        if (event.getOriginal() instanceof ServerPlayer original) discardCompanion(original, original.serverLevel());
        var old = event.getOriginal().getPersistentData();
        player.getPersistentData().putBoolean(FIRST_SPAWN_GIFT, old.getBoolean(FIRST_SPAWN_GIFT));
        player.getPersistentData().putInt(FIRST_SPAWN_GIFT_VERSION, old.getInt(FIRST_SPAWN_GIFT_VERSION));
        player.getPersistentData().putInt(com.endsustain.progress.FinalePathProgress.WITNESS,
                old.getInt(com.endsustain.progress.FinalePathProgress.WITNESS));
        player.getPersistentData().putInt(com.endsustain.progress.FinalePathProgress.TIER,
                old.getInt(com.endsustain.progress.FinalePathProgress.TIER));
        for (int i = 0; i < 6; i++) {
            String key = "EndsustainFinaleSkillCooldown" + i;
            player.getPersistentData().putLong(key, old.getLong(key));
        }
        player.getPersistentData().putLong(com.endsustain.progress.FinaleActiveSkills.DODGE_UNTIL,
                old.getLong(com.endsustain.progress.FinaleActiveSkills.DODGE_UNTIL));
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void modifyDamage(LivingHurtEvent event) {
        if (event.getEntity() instanceof ServerPlayer victim) {
            float reduction = com.endsustain.progress.FinalePathProgress.reductionForTier(
                    victim.getPersistentData().getInt(com.endsustain.progress.FinalePathProgress.TIER));
            if (reduction > 0) event.setAmount(event.getAmount() * (1.0F - reduction));
        }
        var protection = event.getEntity().getEffect(ModEffects.FINALE_PROTECTION.get());
        if (protection != null) {
            float reduction = Math.min(0.10F * (protection.getAmplifier() + 1), 0.60F);
            event.setAmount(event.getAmount() * (1.0F - reduction));
        }
        Entity source = event.getSource().getEntity();
        if (source instanceof Player player) {
            var blessing = player.getEffect(ModEffects.FINALE_BLESSING.get());
            if (blessing != null) {
                float bonus = Math.min(0.10F * (blessing.getAmplifier() + 1), 1.20F);
                event.setAmount(event.getAmount() * (1.0F + bonus));
            }
        }
    }
}
