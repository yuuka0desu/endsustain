package com.endsustain.client.screen;

import com.endsustain.EndSustain;
import com.endsustain.assistant.GuideService;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Polished, editable view over L2 Tabs' own configured attribute entries. */
@Mod.EventBusSubscriber(modid = EndSustain.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class GuideAttributesScreen extends Screen {
    private static final int INK = 0xFF24192D;
    private static final int MUTED = 0xFF9B8AA7;
    private static final int PLUM = 0xFF693C78;
    private static final int GOLD = 0xFFE2BE77;
    private static final int PANEL = 0xEE17121E;
    private static final int ROW = 0xCC29202F;
    private static final int TRACK = 0xFF49394F;
    private static final int GOOD = 0xFF9BD5AF;
    private static final int BAD = 0xFFFFA4A4;
    private static final int ROW_HEIGHT = 58;
    private static final String SNAPSHOT_KEY = "attributes";
    private static final DecimalFormat NUMBER = new DecimalFormat("0.###", DecimalFormatSymbols.getInstance(Locale.ROOT));
    private final Screen parent;
    private final List<Entry> entries = new ArrayList<>();
    private final Map<Integer, EditBox> inputs = new HashMap<>();
    private String message = "正在读取服务器属性……";
    private boolean available;
    private boolean fromL2;
    private int startIndex;
    private int visibleRows;
    private int panelX;
    private int panelY;
    private int panelWidth;
    private int panelHeight;
    private int listY;
    private int sliderX;
    private int sliderWidth;
    private int dragging = -1;
    private int selected = -1;
    private long tick;

    public GuideAttributesScreen(Screen parent) {
        super(Component.literal("小蘸酱 · 属性调节"));
        this.parent = parent;
    }

    /** Opens the server-backed L2 attribute view, returning to {@code parent} on close. */
    public static void open(Screen parent) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) return;
        GuideAttributesScreen screen = new GuideAttributesScreen(parent);
        minecraft.setScreen(screen);
        GuideService.attributes();
    }

    /** Receives a validated server snapshot through GuideService. */
    public static void receive(CompoundTag tag) {
        if (tag == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof GuideAttributesScreen screen) screen.applySnapshot(tag);
    }

    public boolean isCurrentPlayer() {
        return minecraft != null && minecraft.player != null && minecraft.level != null;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(770, Math.max(300, width - 28));
        panelHeight = Math.min(520, Math.max(150, height - 24));
        panelX = (width - panelWidth) / 2;
        panelY = (height - panelHeight) / 2;
        listY = panelY + 84;
        visibleRows = Math.max(1, Math.min(7, (panelHeight - 136) / ROW_HEIGHT));
        sliderX = panelX + Math.min(210, Math.max(132, panelWidth / 3));
        sliderWidth = Math.max(30, panelX + panelWidth - 158 - sliderX);
        startIndex = Math.min(startIndex, Math.max(0, entries.size() - visibleRows));
        rebuildGuideControls();
    }

    private void rebuildGuideControls() {
        clearWidgets();
        inputs.clear();
        addRenderableWidget(Button.builder(Component.literal("刷新"), button -> GuideService.attributes())
                .bounds(panelX + panelWidth - 132, panelY + 17, 48, 20).build());
        addRenderableWidget(Button.builder(Component.literal("全部恢复"), button -> restoreAll())
                .bounds(panelX + panelWidth - 78, panelY + 17, 68, 20).build());
        int footerY = panelY + panelHeight - 29;
        addRenderableWidget(Button.builder(Component.literal("‹"), button -> scroll(-1))
                .bounds(panelX + panelWidth - 120, footerY, 24, 20).build());
        addRenderableWidget(Button.builder(Component.literal("›"), button -> scroll(1))
                .bounds(panelX + panelWidth - 28, footerY, 24, 20).build());
        int end = Math.min(entries.size(), startIndex + visibleRows);
        for (int i = startIndex; i < end; i++) {
            int index = i;
            Entry entry = entries.get(index);
            int rowY = listY + (index - startIndex) * ROW_HEIGHT;
            EditBox input = new EditBox(font, panelX + panelWidth - 139, rowY + 17, 62, 20,
                    Component.literal("比例百分比"));
            input.setMaxLength(7); // 100.000 fits without scrolling the leading digits away.
            input.setFilter(text -> text.matches("[0-9]{0,3}(\\.[0-9]{0,3})?"));
            input.setValue(fmt(entry.ratio * 100.0D));
            input.setHint(Component.literal("100"));
            inputs.put(index, input);
            addRenderableWidget(input);
            addRenderableWidget(Button.builder(Component.literal("应用"), button -> applyInput(index))
                    .bounds(panelX + panelWidth - 70, rowY + 17, 54, 20).build());
        }
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void tick() {
        super.tick();
        tick++;
        if (!isCurrentPlayer()) {
            onClose();
            return;
        }
        if (GuideService.worn(minecraft.player).isEmpty()) {
            message = "小蘸酱已卸下，属性调节已清理。";
            onClose();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        graphics.fillGradient(0, 0, width, height, 0xD9110E18, 0xE6100D17);
        graphics.fill(panelX - 1, panelY - 1, panelX + panelWidth + 1, panelY + panelHeight + 1, GOLD);
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, PANEL);
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + 2, PLUM);
        graphics.drawString(font, "小蘸酱 · 属性调节", panelX + 18, panelY + 15, GOLD, false);
        String source = fromL2 ? "L2 属性目录" : "原版属性兼容模式";
        graphics.drawString(font, source, panelX + 18, panelY + 34, MUTED, false);
        graphics.drawString(font, "比例范围  0% — 100%", panelX + 18, panelY + 54, 0xFFD9C9E4, false);

        if (!available) {
            graphics.drawCenteredString(font, "请佩戴小蘸酱后使用属性调节", panelX + panelWidth / 2,
                    panelY + panelHeight / 2 - 7, 0xFFFFD5A6);
        } else if (entries.isEmpty()) {
            graphics.drawCenteredString(font, "当前没有可用属性", panelX + panelWidth / 2,
                    panelY + panelHeight / 2 - 7, 0xFFFFD5A6);
        } else {
            int end = Math.min(entries.size(), startIndex + visibleRows);
            for (int i = startIndex; i < end; i++) renderEntry(graphics, entries.get(i), i);
        }

        graphics.fill(panelX + 12, panelY + panelHeight - 37,
                panelX + panelWidth - 12, panelY + panelHeight - 36, 0x664F3A55);
        int messageColor = message.contains("失败") || message.contains("必须") || message.contains("请先")
                ? BAD : GOOD;
        String shownMessage = font.plainSubstrByWidth(message, Math.max(60, panelWidth - 144));
        graphics.drawString(font, shownMessage, panelX + 16, panelY + panelHeight - 25, messageColor, false);
        if (!entries.isEmpty()) {
            String page = (startIndex + 1) + "–" + Math.min(entries.size(), startIndex + visibleRows)
                    + " / " + entries.size();
            graphics.drawCenteredString(font, page, panelX + panelWidth - 62,
                    panelY + panelHeight - 23, MUTED);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        if (!isCurrentPlayer()) return;
    }

    private void renderEntry(GuiGraphics graphics, Entry entry, int index) {
        int y = listY + (index - startIndex) * ROW_HEIGHT;
        int right = panelX + panelWidth - 12;
        graphics.fill(panelX + 12, y, right, y + ROW_HEIGHT - 4,
                index == selected ? 0xFF34263B : ROW);
        graphics.fill(panelX + 12, y, panelX + 14, y + ROW_HEIGHT - 4, index == selected ? GOLD : PLUM);

        Component translated = Component.translatable(entry.name);
        String name = translated.getString();
        if (name.equals(entry.name)) name = entry.id;
        graphics.drawString(font, font.plainSubstrByWidth(name, Math.max(80, sliderX - panelX - 28)),
                panelX + 22, y + 8, 0xFFFFEFD0, false);
        double current = entry.percent ? entry.value * 100.0D : entry.value;
        double min = entry.percent ? entry.min * 100.0D : entry.min;
        double max = entry.percent ? entry.max * 100.0D : entry.max;
        String unit = entry.percent ? "%" : "";
        String summary = fmt(current) + unit + "  [" + fmt(min) + "–" + fmt(max) + unit + "]";
        graphics.drawString(font, font.plainSubstrByWidth(summary, Math.max(90, sliderX - panelX - 26)),
                panelX + 22, y + 29, MUTED, false);

        int sx = sliderX;
        int sy = y + 25;
        graphics.fill(sx, sy, sx + sliderWidth, sy + 5, TRACK);
        int filled = (int) Math.round(sliderWidth * clamp(entry.ratio));
        if (filled > 0) graphics.fillGradient(sx, sy, sx + filled, sy + 5, PLUM, GOLD);
        int knobX = sx + filled;
        graphics.fill(knobX - 3, sy - 4, knobX + 4, sy + 9, 0xFFFFE9B4);
        String ratioText = fmt(entry.ratio * 100.0D) + "%";
        graphics.drawCenteredString(font, ratioText, sx + sliderWidth / 2, y + 39, 0xFFD9C9E4);

    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT || !available) return false;
        int index = indexAt(mouseY);
        if (index < 0 || mouseX < sliderX || mouseX > sliderX + sliderWidth) return false;
        selected = index;
        dragging = index;
        setRatioFromMouse(index, mouseX);
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragging >= 0 && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            setRatioFromMouse(dragging, mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (dragging >= 0 && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            int index = dragging;
            dragging = -1;
            sendRatio(index);
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX >= panelX && mouseX <= panelX + panelWidth && mouseY >= listY
                && mouseY < panelY + panelHeight - 40 && entries.size() > visibleRows) {
            scroll(delta < 0 ? 1 : -1);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            for (Map.Entry<Integer, EditBox> entry : inputs.entrySet()) {
                if (entry.getValue().isFocused()) {
                    applyInput(entry.getKey());
                    return true;
                }
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        dragging = -1;
        if (minecraft != null) minecraft.setScreen(parent);
    }

    private void applySnapshot(CompoundTag tag) {
        if (tag == null) return;
        available = tag.getBoolean("available");
        fromL2 = tag.getBoolean("l2");
        String reply = tag.getString("message");
        if (!reply.isBlank()) message = reply;
        entries.clear();
        ListTag list = tag.getList(SNAPSHOT_KEY, 10);
        for (int i = 0; i < Math.min(256, list.size()); i++) {
            CompoundTag item = list.getCompound(i);
            String id = item.getString("id");
            String name = item.getString("name");
            double ratio = item.getDouble("ratio");
            double value = item.getDouble("value");
            double base = item.getDouble("base");
            double min = item.getDouble("min");
            double max = item.getDouble("max");
            if (id.isBlank() || id.length() > 256 || !Double.isFinite(ratio)
                    || !Double.isFinite(value) || !Double.isFinite(base)
                    || !Double.isFinite(min) || !Double.isFinite(max)) continue;
            ratio = clamp(ratio);
            entries.add(new Entry(id, name.isBlank() ? id : name, value, base, min, max,
                    item.getBoolean("percent"), item.getInt("order"), ratio));
        }
        entries.sort(java.util.Comparator.comparingInt((Entry entry) -> entry.order).thenComparing(entry -> entry.id));
        startIndex = Math.min(startIndex, Math.max(0, entries.size() - visibleRows));
        rebuildGuideControls();
    }

    private void applyInput(int index) {
        EditBox input = inputs.get(index);
        if (input == null || index < 0 || index >= entries.size()) return;
        try {
            double percent = Double.parseDouble(input.getValue());
            if (!Double.isFinite(percent) || percent < 0.0D || percent > 100.0D) {
                message = "比例必须在 0 到 100 之间。";
                return;
            }
            entries.get(index).ratio = percent / 100.0D;
            selected = index;
            input.setValue(fmt(percent));
            sendRatio(index);
        } catch (NumberFormatException exception) {
            message = "请输入 0 到 100 之间的数字。";
        }
    }

    private void setRatioFromMouse(int index, double mouseX) {
        if (index < 0 || index >= entries.size()) return;
        double ratio = sliderWidth <= 0 ? 1.0D : (mouseX - sliderX) / sliderWidth;
        entries.get(index).ratio = clamp(ratio);
        EditBox input = inputs.get(index);
        if (input != null) {
            if (input.isFocused()) setFocused(null);
            input.setValue(fmt(entries.get(index).ratio * 100.0D));
        }
    }

    private void sendRatio(int index) {
        if (index < 0 || index >= entries.size()) return;
        Entry entry = entries.get(index);
        GuideService.adjust(entry.id, entry.ratio);
        message = "调整请求已发送，正在等待服务端确认……";
    }

    private void restoreAll() {
        GuideService.adjust("", 1.0D);
        message = "已请求恢复全部原始属性。";
    }

    private void scroll(int direction) {
        int max = Math.max(0, entries.size() - visibleRows);
        int next = Math.max(0, Math.min(max, startIndex + direction));
        if (next == startIndex) return;
        startIndex = next;
        rebuildGuideControls();
    }

    private int indexAt(double mouseY) {
        if (mouseY < listY || (mouseY - listY) % ROW_HEIGHT >= ROW_HEIGHT - 4) return -1;
        int row = (int) ((mouseY - listY) / ROW_HEIGHT);
        int index = startIndex + row;
        if (row < 0 || row >= visibleRows || index >= entries.size()) return -1;
        return index;
    }

    private static String fmt(double value) { return NUMBER.format(value); }
    private static double clamp(double value) { return Math.max(0.0D, Math.min(1.0D, value)); }

    private static final String L2_SCREEN = "dev.xkmc.l2tabs.tabs.contents.AttributeScreen";

    /** Use the same constructor as TabAttributes.onTabClicked; no mandatory dependency on L2. */
    public static void openPanel(Screen parent) {
        var mc = Minecraft.getInstance();
        try {
            var ctor = Class.forName(L2_SCREEN).asSubclass(Screen.class)
                    .getDeclaredConstructor(Component.class, int.class);
            if (ctor.trySetAccessible()) {
                mc.setScreen(ctor.newInstance(Component.literal("玩家属性"), 0));
                return;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            EndSustain.LOGGER.debug("L2 属性页不可用，使用兼容界面", ex);
        }
        open(parent);
    }

    @SubscribeEvent
    public static void onAttributeInit(ScreenEvent.Init.Post event) {
        Screen panel = event.getScreen();
        if (!panel.getClass().getName().equals(L2_SCREEN) || GuideService.worn(Minecraft.getInstance().player).isEmpty()) return;
        event.addListener(Button.builder(Component.literal("小蘸酱 · 属性调节"), b -> open(panel))
                .bounds(panel.width - 116, 4, 112, 20).build());
    }

    private static final class Entry {
        private final String id;
        private final String name;
        private final double value;
        private final double base;
        private final double min;
        private final double max;
        private final boolean percent;
        private final int order;
        private double ratio;
        private Entry(String id, String name, double value, double base, double min, double max,
                      boolean percent, int order, double ratio) {
            this.id = id;
            this.name = name;
            this.value = value;
            this.base = base;
            this.min = min;
            this.max = max;
            this.percent = percent;
            this.order = order;
            this.ratio = ratio;
        }
    }

}
