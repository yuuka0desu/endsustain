package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import com.endsustain.combat.TerminalDeathStateAccess;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

/** 由 Boss 驱动尾杀。星辰矢本身负责运动，Boss 只发射和采样，不能再手动移动一次。 */
public final class FinaleStarfall {
    public static final int DURATION = StarfallLattice.DURATION;
    public static final String TAG = "endsustain_finale_starfall_arrow";
    private static final ResourceLocation STAR_ARROW = new ResourceLocation("revelationfix", "star_arrow");
    private static final int MAX_ARROWS = 4096;
    private static final double SLOW_FACTOR = 0.001;
    private static final double KILL_RADIUS_SQR = StarfallLattice.KILL_RADIUS * StarfallLattice.KILL_RADIUS;
    private static final double SWEEP_RADIUS = StarfallLattice.DISK_RADIUS + 32.0;

    private final FinaleEndsustainEntity boss;
    private final List<Arrow> arrows = new ArrayList<>();
    private final Set<UUID> killed = new HashSet<>();
    private List<List<StarfallLattice.Drop>> rain = List.of();
    private Vec3 center;
    private int nextBatch;
    private boolean closed;
    private boolean missingArrowType;
    private EntityType<?> cachedArrowType;

    public FinaleStarfall(FinaleEndsustainEntity boss) {
        this.boss = boss;
    }

    public Vec3 center() {
        return center;
    }

    public void begin(Vec3 center) {
        if (center == null) return;
        discardArrows();
        this.center = center;
        this.closed = false;
        this.rain = StarfallLattice.rain(boss.getRandom().nextLong());
        this.nextBatch = 0;
        this.killed.clear();
        this.missingArrowType = false;
        sweepLeftovers();
    }

    /** 死亡当刻 age=0，之后逐刻采样。 */
    public void tick(ServerLevel level, int age) {
        if (closed || center == null || level == null || age < 0 || age >= DURATION) return;
        try {
            List<ServerPlayer> targets = renewSlow(level);
            sampleFlights(targets);
            // 以游标补齐跳过的批次；同一刻重复调用也不重复出箭。
            while (nextBatch <= age && nextBatch < rain.size()) {
                for (StarfallLattice.Drop drop : rain.get(nextBatch++)) {
                    if (arrows.size() >= MAX_ARROWS) return;
                    spawn(level, drop);
                }
            }
        } catch (RuntimeException failure) {
            EndSustain.LOGGER.error("[终焉星辰] 星辰矢尾杀本刻异常，已跳过", failure);
        }
    }

    /** 结束尾杀：清除全部箭体并解除移速压制。可重复调用。 */
    public void close() {
        if (closed) return;
        closed = true;
        try {
            discardArrows();
        } catch (RuntimeException failure) {
            EndSustain.LOGGER.error("[终焉星辰] 星辰矢清理异常", failure);
        } finally {
            arrows.clear();
            rain = List.of();
            killed.clear();
            FinaleModifiers.release(boss.getUUID());
        }
    }

    /** 圈外不减速、不判伤；已命中的玩家即使原地复活也不会被重复强杀。 */
    private List<ServerPlayer> renewSlow(ServerLevel level) {
        List<ServerPlayer> targets = new ArrayList<>();
        UUID source = boss.getUUID();
        for (ServerPlayer player : level.players()) {
            if (player.level() != level || !player.isAlive() || player.isRemoved()
                    || player.isSpectator() || player.isCreative()) continue;
            if (!StarfallLattice.insideDisk(player.getX() - center.x, player.getZ() - center.z)) continue;
            FinaleModifiers.slow(player, source, SLOW_FACTOR);
            if (!killed.contains(player.getUUID())) targets.add(player);
        }
        return targets;
    }

    private void spawn(ServerLevel level, StarfallLattice.Drop drop) {
        double x = center.x + drop.x(), z = center.z + drop.z();
        double y = center.y + drop.height();
        if (!level.hasChunkAt(BlockPos.containing(x, y, z))) return;
        if (cachedArrowType == null) cachedArrowType = ForgeRegistries.ENTITY_TYPES.getValue(STAR_ARROW);
        if (cachedArrowType == null || !(cachedArrowType.create(level) instanceof AbstractHurtingProjectile arrow)) {
            if (!missingArrowType) {
                missingArrowType = true;
                EndSustain.LOGGER.error("[终焉星辰] 缺少或不兼容的 revelationfix:star_arrow 弹体");
            }
            return;
        }
        // 不设玩家 owner，避免附加爆炸和伤害。仅带 TAG 的尾杀箭禁用原弹体的主动寻敌。
        arrow.addTag(TAG);
        arrow.addTag(TAG + "_" + boss.getUUID());
        arrow.setPos(x, y, z);
        arrow.setXRot(90);
        // 火球基类的生成包同步 power，实体追踪另发初速；两者都必须在加入世界之前设置。
        arrow.yPower = -StarfallLattice.ACCELERATION;
        arrow.setDeltaMovement(0, -drop.speed(), 0);
        if (level.addFreshEntity(arrow)) arrows.add(new Arrow(arrow));
    }

    /** 用相邻两次真实位置扫过的整段判伤，包含跨越下界的最后一段。 */
    private void sampleFlights(List<ServerPlayer> targets) {
        double floor = center.y - StarfallLattice.DEPTH;
        Iterator<Arrow> iterator = arrows.iterator();
        while (iterator.hasNext()) {
            Arrow arrow = iterator.next();
            AbstractHurtingProjectile entity = arrow.entity;
            if (entity.isRemoved()) {
                iterator.remove();
                continue;
            }
            Vec3 from = arrow.previous;
            Vec3 to = entity.position();
            if (to.y <= floor) {
                to = from.lerp(to, (from.y - floor) / (from.y - to.y));
                entity.discard();
                iterator.remove();
            } else {
                arrow.previous = to;
                // 水阻等外力不能让尾杀箭停在半空或偏出覆盖点；空中正常加速时不写速度。
                Vec3 motion = entity.getDeltaMovement();
                double minSpeed = StarfallLattice.minimumSpeed(entity.tickCount);
                if (motion.y > -minSpeed || motion.x != 0 || motion.z != 0) {
                    entity.setDeltaMovement(0, Math.min(-minSpeed, motion.y), 0);
                }
            }
            for (ServerPlayer player : targets) {
                if (killed.contains(player.getUUID())) continue;
                double py = player.getY() + player.getBbHeight() * 0.5D;
                if (StarfallLattice.distanceToSegmentSqr(player.getX(), py, player.getZ(),
                        from.x, from.y, from.z, to.x, to.y, to.z) > KILL_RADIUS_SQR) continue;
                killed.add(player.getUUID());
                EndSustain.LOGGER.info("[终焉星辰] 星辰矢强杀命中：{}，箭体=({}, {}, {})",
                        player.getGameProfile().getName(), to.x, to.y, to.z);
                ((TerminalDeathStateAccess) player).endsustain$beginStarfallDeath(boss.damageSources().fellOutOfWorld());
            }
        }
    }

    private void discardArrows() {
        for (Arrow arrow : arrows) arrow.entity.discard();
        arrows.clear();
    }

    /** 只清扫当前 Boss 上一次尾杀留下的箭体。 */
    private void sweepLeftovers() {
        if (!(boss.level() instanceof ServerLevel level)) return;
        try {
            List<Entity> leftovers = level.getEntities(boss, boss.getBoundingBox().inflate(SWEEP_RADIUS),
                    entity -> entity.getTags().contains(TAG + "_" + boss.getUUID()));
            for (Entity leftover : new ArrayList<>(leftovers)) leftover.discard();
        } catch (RuntimeException failure) {
            EndSustain.LOGGER.warn("[终焉星辰] 遗留星辰矢清扫失败", failure);
        }
    }

    private static final class Arrow {
        final AbstractHurtingProjectile entity;
        Vec3 previous;

        Arrow(AbstractHurtingProjectile entity) {
            this.entity = entity;
            this.previous = entity.position();
        }
    }
}
