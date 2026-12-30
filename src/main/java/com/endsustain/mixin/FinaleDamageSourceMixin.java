package com.endsustain.mixin;

import com.endsustain.combat.FinaleDamage;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Only this hit bypasses mitigation. Never change a shared damage type or the victim's hurt timer. */
@Mixin(DamageSource.class)
public abstract class FinaleDamageSourceMixin {
    @Inject(method = "is(Lnet/minecraft/tags/TagKey;)Z", at = @At("HEAD"), cancellable = true)
    private void endsustain$bossDamage(TagKey<DamageType> tag, CallbackInfoReturnable<Boolean> cir) {
        if (tag != DamageTypeTags.BYPASSES_ARMOR && tag != DamageTypeTags.BYPASSES_ENCHANTMENTS
                && tag != DamageTypeTags.BYPASSES_RESISTANCE && tag != DamageTypeTags.BYPASSES_COOLDOWN) return;
        if (FinaleDamage.fromBoss((DamageSource)(Object)this)) cir.setReturnValue(true);
    }
}
