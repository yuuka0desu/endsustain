package com.endsustain.client.screen;

import com.endsustain.client.FinalePathKeyHandler;
import com.endsustain.client.FinaleStoryData;
import com.endsustain.progress.FinalePathProgress;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.registries.ForgeRegistries;
import org.lwjgl.glfw.GLFW;

public class FinalePathScreen extends Screen {
    private static final ResourceLocation ATLAS = new ResourceLocation("endsustain", "textures/gui/finale_codex.png");
    private final LocalPlayer owner = Minecraft.getInstance().player;
    private final ItemStack[] icons = new ItemStack[BookPage.SKILLS.length];
    private final Canvas canvas = new Canvas();
    private final FinaleBook book;
    private float scale;
    private int ticks;

    public FinalePathScreen() {
        super(Component.translatable("screen.endsustain.finale_path"));
        book = new FinaleBook(canvas, title.getString());
    }

    public boolean isCurrentPlayer() {
        return owner != null && minecraft != null && minecraft.player == owner && minecraft.level == owner.level();
    }

    private static String binding(KeyMapping key) {
        if (key.isUnbound()) return "未绑定";
        String name = key.getTranslatedKeyMessage().getString();
        return name.length() == 1 ? name + "键" : name;
    }

    public void receive(int story, int witness, int tier) {
        BookPage.Skill[] skills = new BookPage.Skill[icons.length];
        for (int i = 0; i < icons.length; ++i) {
            var drop = FinalePathProgress.SKILL_DROPS[i];
            var boss = FinalePathProgress.SKILL_BOSSES[i];
            var item = ForgeRegistries.ITEMS.getValue(drop);
            var type = ForgeRegistries.ENTITY_TYPES.getValue(boss);
            boolean missing = item == null || item == Items.AIR;
            icons[i] = missing ? ItemStack.EMPTY : new ItemStack(item);
            skills[i] = new BookPage.Skill(binding(FinalePathKeyHandler.SKILLS[i]),
                    missing ? drop.toString() : icons[i].getHoverName().getString(),
                    type == null ? boss.toString() : type.getDescription().getString(), missing);
        }
        book.sync(new BookPage.Progress(story, witness, tier, FinaleStoryData::get, skills,
                binding(FinalePathKeyHandler.TIDAL_TENTACLE_TOGGLE)));
    }

    @Override protected void init() {
        // Vanilla GUI scale is already applied. Downscale only below the single-leaf minimum.
        int pageHeight = Math.max(1, height - 24);
        scale = Math.min(1F, Math.min((float) Math.max(1, width) / FinaleBook.MIN_WIDTH,
                (float) pageHeight / FinaleBook.MIN_HEIGHT));
        book.resize(Math.max(FinaleBook.MIN_WIDTH, (int) (width / scale)),
                Math.max(FinaleBook.MIN_HEIGHT, (int) (pageHeight / scale)));
        int y = Math.min(height - 23, (pageHeight + 352) / 2);
        int w = Math.min(92, (width - 12) / 3);
        String[] labels = {"属性调节", "自动合成", "压缩饼干"};
        for (int i = 0; i < labels.length; i++) {
            final int tab = i;
            addRenderableWidget(net.minecraft.client.gui.components.Button.builder(Component.literal(labels[i]), b -> {
                if (!book.ready()) return;
                if (tab == 0) GuideAttributesScreen.openPanel(this);
                else minecraft.setScreen(new GuideScreen(this, tab == 2, ItemStack.EMPTY));
            }).bounds((width - w) / 2 + (i - 1) * (w + 3), y, w, 20).build());
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void tick() {
        if (!isCurrentPlayer()) onClose();
        ++ticks;
    }

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        renderBackground(g);
        if (!isCurrentPlayer()) return;
        canvas.g = g;
        g.pose().pushPose();
        String tooltip;
        try {
            g.pose().scale(scale, scale, 1F);
            tooltip = book.render(mouseX / scale, mouseY / scale, ticks);
        } finally {
            g.pose().popPose();
            canvas.g = null;
        }
        super.render(g, mouseX, mouseY, partial);
        if (tooltip != null) g.renderTooltip(font, font.split(Component.literal(tooltip), Math.max(36, width - 36)), mouseX, mouseY);
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT && book.back()) return true;
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseClicked(mx, my, button);
        if (book.closeAt(mx / scale, my / scale)) {
            onClose();
            return true;
        }
        return book.click(mx / scale, my / scale) || super.mouseClicked(mx, my, button);
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && book.release()) return true;
        return super.mouseReleased(mx, my, button);
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && book.drag(my / scale)) return true;
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override public boolean mouseScrolled(double mx, double my, double delta) {
        return book.wheel(mx / scale, my / scale, delta) || super.mouseScrolled(mx, my, delta);
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE && book.back()) return true;
        if (book.ready()) {
            switch (key) {
                case GLFW.GLFW_KEY_TAB -> book.toggleTab();
                case GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_UP -> book.select(-1);
                case GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_DOWN -> book.select(1);
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> book.enter();
                case GLFW.GLFW_KEY_PAGE_UP -> book.turn(-1);
                case GLFW.GLFW_KEY_PAGE_DOWN, GLFW.GLFW_KEY_SPACE -> book.turn(1);
                case GLFW.GLFW_KEY_HOME -> book.boundary(false);
                case GLFW.GLFW_KEY_END -> book.boundary(true);
                case GLFW.GLFW_KEY_BACKSPACE -> book.back();
                default -> { return super.keyPressed(key, scan, modifiers); }
            }
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    private final class Canvas extends BookArt {
        private GuiGraphics g;

        @Override void blit(int x, int y, int u, int v, int w, int h) {
            g.blit(ATLAS, x, y, u, v, w, h, 512, 256);
        }
        @Override void clip(Box b) {
            // In 1.20.1 scissoring takes screen coordinates, not the current PoseStack.
            g.enableScissor(Math.round(b.x() * scale), Math.round(b.y() * scale),
                    Math.round(b.right() * scale), Math.round(b.bottom() * scale));
        }
        @Override void unclip() { g.disableScissor(); }
        @Override int width(String s) { return font.width(s); }
        @Override String fit(String s, int w) { return font.plainSubstrByWidth(s, Math.max(0, w)); }
        @Override void text(String s, int x, int y, int color) { g.drawString(font, s, x, y, color, false); }
        @Override void item(int i, int x, int y) { g.renderItem(icons[i], x, y); }
    }
}
