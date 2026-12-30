package com.endsustain.combat;

import com.endsustain.entity.projectile.EndsustainBladeDamageCarrierEntity;
import com.endsustain.item.ModItems;
import com.endsustain.item.weapon.EndsustainBladeItem;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.level.ServerPlayer;

/**
 * 终焉之刃的纯攻击方伤害策略。
 *
 * <p>该类不接收目标实体，也不执行任何目标实体方法；它只判断攻击来源并返回有限伤害参数。
 * 原生结算优先，溢出命中的存活复核由 BladeKillChain 处理。</p>
 */
public final class BladeDamagePolicy {
    /** 参考 Boss Whackers 的有限超高伤害；禁止使用 Float.MAX_VALUE。 */
    public static final float LETHAL_DAMAGE = 1.0E11F;

    public enum SourceKind {
        NONE,
        MELEE,
        CARRIER
    }

    private BladeDamagePolicy() {
    }

    public static boolean armed(ServerPlayer player, ItemStack stack) {
        return player != null && stack != null && !stack.isEmpty()
                && stack.is(ModItems.ENDSUSTAIN_BLADE.get())
                && EndsustainBladeItem.hasOverflowDamage(player);
    }

    public static boolean armed(Player player) {
        return player instanceof ServerPlayer serverPlayer && armed(serverPlayer, serverPlayer.getMainHandItem());
    }

    /** 将任意策略输出压到有限的非负值，避免把非有限数传入原版伤害事件。 */
    public static float sanitize(float amount) {
        if (!Float.isFinite(amount) || amount <= 0.0F) return 0.0F;
        return Math.min(amount, LETHAL_DAMAGE);
    }

    /** 武器属性层使用的有限 double 值。 */
    public static double sanitizeAttribute(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0D) return 0.0D;
        return Math.min(amount, (double) LETHAL_DAMAGE);
    }

    public static float lethalAmount() {
        return LETHAL_DAMAGE;
    }

    /** 只判断 DamageSource 的攻击方和直接投射物，不读取被击中实体。 */
    public static SourceKind sourceKind(DamageSource source) {
        ServerPlayer player = sourcePlayer(source);
        if (player == null) return SourceKind.NONE;
        Entity direct = source.getDirectEntity();
        if (direct == player && source.is(DamageTypes.PLAYER_ATTACK)
                && player.getMainHandItem().is(ModItems.ENDSUSTAIN_BLADE.get())) {
            return SourceKind.MELEE;
        }
        if (direct instanceof EndsustainBladeDamageCarrierEntity carrier && source.is(DamageTypes.ARROW)
                && carrier.belongsTo(player)) {
            return SourceKind.CARRIER;
        }
        return SourceKind.NONE;
    }

    /** 从伤害源的攻击者或标准投射物 owner 取得玩家；不访问被击中实体。 */
    private static ServerPlayer sourcePlayer(DamageSource source) {
        if (source == null) return null;
        if (source.getEntity() instanceof ServerPlayer player) return player;
        if (source.getDirectEntity() instanceof EndsustainBladeDamageCarrierEntity carrier
                && carrier.getOwner() instanceof ServerPlayer player) return player;
        return null;
    }

    /** 只从攻击方/载体提取物品堆，不访问被击中实体。 */
    public static ItemStack sourceStack(DamageSource source) {
        ServerPlayer player = sourcePlayer(source);
        if (player == null) return ItemStack.EMPTY;
        Entity direct = source.getDirectEntity();
        if (direct instanceof EndsustainBladeDamageCarrierEntity carrier && carrier.belongsTo(player)) {
            return carrier.getBladeStack();
        }
        if (direct == player) return player.getMainHandItem();
        return ItemStack.EMPTY;
    }

    /** LivingHurtEvent 使用的参数策略；普通档位完整保留原版伤害参数。 */
    public static float amountFor(DamageSource source, float current) {
        if (sourceKind(source) == SourceKind.NONE) return current;
        ServerPlayer player = sourcePlayer(source);
        if (player == null) return current;
        return armed(player, sourceStack(source)) ? LETHAL_DAMAGE : current;
    }

    /** Player.attack 的 @ModifyArg 使用；不接收目标参数。 */
    public static float amountForPlayer(Player player, float vanillaAmount) {
        if (armed(player)) return LETHAL_DAMAGE;
        return vanillaAmount;
    }
}
