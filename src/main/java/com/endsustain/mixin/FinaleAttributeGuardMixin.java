package com.endsustain.mixin;

import com.endsustain.entity.boss.FinaleHealthGuard;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;
import java.util.UUID;

/** 屏蔽所有外部来源对蘸酱最大生命属性的修改，仅放行账本投影的内部同步。 */
@Mixin(AttributeInstance.class)
public abstract class FinaleAttributeGuardMixin {
    private boolean endsustain$blocked() {
        return FinaleHealthGuard.blocksMutation((AttributeInstance)(Object)this);
    }

    @Inject(method = "setBaseValue", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardBaseValue(double value, CallbackInfo ci) {
        if (endsustain$blocked()) ci.cancel();
    }

    @Inject(method = "addTransientModifier", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardTransientModifier(AttributeModifier modifier, CallbackInfo ci) {
        if (endsustain$blocked()) ci.cancel();
    }

    @Inject(method = "addPermanentModifier", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardPermanentModifier(AttributeModifier modifier, CallbackInfo ci) {
        if (endsustain$blocked()) ci.cancel();
    }

    @Inject(method = "removeModifier(Lnet/minecraft/world/entity/ai/attributes/AttributeModifier;)V",
            at = @At("HEAD"), cancellable = true)
    private void endsustain$guardRemoveModifier(AttributeModifier modifier, CallbackInfo ci) {
        if (endsustain$blocked()) ci.cancel();
    }

    @Inject(method = "removeModifier(Ljava/util/UUID;)V", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardRemoveModifier(UUID id, CallbackInfo ci) {
        if (endsustain$blocked()) ci.cancel();
    }

    @Inject(method = "removePermanentModifier", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardRemovePermanentModifier(UUID id, CallbackInfoReturnable<Boolean> cir) {
        if (endsustain$blocked()) cir.setReturnValue(false);
    }

    @Inject(method = "removeModifiers", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardRemoveModifiers(CallbackInfo ci) {
        if (endsustain$blocked()) ci.cancel();
    }

    @Inject(method = "replaceFrom", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardReplaceFrom(AttributeInstance source, CallbackInfo ci) {
        if (endsustain$blocked()) ci.cancel();
    }

    @Inject(method = "load", at = @At("HEAD"), cancellable = true)
    private void endsustain$guardLoad(CompoundTag tag, CallbackInfo ci) {
        if (endsustain$blocked()) ci.cancel();
    }

    @Inject(method = "getModifiers(Lnet/minecraft/world/entity/ai/attributes/AttributeModifier$Operation;)Ljava/util/Set;",
            at = @At("RETURN"), cancellable = true)
    private void endsustain$guardModifierSet(AttributeModifier.Operation operation,
                                             CallbackInfoReturnable<Set<AttributeModifier>> cir) {
        if (FinaleHealthGuard.isProtectedMax((AttributeInstance)(Object)this)) {
            cir.setReturnValue(Set.copyOf(cir.getReturnValue()));
        }
    }

    /** 受保护最大生命实例跳过 RangedAttribute 上限夹取（原版 1024，AttributeFix 为 100 万）。 */
    @Inject(method = "getValue", at = @At("HEAD"), cancellable = true)
    private void endsustain$unclampedMaxValue(CallbackInfoReturnable<Double> cir) {
        AttributeInstance self = (AttributeInstance)(Object)this;
        if (FinaleHealthGuard.isProtectedMax(self)) cir.setReturnValue(FinaleHealthGuard.protectedMaxValue(self));
    }
}
