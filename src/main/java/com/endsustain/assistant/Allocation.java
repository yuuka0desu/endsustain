package com.endsustain.assistant;

import java.util.Arrays;
import java.util.function.BiPredicate;

/** One unit per ingredient, capacitated source slots. A later exact ingredient may
 * displace a prior tag match to another slot. No speculative inventory writes. */
final class Allocation {
    private Allocation() {}
    static int[] plan(int count, int[] capacities, BiPredicate<Integer,Integer> accepts) {
        if (count<0 || count>256) return null;
        int[] slots=new int[count], left=capacities.clone();
        Arrays.fill(slots,-1);
        int[] visited=new int[left.length];
        for (int i=0;i<count;i++) if (!place(i,i+1,slots,left,visited,accepts)) return null;
        return slots;
    }
    private static boolean place(int i,int step,int[] slots,int[] left,int[] visited,BiPredicate<Integer,Integer> accepts) {
        for (int s=0;s<left.length;s++) {
            if (visited[s]==step || !accepts.test(i,s)) continue;
            visited[s]=step;
            if (left[s]>0) { left[s]--; slots[i]=s; return true; }
            for (int prev=0;prev<step-1;prev++) if (slots[prev]==s && place(prev,step,slots,left,visited,accepts)) {
                slots[i]=s; return true;
            }
        }
        return false;
    }
}
