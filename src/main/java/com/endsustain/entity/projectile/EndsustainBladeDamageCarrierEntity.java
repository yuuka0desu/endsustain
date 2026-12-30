package com.endsustain.entity.projectile;

import com.endsustain.combat.BladeDamagePolicy;
import com.endsustain.entity.ModEntities;
import com.endsustain.item.weapon.EndsustainBladeItem;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

/**
 * 玩家投掷终焉之刃的标准伤害载体。
 *
 * <p>该实体不覆写命中目标逻辑，碰撞和伤害由 AbstractArrow 父类完成；本类只保存攻击方物品信息和自身生命周期。</p>
 */
public class EndsustainBladeDamageCarrierEntity extends AbstractArrow {
    private ItemStack bladeStack = ItemStack.EMPTY;

    public EndsustainBladeDamageCarrierEntity(EntityType<? extends EndsustainBladeDamageCarrierEntity> type, Level level) {
        super(type, level);
        this.noCulling = true;
    }

    public EndsustainBladeDamageCarrierEntity(Level level, ServerPlayer owner, ItemStack stack) {
        this(ModEntities.ENDSUSTAIN_BLADE_DAMAGE_CARRIER.get(), level);
        this.bladeStack = stack.copy();
        setOwner(owner);
        pickup = AbstractArrow.Pickup.DISALLOWED;
        setPos(owner.getX(), owner.getEyeY() - 0.15D, owner.getZ());
        setBaseDamage(Math.max(1.0D, Math.min((double) BladeDamagePolicy.LETHAL_DAMAGE,
                EndsustainBladeItem.getBladeDamageLong(owner))));
        setPierceLevel(Byte.MAX_VALUE);
        addTag(EndsustainBladeItem.THROW_TAG);
        getPersistentData().put(EndsustainBladeItem.STACK_DATA_KEY, this.bladeStack.save(new CompoundTag()));
    }

    public boolean belongsTo(ServerPlayer player) {
        return getOwner() == player && getTags().contains(EndsustainBladeItem.THROW_TAG)
                && !getBladeStack().isEmpty() && getBladeStack().is(com.endsustain.item.ModItems.ENDSUSTAIN_BLADE.get());
    }

    public ItemStack getBladeStack() {
        if (!bladeStack.isEmpty()) return bladeStack.copy();
        CompoundTag saved = getPersistentData().getCompound(EndsustainBladeItem.STACK_DATA_KEY);
        return saved.isEmpty() ? ItemStack.EMPTY : ItemStack.of(saved);
    }

    @Override
    protected ItemStack getPickupItem() {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    @Override
    protected void onHitBlock(BlockHitResult result) {
        discard();
    }

    @Override
    public void tick() {
        super.tick();
        if (!level().isClientSide && tickCount > 600) discard();
    }
}
