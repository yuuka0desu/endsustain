package com.endsustain.client.screen;

import com.endsustain.EndSustain;
import com.endsustain.assistant.GuideFood;
import com.endsustain.assistant.GuideService;
import com.endsustain.assistant.GuideService.Action;
import com.endsustain.network.EndSustainNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.List;
import java.util.function.Supplier;

/** JEI calls live in its optional plugin, not in this screen's descriptors. */
@Mod.EventBusSubscriber(modid = EndSustain.MOD_ID, value = Dist.CLIENT)
public final class GuideScreen extends Screen {
    private static Supplier<ItemStack> picker;
    private final LocalPlayer owner = Minecraft.getInstance().player;
    private final Screen parent;
    private final boolean food;
    private final ItemStack wanted;
    private List<ItemStack> contents = List.of();
    private int left, top, wait;
    private String feedback = "";
    private Button submit;
    private GuideFlowView flow;
    private String request = "", token = "";
    private int batches = 1, timeout, panelWidth, panelHeight;
    private boolean ordering;

    GuideScreen(Screen parent, boolean food, ItemStack target) {
        super(Component.literal(food ? "小蘸酱 · 饼干仓" : "小蘸酱 · 自动合成"));
        this.parent = parent;
        this.food = food;
        this.wanted = target.copyWithCount(1);
    }
    public static void setPicker(Supplier<ItemStack> source) { picker = source; }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void pick(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != 1 || !hasControlDown() || picker == null) return;
        var mc = Minecraft.getInstance();
        if (mc.player == null || GuideService.worn(mc.player).isEmpty()) return;
        var stack = picker.get();
        if (stack == null || stack.isEmpty()) return;
        event.setCanceled(true);
        confirmTarget(stack);
    }

    /** Both JEI entry points only select a target. The submit button sends the request. */
    public static void confirmTarget(ItemStack stack) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || stack.isEmpty() || GuideService.worn(mc.player).isEmpty()) return;
        // Close the previous container properly: do not keep a server menu alive behind confirmation.
        if (mc.player.containerMenu != mc.player.inventoryMenu) mc.player.closeContainer();
        mc.setScreen(new GuideScreen(null, false, stack));
    }
    public static void receive(CompoundTag data) {
        var current = Minecraft.getInstance().screen;
        if (current instanceof GuideAttributesScreen && data.contains("attributes"))
            GuideAttributesScreen.receive(data.getCompound("attributes"));
        if (!(current instanceof GuideScreen screen) || screen.owner != Minecraft.getInstance().player) return;
        if (data.contains("request")) {
            if (screen.request.isEmpty() || !screen.request.equals(data.getString("request"))) return;
            screen.request = "";
            screen.timeout = 0;
            screen.ordering = false;
            screen.token = data.getString("token");
            screen.flow = screen.token.isEmpty() ? null : new GuideFlowView(data.getCompound("flow"));
            screen.feedback = data.getString("feedback");
            screen.rebuildWidgets();
            return;
        }
        if (data.contains("feedback")) screen.feedback = data.getString("feedback");
        if (data.contains("biscuits")) screen.contents = data.getList("biscuits", Tag.TAG_COMPOUND).stream()
                .limit(GuideFood.CAPACITY).map(t -> ItemStack.of((CompoundTag)t)).toList();
    }
    @Override protected void init() {
        left = width / 2 - 129;
        top = height / 2 - 91;
        if (flow != null) {
            panelWidth = Math.min(388, width - 12);
            panelHeight = Math.min(320, height - 12);
            left = (width - panelWidth) / 2;
            top = (height - panelHeight) / 2;
            int bottom = top + panelHeight - 29;
            var cancel = addRenderableWidget(Button.builder(Component.literal("取消合成"), b -> cancel())
                    .bounds(width / 2 - 109, bottom, 106, 20).build());
            cancel.active = !ordering;
            submit = addRenderableWidget(Button.builder(Component.literal(ordering ? "正在下单…" : "下单"), b -> order())
                    .bounds(width / 2 + 3, bottom, 106, 20).build());
            submit.active = !ordering && wait == 0;
            return;
        }
        if (food) EndSustainNetwork.requestGuide(Action.STATUS, "", 0, null);
        else if (!wanted.isEmpty()) {
            batchButton(-8, -106);
            batchButton(-1, -73);
            batchButton(1, 43);
            batchButton(8, 76);
        }
        String label = food ? "吸取并压缩" : wanted.isEmpty() ? "去 JEI 选物" : "合成 · 预览流程";
        submit = addRenderableWidget(Button.builder(Component.literal(label), b -> submit())
                .bounds(left + 17, top + 146, 135, 20).build());
        addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose())
                .bounds(left + 157, top + 146, 84, 20).build());
    }
    private void batchButton(int delta, int x) {
        addRenderableWidget(Button.builder(Component.literal((delta > 0 ? "+" : "") + delta), b -> {
            if (!request.isEmpty()) return;
            batches = Math.max(1, Math.min(GuideService.MAX_BATCHES, batches + delta));
            feedback = "";
        }).bounds(width / 2 + x, top + 72, 30, 18).build());
    }
    private void order() {
        if (ordering || flow == null || token.isEmpty()) return;
        ordering = true;
        request = token;
        timeout = 200;
        EndSustainNetwork.requestGuide(Action.ORDER, token, 0, null);
        rebuildWidgets();
    }
    private void discardPreview() {
        if (!ordering && !token.isEmpty() && minecraft.getConnection() != null && owner == minecraft.player)
            EndSustainNetwork.requestGuide(Action.CANCEL, token, 0, null);
        token = "";
        flow = null;
        request = "";
        timeout = 0;
    }
    private void cancel() {
        if (ordering) return;
        discardPreview();
        feedback = "已取消合成，没有扣除材料。";
        rebuildWidgets();
    }
    private void submit() {
        if (wait > 0 || !request.isEmpty()) return;
        if (!food && wanted.isEmpty()) {
            if (picker != null) minecraft.setScreen(new InventoryScreen(owner));
            return;
        }
        wait = 10;
        if (food) EndSustainNetwork.requestGuide(Action.COMPRESS, "", 0, null);
        else {
            if (wanted.hasTag() && wanted.getTag().sizeInBytes() > 24576) {
                feedback = "物品数据过大，未发送委托。";
                return;
            }
            var id = ForgeRegistries.ITEMS.getKey(wanted.getItem());
            if (id == null) return;
            request = EndSustainNetwork.previewGuide(id, batches, wanted.getTag());
            feedback = request.isEmpty() ? "物品标识过长。" : "正在检查库存和配方，尚未扣料…";
            timeout = request.isEmpty() ? 0 : 200;
        }
    }
    @Override public void tick() {
        if (owner == null || minecraft.player != owner || !owner.isAlive() || GuideService.worn(owner).isEmpty()) {
            minecraft.setScreen(null);
            return;
        }
        if (wait > 0) wait--;
        if (timeout > 0 && --timeout == 0) {
            feedback = ordering ? "下单回执超时，请检查背包和聊天消息。" : "未收到预览，请稍后重试。";
            discardPreview();
            ordering = false;
            rebuildWidgets();
        }
        submit.active = request.isEmpty() && wait == 0 && (food || picker != null || !wanted.isEmpty());
    }
    @Override public boolean mouseScrolled(double x, double y, double delta) {
        if (flow == null) return super.mouseScrolled(x, y, delta);
        flow.move((int) (-delta * 32));
        return true;
    }
    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (flow != null && (key == 266 || key == 267)) {
            flow.move((key == 266 ? -1 : 1) * (panelHeight - 100));
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }
    @Override public void removed() {
        discardPreview();
        super.removed();
    }
    @Override public void onClose() {
        if (flow != null && !ordering) cancel(); else minecraft.setScreen(parent);
    }
    @Override public boolean isPauseScreen() { return false; }
    private int slot(double mx, double my) {
        int x = (int)Math.floor(mx) - left - 30, y = (int)Math.floor(my) - top - 53;
        return x < 0 || x >= 198 || y < 0 || y >= 44 ? -1 : x / 22 + 9 * (y / 22);
    }
    @Override public boolean mouseClicked(double x, double y, int button) {
        int slot = slot(x, y);
        if (food && wait == 0 && button == 0 && slot >= 0 && slot < contents.size()) {
            wait = 5;
            EndSustainNetwork.requestGuide(Action.TAKE, "", slot, null);
            return true;
        }
        return super.mouseClicked(x, y, button);
    }
    private void line(GuiGraphics g, String text, int dy, int color) {
        g.drawCenteredString(font, font.plainSubstrByWidth(text, 228), width / 2, top + dy, color);
    }
    @Override public void render(GuiGraphics g, int mx, int my, float dt) {
        renderBackground(g);
        if (flow != null) {
            g.fill(left, top, left + panelWidth, top + panelHeight, 0xff21172e);
            g.renderOutline(left + 3, top + 3, panelWidth - 6, panelHeight - 6, 0xffb990ac);
            String name = font.plainSubstrByWidth(wanted.getHoverName().getString(), panelWidth - 154);
            g.drawCenteredString(font, "合成流程 · " + name + " ×" + flow.total + "  /  " + batches + " 批",
                    width / 2, top + 12, 0xffffd6a3);
            var hover = flow.render(g, font, left + 10, top + 29, panelWidth - 20, panelHeight - 79, mx, my);
            String hint = ordering ? "正在复查材料和设备…" : flow.external ? "下单后投料 · 等待真实加工" : "尚未扣料 · 下单时复查库存";
            if (flow.scrollable()) hint += " · 滚轮翻阅";
            g.drawCenteredString(font, hint, width / 2, top + panelHeight - 43, 0xffaddfd3);
            super.render(g, mx, my, dt);
            if (!hover.isEmpty()) g.renderTooltip(font, hover, mx, my);
            return;
        }
        g.fill(left, top, left + 258, top + 182, 0xff21172e);
        g.renderOutline(left + 3, top + 3, 252, 176, 0xffb990ac);
        g.fill(left + 17, top + 30, left + 241, top + 31, 0xff775577);
        line(g, title.getString(), 14, 0xffffd6a3);
        ItemStack tip = ItemStack.EMPTY;
        if (food) {
            int hover = slot(mx, my);
            line(g, "本人背包、32 格内存储和可拾取掉落物", 38, 0xffeadff3);
            for (int i = 0; i < GuideFood.CAPACITY; i++) {
                int x = left + 30 + i % 9 * 22, y = top + 53 + i / 9 * 22;
                g.fill(x, y, x + 21, y + 21, i == hover ? 0xff925e87 : 0xff483754);
                if (i < contents.size()) {
                    g.renderItem(contents.get(i), x + 3, y + 3);
                    if (i == hover) tip = contents.get(i);
                }
            }
            line(g, "未吃过的食物各取 1 份 · 点击取出 · " + contents.size() + " / " + GuideFood.CAPACITY, 103, 0xffd9bfdc);
        } else {
            if (wanted.isEmpty()) {
                line(g, picker == null ? "JEI 未加载，无法选物" : "点击 JEI 配方书签旁的绿色 + 选物", 47, 0xfff5d8ae);
                if (picker != null) line(g, "也可按住 Ctrl 并右击目标物品", 64, 0xfff5d8ae);
            } else {
                g.renderItem(wanted, width / 2 - 8, top + 35);
                line(g, wanted.getHoverName().getString(), 55, 0xffffdb97);
                if (Math.abs(mx - width / 2) <= 10 && Math.abs(my - top - 43) <= 10) tip = wanted;
                line(g, batches + " 批", 77, 0xfff5d8ae);
            }
            line(g, "本人背包、32 格内存储和可拾取掉落物", 96, 0xffeadff3);
            if (feedback.isEmpty()) line(g, "先预览再扣料 · 设备和仪式每次 1 批", 119, 0xffd9bfdc);
        }
        if (!feedback.isEmpty()) {
            int y = top + 118;
            for (var part : font.split(Component.literal(feedback), 225)) {
                g.drawCenteredString(font, part, width / 2, y, 0xffaddfd3);
                if ((y += 11) > top + 130) break;
            }
        }
        super.render(g, mx, my, dt);
        if (!tip.isEmpty()) g.renderTooltip(font, tip, mx, my);
    }
}
