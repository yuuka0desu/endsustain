package com.endsustain.mixin;

import com.endsustain.entity.boss.FinaleEndsustainEntity;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** setRemoved is final. Chunk unload and change-dimension are not destructive exits. */
@Mixin(Entity.class)
public abstract class FinaleRemovalMixin {
    @Inject(method="setRemoved",at=@At("HEAD"),cancellable=true)
    private void endsustain$keepEncounter(Entity.RemovalReason reason,CallbackInfo ci) {
        if ((Object)this instanceof FinaleEndsustainEntity boss && !boss.authorizeDeparture(reason)) ci.cancel();
    }
}
