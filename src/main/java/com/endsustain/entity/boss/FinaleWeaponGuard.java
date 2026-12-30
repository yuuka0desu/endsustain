package com.endsustain.entity.boss;

import java.io.IOException;
import java.util.*;
import com.endsustain.compat.CompatHandler;
import com.endsustain.item.ModItems;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

/** Preflight for callbacks that run before hurt(). The actual authority is the ledger, not this cache. */
@Mod.EventBusSubscriber(modid="endsustain")
public final class FinaleWeaponGuard {
    private FinaleWeaponGuard() {}
    private static final Set<String> DIRECT=Set.of("setHealth","m_21153_","die","m_6667_","kill","m_6074_",
            "discard","m_146870_","remove","m_142687_","setRemoved","m_142467_","dropAllDeathLoot","m_6668_",
            "dropCustomDeathLoot","m_7472_","dropFromLootTable","m_7625_","dropEquipment","m_5907_","dropExperience","m_21226_");
    private static final Set<String> ATTACK=Set.of("onLeftClickEntity","hurtEnemy","m_7579_");
    private static final Set<String> RELEASE=Set.of("releaseUsing","m_5551_");
    private record Profile(boolean direct,boolean area) {}
    private static final ClassValue<Profile> CACHE=new ClassValue<>() {
        @Override protected Profile computeValue(Class<?> type) {
            if (type.getName().startsWith("net.minecraft.")) return new Profile(false,false);
            Scan scan=new Scan(type);
            for (Class<?> parent=type;parent!=null && parent!=Item.class;parent=parent.getSuperclass()) {
                if (parent.getName().startsWith("net.minecraft.")) break;
                ClassNode node=scan.read(Type.getInternalName(parent));
                if (node==null) continue;
                for (MethodNode m:node.methods) if (ATTACK.contains(m.name)) scan.queue.add(m);
            }
            boolean direct=scan.writesTarget();
            // A charged mass action can enumerate targets and submit them to a deferred remover.
            boolean area=false;
            for (Class<?> parent=type;parent!=null && parent!=Item.class;parent=parent.getSuperclass()) {
                ClassNode node=scan.classes.get(Type.getInternalName(parent));
                if (node!=null) for (MethodNode m:node.methods) if (RELEASE.contains(m.name)) {
                    for (var ins:m.instructions) if (ins instanceof MethodInsnNode call && call.desc.contains("Ljava/util/Collection;")
                            && call.desc.contains("Lnet/minecraft/world/level/Level;")) area=true;
                }
            }
            return new Profile(direct,direct && area);
        }
    };
    // Read bounded class resources only. Do not load, instantiate or invoke a mod's helpers.
    private static final class Scan {
        final Class<?> anchor;
        final Map<String,ClassNode> classes=new HashMap<>();
        final ArrayDeque<MethodNode> queue=new ArrayDeque<>();
        int remaining=1024*1024;
        Scan(Class<?> anchor) { this.anchor=anchor; }
        ClassNode read(String owner) {
            if (classes.containsKey(owner)) return classes.get(owner);
            if (classes.size()>=24 || remaining<=0 || owner.startsWith("/") || owner.contains(".")
                    || owner.contains("\\") || owner.contains(":")) return null;
            classes.put(owner,null);
            try (var in=anchor.getResourceAsStream("/"+owner+".class")) {
                if (in==null) return null;
                byte[] data=in.readNBytes(remaining+1);
                remaining-=data.length;
                if (remaining<0) return null;
                ClassReader cr=new ClassReader(data);
                if (!owner.equals(cr.getClassName())) return null;
                ClassNode node=new ClassNode();
                cr.accept(node,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
                classes.put(owner,node);
                return node;
            } catch (IOException | LinkageError | RuntimeException unavailable) { return null; }
        }
        boolean writesTarget() {
            Set<MethodNode> visited=new HashSet<>();
            while (!queue.isEmpty() && visited.size()<96) {
                MethodNode m=queue.remove();
                if (!visited.add(m)) continue;
                for (var ins:m.instructions) if (ins instanceof MethodInsnNode call) {
                    String owner=call.owner;
                    if (owner.startsWith("net/minecraft/world/entity/") && DIRECT.contains(call.name)) return true;
                    if (owner.equals("net/minecraft/network/syncher/SynchedEntityData") && call.desc.startsWith(
                            "(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;") && call.desc.endsWith(")V")) return true;
                    if (owner.equals("java/lang/reflect/Field") && call.name.startsWith("set") && call.desc.startsWith("(Ljava/lang/Object;")) return true;
                    if (owner.startsWith("java/") || owner.startsWith("net/minecraft/") || owner.startsWith("net/minecraftforge/")
                            || owner.startsWith("com/mojang/") || call.name.startsWith("<")) continue;
                    if (!call.desc.contains("Lnet/minecraft/world/entity/") && !call.desc.contains("Ljava/lang/Object;")) continue;
                    ClassNode next=read(owner);
                    if (next!=null) for (var candidate:next.methods)
                        if (candidate.name.equals(call.name) && candidate.desc.equals(call.desc)) queue.add(candidate);
                }
            }
            return false;
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void launched(EntityJoinLevelEvent event) {
        if (!event.loadedFromDisk() && event.getLevel() instanceof ServerLevel level
                && level.getServer().isSameThread() && CompatHandler.hasFinaleBlade())
            FinaleBladeWeaponCompat.launched(event.getEntity());
    }
    @SubscribeEvent
    public static void left(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && level.getServer().isSameThread()
                && CompatHandler.hasFinaleBlade()) FinaleBladeWeaponCompat.left(event.getEntity());
    }
    @SubscribeEvent
    public static void stopped(net.minecraftforge.event.server.ServerStoppedEvent event) {
        if (CompatHandler.hasFinaleBlade()) FinaleBladeWeaponCompat.clear();
    }
    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void release(LivingEntityUseItemEvent.Stop event) {
        ItemStack item=event.getItem();
        if (!(event.getEntity() instanceof Player player) || item.isEmpty()
                || item.is(ModItems.ENDSUSTAIN_BLADE.get()) || !CACHE.get(item.getItem().getClass()).area()
                || CompatHandler.hasFinaleBlade() && FinaleBladeWeaponCompat.isWeapon(player.level(),item)) return;
        // Never retire an unrelated encounter just because a player charged an area item.
        if (player.level() instanceof net.minecraft.server.level.ServerLevel server) {
            if (!FinaleHealth.hasEncounter(server)) return;
        } else if (player.level().getEntitiesOfClass(FinaleEndsustainEntity.class,player.getBoundingBox().inflate(256)).isEmpty()) return;
        event.setCanceled(true);
        if (!player.level().isClientSide) player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                "[Anti Cheat] 当前维度存在末影蘸酱，已阻止绕过战斗结算的范围清除。"));
    }
}
