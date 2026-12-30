package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import com.endsustain.network.EndSustainNetwork;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Server-thread only. Identity prevents a respawned player from inheriting a restriction.
 * The visual time stop is shorter than the cast and cannot own this lifecycle. */
@Mod.EventBusSubscriber(modid=EndSustain.MOD_ID)
public final class FinaleJumpLock {
    private static final Map<FinaleEndsustainEntity,ServerPlayer> locks=new IdentityHashMap<>();
    private FinaleJumpLock() {}
    static void begin(FinaleEndsustainEntity boss,ServerPlayer player) {
        locks.put(boss,player);
        EndSustainNetwork.ultimate(player,boss.getId(),3,60);
    }
    static void release(FinaleEndsustainEntity boss) {
        ServerPlayer player=locks.remove(boss);
        if (player!=null && player.connection!=null && !player.isRemoved())
            EndSustainNetwork.ultimate(player,boss.getId(),3,0);
    }
    public static boolean active(ServerPlayer player) { return locks.containsValue(player); }
    private static void leave(Object player) {
        if (!(player instanceof ServerPlayer target) || locks.isEmpty()) return;
        for (var boss:List.copyOf(locks.keySet())) if (locks.get(boss)==target) boss.combat().cancel();
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { leave(event.getEntity()); }
    @SubscribeEvent public static void transfer(PlayerEvent.PlayerChangedDimensionEvent event) { leave(event.getEntity()); }
    @SubscribeEvent public static void died(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) leave(player);
    }
    @SubscribeEvent public static void clear(ServerStoppedEvent event) { locks.clear(); }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || locks.isEmpty()) return;
        for (var boss:List.copyOf(locks.keySet())) {
            var player=locks.get(boss);
            if (player==null) continue;
            int age=boss.getAttackTick();
            if (boss.isRemoved() || !boss.canFight() || !boss.validTarget(player) || boss.getTarget()!=player
                    || age>=boss.cast().tempo().ticks(FinaleSkill.ULTIMATE.duration()) || boss.combat().current()!=FinaleSkill.ULTIMATE) {
                boss.combat().cancel(); release(boss);
            } else if (age>0 && age%20==0) EndSustainNetwork.ultimate(player,boss.getId(),3,60);
        }
    }
}
