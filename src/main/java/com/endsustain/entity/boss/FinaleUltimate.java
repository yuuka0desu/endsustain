package com.endsustain.entity.boss;

import com.endsustain.combat.TimeStopManager;
import com.endsustain.network.EndSustainNetwork;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import com.endsustain.combat.FinaleDamage;
import net.minecraft.world.phys.Vec3;
import static com.endsustain.entity.boss.FinaleSkill.*;

/** Both finishers start with a moving 60-frame prelude. Only the cleave owns a time stop. */
final class FinaleUltimate {
    private final FinaleEndsustainEntity boss;
    private final FinaleProjectiles shots;
    private ServerPlayer target;
    private Vec3 forward,aim,exit;
    private int branch;
    private boolean effect;
    FinaleUltimate(FinaleEndsustainEntity boss,FinaleProjectiles shots) { this.boss=boss; this.shots=shots; }

    void begin(ServerPlayer player,int debugBranch) {
        target=player;
        FinaleJumpLock.begin(boss,player);
        branch=debugBranch==THROW || debugBranch==CLEAVE ? debugBranch : FinaleSkill.branch(boss.getRandom().nextBoolean());
        approach();
    }
    private Vec3 safePoint(Vec3 desired) {
        for (int delta : new int[]{0,1,-1}) {
            Vec3 point=desired.add(0,delta,0);
            BlockPos feet=BlockPos.containing(point);
            if (boss.safeFooting(feet) && boss.level().getWorldBorder().isWithinBounds(feet)
                    && boss.level().noCollision(boss,boss.getBoundingBox().move(point.subtract(boss.position())))) return point;
        }
        return null;
    }
    private void approach() {
        FinaleModifiers.slow(target,boss.getUUID(),.01);
        Vec3 view=Vec3.directionFromRotation(0,target.getYRot());
        Vec3 front=safePoint(target.position().add(view.scale(2)));
        if (front!=null) {
            boss.setDeltaMovement(Vec3.ZERO);
            if (boss.distanceToSqr(front)>1.e-6) boss.teleportTo(front.x,front.y,front.z);
        }
        forward=target.position().subtract(boss.position()).multiply(1,0,1).normalize();
        face();
    }
    void face() {
        if (forward==null) return;
        float yaw=(float)-Math.toDegrees(Math.atan2(forward.x,forward.z));
        boss.setYRot(yaw); boss.yHeadRot=boss.yBodyRot=yaw;
    }
    boolean tick(ServerLevel level,int age) {
        if (target==null || !boss.validTarget(target)) return false;
        if (age<WINDUP) {
            approach();
            if (age%2==0) {
                double a=age*.32,r=1.22-.013*age;
                for (int sign : new int[]{1,-1}) level.sendParticles(ParticleTypes.END_ROD,
                        boss.getX()+sign*r*Math.cos(a),boss.getY()+.03*age,boss.getZ()+sign*r*Math.sin(a),1,0,0,0,0);
            }
            return true;
        }
        int tick=age-WINDUP;
        if (tick==0) {
            FinaleModifiers.release(boss.getUUID());
            if (boss.distanceToSqr(target)>16 || !boss.hasLineOfSight(target)) return false;
            aim=target.getBoundingBox().getCenter();
            var cast=boss.cast();
            int effectTicks=cast.tempo().branchTicks(frozen(branch) ? STOP : THROW_EFFECT);
            if (frozen(branch)) {
                exit=safePoint(target.position().add(forward.scale(2)));
                if (exit==null) return false;
                TimeStopManager.begin(level,boss,target,effectTicks);
            }
            boss.setCast(new FinaleCast(branch,cast.started(),boss.getY(),List.of(),cast.tempo()));
            EndSustainNetwork.ultimate(target,boss.getId(),branch==CLEAVE ? 2 : 1,effectTicks);
            effect=true;
            boss.playSound(SoundEvents.AMETHYST_BLOCK_RESONATE,2,.52f);
        }
        if (!effect) return true;
        face();
        if (branch==THROW) {
            // The aim is fixed at the end of the prelude. The victim is free to dodge the entire throw.
            if (tick==RELEASE) shots.throwBlade(level,forward,aim);
            if (tick>=THROW_EFFECT) endEffect();
        } else {
            if (tick==SLASH) {
                exit=safePoint(exit);
                if (exit==null || !boss.hasLineOfSight(target)) return false;
                Vec3 start=boss.position();
                boss.teleportTo(exit.x,exit.y,exit.z);
                boss.setDeltaMovement(Vec3.ZERO);
                for (int i=0;i<=22;i++) {
                    double t=i/22.; Vec3 p=start.lerp(exit,t);
                    level.sendParticles(ParticleTypes.CRIT,p.x,p.y+2.15-1.9*t,p.z,2,.05,.04,.05,.02);
                }
                boss.playSound(SoundEvents.PLAYER_ATTACK_SWEEP,2,.65f);
                FinaleDamage.percent(boss,target,FinaleDamage.CLEAVE);
            }
            if (tick>=STOP) endEffect();
        }
        return true;
    }
    private void endEffect() {
        if (!effect) return;
        effect=false;
        if (branch==CLEAVE) TimeStopManager.end(boss);
        if (target.connection!=null && !target.isRemoved()) EndSustainNetwork.ultimate(target,boss.getId(),0,0);
    }
    void cancel() {
        FinaleJumpLock.release(boss);
        endEffect();
        FinaleModifiers.release(boss.getUUID());
        target=null; forward=aim=exit=null;
    }
}
