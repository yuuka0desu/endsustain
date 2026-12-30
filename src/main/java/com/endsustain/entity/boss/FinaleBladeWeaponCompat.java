package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import mods.flammpfeil.slashblade.capability.slashblade.ISlashBladeState;
import mods.flammpfeil.slashblade.item.ItemSlashBlade;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** 落幕之刃（finale_blade）武器识别；只在 CompatHandler.hasFinaleBlade() 后调用。 */
final class FinaleBladeWeaponCompat {
    /** SlashBlade 具名刀的翻译键为 "item." + 刀定义名，落幕之刃的刀均为 finale_blade 命名空间。 */
    private static final String BLADE_KEY_PREFIX = "item.finale_blade.";
    private static boolean incompatible;

    private FinaleBladeWeaponCompat() {}

    static boolean holdsFinaleBlade(ServerPlayer player) {
        if (incompatible) return false;
        try {
            ItemStack held = player.getMainHandItem();
            ISlashBladeState state = held.getCapability(ItemSlashBlade.BLADESTATE).orElse(null);
            String key = state == null ? null : state.getTranslationKey();
            return key != null && key.startsWith(BLADE_KEY_PREFIX);
        } catch (LinkageError | RuntimeException failure) {
            incompatible = true;
            EndSustain.LOGGER.warn("落幕之刃武器识别接口不匹配，关闭豁免", failure);
            return false;
        }
    }
}
