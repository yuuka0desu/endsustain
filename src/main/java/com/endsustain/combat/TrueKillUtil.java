package com.endsustain.combat;

import com.endsustain.EndSustain;
import com.endsustain.config.EndSustainConfig;
import com.endsustain.entity.boss.FinaleEndsustainEntity;
import com.endsustain.entity.companion.SmallZhanjiangCompanionEntity;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

public final class TrueKillUtil {
    public static final String TERMINAL_STATE_KEY = "EndsustainTerminalState";
    // Server thread only. A respawned player can share both UUID and entity id with the retired instance.
    private static final Map<LivingEntity, Pending> PENDING = new IdentityHashMap<>();
    private record Pending(ServerLevel level, DamageSource source, DeathProgress progress,
                           TerminalDeathStateAccess access) {}

    private TrueKillUtil() {}

    public static boolean isWhitelisted(LivingEntity target) {
        var key = ForgeRegistries.ENTITY_TYPES.getKey(target.getType());
        return (target instanceof SmallZhanjiangCompanionEntity || target instanceof FinaleEndsustainEntity)
                && key != null && EndSustain.MOD_ID.equals(key.getNamespace());
    }

    public static void forceKill(LivingEntity target, DamageSource source, LivingEntity attacker,
                                 float damage, boolean kickPlayer) {
        if (!(target.level() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || target.isRemoved() || isPending(target) || isWhitelisted(target)
                || !(target instanceof TerminalDeathStateAccess access) || access.endsustain$isStarfallDeath()) return;
        if (target instanceof ServerPlayer player) {
            if (kickPlayer && EndSustainConfig.KICK_PLAYERS_ON_OVERFLOW.get() && player.connection != null) {
                player.connection.disconnect(Component.literal("终焉之刃的溢出伤害已将你驱逐。"));
                return;
            }
            if (access.endsustain$deathTransactionStarted() || !player.isAlive()) return;
            try {
                EndsustainTerminal.begin(target, source, attacker, access, damage);
            } finally {
                // ServerPlayer.die does not set LivingEntity.dead. Only the actual death hook is authoritative.
                if (!access.endsustain$terminalEventStarted()) {
                    access.endsustain$setTerminal(false);
                    EndSustain.LOGGER.warn("玩家未进入原版死亡流程，不补发死亡包或复制背包：{}", target.getUUID());
                }
            }
            return;
        }
        var profile = DeathInspection.of(target.getClass());
        PENDING.put(target, new Pending(level, source, new DeathProgress(profile), access));
        try {
            if (profile.premarksDead()) access.endsustain$watchPrematureDeath();
            KillChainMonitor.log("终焉分析 id=" + target.getId() + " " + profile);
            EndsustainTerminal.begin(target, source, attacker, access, damage);
        } catch (RuntimeException | LinkageError ex) {
            EndsustainTerminal.failed(target, "首次死亡", ex);
        } finally {
            if (!indexed(level, target)) cancelPending(target);
        }
    }

    private static boolean indexed(ServerLevel level, LivingEntity target) {
        return level.getEntity(target.getUUID()) == target || level.getEntity(target.getId()) == target;
    }

    public static boolean isPending(LivingEntity target) {
        return EndsustainTerminal.isMarked(target) || PENDING.containsKey(target);
    }

    public static void cancelPending(LivingEntity target) {
        Pending entry = PENDING.remove(target);
        if (entry != null) entry.access.endsustain$setTerminal(false);
    }

    public static void clearAll() {
        BladeKillChain.clear();
        for (var pending : PENDING.values()) pending.access.endsustain$setTerminal(false);
        PENDING.clear();
    }

    public static void tickPendingDeaths(MinecraftServer server) {
        BladeKillChain.finishHits(server);
        if (PENDING.isEmpty()) return;
        // Death/loot callbacks can start another transaction during this iteration.
        for (LivingEntity target : List.copyOf(PENDING.keySet())) {
            Pending entry = PENDING.get(target);
            if (entry == null || entry.level.getServer() != server) continue;
            var access = entry.access;
            if (target.level() != entry.level || !indexed(entry.level, target)) {
                KillChainMonitor.log("BLADE_FINISHED id=" + target.getId() + " event=" + access.endsustain$terminalEventStarted()
                        + " loot=" + access.endsustain$terminalLootStarted());
                cancelPending(target);
                continue;
            }
            boolean advanced = target.getEntityData() instanceof TerminalDataAccess data && data.endsustain$takeProgress();
            var next = entry.progress.observe(true, target.isRemoved(),
                    access.endsustain$deathTransactionStarted() && !access.endsustain$prematureDeath(),
                    access.endsustain$terminalLootStarted(), target.deathTime, advanced);
            try {
                if (!access.endsustain$terminalEventStarted() && entry.source.getEntity() instanceof ServerPlayer player
                        && !player.isRemoved() && player.level() == entry.level) target.setLastHurtByPlayer(player);
                if (next != DeathProgress.Step.WAIT) KillChainMonitor.log("终焉结算 id=" + target.getId()
                        + " step=" + next + " event=" + access.endsustain$terminalEventStarted()
                        + " loot=" + access.endsustain$terminalLootStarted() + " timer=" + target.deathTime);
                switch (next) {
                    case FINISHED -> cancelPending(target);
                    case WAIT -> { /* A progressing death animation owns its own loot and removal. */ }
                    case BASE_DEATH -> access.endsustain$runBaseDeath(entry.source);
                    case REMOVE, UNLINK -> EndsustainTerminal.finishRemoval(target, next == DeathProgress.Step.UNLINK);
                    case FAILED -> {
                        EndSustain.LOGGER.error("终焉移除未获世界索引确认：{} / {}", target.getType(), target.getUUID());
                        cancelPending(target);
                    }
                }
            } catch (RuntimeException | LinkageError ex) {
                EndsustainTerminal.failed(target, next.name(), ex);
            }
            if (next != DeathProgress.Step.WAIT && !indexed(entry.level, target)) cancelPending(target);
        }
    }
}
