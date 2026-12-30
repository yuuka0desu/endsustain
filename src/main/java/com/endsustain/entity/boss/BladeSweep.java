package com.endsustain.entity.boss;

/** Squared distance to a finite segment, not its infinite extension or a cube around the end. */
final class BladeSweep {
    private BladeSweep() {}
    static final double RADIUS = 2;
    static double closest(double x,double y,double z,double dx,double dy,double dz) {
        double lengthSq=dx*dx+dy*dy+dz*dz;
        return lengthSq<1e-12 ? 0 : Math.max(0,Math.min(1,(x*dx+y*dy+z*dz)/lengthSq));
    }
    static boolean grazed(double x,double y,double z,double dx,double dy,double dz) {
        double t=closest(x,y,z,dx,dy,dz);
        x-=dx*t; y-=dy*t; z-=dz*t;
        return x*x+y*y+z*z<=RADIUS*RADIUS;
    }
    static float remaining(float health) { return health*.5f; }
}
