package com.endsustain.combat;

/** A positive timer is not proof of a death transaction, nor is a removal flag proof of unlinking. */
final class DeathProgress {
    enum Step { WAIT, BASE_DEATH, REMOVE, UNLINK, FINISHED, FAILED }
    private final DeathInspection.Profile profile;
    private int age, stalled, highWater, attempts;
    private boolean baseAttempted;

    DeathProgress(DeathInspection.Profile profile) { this.profile = profile; }

    Step observe(boolean indexed, boolean removed, boolean committed, boolean lootStarted, int deathTime) {
        if (!indexed) return Step.FINISHED;
        age++;
        if (attempts > 0 || removed) return removal(true);
        if (deathTime > highWater) {
            highWater = deathTime;
            stalled = 0;
        } else {
            stalled++;
        }
        boolean waitingForAnimation = profile.animation() || profile.deferredDeath() || profile.incomplete();
        if (!committed && !lootStarted && !baseAttempted) {
            // Vanilla tickDeath can reach 20 and unlink an entity whose die() never reached super.
            // Only an actual custom animation may own settlement beyond that point.
            int delay = profile.restoresLife() ? 1 : profile.guardedDeath() ? 2 : profile.customDeath() ? 5 : 1;
            boolean giveTime = profile.deferredDeath() || profile.animation() && (profile.incomplete()
                    || highWater > 0 || !profile.guardedDeath());
            if (age < 1200 && (giveTime ? stalled < 100 : age < delay)) return Step.WAIT;
            baseAttempted = true;
            stalled = 0;
            return Step.BASE_DEATH;
        }
        if (age >= 1200) return removal(false);
        // A rejected vanilla removal otherwise keeps incrementing deathTime forever.
        if (!profile.animation() && !profile.deferredDeath() && deathTime >= 20 && profile.customRemoval())
            return removal(profile.guardedRemoval());
        int grace = waitingForAnimation ? 100 : profile.alternateLife() ? 5 : 24;
        if (stalled >= (committed || lootStarted ? grace : 5)) return removal(false);
        return Step.WAIT;
    }

    private Step removal(boolean direct) {
        if (++attempts > 3) return Step.FAILED;
        return direct ? Step.UNLINK : Step.REMOVE;
    }
}
