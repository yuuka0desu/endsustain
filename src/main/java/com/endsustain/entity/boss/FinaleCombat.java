package com.endsustain.entity.boss;

import com.endsustain.entity.boss.FinalePattern.Zone;
import com.endsustain.entity.boss.FinalePattern.Shape;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** All simulation, including the two moving hit volumes, belongs to this boss. No global timer or orphan projectiles. */
final class FinaleCombat {
    private final FinaleEndsustainEntity boss;
    private final EnumMap<FinaleSkill,Long> ready = new EnumMap<>(FinaleSkill.class);
    private final Map<UUID,Integer> hitBeats = new HashMap<>();
    private net.minecraft.world.damagesource.DamageSource zoneSource;
    private FinaleSkill current, previous;
    private UUID targetId;
    private long nextCast, lastTick = Long.MIN_VALUE;

    private final FinaleBladeCombat blade;
    private final FinaleSpells spells;
    String bladeStatus() {
        return blade.status() + (current!=null && current.bow() ? " 弩箭="+shots.fired() : "") + spells.status();
    }
    boolean bladeReady() { return blade.ready(); }
    boolean holdingBlade() { return blade.holding(); }
    boolean ownsMinion(UUID id) { return blade.ownsMinion(id); }
    private final FinaleUltimate ultimate;
    private final FinaleProjectiles shots;
    FinaleCombat(FinaleEndsustainEntity boss) {
        this.boss=boss;
        blade=new FinaleBladeCombat(boss);
        spells=new FinaleSpells(boss);
        shots=new FinaleProjectiles(boss);
        ultimate=new FinaleUltimate(boss,shots);
    }
    FinaleSkill current() { return current; }
    FinaleSpells spells() { return spells; }
    boolean rooted() {
        return current != null && !(current == FinaleSkill.CROSSBOW && boss.getPoseTick()<16);
    }
    boolean closeIn(double distance) {
        return current == null && distance > 3.5 && ready.getOrDefault(FinaleSkill.MOON,0L) <= boss.level().getGameTime();
    }
    void cancel() { finish(true); }
    private void finish(boolean interrupted) {
        blade.close(interrupted);
        spells.clean(interrupted);
        if (current!=null && current.legacySpell()) boss.setXRot(0);
        if (current == null) return;
        if (current==FinaleSkill.ULTIMATE) ultimate.cancel();
        shots.clear();
        current = null;
        targetId = null;
        hitBeats.clear();
        nextCast = boss.level().getGameTime()+boss.cast().tempo().gap();
        zoneSource=null;
        boss.setCast(FinaleCast.IDLE);
    }
    void tick(ServerLevel level) {
        long now = level.getGameTime();
        if (now == lastTick) return;
        lastTick = now;
        if (!boss.canFight() || !(boss.getTarget() instanceof Player p) || !boss.validTarget(p)) {
            cancel();
            return;
        }
        blade.tickMinions(level,p);
        if (current != null) {
            if (!p.getUUID().equals(targetId) || current.usesBlade() && !boss.phaseAllows(current)) {
                cancel();
                return;
            }
            var skill=current;
            var tempo=boss.cast().tempo();
            int elapsed=boss.getAttackTick();
            if (elapsed>=tempo.ticks(skill.duration())) { finish(false); return; }
            if (skill.bow()) {
                if (!boss.phaseAllows(skill)) { cancel(); return; }
                shots.track(p); // Estimate velocity once per real tick, not once per animation frame.
            }
            // Visit every crossed frame, including one-frame hits, both parts of a dash and channel cleanup.
            // A damage callback may end this cast before the second frame.
            for (int age=tempo.first(elapsed); age<=tempo.through(elapsed) && current==skill; age++) {
                if (!boss.validTarget(p)) { cancel(); return; }
                if (skill!=FinaleSkill.ULTIMATE) faceAttack();
                if (skill.usesBlade()) {
                    if (!blade.tick(level,p,skill,age)) { cancel(); return; }
                } else if (skill==FinaleSkill.ULTIMATE) {
                    if (!ultimate.tick(level,age)) { cancel(); return; }
                } else if (skill.bow()) {
                    if (skill.fires(age)) shots.fire(level,(ServerPlayer)p,skill,age);
                } else if (skill.legacySpell()) {
                    spells.tick(level,(ServerPlayer)p,skill,age);
                } else play(level,age);
            }
            return;
        }
        if (now < nextCast || !boss.onGround() || !boss.hasLineOfSight(p)) return;
        double distance = boss.distanceTo(p);
        int stage = boss.combatPhase();
        // Roll independently of pool size: extra spell integrations must not dilute the finisher.
        boolean finisher=now>=ready.getOrDefault(FinaleSkill.ULTIMATE,0L);
        List<FinaleSkill> options = new ArrayList<>();
        for (FinaleSkill s : FinaleSkill.ALL) {
            if (s==FinaleSkill.ULTIMATE) continue;
            if (!s.available(stage,distance,now,ready.getOrDefault(s,0L)) || s.usesBlade() && !blade.ready()) continue;
            options.add(s);
            if (stage == s.phase) options.add(s);
        }
        if (options.stream().anyMatch(s->s != previous)) options.removeIf(s->s == previous);
        if (finisher && (options.isEmpty() || boss.getRandom().nextInt(6)==0)) {
            if (!start(FinaleSkill.ULTIMATE,p)) nextCast=now+5;
        } else if (options.isEmpty() || !start(options.get(boss.getRandom().nextInt(options.size())),p)) nextCast=now+5;
    }
    boolean start(FinaleSkill skill, Player player) { return start(skill,player,0); }
    boolean start(FinaleSkill skill, Player player,int debugBranch) {
        if (current != null || !boss.canFight() || !boss.validTarget(player)) return false;
        double x=boss.getX(), z=boss.getZ();
        double angle = Math.atan2(player.getX()-x,player.getZ()-z);
        double distance = Math.hypot(player.getX()-x, player.getZ()-z);
        List<Zone> zones = FinalePattern.build(skill,x,z,angle,distance,this::limit);
        if (zones.isEmpty() && skill.usesZones() || !(player instanceof ServerPlayer target)
                || skill==FinaleSkill.BARRAGE && !boss.phaseAllows(skill)) return false;
        if (skill.usesBlade() && (!boss.phaseAllows(skill) || !boss.hasLineOfSight(player) || !blade.begin())) return false;
        long now = boss.level().getGameTime();
        current = previous = skill;
        var tempo=FinaleTempo.forSkill(skill,boss.combatPhase());
        ready.put(skill,now+tempo.ticks(skill.cooldown));
        targetId = player.getUUID();
        hitBeats.clear();
        zoneSource=zones.isEmpty() ? null : boss.damageSources().mobAttack(boss);
        int pose=skill==FinaleSkill.ULTIMATE ? FinaleSkill.PRELUDE : skill.id;
        boss.setCast(new FinaleCast(pose,now,boss.getY(),zones,tempo));
        if (rooted()) boss.getNavigation().stop();
        if (skill==FinaleSkill.ULTIMATE) ultimate.begin(target,debugBranch);
        faceAttack();
        boss.playSound(SoundEvents.AMETHYST_BLOCK_CHIME,2f,skill.usesBlade() ? 1.15f : skill.legacySpell() ? 1.2f : 1.4f-skill.id*.1f);
        return true;
    }
    void faceAttack() {
        if (current==null) return;
        if (current==FinaleSkill.ULTIMATE) { ultimate.face(); return; }
        if (current.bow() || current.legacySpell() || current==FinaleSkill.PIERCE) {
            var target=boss.getTarget();
            if (target!=null) {
                float yaw=(float)-Math.toDegrees(Math.atan2(target.getX()-boss.getX(),target.getZ()-boss.getZ()));
                boss.setYRot(yaw); boss.yBodyRot=boss.yHeadRot=yaw;
            }
            return;
        }
        var zones = boss.cast().zones();
        Zone z=zones.get(0);
        double a = switch (current) {
            case RING -> z.angle()-Math.PI-.65;
            case MOON -> z.angle()+.28;
            case WINGS -> zones.get(boss.getPoseTick()>z.end() ? zones.size()-1 : 0).angle();
            default -> z.angle();
        };
        float yaw=(float)-Math.toDegrees(a);
        boss.setYRot(yaw); boss.yBodyRot=yaw; boss.yHeadRot=yaw;
    }
    private void play(ServerLevel level, int age) {
        int sounded=-1;
        List<ServerPlayer> targets=null;
        for (Zone zone : boss.cast().zones()) {
            if (!zone.active(age)) continue;
            if (age==zone.start() && sounded!=zone.beat()) {
                boss.playSound(switch (zone.shape()) {
                    case BOLT -> SoundEvents.CROSSBOW_SHOOT;
                    case DASH, SECTOR -> SoundEvents.PLAYER_ATTACK_SWEEP;
                    case WAVE -> SoundEvents.FIRECHARGE_USE;
                    default -> SoundEvents.AMETHYST_CLUSTER_BREAK;
                },2f,.85f+zone.beat()*.18f);
                sounded=zone.beat();
            }
            if (zone.shape()==Shape.DASH && !dash(zone,age)) { cancel(); return; }
            if (zone.shape()==Shape.CIRCLE && current==FinaleSkill.SPIKES)
                level.sendParticles(ParticleTypes.REVERSE_PORTAL,zone.x(),boss.cast().y()+.6,zone.z(),35,.65,.8,.65,.05);
            if (zone.shape()==Shape.BOLT) {
                double d=zone.front(age);
                level.sendParticles(ParticleTypes.END_ROD,zone.atX(d),boss.cast().y()+1.15,zone.atZ(d),2,.05,.05,.05,.01);
            }
            int flag=1<<zone.beat();
            if (targets==null) targets=List.copyOf(level.players());
            for (ServerPlayer p : targets) {
                if (!boss.validTarget(p) || Math.abs(p.getY()-boss.cast().y())>2.35) continue;
                int hit=hitBeats.getOrDefault(p.getUUID(),0);
                if ((hit&flag)!=0 || !zone.contains(p.getX(),p.getZ(),age)) continue;
                Vec3 origin = zone.shape()==Shape.BOLT ? new Vec3(zone.x(),boss.cast().y()+1.15,zone.z()) : boss.getEyePosition();
                if (!clear(origin,p.getBoundingBox().getCenter())) continue;
                hitBeats.put(p.getUUID(),hit|flag);
                p.hurt(zoneSource,(float)(boss.getAttributeValue(Attributes.ATTACK_DAMAGE)*current.power));
                if (boss.isRemoved() || current==null) return;
            }
        }
    }
    private boolean dash(Zone zone,int age) {
        double d=zone.front(age), x=zone.atX(d), z=zone.atZ(d);
        Vec3 step=new Vec3(x-boss.getX(),0,z-boss.getZ());
        if (step.lengthSqr()>2.25 || !boss.safeFooting(BlockPos.containing(x,boss.getY(),z))) return false;
        boss.move(MoverType.SELF,step);
        return Math.hypot(boss.getX()-x,boss.getZ()-z)<.12;
    }
    private boolean clear(Vec3 from, Vec3 to) {
        return boss.level().clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,boss)).getType()==HitResult.Type.MISS;
    }
    private double limit(boolean dash, double x, double z, double angle, double requested) {
        double dx=Math.sin(angle), dz=Math.cos(angle);
        if (!dash) {
            Vec3 start = new Vec3(x,boss.getY()+1.15,z);
            if (!clear(boss.getEyePosition(),start)) return 0;
            var result=boss.level().clip(new ClipContext(start,start.add(dx*requested,0,dz*requested),
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,boss));
            return start.distanceTo(result.getLocation());
        }
        for (double d=.25;d<=requested+.249;d+=.25) {
            double px=x+dx*Math.min(d,requested), pz=z+dz*Math.min(d,requested);
            if (!boss.safeFooting(BlockPos.containing(px,boss.getY(),pz)) ||
                    !boss.level().noCollision(boss,boss.getBoundingBox().move(px-boss.getX(),0,pz-boss.getZ()))) return d-.25;
        }
        return requested;
    }
}
