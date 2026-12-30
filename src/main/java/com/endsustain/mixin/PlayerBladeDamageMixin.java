package com.endsustain.mixin;

import com.endsustain.combat.BladeDamagePolicy;
import com.endsustain.combat.BladeKillChain;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** 通过原版攻击准入后才登记；实际伤害仍由原攻击发出。 */
@Mixin(Player.class)
public abstract class PlayerBladeDamageMixin {
    @Inject(method = "attack", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private void endsustain$trackBladeHit(Entity target, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayer player && BladeDamagePolicy.armed(player)) {
            BladeKillChain.capture(target, player.damageSources().playerAttack(player));
        }
    }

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
