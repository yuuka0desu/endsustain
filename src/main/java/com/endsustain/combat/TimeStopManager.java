package com.endsustain.combat;

import com.endsustain.entity.boss.FinaleEndsustainEntity;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Per-caster stops. Packet handlers can also read this snapshot from Netty threads. */
public final class TimeStopManager {
    private static final Map<UUID,Stop> ACTIVE = new ConcurrentHashMap<>();
    private record Stop(ServerLevel level, ServerPlayer target, BlockPos center, long until) {}
    private TimeStopManager() {}

    public static void begin(ServerLevel level, Entity caster, ServerPlayer victim, int ticks) {
        ACTIVE.put(caster.getUUID(),new Stop(level,victim,victim.blockPosition(),level.getGameTime()+ticks));
        victim.stopUsingItem();
        victim.setDeltaMovement(Vec3.ZERO);
        victim.hurtMarked=true;
    }
    public static void end(Entity caster) { ACTIVE.remove(caster.getUUID()); }
    public static void clear() { ACTIVE.clear(); }
    public static boolean isFrozenPosition(Level level, BlockPos pos) {
        if (ACTIVE.isEmpty()) return false;
        for (var stop:ACTIVE.values()) if (level==stop.level && stop.center.distSqr(pos)<=16*16) return true;
        return false;
    }
    public static boolean isFrozen(Entity entity) {
        if (ACTIVE.isEmpty() || entity instanceof FinaleEndsustainEntity) return false;
        if (entity instanceof Player) {
            for (var stop:ACTIVE.values()) if (entity==stop.target && entity.level()==stop.level) return true;
            return false;
        }
        if (entity instanceof Projectile shot && shot.getOwner() instanceof FinaleEndsustainEntity) return false;
        return isFrozenPosition(entity.level(),entity.blockPosition());
    }
    public static void tick(MinecraftServer server) {
        if (ACTIVE.isEmpty()) return;
        ACTIVE.entrySet().removeIf(e -> {
            Stop s=e.getValue(); ServerPlayer p=s.target;
            if (server.getLevel(s.level.dimension())!=s.level || s.level.getGameTime()>=s.until || !p.isAlive()
                    || p.isRemoved() || p.level()!=s.level || p.isSpectator() || p.isCreative()
                    || !(s.level.getEntity(e.getKey()) instanceof FinaleEndsustainEntity boss) || !boss.isAlive()) return true;
            p.setDeltaMovement(Vec3.ZERO);
            return false;
        });
    }
}
