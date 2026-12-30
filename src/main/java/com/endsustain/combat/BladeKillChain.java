package com.endsustain.combat;

import com.endsustain.EndSustain;
import com.endsustain.config.EndSustainConfig;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** A 命中快照 → B 受伤参数 → C 最终伤害 → D 仅对仍存活的原实例升级结算。 */
@Mod.EventBusSubscriber(modid = EndSustain.MOD_ID)
public final class BladeKillChain {
    private record Hit(ServerLevel level, ServerPlayer player, DamageSource source) {}
    private static final Map<LivingEntity, Hit> HITS = new IdentityHashMap<>();

    private BladeKillChain() {}

    private static boolean eligible(ServerPlayer player, LivingEntity target) {
        if (target == player || player.isSpectator() || player.isRemoved() || target.isRemoved()
                || player.level() != target.level() || TrueKillUtil.isWhitelisted(target)
                || TrueKillUtil.isPending(target) || target.deathTime > 0 || target.isDeadOrDying()) return false;
        return !(target instanceof Player other) || (!other.isCreative() && !other.isSpectator()
                && player.canHarmPlayer(other) && player.serverLevel().getServer().isPvpAllowed());
    }

    /** 只从已到达 hurt 调用点的攻击或真实弹体碰撞登记；不在攻击意图事件中处决。 */
    public static void capture(Entity victim, DamageSource source) {
        if (!(victim instanceof LivingEntity target) || !(target.level() instanceof ServerLevel level)
                || !level.getServer().isSameThread() || !(source.getEntity() instanceof ServerPlayer player)
                || HITS.containsKey(target)) return;
        var kind = BladeDamagePolicy.sourceKind(source);
        if (kind == BladeDamagePolicy.SourceKind.NONE || !BladeDamagePolicy.armed(player, BladeDamagePolicy.sourceStack(source))
                || !eligible(player, target)) return;
        HITS.put(target, new Hit(level, player, source));
        KillChainMonitor.logTargetState("BLADE_A", target, "kind=" + kind);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onHurt(LivingHurtEvent event) {
        // 包括横扫和其他使用标准武器伤害源的真实命中。
        capture(event.getEntity(), event.getSource());
        if (event.getEntity() instanceof ServerPlayer victim && victim.serverLevel().getServer().isSameThread()
                && EndSustainConfig.KICK_PLAYERS_ON_OVERFLOW.get()) {
            Hit hit = HITS.get(victim);
            if (hit != null && hit.player == event.getSource().getEntity()
                    && hit.source.getDirectEntity() == event.getSource().getDirectEntity()) {
                event.setCanceled(true);
                HITS.remove(victim);
                TrueKillUtil.forceKill(victim, hit.source, hit.player, BladeDamagePolicy.LETHAL_DAMAGE, true);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDamage(LivingDamageEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        Hit hit = HITS.get(event.getEntity());
        if (hit == null || hit.player != event.getSource().getEntity()
                || hit.source.getDirectEntity() != event.getSource().getDirectEntity()
                || BladeDamagePolicy.sourceKind(event.getSource()) == BladeDamagePolicy.SourceKind.NONE) return;
        float before = event.getAmount();
        if (before != BladeDamagePolicy.LETHAL_DAMAGE) {
            event.setAmount(BladeDamagePolicy.LETHAL_DAMAGE);
            KillChainMonitor.log("BLADE_C id=" + event.getEntity().getId() + " before=" + before);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        Hit hit = HITS.get(event.getEntity());
        if (hit != null && hit.player == event.getSource().getEntity()
                && hit.source.getDirectEntity() == event.getSource().getDirectEntity()) {
            event.setCanceled(false);
        }
    }

    static void clear() { HITS.clear(); }

    static void finishHits(MinecraftServer server) {
        if (HITS.isEmpty()) return;
        for (LivingEntity target : List.copyOf(HITS.keySet())) {
            Hit hit = HITS.remove(target);
            if (hit == null || hit.level.getServer() != server || target.level() != hit.level
                    || hit.level.getEntity(target.getUUID()) != target || hit.level.getEntity(target.getId()) != target) continue;
            try {
                if (!eligible(hit.player, target) || target.getHealth() <= 0
                        || target instanceof TerminalDeathStateAccess state && state.endsustain$deathTransactionStarted()) continue;
                KillChainMonitor.logTargetState("BLADE_D", target, "survived=true");
                TrueKillUtil.forceKill(target, hit.source, hit.player, BladeDamagePolicy.LETHAL_DAMAGE, true);
            } catch (RuntimeException | LinkageError failure) {
                EndsustainTerminal.failed(target, "溢出复核", failure);
            }
        }
    }
}
