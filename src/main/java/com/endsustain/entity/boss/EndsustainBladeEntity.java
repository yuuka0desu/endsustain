package com.endsustain.entity.boss;

import com.endsustain.entity.ModEntities;
import com.endsustain.entity.projectile.EndsustainBladeDamageCarrierEntity;
import com.endsustain.item.ModItems;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ItemSupplier;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class EndsustainBladeEntity extends Projectile implements ItemSupplier {
    private static final String CARRIED_STACK_KEY = "CarriedBlade";
    private static final Map<UUID, BladePresence> PRESENCE = new HashMap<>();

    /** 服务器停止时清理刀气存在登记，防止跨存档残留。 */
    public static void clearPresence() {
        PRESENCE.clear();
    }

    public static void tickPresence(MinecraftServer server) {
        Iterator<Map.Entry<UUID, BladePresence>> iterator = PRESENCE.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, BladePresence> entry = iterator.next();
            BladePresence presence = entry.getValue();
            ServerLevel level = server.getLevel(presence.dimension);
            ServerPlayer owner = server.getPlayerList().getPlayer(presence.ownerUuid);
            if (level == null || owner == null) {
                iterator.remove();
                continue;
            }
            Entity blade = level.getEntity(entry.getKey());
            if (blade != null && !blade.isRemoved()) continue;
            if (!presence.stack.isEmpty()) {
                ItemStack returned = presence.stack.copy();
                if (owner.getMainHandItem().isEmpty()) owner.setItemSlot(EquipmentSlot.MAINHAND, returned);
                else if (!owner.getInventory().add(returned)) owner.drop(returned, false);
            }
            iterator.remove();
        }
    }

    private static final class BladePresence {
        private final net.minecraft.resources.ResourceKey<Level> dimension;
        private final UUID ownerUuid;
        private final ItemStack stack;
        private BladePresence(net.minecraft.resources.ResourceKey<Level> dimension, UUID ownerUuid, ItemStack stack) {
            this.dimension = dimension;
            this.ownerUuid = ownerUuid;
            this.stack = stack;
        }
    }

    @Nullable private LivingEntity ownerLiving;
    private ItemStack carriedStack = ItemStack.EMPTY;
    @Nullable private UUID ownerPlayerUuid;
    private boolean returning;
    private boolean playerChargedThrow;
    private int playerThrowTicks;
    private int returnCooldown;
    private int returnTicks;
    private int missingOwnerTicks;
    private UUID damageCarrierUuid;
    /** 只用于终焉 Boss 自身的刀气路径去重；玩家投掷链不枚举目标。 */
    private final Set<UUID> pathKilledEntities = new HashSet<>();

    public EndsustainBladeEntity(EntityType<? extends EndsustainBladeEntity> type, Level level) {
        super(type, level);
        this.noCulling = true;
    }

    /** Boss casts use a straight, non-returning blade. Never enter the player weapon's inventory/overflow path. */
    public EndsustainBladeEntity(FinaleEndsustainEntity owner, Vec3 grip, Vec3 aim) {
        this(ModEntities.ENDSUSTAIN_BLADE_ENTITY.get(), owner.level());
        ownerLiving = owner;
        setOwner(owner);
        setPos(grip);
        // Preserve the boss blade's 22-frame reach even as the throw and recovery get faster.
        int flight=owner.cast().tempo().ticks(22);
        setDeltaMovement(aim.subtract(grip).normalize().scale(1.35*22/flight));
        rotateToMovement();
    }
    @Override public boolean shouldBeSaved() { return playerChargedThrow && super.shouldBeSaved(); }

    public EndsustainBladeEntity(Level level, Player owner, ItemStack carriedStack) {
        this(level, owner, carriedStack, null);
    }

    public EndsustainBladeEntity(Level level, Player owner, ItemStack carriedStack, UUID damageCarrierUuid) {
        this(ModEntities.ENDSUSTAIN_BLADE_ENTITY.get(), level);
        this.ownerLiving = owner;
        this.ownerPlayerUuid = owner.getUUID();
        this.playerChargedThrow = true;
        this.carriedStack = carriedStack.copy();
        this.damageCarrierUuid = damageCarrierUuid;
        this.noPhysics = true;
        this.setOwner(owner);
        this.setPos(owner.getX(), owner.getEyeY() - 0.15D, owner.getZ());
    }

    @Override
    public void tick() {
        super.tick();
        if (this.level().isClientSide) return;

        if (!playerChargedThrow) {
            if (ownerLiving instanceof FinaleEndsustainEntity boss && boss.canFight() && tickCount<=boss.cast().tempo().ticks(22)
                    && boss.level()==level() && boss.getAttackState()==FinaleSkill.THROW) tickFinisher(boss);
            else discard();
            return;
        }
        if (this.ownerLiving == null) {
            Entity realOwner = this.getOwner();
            if (realOwner instanceof LivingEntity living) this.ownerLiving = living;
        }
        if (this.ownerLiving == null && this.ownerPlayerUuid != null && this.level() instanceof ServerLevel server) {
            ServerPlayer player = server.getServer().getPlayerList().getPlayer(this.ownerPlayerUuid);
            if (player != null) {
                if (player.level() != this.level()) {
                    returnToOwnerInventory(player);
                    this.discard();
                    return;
                }
                this.ownerLiving = player;
                this.setOwner(player);
            }
        }
        if (this.ownerLiving == null) {
            this.missingOwnerTicks++;
            if (this.missingOwnerTicks > 600) {
                dropCarriedStack();
                this.discard();
            }
            return;
        }
        this.missingOwnerTicks = 0;
        if (this.playerChargedThrow && this.ownerLiving instanceof Player player) {
            if (player.level() != this.level()) {
                returnToOwnerInventory(player);
                this.discard();
                return;
            }
            double horizontalDistanceSqr = this.distanceToSqr(player.getX(), this.getY(), player.getZ());
            if (horizontalDistanceSqr > 128.0D * 128.0D) {
                returnToOwnerInventory(player);
                this.discard();
                return;
            }
            if (this.level() instanceof ServerLevel server) {
                PRESENCE.put(this.getUUID(), new BladePresence(server.dimension(), player.getUUID(),
                        this.carriedStack.copy()));
            }
        }
        if (this.playerChargedThrow) this.playerThrowTicks++;
        if (!this.ownerLiving.isAlive()) {
            if (this.ownerLiving instanceof Player player) {
                returnToOwnerInventory(player);
            } else {
                dropCarriedStack();
            }
            this.discard();
            return;
        }

        // 30 秒前不再因距离或高度打断忠诚返回；到期后才执行一次强制回收。
        if (this.playerChargedThrow && this.playerThrowTicks >= 600
                && this.ownerLiving instanceof Player player) {
            returnToOwnerInventory(player);
            this.discard();
            return;
        }
        if (this.returning) {
            tickReturn();
        } else {
            EndsustainBladeDamageCarrierEntity carrier = damageCarrier();
            if (carrier == null || carrier.isRemoved()) {
                beginReturn(0);
            } else {
                // 视觉刀体只跟随标准 AbstractArrow 载体，不做目标枚举或目标伤害调用。
                setPos(carrier.getX(), carrier.getY(), carrier.getZ());
                setDeltaMovement(carrier.getDeltaMovement());
                rotateToMovement();
            }
        }

        this.hurtMarked = true;
    }

    private EndsustainBladeDamageCarrierEntity damageCarrier() {
        if (damageCarrierUuid == null || !(level() instanceof ServerLevel server)) return null;
        Entity entity = server.getEntity(damageCarrierUuid);
        return entity instanceof EndsustainBladeDamageCarrierEntity carrier ? carrier : null;
    }

    private void tickFinisher(FinaleEndsustainEntity boss) {
        ServerLevel server=(ServerLevel)level();
        Vec3 from=position(), velocity=getDeltaMovement();
        var wall=server.clip(new net.minecraft.world.level.ClipContext(from,from.add(velocity),
                net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,this));
        Vec3 end=wall.getLocation();
        // Resolve the first body BEFORE the aura. Neither test extends through the first wall or victim.
        var players=server.getEntitiesOfClass(ServerPlayer.class,new AABB(from,end).inflate(BladeSweep.RADIUS),boss::validTarget);
        ServerPlayer direct=null;
        for (var player:players) {
            AABB box=player.getBoundingBox();
            if (box.contains(from)) { direct=player; end=from; break; }
            var hit=box.clip(from,end);
            if (hit.isPresent()) { direct=player; end=hit.get(); }
        }
        Vec3 segment=end.subtract(from);
        for (var player:players) {
            if (player==direct || pathKilledEntities.contains(player.getUUID())) continue;
            Vec3 center=player.getBoundingBox().getCenter();
            Vec3 delta=center.subtract(from);
            if (!BladeSweep.grazed(delta.x,delta.y,delta.z,segment.x,segment.y,segment.z)) continue;
            double t=BladeSweep.closest(delta.x,delta.y,delta.z,segment.x,segment.y,segment.z);
            if (server.clip(new net.minecraft.world.level.ClipContext(from.add(segment.scale(t)),center,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,this))
                    .getType()!=HitResult.Type.MISS) continue;
            pathKilledEntities.add(player.getUUID());
            com.endsustain.combat.FinaleDamage.deduct(boss,player,player.getHealth()-BladeSweep.remaining(player.getHealth()));
            FinaleModifiers.disarm(player);
        }
        setPos(end);
        server.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,end.x,end.y,end.z,3,.06,.06,.06,.01);
        if (direct!=null) {
            discard();
            com.endsustain.combat.FinaleDamage.deduct(boss,direct,direct.getHealth());
        } else if (wall.getType()!=HitResult.Type.MISS) discard();
    }

    boolean belongsToBlade(Player owner) {
        return playerChargedThrow && getOwner()==owner && owner.getUUID().equals(ownerPlayerUuid)
                && getTags().contains(com.endsustain.item.weapon.EndsustainBladeItem.THROW_TAG)
                && ItemStack.of(getPersistentData().getCompound(com.endsustain.item.weapon.EndsustainBladeItem.STACK_DATA_KEY))
                        .is(ModItems.ENDSUSTAIN_BLADE.get());
    }

    private void rotateToMovement() {
        Vec3 motion = this.getDeltaMovement();
        if (motion.lengthSqr() < 1.0E-6D) return;
        Vec3 dir = motion.normalize();
        this.setYRot((float)(Math.atan2(dir.x, dir.z) * (180.0D / Math.PI)));
        this.setXRot((float)(Math.asin(-dir.y) * (180.0D / Math.PI)));
    }

    @Override
    protected void onHitEntity(EntityHitResult result) {
        Entity hit = result.getEntity();
        if (hit == this.ownerLiving || hit instanceof com.endsustain.entity.companion.SmallZhanjiangCompanionEntity) {
            beginReturn(2);
            return;
        }

        // 可见刀体只负责返回；玩家投掷伤害由标准 AbstractArrow 载体处理，Boss 路径由自身技能逻辑处理。
        beginReturn(2);
    }

    @Override
    protected void onHitBlock(BlockHitResult result) {
        beginReturn(2);
    }

    private void beginReturn(int delay) {
        this.returning = true;
        this.returnCooldown = delay;
        this.returnTicks = 0;
        this.setDeltaMovement(Vec3.ZERO);
        this.noPhysics = true;
    }

    private void tickReturn() {
        this.returnTicks++;
        if (this.returnCooldown > 0) {
            this.returnCooldown--;
            return;
        }
        if (this.ownerLiving == null || !this.ownerLiving.isAlive()) {
            dropCarriedStack();
            this.discard();
            return;
        }
        Vec3 destination = this.ownerLiving.getEyePosition().subtract(0.0D, 0.25D, 0.0D);
        Vec3 toOwner = destination.subtract(this.position());
        // 玩家投掷物在 30 秒内按忠诚逻辑持续追踪；到期后才允许超时强制回收。
        boolean forceReturnExpired = this.playerChargedThrow
                ? this.playerThrowTicks >= 600
                : this.returnTicks > 40;
        if (toOwner.lengthSqr() < 16.0D || forceReturnExpired) {
            returnToOwnerInventory();
            this.discard();
            return;
        }
        this.setDeltaMovement(toOwner.normalize().scale(3.2D));
    }

    private void returnToOwnerInventory() {
        if (this.ownerLiving instanceof Player player) {
            returnToOwnerInventory(player);
        }
    }

    private void returnToOwnerInventory(Player player) {
        if (this.carriedStack.isEmpty()) return;
        ItemStack returned = this.carriedStack.copy();
        this.carriedStack = ItemStack.EMPTY;
        if (player.getMainHandItem().isEmpty()) {
            player.setItemSlot(EquipmentSlot.MAINHAND, returned);
        } else if (!player.getInventory().add(returned)) {
            player.drop(returned, false);
        }
    }

    private void dropCarriedStack() {
        if (!this.carriedStack.isEmpty() && !this.level().isClientSide) {
            this.spawnAtLocation(this.carriedStack.copy());
            this.carriedStack = ItemStack.EMPTY;
        }
    }

    @Override
    public void remove(Entity.RemovalReason reason) {
        if (reason != Entity.RemovalReason.UNLOADED_TO_CHUNK) PRESENCE.remove(this.getUUID());
        super.remove(reason);
    }

    @Override
    public ItemStack getItem() {
        return new ItemStack(ModItems.ENDSUSTAIN_BLADE.get());
    }

    @Override
    public boolean hurt(net.minecraft.world.damagesource.DamageSource source, float amount) {
        return false;
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean isNoGravity() {
        return true;
    }

    @Override
    protected boolean canHitEntity(Entity entity) {
        return entity != this.ownerLiving && super.canHitEntity(entity);
    }

    @Override
    protected void defineSynchedData() {}

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putBoolean("Returning", this.returning);
        tag.putBoolean("PlayerChargedThrow", this.playerChargedThrow);
        tag.putInt("ReturnCooldown", this.returnCooldown);
        tag.putInt("ReturnTicks", this.returnTicks);
        tag.putInt("MissingOwnerTicks", this.missingOwnerTicks);
        if (this.ownerPlayerUuid != null) {
            tag.putUUID("OwnerPlayer", this.ownerPlayerUuid);
        }
        if (this.damageCarrierUuid != null) {
            tag.putUUID("DamageCarrier", this.damageCarrierUuid);
        }
        if (!this.carriedStack.isEmpty()) {
            tag.put(CARRIED_STACK_KEY, this.carriedStack.save(new CompoundTag()));
        }
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        this.returning = tag.getBoolean("Returning");
        this.playerChargedThrow = tag.getBoolean("PlayerChargedThrow");
        this.returnCooldown = tag.getInt("ReturnCooldown");
        this.returnTicks = tag.getInt("ReturnTicks");
        this.missingOwnerTicks = tag.getInt("MissingOwnerTicks");
        if (tag.hasUUID("OwnerPlayer")) {
            this.ownerPlayerUuid = tag.getUUID("OwnerPlayer");
        }
        if (tag.hasUUID("DamageCarrier")) {
            this.damageCarrierUuid = tag.getUUID("DamageCarrier");
        }
        if (tag.contains(CARRIED_STACK_KEY, CompoundTag.TAG_COMPOUND)) {
            this.carriedStack = ItemStack.of(tag.getCompound(CARRIED_STACK_KEY));
        }
    }

    @Override
    public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
