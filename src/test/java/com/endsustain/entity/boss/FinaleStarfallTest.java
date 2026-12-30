package com.endsustain.entity.boss;

import com.endsustain.entity.boss.StarfallLattice.Drop;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static com.endsustain.entity.boss.StarfallLattice.*;

/** 直接检查每次排程的实际坐标、时间和轨迹，无需加载 Minecraft。 */
public final class FinaleStarfallTest {
    private static int checks;
    private static int samples;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("Starfall #" + checks + ": " + what);
    }

    public static void main(String[] args) {
        check(DISK_RADIUS == 64 && KILL_RADIUS == 2 && DURATION == 80, "encounter rules");
        check(SPACING / Math.sqrt(3) + JITTER < KILL_RADIUS, "jitter exceeds guaranteed coverage");
        check(insideDisk(0, 0) && insideDisk(64, 0) && insideDisk(0, -64), "closed disk");
        check(!insideDisk(64.001, 0) && !insideDisk(46, 46) && insideDisk(45, 45), "outside disk");
        domeGeometry();
        check(rain(7).equals(rain(7)), "seed must replay");
        check(rain(7).get(0).get(0).x() != rain(8).get(0).get(0).x(), "fixed rain");
        check(ACCELERATION > 0 && MIN_SPEED > 0 && MAX_SPEED < 3, "launch velocity");
        int ticks = 0;
        for (double left = MAX_HEIGHT + DEPTH; left > 0; ticks++) {
            check(ticks < DURATION, "stalled arrow");
            left -= minimumSpeed(ticks);
        }
        check(SPAWN_WINDOW + ticks < DURATION, "last arrow misses final sweep");
        segment();
        for (int seed = 0; seed < 32; seed++) {
            var plan = rain(seed);
            schedule(plan);
            if (seed < 8) coverage(plan.stream().flatMap(List::stream).toList());
        }
        System.out.println("Finale starfall checks: " + checks + " (32 schedules, " + samples
                + " disk samples, last flight <= " + ticks + " ticks)");
    }

    private static void schedule(List<List<Drop>> plan) {
        check(plan.size() == SPAWN_WINDOW, "spawn duration");
        Set<Drop> all = new HashSet<>();
        int[] landings = new int[DURATION];
        for (int tick = 0; tick < plan.size(); tick++) {
            List<Drop> batch = plan.get(tick);
            check(batch.size() >= 16 && batch.size() <= 40, "unbounded burst or dry tick");
            int bands = 0, quadrants = 0;
            double low = MAX_HEIGHT, high = MIN_HEIGHT, slow = MAX_SPEED, fast = MIN_SPEED;
            for (Drop d : batch) {
                check(all.add(d), "repeated drop");
                check(insideDisk(d.x(), d.z()), "spawn outside disk");
                bands |= bandsFor(d);
                quadrants |= 1 << ((d.x() < 0 ? 1 : 0) + (d.z() < 0 ? 2 : 0));
                low = Math.min(low, d.height()); high = Math.max(high, d.height());
                slow = Math.min(slow, d.speed()); fast = Math.max(fast, d.speed());
                int age = tick;
                double y = d.height(), speed = d.speed();
                while (y > 0 && age < DURATION) {
                    y -= speed;
                    age++;
                    if (speed + ACCELERATION <= 3) speed += ACCELERATION;
                    speed = Math.max(speed, minimumSpeed(age - tick));
                }
                check(age < DURATION, "late impact");
                landings[age] |= bandsFor(d);
            }
            check(bands == 15 && quadrants == 15, "ring or arc spawn at tick " + tick);
            check(low >= MIN_HEIGHT && high <= MAX_HEIGHT && high - low > 3, "uniform height");
            check(slow >= MIN_SPEED && fast <= MAX_SPEED && fast - slow > .3, "uniform velocity");
        }
        check(all.size() > 1000 && all.size() < 2100, "rain density");
        // 不只看出生点：稳定降雨期间，每个连续 5 刻的落地窗口也必须覆盖四个半径段。
        for (int t = 20; t < SPAWN_WINDOW; t++) {
            int bands = 0;
            for (int i = t; i < t + 5; i++) bands |= landings[i];
            check(bands == 15, "ring-shaped impacts at " + t);
        }
    }

    private static int bandsFor(Drop d) {
        return 1 << Math.min(3, (int) (Math.hypot(d.x(), d.z()) / 16));
    }

    /** 在真实落点上画半径 2 的圆，再独立检查 1/4 格采样和半径恰好为 64 的圆周。 */
    private static void coverage(List<Drop> drops) {
        int half = 64 * 4;
        boolean[][] covered = new boolean[2 * half + 1][2 * half + 1];
        for (Drop d : drops) {
            int x0 = (int) Math.ceil(4 * (d.x() - 2)), z0 = (int) Math.ceil(4 * (d.z() - 2));
            for (int x = Math.max(-half, x0); x <= Math.min(half, x0 + 16); x++) {
                for (int z = Math.max(-half, z0); z <= Math.min(half, z0 + 16); z++) {
                    double dx = x * .25 - d.x(), dz = z * .25 - d.z();
                    if (dx * dx + dz * dz <= 4) covered[x + half][z + half] = true;
                }
            }
        }
        for (int x = -half; x <= half; x++) {
            for (int z = -half; z <= half; z++) {
                if (x * x + z * z > half * half) continue;
                samples++;
                check(covered[x + half][z + half], "gap inside disk");
            }
        }
        for (int i = 0; i < 4096; i++) {
            double angle = i * Math.PI / 2048;
            double x = 64 * Math.cos(angle), z = 64 * Math.sin(angle);
            boolean hit = false;
            for (Drop d : drops) {
                double dx = x - d.x(), dz = z - d.z();
                if (dx * dx + dz * dz <= 4) { hit = true; break; }
            }
            samples++;
            check(hit, "gap at radius 64");
        }
    }

    private static void domeGeometry() {
        double[] center = warningDomePoint(3, 12, -5, DISK_RADIUS, 0, 0);
        check(Math.abs(center[0] - 67) < 1.0E-9 && center[1] == 12 && center[2] == -5,
                "dome equator reaches exact east boundary");
        double[] north = warningDomePoint(3, 12, -5, DISK_RADIUS, Math.PI / 2, 1.7);
        check(Math.abs(north[0] - 3) < 1.0E-9 && Math.abs(north[2] + 5) < 1.0E-9
                        && Math.abs(north[1] - 76) < 1.0E-9,
                "dome apex is centered and one radius high");
        for (int ring = 0; ring <= 12; ring++) {
            double elevation = ring * Math.PI / 24;
            for (int slice = 0; slice < 48; slice++) {
                double[] p = warningDomePoint(0, 0, 0, DISK_RADIUS, elevation, slice * Math.PI / 24);
                double horizontal = Math.hypot(p[0], p[2]);
                check(horizontal <= DISK_RADIUS + 1.0E-9, "dome projects inside kill disk");
                check(Math.abs(Math.hypot(horizontal, p[1]) - DISK_RADIUS) < 1.0E-8,
                        "dome vertex lies on sphere");
            }
        }
    }

    private static void segment() {
        check(distanceToSegmentSqr(0, 0, 0, 0, 1.5, 0, 0, -1.5, 0) == 0, "fast sweep");
        check(distanceToSegmentSqr(2, 0, 0, 0, 1.5, 0, 0, -1.5, 0) == 4, "exactly 2");
        check(distanceToSegmentSqr(2.001, 0, 0, 0, 1.5, 0, 0, -1.5, 0) > 4, "outside 2");
        check(distanceToSegmentSqr(0, 3, 0, 0, 1, 0, 0, -1, 0) == 4, "above segment");
        check(distanceToSegmentSqr(0, -3, 0, 0, 1, 0, 0, -1, 0) == 4, "below segment");
        check(distanceToSegmentSqr(3, 4, 0, 0, 0, 0, 0, 0, 0) == 25, "stationary sample");
        check(distanceToSegmentSqr(1, 0, 1, 0, 1, 0, 0, -1, 0) == 2, "diagonal");
    }
}
