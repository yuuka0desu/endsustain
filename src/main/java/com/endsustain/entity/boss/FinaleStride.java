package com.endsustain.entity.boss;

/** Sampled once per client tick, never from a render pass. Short interpolation gaps are not stops. */
final class FinaleStride {
    enum Pace { STILL, WALK, RUN }
    private Pace pace = Pace.STILL;
    private int gaps, changeTicks;
    private double speed, phase, step;

    void tick(double distance, boolean grounded, boolean locked) {
        phase = (phase + step) % 1;
        if (locked || distance > 1.5 || !Double.isFinite(distance)) {
            stop();
            return;
        }
        if (!grounded || distance < .006) {
            if (++gaps >= 4) stop();
            else step *= .78;
            return;
        }
        gaps = 0;
        speed = speed == 0 ? distance : speed + .32 * (distance-speed);
        if (pace == Pace.STILL) pace = speed > .19 ? Pace.RUN : Pace.WALK;
        boolean change = pace == Pace.RUN ? speed < .115 : speed > .19;
        changeTicks = change ? changeTicks+1 : 0;
        if (changeTicks >= 5) {
            pace = pace == Pace.RUN ? Pace.WALK : Pace.RUN;
            changeTicks = 0;
        }
        double target = Math.min(.16, speed / (pace == Pace.RUN ? 2.25 : 1.45));
        step += .45 * (target-step);
    }
    private void stop() {
        pace = Pace.STILL;
        changeTicks = gaps = 0;
        step = speed = 0;
    }
    Pace pace() { return pace; }
    double phase(double partial) { return (phase + step * Math.max(0,Math.min(1,partial))) % 1; }
}
