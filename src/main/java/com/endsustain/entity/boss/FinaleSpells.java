package com.endsustain.entity.boss;

import com.endsustain.EndSustain;
import com.endsustain.combat.FinaleDamage;
import com.endsustain.compat.goety.GoetyCompat;
import com.endsustain.compat.irons.IronsSpellbooksCompat;
import java.util.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import static com.endsustain.entity.boss.FinaleSkill.*;

/** A projectile can land after recovery. Attribute it at spawn, not by whichever skill is current at impact. */
@Mod.EventBusSubscriber(modid=EndSustain.MOD_ID)
public final class FinaleSpells {
    private final FinaleEndsustainEntity boss;
    private final Set<Entity> live=Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Entity> holes=Collections.newSetFromMap(new IdentityHashMap<>());
    private static final ThreadLocal<FinaleSpells> CASTING=new ThreadLocal<>();
    private static final String OWNER="EndsustainFinaleSpellOwner";
    private double total,bonus;
    private int nativeCasts,fallbacks;
    FinaleSpells(FinaleEndsustainEntity boss) { this.boss=boss; }
    String status() { return " 法术实伤="+total+" 真伤="+bonus+" 原生="+nativeCasts+" 回退="+fallbacks; }
    @SubscribeEvent public static void spawned(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var e=event.getEntity();
        if (event.loadedFromDisk()) {
            if (e.getPersistentData().hasUUID(OWNER)) event.setCanceled(true);
            return;
        }
        var cast=CASTING.get();
        if (cast==null || cast.boss.level()!=level || !spellEntity(e)) return;
        e.getPersistentData().putUUID(OWNER,cast.boss.getUUID());
        cast.live.add(e);
        if (cast.boss.combat().current()==BLACK_HOLE && e.getClass().getSimpleName().equals("BlackHole")) cast.holes.add(e);
    }
    private static boolean spellEntity(Entity e) {
        if (e instanceof SpellProjectile) return true;
        String name=e.getClass().getName();
        return !(e instanceof LivingEntity) && (name.startsWith("io.redspace.ironsspellbooks.") || name.startsWith("com.Polarice3.Goety.")
                || name.startsWith("com.github.tartaricacid.touhoulittlemaid.") || name.startsWith("com.rinko1231.peyroscythe."));
    }
    // Native area effects may report only the direct entity, even after the casting animation ends.
    public static FinaleSpells tracked(Entity entity) {
        if (entity == null || entity instanceof LivingEntity || !(entity.level() instanceof ServerLevel level)
                || !level.getServer().isSameThread() || !spellEntity(entity)) return null;
        var data=entity.getPersistentData();
        if (!data.hasUUID(OWNER) || !(level.getEntity(data.getUUID(OWNER)) instanceof FinaleEndsustainEntity owner)) return null;
        var spells=owner.combat().spells();
        return spells.live.contains(entity) ? spells : null;
    }
    public static FinaleSpells source(LivingEntity victim,DamageSource source) {
        if (!(victim.level() instanceof ServerLevel)) return null;
        Entity direct=source.getDirectEntity();
        if (direct!=null && spellEntity(direct)) {
            if (source.getEntity() instanceof FinaleEndsustainEntity b) return b.combat().spells();
            return tracked(direct);
        }
        if (source.getEntity() instanceof FinaleEndsustainEntity b && (direct==b || direct==null)) {
            var skill=b.combat().current();
            if (CASTING.get()==b.combat().spells() || skill==SPIKES || skill==RING || skill==ECLIPSE) return b.combat().spells();
        }
        return null;
    }
    public void damage(LivingEntity victim,float actual) {
        if (!(actual>0) || !Float.isFinite(actual) || victim==boss) return;
        total+=actual;
        if (FinaleDamage.spellBonus(boss,victim,actual)) bonus+=actual*.01;
    }
    void clean(boolean interrupted) {
        if (live.isEmpty() && holes.isEmpty()) return;
        if (interrupted) {
            for (var e:List.copyOf(live)) if (!e.isRemoved()) e.discard();
            live.clear();
        } else live.removeIf(Entity::isRemoved);
        for (var e:holes) if (!e.isRemoved()) e.discard();
        holes.clear();
    }
    void tick(ServerLevel level,ServerPlayer target,FinaleSkill skill,int age) {
        int t=age-SPELL_START;
        if (t<0) return;
        if (skill==BLACK_HOLE) {
            if (age==skill.lastHit+1) clean(false);
            if (age<=skill.lastHit) { boss.getNavigation().stop(); boss.setDeltaMovement(Vec3.ZERO); boss.hurtMarked=true; }
        }
        if (age>skill.lastHit || t!=0 && skill!=MAGIC_MISSILE) return;
        Vec3 dir=target.getEyePosition().subtract(boss.getEyePosition());
        boss.setXRot((float)-Math.toDegrees(Math.atan2(dir.y,dir.horizontalDistance())));
        if (t%10==0) boss.playSound(SoundEvents.EVOKER_CAST_SPELL,1.2f,1.35f);
        var previous=CASTING.get();
        CASTING.set(this);
        try {
            for (int n=0;n<(skill==MAGIC_MISSILE ? 3 : 1) && boss.combat().current()==skill && target.isAlive();n++) {
                String id=skill.name().toLowerCase(Locale.ROOT);
                boolean ok=skill.crystal() ? GoetyCompat.castCrystal(boss,target,id) : switch (skill) {
                    case DANMAKU_BARRAGE, GLACIER_STRIKE, EARTHQUAKE -> special(level,target,skill);
                    default -> IronsSpellbooksCompat.castSpell(boss,target,id);
                };
                if (ok) nativeCasts++;
                if (skill==STARFALL) meteors(level,target);
                else if (!ok) {
                    fallbacks++;
                    var shot=new SpellProjectile(level,boss,target,(float)skill.power);
                    shot.setPos(boss.getX(),boss.getEyeY()-.3,boss.getZ());
                    shot.setDeltaMovement(target.getEyePosition().subtract(shot.position()).normalize().scale(.8));
                    level.addFreshEntity(shot);
                }
            }
        } finally {
            if (previous==null) CASTING.remove(); else CASTING.set(previous);
        }
    }
    private void meteors(ServerLevel level,ServerPlayer target) {
        for (int i=0;i<12;i++) {
            double a=level.random.nextDouble()*Math.PI*2,r=level.random.nextDouble()*5.5;
            Vec3 at=target.position().add(Math.cos(a)*r,18+level.random.nextDouble()*8,Math.sin(a)*r);
            var shot=new SpellProjectile(level,boss,null,(float)STARFALL.power,3);
            shot.setPos(at);
            shot.setDeltaMovement(target.position().add(0,.5,0).subtract(at).normalize().scale(1.6+level.random.nextDouble()*.45).add(0,-.75,0));
            level.addFreshEntity(shot);
        }
        level.sendParticles(ParticleTypes.END_ROD,target.getX(),target.getY()+1,target.getZ(),60,5.5,.2,5.5,.05);
        boss.playSound(SoundEvents.GENERIC_EXPLODE,1.8f,.75f);
    }
    private boolean special(ServerLevel world,ServerPlayer target,FinaleSkill skill) {
        try {
            if (skill==DANMAKU_BARRAGE) {
                String pkg="com.github.tartaricacid.touhoulittlemaid.entity.projectile.Danmaku";
                var c=Class.forName(pkg+"Shoot"); var color=Class.forName(pkg+"Color"); var type=Class.forName(pkg+"Type");
                Object shoot=c.getMethod("create").invoke(null);
                c.getMethod("setWorld",Level.class).invoke(shoot,world);
                c.getMethod("setThrower",LivingEntity.class).invoke(shoot,boss);
                c.getMethod("setTarget",LivingEntity.class).invoke(shoot,target);
                c.getMethod("setColor",color).invoke(shoot,color.getField("PURPLE").get(null));
                c.getMethod("setType",type).invoke(shoot,type.getField("BIG_BALL").get(null));
                c.getMethod("setDamage",float.class).invoke(shoot,(float)skill.power);
                c.getMethod("setVelocity",float.class).invoke(shoot,1.8f);
                c.getMethod("setInaccuracy",float.class).invoke(shoot,0f);
                c.getMethod("setGravity",float.class).invoke(shoot,0f);
                c.getMethod("setFanNum",int.class).invoke(shoot,4);
                c.getMethod("setYawTotal",double.class).invoke(shoot,Math.toRadians(12));
                c.getMethod("fanShapedShot").invoke(shoot);
                world.sendParticles(ParticleTypes.WITCH,boss.getX(),boss.getEyeY(),boss.getZ(),32,.6,.45,.6,.12);
                return true;
            }
            Entity entity;
            if (skill==GLACIER_STRIKE) {
                var c=Class.forName("com.rinko1231.peyroscythe.spellentity.ice.GlacierIceBlockProjectile");
                entity=(Entity)c.getConstructor(Level.class,LivingEntity.class,LivingEntity.class).newInstance(world,boss,target);
                entity.setPos(target.position().add(0,20,0)); entity.setDeltaMovement(0,-2.4,0);
                c.getMethod("setScaleFactor",float.class).invoke(entity,2f);
                entity.hurtMarked=true;
                world.sendParticles(ParticleTypes.SNOWFLAKE,target.getX(),target.getY()+12,target.getZ(),80,2,7,2,.08);
            } else {
                var c=Class.forName("io.redspace.ironsspellbooks.entity.spells.EarthquakeAoe");
                entity=(Entity)c.getConstructor(Level.class).newInstance(world);
                entity.setPos(target.position());
                c.getMethod("setDamage",float.class).invoke(entity,(float)skill.power);
                c.getMethod("setRadius",float.class).invoke(entity,8f);
                c.getMethod("setDuration",int.class).invoke(entity,100);
                c.getMethod("setEffectDuration",int.class).invoke(entity,80);
                c.getMethod("setSlownessAmplifier",int.class).invoke(entity,3);
            }
            if (entity instanceof Projectile p) p.setOwner(boss);
            return world.addFreshEntity(entity);
        } catch (ClassNotFoundException absent) { return false; }
        catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            EndSustain.LOGGER.warn("原法术 {} 施放失败，改用备用弹",skill,e); return false;
        }
    }
}
