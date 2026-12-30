package com.endsustain.mixin;

import com.endsustain.combat.TerminalDeathStateAccess;
import com.endsustain.combat.TerminalDataAccess;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.ForgeHooks;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** All guards belong to this exact server entity, not its UUID, tags or save data. */
@Mixin(value = LivingEntity.class, priority = 2000)
public abstract class LivingEntityTerminalStateMixin implements TerminalDeathStateAccess {
    @Shadow protected boolean dead;
    @Shadow @Final private static EntityDataAccessor<Float> DATA_HEALTH_ID;
    @Unique private boolean endsustain$starfallDeath;
    @Unique private boolean endsustain$terminal;
    @Unique private boolean endsustain$event;
    @Unique private boolean endsustain$loot;
    @Unique private boolean endsustain$watchDead;
    @Unique private EntityDataAccessor<Float> endsustain$healthSlot;
    @Unique private DamageSource endsustain$terminalSource;

    @Override public void endsustain$setTerminalSource(DamageSource source) {
        endsustain$terminalSource = source;
    }

    @ModifyVariable(method = "die", at = @At("HEAD"), argsOnly = true)
    private DamageSource endsustain$preserveHit(DamageSource source) {
        return endsustain$terminal && endsustain$terminalSource != null ? endsustain$terminalSource : source;
    }

    @Inject(method = "baseTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;tickDeath()V"))
    private void endsustain$enterAnimation(CallbackInfo ci) {
        if (endsustain$terminal && ((LivingEntity) (Object) this).getEntityData() instanceof TerminalDataAccess data)
            data.endsustain$observeAnimation(true);
    }

    @Inject(method = "baseTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;tickDeath()V", shift = At.Shift.AFTER))
    private void endsustain$leaveAnimation(CallbackInfo ci) {
        if (endsustain$terminal && ((LivingEntity) (Object) this).getEntityData() instanceof TerminalDataAccess data)
            data.endsustain$observeAnimation(false);
    }

    @Override public void endsustain$watchPrematureDeath() { endsustain$watchDead = !dead; }
    @Override public boolean endsustain$prematureDeath() {
        return endsustain$terminal && endsustain$watchDead && dead && !endsustain$event && !endsustain$loot;
    }

    @Inject(method="jumpFromGround",at=@At("HEAD"),cancellable=true)
    private void endsustain$stopJump(CallbackInfo ci) {
        if ((Object)this instanceof ServerPlayer p && com.endsustain.entity.boss.FinaleJumpLock.active(p)) ci.cancel();
    }

    @Override public boolean endsustain$isStarfallDeath() { return endsustain$starfallDeath; }

    @Override public void endsustain$beginStarfallDeath(DamageSource source) {
        if (!((Object) this instanceof ServerPlayer player) || endsustain$starfallDeath || endsustain$terminal
                || !player.isAlive() || player.isCreative() || player.isSpectator()) return;
        player.getCombatTracker().recordDamage(source, player.getHealth());
        List<SynchedEntityData.DataValue<?>> zero = List.of(SynchedEntityData.DataValue.create(DATA_HEALTH_ID, 0F));
        endsustain$starfallDeath = true;
        player.getEntityData().assignValues(zero);
        player.serverLevel().getChunkSource().broadcastAndSend(player,
                new ClientboundSetEntityDataPacket(player.getId(), zero));
        player.die(source);
    }

    @Unique private long endsustain$guardUntil = Long.MIN_VALUE;
    @Unique private float endsustain$ceiling;

    @Override public boolean endsustain$rejectRestore(int dataId,float value) {
        if (endsustain$terminal && endsustain$healthSlot != null && dataId == endsustain$healthSlot.getId())
            return value != 0;
        if (dataId!=DATA_HEALTH_ID.getId()) return false;
        if ((Object)this instanceof com.endsustain.entity.boss.FinaleEndsustainEntity boss) return boss.rejectHealthWrite(value);
        if (endsustain$starfallDeath || endsustain$terminal) return value!=0;
        if (endsustain$guardUntil==Long.MIN_VALUE) return false;
        LivingEntity self=(LivingEntity)(Object)this;
        if (self.level().getGameTime()>endsustain$guardUntil) {
            endsustain$guardUntil=Long.MIN_VALUE;
            return false;
        }
        return !Float.isFinite(value) || value>endsustain$ceiling;
    }

    @Override public boolean endsustain$deductHealth(DamageSource source,float amount) {
        LivingEntity self=(LivingEntity)(Object)this;
        if (!(self.level() instanceof net.minecraft.server.level.ServerLevel level) || !self.isAlive()
                || dead || !Float.isFinite(amount) || amount<=0 || endsustain$starfallDeath || endsustain$terminal) return false;
        if (self instanceof com.endsustain.entity.boss.FinaleEndsustainEntity) return false;
        float before=self.getHealth();
        if (!Float.isFinite(before) || before<=0) return false;
        float after=Math.max(0,before-amount);
        endsustain$guardUntil=level.getGameTime()+1;
        endsustain$ceiling=after;
        if (self instanceof ServerPlayer p) {
            com.endsustain.progress.FinaleActiveSkills.capPillarSnapshot(p,after);
            if (after==0) { endsustain$beginStarfallDeath(source); return endsustain$starfallDeath; }
        }
        self.getCombatTracker().recordDamage(source,before-after);
        self.getEntityData().set(DATA_HEALTH_ID,after,true);
        if (after==0 && !dead) self.die(source);
        return true;
    }

    @Inject(method = "setHealth", at = @At("HEAD"), cancellable = true)
    private void endsustain$keepStarfallDeath(float health, CallbackInfo ci) {
        if (endsustain$starfallDeath || endsustain$rejectRestore(DATA_HEALTH_ID.getId(),health)) ci.cancel();
    }

    @Inject(method = "heal", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardBossHeal(float amount, CallbackInfo ci) {
        if ((Object)this instanceof com.endsustain.entity.boss.FinaleEndsustainEntity boss
                && boss.blocksExternalHealthChange()) ci.cancel();
    }

    @Inject(method = "setAbsorptionAmount", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardBossAbsorption(float amount, CallbackInfo ci) {
        if ((Object)this instanceof com.endsustain.entity.boss.FinaleEndsustainEntity boss
                && !boss.allowsAbsorptionWrite()) ci.cancel();
    }

    @Inject(method = "getHealth", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardBossDamage(CallbackInfoReturnable<Float> cir) {
        if (endsustain$starfallDeath) {
            cir.setReturnValue(0.0F);
        } else if (endsustain$guardUntil != Long.MIN_VALUE) {
            LivingEntity self = (LivingEntity) (Object) this;
            if (self.level().getGameTime() <= endsustain$guardUntil && self.getEntityData().get(DATA_HEALTH_ID) > endsustain$ceiling)
                cir.setReturnValue(endsustain$ceiling);
        }
    }

    @Override public boolean endsustain$isTerminal() { return endsustain$terminal; }
    @Override public void endsustain$setTerminal(boolean enabled) {
        endsustain$terminal = enabled;
        if (!enabled) {
            endsustain$event = false;
            endsustain$loot = false;
            endsustain$watchDead = false;
            endsustain$terminalSource = null;
            endsustain$healthSlot = null;
            if (((LivingEntity) (Object) this).getEntityData() instanceof TerminalDataAccess data) {
                data.endsustain$observeAnimation(false);
                data.endsustain$takeProgress();
            }
        }
    }
    @Override public boolean endsustain$deathTransactionStarted() { return dead; }
    @Override public boolean endsustain$terminalLootStarted() { return endsustain$loot; }
    @Override public boolean endsustain$terminalEventStarted() { return endsustain$event; }
    @Override public void endsustain$enterTerminalEvent() { endsustain$event = true; }

    @Override public void endsustain$zeroTerminalHealth() {
        if (!endsustain$terminal) return;
        LivingEntity self = (LivingEntity) (Object) this;
        var data = self.getEntityData();
        // 只接纳一次真实读血期间唯一且与返回值一致的浮点槽，其他属性一律不写。
        if (!(self instanceof ServerPlayer) && data instanceof TerminalDataAccess probe) {
            endsustain$healthSlot = probe.endsustain$healthSlot();
            if (endsustain$healthSlot != null && endsustain$healthSlot.getId() != DATA_HEALTH_ID.getId()) {
                data.set(endsustain$healthSlot, 0F, true);
            }
        }
        data.set(DATA_HEALTH_ID, 0F, true);
    }

    /** A stopped subclass is not a completed transaction. Invoke only vanilla LivingEntity.die here. */
    @Override public void endsustain$runBaseDeath(DamageSource source) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!endsustain$terminal || endsustain$event || endsustain$loot || self.isRemoved() || self instanceof ServerPlayer) return;
        if (dead && !endsustain$prematureDeath()) return;
        var signature = MethodType.methodType(void.class, DamageSource.class);
        var lookup = MethodHandles.lookup();
        for (String method : new String[]{"die", "m_6667_"}) {
            java.lang.invoke.MethodHandle base;
            try {
                base = lookup.findSpecial(LivingEntity.class, method, signature, LivingEntity.class);
            } catch (NoSuchMethodException missing) {
                continue;
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException(ex);
            }
            try {
                base.invokeExact(self, source);
                return;
            } catch (RuntimeException | Error ex) {
                throw ex;
            } catch (Throwable ex) {
                throw new IllegalStateException(ex);
            }
        }
        throw new IllegalStateException("Missing vanilla LivingEntity.die");
    }

    // Guard the vanilla base methods too: direct invokespecial calls bypass subclass overrides.
    @Inject(method="die",at=@At("HEAD"),cancellable=true)
    private void endsustain$requireDeathPermit(DamageSource source,CallbackInfo ci) {
        if ((Object)this instanceof com.endsustain.entity.boss.FinaleEndsustainEntity boss
                && !boss.level().isClientSide && !boss.enterBaseDeath(source)) ci.cancel();
    }
    @Inject(method="dropExperience",at=@At("HEAD"),cancellable=true)
    private void endsustain$requireXpPermit(CallbackInfo ci) {
        if ((Object)this instanceof com.endsustain.entity.boss.FinaleEndsustainEntity boss && !boss.claimDeathExperience()) {
            boss.reportDeathAttempt();
            ci.cancel();
        }
    }
    @Inject(method={"dropEquipment","dropCustomDeathLoot","dropFromLootTable"},at=@At("HEAD"),cancellable=true)
    private void endsustain$requireLootPermit(CallbackInfo ci) {
        if ((Object)this instanceof com.endsustain.entity.boss.FinaleEndsustainEntity boss && !boss.permitsDeathLoot()) {
            boss.reportDeathAttempt();
            ci.cancel();
        }
    }
    @Inject(method = "dropAllDeathLoot", at = @At("HEAD"), cancellable = true)
    private void endsustain$trackLoot(DamageSource source, CallbackInfo ci) {
        if ((Object)this instanceof com.endsustain.entity.boss.FinaleEndsustainEntity boss) {
            if (!boss.enterDeathLoot(source)) ci.cancel();
            return;
        }
        if (!endsustain$terminal) return;
        if (endsustain$loot) ci.cancel();
        else endsustain$loot = true;
    }

    @Redirect(method = "die", at = @At(value = "INVOKE", remap = false,
            target = "Lnet/minecraftforge/common/ForgeHooks;onLivingDeath(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)Z"))
    private boolean endsustain$forceDeathEntry(LivingEntity entity, DamageSource source) {
        if (entity instanceof com.endsustain.entity.boss.FinaleEndsustainEntity boss && !boss.level().isClientSide) {
            if (!boss.permitsDeathEvent(source)) return true;
            ForgeHooks.onLivingDeath(entity,source);
            return false; // The external ledger has already committed this one death.
        }
        if (!endsustain$terminal) return ForgeHooks.onLivingDeath(entity, source);
        if (endsustain$event) return true;
        // Only undo a write made during this hit, never a death that predates it.
        if (endsustain$prematureDeath()) dead = false;
        endsustain$event = true;
        ForgeHooks.onLivingDeath(entity, source);
        return false;
    }
}
