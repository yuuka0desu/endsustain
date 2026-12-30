package com.endsustain.mixin;

import com.endsustain.combat.BladeDamagePolicy;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** 只改 Player.attack 传入 Entity.hurt 的 amount，不接收或操作被击中实体。 */
@Mixin(Player.class)
public abstract class PlayerBladeDamageMixin {
    @ModifyArg(
            method = "attack",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"
            ),
            index = 1,
            require = 1
    )
    private float endsustain$modifyBladeAmount(float vanillaAmount) {
        return BladeDamagePolicy.amountForPlayer((Player) (Object) this, vanillaAmount);
    }

    /** Player.attack 的横扫分支以 LivingEntity 静态类型调用 hurt，也必须共享同一攻击方参数策略。 */
    @ModifyArg(
            method = "attack",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/LivingEntity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"
            ),
            index = 1,
            require = 1
    )
    private float endsustain$modifyBladeSweepAmount(float vanillaAmount) {
        return BladeDamagePolicy.amountForPlayer((Player) (Object) this, vanillaAmount);
    }
}
