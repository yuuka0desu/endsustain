package com.endsustain.client.screen;

/** Pixel coordinates in finale_codex.png. Borders and the binding repeat, never stretch. */
abstract class BookArt {
    static final int INK = 0x302039, PLUM = 0x552765, FADED = 0x604F6C, WHITE = 0xFFF2FF;

    record Box(int x, int y, int w, int h) {
        int right() { return x + w; }
        int bottom() { return y + h; }
        int center() { return x + w / 2; }
        boolean contains(double mx, double my) {
            return mx >= x && mx < right() && my >= y && my < bottom();
        }
    }

    abstract void blit(int x, int y, int u, int v, int w, int h);
    abstract void clip(Box b);
    abstract void unclip();
    abstract void item(int index, int x, int y);
    abstract int width(String s);
    abstract String fit(String s, int width);
    abstract void text(String s, int x, int y, int color);

    void center(String s, int x, int y, int color) {
        text(s, x - width(s) / 2, y, color);
    }

    String shorten(String s, int limit) {
        return width(s) <= limit ? s : fit(s, limit - width("…")) + "…";
    }

    void cover(Box b, boolean spread) {
        // Keep four 40px corners intact and tile the paper between them, clipping the last tile.
        for (int y = 0; y < b.h; ) {
            int v = y == 0 ? 0 : y == b.h - 40 ? 120 : 40;
            int h = v == 40 ? Math.min(80, b.h - 40 - y) : 40;
            for (int x = 0; x < b.w; ) {
                int u = x == 0 ? 0 : x == b.w - 40 ? 120 : 40;
                int w = u == 40 ? Math.min(80, b.w - 40 - x) : 40;
                blit(b.x + x, b.y + y, u, v, w, h);
                x += w;
            }
            if (spread) blit(b.center() - 19, b.y + y, 160, v, 38, h);
            y += h;
        }
    }

    void tab(Box b, String label, int index, boolean selected, boolean hover) {
        blit(b.x, b.y, 200, selected ? 0 : hover ? 52 : 26, 80, 26);
        blit(b.x + 10, b.y + 5, 280, index * 16, 16, 16);
        center(shorten(label, 44), b.x + 48, b.y + 9, selected || hover ? WHITE : 0xD1BDD9);
    }

    void ribbon(Box row, boolean active) {
        int v = active ? 92 : 112;
        int y = row.y + (row.h - 18) / 2;
        blit(row.x, y, 200, v, 12, 18);
        for (int x = row.x + 12; x < row.right() - 12; x += 72)
            blit(x, y, 212, v, Math.min(72, row.right() - 12 - x), 18);
        blit(row.right() - 12, y, 284, v, 12, 18);
    }

    void rule(int center, int y) { blit(center - 48, y, 200, 80, 96, 9); }

    private static final int[] SEAL_U = {298, 338, 378, 420, 462, 448};
    private static final int[] SEAL_V = {28, 28, 28, 48, 48, 2};
    void stamp(int center, int y, int index) {
        blit(center - 59, y - 4, 200, 80, 36, 9);
        blit(center - 20, y - 20, SEAL_U[index], SEAL_V[index], 40, 40);
        blit(center + 23, y - 4, 260, 80, 36, 9);
    }

    void arrow(Box b, boolean forward, boolean enabled, boolean hover) {
        blit(b.x, b.y, !enabled ? 464 : hover ? 442 : 420, forward ? 112 : 94, 20, 16);
    }

    void thread(int x, int y, int h, boolean scroll) {
        for (int dy = 0; dy < h; dy += 8) blit(x, y + dy, scroll ? 490 : 495, 112, 3, Math.min(8, h - dy));
    }

    void landscape(int center, int y, int chapter) {
        blit(center - 66, y, chapter >= 7 ? 132 : 0, chapter >= 3 && chapter < 7 ? 204 : 164, 132, 38);
    }
}
