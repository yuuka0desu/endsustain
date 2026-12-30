package com.endsustain.combat;

/** A positive timer is not proof of a death transaction, nor is a removal flag proof of unlinking. */
final class DeathProgress {
    enum Step { WAIT, BASE_DEATH, REMOVE, UNLINK, FINISHED, FAILED }
    private final DeathInspection.Profile profile;
    private int age, stalled, highWater, attempts;
    private boolean baseAttempted;

    DeathProgress(DeathInspection.Profile profile) { this.profile = profile; }

    private static final int STALL_TICKS = 200;
    private boolean customProgress;

    Step observe(boolean indexed, boolean removed, boolean committed, boolean lootStarted, int deathTime) {
        return observe(indexed, removed, committed, lootStarted, deathTime, false);
    }

    Step observe(boolean indexed, boolean removed, boolean committed, boolean lootStarted, int deathTime,
                 boolean animationAdvanced) {
        if (!indexed) return Step.FINISHED;
        age++;
        if (attempts > 0 || removed) return removal(true);
        customProgress |= animationAdvanced;
        if (deathTime > highWater || animationAdvanced) {
            highWater = Math.max(highWater, deathTime);
            stalled = 0;
        } else {
            stalled++;
        }
        boolean waitingForAnimation = customProgress || profile.animation() || profile.deferredDeath() || profile.incomplete();
        if (!committed && !lootStarted && !baseAttempted) {
            // Vanilla tickDeath can reach 20 and unlink an entity whose die() never reached super.
            // Only an actual custom animation may own settlement beyond that point.
            int delay = profile.restoresLife() ? 1 : profile.guardedDeath() ? 2 : profile.customDeath() ? 5 : 1;
            // 自定义死亡回调可能先倒计时，再开始推动原版计时。只计算连续停滞时间。
            if (waitingForAnimation ? stalled < STALL_TICKS : age < delay) return Step.WAIT;
            baseAttempted = true;
            stalled = 0;
            return Step.BASE_DEATH;
        }
        // A rejected vanilla removal otherwise keeps incrementing deathTime forever.
        if (!waitingForAnimation && deathTime >= 20 && profile.customRemoval())
            return removal(profile.guardedRemoval());
        int grace = waitingForAnimation ? STALL_TICKS : profile.alternateLife() ? 5 : 24;
        if (stalled >= (committed || lootStarted ? grace : 5)) return removal(false);
        return Step.WAIT;
    }

    private Step removal(boolean direct) {
        if (++attempts > 3) return Step.FAILED;
        return direct ? Step.UNLINK : Step.REMOVE;
    }
}
