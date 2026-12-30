package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Boss servants never enter the player's global summon queue or reflection-based owner binding. */
@Mod.EventBusSubscriber(modid=EndSustain.MOD_ID)
public final class FinaleBladeMinions {
    static final String TAG="endsustain_pig_minion", OWNER="EndsustainPigOwner";
    private FinaleBladeMinions() {}
    private static FinaleEndsustainEntity owner(Entity entity,ServerLevel level) {
        var data=entity.getPersistentData();
        return data.hasUUID(OWNER) && level.getEntity(data.getUUID(OWNER)) instanceof FinaleEndsustainEntity boss
                && boss.canFight() && boss.combat().ownsMinion(entity.getUUID()) ? boss : null;
    }
    @SubscribeEvent public static void load(EntityJoinLevelEvent event) {
        if (event.loadedFromDisk() && event.getLevel() instanceof ServerLevel && event.getEntity().getTags().contains(TAG))
            event.setCanceled(true);
    }
    @SubscribeEvent public static void tick(LivingEvent.LivingTickEvent event) {
        var mob=event.getEntity();
        if (mob.getTags().contains(TAG) && mob.level() instanceof ServerLevel level && owner(mob,level)==null) mob.discard();
    }
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void servantHit(net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        var mob=event.getSource().getDirectEntity();
        if (mob==null || !mob.getTags().contains(TAG) || !(mob.level() instanceof ServerLevel level)) return;
        event.setCanceled(true);
        var boss=owner(mob,level);
        if (boss!=null && event.getEntity()==boss.getTarget() && event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player
                && boss.validTarget(player) && event.getAmount()>0)
            com.endsustain.combat.FinaleDamage.percent(boss,player,com.endsustain.combat.FinaleDamage.SERVANT);
    }
    @SubscribeEvent public static void retarget(LivingChangeTargetEvent event) {
        var mob=event.getEntity();
        if (!mob.getTags().contains(TAG) || !(mob.level() instanceof ServerLevel level)) return;
        var boss=owner(mob,level);
        if (boss==null || event.getNewTarget()!=null && event.getNewTarget()!=boss.getTarget()) event.setCanceled(true);
    }
}
