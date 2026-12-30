package com.endsustain.combat;

import com.endsustain.EndSustain;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** Inspect only the loaded entity's overrides of the vanilla contract. No class rewriting or field guessing. */
public final class EndsustainTerminal {
    private EndsustainTerminal() {}

    public static boolean isMarked(LivingEntity entity) {
        return entity instanceof TerminalDeathStateAccess access && access.endsustain$isTerminal();
    }

    static void begin(LivingEntity target, DamageSource source, LivingEntity attacker, TerminalDeathStateAccess access) {
        access.endsustain$setTerminal(true);
        if (access.endsustain$deathTransactionStarted()) return;
        if (attacker instanceof Player player) target.setLastHurtByPlayer(player);
        // Commit only the vanilla HP slot. Do not simulate a death by lying in getHealth().
        access.endsustain$zeroTerminalHealth();
        if (!target.isRemoved() && !access.endsustain$deathTransactionStarted()) target.die(source);
    }

    static void finishRemoval(LivingEntity target, boolean direct) {
        if (target instanceof ServerPlayer) throw new IllegalArgumentException("Players must respawn normally");
        if (!direct && !target.isRemoved()) {
            target.remove(Entity.RemovalReason.KILLED);
            return;
        }
        // The final vanilla method detaches passengers and calls the level manager, unlike a raw flag write.
        target.setRemoved(Entity.RemovalReason.KILLED);
        target.invalidateCaps();
    }

    static void failed(LivingEntity target, String stage, Throwable cause) {
        EndSustain.LOGGER.warn("终焉结算 {} 未完成：{} / {}", stage, target.getType(), target.getUUID(), cause);
    }
}
