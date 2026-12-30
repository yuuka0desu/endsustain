package com.endsustain.mixin;

import com.endsustain.entity.boss.FinaleStarfall;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 只关闭尾杀星辰矢的主动寻敌；保留原弹体的飞行、同步和拖尾。 */
@Pseudo
@Mixin(targets = "com.mega.revelationfix.common.entity.projectile.StarArrow", remap = false)
public abstract class FinaleStarArrowMixin {
    @Inject(method = "isSeek()Z", at = @At("HEAD"), cancellable = true, remap = false)
    private void endsustain$keepRainVertical(CallbackInfoReturnable<Boolean> result) {
        // 目标由服务端选择并同步，未标记的玩家星辰矢沿用原逻辑。
        if (((Entity) (Object) this).getTags().contains(FinaleStarfall.TAG)) {
            result.setReturnValue(false);
        }
    }
}
