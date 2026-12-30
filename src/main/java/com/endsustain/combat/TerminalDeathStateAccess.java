package com.endsustain.combat;

import net.minecraft.world.damagesource.DamageSource;

public interface TerminalDeathStateAccess {
    boolean endsustain$isTerminal();
    void endsustain$setTerminal(boolean enabled);
    boolean endsustain$deathTransactionStarted();
    void endsustain$zeroTerminalHealth();
    void endsustain$setTerminalSource(DamageSource source);
    boolean endsustain$terminalLootStarted();
    boolean endsustain$terminalEventStarted();
    void endsustain$enterTerminalEvent();
    void endsustain$runBaseDeath(DamageSource source);
    void endsustain$watchPrematureDeath();
    boolean endsustain$prematureDeath();

    /** 只属于命中的旧玩家实例，重生时不复制。 */
    boolean endsustain$isStarfallDeath();
    void endsustain$beginStarfallDeath(DamageSource source);

    /** Direct, non-persistent boss damage. The value is an amount, never a replacement HP. */
    boolean endsustain$deductHealth(DamageSource source, float amount);
    boolean endsustain$rejectRestore(int dataId, float value);
}
