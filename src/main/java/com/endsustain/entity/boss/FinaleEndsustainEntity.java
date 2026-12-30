package com.endsustain.entity.boss;

import com.endsustain.combat.TrueKillUtil;
import com.endsustain.compat.goety.ClosingRitualCompat;
import com.endsustain.item.ModItems;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.network.chat.Component;
import static com.endsustain.entity.boss.FinaleLedger.*;
import static com.endsustain.entity.boss.FinaleHealth.*;
import com.endsustain.event.ForgeBusEvents;
import com.endsustain.progress.FinaleMilestones;
import java.util.*;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.*;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.entity.ai.goal.*;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

public class FinaleEndsustainEntity extends Monster implements GeoEntity {
    public static final int PHASE_NEUTRAL=0, PHASE_SLEEPING=1, PHASE_HOSTILE=2;
    private static final EntityDataAccessor<Integer> SOCIAL = SynchedEntityData.defineId(FinaleEndsustainEntity.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<CompoundTag> CAST = SynchedEntityData.defineId(FinaleEndsustainEntity.class,EntityDataSerializers.COMPOUND_TAG);
    private final AnimatableInstanceCache animations=GeckoLibUtil.createInstanceCache(this);
    private final ServerBossEvent bar=new ServerBossEvent(getDisplayName(),BossEvent.BossBarColor.PURPLE,BossEvent.BossBarOverlay.PROGRESS);
    private static final EntityDataAccessor<Float> SLEEP_YAW = SynchedEntityData.defineId(FinaleEndsustainEntity.class,EntityDataSerializers.FLOAT);
    // Keep the held item and upper-body track on the same server frame when ClientLevel time jumps.
    private static final EntityDataAccessor<Integer> POSE_FRAME = SynchedEntityData.defineId(FinaleEndsustainEntity.class,EntityDataSerializers.INT);
    private int poseReceivedAt, poseInterval = 1;
    final FinaleStride stride = new FinaleStride();
    private final FinaleCombat combat=new FinaleCombat(this);
    private final FinaleStarfall starfall=new FinaleStarfall(this);
    private FinaleCast cast=FinaleCast.IDLE;
    private UUID encounterId=UUID.randomUUID();
    private int officialPhase;
    private int neutralIdleTicks, neutralHurtTicks, sleepSummonTicks;
    private float observedHealth;
    private boolean hitWithoutDamage, sleepInvulnerable;
    private final Set<UUID> qunUIds=new HashSet<>();
    private final Map<UUID,Integer> sleepDamageBonus=new HashMap<>();
    private boolean ending, resolved;
    private DamageSource deathSource;
    private Vec3 lastGround;
    private FinaleHealth health;
    private long savedImmunity,savedRevision;
    private boolean missingEncounter;
    private boolean publishing,retired,receiving,internalAbsorption;
    private volatile boolean suspectDeath;
    private boolean savedCurtain;
    private UUID savedKiller;
    private DamageSource incoming;
    private boolean incomingBlade;
    private static final StackWalker COMMAND_CONTEXT=StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private FinaleSettlement settlement;

    public final boolean permitsDeathEvent(DamageSource source) {
        return settlement!=null && settlement.accepts(source) && isCombatDeathTailResolved();
    }
    public final boolean enterBaseDeath(DamageSource source) {
        if (permitsDeathEvent(source) && settlement.enterDeath()) return true;
        reportDeathAttempt();
        return false;
    }
    public final boolean enterDeathLoot(DamageSource source) {
        if (permitsDeathEvent(source) && settlement.enterLoot()) return true;
        reportDeathAttempt();
        return false;
    }
    public final boolean permitsDeathLoot() {
        return settlement!=null && settlement.inLoot() && isCombatDeathTailResolved();
    }
    public final boolean claimDeathReward(DamageSource source) {
        return permitsDeathEvent(source) && settlement.claimReward();
    }
    public final boolean claimKillScore(DamageSource source) {
        return permitsDeathEvent(source) && settlement.claimScore();
    }
    public final boolean claimDeathExperience() {
        return permitsDeathLoot() && settlement.claimExperience();
    }
    @Override public int getExperienceReward() { return permitsDeathLoot() ? super.getExperienceReward() : 0; }
    @Override public boolean shouldDropExperience() { return permitsDeathLoot() && super.shouldDropExperience(); }
    @Override protected boolean shouldDropLoot() { return permitsDeathLoot() && super.shouldDropLoot(); }
    @Override protected void dropCustomDeathLoot(DamageSource source,int looting,boolean recent) {
        if (permitsDeathLoot() && permitsDeathEvent(source)) super.dropCustomDeathLoot(source,looting,recent);
        else reportDeathAttempt();
    }
    @Override protected void dropFromLootTable(DamageSource source,boolean recent) {
        if (permitsDeathLoot() && permitsDeathEvent(source)) super.dropFromLootTable(source,recent);
        else reportDeathAttempt();
    }

    public UUID encounterId() { return encounterId; }
    public boolean isAntiCheatExit() { return retired && health!=null && health.state().mode()==CHEATED; }
    public boolean isDeviceExit() { return retired && health!=null && health.state().mode()==DISMISSED; }
    @Override public void onAddedToWorld() {
        super.onAddedToWorld();
        if (level() instanceof ServerLevel server && health==null && !resolved) {
            if (missingEncounter) {
                encounterId=FinaleDeaths.of(server).legacyEncounter(getUUID());
                getPersistentData().putUUID("EncounterId",encounterId);
            }
            boolean confirmed=FinaleDeaths.of(server).holds(this);
            suspectDeath|=super.getHealth()<=0 || dead || deathTime>0;
            health=new FinaleHealth(this,server,savedImmunity,confirmed || savedCurtain,savedRevision);
            if (confirmed) setCast(new FinaleCast(FinaleSkill.CURTAIN,server.getGameTime(),getY(),List.of()));
            reconcile();
        }
    }
    @Override public void onRemovedFromWorld() {
        // Tracking can end before an unload, and a forced index detach need not run remove().
        if (health!=null && health.departing) health.release();
        super.onRemovedFromWorld();
    }
    void auditEncounter(FinaleHealth guard) {
        if (guard!=health || resolved || retired) {
            // Session audit only visits active encounters; these flags cannot authorize a terminal state.
            health=guard;
            resolved=retired=false;
            suspectDeath=true;
        }
        if (guard.detached || super.getHealth()<=0) suspectDeath=true;
        if (suspectDeath || unconfirmedDeath() || guard.pendingReview()!=0)
            permit(guard.detached || unconfirmedDeath() ? DEATH_REQUEST : UNAUTHORIZED,0);
    }
    public final boolean hasRefundAuthority() {
        return isAntiCheatExit() && health.tracked() && (health.detached || !isRemoved()
                && ((ServerLevel)level()).getEntity(getUUID())==this);
    }
    @Override public float getHealth() { return health==null ? super.getHealth() : health.state().hp(); }
    @Override public double getAttributeValue(Attribute attribute) {
        if (attribute==Attributes.MAX_HEALTH) {
            if (health!=null) return health.state().max();
            // RangedAttribute.getValue() 会把最大生命夹到属性上限（原版 1024，AttributeFix 为 100 万），
            // 账本建立前用未夹取的 baseValue 兜底，避免 1.2 亿被夹成 100 万。
            var attributes=this.getAttributes();
            var instance=attributes==null ? null : attributes.getInstance(Attributes.MAX_HEALTH);
            double base=instance==null ? 0 : instance.getBaseValue();
            double value=super.getAttributeValue(attribute);
            return base>value ? base : value;
        }
        return super.getAttributeValue(attribute);
    }
    @Override public void setHealth(float value) {
        if (health==null) super.setHealth(value); // construction, initial load and clients only
        else rejectHealthWrite(value);
    }
    public boolean rejectHealthWrite(float value) {
        if (health==null) return false;
        if (publishing && value==health.state().hp()
                && level() instanceof ServerLevel server && server.getServer().isSameThread()) return false;
        // External health edits (setHealth / synched data / NBT / heal): the ledger projection
        // stays the only writer. Within 50% of max HP the recorded HP is written back silently;
        // beyond 50% the ledger treats the edit as cheating.
        healthEdit(value-health.state().hp());
        return true;
    }
    /** 外部改血幅度：≤50% 最大生命仅回写账本血量，>50%（或非有限）交由账本按作弊处理。 */
    private void healthEdit(float delta) {
        if (health==null || retired || resolved) return;
        if (!(level() instanceof ServerLevel server) || !server.getServer().isSameThread()) return;
        float magnitude=Math.abs(delta);
        if (!Float.isFinite(magnitude) || magnitude>health.state().max()*0.5f)
            permit(UNAUTHORIZED, magnitude);
        else writeBack();
    }
    /** 把账本记录的血量回写实体，覆盖外部写入或超过限伤的伤害。 */
    private void writeBack() { if (health!=null && !retired && !resolved) publish(); }
    public final void reportDeathAttempt() { if (health!=null && !resolved && !retired) suspectDeath=true; }
    boolean unconfirmedDeath() { return health!=null && !resolved && (suspectDeath || dead || deathTime>0); }
    private void inspectLoad(CompoundTag tag) {
        if (tag.contains("Health")) rejectHealthWrite(tag.getFloat("Health"));
        if (tag.getShort("DeathTime")>0 || tag.getBoolean("FinaleCurtain") && !ending) reportDeathAttempt();
    }
    private void publish() {
        health.restoreMax();
        if (super.getHealth()==getHealth()) return;
        publishing=true;
        try { super.setHealth(getHealth()); }
        finally { publishing=false; }
    }
    int officialStage() { return officialPhase; }
    void applyOfficialStage(int stage) {
        officialPhase=stage;
        getPersistentData().putBoolean("EndsustainRitualFight",true);
        getPersistentData().putBoolean("EndsustainOfficialEnteredNether",stage>=1);
        getPersistentData().putBoolean("EndsustainOfficialEnteredOverworld",stage>=2);
    }
    UUID deathRecipient() {
        if (deathSource!=null && deathSource.getEntity() instanceof ServerPlayer p) return p.getUUID();
        return lastHurtByPlayer!=null ? lastHurtByPlayer.getUUID() : savedKiller==null ? NONE : savedKiller;
    }
    public final boolean claimProgress(DamageSource source) { return permitsDeathEvent(source) && settlement.claimProgress(); }
    public final boolean deliverRewards(DamageSource source,ServerPlayer player,List<net.minecraft.world.item.ItemStack> rewards) {
        if (!permitsDeathEvent(source) || !settlement.enterDelivery() || rewards.isEmpty() || player.hasDisconnected()) return false;
        var list=new net.minecraft.nbt.ListTag();
        for (var stack:rewards) list.add(stack.save(new CompoundTag()));
        return FinaleClaims.reward(((ServerLevel)level()).getServer(),health.binding,player.getUUID(),list,() -> {
            getPersistentData().putBoolean("EndsustainDropsGranted",true);
            for (var stack:rewards) player.getInventory().placeItemBackInInventory(stack.copy());
            player.inventoryMenu.broadcastChanges();
            return true;
        });
    }
    void restoreProjection() {
        publish();
        if (health.state().mode()==CURTAIN) {
            FinaleDeaths.of((ServerLevel)level()).record(this);
            if (ending) setCast(new FinaleCast(FinaleSkill.CURTAIN,level().getGameTime()-health.progress(),getY(),List.of()));
        } else {
            FinaleDeaths.of((ServerLevel)level()).forget(this);
            if (getTailKillDoom()) setCast(FinaleCast.IDLE);
        }
    }
    // Restored terminal decisions are not a new die() or a new device use.
    void restoreTerminal() {
        if (health.state().mode()==CHEATED) { abortEncounter(); return; }
        retired=true;
        resolved=health.deathApproved();
        ClosingRitualCompat.forget(this);
        if (!isRemoved()) discard();
        health.release();
    }
    private void reconcile() {
        if (health==null || isRemoved() || retired || resolved || !((ServerLevel)level()).getServer().isSameThread()) return;
        if (dead || deathTime>0 || super.getHealth()<=0) suspectDeath=true;
        int op=suspectDeath ? DEATH_REQUEST : OBSERVE;
        boolean accepted=permit(op,0);
        if (retired || health.paused()) return;
        publish();
        if (dead || deathTime!=0) { dead=false; deathTime=0; }
        if (accepted && !ending && health.state().mode()==CURTAIN) {
            Player killer=savedKiller==null ? null : ((ServerLevel)level()).getPlayerByUUID(savedKiller);
            beginCombatDeathTail(killer==null ? damageSources().generic() : damageSources().playerAttack(killer));
        }
    }
    // Entity.load also replaces UUID, attributes and ForgeData before readAdditionalSaveData.
    // A live /data merge must not masquerade as fresh chunk deserialization.
    @Override public void load(CompoundTag tag) {
        if (health==null) super.load(tag);
        else inspectLoad(tag);
    }

    public FinaleEndsustainEntity(EntityType<? extends Monster> type, Level level) {
        super(type,level);
        FinaleHealthGuard.protect(getAttribute(Attributes.MAX_HEALTH));
        getPersistentData().putUUID("EncounterId",encounterId);
        xpReward=5000;
        setPathfindingMalus(BlockPathTypes.LAVA,-1f);
        setPathfindingMalus(BlockPathTypes.DAMAGE_FIRE,-1f);
        setPathfindingMalus(BlockPathTypes.DANGER_FIRE,8f);
    }
    public static AttributeSupplier.Builder createAttributes() {
        return Monster.createMonsterAttributes().add(Attributes.MAX_HEALTH,120000000).add(Attributes.MOVEMENT_SPEED,.32)
                .add(Attributes.ATTACK_DAMAGE,36).add(Attributes.ARMOR,20).add(Attributes.ARMOR_TOUGHNESS,12)
                .add(Attributes.KNOCKBACK_RESISTANCE,1).add(Attributes.FOLLOW_RANGE,64);
    }
    @Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) { FinaleAnimations.register(this,controllers); }
    @Override public AnimatableInstanceCache getAnimatableInstanceCache() { return animations; }
    @Override public double getTick(Object o) { return tickCount; }
    @Override protected void defineSynchedData() {
        super.defineSynchedData();
        entityData.define(SLEEP_YAW,0f);
        entityData.define(SOCIAL,PHASE_NEUTRAL);
        entityData.define(CAST,new CompoundTag());
        entityData.define(POSE_FRAME,0);
    }
    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (CAST.equals(key)) {
            cast=FinaleCast.decode(entityData.get(CAST));
            poseReceivedAt=tickCount;
            poseInterval=1;
        } else if (POSE_FRAME.equals(key)) {
            poseInterval=Math.max(1,Math.min(6,tickCount-poseReceivedAt));
            poseReceivedAt=tickCount;
        }
    }
    void setCast(FinaleCast value) {
        entityData.set(CAST,value.encode());
        entityData.set(POSE_FRAME,value.age(level().getGameTime()));
    }
    public FinaleCast cast() { return cast; }
    public int getAttackState() { return cast.state(); }
    // Sync elapsed world ticks, not authored frames: both sides can sample the exact next pose.
    public int getAttackTick() { return level().isClientSide ? entityData.get(POSE_FRAME) : cast.age(level().getGameTime()); }
    public int getPoseTick() { return cast.pose(getAttackTick()); }
    public float getPoseTime(float partial) {
        int elapsed=getAttackTick();
        float progress=level().isClientSide ? FinaleSkill.poseTime(0,tickCount-poseReceivedAt,poseInterval,partial) : partial;
        return cast.tempo().interpolate(cast.state(),elapsed,cast.zones(),progress);
    }
    private void syncPose(ServerLevel server) {
        if (!FinaleSkill.tracksPose(getAttackState())) return;
        int elapsed=getAttackTick();
        entityData.set(POSE_FRAME,elapsed);
        if (FinaleTempo.contact(getAttackState(),cast.pose(elapsed),cast.zones())) {
            // The projectile spawn is immediate; the regular dirty-data flush can be a tick later.
            server.getChunkSource().broadcastAndSend(this,new ClientboundSetEntityDataPacket(getId(),
                    List.of(SynchedEntityData.DataValue.create(POSE_FRAME,elapsed))));
        }
    }
    public boolean getTailKillDoom() { return getAttackState()==FinaleSkill.CURTAIN; }
    public int getSocialPhase() { return entityData.get(SOCIAL); }
    @Override public boolean isSleeping() { return getSocialPhase()==PHASE_SLEEPING; }
    private int wokeAt = -20;
    private boolean slept;
    int wakeAge() { return tickCount-wokeAt; }
    public float sleepYaw() { return entityData.get(SLEEP_YAW); }
    @Override public boolean isPushable() { return !isSleeping() && super.isPushable(); }
    private void keepStill() {
        float yaw=sleepYaw();
        setYRot(yaw); setXRot(0);
        yRotO=yHeadRot=yHeadRotO=yBodyRot=yBodyRotO=yaw;
        xRotO=0;
        setDeltaMovement(0,getDeltaMovement().y,0);
        xxa=zza=0;
    }
    @Override public void tick() {
        if (health!=null) health.heartbeat();
        reconcile();
        if (retired || isRemoved() || unconfirmedDeath() || health!=null && (health.paused() || health.pendingReview()!=0)) return;
        if (isSleeping()) keepStill();
        super.tick();
        if (isSleeping()) keepStill();
        if (level().isClientSide) {
            if (slept && !isSleeping()) wokeAt=tickCount;
            slept=isSleeping();
            stride.tick(Math.hypot(getX()-xo,getZ()-zo),onGround(),slept || FinaleSkill.locksStride(getAttackState()));
        }
    }
    @Override public int getMaxFallDistance() { return 2; }
    @Override public boolean removeWhenFarAway(double distance) { return false; }
    @Override public void startSeenByPlayer(ServerPlayer player) {
        super.startSeenByPlayer(player);
        bar.addPlayer(player);
        FinaleMilestones.award(player,FinaleMilestones.BATTLE_STARTED);
    }
    @Override public void stopSeenByPlayer(ServerPlayer player) {
        super.stopSeenByPlayer(player);
        bar.removePlayer(player);
    }
    @Override protected void registerGoals() {
        goalSelector.addGoal(0,new FloatGoal(this));
        goalSelector.addGoal(1,new FinaleCombatGoal(this));
        goalSelector.addGoal(5,new WaterAvoidingRandomStrollGoal(this,.48) {
            { setInterval(40); }
            @Override public boolean canUse() { return neutral() && super.canUse(); }
            @Override public boolean canContinueToUse() { return neutral() && super.canContinueToUse(); }
            private boolean neutral() { return getSocialPhase()==PHASE_NEUTRAL && !ending; }
        });
        goalSelector.addGoal(0,new Goal() {
            { setFlags(EnumSet.of(Flag.LOOK,Flag.MOVE)); }
            @Override public boolean canUse() { return isSleeping(); }
            @Override public void start() { getNavigation().stop(); }
            @Override public void tick() { keepStill(); }
        });
        goalSelector.addGoal(8,new LookAtPlayerGoal(this,Player.class,16));
        goalSelector.addGoal(9,new RandomLookAroundGoal(this));
    }
    boolean safeFooting(BlockPos feet) {
        return level().hasChunkAt(feet) && level().getBlockState(feet.below()).isFaceSturdy(level(),feet.below(),Direction.UP)
                && level().getFluidState(feet).isEmpty() && !level().getFluidState(feet.below()).is(FluidTags.LAVA)
                && level().getBlockState(feet).getCollisionShape(level(),feet).isEmpty()
                && level().getBlockState(feet.above()).getCollisionShape(level(),feet.above()).isEmpty();
    }
    boolean validTarget(@Nullable Player p) {
        double range=getAttributeValue(Attributes.FOLLOW_RANGE);
        return p!=null && p.level()==level() && p.isAlive() && !p.isRemoved() && !p.isSpectator() && !p.isCreative() && distanceToSqr(p)<=range*range;
    }
    @Nullable public Player findNearestPlayerInFollowRange() {
        return level().players().stream().filter(this::validTarget).min(Comparator.comparingDouble(this::distanceToSqr)).orElse(null);
    }
    @Override public void setTarget(@Nullable LivingEntity t) {
        super.setTarget(t instanceof Player p && validTarget(p) ? p : null);
    }
    boolean canFight() { return getSocialPhase()==PHASE_HOSTILE && !ending && !resolved && isAlive() && !DimensionPhaseManager.isTransitioning(this); }
    FinaleCombat combat() { return combat; }
    private int debugPhase=-1;
    int combatPhase() {
        if (debugPhase>=0) return debugPhase;
        return getPersistentData().getBoolean("EndsustainRitualFight") ? officialPhase
                : FinaleSkill.phaseFor(officialPhase,getHealth()/(double)getMaxHealth());
    }
    public boolean phaseAllows(FinaleSkill skill) { return skill.allowsPhase(combatPhase()); }
    public void setOfficialPhase(int value) { officialPhase=value; }
    public boolean forceSkill(Player player, FinaleSkill skill) { return forceSkill(player,skill,0); }
    boolean forceSkill(Player player, FinaleSkill skill,int branch) {
        if (!validTarget(player) || ending || resolved || isNoAi() || DimensionPhaseManager.isTransitioning(this)
                || skill==FinaleSkill.BARRAGE && !phaseAllows(skill)
                || skill.usesBlade() && (!phaseAllows(skill) || !combat.bladeReady() || !hasLineOfSight(player))) return false;
        combat.cancel();
        wakeFromPlayerAttack(player);
        return combat.start(skill,player,branch);
    }
    String debugPhase(int phase) {
        combat.cancel();
        debugPhase=phase;
        return phase<0 ? "已恢复自动阶段" : "临时阶段："+(phase+1);
    }
    String debugCancel() {
        combat.cancel();
        setTarget(null);
        getNavigation().stop();
        entityData.set(SOCIAL,PHASE_NEUTRAL);
        sleepInvulnerable=hitWithoutDamage=false;
        observedHealth=getHealth();
        neutralIdleTicks=neutralHurtTicks=sleepSummonTicks=0;
        debugPhase=-1;
        return "已取消施法，恢复中立及自动阶段";
    }
    public void wakeFromPlayerAttack(Player player) {
        if (level().isClientSide || !validTarget(player) || ending || resolved) return;
        if (getSocialPhase()!=PHASE_HOSTILE) enterHostileInternal();
        if (!(getTarget() instanceof Player current) || !validTarget(current) || combat.current()==null) setTarget(player);
    }
    public boolean canReceiveDamageNow() { return !sleepInvulnerable && !ending; }
    public int getSleepDamageBonusStacks(UUID player) { return sleepDamageBonus.getOrDefault(player,0); }
    public void addSleepDamageBonus(UUID player) { sleepDamageBonus.merge(player,1,Integer::sum); }
    public void clearSleepDamageBonusStacks(UUID player) { sleepDamageBonus.remove(player); }
    public void trackQunU(UUID id) { qunUIds.add(id); }
    public boolean ownsQunU(UUID id) { return qunUIds.contains(id); }
    public void onQunUKilled(UUID id) { if (qunUIds.remove(id) && isSleeping()) sleepInvulnerable=false; }
    float getObservedHealthInternal() { return observedHealth; }
    void setObservedHealthInternal(float value) { observedHealth=value; }
    boolean hasHitWithoutDamageInternal() { return hitWithoutDamage; }
    void incrementNeutralHurtInternal() { ++neutralHurtTicks; }
    int getNeutralHurtInternal() { return neutralHurtTicks; }
    int incrementNeutralIdleInternal() { return ++neutralIdleTicks; }
    void enterHostileInternal() {
        entityData.set(SOCIAL,PHASE_HOSTILE);
        neutralIdleTicks=neutralHurtTicks=sleepSummonTicks=0;
        hitWithoutDamage=sleepInvulnerable=false;
        getNavigation().stop();
    }
    void enterSleepingInternal() {
        combat.cancel();
        entityData.set(SLEEP_YAW,yBodyRot);
        entityData.set(SOCIAL,PHASE_SLEEPING);
        keepStill();
        sleepInvulnerable=true;
        sleepSummonTicks=0;
        setTarget(null);
        getNavigation().stop();
    }
    private static boolean commandDamage() {
        // Commands can forge both the player and the damage type, including /execute and functions.
        return COMMAND_CONTEXT.walk(frames -> frames.anyMatch(frame -> {
            String name=frame.getClassName();
            return name.equals("com.mojang.brigadier.CommandDispatcher") || name.equals("net.minecraft.commands.Commands")
                    || name.startsWith("net.minecraft.commands.CommandFunction$") || name.startsWith("net.minecraft.server.commands.");
        }));
    }
    private static boolean bladeAttack(DamageSource source,ServerPlayer player) {
        if (source.getDirectEntity() instanceof EndsustainBladeEntity blade)
            return blade.getClass()==EndsustainBladeEntity.class && !blade.isRemoved() && blade.level()==player.level()
                    && blade.belongsToBlade(player) && COMMAND_CONTEXT.walk(frames -> frames.skip(2).findFirst()
                    .map(frame -> frame.getDeclaringClass()==EndsustainBladeEntity.class).orElse(false));
        return source.getDirectEntity()==player && source.is(DamageTypes.PLAYER_ATTACK)
                && player.getMainHandItem().is(ModItems.ENDSUSTAIN_BLADE.get())
                && COMMAND_CONTEXT.walk(frames -> frames.skip(2).findFirst().map(frame -> frame.getDeclaringClass()==Player.class
                && (frame.getMethodName().equals("attack") || frame.getMethodName().equals("m_5706_"))).orElse(false));
    }
    /** 落幕之刃（finale_blade）的全部武器：只豁免 90% 单次伤害反作弊线，仍受限伤（1%）与阶段锁血。 */
    private static boolean finaleBladeAttack(DamageSource source,ServerPlayer player) {
        if (source.getEntity()!=player) return false;
        // 落幕之刃 SA 直接造成的伤害（喵切、猪咪剑等）：调用栈来自 com.finale.*。
        if (COMMAND_CONTEXT.walk(frames -> frames.anyMatch(frame -> frame.getClassName().startsWith("com.finale."))))
            return true;
        // 持落幕之刃武器（剑气/幻影剑等投射物命中时主手仍是该刀）。
        return com.endsustain.compat.CompatHandler.hasFinaleBlade()
                && FinaleBladeWeaponCompat.holdsFinaleBlade(player);
    }
    private boolean permit(int op,float amount) {
        if (op!=DEATH_REQUEST && op!=UNAUTHORIZED && unconfirmedDeath()) op=DEATH_REQUEST;
        boolean accepted=health.exchange(op,amount,super.getHealth());
        if (health.state().mode()==CHEATED) {
            abortEncounter();
            return false;
        }
        return accepted && op!=DEATH_REQUEST && op!=UNAUTHORIZED;
    }
    @Override public boolean hurt(DamageSource source,float amount) {
        if (health==null || !((ServerLevel)level()).getServer().isSameThread() || isRemoved() || retired || ending || resolved
                || incoming!=null) return false;
        if (commandDamage() && amount>0) {
            writeBack();
            return false;
        }
        if (!(source.getEntity() instanceof ServerPlayer attacker)) {
            if (getSocialPhase()==PHASE_NEUTRAL) { hitWithoutDamage=true; neutralHurtTicks=0; }
            return false;
        }
        if (attacker.level()!=level() || attacker.isSpectator() || amount==0) return false;
        boolean blade=bladeAttack(source,attacker);
        boolean heavy=!blade && finaleBladeAttack(source,attacker);
        if (!permit(blade ? CHECK_BLADE : heavy ? CHECK_HEAVY : CHECK,amount) || isRemoved()) return false;
        incoming=source;
        incomingBlade=blade;
        try {
            wakeFromPlayerAttack(attacker);
            // Vanilla cooldown cannot extend or shorten the ledger's window.
            invulnerableTime=0;
            // 限伤由外部账本判定：单次伤害 >1% 最大生命时账本回写原血量覆盖本次伤害。
            boolean accepted=super.hurt(source,amount);
            return accepted && !retired;
        } finally {
            incoming=null;
            incomingBlade=false;
        }
    }
    /** Follow Forge's hurt / mitigation / absorption / damage order, but never open a general-purpose
     *  setHealth window to event listeners. The ledger alone commits an actual loss. */
    @Override protected void actuallyHurt(DamageSource source,float amount) {
        if (health==null || resolved || retired) return;
        if (source!=incoming || incoming==null || receiving || !((ServerLevel)level()).getServer().isSameThread()) {
            // 非本次 hurt 事务的伤害：只回写账本血量并忽略，不触发反作弊。
            if (amount>0) writeBack();
            return;
        }
        if (isInvulnerableTo(source)) return;
        receiving=true;
        try {
            float raw=net.minecraftforge.common.ForgeHooks.onLivingHurt(this,source,amount);
            if (retired || isRemoved() || raw==0) return;
            if (!permit(AFTER_HURT,raw)) { writeBack(); return; }
            float reduced=getDamageAfterMagicAbsorb(source,getDamageAfterArmorAbsorb(source,raw));
            float taken=Math.max(0,reduced-getAbsorptionAmount());
            float absorbed=reduced-taken;
            internalAbsorption=true;
            try { setAbsorptionAmount(getAbsorptionAmount()-absorbed); } finally { internalAbsorption=false; }
            if (absorbed>0 && absorbed<Float.MAX_VALUE/10 && source.getEntity() instanceof ServerPlayer p)
                p.awardStat(net.minecraft.stats.Stats.DAMAGE_DEALT_ABSORBED,Math.round(absorbed*10));
            float damage=net.minecraftforge.common.ForgeHooks.onLivingDamage(this,source,taken);
            if (retired || isRemoved() || damage==0) return;
            if (!permit(incomingBlade ? BLADE : HIT,damage)) { writeBack(); return; }
            if (health.state().mode()==CURTAIN) FinaleDeaths.of((ServerLevel)level()).record(this);
            publish();
            getCombatTracker().recordDamage(source,damage);
            if (health.state().mode()==CURTAIN) beginCombatDeathTail(source);
            gameEvent(net.minecraft.world.level.gameevent.GameEvent.ENTITY_DAMAGE);
        } finally { receiving=false; }
    }
    private void abortEncounter() {
        if (retired || health==null || health.state().mode()!=CHEATED) return;
        retired=true;
        var server=((ServerLevel)level()).getServer();
        boolean returned=false;
        try { returned=ClosingRitualCompat.refund(this); }
        catch (RuntimeException failure) { com.endsustain.EndSustain.LOGGER.error("落幕仪式退款失败：{}",encounterId,failure); }
        finally {
            try {
                if (!isRemoved()) discard();
                else {
                    bar.removeAllPlayers();
                    combat.cancel();
                    if (ending) starfall.close();
                    DimensionPhaseManager.forget(this);
                    FinaleDeaths.of((ServerLevel)level()).forget(this);
                    ForgeBusEvents.markFinaleRemoval(this,RemovalReason.DISCARDED);
                }
            } finally { health.release(); }
        }
        server.getPlayerList().broadcastSystemMessage(Component.literal("[Anti Cheat] 末影蘸酱检测到异常伤害或未授权死亡（单次伤害上限 90%），本场战斗终止，不发放击杀奖励。"
                +(returned ? "仪式材料已退还给召唤者或保留待领。" : "")).withStyle(net.minecraft.ChatFormatting.RED),false);
    }
    public boolean dismissWithDevice(Player player,InteractionHand hand) {
        if (health==null || isRemoved() || retired || resolved || !(player instanceof ServerPlayer) || player.level()!=level()
                || COMMAND_CONTEXT.getCallerClass()!=com.endsustain.item.EmergencyLogoutDeviceItem.class
                || !player.getItemInHand(hand).is(ModItems.EMERGENCY_LOGOUT_DEVICE.get())
                || !player.getBoundingBox().inflate(128).intersects(getBoundingBox()) || commandDamage()
                || !permit(DISMISS,0)) return false;
        retired=true;
        discard();
        return isRemoved();
    }
    @Override public void aiStep() {
        super.aiStep();
        if (!(level() instanceof ServerLevel server) || isRemoved() || resolved) return;
        syncPose(server);
        bar.setProgress(ending ? 0 : Math.min(1,getHealth()/getMaxHealth()));
        if (ending) {
            if (starfall.center()!=null) setPos(starfall.center());
            tickCurtain(server); return;
        }
        if (onGround() && safeFooting(blockPosition())) lastGround=position();
        if (getY() < server.getMinBuildHeight()-2) {
            combat.cancel();
            Vec3 back=lastGround;
            if (back==null || !safeFooting(BlockPos.containing(back))) {
                Player player=findNearestPlayerInFollowRange();
                back=player!=null ? player.position().add(0,2,0) : Vec3.atBottomCenterOf(server.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,server.getSharedSpawnPos()));
            }
            getNavigation().stop();
            setDeltaMovement(Vec3.ZERO); teleportTo(back.x,back.y,back.z); fallDistance=0;
        }
        ForgeBusEvents.observeFinaleBoss(this);
        if (observedHealth<=0) observedHealth=getHealth();
        FinaleEndsustainSocial.tick(this);
        if (isSleeping()) {
            if (tickCount%10==0) server.sendParticles(ParticleTypes.END_ROD,getX(),getEyeY()+.25,getZ(),1,.25,.18,.25,.01);
            if (++sleepSummonTicks>=200) {
                sleepSummonTicks=0;
                qunUIds.removeIf(id->!(server.getEntity(id) instanceof QunUEntity q) || !q.isAlive() || !getUUID().equals(q.getOwnerBoss()));
                FinaleEndsustainSocial.summon(this);
            }
            return;
        }
        if (!getPersistentData().getBoolean("EndsustainAllChampionAffixes") && tickCount%20==1
                && com.endsustain.compat.champions.ChampionsCompat.applyAllAffixes(this))
            getPersistentData().putBoolean("EndsustainAllChampionAffixes",true);
        if (getSocialPhase()!=PHASE_HOSTILE || isNoAi()) { combat.cancel(); return; }
        if (getPersistentData().getBoolean("EndsustainRitualFight") && DimensionPhaseManager.tick(this)) {
            combat.cancel();
            if (!isRemoved() && DimensionPhaseManager.isTransitioning(this) && getAttackState()!=FinaleSkill.TRANSITION)
                setCast(new FinaleCast(FinaleSkill.TRANSITION,server.getGameTime(),getY(),List.of()));
            return;
        }
        if (getAttackState()==FinaleSkill.TRANSITION) setCast(FinaleCast.IDLE);
        if (tickCount%10==0) for (ServerPlayer player : server.players()) {
            if (validTarget(player) && player.getAbilities().flying) { player.getAbilities().flying=false; player.onUpdateAbilities(); }
        }
        combat.tick(server);
    }
    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        // A cast is never resumed from NBT. Do not turn its borrowed blade into permanent loot.
        if (combat.holdingBlade()) {
            var hands=tag.getList("HandItems",net.minecraft.nbt.Tag.TAG_COMPOUND);
            if (!hands.isEmpty()) hands.set(0,new CompoundTag());
        }
        tag.putLong("FinaleProtectionUntil",health==null ? savedImmunity : health.state().until());
        tag.putLong("FinaleLedgerRevision",health==null ? savedRevision : health.revision());
        int review=health==null ? 0 : health.pendingReview();
        if (unconfirmedDeath()) review|=128;
        if (review!=0) tag.putInt("FinaleReview",review);
        tag.putUUID("EncounterId",encounterId);
        tag.putInt("OfficialPhase",officialPhase);
        tag.putInt("FinaleSocial",getSocialPhase());
        if (isSleeping()) tag.putFloat("FinaleSleepYaw",sleepYaw());
        tag.putBoolean("EndsustainDropsGranted",getPersistentData().getBoolean("EndsustainDropsGranted"));
        tag.putBoolean("FinaleCurtain",ending && !resolved);
        if (ending && lastHurtByPlayer!=null) tag.putUUID("FinaleKiller",lastHurtByPlayer.getUUID());
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        if (health!=null) { inspectLoad(tag); return; }
        super.readAdditionalSaveData(tag);
        savedImmunity=tag.getLong("FinaleProtectionUntil");
        savedRevision=Math.max(0,tag.getLong("FinaleLedgerRevision"));
        missingEncounter=!tag.hasUUID("EncounterId") && tag.hasUUID("UUID");
        suspectDeath=(tag.getInt("FinaleReview")&128)!=0;
        if (tag.hasUUID("EncounterId")) encounterId=tag.getUUID("EncounterId");
        getPersistentData().putUUID("EncounterId",encounterId);
        officialPhase=Math.max(0,Math.min(2,tag.getInt("OfficialPhase")));
        if (tag.getBoolean("EndsustainDropsGranted")) getPersistentData().putBoolean("EndsustainDropsGranted",true);
        if (!tag.contains("FinaleSocial") && (level().dimension()==Level.END || officialPhase>0))
            getPersistentData().putBoolean("EndsustainRitualFight",true);
        int social=tag.contains("FinaleSocial") ? tag.getInt("FinaleSocial") : officialPhase>0 ? PHASE_HOSTILE : PHASE_NEUTRAL;
        entityData.set(SLEEP_YAW,tag.contains("FinaleSleepYaw") ? tag.getFloat("FinaleSleepYaw") : getYRot());
        entityData.set(SOCIAL,Math.max(0,Math.min(2,social)));
        sleepInvulnerable=isSleeping();
        if (isSleeping()) keepStill();
        combat.cancel();
        setCast(FinaleCast.IDLE);
        getPersistentData().remove("EndsustainDimensionTransition");
        savedCurtain=tag.getBoolean("FinaleCurtain");
        savedKiller=tag.hasUUID("FinaleKiller") ? tag.getUUID("FinaleKiller") : null;
    }
    public boolean isEnvironmentActive() { return !ending && !resolved && isAlive(); }
    public boolean isCombatDeathTailStarted() { return ending; }
    public final boolean isCombatDeathTailResolved() { return resolved && health!=null && health.deathApproved(); }
    public Player getLastAttackingPlayer() { return lastHurtByPlayer; }
    @Override public void heal(float amount) {
        if (health==null) super.heal(amount);
        else healthEdit(amount);
    }
    public boolean blocksExternalHealthChange() { return health!=null; }
    public boolean allowsAbsorptionWrite() { return health==null || internalAbsorption; }
    @Override public void setAbsorptionAmount(float amount) {
        if (allowsAbsorptionWrite()) super.setAbsorptionAmount(amount);
    }
    @Override public boolean isAlive() { return !retired && !isRemoved() && (ending || super.isAlive()); }
    @Override public boolean isDeadOrDying() { return !ending && super.isDeadOrDying(); }
    private boolean beginCombatDeathTail(DamageSource source) {
        if (level().isClientSide || retired || resolved || health==null || health.state().mode()!=CURTAIN) return false;
        if (ending) return true;
        TrueKillUtil.cancelPending(this);
        getPersistentData().remove(TrueKillUtil.TERMINAL_STATE_KEY);
        combat.cancel();
        setTarget(null);
        getNavigation().stop();
        ending=true;
        entityData.set(SOCIAL,PHASE_HOSTILE);
        deathSource=source;
        if (source.getEntity() instanceof Player p) setLastHurtByPlayer(p);
        starfall.begin(position());
        setDeltaMovement(Vec3.ZERO);
        setCast(new FinaleCast(FinaleSkill.CURTAIN,level().getGameTime()-health.progress(),getY(),List.of()));
        if (health.progress()==0) starfall.tick((ServerLevel)level(),0);
        playSound(SoundEvents.AMETHYST_BLOCK_RESONATE,2,.6f);
        return true;
    }
    private void tickCurtain(ServerLevel server) {
        if (health==null || !permit(PULSE,0)) return;
        int age=health.progress();
        if (age<FinaleStarfall.DURATION) {
            setDeltaMovement(Vec3.ZERO);
            if (age>0) starfall.tick(server,age);
            return;
        }
        if (health==null || !permit(FINISH,0)) return;
        starfall.close();
        server.sendParticles(ParticleTypes.END_ROD,getX(),getY()+1,getZ(),54,.35,.65,.35,.11);
        playSound(SoundEvents.AMETHYST_CLUSTER_BREAK,2,1);
        finishDeath();
    }
    private void finishDeath() {
        if (resolved || health==null || !health.deathApproved() || !health.tracked() || health.detached
                || !((ServerLevel)level()).getServer().isSameThread()) return;
        resolved=true; ending=false;
        FinaleDeaths.of((ServerLevel)level()).forget(this);
        getPersistentData().putBoolean("EndsustainCombatDeathFinalizing",true);
        publish();
        ClosingRitualCompat.forget(this);
        DamageSource source=deathSource==null ? damageSources().generic() : deathSource;
        settlement=new FinaleSettlement(source);
        try {
            super.die(source);
            health.acknowledgeDeath();
        } finally { settlement=null; }
    }
    @Override public void die(DamageSource source) {
        if (level().isClientSide) super.die(source);
        else reportDeathAttempt();
    }
    @Override public void kill() {
        if (level().isClientSide) super.kill();
        else reportDeathAttempt();
    }
    private boolean rejectRemoval(RemovalReason reason) {
        if (health==null) return false;
        if (((ServerLevel)level()).getServer().isSameThread()) {
            if (isCombatDeathTailResolved() || isAntiCheatExit() || isDeviceExit()) return false;
            // A reason is caller-supplied. Only accept the corresponding vanilla lifecycle.
            if (reason!=null && !reason.shouldDestroy() && COMMAND_CONTEXT.walk(frames -> frames.anyMatch(f -> {
                Class<?> caller=f.getDeclaringClass();
                String method=f.getMethodName();
                return switch (reason) {
                    case UNLOADED_TO_CHUNK -> caller==net.minecraft.world.level.entity.PersistentEntitySectionManager.class
                            && (method.equals("unloadEntity") || method.equals("m_157585_"));
                    case UNLOADED_WITH_PLAYER -> caller==net.minecraft.server.players.PlayerList.class;
                    case CHANGED_DIMENSION -> caller==Entity.class && (method.equals("teleportTo")
                            || method.equals("m_264318_") || method.equals("changeDimension") || method.equals("m_5489_"));
                    default -> false;
                };
            }))) return false;
        }
        reportDeathAttempt();
        return true;
    }
    public final boolean authorizeDeparture(RemovalReason reason) {
        if (rejectRemoval(reason)) return false;
        if (health!=null) health.departing=true;
        return true;
    }
    @Override public void remove(RemovalReason reason) {
        if (rejectRemoval(reason)) return;
        if (!level().isClientSide) {
            if (reason.shouldDestroy()) {
                if (level() instanceof ServerLevel level) FinaleDeaths.of(level).forget(this);
                if (isDeviceExit()) ClosingRitualCompat.forget(this);
                if (level() instanceof ServerLevel server) for (UUID id : Set.copyOf(qunUIds)) {
                    if (server.getEntity(id) instanceof QunUEntity q && getUUID().equals(q.getOwnerBoss())) q.discard();
                }
                qunUIds.clear();
                bar.removeAllPlayers();
            }
            combat.cancel();
            if (ending) starfall.close();
            DimensionPhaseManager.forget(this);
            ForgeBusEvents.markFinaleRemoval(this,reason);
        }
        super.remove(reason);
    }
}
