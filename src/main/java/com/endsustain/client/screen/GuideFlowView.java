package com.endsustain.client.screen;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

/** A scrollable material ledger and directed recipe rows. All counts come from the server. */
final class GuideFlowView {
    private static final int MINT = 0xff92e4cb, GOLD = 0xffffd6a3, LILAC = 0xffd5bbef;
    private record Row(String title, int color, int[] inputs, int[] outputs, int times) {}
    private final List<Row> rows = new ArrayList<>();
    private final List<ItemStack> icons;
    final int total;
    final boolean external;
    private int scroll, maximum;

    GuideFlowView(CompoundTag flow) {
        icons = flow.getList("icons", Tag.TAG_COMPOUND).stream().limit(512)
                .map(t -> ItemStack.of((CompoundTag)t)).toList();
        total = flow.getInt("total");
        external = flow.getBoolean("external");
        summary("从库存取用", LILAC, flow.getIntArray("debit"));
        var steps = flow.getList("steps", Tag.TAG_COMPOUND);
        Map<Integer, Integer> products = new LinkedHashMap<>();
        for (int i = 0; i < Math.min(256, steps.size()); i++) {
            var step = steps.getCompound(i);
            int times = step.getInt("times");
            int[] out = step.getIntArray("out");
            boolean last = step.getBoolean("final");
            String title = (i + 1) + "  " + step.getString("station") + (times > 1 ? " ×" + times : "");
            rows.add(new Row(title, last ? GOLD : MINT, step.getIntArray("in"), out, times));
            int[] rest = step.getIntArray("rest");
            if (rest.length > 0) rows.add(new Row("本步返还 · 可复用", LILAC, rest, new int[0], times));
            if (last && out.length == 2) products.merge(out[0], out[1] * times, Integer::sum);
        }
        summary("剩余材料 · 随成品返还", LILAC, flow.getIntArray("surplus"));
        int[] result = new int[products.size() * 2];
        int index = 0;
        for (var e : products.entrySet()) { result[index++] = e.getKey(); result[index++] = e.getValue(); }
        summary(external ? "预计产物 · 等待实际加工" : "最终交付", GOLD, result);
    }

    private void summary(String title, int color, int[] items) {
        if (items.length > 0) rows.add(new Row(title, color, items, new int[0], 1));
    }
    void move(int pixels) { scroll = Math.min(maximum, Math.max(0, scroll + pixels)); }
    boolean scrollable() { return maximum > 0; }

    ItemStack render(GuiGraphics g, Font font, int x, int y, int width, int height, int mx, int my) {
        ItemStack tip = ItemStack.EMPTY;
        int top = y - scroll;
        g.enableScissor(x, y, x + width, y + height);
        try {
            for (var row : rows) {
                boolean arrow = row.outputs.length == 2;
                int columns = Math.max(1, (width - (arrow ? 92 : 22)) / 42);
                int lines = Math.max(1, (row.inputs.length / 2 + columns - 1) / columns);
                int bottom = top + 17 + lines * 21;
                if (bottom >= y && top < y + height) {
                    g.fill(x + 4, top, x + 5, bottom + 5, 0xff745e82);
                    g.fill(x + 2, top + 5, x + 7, top + 10, row.color);
                    g.fill(x + 11, top, x + width - 6, bottom, 0xff352640);
                    g.drawString(font, font.plainSubstrByWidth(row.title, width - 30), x + 16, top + 3, row.color);
                    for (int i = 0; i < row.inputs.length / 2 + (arrow ? 1 : 0); i++) {
                        boolean output = i == row.inputs.length / 2;
                        int sx = output ? x + width - 53 : x + 16 + i % columns * 42;
                        int sy = top + 15 + (output ? (lines - 1) * 21 / 2 : i / columns * 21);
                        if (sy + 18 < y || sy >= y + height) continue;
                        if (output) {
                            g.fill(sx - 21, sy + 8, sx - 6, sy + 9, row.color);
                            for (int j = 0; j < 4; j++) g.fill(sx - 10 + j, sy + 5 + j, sx - 9 + j, sy + 12 - j, row.color);
                        }
                        int[] pairs = output ? row.outputs : row.inputs;
                        int k = output ? 0 : i * 2;
                        int id = pairs[k];
                        if (id < 0 || id >= icons.size()) continue;
                        var stack = icons.get(id);
                        boolean hover = my >= y && my < y + height && mx >= sx && mx < sx + 40 && my >= sy && my < sy + 18;
                        g.fill(sx, sy, sx + 18, sy + 18, hover ? 0xff92658d : 0xff493752);
                        g.renderItem(stack, sx + 1, sy + 1);
                        int count = pairs[k + 1] * row.times;
                        g.drawString(font, Integer.toString(count), sx + 19, sy + 5, output ? row.color : 0xfff1e6f6);
                        if (hover) tip = stack;
                    }
                }
                top = bottom + 4;
            }
            int length = top + scroll - y;
            maximum = Math.max(0, length - height);
            move(0);
            if (maximum > 0) {
                int bar = Math.max(8, height * height / length);
                int offset = scroll * (height - bar) / maximum;
                g.fill(x + width - 3, y, x + width, y + height, 0xff51374e);
                g.fill(x + width - 3, y + offset, x + width, y + offset + bar, LILAC);
            }
        } finally { g.disableScissor(); }
        return tip;
    }
}
