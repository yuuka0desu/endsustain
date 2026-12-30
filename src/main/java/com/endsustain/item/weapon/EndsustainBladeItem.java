package com.endsustain.item.weapon;

import com.endsustain.client.renderer.EndsustainBladeItemRenderer;
import com.endsustain.entity.boss.EndsustainBladeEntity;
import com.endsustain.entity.projectile.EndsustainBladeDamageCarrierEntity;
import com.endsustain.combat.BladeDamagePolicy;
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import software.bernie.geckolib.animatable.GeoItem;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.util.GeckoLibUtil;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public class EndsustainBladeItem extends TridentItem implements GeoItem {
    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
    private static final int CHARGE_TICKS = 10;
    public static final String THROW_TAG = "endsustain_blade_throw";
    public static final String STACK_DATA_KEY = "EndsustainBladeStack";
    private static final String PLAY_MINUTES_KEY = "EndsustainPlayMinutes";
    private static final long DAMAGE_PER_MINUTE = 745_700L;
    /** 测试标记：直接授予终焉强杀能力（等效 50 小时游戏时长）。 */
    public static final String OVERFLOW_GRANT_KEY = "EndsustainBladeOverflowGrant";
    private static final int GRANTED_MINUTES = 3000;

    public EndsustainBladeItem(Properties properties) {
        super(properties);
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        // Static weapon; the boss arm and the projectile supply its motion.
    }

    @Override
    public void initializeClient(Consumer<IClientItemExtensions> consumer) {
        consumer.accept(new IClientItemExtensions() {
            private EndsustainBladeItemRenderer renderer;

            @Override
            public boolean applyForgeHandTransform(PoseStack pose, LocalPlayer player, HumanoidArm arm,
                                                   ItemStack stack, float partial, float equip, float swing) {
                int side = arm == HumanoidArm.RIGHT ? 1 : -1;
                InteractionHand hand = arm == player.getMainArm() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
                boolean drawing = player.isUsingItem() && player.getUsedItemHand() == hand
                        && player.getUseItem().is(stack.getItem());
                float draw = drawing ? Mth.clamp((player.getTicksUsingItem() + partial) / CHARGE_TICKS, 0F, 1F) : 0F;
                draw = draw * draw * (3F - 2F * draw);
                float slash = drawing ? 0F : Mth.sin(Mth.sqrt(swing) * Mth.PI);

                // The grip is the origin, +Y is the tip. Lift to the shoulder and aim down -Z;
                // never apply the trident's additional spear rotation or stretch to this mesh.
                pose.translate(side * (.46F - .27F * slash), -.415F + .54F * draw - .6F * equip + .1F * slash,
                        -.8F + .08F * draw - .15F * slash);
                pose.mulPose(Axis.YP.rotationDegrees(side * (13F * draw + 35F * slash)));
                pose.mulPose(Axis.XP.rotationDegrees(-29F - 68F * draw - 42F * slash));
                pose.mulPose(Axis.ZP.rotationDegrees(side * (-23F * (1F - draw) + 36F * slash)));
                return true;
            }

            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (renderer == null) renderer = new EndsustainBladeItemRenderer();
                return renderer;
            }
        });
    }

    public static int getPlayTimeMinutes(ServerPlayer player) {
        if (player.getPersistentData().getBoolean(OVERFLOW_GRANT_KEY)) {
            return GRANTED_MINUTES;
        }
        int ticks = player.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME));
        return Math.max(0, ticks / (20 * 60));
    }

    public static long getBladeDamageLong(ServerPlayer player) {
        return DAMAGE_PER_MINUTE * getPlayTimeMinutes(player);
    }

    public static boolean hasOverflowDamage(ServerPlayer player) {
        return getBladeDamageLong(player) > Integer.MAX_VALUE;
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slot, boolean selected) {
        super.inventoryTick(stack, level, entity, slot, selected);
        if (!level.isClientSide && entity instanceof ServerPlayer player) {
            int minutes = getPlayTimeMinutes(player);
            CompoundTag tag = stack.getOrCreateTag();
            if (tag.getInt(PLAY_MINUTES_KEY) != minutes) {
                tag.putInt(PLAY_MINUTES_KEY, minutes);
            }
        }
    }

    @Override
    public Multimap<Attribute, AttributeModifier> getAttributeModifiers(EquipmentSlot slot, ItemStack stack) {
        if (slot != EquipmentSlot.MAINHAND) return super.getAttributeModifiers(slot, stack);
        int minutes = stack.getOrCreateTag().getInt(PLAY_MINUTES_KEY);
        double whiteDamage = BladeDamagePolicy.sanitizeAttribute((double) DAMAGE_PER_MINUTE * minutes);
        ImmutableMultimap.Builder<Attribute, AttributeModifier> builder = ImmutableMultimap.builder();
        builder.put(Attributes.ATTACK_DAMAGE, new AttributeModifier(BASE_ATTACK_DAMAGE_UUID,
                "Tool modifier", whiteDamage - 1.0D, AttributeModifier.Operation.ADDITION));
        builder.put(Attributes.ATTACK_SPEED, new AttributeModifier(BASE_ATTACK_SPEED_UUID,
                "Tool modifier", -2.9D, AttributeModifier.Operation.ADDITION));
        return builder.build();
    }

    @Override
    public boolean canApplyAtEnchantingTable(ItemStack stack, Enchantment enchantment) {
        return super.canApplyAtEnchantingTable(stack, enchantment)
                || enchantment.canApplyAtEnchantingTable(new ItemStack(Items.NETHERITE_SWORD));
    }

    @Override
    public int getEnchantmentValue(ItemStack stack) {
        return 22;
    }

    @Override
    public void onUseTick(Level level, LivingEntity living, ItemStack stack, int remainingUseDuration) {
        super.onUseTick(level, living, stack, remainingUseDuration);
        if (!(level instanceof ServerLevel server) || remainingUseDuration % 2 != 0) return;
        Vec3 look = living.getLookAngle();
        Vec3 origin = living.getEyePosition().add(look.scale(0.65D));
        server.sendParticles(ParticleTypes.PORTAL,
                origin.x, origin.y - 0.2D, origin.z,
                4, 0.22D, 0.22D, 0.22D, 0.08D);
        if (remainingUseDuration % 6 == 0) {
            server.sendParticles(ParticleTypes.REVERSE_PORTAL,
                    origin.x, origin.y - 0.2D, origin.z,
                    2, 0.12D, 0.12D, 0.12D, 0.02D);
        }
    }

    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity living, int timeLeft) {
        if (!(living instanceof Player player)) return;
        int charge = this.getUseDuration(stack) - timeLeft;
        if (charge < CHARGE_TICKS) return;

        int riptide = EnchantmentHelper.getRiptide(stack);
        if (riptide > 0) {
            super.releaseUsing(stack, level, living, timeLeft);
            return;
        }

        if (!level.isClientSide) {
            stack.hurtAndBreak(1, player, user -> user.broadcastBreakEvent(living.getUsedItemHand()));
            if (stack.isEmpty()) return;

            ItemStack thrownStack = stack.copy();
            Map<Enchantment, Integer> enchantments = EnchantmentHelper.getEnchantments(thrownStack);
            enchantments.put(Enchantments.LOYALTY, Math.max(3, enchantments.getOrDefault(Enchantments.LOYALTY, 0)));
            EnchantmentHelper.setEnchantments(enchantments, thrownStack);

            if (!(player instanceof ServerPlayer serverPlayer)) return;
            ItemStack carriedStack = player.getAbilities().instabuild ? ItemStack.EMPTY : thrownStack;
            EndsustainBladeDamageCarrierEntity carrier = new EndsustainBladeDamageCarrierEntity(level, serverPlayer, thrownStack);
            carrier.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0F, 2.8F, 0.4F);
            if (!level.addFreshEntity(carrier)) return;

            EndsustainBladeEntity blade = new EndsustainBladeEntity(level, player, carriedStack, carrier.getUUID());
            blade.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0F, 2.8F, 0.4F);
            blade.addTag(THROW_TAG);
            blade.getPersistentData().put(STACK_DATA_KEY, thrownStack.save(new CompoundTag()));
            if (!level.addFreshEntity(blade)) {
                carrier.discard();
                return;
            }
            level.playSound(null, blade, SoundEvents.TRIDENT_THROW, SoundSource.PLAYERS, 1.0F, 1.0F);
            if (!player.getAbilities().instabuild) {
                player.getInventory().removeItem(stack);
            }
        }
        player.awardStat(Stats.ITEM_USED.get(this));
    }

    @Override
    public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
        int minutes = stack.getOrCreateTag().getInt(PLAY_MINUTES_KEY);
        long damage = DAMAGE_PER_MINUTE * minutes;
        tooltip.add(Component.literal("当前基础白值：" + damage));
        tooltip.add(Component.literal("伤害 = 745700 × 游戏时长（分钟）"));
        if (damage > Integer.MAX_VALUE) {
            tooltip.add(Component.literal("已突破 32 位上限：命中将触发终焉强杀"));
        }
        tooltip.add(Component.literal("被终焉之刃击杀的部分目标会掉落多倍掉落物"));
        tooltip.add(Component.literal("兼容剑与三叉戟附魔 · 自带忠诚 III"));
    }
}
