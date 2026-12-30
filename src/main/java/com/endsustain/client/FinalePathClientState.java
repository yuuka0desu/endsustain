package com.endsustain.client;

import com.endsustain.client.screen.FinalePathScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** The response belongs to the open book, not to a process-wide cache of the last player. */
public final class FinalePathClientState {
    private FinalePathClientState() {}

    public static void openPending() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.level != null && !(mc.screen instanceof FinalePathScreen)) {
            mc.setScreen(new FinalePathScreen());
        }
    }

    public static void receive(boolean allowed, int story, int witness, int skillTier) {
        Minecraft mc = Minecraft.getInstance();
        // The player may have closed the waiting screen, respawned or left the server.
        if (!(mc.screen instanceof FinalePathScreen book) || !book.isCurrentPlayer()) return;
        if (!allowed) {
            mc.setScreen(null);
            mc.player.displayClientMessage(Component.translatable("message.endsustain.finale_path_requires_guide"), true);
            return;
        }
        book.receive(story & 0x7FF, witness & 0x3F, Math.max(0, Math.min(6, skillTier)));
    }
}
