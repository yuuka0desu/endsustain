package com.endsustain.compat.ysm;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.ForgeRegistries;

import java.lang.reflect.Method;
import java.util.Set;

/** YSM 只用于识别车万女仆；Boss 始终由自己的 GeckoLib 渲染器绘制。 */
public class YsmCompat {
    private static final ResourceLocation TOUHOU_MAID =
            new ResourceLocation("touhou_little_maid", "maid");
    private static final Set<String> ZHAJIANG_MODEL_NAMES = Set.of(
            "末影蘸酱", "末影蘸酱1.0", "末影蘸酱1.0.ysm", "moying_zhajiang", "moying_zhajiang.ysm",
            "末影蘸酱0.2.1", "末影蘸酱0.2.1.zip"
    );

    public static void init(IEventBus modBus) {
        // 保留 CompatHandler 入口。识别按需执行，不注册或上传任何模型。
    }

    /**
     * 服务端判断目标是否为使用“末影蘸酱”YSM 模型的车万女仆。
     * Touhou Little Maid 会把 YSM 数据同步到 EntityMaid，并公开
     * isYsmModel/getYsmModelId/getYsmModelName；这里使用反射保持软依赖。
     */
    public static boolean isZhajiangMaid(Entity target) {
        ResourceLocation entityId = ForgeRegistries.ENTITY_TYPES.getKey(target.getType());
        if (!TOUHOU_MAID.equals(entityId)) return false;

        try {
            Method isYsmModel = target.getClass().getMethod("isYsmModel");
            if (!Boolean.TRUE.equals(isYsmModel.invoke(target))) return false;

            for (String getter : new String[]{"getYsmModelName", "getYsmModelId", "getModelId"}) {
                try {
                    Object value = target.getClass().getMethod(getter).invoke(target);
                    if (value instanceof Component component && matchesZhajiangModel(component.getString())) return true;
                    if (value != null && matchesZhajiangModel(value.toString())) return true;
                } catch (ReflectiveOperationException ignored) { }
            }
        } catch (ReflectiveOperationException ignored) { }

        // EntityMaid 的存档字段也是服务端权威数据，作为跨版本 getter 兼容回退。
        CompoundTag saved = new CompoundTag();
        target.saveWithoutId(saved);
        if (!saved.getBoolean("IsYsmModel")) return false;
        return matchesZhajiangModel(saved.getString("YsmModelName"))
                || matchesZhajiangModel(saved.getString("YsmModelId"));
    }

    private static boolean matchesZhajiangModel(String raw) {
        if (raw == null || raw.isBlank()) return false;
        String normalized = raw.trim().replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        if (slash >= 0) normalized = normalized.substring(slash + 1);
        return ZHAJIANG_MODEL_NAMES.contains(normalized);
    }
}
