package com.endsustain.entity.boss;

import static com.endsustain.entity.boss.FinaleSkill.*;

/** Render only. Pairs are (server pose tick, authored frame). Hold the anticipation,
 * move quickly through the contact, and never shift the contact itself. */
public final class FinaleMotion {
    private FinaleMotion() {}
    private static final int[] DRAW_KEYS={0,0,4,6,7,7,8,8,11,9,14,14,17,19,22,20,25,25,30,33,39,38,41,41,42,42,46,48,50,50};
    private static final int[] PIERCE_KEYS={0,0,4,6,7,7,8,8,14,18,22,28,32,30,34,34,37,40,47,46,51,51,52,52,56,58,60,60};
    private static final int[] THROW_KEYS={0,0,10,16,20,19,22,20,24,24,28,32,44,44};
    private static final int[] CUT_KEYS={0,0,8,13,16,15,18,16,20,20,23,26,32,32,40,40};
    private static final int[] PREP_KEYS={0,0,8,12,22,34,42,39,48,48,55,58,60,60};
    private static final int[] MOON_KEYS={0,0,6,10,12,11,14,14,17,20,24,23,26,26,30,33,38,38};
    private static final int[] SPIKE_KEYS={0,0,10,16,21,18,24,24,27,29,32,30,34,34,37,39,42,40,44,44,50,53,56,56};
    private static final int[] RING_KEYS={0,0,12,20,27,24,30,30,36,41,50,50,62,62};
    private static final int[] WING_KEYS={0,0,7,11,17,15,20,20,28,28,33,36,40,40,48,48,54,57,60,60};
    private static final int[] ECLIPSE_KEYS={0,0,15,25,37,35,40,40,48,53,60,58,62,62,70,72,92,90,102,102};
    private static final int[] PHASE_KEYS={0,0,5,8,12,12,16,18,20,20};
    private static final int[] CURTAIN_KEYS={0,0,10,16,26,26,36,33,40,40,49,53,62,62,72,76,80,80};

    public static float frame(int state,float tick) {
        if (state==RAPID || state==CROSSBOW.id) {
            FinaleSkill bow=state==RAPID ? BARRAGE : CROSSBOW;
            if (tick<bow.firstShot()) return Math.min(tick*1.6f,bow.firstShot());
            if (bow==CROSSBOW) {
                if (tick>=bow.lastHit) return 32+tick-bow.lastHit;
                float cycle=(tick-bow.firstShot())%4;
                // Both hands have their own authored aim and recoil (20/22, 32/34).
                if (cycle<1) return 20+2*cycle;
                if (cycle<2) return 22+10*(cycle-1);
                if (cycle<3) return 32+2*(cycle-2);
                return 34-14*(cycle-3);
            }
            // The original clip has twenty identical two-tick cycles. Use its final
            // cycle for the last shot so the playhead enters recovery at 52 smoothly.
            if (tick>=bow.lastHit) return 50+tick-bow.lastHit;
            return 13-Math.abs((tick-bow.firstShot())%2-1);
        }
        if (state>=BLACK_HOLE.id) {
            int release=state==BLACK_HOLE.id ? BLACK_HOLE.lastHit : state==MAGIC_MISSILE.id ? MAGIC_MISSILE.lastHit : SPELL_START;
            return Math.min(12,tick*1.6f)+Math.max(0,tick-release)*.8f;
        }
        int[] keys=switch(state) {
            case 1 -> MOON_KEYS; case 3 -> SPIKE_KEYS; case 4 -> RING_KEYS;
            case 5 -> WING_KEYS; case 6 -> ECLIPSE_KEYS; case TRANSITION -> PHASE_KEYS;
            case CURTAIN -> CURTAIN_KEYS; case PRELUDE -> PREP_KEYS; case THROW -> THROW_KEYS;
            case CLEAVE -> CUT_KEYS; case 13 -> DRAW_KEYS; case 14 -> PIERCE_KEYS;
            default -> null;
        };
        if (keys!=null) for (int i=2;i<keys.length;i+=2) {
            if (tick<=keys[i]) return keys[i-1]+(tick-keys[i-2])*(keys[i+1]-keys[i-1])/(keys[i]-keys[i-2]);
        }
        return tick;
    }
}
