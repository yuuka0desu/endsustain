package com.endsustain.assistant;

import java.util.Arrays;
import java.util.Random;

/** Compare capacitated tag assignment to exhaustive search on small overlapping inventories. */
public final class GuideAllocationTest {
    private static boolean possible(int i, boolean[][] allowed, int[] n) {
        if (i == allowed.length) return true;
        for (int j = 0; j < n.length; j++) {
            if (!allowed[i][j] || n[j] < 1) continue;
            n[j]--;
            boolean ok = possible(i+1, allowed, n);
            n[j]++;
            if (ok) return true;
        }
        return false;
    }
    public static void main(String[] args) {
        Random random = new Random(20261219);
        for (int iteration = 0; iteration < 20000; iteration++) {
            int[] cap = random.ints(random.nextInt(6), 0, 4).toArray();
            int[] original = cap.clone();
            boolean[][] can = new boolean[random.nextInt(9)][cap.length];
            for (boolean[] row : can) for (int j = 0; j < row.length; j++) row[j] = random.nextBoolean();
            var plan = Allocation.plan(can.length, cap, (i, j) -> can[i][j]);
            if (!Arrays.equals(cap, original) || (plan != null) != possible(0, can, cap)) throw new AssertionError(iteration);
            if (plan != null) for (int i = 0; i < plan.length; i++)
                if (!can[i][plan[i]] || --cap[plan[i]] < 0) throw new AssertionError(iteration);
        }
        if (Allocation.plan(257, new int[]{512}, (a,b) -> true) != null) throw new AssertionError("limit");
        if (Allocation.plan(256, new int[]{256}, (a,b) -> true) == null) throw new AssertionError("full");
        System.out.println("Guide allocation checks: 20002");
    }
}
