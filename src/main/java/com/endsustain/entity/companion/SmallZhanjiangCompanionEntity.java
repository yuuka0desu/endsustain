package com.endsustain.entity.companion;

import com.endsustain.event.SmallZhanjiangEvents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.util.GeckoLibUtil;

import java.util.UUID;

public class SmallZhanjiangCompanionEntity extends PathfinderMob implements GeoEntity {
    private static final EntityDimensions MARKER_DIMENSIONS = EntityDimensions.fixed(0.6F, 1.0F);
    private static final int FLIGHT_TICKS = 15;
    // 0 = 停在肩旁，15 = 远端。位置和客户端缩放共用同一进度，折返时不重播缩放。
    private static final EntityDataAccessor<Byte> DISTANCE_STEP =
            SynchedEntityData.defineId(SmallZhanjiangCompanionEntity.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Boolean> WAVING =
            SynchedEntityData.defineId(SmallZhanjiangCompanionEntity.class, EntityDataSerializers.BOOLEAN);
    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private UUID ownerUuid;
    private boolean exiting;
    private Vec3 flightFrom = Vec3.ZERO;
    private Vec3 exitTarget = Vec3.ZERO;
    private int segmentLength = FLIGHT_TICKS;
    private int actionTicks;
    private int nextActionTick;
    private int previousStep, currentStep;

    public SmallZhanjiangCompanionEntity(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setInvulnerable(true);
        setNoGravity(true);
        noPhysics = true;
        noCulling = true;
    }

    public static AttributeSupplier.Builder createAttributes() { return Mob.createMobAttributes(); }

    @Override public EntityDimensions getDimensions(Pose pose) { return MARKER_DIMENSIONS; }
    @Override public boolean canCollideWith(Entity entity) { return false; }

    @Override protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(DISTANCE_STEP, (byte) FLIGHT_TICKS);
        entityData.define(WAVING, false);
    }

    public UUID getOwnerUuid() { return ownerUuid; }

    @Override public void tick() {
        super.tick();
        clearFire();
        setAirSupply(getMaxAirSupply());
        setDeltaMovement(Vec3.ZERO);
        fallDistance = 0.0F;
        if (level() instanceof ServerLevel server) {
            Entity found = ownerUuid == null ? null : server.getEntity(ownerUuid);
            if (!(found instanceof Player owner) || !owner.isAlive() || !SmallZhanjiangEvents.isBound(owner, this)) {
                discard();
            }
        } else {
            previousStep = currentStep;
            currentStep = entityData.get(DISTANCE_STEP);
        }
    }

    public float flightScale(float partialTick) {
        float step = tickCount <= 1 ? entityData.get(DISTANCE_STEP) : Mth.lerp(partialTick, previousStep, currentStep);
        float t = step / FLIGHT_TICKS;
        return 1.0F - 0.92F * t * t * (3.0F - 2.0F * t);
    }

    public void startFlight(Player owner) {
        ownerUuid = owner.getUUID();
        flightFrom = ownerAnchor(owner).add(outward(owner));
        moveTo(flightFrom.x, flightFrom.y, flightFrom.z, owner.getYRot(), 0.0F);
    }

    // 只由服务端玩家 tick 末尾驱动。实体 tick 不再根据旧的装备状态拉回伴侣。
    public void advanceFlight(Player owner, boolean equipped) {
        int step = entityData.get(DISTANCE_STEP);
        if (equipped && step == 0) {
            moveToAnchor(owner, ownerAnchor(owner));
            tickRandomAction();
            return;
        }
        boolean shouldExit = !equipped;
        if (exiting != shouldExit) {
            exiting = shouldExit;
            flightFrom = position();
            segmentLength = exiting ? FLIGHT_TICKS - step : step;
            if (exiting) {
                entityData.set(WAVING, false);
                actionTicks = 0;
                exitTarget = flightFrom.add(outward(owner).scale(segmentLength / (double) FLIGHT_TICKS));
            }
        }
        step += exiting ? 1 : -1;
        if (step >= FLIGHT_TICKS) {
            discard();
            return;
        }
        entityData.set(DISTANCE_STEP, (byte) step);
        int remaining = exiting ? FLIGHT_TICKS - step : step;
        double t = 1.0D - remaining / (double) segmentLength;
        Vec3 target = exiting ? exitTarget : ownerAnchor(owner);
        moveToAnchor(owner, flightFrom.lerp(target, t * t * (3.0D - 2.0D * t)));
        if (step == 0) nextActionTick = tickCount + 50 + random.nextInt(50);
    }

    private void tickRandomAction() {
        if (actionTicks > 0 && --actionTicks == 0) entityData.set(WAVING, false);
        if (tickCount >= nextActionTick) {
            entityData.set(WAVING, true);
            actionTicks = 30;
            nextActionTick = tickCount + 80 + random.nextInt(160);
        }
    }

    private void moveToAnchor(Player owner, Vec3 point) {
        moveTo(point.x, point.y, point.z, owner.getYRot(), 0.0F);
    }

    private static Vec3 ownerAnchor(Player owner) {
        double yaw = Math.toRadians(owner.getYRot());
        return new Vec3(owner.getX() + Math.cos(yaw) * 0.68D, owner.getEyeY() - 0.24D,
                owner.getZ() + Math.sin(yaw) * 0.68D);
    }

    private static Vec3 outward(Player owner) {
        double yaw = Math.toRadians(owner.getYRot());
        return new Vec3(Math.cos(yaw) * 0.95D - Math.sin(yaw) * 0.35D, 0.90D,
                Math.sin(yaw) * 0.95D + Math.cos(yaw) * 0.35D);
    }

    @Override public boolean hurt(DamageSource source, float amount) { return false; }
    @Override public void setHealth(float health) { super.setHealth(getMaxHealth()); }
    @Override public void die(DamageSource source) {}
    @Override public void kill() {}
    @Override public boolean addEffect(MobEffectInstance effect, Entity source) { return false; }
    @Override public HumanoidArm getMainArm() { return HumanoidArm.RIGHT; }
    @Override public boolean canBeHitByProjectile() { return false; }
    @Override public boolean isPickable() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public void push(Entity entity) {}
    @Override public void push(double x, double y, double z) {}
    @Override public boolean isAttackable() { return false; }
    @Override public boolean shouldBeSaved() { return false; }

    @Override public void readAdditionalSaveData(CompoundTag tag) {
        if (tag.hasUUID("Owner")) ownerUuid = tag.getUUID("Owner");
    }
    @Override public void addAdditionalSaveData(CompoundTag tag) {
        if (ownerUuid != null) tag.putUUID("Owner", ownerUuid);
    }

    private static final RawAnimation FLIGHT = RawAnimation.begin().thenLoop("flight.float");
    private static final RawAnimation LEGS_IDLE = RawAnimation.begin().thenLoop("legs.idle");
    private static final RawAnimation BODY_IDLE = RawAnimation.begin().thenLoop("body.idle");
    private static final RawAnimation LEFT_IDLE = RawAnimation.begin().thenLoop("left.idle");
    private static final RawAnimation WAVE = RawAnimation.begin().thenPlayAndHold("action.wave");
    private static final RawAnimation BLINK = RawAnimation.begin().thenLoop("blink");

    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "flight", 0, state -> state.setAndContinue(FLIGHT)));
        controllers.add(new AnimationController<>(this, "legs", 0, state -> state.setAndContinue(LEGS_IDLE)));
        controllers.add(new AnimationController<>(this, "body", 0, state -> state.setAndContinue(BODY_IDLE)));
        controllers.add(new AnimationController<>(this, "left", 0,
                state -> state.setAndContinue(entityData.get(WAVING) ? WAVE : LEFT_IDLE)));
        controllers.add(new AnimationController<>(this, "blink", 0, state -> state.setAndContinue(BLINK)));
    }
    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
    @Override public double getTick(Object object) { return tickCount; }
}
