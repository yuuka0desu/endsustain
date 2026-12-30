package com.endsustain.entity.boss;

/** One synchronous vanilla die() invocation. Never reconstructed from an entity tag or an event. */
final class FinaleSettlement {
    private final Thread owner=Thread.currentThread();
    private final Object source;
    private boolean death,loot,reward,score,experience,progress,delivery;
    boolean claimProgress() {
        if (!death || loot || progress || Thread.currentThread()!=owner) return false;
        progress=true;
        return true;
    }
    boolean enterDelivery() {
        if (!inLoot() || !reward || delivery) return false;
        delivery=true;
        return true;
    }

    FinaleSettlement(Object source) { this.source=java.util.Objects.requireNonNull(source); }
    boolean accepts(Object candidate) { return Thread.currentThread()==owner && candidate==source; }
    boolean inLoot() { return loot && Thread.currentThread()==owner; }
    boolean enterDeath() {
        if (death || Thread.currentThread()!=owner) return false;
        death=true;
        return true;
    }
    boolean enterLoot() {
        if (!death || loot || Thread.currentThread()!=owner) return false;
        loot=true;
        return true;
    }
    boolean claimScore() {
        if (!death || loot || score || Thread.currentThread()!=owner) return false;
        score=true;
        return true;
    }
    boolean claimReward() {
        if (!inLoot() || reward) return false;
        reward=true;
        return true;
    }
    boolean claimExperience() {
        if (!inLoot() || experience) return false;
        experience=true;
        return true;
    }
}
