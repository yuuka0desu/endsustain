package com.endsustain.network;

import com.endsustain.EndSustain;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

public final class EndSustainNetwork {
    private static final String VERSION = "4";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(EndSustain.MOD_ID, "main"), () -> VERSION, VERSION::equals, VERSION::equals);

    private EndSustainNetwork() {}

    public static void register() {
        CHANNEL.registerMessage(0, EnvironmentPacket.class, EnvironmentPacket::encode,
                EnvironmentPacket::decode, EnvironmentPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, FinalePathRequestPacket.class, FinalePathRequestPacket::encode,
                FinalePathRequestPacket::decode, FinalePathRequestPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(2, FinalePathDataPacket.class, FinalePathDataPacket::encode,
                FinalePathDataPacket::decode, FinalePathDataPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(3, FinaleSkillTriggerPacket.class, FinaleSkillTriggerPacket::encode,
                FinaleSkillTriggerPacket::decode, FinaleSkillTriggerPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(4, TidalTentacleTogglePacket.class, TidalTentacleTogglePacket::encode,
                TidalTentacleTogglePacket::decode, TidalTentacleTogglePacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(5, ThornSpikePacket.class, ThornSpikePacket::encode,
                ThornSpikePacket::decode, ThornSpikePacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(6, ScreenTearPacket.class, ScreenTearPacket::encode,
                ScreenTearPacket::decode, ScreenTearPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        // Protocol 2 retires IDs 7-10; never reassign them.
        CHANNEL.registerMessage(11, MusicTrackPacket.class, MusicTrackPacket::encode,
                MusicTrackPacket::decode, MusicTrackPacket::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(12, UltimatePacket.class, UltimatePacket::encode,
                UltimatePacket::decode, UltimatePacket::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(13, GuideRequest.class, GuideRequest::encode, GuideRequest::decode,
                GuideRequest::handle, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(14, GuideData.class, GuideData::encode, GuideData::decode,
                GuideData::handle, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static void requestGuide(com.endsustain.assistant.GuideService.Action action, String key,
                                    double value, net.minecraft.nbt.CompoundTag filter) {
        CHANNEL.sendToServer(new GuideRequest(action, key, value, filter));
    }

    /** Prefix also prevents an older server treating a preview request as an immediate craft. */
    public static String previewGuide(ResourceLocation target, int batches, net.minecraft.nbt.CompoundTag filter) {
        String key = java.util.UUID.randomUUID() + "|" + target;
        if (key.length() > 256) return "";
        requestGuide(com.endsustain.assistant.GuideService.Action.CRAFT, key, batches, filter);
        return key;
    }

    public static void sendGuide(ServerPlayer player, net.minecraft.nbt.CompoundTag data) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new GuideData(data));
    }

    private record GuideRequest(com.endsustain.assistant.GuideService.Action action, String key,
                                double value, net.minecraft.nbt.CompoundTag filter) {
        static void encode(GuideRequest p, FriendlyByteBuf b) {
            b.writeEnum(p.action); b.writeUtf(p.key, 256); b.writeDouble(p.value); b.writeNbt(p.filter);
        }
        static GuideRequest decode(FriendlyByteBuf b) {
            return new GuideRequest(b.readEnum(com.endsustain.assistant.GuideService.Action.class),
                    b.readUtf(256), b.readDouble(), b.readNbt(new net.minecraft.nbt.NbtAccounter(32768L)));
        }
        static void handle(GuideRequest p, Supplier<NetworkEvent.Context> supplier) {
            var ctx = supplier.get();
            ctx.enqueueWork(() -> {
                var player = ctx.getSender();
                if (player != null) com.endsustain.assistant.GuideService.handle(player, p.action, p.key, p.value, p.filter);
            });
            ctx.setPacketHandled(true);
        }
    }

    private record GuideData(net.minecraft.nbt.CompoundTag data) {
        static void encode(GuideData p, FriendlyByteBuf b) { b.writeNbt(p.data); }
        static GuideData decode(FriendlyByteBuf b) { return new GuideData(b.readNbt()); }
        static void handle(GuideData p, Supplier<NetworkEvent.Context> supplier) {
            var ctx = supplier.get();
            ctx.enqueueWork(() -> { if (p.data != null) ClientPacketGate.guide(p.data); });
            ctx.setPacketHandled(true);
        }
    }

    public static void ultimate(ServerPlayer player,int bossId,int mode,int ticks) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),new UltimatePacket(bossId,mode,ticks));
    }
    private record UltimatePacket(int bossId,int mode,int ticks) {
        static void encode(UltimatePacket packet,FriendlyByteBuf buf) {
            buf.writeVarInt(packet.bossId); buf.writeByte(packet.mode); buf.writeVarInt(packet.ticks);
        }
        static UltimatePacket decode(FriendlyByteBuf buf) {
            return new UltimatePacket(buf.readVarInt(),buf.readUnsignedByte(),Math.max(0,Math.min(60,buf.readVarInt())));
        }
        static void handle(UltimatePacket packet,Supplier<NetworkEvent.Context> context) {
            var ctx=context.get();
            ctx.enqueueWork(() -> ClientPacketGate.ultimate(packet.bossId, packet.mode, packet.ticks));
            ctx.setPacketHandled(true);
        }
    }

    public static void broadcastEnvironment(MinecraftServer server, boolean active) {
        CHANNEL.send(PacketDistributor.ALL.noArg(), new EnvironmentPacket(active));
    }

    public static void sendEnvironment(ServerPlayer player, boolean active) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new EnvironmentPacket(active));
    }

    public static void requestFinalePath() { CHANNEL.sendToServer(new FinalePathRequestPacket()); }
    public static void triggerFinaleSkill(int skill) { CHANNEL.sendToServer(new FinaleSkillTriggerPacket(skill)); }
    public static void toggleTidalTentacles() { CHANNEL.sendToServer(new TidalTentacleTogglePacket()); }

    public static void sendScreenTear(ServerLevel level, net.minecraft.world.phys.Vec3 center,
                                      double radius, int durationTicks) {
        CHANNEL.send(PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                center.x, center.y, center.z, radius, level.dimension())),
                new ScreenTearPacket(durationTicks));
    }

    /** Legacy void-weapon calls now have a visual-only response. */
    public static void annihilate(ServerPlayer target) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> target),new ScreenTearPacket(8));
    }

    public static int annihilateNearby(ServerPlayer caster) {
        int hit = 0;
        for (ServerPlayer player : caster.serverLevel().players()) {
            if (player != caster && player.isAlive() && !player.isSpectator() && player.distanceToSqr(caster)<=32*32) {
                annihilate(player);
                hit++;
            }
        }
        return hit;
    }

    /**
     * 下发战斗音乐轨状态。周期性重复包仅续期客户端心跳；同轨状态不会重播。
     */
    public static void sendMusicTrack(ServerPlayer player, int trackOrdinal) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new MusicTrackPacket(trackOrdinal));
    }

    /**
     * 音乐轨切换包。
     *
     * <p>{@code trackOrdinal} 对应 {@code FinaleMusicState.Track} 的序号。
     * 不携带播放偏移——Minecraft 的声音系统没有 seek 能力，
     * 中途加入的玩家从曲目起点开始，一致性由服务端统一切换时刻保证。
     */
    public record MusicTrackPacket(int trackOrdinal) {
        static void encode(MusicTrackPacket packet, FriendlyByteBuf buffer) {
            buffer.writeVarInt(packet.trackOrdinal);
        }

        static MusicTrackPacket decode(FriendlyByteBuf buffer) {
            return new MusicTrackPacket(Math.max(0, buffer.readVarInt()));
        }

        static void handle(MusicTrackPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            // 经客户端网关分发：公共网络类不直接引用 client.*（专用服务器安全）
            context.enqueueWork(() -> ClientPacketGate.musicTrack(packet.trackOrdinal));
            context.setPacketHandled(true);
        }
    }

    public record ScreenTearPacket(int durationTicks) {
        static void encode(ScreenTearPacket packet, FriendlyByteBuf buffer) {
            buffer.writeVarInt(packet.durationTicks);
        }

        static ScreenTearPacket decode(FriendlyByteBuf buffer) {
            return new ScreenTearPacket(Math.min(100, Math.max(1, buffer.readVarInt())));
        }

        static void handle(ScreenTearPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.enqueueWork(() -> ClientPacketGate.screenTear(packet.durationTicks));
            context.setPacketHandled(true);
        }
    }

    public static void sendThornSpikes(ServerLevel level, List<BlockPos> positions) {
        if (positions.isEmpty()) return;
        BlockPos center = positions.get(0);
        CHANNEL.send(PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                center.getX() + 0.5D, center.getY() + 0.5D, center.getZ() + 0.5D,
                96.0D, level.dimension())), new ThornSpikePacket(List.copyOf(positions)));
    }

    public record ThornSpikePacket(List<BlockPos> positions) {
        static void encode(ThornSpikePacket packet, FriendlyByteBuf buffer) {
            buffer.writeVarInt(packet.positions.size());
            packet.positions.forEach(buffer::writeBlockPos);
        }

        static ThornSpikePacket decode(FriendlyByteBuf buffer) {
            int size = Math.min(64, Math.max(0, buffer.readVarInt()));
            List<BlockPos> positions = new ArrayList<>(size);
            for (int i = 0; i < size; i++) positions.add(buffer.readBlockPos());
            return new ThornSpikePacket(positions);
        }

        static void handle(ThornSpikePacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.enqueueWork(() -> ClientPacketGate.thorns(packet.positions));
            context.setPacketHandled(true);
        }
    }

    public record TidalTentacleTogglePacket() {
        static void encode(TidalTentacleTogglePacket packet, FriendlyByteBuf buffer) {}
        static TidalTentacleTogglePacket decode(FriendlyByteBuf buffer) { return new TidalTentacleTogglePacket(); }
        static void handle(TidalTentacleTogglePacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.enqueueWork(() -> {
                ServerPlayer player = context.getSender();
                if (player != null && !com.endsustain.combat.TimeStopManager.isFrozen(player)) com.endsustain.progress.FinaleActiveSkills.toggleTidalTentacles(player);
            });
            context.setPacketHandled(true);
        }
    }

    public record FinaleSkillTriggerPacket(int skill) {
        static void encode(FinaleSkillTriggerPacket packet, FriendlyByteBuf buffer) { buffer.writeVarInt(packet.skill); }
        static FinaleSkillTriggerPacket decode(FriendlyByteBuf buffer) { return new FinaleSkillTriggerPacket(buffer.readVarInt()); }
        static void handle(FinaleSkillTriggerPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.enqueueWork(() -> {
                ServerPlayer player = context.getSender();
                if (player != null && !com.endsustain.combat.TimeStopManager.isFrozen(player)) com.endsustain.progress.FinaleActiveSkills.trigger(player, packet.skill);
            });
            context.setPacketHandled(true);
        }
    }

    public record FinalePathRequestPacket() {
        static void encode(FinalePathRequestPacket packet, FriendlyByteBuf buffer) {}
        static FinalePathRequestPacket decode(FriendlyByteBuf buffer) { return new FinalePathRequestPacket(); }
        static void handle(FinalePathRequestPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.enqueueWork(() -> {
                ServerPlayer player = context.getSender();
                if (player == null) return;
                boolean allowed = com.endsustain.progress.FinalePathProgress.isWearingSmallZhanjiang(player);
                if (allowed) com.endsustain.progress.FinalePathProgress.scanInventory(player);
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new FinalePathDataPacket(
                        allowed,
                        allowed ? com.endsustain.progress.FinalePathProgress.storyMask(player) : 0,
                        player.getPersistentData().getInt(com.endsustain.progress.FinalePathProgress.WITNESS),
                        player.getPersistentData().getInt(com.endsustain.progress.FinalePathProgress.TIER)));
            });
            context.setPacketHandled(true);
        }
    }

    public record FinalePathDataPacket(boolean allowed, int storyMask, int witnessMask, int tier) {
        static void encode(FinalePathDataPacket p, FriendlyByteBuf b) {
            b.writeBoolean(p.allowed); b.writeVarInt(p.storyMask); b.writeVarInt(p.witnessMask); b.writeVarInt(p.tier);
        }
        static FinalePathDataPacket decode(FriendlyByteBuf b) {
            return new FinalePathDataPacket(b.readBoolean(), b.readVarInt(), b.readVarInt(), b.readVarInt());
        }
        static void handle(FinalePathDataPacket p, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.enqueueWork(() -> ClientPacketGate.path(p.allowed, p.storyMask, p.witnessMask, p.tier));
            context.setPacketHandled(true);
        }
    }

    public record EnvironmentPacket(boolean active) {
        static void encode(EnvironmentPacket packet, FriendlyByteBuf buffer) {
            buffer.writeBoolean(packet.active);
        }

        static EnvironmentPacket decode(FriendlyByteBuf buffer) {
            return new EnvironmentPacket(buffer.readBoolean());
        }

        static void handle(EnvironmentPacket packet, Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            context.enqueueWork(() -> ClientPacketGate.environment(packet.active));
            context.setPacketHandled(true);
        }
    }
}
