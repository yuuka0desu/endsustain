package com.endsustain.entity.boss;

import java.util.List;

/** Authored 20 Hz skill frames. FinaleTempo maps them to world ticks for both combat and rendering. */
public enum FinaleSkill {
    MOON(1, "弧月双斩", 0, 0, 4.6, 26, 14, 55, .88),
    CROSSBOW(2, "星弩交织", 0, 7, 22, 318, 16, 82, .76),
    SPIKES(3, "烬钉贯地", 1, 7, 17, 44, 16, 108, 1.12),
    RING(4, "逆火回廊", 1, 7, 10, 50, 18, 134, 1.08),
    WINGS(5, "暮翼折返", 2, 5, 7, 48, 20, 145, 1.16),
    ECLIPSE(6, "终幕·星蚀", 2, 7, 12, 62, 40, 230, 1.48),
    ULTIMATE(9, "终焉裁决", 0, 0, Double.POSITIVE_INFINITY, 84, 24, 400, 1.8),
    BARRAGE(10, "回生连弩", 2, 7, 24, 310, 14, 164, 0),
    DRAW(13, "蘸酱·拔刀二连", 0, 0, 7, 25, 25, 100, 1),
    PIERCE(14, "万猪穿心", 0, 4, 7, 34, 26, 200, 1),
    // Original barrage fires on entry and again on each of ticks 1..60 inclusive.
    BLACK_HOLE(15,"黑洞",12,100), MAGIC_MISSILE(16,"魔法飞弹",0,7,64,72,10,120,6),
    STARFALL(17,"星海落瀑",18,1), CHAOS_ORB(18,"混沌烈焰",14,1),
    DEVOUR(19,"死亡烟雾",10,1), RAY_OF_SIPHONING(20,"湮灭射线",35,1),
    DANMAKU_BARRAGE(21,"弹幕",1000,1), GLACIER_STRIKE(22,"冰山撞击",8,1),
    EARTHQUAKE(23,"地震",80,1), RENDING_CRYSTAL(24,"撕裂聚晶",10,1),
    CULT_CRYSTAL(25,"邪教聚晶",10,1), CORRUPTING_CRYSTAL(26,"腐化聚晶",10,1),
    WITHER_CRYSTAL(27,"凋零聚晶",10,1), BINDING_CRYSTAL(28,"束缚聚晶",10,1),
    SHOCKING_CRYSTAL(29,"雷击聚晶",10,1);

    public final int id, phase, lastHit, recovery, cooldown;
    public final String title;
    public final double min, max, power;
    public static final double MELEE_RANGE = 7;
    public static final int TRANSITION = 7, CURTAIN = 8, THROW = 9, RAPID = 10, CLEAVE = 11, PRELUDE = 12;
    public static final int WINDUP = 60, RELEASE = 24, SLASH = 20, STOP = 28, THROW_EFFECT = 44, DISARM_TICKS = 200;
    public static final int BARRAGE_INTERVAL = 2, BARRAGE_TICKS = 15*20;
    public static final int DRAW_FIRST = 14, SPELL_START = 12;
    public static final List<FinaleSkill> ALL = List.of(values());

    FinaleSkill(int id,String title,int fallbackDamage,int channelTicks) {
        this(id,title,0,7,64,SPELL_START+channelTicks-1,10,channelTicks+60,fallbackDamage);
    }
    FinaleSkill(int id, String title, int phase, double min, double max, int lastHit,
                int recovery, int cooldown, double power) {
        this.id=id; this.title=title; this.phase=phase; this.min=min; this.max=max;
        this.lastHit=lastHit; this.recovery=recovery; this.cooldown=cooldown; this.power=power;
    }
    public boolean legacySpell() { return id>=BLACK_HOLE.id && id<=SHOCKING_CRYSTAL.id; }
    public boolean crystal() { return legacySpell() && id>=RENDING_CRYSTAL.id; }
    public boolean bow() { return this==CROSSBOW || this==BARRAGE; }
    public boolean usesBlade() { return this==DRAW || this==PIERCE; }
    public boolean melee() { return this==MOON || this==WINGS || usesBlade(); }
    public boolean usesZones() { return !legacySpell() && this!=BARRAGE && this!=ULTIMATE && this!=PIERCE; }
    public static int branch(boolean throwBlade) { return throwBlade ? THROW : CLEAVE; }
    public static boolean frozen(int state) { return state==CLEAVE; }
    public static boolean bladePose(int state) { return state==DRAW.id || state==PIERCE.id; }
    public static boolean bladeDrawn(int state, int frame) {
        return bladePose(state) && frame>=8 && frame<(state==DRAW.id ? DRAW : PIERCE).duration()-8;
    }
    static boolean bladeStrike(int state,int tick) {
        return state==DRAW.id && (tick==DRAW_FIRST || tick==DRAW.lastHit) || state==PIERCE.id && tick==PIERCE.lastHit;
    }
    static double spread(int index,int count) { return (index-(count-1)*.5)*4; }
    static boolean tracksPose(int state) { return state>0; }
    static int poseTick(int state,int age) { return state==THROW || state==CLEAVE ? Math.max(0,age-WINDUP) : age; }
    static float poseTime(int frame,int elapsed,int interval,float partial) {
        return frame+Math.min(1F,(elapsed+partial)/Math.max(1,interval));
    }
    public int firstShot() { return lastHit-BARRAGE_TICKS+BARRAGE_INTERVAL; }
    public boolean fires(int tick) {
        return bow() && tick>=firstShot() && tick<=lastHit && (tick-firstShot())%BARRAGE_INTERVAL==0;
    }
    public boolean leftShot(int tick) { return this==CROSSBOW && ((tick-firstShot())/BARRAGE_INTERVAL & 1)!=0; }
    public static boolean locksStride(int state) {
        return state==TRANSITION || state==CURTAIN || state==PRELUDE || state==THROW || state==CLEAVE || bladePose(state) || state>=BLACK_HOLE.id;
    }
    public static int phaseFor(int official,double fraction) {
        return Math.max(official,fraction<=.33 ? 2 : fraction<=.66 ? 1 : 0);
    }
    public boolean allowsPhase(int stage) { return stage>=phase && (!usesBlade() || stage<2); }
    public boolean available(int stage,double distance,long tick,long ready) {
        if (tick<ready || !allowsPhase(stage)) return false;
        if (this==ULTIMATE) return true;
        return melee()==(distance<MELEE_RANGE) && distance>=min && distance<=max;
    }
    public int duration() { return lastHit+recovery; }
}
