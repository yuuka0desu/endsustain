package com.endsustain.entity.boss;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** A cast owns its shots. Nothing survives interruption, dimension transfer or chunk save. */
final class FinaleProjectiles {
    private final FinaleEndsustainEntity boss;
    private final List<Entity> shots=new ArrayList<>();
    private Vec3 last,velocity=Vec3.ZERO;
    private int fired;
    FinaleProjectiles(FinaleEndsustainEntity boss) { this.boss=boss; }
    void clear() {
        for (var e:shots) if (!e.isRemoved()) e.discard();
        shots.clear(); last=null; velocity=Vec3.ZERO; fired=0;
    }
    int fired() { return fired; }
    private Vec3 muzzle(Vec3 forward,double right,double up,double reach) {
        return boss.position().add(forward.scale(reach)).add(-forward.z*right,up,forward.x*right);
    }
    void throwBlade(ServerLevel level,Vec3 forward,Vec3 aim) {
        Vec3 grip=muzzle(forward,.20342,1.23692,.55296);
        var blade=new EndsustainBladeEntity(boss,grip,aim);
        if (level.addFreshEntity(blade)) {
            shots.add(blade);
            boss.playSound(SoundEvents.TRIDENT_THROW,2,.78f);
            level.sendParticles(ParticleTypes.CRIT,grip.x,grip.y,grip.z,14,.1,.12,.1,.08);
        }
    }
    void track(Player target) {
        Vec3 pos=target.position();
        Vec3 step=last==null ? target.getDeltaMovement() : pos.subtract(last);
        last=pos;
        velocity=step.lengthSqr()>4 ? Vec3.ZERO : velocity.lerp(step,.65);
        if (target.onGround()) velocity=velocity.multiply(1,0,1);
        shots.removeIf(Entity::isRemoved);
    }
    void fire(ServerLevel level,ServerPlayer target,FinaleSkill skill,int age) {
        Vec3 forward=target.position().subtract(boss.position()).multiply(1,0,1).normalize();
        boolean rapid=skill==FinaleSkill.BARRAGE;
        Vec3 start=rapid ? muzzle(forward,.20342,1.18278,.63494) : skill.leftShot(age)
                ? muzzle(forward,-.45279,1.15856,.57064) : muzzle(forward,.45111,1.15856,.56600);
        Vec3 delta=target.getBoundingBox().getCenter().subtract(start);
        Vec3 aim=delta;
        // Re-evaluate flight time after leading the target. Air drag is .99, gravity .05 per tick.
        float rate=boss.cast().tempo().percent()/100f;
        float speed=(rapid ? 3.15f : 2f)*rate; // Match the accelerated warning lane and lead time.
        for (int i=0;i<4;i++) {
            double ticks=Math.min(24,Math.log(Math.max(.01,1-.01*aim.length()/speed))/Math.log(.99));
            double drop=5*(ticks-(1-Math.pow(.99,ticks))/.01);
            aim=delta.add(velocity.scale(ticks)).add(0,Math.max(0,drop),0);
        }
        Arrow arrow=new Arrow(level,boss) {
            @Override public boolean shouldBeSaved() { return false; }
            @Override protected boolean canHitEntity(Entity entity) {
                return entity instanceof ServerPlayer p && boss.validTarget(p) && super.canHitEntity(entity);
            }
            @Override protected void onHitBlock(BlockHitResult hit) { discard(); }
        };
        arrow.setPos(start);
        if (rapid) {
            arrow.addEffect(new MobEffectInstance(MobEffects.HEAL,1,255));
            arrow.setBaseDamage(arrow.getBaseDamage()/rate);
        } else arrow.setBaseDamage(boss.getAttributeValue(Attributes.ATTACK_DAMAGE)*skill.power/speed);
        arrow.setShotFromCrossbow(true);
        arrow.pickup=AbstractArrow.Pickup.DISALLOWED;
        arrow.shoot(aim.x,aim.y,aim.z,speed,.25f);
        if (level.addFreshEntity(arrow)) {
            shots.add(arrow); fired++;
            boss.playSound(SoundEvents.CROSSBOW_SHOOT,.75f,1.25f);
            level.sendParticles(rapid ? ParticleTypes.INSTANT_EFFECT : ParticleTypes.END_ROD,start.x,start.y,start.z,4,.08,.08,.08,.02);
        }
    }
}
