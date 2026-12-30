package com.endsustain.network;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;

/**
 * 客户端包处理网关。
 *
 * <p>公共网络层不得直接引用 {@code com.endsustain.client.*}——专用服务器在类解析阶段
 * 会因缺少客户端类而失败。本类位于公共 {@code network} 包内，且<b>不 import 任何客户端类型</b>，
 * 通过 {@link DistExecutor#unsafeRunWhenOn} 把客户端调用延迟到运行时解析：
 * 专用服务器上 lambda 体永不执行，客户端类也不会被加载。
 *
 * <p>用法约定：所有 PLAY_TO_CLIENT 包的 handler 只调本类的静态方法，
 * 不直接触碰 {@code client.*}。
 */
public final class ClientPacketGate {

    private ClientPacketGate() {}

    public static void guide(net.minecraft.nbt.CompoundTag data) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.endsustain.client.screen.GuideScreen.receive(data));
    }

    public static void path(boolean allowed, int story, int witness, int tier) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.endsustain.client.FinalePathClientState.receive(allowed, story, witness, tier));
    }

    public static void ultimate(int bossId, int mode, int ticks) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.endsustain.client.FinalePresenceEffects.ultimate(bossId, mode, ticks));
    }

    public static void environment(boolean active) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.endsustain.client.FinalePresenceEffects.setGlobalEnvironmentActive(active));
    }

    public static void screenTear(int ticks) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.endsustain.client.FinaleWeatherEvents.startScreenTear(ticks));
    }

    public static void thorns(java.util.List<net.minecraft.core.BlockPos> positions) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.endsustain.client.FinaleWeatherEvents.addThornSpikes(positions));
    }

    public static void musicTrack(int trackOrdinal) {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.endsustain.client.music.FinaleMusicPlayer.receive(trackOrdinal));
    }
}
