package com.endsustain.assistant;

import com.endsustain.EndSustain;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Server-side, reversible scaling of attributes exposed by L2 Tabs. */
@Mod.EventBusSubscriber(modid = EndSustain.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class GuideAttributes {
    private static final String LIST_KEY = "attributes";
    private static final Map<UUID, Set<ResourceLocation>> APPLIED = new java.util.HashMap<>();
    private static final List<Attribute> VANILLA_FALLBACK = List.of(
            Attributes.MAX_HEALTH,
            Attributes.ARMOR,
            Attributes.ARMOR_TOUGHNESS,
            Attributes.ATTACK_DAMAGE,
            Attributes.ATTACK_SPEED,
            Attributes.MOVEMENT_SPEED,
            Attributes.KNOCKBACK_RESISTANCE,
            Attributes.LUCK
    );

    private GuideAttributes() {}

    /** Returns the current, server-authoritative attribute list and adjustment ratios. */
    public static CompoundTag snapshot(ServerPlayer player) {
        CompoundTag result = new CompoundTag();
        boolean equipped = GuideService.equipped(player);
        result.putBoolean("available", equipped);
        if (!equipped) {
            clear(player);
            result.putBoolean("l2", false);
            result.putString("message", "请先佩戴小蘸酱，再调节属性。");
            result.put(LIST_KEY, new ListTag());
            return result;
        }

        Catalog catalog = catalog(player);
        result.putBoolean("l2", catalog.fromL2);
        ListTag entries = new ListTag();
        for (Entry entry : catalog.entries) {
            AttributeInstance instance = player.getAttribute(entry.attribute);
            if (instance == null || !(entry.attribute instanceof RangedAttribute ranged)) continue;
            CompoundTag data = new CompoundTag();
            data.putString("id", entry.id.toString());
            data.putString("name", entry.attribute.getDescriptionId());
            data.putDouble("value", finite(instance.getValue(), ranged.getMinValue()));
            double upper = baseline(instance, entry.id);
            if (upper < 0) continue;
            data.putDouble("base", upper);
            data.putDouble("min", Math.max(0, ranged.getMinValue()));
            data.putDouble("max", upper);
            data.putDouble("ratio", ratio(instance, entry.id));
            data.putBoolean("percent", entry.percent);
            data.putInt("order", entry.order);
            entries.add(data);
        }
        result.put(LIST_KEY, entries);
        if (entries.isEmpty()) result.putString("message", "当前没有可调属性；已显示可用的原版属性。");
        else if (!catalog.fromL2) result.putString("message", "未检测到 L2 属性目录，已切换为原版属性列表。");
        else result.putString("message", "属性数据已同步。");
        return result;
    }

    public record Adjustment(boolean accepted, String message) {}

    /** Applies a 0..1 continuous multiplier; 1 removes this mod's modifier. */
    public static Adjustment set(ServerPlayer player, String id, double ratio) {
        if (player == null || player.level().isClientSide) return new Adjustment(false, "属性调整只能由服务端处理。");
        if (!GuideService.equipped(player)) {
            clear(player);
            return new Adjustment(false, "请先佩戴小蘸酱，再调节属性。");
        }
        if (id == null) id = "";
        if ((id.isBlank() || id.equals("*")) && ratio == 1.0D) {
            clear(player);
            return new Adjustment(true, "已恢复全部属性调节。");
        }
        if (id.length() > 256 || id.isBlank()) return new Adjustment(false, "属性编号无效。");
        if (!Double.isFinite(ratio) || ratio < 0.0D || ratio > 1.0D)
            return new Adjustment(false, "比例必须在 0% 到 100% 之间。");
        ResourceLocation key = ResourceLocation.tryParse(id);
        if (key == null) return new Adjustment(false, "属性编号格式无效。");
        Entry entry = catalog(player).byId.get(key);
        if (entry == null) return new Adjustment(false, "该属性不在当前可调目录中。");
        AttributeInstance instance = player.getAttribute(entry.attribute);
        if (instance == null || !(entry.attribute instanceof RangedAttribute) || (ratio < 1.0D && baseline(instance, key) < 0))
            return new Adjustment(false, "该属性当前不可用。");
        UUID modifierId = modifierId(key);
        instance.removeModifier(modifierId);
        if (ratio < 1.0D) {
            // MULTIPLY_TOTAL leaves the original base and other modifiers intact. Changes to
            // equipment/effects are reflected immediately; the ranged attribute clamps its floor.
            instance.addTransientModifier(new AttributeModifier(modifierId,
                    "endsustain.guide_adjustment", ratio - 1.0D,
                    AttributeModifier.Operation.MULTIPLY_TOTAL));
            APPLIED.computeIfAbsent(player.getUUID(), ignored -> new LinkedHashSet<>()).add(key);
        } else {
            Set<ResourceLocation> owned = APPLIED.get(player.getUUID());
            if (owned != null) {
                owned.remove(key);
                if (owned.isEmpty()) APPLIED.remove(player.getUUID());
            }
        }
        return new Adjustment(true, "已将所选属性调节至 " + java.math.BigDecimal.valueOf(ratio * 100.0D)
                .setScale(3, java.math.RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString() + "%。");
    }

    /** Restores only modifiers created by this feature. Safe to call more than once. */
    public static void clear(ServerPlayer player) {
        if (player == null) return;
        Set<ResourceLocation> owned = APPLIED.remove(player.getUUID());
        if (owned == null || owned.isEmpty()) return;
        for (ResourceLocation id : owned) {
            Attribute attribute = ForgeRegistries.ATTRIBUTES.getValue(id);
            AttributeInstance instance = attribute == null ? null : player.getAttribute(attribute);
            if (instance != null) instance.removeModifier(modifierId(id));
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.side != LogicalSide.SERVER
                || !(event.player instanceof ServerPlayer player)) return;
        if (!GuideService.equipped(player)) clear(player);
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    @SubscribeEvent
    public static void onPlayerDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    @SubscribeEvent
    public static void onPlayerClone(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer original) clear(original);
        if (event.getEntity() instanceof ServerPlayer clone) clear(clone);
    }

    /** Read without dirtying the live player or losing a zeroed attribute's old value. */
    private static double baseline(AttributeInstance instance, ResourceLocation id) {
        UUID uuid = modifierId(id);
        if (instance.getModifier(uuid) == null) return finite(instance.getValue(), -1);
        var copy = new AttributeInstance(instance.getAttribute(), ignored -> {});
        copy.replaceFrom(instance);
        copy.removeModifier(uuid);
        return finite(copy.getValue(), -1);
    }

    private static double ratio(AttributeInstance instance, ResourceLocation id) {
        AttributeModifier modifier = instance.getModifier(modifierId(id));
        if (modifier == null) return 1.0D;
        return Math.max(0.0D, Math.min(1.0D, 1.0D + modifier.getAmount()));
    }

    private static double finite(double value, double fallback) {
        return Double.isFinite(value) ? value : fallback;
    }

    private static UUID modifierId(ResourceLocation id) {
        return UUID.nameUUIDFromBytes((EndSustain.MOD_ID + ":guide_attribute:" + id)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static Catalog catalog(ServerPlayer player) {
        LinkedHashMap<ResourceLocation, Entry> entries = readL2Catalog(player);
        boolean fromL2 = !entries.isEmpty();
        if (!fromL2) {
            for (Attribute attribute : VANILLA_FALLBACK) {
                ResourceLocation id = ForgeRegistries.ATTRIBUTES.getKey(attribute);
                if (id != null && player.getAttribute(attribute) != null)
                    entries.putIfAbsent(id, new Entry(id, attribute, false, entries.size()));
            }
        }
        List<Entry> ordered = new ArrayList<>(entries.values());
        ordered.sort(java.util.Comparator.comparingInt(Entry::order).thenComparing(e -> e.id));
        LinkedHashMap<ResourceLocation, Entry> index = new LinkedHashMap<>();
        for (Entry entry : ordered) index.put(entry.id, entry);
        return new Catalog(ordered, index, fromL2);
    }

    /** L2's display list is the source of truth when the optional L2 Tabs API is present. */
    private static LinkedHashMap<ResourceLocation, Entry> readL2Catalog(ServerPlayer player) {
        LinkedHashMap<ResourceLocation, Entry> result = new LinkedHashMap<>();
        try {
            Class<?> config = Class.forName("dev.xkmc.l2tabs.init.data.AttributeDisplayConfig");
            Method get = config.getMethod("get", LivingEntity.class);
            Object raw = get.invoke(null, player);
            if (!(raw instanceof Iterable<?> iterable)) return result;
            for (Object item : iterable) {
                if (item == null) continue;
                Method attrGetter = item.getClass().getMethod("attr");
                Object value = attrGetter.invoke(item);
                if (!(value instanceof Attribute attribute) || player.getAttribute(attribute) == null
                        || !(attribute instanceof RangedAttribute)) continue;
                ResourceLocation id = ForgeRegistries.ATTRIBUTES.getKey(attribute);
                if (id == null) continue;
                boolean percent = Boolean.TRUE.equals(item.getClass().getMethod("usePercent").invoke(item));
                int order = ((Number) item.getClass().getMethod("order").invoke(item)).intValue();
                result.putIfAbsent(id, new Entry(id, attribute, percent, order));
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // The fallback is intentionally independent of L2 classes and remains server-safe.
        }
        return result;
    }

    private record Entry(ResourceLocation id, Attribute attribute, boolean percent, int order) {}
    private record Catalog(List<Entry> entries, Map<ResourceLocation, Entry> byId, boolean fromL2) {}
}
