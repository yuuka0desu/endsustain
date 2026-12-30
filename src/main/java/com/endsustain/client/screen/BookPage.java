package com.endsustain.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

import static com.endsustain.client.screen.BookArt.*;

/** A typeset leaf. Built on selection, sync or resize, not on every render/wheel event. */
final class BookPage {
    // Keep the screen's chapter names (in particular “天空的枷锁”), not the JSON's alternate titles.
    static final String[] TITLES = {"序章：愚者启程", "第一幕：繁花之下皆是旧坟", "第二幕：深渊仍记得上一场梦",
            "第三幕：旧世界仍在燃烧", "第四幕：世界的枷锁", "第五幕：天空的枷锁", "第六幕：末地不是终点",
            "第七幕：窥探终末之语", "终章：落幕仪式", "最后一战", "尾声：世界已经结束，而故事仍被记得"};
    private static final String[] CONDITIONS = {"佩戴小蘸酱", "击败虚空之花", "击败暗夜巫妖", "抵达下界", "击败先驱者",
            "击败末影龙", "击败末影守卫", "获得晋升之环", "完成落幕仪式", "直面末影蘸酱", "击败末影蘸酱"};
    static final String[] SKILLS = {"虚空花冠", "巫妖魂火", "先驱之力", "深渊回响", "旧世余烬", "天启之环"};
    static final String[] NUMBERS = {"I", "II", "III", "IV", "V", "VI"};
    private static final String[] STATS = {"生命 +10%  攻击 +5%", "生命 +15%  攻击 +10%  移速 +5%",
            "生命 +20%  攻击 +15%  护甲 +4", "生命 +25%  攻击 +20%  减伤 5%",
            "生命 +30%  攻击 +25%  韧性 +4  减伤 8%", "生命 +40%  攻击 +35%  移速 +10%  减伤 15%"};
    private static final String[] ABILITIES = {"对最近敌对目标发动荆棘突刺", "召唤3只幻翼仆从，存在3分钟", "命中后召唤多道激光",
            "钩爪", "在面朝方向召唤烈焰轰击", "展开40格领域，锁定敌对目标并天降死亡箭（最多20支）"};
    private static final String[] COOLDOWNS = {"50秒", "5分钟", "50秒", "100秒", "2分钟", "10分钟"};

    record Skill(String key, String drop, String boss, boolean missing) {}
    record Progress(int storyMask, int witnessMask, int tier, IntFunction<String> story, Skill[] skills, String toggle) {
        boolean open(int i) { return (storyMask & 1 << i) != 0; }
        // Reveal only the first gap, even if the server supplies non-contiguous milestones.
        boolean visible(int i) { return open(i) || (storyMask & ((1 << i) - 1)) == (1 << i) - 1; }
        int status(int i) {
            if (tier == i + 1) return 0;
            if (tier > i + 1) return 1;
            return (witnessMask & 1 << i) != 0 ? 2 : 3;
        }
        String state(int i) {
            return switch (status(i)) {
                case 0 -> "当前生效";
                case 1 -> "已继承";
                case 2 -> "已见证";
                default -> "未解锁";
            };
        }
    }

    private record Line(int y, int x, String text, int color, int symbol) {}
    private final List<Line> lines = new ArrayList<>();
    private final BookArt art;
    private final int width;
    private final int chapter;
    private final int index;
    private final boolean locked;
    private int height;

    BookPage(BookArt art, Progress data, int width, boolean skills, int index) {
        this.art = art;
        this.width = width;
        this.index = index;
        this.chapter = skills ? -1 : index;
        this.locked = !skills && !data.open(index);
        if (skills) {
            Skill skill = data.skills[index];
            section(0, "阶位属性 · " + data.state(index));
            String[] stats = STATS[index].split("  ");
            String row = "";
            for (String stat : stats) {
                String next = row.isEmpty() ? stat : row + "  " + stat;
                if (art.width(next) > width && !row.isEmpty()) {
                    paragraph(row);
                    row = stat;
                } else row = next;
            }
            paragraph(row);
            section(1, "能力");
            paragraph(skill.key + " · " + ABILITIES[index]);
            if (index == 3) paragraph(data.toggle + " · 切换固定目标触手\n水下呼吸/陆地回复II");
            if (index == 5) paragraph("50%闪避；清Buff/禁疗；狱火龙卷；四柱护体");
            section(3, "冷却" + COOLDOWNS[index]);
            section(2, "解锁条件");
            // FinalePathProgress.reconcileTier uses consecutive witness bits, not SKILL_QUESTS.
            if (index > 0) paragraph("前置：" + NUMBERS[index - 1] + " · " + SKILLS[index - 1]);
            paragraph("击败" + skill.boss + "或获得" + skill.drop + (skill.missing ? "（图标缺失）" : ""));
        } else if (locked) {
            height = 72;
            centered("尚未解锁", PLUM);
            centered("解锁条件：" + CONDITIONS[index], INK);
        } else {
            height = 44;
            paragraph(data.story.apply(index));
            height += 36;
        }
    }

    private void centered(String s, int color) {
        lines.add(new Line(height, (width - art.width(s)) / 2, s, color, -1));
        height += 15;
    }

    private void section(int symbol, String s) {
        if (height > 0) height += 4;
        lines.add(new Line(height + 2, 16, s, PLUM, symbol));
        height += 16;
    }

    private void paragraph(String s) {
        for (String rest : s.split("\\R", -1)) {
            if (rest.isEmpty()) height += 5;
            while (!rest.isEmpty()) {
                String part = art.fit(rest, width);
                int end = part.isEmpty() ? rest.offsetByCodePoints(0, 1) : part.length();
                // Avoid a closing punctuation mark at the start of a CJK line, or splitting a stat value.
                if (end < rest.length() && end > 1) {
                    int split = end;
                    if ("，。；：、！？）】”》」".indexOf(rest.charAt(end)) >= 0) split = rest.offsetByCodePoints(end, -1);
                    else if (isValue(rest.charAt(end))) {
                        while (split > 0 && isValue(rest.charAt(split - 1))) --split;
                    }
                    if (split > 0) end = split;
                }
                lines.add(new Line(height, 0, rest.substring(0, end), INK, -1));
                height += 13;
                rest = rest.substring(end).stripLeading();
            }
        }
    }

    private static boolean isValue(char c) { return c == '+' || c == '%' || c >= '0' && c <= '9'; }
    int height() { return height; }

    void draw(Box b, int offset) {
        int top = b.y() - offset + (locked ? Math.max(0, (b.h() - height) / 2) : 0);
        art.clip(b);
        try {
            if (chapter < 0 && b.h() - height >= 48) {
                art.stamp(b.center(), top + (height + b.h()) / 2, index);
            } else if (chapter >= 0) {
                if (locked) art.blit(b.center() - 56, top, 264, 164, 112, 66);
                else {
                    if (offset < 38) art.landscape(b.center(), top, chapter);
                    if (top + height - 34 < b.bottom()) art.blit(b.center() - 54, top + height - 34, 132, 204, 108, 32);
                }
            }
            for (Line line : lines) {
                int y = top + line.y;
                // Page turns overlap by 12 px so no line is lost at the seam.
                if (y < b.y()) continue;
                if (y + 10 > b.bottom()) break;
                if (line.symbol >= 0) art.blit(b.x(), y - 2, 300 + line.symbol * 16, 74, 13, 13);
                art.text(line.text, b.x() + line.x, y, line.color);
            }
        } finally {
            art.unclip();
        }
    }
}
