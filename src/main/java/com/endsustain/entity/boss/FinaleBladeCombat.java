package com.endsustain.entity.boss;

import com.endsustain.compat.CompatHandler;
import java.util.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import net.minecraftforge.registries.ForgeRegistries;

/** Per-encounter state. Only a successful draw may borrow the empty main hand. */
final class FinaleBladeCombat {
    private record Shot(Entity entity,float damage,int born) {}
    private record Servant(UUID id,long expiry) {}
    private static final ResourceLocation SERVANT=new ResourceLocation("goety","zpiglin_servant");
    private final FinaleEndsustainEntity boss;
    private final List<Shot> shots=new ArrayList<>();
    private final Deque<Servant> servants=new ArrayDeque<>();
    private ItemStack blade=ItemStack.EMPTY, candidate=ItemStack.EMPTY;
    private long checkedAt=Long.MIN_VALUE, summonAt;
    private int fired,hits,transformed,bonusHits,debuffs,summoned;

    FinaleBladeCombat(FinaleEndsustainEntity boss) { this.boss=boss; }
    boolean holding() { return !blade.isEmpty() && boss.getMainHandItem()==blade; }
    boolean ready() {
        if (holding()) return true;
        if (!boss.getMainHandItem().isEmpty() || !CompatHandler.hasFinaleBlade()) return false;
        long now=boss.level().getGameTime();
        if (now!=checkedAt) {
            checkedAt=now;
            candidate=PigBladeCompat.acquire(boss);
        }
        return !candidate.isEmpty();
    }
    boolean begin() {
        if (!ready() || holding()) return false;
        blade=candidate;
        candidate=ItemStack.EMPTY;
        checkedAt=Long.MIN_VALUE;
        boss.setItemInHand(InteractionHand.MAIN_HAND,blade);
        return holding();
    }
    String status() {
        if (!CompatHandler.hasFinaleBlade()) return "";
        return " 持刀="+holding()+" 耀魂="+(holding()?PigBladeCompat.souls(blade):0)
                +" 飞剑="+fired+" 命中="+hits+" 猪化="+transformed+" 附伤="+bonusHits+" 负面="+debuffs+" 仆从="+summoned
                +" 在途="+shots.size();
    }
    void close(boolean interrupted) {
        if (holding()) boss.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
        blade=ItemStack.EMPTY;
        for (var shot:shots) shot.entity.discard();
        shots.clear();
        fired=hits=transformed=bonusHits=debuffs=summoned=0;
        if (interrupted && boss.level() instanceof ServerLevel level) {
            while (!servants.isEmpty()) dismiss(level,servants.removeFirst());
        }
    }
    boolean tick(ServerLevel level,Player target,FinaleSkill skill,int age) {
        if (!holding()) return false;
        // A hurt callback can interrupt this very cast. Never iterate a live list across it.
        for (Shot shot:List.copyOf(shots)) {
            if (!holding()) return false;
            if (!advance(level,shot,age)) { shots.remove(shot); shot.entity.discard(); }
        }
        if (!holding() || !boss.validTarget(target)) return false;
        if (skill==FinaleSkill.PIERCE && age>=9 && age<skill.lastHit && age%2==0) {
            level.sendParticles(ParticleTypes.REVERSE_PORTAL,boss.getX(),boss.getY()+1.1,boss.getZ(),6,.5,.4,.5,.06);
        }
        if (!FinaleSkill.bladeStrike(skill.id,age)) return true;
        var dir=target.getBoundingBox().getCenter().subtract(origin()).normalize();
        if (skill==FinaleSkill.PIERCE) {
            boss.playSound(SoundEvents.TRIDENT_THROW,1.8f,.85f);
            return PigBladeCompat.release(boss,blade,dir,this);
        }
        double amount=PigBladeCompat.swing(boss,blade,age);
        if (!holding() || amount<=0) return false;
        boss.playSound(SoundEvents.PLAYER_ATTACK_SWEEP,1.5f,age==FinaleSkill.DRAW_FIRST ? 1.25f : .85f);
        // The short melee arc is the same fixed sector that players see on the ground.
        var zone=boss.cast().zones().get(age==FinaleSkill.DRAW_FIRST ? 0 : 1);
        for (var p:List.copyOf(level.players())) {
            if (boss.validTarget(p) && zone.contains(p.getX(),p.getZ(),age)
                    && Math.abs(p.getY()-boss.getY())<2.35 && boss.hasLineOfSight(p)) {
                com.endsustain.combat.FinaleDamage.percent(boss,p,com.endsustain.combat.FinaleDamage.CUT);
                if (!holding()) return false;
            }
        }
        // Keep the second swing in the original sector; pitching to eye height is allowed.
        var forward=new Vec3(zone.dx(),0,zone.dz());
        double horizontal=Math.max(.01,dir.horizontalDistance());
        launch(forward.scale(horizontal).add(0,dir.y,0).normalize(),PigBladeCompat.slashDamage(blade,amount));
        return true;
    }
    private Vec3 origin() {
        // Model-space palm samples from tools/model/convert.py, in blocks at boss scale.
        int age=boss.getPoseTick();
        double forward=age==FinaleSkill.DRAW_FIRST ? .54710 : age==FinaleSkill.DRAW.lastHit ? .56125 : .56911;
        double up=age==FinaleSkill.DRAW_FIRST ? 1.18871 : age==FinaleSkill.DRAW.lastHit ? 1.18219 : 1.18423;
        Vec3 grip=boss.position().add(new Vec3(.20342,up,forward).yRot(-boss.yBodyRot*(float)Math.PI/180));
        return clip((ServerLevel)boss.level(),boss.getEyePosition(),grip).getType()==HitResult.Type.MISS ? grip : boss.getEyePosition();
    }
    void launch(Vec3 direction,double damage) {
        if (!holding() || damage<=0 || direction.lengthSqr()<.99) return;
        Entity sword=PigBladeCompat.spawn((ServerLevel)boss.level(),boss,origin(),direction);
        if (sword!=null) {
            shots.add(new Shot(sword,(float)damage,boss.getPoseTick()));
            fired++;
        }
    }
    private boolean valid(LivingEntity e) {
        if (e==boss || e.isRemoved() || !e.isAlive() || e.isSpectator() || e.isInvulnerable() || boss.isAlliedTo(e)) return false;
        if (e instanceof Player p) return boss.validTarget(p);
        if (!(e instanceof Mob) || e instanceof TamableAnimal t && t.isTame() || e instanceof OwnableEntity o && o.getOwnerUUID()!=null) return false;
        var key=ForgeRegistries.ENTITY_TYPES.getKey(e.getType());
        return key!=null && !"endsustain".equals(key.getNamespace()) && !"finale_blade".equals(key.getNamespace())
                && !e.getTags().contains(FinaleBladeMinions.TAG) && !e.getPersistentData().getBoolean("finale_blade_pig_minion");
    }
    private BlockHitResult clip(ServerLevel level,Vec3 from,Vec3 to) {
        return level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,boss));
    }
    private boolean advance(ServerLevel level,Shot shot,int age) {
        Entity sword=shot.entity;
        if (sword.isRemoved() || age-shot.born>20) return false;
        Vec3 from=sword.position(), to=from.add(sword.getDeltaMovement());
        BlockHitResult block=clip(level,from,to);
        double nearest=from.distanceToSqr(block.getLocation());
        LivingEntity victim=null;
        for (var e:level.getEntitiesOfClass(LivingEntity.class,new AABB(from,to).inflate(.55),this::valid)) {
            AABB box=e.getBoundingBox().inflate(.55);
            Vec3 at=box.contains(from) ? from : box.clip(from,to).orElse(null);
            if (at==null || from.distanceToSqr(at)>=nearest || clip(level,from,e.getBoundingBox().getCenter()).getType()!=HitResult.Type.MISS) continue;
            nearest=from.distanceToSqr(at);
            victim=e;
        }
        if (victim!=null) {
            hit(level,victim,shot.damage);
            return false;
        }
        if (block.getType()!=HitResult.Type.MISS || age-shot.born>=20) return false;
        sword.setPos(to);
        return true;
    }
    private void hit(ServerLevel level,LivingEntity target,float damage) {
        hits++;
        if (!(target instanceof Player) && !(target instanceof Pig)) {
            var replacement=PigBladeCompat.transform(target,boss,damage);
            if (replacement!=null) { target=replacement; transformed++; }
        }
        if (!holding()) return;
        summon(level,target);
        double fraction=boss.combat().current()==FinaleSkill.DRAW ? com.endsustain.combat.FinaleDamage.WAVE : com.endsustain.combat.FinaleDamage.PIERCE;
        if (!com.endsustain.combat.FinaleDamage.percent(boss,target,fraction) || !holding() || !target.isAlive()) return;
        if (level.random.nextFloat()<PigBladeCompat.debuffChance()) {
            var effect=switch(level.random.nextInt(5)) {
                case 0 -> new MobEffectInstance(MobEffects.WITHER,100);
                case 1 -> new MobEffectInstance(MobEffects.POISON,100);
                case 2 -> new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,80);
                case 3 -> new MobEffectInstance(MobEffects.WEAKNESS,120);
                default -> new MobEffectInstance(MobEffects.HUNGER,120);
            };
            if (target.addEffect(effect,boss)) debuffs++;
        }
        double ratio=PigBladeCompat.bonus(blade);
        if (ratio<0) return;
        level.playSound(null,target.blockPosition(),SoundEvents.PIG_HURT,SoundSource.HOSTILE,1,1);
        if (ratio>0 && com.endsustain.combat.FinaleDamage.percent(boss,target,ratio)) bonusHits++;
    }
    private void summon(ServerLevel level,LivingEntity target) {
        if (level.getGameTime()<summonAt || !ForgeRegistries.ENTITY_TYPES.containsKey(SERVANT)) return;
        var type=ForgeRegistries.ENTITY_TYPES.getValue(SERVANT);
        if (type==null || !(type.create(level) instanceof Mob mob)) return;
        mob.moveTo(target.position());
        mob.setCustomName(Component.literal("猪咪仆从"));
        mob.addTag(FinaleBladeMinions.TAG);
        mob.getPersistentData().putUUID(FinaleBladeMinions.OWNER,boss.getUUID());
        var hp=mob.getAttribute(Attributes.MAX_HEALTH);
        if (hp!=null) { hp.setBaseValue(40); mob.setHealth(mob.getMaxHealth()); }
        var attack=mob.getAttribute(Attributes.ATTACK_DAMAGE);
        if (attack!=null) attack.setBaseValue(20);
        if (!level.addFreshEntity(mob)) return;
        if (!holding()) { mob.discard(); return; }
        while (servants.size()>=3) dismiss(level,servants.removeFirst());
        servants.addLast(new Servant(mob.getUUID(),level.getGameTime()+PigBladeCompat.lifetime()));
        summoned++;
        summonAt=level.getGameTime()+200;
        mob.setTarget(boss.getTarget());
        level.sendParticles(ParticleTypes.WITCH,mob.getX(),mob.getY()+1,mob.getZ(),12,.3,.5,.3,.08);
    }
    private void dismiss(ServerLevel level,Servant servant) {
        var entity=level.getEntity(servant.id);
        if (entity!=null && entity.getTags().contains(FinaleBladeMinions.TAG)) entity.discard();
    }
    boolean ownsMinion(UUID id) { return servants.stream().anyMatch(s -> s.id.equals(id)); }
    void tickMinions(ServerLevel level,Player p) {
        // A servant can outlast a completed cast, but not the end of the blade phases.
        if (!servants.isEmpty() && !boss.phaseAllows(FinaleSkill.DRAW)) {
            while (!servants.isEmpty()) dismiss(level,servants.removeFirst());
            return;
        }
        servants.removeIf(servant -> {
            if (!(level.getEntity(servant.id) instanceof Mob mob) || !mob.isAlive()) return true;
            if (level.getGameTime()>=servant.expiry) { dismiss(level,servant); return true; }
            if (mob.getTarget()!=p) mob.setTarget(p);
            return false;
        });
    }
}
