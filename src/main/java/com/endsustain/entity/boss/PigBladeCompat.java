package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import com.finale.blades.FinaleBladeConfig;
import com.finale.pigblade.PigBladeLogic;
import com.finale.pigblade.PigFormLogic;
import com.finale.pigblade.registry.PigBladeRegistry;
import mods.flammpfeil.slashblade.SlashBlade;
import mods.flammpfeil.slashblade.capability.slashblade.ISlashBladeState;
import mods.flammpfeil.slashblade.entity.EntityDrive;
import mods.flammpfeil.slashblade.event.SlashBladeEvent;
import mods.flammpfeil.slashblade.item.ItemSlashBlade;
import mods.flammpfeil.slashblade.registry.slashblade.SlashBladeDefinition;
import mods.flammpfeil.slashblade.registry.specialeffects.SpecialEffect;
import mods.flammpfeil.slashblade.slasharts.SlashArts;
import mods.flammpfeil.slashblade.util.KnockBacks;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;

/** This class and its nested drive are reached only behind the two mod checks. */
final class PigBladeCompat {
    private static final ResourceLocation BLADE = com.endsustain.compat.CompatHandler.PIG_BLADE;
    // Non-player proficiency. SlashBlade 1.1.23 tests requestLevel < level, not <=.
    private static final int PROFICIENCY = 31;
    private static boolean incompatible;
    private PigBladeCompat() {}

    static ItemStack acquire(FinaleEndsustainEntity boss) {
        if (incompatible) return ItemStack.EMPTY;
        try {
            var definition=boss.level().registryAccess().registry(SlashBladeDefinition.REGISTRY_KEY)
                    .flatMap(r -> r.getOptional(BLADE)).orElse(null);
            if (definition==null || !BLADE.equals(definition.getName()) || SlashBlade.RegistryEvents.Drive==null
                    || !PigBladeRegistry.PIG_PIERCE_HEART.isPresent() || !PigBladeRegistry.PIG_PIERCE_COMBO.isPresent()
                    || !PigBladeRegistry.YOU_ARE_PIG.isPresent() || !PigBladeRegistry.PIG_FORCE.isPresent()) return ItemStack.EMPTY;
            var blade=definition.getBlade();
            var state=blade.getCapability(ItemSlashBlade.BLADESTATE).orElse(null);
            if (state==null || state.getSlashArts()!=PigBladeRegistry.PIG_PIERCE_HEART.get()
                    || state.getModel().isEmpty() || state.getTexture().isEmpty()
                    || !effective(state,true) || !effective(state,false)) return ItemStack.EMPTY;
            // The temporary weapon carries exactly one charge. A canceled windup never fires.
            state.setProudSoulCount(state.getSlashArts().getProudSoulCost());
            return blade;
        } catch (LinkageError | IllegalStateException ex) {
            incompatible=true;
            EndSustain.LOGGER.warn("蘸酱刀接口不匹配，保留原技能",ex);
            return ItemStack.EMPTY;
        }
    }
    private static ISlashBladeState state(ItemStack blade) {
        return blade.getCapability(ItemSlashBlade.BLADESTATE).orElseThrow(IllegalStateException::new);
    }
    private static boolean effective(ISlashBladeState state,boolean slash) {
        var effect=slash ? PigBladeRegistry.YOU_ARE_PIG : PigBladeRegistry.PIG_FORCE;
        return state.hasSpecialEffect(effect.getId()) && SpecialEffect.isEffective(effect.get(),PROFICIENCY);
    }
    static int souls(ItemStack blade) { return state(blade).getProudSoulCount(); }
    static double bonus(ItemStack blade) {
        return effective(state(blade),false) ? FinaleBladeConfig.PIG_FORCE_BONUS.get() : -1;
    }
    static int lifetime() { return FinaleBladeConfig.PIG_MINION_LIFETIME.get(); }
    static double debuffChance() { return FinaleBladeConfig.PIG_DEBUFF_CHANCE.get(); }
    static LivingEntity transform(LivingEntity target,FinaleEndsustainEntity owner,float amount) {
        if (PigFormLogic.isBossLike(target) || !PigFormLogic.isValidTarget(target)) return null;
        return PigFormLogic.transform(target,owner,amount);
    }

    static double swing(FinaleEndsustainEntity boss,ItemStack blade,int age) {
        var state=state(blade);
        var event=new SlashBladeEvent.DoSlashEvent(blade,state,boss,age==FinaleSkill.DRAW_FIRST ? 30 : -30,
                false,state.getBaseAttackModifier(),KnockBacks.cancel);
        if (MinecraftForge.EVENT_BUS.post(event)) return 0;
        return Math.max(0,event.getDamage());
    }
    static double slashDamage(ItemStack blade,double swing) {
        if (!effective(state(blade),true)) return 0;
        return Math.max(1,swing*FinaleBladeConfig.PIG_SLASH_DAMAGE_RATIO.get());
    }
    static boolean release(FinaleEndsustainEntity boss,ItemStack blade,Vec3 direction,FinaleBladeCombat combat) {
        var state=state(blade);
        var art=state.getSlashArts();
        if (art!=PigBladeRegistry.PIG_PIERCE_HEART.get() || souls(blade)<art.getProudSoulCost()) return false;
        var combo=art.doArts(SlashArts.ArtsType.Success,boss);
        if (!PigBladeRegistry.PIG_PIERCE_COMBO.getId().equals(combo)) return false;
        state.setProudSoulCount(souls(blade)-art.getProudSoulCost());
        state.setLastActionTime(boss.level().getGameTime());
        state.setComboSeq(combo);
        // The addon's combo delegates to a Player-only release. Preserve its exact fan and config here.
        int count=FinaleBladeConfig.PIG_SWORD_COUNT.get();
        double damage=Math.max(2,state.getBaseAttackModifier()*FinaleBladeConfig.PIG_SA_DAMAGE_MULTIPLIER.get());
        for (int i=0;i<count;i++) combat.launch(PigBladeLogic.yawRotate(direction,FinaleSkill.spread(i,count)),damage);
        return true;
    }
    static Entity spawn(ServerLevel level,FinaleEndsustainEntity boss,Vec3 start,Vec3 direction) {
        var drive=new BossDrive(level);
        drive.setShooter(boss);
        drive.setPos(start);
        drive.setDamage(0);
        drive.setSpeed(2.5f);
        drive.shoot(direction.x,direction.y,direction.z,2.5f,0);
        drive.setRotationRoll(0);
        drive.setColor(0xFFB57BE6);
        drive.setBaseSize(1.5f);
        drive.setIsCritical(false);
        drive.setKnockBack(KnockBacks.cancel);
        drive.setLifetime(20);
        drive.addTag(PigBladeLogic.PIG_SWORD_TAG);
        drive.addTag("endsustain_pig_drive");
        return level.addFreshEntity(drive) ? drive : null;
    }
    // Keep the registered entity type, spawn packet and client renderer. EntityDrive.tick invokes
    // AttackManager even at zero damage; only the boss advances server flight and resolves contact.
    private static final class BossDrive extends EntityDrive {
        BossDrive(ServerLevel level) { super(SlashBlade.RegistryEvents.Drive,level); }
        @Override public void tick() {
            if (tickCount>22 || !(getShooter() instanceof FinaleEndsustainEntity boss) || !boss.canFight()) discard();
        }
        @Override public boolean shouldBeSaved() { return false; }
    }
}
