package com.endsustain.entity.boss;

import java.util.List;
import com.endsustain.entity.boss.FinalePattern.Zone;
import static com.endsustain.entity.boss.FinaleSkill.*;

/** Fixed for one cast. Authored frames stay integral; a world tick can contain two of them. */
public record FinaleTempo(int percent) {
    public static final FinaleTempo NORMAL = new FinaleTempo(100);

    public FinaleTempo {
        percent = Math.max(100, Math.min(175, percent));
    }

    static FinaleTempo forSkill(FinaleSkill skill, int phase) {
        int stage = Math.max(0, Math.min(2, phase));
        return new FinaleTempo(skill.melee() ? 125 + 25 * stage : 100 + 20 * stage);
    }

    /** First world tick on which the specified frame is due. */
    int ticks(int frame) { return (frame * 100 + percent - 1) / percent; }
    int through(int elapsed) { return (int)(Math.max(0L, elapsed) * percent / 100); }
    int first(int elapsed) { return through(elapsed - 1) + 1; }
    int gap() { return Math.round(600f / percent); }
    int branchTicks(int frames) { return ticks(WINDUP + frames) - ticks(WINDUP); }

    // Pin release/contact frames even if the same world tick also advanced into recovery.
    int pose(int state, int elapsed, List<Zone> zones) {
        int first = first(elapsed), last = through(elapsed);
        int frame = poseTick(state, first);
        if (first < last && contact(state, frame, zones)) return frame;
        return poseTick(state, last);
    }

    float interpolate(int state, int elapsed, List<Zone> zones, float progress) {
        int frame = pose(state, elapsed, zones);
        return frame + (pose(state, elapsed + 1, zones) - frame) * Math.max(0, Math.min(1, progress));
    }

    static boolean contact(int state, int frame, List<Zone> zones) {
        if (state == THROW) return frame == RELEASE;
        if (state == CLEAVE) return frame == SLASH;
        if (state == CROSSBOW.id) return CROSSBOW.fires(frame);
        if (state == RAPID) return BARRAGE.fires(frame);
        if (state >= BLACK_HOLE.id) return frame == SPELL_START;
        if (bladeStrike(state, frame)) return true;
        for (Zone zone : zones) if (zone.start() == frame || zone.end() == frame) return true;
        return false;
    }
}
