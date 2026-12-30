package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Only transient multipliers: gear, potions and base stats may change while an effect is active. */
@Mod.EventBusSubscriber(modid=EndSustain.MOD_ID)
public final class FinaleModifiers {
    private static final UUID SPEED = UUID.fromString("33bf8f03-14d0-471a-a04f-5916058007b8");
    private static final UUID DISARM = UUID.fromString("15c5179d-27da-466a-b8d7-2d45c70a1f34");
    private static final Map<ServerPlayer,FinaleModifiers> ACTIVE = new HashMap<>();
    private record Slow(double factor, int tick) {}
    private final Map<UUID,Slow> slows = new HashMap<>();
    private int disarmedUntil;

    private static void apply(ServerPlayer player, Attribute key, UUID id, double factor) {
        var stat = player.getAttribute(key);
        if (stat == null) return;
        var old = stat.getModifier(id);
        if (old != null && old.getAmount() == factor - 1) return;
        if (old != null) stat.removeModifier(id);
        if (factor < 1) stat.addTransientModifier(new AttributeModifier(id, "endsustain.finale." + key.getDescriptionId(),
                factor - 1, AttributeModifier.Operation.MULTIPLY_TOTAL));
    }
    private void speed(ServerPlayer p) {
        double factor = 1;
        for (var slow : slows.values()) factor = Math.min(factor,slow.factor);
        apply(p,Attributes.MOVEMENT_SPEED,SPEED,factor);
    }
    static void slow(ServerPlayer p, UUID source, double factor) {
        var state = ACTIVE.computeIfAbsent(p,k -> new FinaleModifiers());
        state.slows.put(source,new Slow(factor,p.serverLevel().getServer().getTickCount()));
        state.speed(p);
    }
    static void release(UUID source) {
        ACTIVE.forEach((p,state) -> { if (state.slows.remove(source)!=null) state.speed(p); });
    }
    static void disarm(ServerPlayer p) {
        var state = ACTIVE.computeIfAbsent(p,k -> new FinaleModifiers());
        state.disarmedUntil = p.serverLevel().getServer().getTickCount() + FinaleSkill.DISARM_TICKS;
        apply(p,Attributes.ATTACK_DAMAGE,DISARM,0);
    }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ACTIVE.isEmpty()) return;
        int now = event.getServer().getTickCount();
        ACTIVE.entrySet().removeIf(e -> {
            ServerPlayer p=e.getKey(); var state=e.getValue();
            boolean gone = p.isRemoved() || !p.isAlive() || p.isSpectator() || p.isCreative();
            state.slows.values().removeIf(s -> gone || s.tick != now);
            state.speed(p);
            boolean disarmed = !gone && now < state.disarmedUntil;
            apply(p,Attributes.ATTACK_DAMAGE,DISARM,disarmed ? 0 : 1);
            return !disarmed && state.slows.isEmpty();
        });
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && ACTIVE.remove(p)!=null) {
            apply(p,Attributes.MOVEMENT_SPEED,SPEED,1);
            apply(p,Attributes.ATTACK_DAMAGE,DISARM,1);
        }
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent event) { ACTIVE.clear(); }
}
