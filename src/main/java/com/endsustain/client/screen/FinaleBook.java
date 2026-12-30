package com.endsustain.client.screen;

import static com.endsustain.client.screen.BookArt.*;
import static com.endsustain.client.screen.BookPage.*;

/** Coordinates are scaled GUI pixels. Input, scissor bounds and drawing use the same boxes. */
final class FinaleBook {
    static final int MIN_WIDTH = 232, MIN_HEIGHT = 188;
    private static final String[] TABS = {"终末进度", "终末技能"};
    private final BookArt art;
    private final String title;
    private final int[] selected = new int[2];
    private final Scroll[] catalogs = {new Scroll(), new Scroll()};
    private final Scroll[] pages = {new Scroll(), new Scroll()};
    private final Box[] tabs = new Box[2];
    private Box cover, close, index, detail, prev, next, back;
    private boolean spread, reading;
    private int tab, stride, count;
    private Progress data;
    private BookPage page;
    private Scroll grabbed;
    private double grabOffset;
    private String tooltip;

    FinaleBook(BookArt art, String title) {
        this.art = art;
        this.title = title;
    }

    void resize(int width, int height) {
        spread = width >= 384 && height >= 212;
        int w = Math.min(width - 8, spread ? 496 : 302), h = Math.min(height - 28, 322);
        int x = (width - w) / 2, y = (height - h + 18) / 2;
        cover = new Box(x, y, w, h);
        int tabX = x + (spread ? (w / 2 - 162) / 2 : (w - 190) / 2);
        for (int i = 0; i < 2; ++i) tabs[i] = new Box(tabX + i * 82, y - 18, 80, 26);
        close = new Box(cover.right() - (spread ? 37 : (w - 190) / 2 + 20), y - 15, 20, 20);
        int content = spread ? w / 2 - 43 : w - 48;
        index = new Box(x + 24, y + 45, content, h - 87);
        detail = new Box(cover.right() - 24 - content, y + 45, content, h - 87);
        int foot = detail.bottom() + 4;
        back = new Box(detail.x(), foot, 34, 16);
        prev = new Box(detail.x() + (spread ? 0 : 38), foot, 20, 16);
        next = new Box(detail.right() - 20, foot, 20, 16);
        layout(false);
    }

    void sync(Progress progress) {
        data = progress;
        selected[1] = Math.max(0, progress.tier() - 1);
        layout(true);
    }

    private boolean skills() { return tab == 1; }
    private boolean showIndex() { return spread || !reading; }
    private boolean showPage() { return spread || reading; }
    private Scroll catalog() { return catalogs[tab]; }
    private Scroll body() { return pages[tab]; }

    private void layout(boolean reveal) {
        grabbed = null;
        if (data == null || index == null) return;
        count = skills() ? SKILLS.length : TITLES.length;
        stride = skills() ? Math.max(30, Math.min(40, index.h() / count)) : Math.max(18, Math.min(22, index.h() / count));
        int rows = Math.min(count, index.h() / stride);
        int listHeight = rows * stride;
        catalog().set(new Box(index.x(), index.y() + (index.h() - listHeight) / 2, index.w(), listHeight), count * stride);
        // Reflow at the real text width. Reserve a gutter only if there is a scrollbar.
        page = new BookPage(art, data, detail.w(), skills(), selected[tab]);
        if (page.height() > detail.h()) page = new BookPage(art, data, detail.w() - 12, skills(), selected[tab]);
        body().set(detail, page.height());
        if (reveal) catalog().reveal(selected[tab] * stride, stride);
    }

    private String label(int i) {
        if (skills()) return NUMBERS[i] + " · " + SKILLS[i];
        return data.visible(i) ? TITLES[i] : "？？？";
    }

    private void heading(Box b, String s, double mx, double my) {
        String shortTitle = art.shorten(s, b.w());
        art.center(shortTitle, b.center(), b.y() - 21, PLUM);
        art.rule(b.center(), b.y() - 11);
        if (!s.equals(shortTitle) && new Box(b.x(), b.y() - 23, b.w(), 13).contains(mx, my)) tooltip = s;
    }

    String render(double mx, double my, int ticks) {
        tooltip = null;
        art.cover(cover, spread);
        if (spread) {
            int cx = detail.center() - 9;
            art.blit(cx - 59, cover.y() - 17, 296, 0, 118, 24);
            art.center(art.shorten(title, 54), cx, cover.y() - 9, WHITE);
        }
        for (int i = 0; i < 2; ++i) art.tab(tabs[i], TABS[i], i, tab == i, tabs[i].contains(mx, my));
        boolean hovering = close.contains(mx, my);
        art.blit(close.x(), close.y(), 420, hovering ? 22 : 0, 20, 20);
        if (hovering) tooltip = "合上魔典 · Esc";
        if (data == null) {
            Box b = spread ? detail : index;
            if (spread) {
                art.landscape(index.center(), index.y() + index.h() / 2 - 22, 2);
                art.rule(index.center(), index.y() + index.h() / 2 + 20);
            }
            art.center(art.shorten(title, b.w()), b.center(), b.y() - 19, PLUM);
            int top = b.y() + b.h() / 2 - 37;
            art.blit(b.center() - 56, top, 378, 164, 112, 66);
            art.center("等待服务器响应" + ".".repeat(ticks / 8 % 4), b.center(), top + 72, PLUM);
            if (ticks >= 200) art.center("Esc 关闭后可重试", b.center(), top + 87, FADED);
            return tooltip;
        }
        if (showIndex()) drawIndex(mx, my);
        if (showPage()) drawPage(mx, my);
        return tooltip;
    }

    private Box row(int i) {
        Box area = catalog().content();
        return new Box(area.x(), area.y() + i * stride - catalog().offset(), area.w(), stride);
    }

    private void drawIndex(double mx, double my) {
        heading(index, spread ? (skills() ? "六阶符印" : "刻印目录") : title, mx, my);
        Box area = catalog().content();
        art.clip(area);
        try {
            int start = Math.max(0, catalog().offset() / stride);
            int end = Math.min(count, (catalog().offset() + area.h() + stride - 1) / stride);
            int top = Math.max(area.y(), row(0).y() + stride / 2);
            int bottom = Math.min(area.bottom(), row(count - 1).y() + stride / 2);
            art.thread(area.x() + (skills() ? 13 : 8), top, bottom - top, false);
            for (int i = start; i < end; i++) {
                Box r = row(i);
                boolean hover = area.contains(mx, my) && r.contains(mx, my);
                boolean active = i == selected[tab];
                int mid = r.y() + stride / 2;
                int left = skills() ? 31 : 19;
                Box ribbon = new Box(r.x() + left - 4, r.y(), r.w() - left + 4, stride);
                if (active || hover) art.ribbon(ribbon, active);
                int color = active ? WHITE : skills() || data.open(i) ? INK : FADED;
                String text = label(i);
                if (skills()) {
                    art.blit(r.x(), mid - 14, 300 + 30 * data.status(i), 112, 28, 28);
                    if (data.skills()[i].missing()) art.center("?", r.x() + 14, mid - 4, data.status(i) == 0 ? WHITE : PLUM);
                    else art.item(i, r.x() + 6, mid - 8);
                    String state = data.state(i);
                    int space = ribbon.w() - 24 - art.width(state);
                    String name = art.shorten(text, space);
                    art.text(name, ribbon.x() + 10, mid - 4, color);
                    art.text(state, r.right() - 10 - art.width(state), mid - 4, active ? WHITE : PLUM);
                    if (hover) tooltip = text + " · " + (data.skills()[i].missing() ? "图标缺失" : data.skills()[i].drop());
                } else {
                    int seal = data.open(i) ? 0 : data.visible(i) ? 1 : 2;
                    art.blit(r.x() + 2, mid - 7, 300 + seal * 16, 92, 15, 15);
                    String name = art.shorten(text, ribbon.w() - 20);
                    art.text(name, ribbon.x() + 10, mid - 4, color);
                    if (hover && !name.equals(text)) tooltip = text;
                }
            }
        } finally {
            art.unclip();
        }
        catalog().draw(mx, my);
        int tier = data.tier();
        String progress = skills() ? "当前阶位：" + (tier == 0 ? "未觉醒" : label(tier - 1))
                : "终末进度：" + Integer.bitCount(data.storyMask()) + " / " + count;
        art.center(art.shorten(progress, index.w()), index.center(), index.bottom() + 8, PLUM);
    }

    private void drawPage(double mx, double my) {
        int i = selected[tab];
        heading(detail, skills() || data.visible(i) ? label(i) : "尚未解锁", mx, my);
        page.draw(body().content(), body().offset());
        body().draw(mx, my);
        if (!spread) art.center("目录", back.center(), back.y() + 4, back.contains(mx, my) ? PLUM : INK);
        Scroll scroll = body();
        art.arrow(prev, false, scroll.offset() > 0, prev.contains(mx, my));
        art.arrow(next, true, scroll.offset() < scroll.max, next.contains(mx, my));
        int step = detail.h() - 12;
        int total = 1 + (scroll.max + step - 1) / step;
        int number = scroll.offset() == scroll.max ? total : 1 + scroll.offset() / step;
        String foot = number + " / " + total;
        if (scroll.max > 0) {
            foot += "   " + scroll.offset() * 100 / scroll.max + "%";
            if (mx >= prev.right() && mx < next.x() && my >= prev.y() && my < prev.bottom()) tooltip = "滚轮浏览全文 · PageUp / PageDown";
        }
        art.center(foot, (prev.right() + next.x()) / 2, prev.y() + 4, PLUM);
    }

    private void change(int i, boolean read) {
        if (i < 0 || i >= count) return;
        if (selected[tab] != i) body().move(0);
        selected[tab] = i;
        reading = read;
        layout(true);
    }

    void switchTab(int index) {
        tab = index;
        reading = false;
        layout(true);
    }

    boolean back() {
        if (spread || !reading) return false;
        reading = false;
        grabbed = null;
        return true;
    }

    boolean closeAt(double x, double y) { return close.contains(x, y); }
    boolean ready() { return data != null; }

    boolean click(double mx, double my) {
        if (!ready()) return false;
        for (int i = 0; i < tabs.length; i++) if (tabs[i].contains(mx, my)) {
            switchTab(i);
            return true;
        }
        if (showIndex() && index.contains(mx, my)) {
            if (catalog().grab(mx, my)) return true;
            if (catalog().content().contains(mx, my)) {
                int i = (int) (my - catalog().content().y() + catalog().offset()) / stride;
                if (i >= count) return false;
                change(i, true);
                return true;
            }
        }
        if (!showPage()) return false;
        if (!spread && back.contains(mx, my)) return back();
        if (prev.contains(mx, my)) return turn(-1);
        if (next.contains(mx, my)) return turn(1);
        return body().grab(mx, my);
    }

    boolean wheel(double mx, double my, double delta) {
        if (!ready()) return false;
        if (showIndex() && index.contains(mx, my)) return catalog().move(catalog().at - delta * stride);
        if (showPage() && detail.contains(mx, my)) return body().move(body().at - delta * 26);
        return false;
    }

    boolean drag(double my) {
        if (grabbed == null) return false;
        Box box = grabbed.area;
        grabbed.move((my - grabOffset - box.y()) * grabbed.max / (box.h() - 15));
        return true;
    }

    boolean release() {
        boolean wasDragging = grabbed != null;
        grabbed = null;
        return wasDragging;
    }

    void toggleTab() { switchTab(1 - tab); }
    void select(int direction) { change(selected[tab] + direction, reading); }
    void enter() { change(selected[tab], true); }
    boolean turn(int direction) {
        Scroll s = showPage() ? body() : catalog();
        return s.move(s.at + direction * (s.area.h() - 12));
    }
    void boundary(boolean last) {
        Scroll s = showPage() ? body() : catalog();
        s.move(last ? s.max : 0);
    }

    private final class Scroll {
        private Box area;
        private double at;
        private int max;

        int offset() {
            return this == catalog() ? (int) Math.round(at / stride) * stride : (int) Math.round(at);
        }
        Box content() { return max == 0 ? area : new Box(area.x(), area.y(), area.w() - 12, area.h()); }
        Box track() { return new Box(area.right() - 10, area.y(), 10, area.h()); }
        int knob() { return area.y() + (int) Math.round((area.h() - 15) * at / max); }
        void set(Box b, int height) {
            area = b;
            max = Math.max(0, height - b.h());
            move(at);
        }
        boolean move(double pos) {
            double old = at;
            at = Math.min(max, Math.max(0, pos));
            return old != at;
        }
        void reveal(int top, int height) {
            if (top < at) move(top);
            else if (top + height > at + area.h()) move(top + height - area.h());
        }
        void draw(double mx, double my) {
            if (max == 0) return;
            Box rail = track();
            art.thread(rail.x() + 3, rail.y(), rail.h(), true);
            art.blit(rail.x(), knob(), rail.contains(mx, my) || grabbed == this ? 500 : 490, 94, 9, 15);
        }
        boolean grab(double mx, double my) {
            if (max == 0 || !track().contains(mx, my)) return false;
            grabbed = this;
            grabOffset = my - knob();
            if (grabOffset < 0 || grabOffset >= 15) {
                grabOffset = 7.5;
                drag(my);
            }
            return true;
        }
    }
}
