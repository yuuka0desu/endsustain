package com.endsustain.entity.boss;

import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** The sole owner of combat navigation. A lost target never transfers an in-flight cast. */
public final class FinaleCombatGoal extends Goal {
    private final FinaleEndsustainEntity boss;
    private Player target;
    private int nextPath, side, switchAt;

    public FinaleCombatGoal(FinaleEndsustainEntity boss) {
        this.boss = boss;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override public boolean canUse() {
        if (!boss.canFight()) return false;
        target = boss.getTarget() instanceof Player p && boss.validTarget(p) ? p : boss.findNearestPlayerInFollowRange();
        return target != null;
    }
    @Override public boolean canContinueToUse() {
        return boss.canFight() && target == boss.getTarget() && boss.validTarget(target);
    }
    @Override public void start() {
        boss.setTarget(target);
        nextPath = 0;
        side = boss.getRandom().nextBoolean() ? 1 : -1;
        switchAt = boss.tickCount + 38;
    }
    @Override public void stop() {
        boss.getNavigation().stop();
        boss.combat().cancel();
        if (boss.getTarget() == target) boss.setTarget(null);
        target = null;
    }
    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() {
        if (!canContinueToUse()) return;
        var combat = boss.combat();
        if (combat.rooted()) {
            boss.getNavigation().stop();
            combat.faceAttack();
            nextPath = 0;
            return;
        }
        boss.getLookControl().setLookAt(target, 35, 35);
        if (boss.tickCount < nextPath) return;
        nextPath = boss.tickCount + 9;
        Vec3 diff = target.position().subtract(boss.position()).multiply(1,0,1);
        double distance = diff.length();
        var path = boss.getNavigation();
        boolean chase = !boss.hasLineOfSight(target) || distance>9 || distance<FinaleSkill.MELEE_RANGE && combat.closeIn(distance);
        if (chase && distance > 2.8) {
            if (path.moveTo(target, distance > 12 ? 1.12 : .94)) return;
        }
        if (boss.tickCount >= switchAt || path.isStuck()) {
            side = -side;
            switchAt = boss.tickCount + 32 + boss.getRandom().nextInt(20);
        }
        Vec3 forward = distance < .01 ? new Vec3(0,0,1) : diff.normalize();
        double advance = distance < 3 ? -2.4 : distance > 7 ? 1.7 : .15;
        double strafe = combat.current() == FinaleSkill.CROSSBOW ? 1.4 : 3.1;
        for (int i=0; i<2; i++) {
            Vec3 point = boss.position().add(forward.scale(advance)).add(forward.z*side*strafe,0,-forward.x*side*strafe);
            BlockPos feet = BlockPos.containing(point);
            if (boss.safeFooting(feet) && path.moveTo(point.x, point.y, point.z, strafe < 2 ? .42 : .72)) return;
            side = -side;
        }
        path.stop();
    }
}
