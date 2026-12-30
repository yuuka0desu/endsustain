package com.endsustain.entity.boss;

import software.bernie.geckolib.core.animatable.model.CoreGeoBone;
import software.bernie.geckolib.core.animatable.model.CoreGeoModel;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.AnimationState;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.core.state.BoneSnapshot;
import java.util.Map;

final class FinaleAnimations {
    private static final RawAnimation BLINK = loop("blink"), CLOSED = loop("closed");
    private static final RawAnimation[] ACTION = {
            null, once("crescent"), once("volley"), once("impale"), once("corridor"),
            once("return"), once("eclipse"), once("phase"), once("curtain"),
            once("blade_throw"), once("healing_barrage"), once("cleave_pass"), once("prelude"),
            once("pig_draw"), once("pig_pierce")
    };
    private enum Gait {
        IDLE("idle"), WALK("walk"), RUN("run"), SLEEP("sleep"), WAKE("wake");
        final RawAnimation legs, body;
        Gait(String name) {
            legs = name.equals("wake") ? once("legs."+name) : loop("legs."+name);
            body = name.equals("wake") ? once("body."+name) : loop("body."+name);
        }
    }
    private static RawAnimation loop(String name) { return RawAnimation.begin().thenLoop(name); }
    private static RawAnimation once(String name) { return RawAnimation.begin().thenPlayAndHold(name); }

    static void register(FinaleEndsustainEntity boss, AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new Track(boss,false),new Track(boss,true),
                new AnimationController<>(boss,"eyes",0,state -> state.setAndContinue(
                        boss.isSleeping() || boss.getTailKillDoom() ? CLOSED : BLINK)));
    }
    private static Gait gait(FinaleEndsustainEntity boss) {
        if (boss.isSleeping()) return Gait.SLEEP;
        if (FinaleSkill.locksStride(boss.getAttackState())) return Gait.IDLE;
        if (boss.wakeAge()<10 && boss.getAttackState()==0) return Gait.WAKE;
        return switch (boss.stride.pace()) {
            case STILL -> Gait.IDLE;
            case WALK -> Gait.WALK;
            case RUN -> Gait.RUN;
        };
    }
    /** Pose selection consumes the same tick-clock on both tracks. Rendering never advances it. */
    private static final class Track extends AnimationController<FinaleEndsustainEntity> {
        private final boolean upper;
        private float partial;
        Track(FinaleEndsustainEntity boss,boolean upper) {
            super(boss,upper ? "body" : "legs",2,state -> {
                int action=boss.getAttackState();
                if (action>=FinaleSkill.BLACK_HOLE.id) action=FinaleSkill.TRANSITION; // open-palmed spell pose
                boolean casting=upper && action>0 && action<ACTION.length;
                Gait gait=gait(boss);
                state.getController().setTransitionLength(casting || gait==Gait.WAKE ? 0 : 2);
                return state.setAndContinue(casting ? ACTION[action] : upper ? gait.body : gait.legs);
            });
            this.upper=upper;
        }
        @Override public void process(CoreGeoModel<FinaleEndsustainEntity> model, AnimationState<FinaleEndsustainEntity> state,
                Map<String, CoreGeoBone> bones, Map<String, BoneSnapshot> snapshots,double tick,boolean crashIfBoneMissing) {
            partial=state.getPartialTick();
            super.process(model,state,bones,snapshots,tick,crashIfBoneMissing);
        }
        @Override protected double adjustTick(double tick) {
            double elapsed=super.adjustTick(tick);
            if (getAnimationState()!=State.RUNNING || getCurrentAnimation()==null) return elapsed;
            var clip=getCurrentAnimation().animation();
            // The old clip may still be current just before GeckoLib applies a new predicate.
            return switch (clip.name()) {
                case "legs.walk", "body.walk", "legs.run", "body.run" -> animatable.stride.phase(partial)*clip.length();
                case "legs.wake", "body.wake" -> Math.min(clip.length(),1.6*(animatable.wakeAge()+partial));
                case "legs.idle", "body.idle", "legs.sleep", "body.sleep" -> elapsed*1.35;
                default -> upper ? Math.min(clip.length(),FinaleMotion.frame(
                        animatable.getAttackState(),animatable.getPoseTime(partial))) : elapsed;
            };
        }
    }
}
