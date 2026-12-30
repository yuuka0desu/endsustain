package com.endsustain.combat;

import com.endsustain.entity.boss.FinaleEndsustainEntity;
import com.endsustain.entity.boss.FinaleSpells;
import com.endsustain.entity.boss.QunUEntity;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** Only for the boss's own confirmed hits. Never applies a global terminal tag. */
public final class FinaleDamage {
    private FinaleDamage() {}
    public static final double CUT=.12, WAVE=.08, PIERCE=.06, SERVANT=.025, CLEAVE=.60;

    /** Attribute each hit independently. Shared vanilla mob/arrow/magic sources must stay unchanged. */
    public static boolean fromBoss(DamageSource source) {
        var attacker=source.getEntity();
        var direct=source.getDirectEntity();
        if (attacker instanceof FinaleEndsustainEntity || direct instanceof FinaleEndsustainEntity) return true;
        if (attacker instanceof Player) return false;
        if (attacker instanceof QunUEntity summon && summon.getOwnerBoss()!=null
                && summon.level() instanceof ServerLevel level && level.getServer().isSameThread()
                && level.getEntity(summon.getOwnerBoss()) instanceof FinaleEndsustainEntity) return true;
        if (direct instanceof Projectile shot && shot.getOwner() instanceof FinaleEndsustainEntity) return true;
        return FinaleSpells.tracked(direct)!=null || attacker!=direct && FinaleSpells.tracked(attacker)!=null;
    }

    public static boolean percent(FinaleEndsustainEntity boss, LivingEntity victim, double fraction) {
        return deduct(boss,victim,victim.getMaxHealth()*fraction);
    }
    public static boolean deduct(FinaleEndsustainEntity boss, LivingEntity victim, double amount) {
        if (!(boss.level() instanceof ServerLevel) || boss.level()!=victim.level() || victim==boss
                || !boss.isAlive() || !victim.isAlive() || victim.isRemoved() || victim.isSpectator()
                || victim instanceof Player p && p.isCreative() || !Double.isFinite(amount) || amount<=0) return false;
        return ((TerminalDeathStateAccess)victim).endsustain$deductHealth(boss.damageSources().mobAttack(boss),
                (float)Math.min(Float.MAX_VALUE,amount));
    }
    // Applying 1% once per actual damage component gives 1% of the sum, including multi-hit spells.
    public static boolean spellBonus(FinaleEndsustainEntity boss,LivingEntity target,float component) {
        return deduct(boss,target,component*.01);
    }
}
