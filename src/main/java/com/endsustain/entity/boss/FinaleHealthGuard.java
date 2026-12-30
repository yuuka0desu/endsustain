package com.endsustain.entity.boss;

import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/** 保护蘸酱的最大生命属性实例，只允许账本投影在内部作用域内同步该属性。 */
public final class FinaleHealthGuard {
    private static final Set<AttributeInstance> PROTECTED =
            Collections.newSetFromMap(new WeakHashMap<>());
    private static final ThreadLocal<Integer> INTERNAL = ThreadLocal.withInitial(() -> 0);

    private FinaleHealthGuard() {}

    public static void protect(AttributeInstance instance) {
        if (instance == null) return;
        synchronized (PROTECTED) {
            PROTECTED.add(instance);
        }
    }

    public static boolean isProtectedMax(AttributeInstance instance) {
        if (instance == null || instance.getAttribute() != Attributes.MAX_HEALTH) return false;
        synchronized (PROTECTED) {
            return PROTECTED.contains(instance);
        }
    }

    public static boolean blocksMutation(AttributeInstance instance) {
        return INTERNAL.get() == 0 && isProtectedMax(instance);
    }

    /** 受保护最大生命实例的真实值：绕过 RangedAttribute 上限夹取（原版 1024，AttributeFix 为 100 万）。 */
    public static double protectedMaxValue(AttributeInstance instance) {
        double base = instance.getBaseValue();
        double value = base;
        for (AttributeModifier modifier : instance.getModifiers(AttributeModifier.Operation.ADDITION)) {
            value += modifier.getAmount();
        }
        double scaled = value;
        for (AttributeModifier modifier : instance.getModifiers(AttributeModifier.Operation.MULTIPLY_BASE)) {
            scaled += value * modifier.getAmount();
        }
        for (AttributeModifier modifier : instance.getModifiers(AttributeModifier.Operation.MULTIPLY_TOTAL)) {
            scaled *= 1.0D + modifier.getAmount();
        }
        return scaled;
    }

    public static void runInternal(Runnable action) {
        int depth = INTERNAL.get();
        INTERNAL.set(depth + 1);
        try {
            action.run();
        } finally {
            if (depth == 0) INTERNAL.remove();
            else INTERNAL.set(depth);
        }
    }
}
