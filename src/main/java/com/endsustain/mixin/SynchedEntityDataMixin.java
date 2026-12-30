package com.endsustain.mixin;

import com.endsustain.combat.TerminalDeathStateAccess;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.endsustain.combat.TerminalDataAccess;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SynchedEntityData.class)
public abstract class SynchedEntityDataMixin implements TerminalDataAccess {
    @Shadow @Final private Entity entity;
    @Unique private TerminalDataAccess.Read<EntityDataAccessor<Float>> endsustain$read;
    @Unique private boolean endsustain$observing;
    @Unique private boolean endsustain$progressed;

    @Override public EntityDataAccessor<Float> endsustain$healthSlot() {
        if (!(entity instanceof LivingEntity living) || endsustain$read != null) return null;
        var read = new TerminalDataAccess.Read<EntityDataAccessor<Float>>();
        endsustain$read = read;
        try {
            return read.resolve(living.getHealth());
        } finally {
            endsustain$read = null;
        }
    }

    @SuppressWarnings("unchecked")
    @Inject(method = "get", at = @At("RETURN"))
    private void endsustain$trackRead(EntityDataAccessor<?> key, CallbackInfoReturnable<?> cir) {
        if (endsustain$read != null && key.getSerializer() == EntityDataSerializers.FLOAT
                && cir.getReturnValue() instanceof Float value) {
            endsustain$read.record((EntityDataAccessor<Float>) key, value);
        }
    }

    @Override public void endsustain$observeAnimation(boolean active) { endsustain$observing = active; }
    @Override public boolean endsustain$takeProgress() {
        boolean result = endsustain$progressed;
        endsustain$progressed = false;
        return result;
    }

    @Inject(method="set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V",
            at=@At("HEAD"),cancellable=true)
    private void endsustain$guardHp(EntityDataAccessor<?> key, Object value, boolean force, CallbackInfo ci) {
        // 仅在死亡回调内观察计数器；既允许递增帧号，也允许倒计时。
        if (endsustain$observing && value instanceof Integer next
                && ((SynchedEntityData) (Object) this).get(key) instanceof Integer previous
                && Math.abs((long) next - previous) == 1) endsustain$progressed = true;
        if (value instanceof Float hp && entity instanceof TerminalDeathStateAccess guard
                && guard.endsustain$rejectRestore(key.getId(), hp)) ci.cancel();
    }

    @Inject(method="assignValue",at=@At("HEAD"),cancellable=true)
    private void endsustain$guardAssign(SynchedEntityData.DataItem<?> item, SynchedEntityData.DataValue<?> value,
                                       CallbackInfo ci) {
        if (value.value() instanceof Float hp && entity instanceof TerminalDeathStateAccess guard
                && guard.endsustain$rejectRestore(value.id(), hp)) ci.cancel();
    }
}
