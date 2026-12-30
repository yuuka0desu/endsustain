package com.endsustain.entity.boss;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** 一次尾杀的箭雨排程。覆盖用的格点只决定落点密度，不决定出箭顺序。 */
public final class StarfallLattice {
    public static final double DISK_RADIUS = 64.0;
    public static final double KILL_RADIUS = 2.0;
    public static final int DURATION = 80;
    // 最晚第 57 刻出箭，最低初速按每刻 0.1 加速到 3，20 刻可飞完 50 格并留出采样余量。
    static final int SPAWN_WINDOW = 58;
    static final double MIN_HEIGHT = 34.0;
    static final double MAX_HEIGHT = 44.0;
    public static final double DEPTH = 6.0;
    static final double MIN_SPEED = 1.7;
    static final double MAX_SPEED = 2.85;
    static final double ACCELERATION = 0.1;

    /** 原星辰矢在速度达到 3 后抵消动力；这是用于抵抗水阻的最低下落速度。 */
    static double minimumSpeed(int flightTicks) {
        return Math.min(3.0, MIN_SPEED + flightTicks * ACCELERATION);
    }

    // 任意点离最近三角格点至多 3.1 / sqrt(3)，再加独立抖动仍小于 2 格。
    static final double SPACING = 3.1;
    static final double JITTER = 0.2;
    private static final double ROW_STEP = SPACING * Math.sqrt(3.0) / 2;
    private static final double REACH = DISK_RADIUS + SPACING / Math.sqrt(3.0);
    private static final double TURN = 2 * Math.PI;
    private static final int BANDS = 4;

    private StarfallLattice() {}

    record Drop(double x, double z, double height, double speed) {}

    /** 每次死亡独立随机平移、旋转底网，并在每个覆盖点附近随机选一个实际落点。 */
    static List<List<Drop>> rain(long seed) {
        Random random = new Random(seed);
        double angle = random.nextDouble() * TURN;
        double cos = Math.cos(angle), sin = Math.sin(angle);
        double shiftX = random.nextDouble() * SPACING, shiftZ = random.nextDouble() * ROW_STEP;
        List<Drop> drops = new ArrayList<>();
        for (double v = -REACH + shiftZ; v <= REACH; v += ROW_STEP) {
            for (double u = -REACH + shiftX; u <= REACH; u += SPACING) {
                if (u * u + v * v > REACH * REACH) continue;
                double offset = JITTER * Math.sqrt(random.nextDouble());
                double direction = random.nextDouble() * TURN;
                double x = u * cos - v * sin + offset * Math.cos(direction);
                double z = u * sin + v * cos + offset * Math.sin(direction);
                // 将越界点沿圆的切线镜像回盘内。对盘内任意目标距离只减不增，且不会堆在圆周上。
                double r = Math.hypot(x, z);
                if (r > DISK_RADIUS) {
                    double scale = (2 * DISK_RADIUS - r) / r;
                    x *= scale;
                    z *= scale;
                }
                drops.add(new Drop(x, z, random.nextDouble(MIN_HEIGHT, MAX_HEIGHT),
                        random.nextDouble(MIN_SPEED, MAX_SPEED)));
            }
            shiftX = (shiftX + SPACING / 2) % SPACING;
        }

        // 分成 1+3+5+7 个等面积区。每区独立随机起拍，洗牌后轮流分给各刻，
        // 使每一批都同时散布在中心、中段和外沿，而不是一圈圈向外推进。
        Collections.shuffle(drops, random);
        int[] next = random.ints(BANDS * BANDS, 0, SPAWN_WINDOW).toArray();
        List<List<Drop>> batches = new ArrayList<>(SPAWN_WINDOW);
        for (int tick = 0; tick < SPAWN_WINDOW; tick++) batches.add(new ArrayList<>());
        for (Drop drop : drops) {
            int sector = sector(drop.x(), drop.z());
            batches.get(next[sector]++ % SPAWN_WINDOW).add(drop);
        }
        return batches;
    }

    private static int sector(double x, double z) {
        int band = Math.min(BANDS - 1, (int) (Math.hypot(x, z) * BANDS / DISK_RADIUS));
        double turn = Math.atan2(z, x) / TURN;
        if (turn < 0) turn++;
        return band * band + Math.min(2 * band, (int) (turn * (2 * band + 1)));
    }

    /** Upper hemispherical warning surface; its equator is the exact active kill-disk boundary. */
    public static double[] warningDomePoint(double x, double y, double z, double radius,
                                            double elevation, double azimuth) {
        double horizontal = radius * Math.cos(elevation);
        return new double[]{x + horizontal * Math.cos(azimuth), y + radius * Math.sin(elevation),
                z + horizontal * Math.sin(azimuth)};
    }

    public static boolean insideDisk(double dx, double dz) {
        return dx * dx + dz * dz <= DISK_RADIUS * DISK_RADIUS;
    }

    /** 点到本刻实际飞行线段的距离平方。 */
    public static double distanceToSegmentSqr(double px, double py, double pz,
                                              double ax, double ay, double az,
                                              double bx, double by, double bz) {
        double abx = bx - ax, aby = by - ay, abz = bz - az;
        double apx = px - ax, apy = py - ay, apz = pz - az;
        double length = abx * abx + aby * aby + abz * abz;
        double t = length <= 1.0E-12 ? 0.0 : (apx * abx + apy * aby + apz * abz) / length;
        if (t < 0.0) t = 0.0;
        else if (t > 1.0) t = 1.0;
        double dx = apx - abx * t, dy = apy - aby * t, dz = apz - abz * t;
        return dx * dx + dy * dy + dz * dz;
    }
}
