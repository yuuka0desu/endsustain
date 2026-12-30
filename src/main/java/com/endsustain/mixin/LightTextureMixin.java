package com.endsustain.mixin;

import com.endsustain.client.FinalePresenceEffects;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.LightTexture;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LightTexture.class)
public abstract class LightTextureMixin {
    @Shadow @Final private NativeImage lightPixels;

    // TAIL also runs on clean frames. Tint only freshly rebuilt pixels, just before vanilla uploads them.
    @Inject(method = "updateLightTexture", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/DynamicTexture;upload()V"))
    private void endsustain$twilight(float partialTick, CallbackInfo ci) {
        if (!FinalePresenceEffects.isGlobalEnvironmentActive()) return;
        // Compress sunlight to violet twilight without erasing torchlight or the boss silhouette.
        for (int block=0;block<16;block++) for (int sky=1;sky<16;sky++) {
            int base=lightPixels.getPixelRGBA(block,0), color=lightPixels.getPixelRGBA(block,sky);
            int r=Math.max(base&255,(int)((color&255)*.64f));
            int g=Math.max(base>>8&255,(int)((color>>8&255)*.57f));
            int b=Math.max(base>>16&255,(int)((color>>16&255)*.82f));
            lightPixels.setPixelRGBA(block,sky,0xff000000 | b<<16 | g<<8 | r);
        }
    }
}
