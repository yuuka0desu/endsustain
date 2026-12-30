package com.endsustain.client.screen;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;

/** Headless proof sheet. Uses the shipping layout, input handlers, page typesetter and UVs.
 * Arguments: project directory and optionally an instance's mods directory (read only).
 * Pass the eleven story strings as UTF-8, separated by NULs on stdin. No game classes loaded.
 */
public final class Preview extends BookArt {
    private static final String[] DROPS = {"虚空荆棘", "古代灵魂", "凋灵合金块", "潮汐利爪", "腾炎锭", "晋升之环"};
    private static final String[] BOSSES = {"虚空之花", "下界铁掌", "下界合金巨兽", "利维坦", "焰魔", "使徒"};
    private final BufferedImage[] icons = new BufferedImage[6];
    private final String[] stories;
    private final Path out;
    private final BufferedImage atlas;
    private final Set<String> drawn = new HashSet<>();
    private final FinaleBook book = new FinaleBook(this, "终末之路");
    private Graphics2D g;
    private BufferedImage image;
    private Box clip;
    private int xMax, yMax, size;

    private Preview(Path root, String[] stories) throws IOException {
        this.stories = stories;
        this.out = Files.createDirectories(root.resolve("build/book"));
        this.atlas = ImageIO.read(root.resolve("src/main/resources/assets/endsustain/textures/gui/finale_codex.png").toFile());
        check(atlas.getWidth() == 512 && atlas.getHeight() == 256 && stories.length == 11, "inputs");
    }

    private void icons(Path mods) throws IOException {
        String[] suffix = {"item/void_thorn", "item/ancient_anima", "block/witherite_block", "item/tidal_claws", "item/ignitium_ingot", "item/curio/halo"};
        try (var paths = Files.list(mods)) {
            for (Path p : paths.filter(t -> t.getFileName().toString().matches("(?i)(BOMD-Forge|L_Enders_Cataclysm|GoetyRevelation)-.*\\.jar")).toList()) {
                try (ZipFile jar = new ZipFile(p.toFile())) {
                    for (int i = 0; i < icons.length; ++i) {
                        String name = i < 2 ? "bosses_of_mass_destruction" : i < 5 ? "cataclysm" : "goety_revelation";
                        var entry = jar.getEntry("assets/" + name + "/textures/" + suffix[i] + ".png");
                        if (entry != null) try (var input = jar.getInputStream(entry)) { icons[i] = ImageIO.read(input); }
                    }
                }
            }
        }
    }

    private static void check(boolean v, String message) { if (!v) throw new AssertionError(message); }
    @Override void blit(int x, int y, int u, int v, int w, int h) {
        check(u >= 0 && v >= 0 && u+w <= 512 && v+h <= 256 && w > 0 && h > 0, "UV bounds");
        check(clip != null || x >= 0 && y >= 0 && x+w <= xMax && y+h <= yMax, "screen bounds");
        g.drawImage(atlas, x, y, x+w, y+h, u, v, u+w, v+h, null);
    }
    @Override void clip(Box b) { check(clip == null, "nested clip"); clip = b; g.setClip(b.x(), b.y(), b.w(), b.h()); }
    @Override void unclip() { clip = null; g.setClip(null); }
    @Override void item(int i, int x, int y) {
        if (icons[i] != null) {
            int w = icons[i].getWidth();
            g.drawImage(icons[i], x, y, x+16, y+16, 0, 0, w, w, null);
        } else blit(x+1, y+1, 300, 74, 13, 13);
    }
    // Approximate vanilla advance widths; text rasterization and 3D items are not in-game screenshots.
    private int advance(int c) { return c > 127 ? 9 : " iIl.,:".indexOf(c) >= 0 ? 3 : 6; }
    @Override int width(String s) { return s.codePoints().map(this::advance).sum(); }
    @Override String fit(String s, int width) {
        int i = 0;
        while (i < s.length()) {
            int cp = s.codePointAt(i);
            if ((width -= advance(cp)) < 0) break;
            i += Character.charCount(cp);
        }
        return s.substring(0, i);
    }
    @Override void text(String s, int x, int y, int color) {
        drawn.add(s);
        check(clip == null ? x >= 0 && x+width(s) <= xMax : x >= clip.x() && x+width(s) <= clip.right(), "text overflow: " + s);
        g.setColor(new Color(color));
        for (int cp : s.codePoints().toArray()) {
            g.drawString(Character.toString(cp), x, y+8);
            x += advance(cp);
        }
    }
    private void resize(int w, int h, int zoom) {
        if (g != null) g.dispose();
        size = zoom; xMax = w; yMax = h;
        image = new BufferedImage(w*size, h*size, BufferedImage.TYPE_INT_RGB);
        g = image.createGraphics(); g.scale(size, size);
        g.setFont(new Font("Microsoft YaHei", Font.PLAIN, 9));
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        book.resize(w, h);
    }
    private void render(String file) throws IOException {
        drawn.clear();
        g.setPaint(new GradientPaint(0, 0, new Color(0x39304b), xMax, yMax, new Color(0x100d1d)));
        g.fillRect(0, 0, xMax, yMax);
        book.render(-1, -1, 58);
        check(clip == null, "scissor not released");
        if (file != null) ImageIO.write(image, "png", out.resolve(file + ".png").toFile());
    }
    private BookPage.Progress progress(int mask, int tier, int witness, boolean rebound) {
        BookPage.Skill[] s = new BookPage.Skill[6];
        for (int i = 0; i < 6; ++i) s[i] = new BookPage.Skill(rebound && i == 3 ? "鼠标按键 5" : "NBXCVM".charAt(i)+"键", DROPS[i], BOSSES[i], false);
        return new BookPage.Progress(mask, witness, tier, i -> {
            check((mask & (1<<i)) != 0, "locked text was read");
            return stories[i];
        }, s, rebound ? "未绑定" : "G键");
    }
    private void test() throws IOException {
        resize(536, 366, 3); render("waiting");
        check(!book.click(70, 33) && !book.wheel(350, 120, -1) && !drawn.contains("刻印目录"), "pending");
        var gap = progress(0b101, 2, 0b1011, false);
        check(gap.open(2) && gap.visible(1) && !gap.visible(3), "mask gaps");
        check(gap.status(0) == 1 && gap.status(1) == 0 && gap.status(2) == 3 && gap.status(3) == 2, "states");
        book.sync(progress(31, 2, 11, false)); render("story");
        check(!book.click(30, 33) && !book.click(144, 20) && !book.wheel(0, 0, -1), "outside book");
        check(book.click(85, 108), "select second chapter"); render("chapter");
        check(drawn.contains(BookPage.TITLES[1]) && drawn.stream().anyMatch(t -> t.startsWith("1 / ") && t.endsWith(" 0%")), "chapter page");
        check(book.wheel(340, 175, -1), "right wheel");
        check(book.click(488, 142) && book.drag(420) && book.release() && !book.drag(0), "drag");
        render("end"); check(drawn.stream().anyMatch(t -> t.endsWith("100%")), "drag to end");
        check(book.turn(-1), "previous page");
        check(book.click(72, 193), "next seal"); render("locked");
        check(!book.wheel(340, 175, -1) && drawn.contains("解锁条件：击败末影龙"), "locked page scroll");
        check(book.click(205, 24), "skill tab"); render("skills");
        check(drawn.containsAll(Set.of("当前生效", "已见证", "未解锁", "已继承")), "skill labels");
        book.sync(progress(2047, 4, 15, true)); render("rebound");
        check(drawn.contains("未绑定 · 切换固定目标触手"), "unset toggle");
        book.sync(progress(2047, 6, 63, false)); render("tier6");
        check(drawn.contains("冷却10分钟"), "tier six");
        book.toggleTab(); book.select(5); render("all");
        resize(320, 240, 3); book.switchTab(0); render("single-index");
        check(!book.wheel(299, 108, -1) && book.wheel(150, 108, 5), "catalog bounds");
        check(book.click(100, 80), "compact click"); render("single-page");
        check(book.wheel(150, 108, -1) && book.back() && !book.back(), "compact navigation");
        for (int[] dim : new int[][]{{232,188}, {320,240}, {383,239}, {384,212}, {427,240}, {480,270}, {640,360}, {960,540}}) {
            resize(dim[0], dim[1], 1);
            for (int tab = 0; tab < 2; tab++) {
                book.switchTab(tab); for (int n = 0; n < 10; n++) book.select(-1); render(null);
                book.enter();
                for (int i = 0; i < (tab == 0 ? 11 : 6); i++) {
                    render(null); book.boundary(true); render(null); book.select(1);
                }
            }
        }
        for (int zoom = 2; zoom <= 4; ++zoom) {
            resize(1920/zoom, 1080/zoom, zoom);
            book.switchTab(0); book.select(-3); book.boundary(false); render("scale-"+zoom);
        }
        System.out.println("OK: live book layout, 8 viewport sizes x 17 entries, clipping/UV bounds, masks, keys, clicks, wheel, dragging & keyboard navigation");
        g.dispose();
    }
    public static void main(String[] args) throws IOException {
        var preview = new Preview(Path.of(args[0]), new String(System.in.readAllBytes(), StandardCharsets.UTF_8).split("\\x00"));
        if (args.length > 1) preview.icons(Path.of(args[1]));
        preview.test();
    }
}
