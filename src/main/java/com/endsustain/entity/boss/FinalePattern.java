package com.endsustain.entity.boss;

import java.util.ArrayList;
import java.util.List;

/** Immutable world-space cast geometry, shared by the damage test and the ground renderer.
 * Angles start on +Z and increase towards +X. No entity lookups or random rolls during playback. */
public final class FinalePattern {
    private FinalePattern() {}
    public enum Shape { SECTOR, BOLT, CIRCLE, WAVE, DASH, ANNULUS }
    public static final double PI = Math.PI;

    public record Zone(Shape shape, int beat, int show, int start, int end,
                       double x, double z, double angle, double length, double width, double arc) {
        public double dx() { return Math.sin(angle); }
        public double dz() { return Math.cos(angle); }
        public double atX(double distance) { return x + dx() * distance; }
        public double atZ(double distance) { return z + dz() * distance; }
        public boolean active(int tick) { return tick >= start && tick <= end; }
        public boolean linear() { return shape == Shape.DASH || shape == Shape.BOLT; }
        public double front(double tick) {
            return length * Math.max(0, Math.min(1, (tick - start + 1) / (end - start + 1)));
        }
        public double radius(double tick) {
            return shape == Shape.WAVE ? 1 + (length - 1) * Math.min(1, Math.max(0, (tick-start)/(end-start))) : length;
        }
        public double inner(double tick) {
            return switch (shape) {
                case WAVE -> radius(tick) - width;
                case ANNULUS -> width;
                default -> 0;
            };
        }
        public double outer(double tick) { return radius(tick) + (shape == Shape.WAVE ? width : 0); }
        public boolean contains(double px, double pz, int tick) {
            if (!active(tick)) return false;
            double rx = px-x, rz = pz-z;
            double forward = rx*dx()+rz*dz();
            if (linear()) return forward >= front(tick-1) && forward <= front(tick)
                    && Math.abs(rx*dz()-rz*dx()) <= width;
            double d = Math.hypot(rx,rz);
            return d >= inner(tick) && d <= outer(tick) && (arc >= PI || forward >= d*Math.cos(arc));
        }
    }

    @FunctionalInterface public interface PathLimit {
        double clear(boolean dash, double x, double z, double angle, double requested);
    }

    public static List<Zone> build(FinaleSkill skill, double x, double z, double angle, double distance, PathLimit limit) {
        List<Zone> zones = new ArrayList<>();
        double dx = Math.sin(angle), dz = Math.cos(angle);
        if (!skill.usesZones()) return List.of();
        switch (skill) {
            case DRAW -> {
                zones.add(new Zone(Shape.SECTOR,0,0,FinaleSkill.DRAW_FIRST,FinaleSkill.DRAW_FIRST,x,z,angle,3.6,0,1.15));
                zones.add(new Zone(Shape.SECTOR,1,12,skill.lastHit,skill.lastHit,x,z,angle,3.6,0,1.15));
            }
            case MOON -> {
                zones.add(new Zone(Shape.SECTOR,0,0,14,14,x,z,angle-.28,4.6,0,1.05));
                zones.add(new Zone(Shape.SECTOR,1,10,26,26,x,z,angle+.28,4.6,0,1.05));
            }
            case CROSSBOW -> {
                // Original opening warnings only; the physical arrows own all damage.
                for (int beat=0; beat<2; beat++) {
                    int sign = beat==0 ? 1 : -1;
                    double ox=x+sign*dz*.65, oz=z-sign*dx*.65;
                    int start=20+12*beat;
                    for (int i=-2; i<=2; i++) {
                        double direction=angle+i*.245-sign*.07;
                        double length=limit.clear(false,ox,oz,direction,24);
                        if (length > .2) zones.add(new Zone(Shape.BOLT,beat,beat*12,start,start+11,
                                ox,oz,direction,length,.43,0));
                    }
                }
            }
            case SPIKES -> {
                for (int i=0; i<3; i++) {
                    double d = Math.max(3.7, Math.min(17,distance)) + (i-1)*3;
                    zones.add(new Zone(Shape.CIRCLE,i,i*7,24+i*10,24+i*10,x+dx*d,z+dz*d,angle,1.95,0,PI));
                }
            }
            case RING -> zones.add(new Zone(Shape.WAVE,0,0,30,50,x,z,angle+PI+.65,11,.6,PI-.46));
            case WINGS -> {
                double a=angle+.40;
                double first=limit.clear(true,x,z,a,Math.min(10,distance*.8));
                if (first < 2) break;
                zones.add(new Zone(Shape.DASH,0,0,20,28,x,z,a,first,1.35,0));
                double mx=x+Math.sin(a)*first, mz=z+Math.cos(a)*first;
                double secondAngle=Math.atan2(x+dx*distance-mx,z+dz*distance-mz);
                double second=limit.clear(true,mx,mz,secondAngle,Math.min(10,Math.hypot(x+dx*distance-mx,z+dz*distance-mz)+2));
                if (second > .25) zones.add(new Zone(Shape.DASH,1,12,40,48,mx,mz,secondAngle,second,1.35,0));
            }
            case ECLIPSE -> {
                zones.add(new Zone(Shape.CIRCLE,0,0,40,40,x,z,angle,5,0,PI));
                zones.add(new Zone(Shape.ANNULUS,1,40,62,62,x,z,angle,12,5,PI));
            }
        }
        return List.copyOf(zones);
    }
}
