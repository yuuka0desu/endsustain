package com.endsustain.entity.boss;

import java.util.List;
import com.endsustain.entity.boss.FinalePattern.Zone;
import static com.endsustain.entity.boss.FinaleSkill.*;

/** Runs without bootstrapping Minecraft. */
public final class FinalePatternTest {
    private static int checks;
    private static void check(boolean ok) {
        checks++;
        if (!ok) throw new AssertionError("Finale regression #"+checks);
    }
    private static List<Zone> pattern(FinaleSkill skill) {
        return FinalePattern.build(skill,0,0,0,8,(dash,x,z,a,d)->d);
    }
    private static void checkTempo() {
        for (var skill:ALL) {
            var zones=pattern(skill);
            int lastDuration=Integer.MAX_VALUE, lastCooldown=Integer.MAX_VALUE, lastRelease=Integer.MAX_VALUE;
            for (int phase=0;phase<3;phase++) {
                var tempo=FinaleTempo.forSkill(skill,phase);
                int firstHit=skill.bow() ? skill.firstShot() : skill.legacySpell() ? SPELL_START
                        : skill==ULTIMATE ? WINDUP+SLASH : zones.isEmpty() ? skill.lastHit : zones.get(0).start();
                int duration=tempo.ticks(skill.duration());
                check(tempo.percent()==(skill.melee() ? 125+phase*25 : 100+phase*20));
                check(duration<lastDuration && tempo.ticks(skill.cooldown)<lastCooldown && tempo.ticks(firstHit)<lastRelease);
                lastDuration=duration; lastCooldown=tempo.ticks(skill.cooldown); lastRelease=tempo.ticks(firstHit);
                int visited=0, shots=0, strikes=0, channels=0;
                for (int elapsed=1;elapsed<duration;elapsed++) {
                    int pose=tempo.pose(skill.id,elapsed,zones);
                    check(tempo.interpolate(skill.id,elapsed-1,zones,1)==pose);
                    check(tempo.interpolate(skill.id,elapsed-1,zones,.5f)<=pose);
                    check(tempo.first(elapsed)<=tempo.through(elapsed));
                    for (int frame=tempo.first(elapsed);frame<=tempo.through(elapsed);frame++) {
                        check(++visited==frame && tempo.ticks(frame)==elapsed);
                        if (skill.fires(frame)) { check(pose==frame); shots++; }
                        if (bladeStrike(skill.id,frame)) { check(pose==frame); strikes++; }
                        if (skill.legacySpell() && frame==SPELL_START) check(pose==frame);
                        if (skill==MAGIC_MISSILE && frame>=SPELL_START && frame<=skill.lastHit) channels++;
                    }
                }
                check(visited>=skill.lastHit);
                check(shots==(skill.bow()?150:0));
                check(strikes==(skill==DRAW?2:skill==PIERCE?1:0));
                check(channels==(skill==MAGIC_MISSILE?61:0));
                if (!skill.bow()) for (var zone:zones) {
                    check(tempo.ticks(zone.start())>tempo.ticks(zone.show()));
                    for (int frame:new int[]{zone.start(),zone.end()}) {
                        int pose=tempo.pose(skill.id,tempo.ticks(frame),zones);
                        check(pose==frame && FinaleMotion.frame(skill.id,pose)==frame);
                    }
                }
                if (skill==ULTIMATE) for (int branch:new int[]{THROW,CLEAVE}) {
                    int contact=branch==THROW ? RELEASE : SLASH;
                    int effect=branch==THROW ? THROW_EFFECT : STOP;
                    check(tempo.pose(branch,tempo.ticks(WINDUP+contact),zones)==contact);
                    check(tempo.ticks(WINDUP)+tempo.branchTicks(effect)==tempo.ticks(WINDUP+effect));
                    check(tempo.branchTicks(effect)>tempo.branchTicks(contact));
                    check(tempo.ticks(WINDUP+RELEASE)+tempo.ticks(22)<duration);
                }
            }
        }
        check(new FinaleTempo(0).equals(FinaleTempo.NORMAL));
        for (int state:new int[]{TRANSITION,CURTAIN}) for (int t=0;t<=80;t++)
            check(FinaleTempo.NORMAL.pose(state,t,List.of())==t);
    }
    public static void main(String[] args) {
        checkTempo();
        FinaleStride stride = new FinaleStride();
        for (int tick=0;tick<120;tick++) {
            double end = stride.phase(1);
            stride.tick(tick%6==4 ? 0 : tick%2==0 ? .11 : .17,tick%6!=5,false);
            check(Math.abs(stride.phase(0)-end)<1e-8);
            check(stride.pace()==FinaleStride.Pace.WALK);
            check(stride.phase(.5)==stride.phase(.5));
        }
        for (int tick=0;tick<20;tick++) stride.tick(.25,true,false);
        check(stride.pace()==FinaleStride.Pace.RUN);
        stride.tick(.2,true,true);
        check(stride.pace()==FinaleStride.Pace.STILL && stride.phase(0)==stride.phase(1));
        stride.tick(6,true,false);
        check(stride.pace()==FinaleStride.Pace.STILL);
        check(FinaleSkill.phaseFor(0,.67)==0 && FinaleSkill.phaseFor(0,.66)==1);
        check(FinaleSkill.phaseFor(0,.33)==2 && FinaleSkill.phaseFor(2,1)==2);
        check(!WINGS.available(1,6,40,20) && !WINGS.available(2,6,19,20) && WINGS.available(2,6,20,20));
        check(DRAW_FIRST==14 && DRAW.lastHit==25 && PIERCE.lastHit==34 && SLASH==20 && STOP==28);
        check(MOON.duration()==40 && SPIKES.duration()==60 && RING.duration()==68 && WINGS.duration()==68 && ECLIPSE.duration()==102);
        check(ULTIMATE.duration()==108 && ULTIMATE.cooldown==400 && DRAW.cooldown==100 && PIERCE.cooldown==200);
        for (int state=1;state<=14;state++) {
            if (state==RAPID || state==CROSSBOW.id) continue;
            float prev=0;
            for (int step=0;step<=420;step++) {
                float frame=FinaleMotion.frame(state,step*.25f);
                check(Float.isFinite(frame) && frame>=prev); prev=frame;
            }
        }
        for (var s:ALL) if (s.usesZones() && !s.bow()) for (var z:pattern(s)) {
            check(FinaleMotion.frame(s.id,z.start())==z.start());
            check(FinaleMotion.frame(s.id,z.end())==z.end());
        }
        for (var s:List.of(DRAW,PIERCE)) for (int t:new int[]{7,8,s.lastHit,s.duration()-9,s.duration()-8})
            check(FinaleMotion.frame(s.id,t)==t);
        check(FinaleMotion.frame(THROW,24)==24 && FinaleMotion.frame(CLEAVE,20)==20);
        check(FinaleMotion.frame(THROW,10)>10 && FinaleMotion.frame(CLEAVE,8)>8 && FinaleMotion.frame(DRAW.id,4)>4);
        check(WINDUP==60 && SLASH<STOP && RELEASE==24 && DISARM_TICKS==200);
        check(!frozen(branch(true)) && frozen(branch(false)) && !frozen(PRELUDE));
        check(tracksPose(PRELUDE) && tracksPose(THROW) && tracksPose(CURTAIN) && !tracksPose(0));
        check(poseTick(PRELUDE,59)==59 && poseTick(THROW,60)==0 && poseTick(THROW,84)==RELEASE);
        check(poseTick(CURTAIN,79)==79 && poseTick(CLEAVE,80)==SLASH && poseTick(RAPID,12)==12);
        for (int interval : new int[]{1,4,6}) {
            float previous=0;
            for (int age=WINDUP;age<ULTIMATE.duration();age++) {
                int frame=poseTick(THROW,age);
                for (int i=0;i<interval*2+3;i++) {
                    float t=poseTime(frame,i/2,interval,(i%2)*.5F);
                    check(t>=previous && t>=frame && t<=frame+1 && (age>=84 || t<=RELEASE));
                    previous=t;
                }
            }
        }
        check(!BARRAGE.available(0,8,0,0) && !BARRAGE.available(1,8,0,0) && BARRAGE.available(2,8,0,0));
        check(DRAW.available(0,6.99,5,5) && !DRAW.available(0,7,6,5));
        check(!PIERCE.available(0,3.99,5,5) && PIERCE.available(1,6,5,5) && !PIERCE.available(1,7,5,5));
        check(ALL.stream().filter(FinaleSkill::legacySpell).count()==15 && ALL.stream().filter(FinaleSkill::crystal).count()==6);
        check(ULTIMATE.available(0,0,0,0) && ULTIMATE.available(2,64,20,20));
        check(SPELL_START==12 && MAGIC_MISSILE.lastHit-SPELL_START==60 && BLACK_HOLE.lastHit-SPELL_START+1==100);
        for (var s:ALL) for (int stage=0;stage<=2;stage++) for (double distance:new double[]{0,3,4.6,6.99,7,8,32,64}) {
            if (s==ULTIMATE) check(s.available(stage,distance,400,400) && !s.available(stage,distance,399,400));
            else if (s.available(stage,distance,1,1)) check(s.melee()==(distance<7));
        }
        check(MOON.cooldown==55 && SPIKES.cooldown==108 && RING.cooldown==134 && WINGS.cooldown==145 && ECLIPSE.cooldown==230);
        check(CROSSBOW.cooldown==82 && BARRAGE.cooldown==164 && CROSSBOW.recovery==16 && BARRAGE.recovery==14);
        check(BLACK_HOLE.available(0,7,0,0) && !BLACK_HOLE.available(0,6.99,0,0));
        for (var s:ALL) {
            for (int stage=0;stage<3;stage++) {
                boolean expected = s==DRAW || s==PIERCE ? stage<2 : stage>=s.phase;
                check(s.allowsPhase(stage)==expected);
                check(s.available(stage,s.min,5,5)==expected);
                check(s.available(stage,s.max,5,5)==(expected && (!s.melee() || s.max<MELEE_RANGE)));
                check(!s.available(stage,s.min,4,5));
            }
        }
        check(!DRAW.allowsPhase(phaseFor(0,.33)) && !PIERCE.allowsPhase(phaseFor(2,1)));
        check(DRAW.duration()==50 && PIERCE.duration()==60 && !PIERCE.usesZones());
        for (int state=0;state<=PRELUDE;state++) check(!bladeDrawn(state,14));
        check(pattern(DRAW).size()==2 && pattern(DRAW).get(0).contains(0,3,14));
        check(!pattern(DRAW).get(1).contains(0,3.7,25));
        for (var s:List.of(DRAW,PIERCE)) {
            check(locksStride(s.id) && tracksPose(s.id) && bladePose(s.id));
            check(!bladeDrawn(s.id,7) && bladeDrawn(s.id,8));
            check(bladeDrawn(s.id,s.duration()-9) && !bladeDrawn(s.id,s.duration()-8));
            check(bladeDrawn(s.id,s.lastHit));
            int releases=0;
            for (int t=0;t<s.duration();t++) {
                if (bladeStrike(s.id,t)) releases++;
                for (int interval:new int[]{1,4,6}) {
                    check(poseTick(s.id,t)==t);
                    check(poseTime(t,interval*2,interval,.75f)==t+1);
                }
            }
            check(releases==(s==DRAW ? 2 : 1));
        }
        for (int count=1;count<=64;count++) for (int i=0;i<count;i++) {
            check(spread(i,count)==-spread(count-1-i,count));
            check(i==0 || spread(i,count)-spread(i-1,count)==4);
        }
        check(spread(0,10)==-18 && spread(9,10)==18);
        for (var bow:List.of(CROSSBOW,BARRAGE)) {
            int arrows=0,left=0;
            int first=bow==CROSSBOW ? 20 : 12;
            for (int i=0;i<bow.duration();i++) {
                if (!bow.fires(i)) continue;
                check(i==first+2*arrows);
                check(bow.leftShot(i)==(bow==CROSSBOW && arrows%2==1));
                if (bow.leftShot(i)) left++;
                int aim=bow.leftShot(i) ? 32 : bow==BARRAGE && i==bow.lastHit ? 50 : first;
                check(FinaleMotion.frame(bow.id,i)==aim);
                check(FinaleMotion.frame(bow.id,i+1)>aim);
                arrows++;
            }
            check(arrows==150 && left==(bow==CROSSBOW ? 75 : 0));
            check(bow.lastHit+2-first==300 && !bow.fires(first-2) && !bow.fires(first+300));
        }
        check(BladeSweep.grazed(0,2,3,0,0,6) && !BladeSweep.grazed(0,2.001,3,0,0,6));
        check(!BladeSweep.grazed(0,0,9,0,0,6) && !BladeSweep.grazed(-2.01,0,0,1,0,0));
        check(BladeSweep.grazed(1,0,0,0,0,0) && BladeSweep.remaining(13)==6.5f);
        for (FinaleSkill s : FinaleSkill.ALL) {
            List<Zone> zones=pattern(s);
            if (!s.usesZones()) { check(zones.isEmpty()); continue; }
            check(zones.stream().mapToInt(Zone::end).max().orElseThrow()==(s==CROSSBOW ? 43 : s.lastHit));
            for (Zone z : zones) {
                check(z.start()-z.show() >= 12 && z.end() < s.duration());
                check(!z.active(z.start()-1) && !z.active(z.end()+1));
                check(!z.contains(0,0,z.end()+1));
                if (z.linear()) for (int tick=z.start();tick<=z.end();tick++) {
                    double middle=(z.front(tick)+z.front(tick-1))/2;
                    check(z.contains(z.atX(middle),z.atZ(middle),tick));
                    check(!z.contains(z.atX(middle),z.atZ(middle),tick+1));
                }
            }
        }
        var moon=pattern(MOON);
        check(moon.get(0).contains(0,3,14) && !moon.get(1).contains(0,-3,26));
        var fire=pattern(RING).get(0);
        check(fire.contains(0,-6,40) && !fire.contains(0,6,30));
        check(!fire.contains(6*Math.sin(.65),6*Math.cos(.65),40));
        var spikes=pattern(SPIKES);
        check(spikes.get(1).contains(0,8,34) && !spikes.get(2).contains(0,8,44));
        var eclipse=pattern(ECLIPSE);
        check(eclipse.get(0).contains(0,4,40) && !eclipse.get(1).contains(0,4,62));
        check(!eclipse.get(0).contains(0,7,40) && eclipse.get(1).contains(0,7,62));
        check(!eclipse.get(1).contains(0,12.1,62));
        check(FinalePattern.build(WINGS,0,0,0,8,(dash,x,z,a,d)->.5).isEmpty());
        check(FinalePattern.build(CROSSBOW,0,0,0,8,(dash,x,z,a,d)->3).stream().allMatch(z->z.length()==3));
        var dash=pattern(WINGS);
        check(dash.get(0).atX(dash.get(0).length())==dash.get(1).x());
        check(dash.get(0).atZ(dash.get(0).length())==dash.get(1).z());
        System.out.println("Finale combat checks: "+checks);
        FinaleStarfallTest.main(args);
    }
}
