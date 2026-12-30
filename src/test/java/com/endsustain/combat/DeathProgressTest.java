package com.endsustain.combat;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import static com.endsustain.combat.DeathProgress.Step.*;

public final class DeathProgressTest {
    private static int checks;
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("death transition " + checks);
        checks++;
    }

    // Never instantiate a game object. The scanner must read bytecode without executing helpers.
    static class Base {
        boolean dead;
        void die(DamageSource source) {}
        void remove(Entity.RemovalReason reason) {}
        void setHealth(float value) {}
    }
    static class Delegates extends Base {
        @Override void die(DamageSource source) { super.die(source); }
        @Override void remove(Entity.RemovalReason reason) { super.remove(reason); }
    }
    static class Restorer {
        static { if (checks >= 0) throw new AssertionError("helper was initialized"); }
        static boolean apply(Protected target) { target.setHealth(100); return true; }
        static boolean apply(Base target) { return false; }
    }
    static class Protected extends Base {
        @Override void die(DamageSource source) {
            if (Restorer.apply(this)) { dead = true; return; }
            super.die(source);
        }
        @Override void remove(Entity.RemovalReason reason) { if (!dead) super.remove(reason); }
    }
    static class Inherits extends Protected {}
    static class Animated extends Base {
        @Override void die(DamageSource source) {}
        void tickDeath() { finish(); }
        void finish() { super.die(null); }
    }
    static class Mapped extends Base {
        void m_6667_(DamageSource source) {}
        float m_21223_() { return 1; }
        void tickDeath(int unrelated) {}
    }
    private static DeathInspection.Profile inspect(Class<?> type) {
        var profile = DeathInspection.inspect(type, Base.class);
        check(!profile.incomplete());
        return profile;
    }
    public static void main(String[] args) {
        var ordinary = inspect(Base.class);
        var delegate = inspect(Delegates.class);
        var guarded = inspect(Inherits.class);
        var animation = inspect(Animated.class);
        var mapped = inspect(Mapped.class);
        check(delegate.customDeath() && !delegate.guardedDeath() && !delegate.guardedRemoval());
        check(guarded.guardedDeath() && guarded.premarksDead() && guarded.guardedRemoval());
        check(guarded.restoresLife() && guarded.helpers() == 1);
        check(animation.animation() && animation.deferredDeath());
        check(mapped.guardedDeath() && mapped.alternateLife() && !mapped.animation());
        check(DeathInspection.of(Protected.class) == DeathInspection.of(Protected.class));
        var vanilla = new DeathProgress(ordinary);
        for (int i=0; i<20; i++) check(vanilla.observe(true, false, true, true, i) == WAIT);
        check(vanilla.observe(false, true, true, true, 20) == FINISHED);
        var blocked = new DeathProgress(delegate);
        for (int i=0; i<4; i++) check(blocked.observe(true, false, false, false, i) == WAIT);
        check(blocked.observe(true, false, false, false, 4) == BASE_DEATH);
        for (int i=0; i<4; i++) check(blocked.observe(true, false, false, false, 4) == WAIT);
        check(blocked.observe(true, false, false, false, 4) == REMOVE);
        check(blocked.observe(true, false, false, false, 4) == UNLINK);
        check(blocked.observe(false, false, false, false, 4) == FINISHED);
        var restore = new DeathProgress(guarded);
        check(restore.observe(true, false, false, false, 1) == BASE_DEATH);
        for (int i=2; i<20; i++) check(restore.observe(true, false, true, true, i) == WAIT);
        check(restore.observe(true, false, true, true, 20) == UNLINK);
        var stale = new DeathProgress(ordinary);
        for (int i=0; i<3; i++) check(stale.observe(true, true, true, true, 20) == UNLINK);
        check(stale.observe(true, true, true, true, 20) == FAILED);
        for (boolean dead : new boolean[]{false, true}) {
            var loot = new DeathProgress(animation);
            for (int i=1; i<=300; i++) check(loot.observe(true, false, dead, true, i) == WAIT);
            for (int i=1; i<200; i++) check(loot.observe(true, false, dead, true, 300) == WAIT);
            check(loot.observe(true, false, dead, true, 300) == REMOVE);
        }
        var stalled = new DeathProgress(ordinary);
        for (int i=0; i<23; i++) check(stalled.observe(true, false, true, false, 0) == WAIT);
        check(stalled.observe(true, false, true, false, 0) == REMOVE);
        var longDeath = new DeathProgress(animation);
        for (int i=1; i<=1600; i++) check(longDeath.observe(true, false, false, false, i) == WAIT);
        check(longDeath.observe(false, true, true, true, 1601) == FINISHED);
        var countdown = new DeathProgress(animation);
        for (int i=0; i<760; i++) check(countdown.observe(true, false, false, false, 0, true) == WAIT);
        for (int i=1; i<200; i++) check(countdown.observe(true, false, false, false, 0) == WAIT);
        check(countdown.observe(true, false, false, false, 0) == BASE_DEATH);
        for (int i=1; i<200; i++) check(countdown.observe(true, false, true, true, 0) == WAIT);
        check(countdown.observe(true, false, true, true, 0) == REMOVE);
        var read = new TerminalDataAccess.Read<Object>();
        Object slot = new Object();
        check(read.resolve(10) == null);
        read.record(slot, 10);
        read.record(slot, 10);
        check(read.resolve(10) == slot);
        check(read.resolve(11) == null);
        check(read.resolve(Float.NaN) == null);
        read.record(new Object(), 10);
        check(read.resolve(10) == null);
        System.out.println("Terminal death checks: " + checks);
    }
}
