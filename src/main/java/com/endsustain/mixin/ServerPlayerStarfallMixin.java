package com.endsustain.mixin;

import com.endsustain.combat.TerminalDeathStateAccess;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.ForgeHooks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** ServerPlayer 覆写了 die，不经过 LivingEntity.die 的拦截点。 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerStarfallMixin {
    @Unique private boolean endsustain$starfallCommitted;

    @org.spongepowered.asm.mixin.injection.Inject(method="awardKillScore",at=@At("HEAD"),cancellable=true)
    private void endsustain$requireKillPermit(net.minecraft.world.entity.Entity victim,int score,DamageSource source,
                                               org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
        if (victim instanceof com.endsustain.entity.boss.FinaleEndsustainEntity boss && !boss.claimKillScore(source)) {
            boss.reportDeathAttempt();
            ci.cancel();
        }
    }

    @Redirect(method = "die", at = @At(value = "INVOKE", remap = false,
            target = "Lnet/minecraftforge/common/ForgeHooks;onLivingDeath(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)Z"))
    private boolean endsustain$commitStarfallOnce(LivingEntity player, DamageSource source) {
        var access = (TerminalDeathStateAccess) player;
        if (access.endsustain$isTerminal()) {
            if (access.endsustain$terminalEventStarted()) return true;
            access.endsustain$enterTerminalEvent();
            ForgeHooks.onLivingDeath(player, source);
            return false;
        }
        if (!access.endsustain$isStarfallDeath()) return ForgeHooks.onLivingDeath(player, source);
        // 尾杀不触发取消死亡和原地复活；保留其后的原版死亡包、掉落、统计和重生。
        if (endsustain$starfallCommitted) return true;
        endsustain$starfallCommitted = true;
        return false;
    }
}
