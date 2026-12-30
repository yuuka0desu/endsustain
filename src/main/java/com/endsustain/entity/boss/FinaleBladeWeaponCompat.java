package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import com.endsustain.compat.CompatHandler;
import mods.flammpfeil.slashblade.entity.IShootable;
import mods.flammpfeil.slashblade.item.ItemSlashBlade;
import mods.flammpfeil.slashblade.registry.slashblade.SlashBladeDefinition;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;

/** 仅在两个可选前置都已加载时调用。 */
final class FinaleBladeWeaponCompat {
    private static final String PREFIX = "item." + CompatHandler.FINALE_BLADE + ".";
    private static final StackWalker CALLERS = StackWalker.getInstance();
    private static final Map<Entity, UUID> SHOTS = new IdentityHashMap<>();
    private static boolean warned;

    private FinaleBladeWeaponCompat() {}

    static boolean isWeapon(Level level, ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof ItemSlashBlade)) return false;
        try {
            var state = stack.getCapability(ItemSlashBlade.BLADESTATE).orElse(null);
            String key = state == null ? null : state.getTranslationKey();
            if (key == null || !key.startsWith(PREFIX)) return false;
            var id = ResourceLocation.tryBuild(CompatHandler.FINALE_BLADE, key.substring(PREFIX.length()));
            if (id == null) return false;
            var blade = level.registryAccess().registry(SlashBladeDefinition.REGISTRY_KEY)
                    .flatMap(registry -> registry.getOptional(id)).orElse(null);
            return blade != null && id.equals(blade.getName()) && key.equals(blade.getTranslationKey());
        } catch (LinkageError | RuntimeException failure) {
            if (!warned) EndSustain.LOGGER.warn("无法核验落幕之刃定义，本次不豁免", failure);
            warned = true;
            return false;
        }
    }

    private static boolean specialAttack() {
        return CALLERS.walk(frames -> frames.anyMatch(frame -> frame.getClassName().startsWith("com.finale.")));
    }

    // 飞行期间可能换手。发射时记下真实刀和射手，不从命中时的主手推断弹体来源。
    static void launched(Entity entity) {
        if (entity instanceof IShootable shot && shot.getShooter() instanceof ServerPlayer player
                && player.level() == entity.level() && (isWeapon(player.level(), player.getMainHandItem()) || specialAttack())) {
            SHOTS.put(entity, player.getUUID());
        }
    }

    static void left(Entity entity) { SHOTS.remove(entity); }
    static void clear() { SHOTS.clear(); }

    static boolean isAttack(DamageSource source, ServerPlayer player) {
        if (source.getEntity() != player) return false;
        Entity direct = source.getDirectEntity();
        if (direct instanceof IShootable shot) {
            return direct.level() == player.level() && shot.getShooter() == player
                    && player.getUUID().equals(SHOTS.get(direct));
        }
        if (specialAttack()) return true;
        return direct == player && (source.is(DamageTypes.PLAYER_ATTACK) || source.is(DamageTypes.MOB_ATTACK))
                && isWeapon(player.level(), player.getMainHandItem());
    }
}
