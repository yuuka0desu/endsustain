package com.endsustain.combat;

import net.minecraft.network.syncher.EntityDataAccessor;

/** 同步表只在一次生命读取期间采样；探针不改写任何候选值。 */
public interface TerminalDataAccess {
    EntityDataAccessor<Float> endsustain$healthSlot();
    void endsustain$observeAnimation(boolean active);
    boolean endsustain$takeProgress();

    final class Read<T> {
        private T candidate;
        private float value;
        private boolean ambiguous;

        public void record(T key, float sample) {
            if (candidate != null && candidate != key) ambiguous = true;
            candidate = key;
            value = sample;
        }

        public T resolve(float health) {
            return !ambiguous && Float.isFinite(health) && health > 0 && health == value ? candidate : null;
        }
    }
}
