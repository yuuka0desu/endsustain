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

    static void begin(LivingEntity target, DamageSource source, LivingEntity attacker,
                      TerminalDeathStateAccess access, float damage) {
        if (access.endsustain$deathTransactionStarted() || target.isDeadOrDying()) return;
        access.endsustain$setTerminal(true);
        access.endsustain$setTerminalSource(source);
        if (attacker instanceof Player player) target.setLastHurtByPlayer(player);
        target.setLastHurtByMob(attacker);
        target.invulnerableTime = 0;
        target.setAbsorptionAmount(0F);

        // L0/L1：原攻击已经走过伤害管道。仅对幸存者锁定本次事务，不重放原攻击。
        if (!(target instanceof ServerPlayer)) {
            // L2：保留原攻击者和直接来源，给目标一次通过原版伤害完成结算的机会。
            DamageSource fallback = new DamageSource(target.damageSources().genericKill().typeHolder(),
                    source.getDirectEntity(), attacker);
            try {
                target.hurt(fallback, BladeDamagePolicy.sanitize(damage));
            } catch (RuntimeException | LinkageError failure) {
                failed(target, "L2", failure);
            }
            if (target.isRemoved() || access.endsustain$deathTransactionStarted()
                    || access.endsustain$terminalEventStarted() || target.isDeadOrDying() || target.deathTime > 0) return;
        }

        // L3：独立血量与原版槽分开处理。只发起一次死亡，之后由演出和看门狗接管。
        float remaining = target.getHealth();
        if (Float.isFinite(remaining) && remaining > 0) target.getCombatTracker().recordDamage(source, remaining);
        access.endsustain$zeroTerminalHealth();
        KillChainMonitor.logTargetState("BLADE_L3", target, null);
        if (!target.isRemoved() && !access.endsustain$deathTransactionStarted()
                && !access.endsustain$terminalEventStarted()) target.die(source);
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
