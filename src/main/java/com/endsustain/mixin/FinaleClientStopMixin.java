package com.endsustain.mixin;

import com.endsustain.client.FinalePresenceEffects;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
public abstract class FinaleClientStopMixin {
    @Inject(method="tickNonPassenger",at=@At("HEAD"),cancellable=true)
    private void endsustain$freeze(Entity entity,CallbackInfo ci) {
        if (FinalePresenceEffects.frozen(entity)) { entity.setOldPosAndRot(); ci.cancel(); }
    }
    @Inject(method="tickPassenger",at=@At("HEAD"),cancellable=true)
    private void endsustain$passenger(Entity mount,Entity entity,CallbackInfo ci) {
        if (FinalePresenceEffects.frozen(entity)) { entity.setOldPosAndRot(); ci.cancel(); }
    }
}
