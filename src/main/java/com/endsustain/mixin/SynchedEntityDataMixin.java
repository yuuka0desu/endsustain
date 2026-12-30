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

/** Only the living entity's vanilla HP slot is guarded, never unrelated numeric data. */
@Mixin(SynchedEntityData.class)
public abstract class SynchedEntityDataMixin {
    @Shadow @Final private Entity entity;

    @Inject(method="set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V",
            at=@At("HEAD"),cancellable=true)
    private void endsustain$guardHp(EntityDataAccessor<?> key, Object value, boolean force, CallbackInfo ci) {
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
