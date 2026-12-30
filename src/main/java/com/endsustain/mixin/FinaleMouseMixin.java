package com.endsustain.mixin;

import com.endsustain.client.FinalePresenceEffects;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class FinaleMouseMixin {
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;
    @Inject(method={"onPress","onScroll"},at=@At("HEAD"),cancellable=true)
    private void endsustain$buttons(CallbackInfo ci) { if (FinalePresenceEffects.locked()) ci.cancel(); }
    @Inject(method="turnPlayer",at=@At("HEAD"),cancellable=true)
    private void endsustain$look(CallbackInfo ci) {
        if (FinalePresenceEffects.locked()) { accumulatedDX=accumulatedDY=0; ci.cancel(); }
    }
}
