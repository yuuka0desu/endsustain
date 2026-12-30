package com.endsustain.client;

import com.endsustain.EndSustain;
import com.endsustain.entity.boss.FinaleEndsustainEntity;
import com.endsustain.entity.boss.FinaleSkill;
import com.endsustain.entity.boss.StarfallLattice;
import com.endsustain.entity.boss.FinalePattern.Shape;
import com.endsustain.entity.boss.FinalePattern.Zone;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** Ground warnings are independent of the player's particle settings and of the boss' frustum. */
@Mod.EventBusSubscriber(modid=EndSustain.MOD_ID, value=Dist.CLIENT)
public final class FinaleTelegraphs {
    private static final int VIOLET=0xBE64FF, PALE=0xFFE0FF;
    private final Matrix4f pose;
    private final Vec3 camera;
    private final VertexConsumer out;
    private final VertexConsumer triangles;
    private final VertexConsumer lines;
    private final ClientLevel level;
    private final BlockPos.MutableBlockPos block=new BlockPos.MutableBlockPos();
    private Vec3 triangleEnd;
    private double y;
    private FinaleTelegraphs(Matrix4f pose,Vec3 camera,VertexConsumer out,VertexConsumer triangles,
                             VertexConsumer lines,ClientLevel level) {
        this.pose=pose; this.camera=camera; this.out=out; this.triangles=triangles;
        this.lines=lines; this.level=level;
    }
    @SubscribeEvent public static void draw(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft mc=Minecraft.getInstance();
        if (mc.level==null) return;
        Vec3 eye=event.getCamera().getPosition();
        var bosses=mc.level.getEntitiesOfClass(FinaleEndsustainEntity.class,AABB.ofSize(eye,144,160,144),
                b->!b.cast().zones().isEmpty() || b.cast().state()==FinaleSkill.CURTAIN);
        if (bosses.isEmpty()) return;
        var buffers=mc.renderBuffers().bufferSource();
        RenderType type=RenderType.debugQuads();
        RenderType triangleType=RenderType.debugFilledBox();
        RenderType lineType=RenderType.lines();
        var renderer=new FinaleTelegraphs(event.getPoseStack().last().pose(),eye,buffers.getBuffer(type),
                buffers.getBuffer(triangleType),buffers.getBuffer(lineType),mc.level);
        for (var boss:bosses) {
            float age=boss.getPoseTime(event.getPartialTick());
            if (boss.cast().state()==FinaleSkill.CURTAIN) {
                renderer.starfallDome(boss,age);
                continue;
            }
            renderer.y=boss.cast().y();
            for (Zone zone:boss.cast().zones()) renderer.render(zone,age);
        }
        buffers.endBatch(type);
        buffers.endBatch(triangleType);
        buffers.endBatch(lineType);
    }
    /** 半球警示底边与实际 64 格强杀圆盘重合。 */
    private void starfallDome(FinaleEndsustainEntity boss,double age) {
        final int rings=12, slices=48;
        final double radius=StarfallLattice.DISK_RADIUS;
        final double baseY=boss.cast().y()-StarfallLattice.DEPTH;
        double fade=Math.max(0,Math.min(1,(StarfallLattice.DURATION-age)/8.0));
        int fillAlpha=(int)((46+26*Math.sin(Math.min(1,age/StarfallLattice.DURATION)*Math.PI))*fade);
        int edgeAlpha=(int)(235*fade);
        for (int ring=0;ring<rings;ring++) {
            double lo=ring*Math.PI/(2*rings), hi=(ring+1)*Math.PI/(2*rings);
            for (int slice=0;slice<slices;slice++) {
                double a=slice*2*Math.PI/slices, b=(slice+1)*2*Math.PI/slices;
                Vec3 p00=domePoint(boss.getX(),baseY,boss.getZ(),radius,lo,a);
                Vec3 p01=domePoint(boss.getX(),baseY,boss.getZ(),radius,lo,b);
                Vec3 p10=domePoint(boss.getX(),baseY,boss.getZ(),radius,hi,a);
                Vec3 p11=domePoint(boss.getX(),baseY,boss.getZ(),radius,hi,b);
                triangle(p00,p10,p11,0xB26BFF,fillAlpha);
                triangle(p00,p11,p01,0xB26BFF,fillAlpha);
                line(p00,p01,0xE0AEFF,(int)(80*fade));
                line(p00,p11,0xE0AEFF,(int)(80*fade));
            }
        }
        for (int slice=0;slice<slices;slice+=2) {
            double a=slice*2*Math.PI/slices;
            line(domePoint(boss.getX(),baseY,boss.getZ(),radius,0,a),
                    domePoint(boss.getX(),baseY,boss.getZ(),radius,Math.PI/2,a),0xE0AEFF,(int)(150*fade));
        }
        // 底边用三条贴近的同心环描粗，保证 64 格强杀边界一眼可见。
        for (int band=0;band<3;band++) {
            double ringRadius=radius-band*0.45;
            int ringAlpha=band==0?edgeAlpha:band==1?(int)(edgeAlpha*0.66):(int)(edgeAlpha*0.36);
            for (int slice=0;slice<slices;slice++) {
                double a=slice*2*Math.PI/slices, b=(slice+1)*2*Math.PI/slices;
                line(domePoint(boss.getX(),baseY,boss.getZ(),ringRadius,0,a),
                        domePoint(boss.getX(),baseY,boss.getZ(),ringRadius,0,b),0xFFE8FF,ringAlpha);
            }
        }
    }
    private static Vec3 domePoint(double x,double y,double z,double r,double elevation,double azimuth) {
        double[] point=StarfallLattice.warningDomePoint(x,y,z,r,elevation,azimuth);
        return new Vec3(point[0],point[1],point[2]);
    }
    private void triangle(Vec3 a,Vec3 b,Vec3 c,int color,int alpha) {
        if (triangleEnd==null) {
            vertex3(triangles,a,color,alpha); vertex3(triangles,b,color,alpha); vertex3(triangles,c,color,alpha);
        } else {
            // debugFilledBox uses TRIANGLE_STRIP: degenerate bridges isolate each surface facet.
            vertex3(triangles,triangleEnd,color,alpha); vertex3(triangles,triangleEnd,color,alpha);
            vertex3(triangles,a,color,alpha); vertex3(triangles,a,color,alpha);
            vertex3(triangles,b,color,alpha); vertex3(triangles,c,color,alpha);
        }
        triangleEnd=c;
    }
    private void line(Vec3 a,Vec3 b,int color,int alpha) {
        vertexLine(a,color,alpha); vertexLine(b,color,alpha);
    }
    private void vertex3(VertexConsumer target,Vec3 point,int color,int alpha) {
        target.vertex(pose,(float)(point.x-camera.x),(float)(point.y-camera.y),(float)(point.z-camera.z))
                .color(color>>16,(color>>8)&255,color&255,alpha).endVertex();
    }
    private void vertexLine(Vec3 point,int color,int alpha) {
        lines.vertex(pose,(float)(point.x-camera.x),(float)(point.y-camera.y),(float)(point.z-camera.z))
                .color(color>>16,(color>>8)&255,color&255,alpha).normal(0,1,0).endVertex();
    }
    private void render(Zone zone,double age) {
        if (age<zone.show() || age>zone.end()+3) return;
        boolean hot=age>=zone.start()-3;
        int tint=switch (zone.shape()) {
            case BOLT -> 0x85DEFF;
            case WAVE -> 0xFF935B;
            case DASH -> 0xE585FF;
            case SECTOR -> 0xDCA5FF;
            case ANNULUS -> 0xFF63B7;
            default -> VIOLET;
        };
        int color=hot ? PALE : tint;
        double charge=Math.min(1,(age-zone.show())/Math.max(1,zone.start()-zone.show()));
        int glow=hot ? 238 : (int)(128+76*charge+26*Math.cos(age*.52));
        if (zone.linear()) {
            double w=zone.width(), l=zone.length();
            for (double d=0;d<l;d+=1) {
                double b=Math.min(l,d+1);
                lane(zone,d,b,-w,w,tint,hot?79:42);
                if (!hot && d<=l*charge && b>=l*charge) lane(zone,d,b,-w*.65,w*.65,PALE,162);
                lane(zone,d,b,-w,-w+.055,color,glow);
                lane(zone,d,b,w-.055,w,color,glow);
                if (d%3==0) lane(zone,d,Math.min(l,d+.16),-w*.5,w*.5,PALE,154);
            }
            if (age>=zone.start()) lane(zone,zone.front(age-1),zone.front(age),-w,w,PALE,220);
        } else {
            double inner=zone.inner(age), outer=zone.outer(age);
            int slices=Math.max(24,(int)(outer*zone.arc()*3));
            double step=2*zone.arc()/slices;
            for (int i=0;i<slices;i++) {
                double a=zone.angle()-zone.arc()+i*step;
                for (double r=inner;r<outer;r+=1) arc(zone,a,a+step,r,Math.min(outer,r+1),tint,hot?95:44);
                if (!hot && outer-inner>.3) {
                    double rim=inner+(outer-inner)*charge;
                    arc(zone,a,a+step,Math.max(inner,rim-.07),rim,PALE,156);
                }
                arc(zone,a,a+step,outer-.10,outer,color,glow);
                if (inner>.1) arc(zone,a,a+step,inner,inner+.095,color,glow);
                if (i%4==0) arc(zone,a,a+step*.52,outer-.34,outer-.13,PALE,glow);
                if (zone.shape()==Shape.WAVE && age<zone.start()) arc(zone,a,a+step,10.91,11, VIOLET,170);
                if (zone.arc()<Math.PI && (i==0 || i==slices-1)) {
                    double edge=zone.angle()+(i==0?-1:1)*zone.arc();
                    double max=zone.shape()==Shape.WAVE ? 11 : outer;
                    for (int r=0;r<max;r++) arc(zone,edge-.009,edge+.009,r,Math.min(max,r+1),PALE,glow);
                }
            }
        }
    }
    private void lane(Zone z,double a,double b,double left,double right,int color,int alpha) {
        lanePoint(z,a,left,color,alpha); lanePoint(z,b,left,color,alpha);
        lanePoint(z,b,right,color,alpha); lanePoint(z,a,right,color,alpha);
    }
    private void lanePoint(Zone z,double d,double w,int color,int alpha) {
        vertex(z.atX(d)+z.dz()*w,z.atZ(d)-z.dx()*w,color,alpha);
    }
    private void arc(Zone z,double a,double b,double inner,double outer,int color,int alpha) {
        polar(z,a,inner,color,alpha); polar(z,a,outer,color,alpha);
        polar(z,b,outer,color,alpha); polar(z,b,inner,color,alpha);
    }
    private void polar(Zone zone,double a,double r,int color,int alpha) {
        vertex(zone.x()+Math.sin(a)*r,zone.z()+Math.cos(a)*r,color,alpha);
    }
    private void vertex(double x,double z,int color,int alpha) {
        double height=y;
        for (int dy=1;dy>=-3;dy--) {
            block.set(x,Math.floor(y)+dy,z);
            var shape=level.getBlockState(block).getCollisionShape(level,block);
            if (!shape.isEmpty()) { height=block.getY()+shape.max(net.minecraft.core.Direction.Axis.Y); break; }
        }
        out.vertex(pose,(float)(x-camera.x),(float)(height+.035-camera.y),(float)(z-camera.z))
                .color(color>>16,(color>>8)&255,color&255,alpha).endVertex();
    }
}
