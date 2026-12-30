package com.endsustain.mixin;

import com.endsustain.client.FinalePresenceEffects;
import net.minecraft.client.KeyboardHandler;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public abstract class FinaleKeyboardMixin {
    @Inject(method="keyPress",at=@At("HEAD"),cancellable=true)
    private void endsustain$key(long window,int key,int scan,int action,int mods,CallbackInfo ci) {
        if (FinalePresenceEffects.locked() && key!=GLFW.GLFW_KEY_ESCAPE && action!=GLFW.GLFW_RELEASE) {
            ci.cancel();
            return;
        }
        // Resolve the pack's shared Z binding before the YSM wheel consumes the press.
        if (action != GLFW.GLFW_PRESS || mods != 0 || !com.endsustain.client.FinalePathKeyHandler.OPEN.matches(key, scan)) return;
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (window != mc.getWindow().getWindow() || mc.screen != null || mc.getOverlay() != null
                || mc.player == null || mc.level == null || com.endsustain.assistant.GuideService.worn(mc.player).isEmpty()) return;
        com.endsustain.client.FinalePathClientState.openPending();
        com.endsustain.network.EndSustainNetwork.requestFinalePath();
        ci.cancel();
    }
    @Inject(method="charTyped",at=@At("HEAD"),cancellable=true)
    private void endsustain$text(CallbackInfo ci) { if (FinalePresenceEffects.locked()) ci.cancel(); }
}
