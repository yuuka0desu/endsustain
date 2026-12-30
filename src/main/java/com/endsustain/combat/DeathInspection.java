package com.endsustain.combat;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.util.*;

import static org.objectweb.asm.Opcodes.*;

/** Read only the bytecode reachable from this entity's vanilla lifecycle. Never initialize helper classes. */
final class DeathInspection {
    record Profile(boolean customDeath, boolean animation, boolean customRemoval, boolean guardedDeath,
                   boolean restoresLife, boolean alternateLife, boolean premarksDead, boolean deferredDeath,
                   boolean guardedRemoval, int helpers, boolean incomplete) {}

    private static final ClassValue<Profile> CACHE = new ClassValue<>() {
        @Override protected Profile computeValue(Class<?> type) {
            return inspect(type, LivingEntity.class);
        }
    };
    static Profile of(Class<?> type) { return CACHE.get(type); }

    // Only platform contracts have names here. The owner, name and descriptor of every other call
    // come from the target's actual instructions, including calls to a separate protection class.
    private enum Hook {
        DIE("die", "m_6667_", void.class, DamageSource.class),
        REMOVE("remove", "m_142687_", void.class, Entity.RemovalReason.class),
        ANIMATION("tickDeath", "m_6153_", void.class),
        TICK("tick", "m_8119_", void.class), BASE_TICK("baseTick", "m_6075_", void.class),
        HEALTH("getHealth", "m_21223_", float.class), ALIVE("isAlive", "m_6084_", boolean.class),
        DYING("isDeadOrDying", "m_21224_", boolean.class),
        SET("setHealth", "m_21153_", void.class, float.class), HEAL("heal", "m_5634_", void.class, float.class),
        LOOT("dropAllDeathLoot", "m_6668_", void.class, DamageSource.class);

        final String named, mapped, descriptor;
        final Class<?>[] args;
        Hook(String named, String mapped, Class<?> result, Class<?>... args) {
            this.named = named;
            this.mapped = mapped;
            this.args = args;
            descriptor = Type.getMethodDescriptor(Type.getType(result), Arrays.stream(args).map(Type::getType).toArray(Type[]::new));
        }
        boolean matches(MethodInsnNode call) {
            return (named.equals(call.name) || mapped.equals(call.name)) && descriptor.equals(call.desc);
        }
    }

    private record MethodKey(String owner, String name, String desc) {}
    private final Map<String, Class<?>> hierarchy = new LinkedHashMap<>();
    private final Map<String, Optional<ClassNode>> classes = new HashMap<>();
    private final Class<?> origin;
    private final String baseOwner;
    private int bytesLeft = 2 * 1024 * 1024, methodsLeft = 64, instructionsLeft = 24000, helpers;
    private boolean incomplete, customDeath, animation, customRemoval, guardedDeath, restoresLife,
            alternateLife, premarksDead, deferredDeath, guardedRemoval;

    private DeathInspection(Class<?> type, Class<?> base) {
        origin = type;
        baseOwner = Type.getInternalName(base);
        for (Class<?> c = type; c != null && c != base; c = c.getSuperclass())
            hierarchy.put(Type.getInternalName(c), c);
    }

    static Profile inspect(Class<?> type, Class<?> base) {
        var probe = new DeathInspection(type, base);
        try {
            probe.scan();
        } catch (LinkageError | RuntimeException unavailable) {
            // Missing optional method types or unreadable resources must not interrupt a hit.
            probe.incomplete = true;
        }
        return new Profile(probe.customDeath, probe.animation, probe.customRemoval, probe.guardedDeath,
                probe.restoresLife, probe.alternateLife, probe.premarksDead, probe.deferredDeath,
                probe.guardedRemoval, probe.helpers, probe.incomplete);
    }

    private void scan() {
        for (var c : hierarchy.values()) {
            customDeath |= inspectHook(c, Hook.DIE);
            animation |= inspectHook(c, Hook.ANIMATION);
            customRemoval |= inspectHook(c, Hook.REMOVE);
            alternateLife |= declares(c, Hook.HEALTH) || declares(c, Hook.ALIVE) || declares(c, Hook.DYING);
        }
        if (customDeath) for (var c : hierarchy.values()) {
            if (platform(Type.getInternalName(c))) continue;
            inspectHook(c, Hook.TICK);
            inspectHook(c, Hook.BASE_TICK);
        }
    }

    private static boolean declares(Class<?> owner, Hook hook) {
        for (String name : new String[]{hook.named, hook.mapped}) {
            try {
                var m = owner.getDeclaredMethod(name, hook.args);
                int flags = m.getModifiers();
                if (!Modifier.isStatic(flags) && !Modifier.isPrivate(flags)
                        && Type.getMethodDescriptor(m).equals(hook.descriptor)) return true;
            } catch (NoSuchMethodException ignored) { /* other namespace or inherited */ }
        }
        return false;
    }

    private boolean inspectHook(Class<?> owner, Hook hook) {
        if (!declares(owner, hook)) return false;
        String id = Type.getInternalName(owner);
        if (platform(id)) return true; // A vanilla override is not evidence of protection.
        ClassNode node = read(id);
        if (node != null) for (var m : node.methods) {
            if (!(m.name.equals(hook.named) || m.name.equals(hook.mapped)) || !m.desc.equals(hook.descriptor)) continue;
            var visited = new HashSet<MethodKey>();
            follow(hook, new MethodKey(id, m.name, m.desc), m, 0, visited);
            return true;
        }
        incomplete = true;
        return true;
    }

    private static boolean platform(String id) {
        return id.startsWith("net/minecraft/") || id.startsWith("net/minecraftforge/")
                || id.startsWith("java/") || id.startsWith("javax/") || id.startsWith("jdk/")
                || id.startsWith("com/mojang/") || id.startsWith("org/objectweb/");
    }

    private ClassNode read(String id) {
        var known = classes.get(id);
        if (known != null) return known.orElse(null);
        if (classes.size() >= 16 || bytesLeft <= 0) { incomplete = true; return null; }
        classes.put(id, Optional.empty());
        // A class resource, never an arbitrary path or URL. Helpers stay in the referring game module.
        if (id.startsWith("/") || id.indexOf('.') >= 0 || id.indexOf('\\') >= 0 || id.indexOf(':') >= 0) return null;
        Class<?> anchor = hierarchy.getOrDefault(id, origin);
        try (var stream = anchor.getResourceAsStream("/" + id + ".class")) {
            if (stream == null) { incomplete = true; return null; }
            byte[] bytes = stream.readNBytes(Math.min(512 * 1024, bytesLeft) + 1);
            bytesLeft -= bytes.length;
            if (bytesLeft < 0 || bytes.length > 512 * 1024) { incomplete = true; return null; }
            var reader = new ClassReader(bytes);
            if (!id.equals(reader.getClassName())) { incomplete = true; return null; }
            var result = new ClassNode();
            reader.accept(result, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            classes.put(id, Optional.of(result));
            if (!hierarchy.containsKey(id)) helpers++;
            return result;
        } catch (IOException | RuntimeException | LinkageError unreadable) {
            incomplete = true;
            return null;
        }
    }

    private void follow(Hook root, MethodKey key, MethodNode method, int depth, Set<MethodKey> visited) {
        if (!visited.add(key)) return;
        if (--methodsLeft < 0 || (instructionsLeft -= method.instructions.size()) < 0) { incomplete = true; return; }
        boolean delegates = false, branch = false;
        boolean later = root == Hook.ANIMATION || root == Hook.TICK || root == Hook.BASE_TICK;
        for (var insn : method.instructions) {
            if (insn instanceof JumpInsnNode jump && jump.getOpcode() != GOTO
                    || insn instanceof TableSwitchInsnNode || insn instanceof LookupSwitchInsnNode) branch = true;
            if (root == Hook.DIE && insn instanceof FieldInsnNode field && field.getOpcode() == PUTFIELD
                    && field.desc.equals("Z") && (field.name.equals("dead") || field.name.equals("f_20890_"))
                    && entityOwner(field.owner)) premarksDead = true;
            if (!(insn instanceof MethodInsnNode call) || call.name.startsWith("<")) continue;
            if (entityOwner(call.owner)) {
                if (root.matches(call) && call.getOpcode() == INVOKESPECIAL) { delegates = true; continue; }
                if (later && (Hook.DIE.matches(call) || Hook.LOOT.matches(call))) deferredDeath = true;
                if (!later && root == Hook.DIE && (Hook.SET.matches(call) || Hook.HEAL.matches(call))) restoresLife = true;
                if (Hook.DIE.matches(call) || Hook.LOOT.matches(call) || Hook.REMOVE.matches(call)
                        || Hook.SET.matches(call) || Hook.HEAL.matches(call)) continue;
            }
            // Follow exact helpers only. Do not walk general per-tick AI or load unknown classes.
            if (platform(call.owner) || (later && !hierarchy.containsKey(call.owner))
                    || (depth >= 3 || methodsLeft <= 0 || instructionsLeft <= 0)) continue;
            var child = new MethodKey(call.owner, call.name, call.desc);
            if (visited.contains(child)) continue;
            ClassNode target = read(call.owner);
            if (target == null) continue;
            for (var candidate : target.methods) {
                if (!candidate.name.equals(call.name) || !candidate.desc.equals(call.desc)) continue;
                follow(root, child, candidate, depth + 1, visited);
                break;
            }
        }
        if (depth == 0 && (!delegates || branch)) {
            if (root == Hook.DIE) guardedDeath = true;
            if (root == Hook.REMOVE) guardedRemoval = true;
        }
    }

    private boolean entityOwner(String owner) {
        return hierarchy.containsKey(owner) || owner.equals(baseOwner) || owner.equals(Type.getInternalName(Entity.class));
    }
}
