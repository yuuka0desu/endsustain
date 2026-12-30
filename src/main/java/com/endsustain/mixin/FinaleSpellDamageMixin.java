package com.endsustain.mixin;

import com.endsustain.entity.boss.FinaleSpells;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Measure the HP actually lost after armour, absorption and cancellation. Both classes
 * implement actuallyHurt. No event estimate and no second hurt() for the bonus. */
@Mixin({LivingEntity.class,Player.class})
public abstract class FinaleSpellDamageMixin {
    @Unique private FinaleSpells endsustain$spell;
    @Unique private DamageSource endsustain$spellSource;
    @Unique private float endsustain$before;
    @Unique private int endsustain$nested;

    @Inject(method="actuallyHurt",at=@At("HEAD"))
    private void endsustain$measure(DamageSource source,float amount,CallbackInfo ci) {
        if (endsustain$spell!=null) { ++endsustain$nested; return; }
        LivingEntity self=(LivingEntity)(Object)this;
        var spell=FinaleSpells.source(self,source);
        if (spell!=null) {
            endsustain$spell=spell;
            endsustain$spellSource=source;
            endsustain$before=self.getHealth();
        }
    }
    @Inject(method="actuallyHurt",at=@At("RETURN"))
    private void endsustain$bonus(DamageSource source,float amount,CallbackInfo ci) {
        if (endsustain$spell==null) return;
        if (endsustain$nested>0) { --endsustain$nested; return; }
        LivingEntity self=(LivingEntity)(Object)this;
        var spell=endsustain$spell;
        boolean matched=source==endsustain$spellSource;
        endsustain$spell=null;
        endsustain$spellSource=null;
        if (matched) spell.damage(self,endsustain$before-self.getHealth());
    }
}
