package com.endsustain.entity.boss;

/** A missing tick can suspend combat, never create a refund entitlement. */
final class FinaleHeartbeat {
    static final int LIMIT=5;
    static int next(int missed,boolean ticking,boolean occupied,boolean passenger,boolean observed) {
        if (!ticking || !occupied || passenger || observed) return 0;
        return Math.min(LIMIT,missed+1);
    }
}
