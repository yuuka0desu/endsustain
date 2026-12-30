package com.endsustain.client.renderer;

import com.endsustain.EndSustain;
import com.endsustain.entity.boss.FinaleEndsustainEntity;
import com.endsustain.entity.boss.FinaleSkill;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.core.animatable.model.CoreGeoBone;
import software.bernie.geckolib.core.animation.AnimationState;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;

public class FinaleRenderer extends GeoEntityRenderer<FinaleEndsustainEntity> {
    private static final ResourceLocation MODEL = new ResourceLocation(EndSustain.MOD_ID, "geo/finale_boss.geo.json");
    private static final ResourceLocation ANIMATION = new ResourceLocation(EndSustain.MOD_ID, "animations/finale_boss.animation.json");
    private static final ResourceLocation SKIN = new ResourceLocation(EndSustain.MOD_ID, "textures/entity/finale/boss.png");
    private static final ResourceLocation GLOW = new ResourceLocation(EndSustain.MOD_ID, "textures/entity/finale/boss_glow.png");

    public FinaleRenderer(EntityRendererProvider.Context context) {
        super(context, new FinaleGeoModel());
        // Measured sole to crown, in model pixels. No player scale or outer pose scale.
        withScale(1.8F * 16 / 36.5F);
        shadowRadius = .4F;
        addRenderLayer(new RelicLight(this));
        if (com.endsustain.compat.CompatHandler.hasFinaleBlade()) PigBladeLayer.attach(this);
    }

    @Override
    protected void applyRotations(FinaleEndsustainEntity boss, PoseStack stack, float age, float bodyYaw, float partial) {
        // Sleeping and the curtain call are already posed by the rig, not vanilla beds/death rolls.
        stack.mulPose(Axis.YP.rotationDegrees(180 - (boss.isSleeping() ? boss.sleepYaw() : bodyYaw)));
    }

    private static int equipment(FinaleEndsustainEntity boss) {
        if (boss.isSleeping() || boss.getTailKillDoom()) return 0;
        int tick = boss.getPoseTick();
        return switch (boss.getAttackState()) {
            case 1 -> tick < 38 ? 1 : 0;
            case 2 -> tick < FinaleSkill.CROSSBOW.lastHit+14 ? 2 : 0;
            case 3 -> tick < 56 ? 3 : 0;
            case 5 -> tick < 60 ? 5 : 0;
            case 6 -> tick < 72 ? 6 : 0;
            case FinaleSkill.THROW -> boss.getPoseTick()<FinaleSkill.RELEASE ? 1 : 0;
            case FinaleSkill.CLEAVE -> tick < 32 ? 1 : 0;
            case FinaleSkill.RAPID -> tick < FinaleSkill.BARRAGE.lastHit+8 ? FinaleSkill.RAPID : 0;
            default -> 0;
        };
    }

    private static final class FinaleGeoModel extends GeoModel<FinaleEndsustainEntity> {
        @Override public ResourceLocation getModelResource(FinaleEndsustainEntity boss) { return MODEL; }
        @Override public ResourceLocation getTextureResource(FinaleEndsustainEntity boss) { return SKIN; }
        @Override public ResourceLocation getAnimationResource(FinaleEndsustainEntity boss) { return ANIMATION; }

        @Override
        public void setCustomAnimations(FinaleEndsustainEntity boss, long id, AnimationState<FinaleEndsustainEntity> state) {
            // The baked bones are shared. Set both directions every frame, including the children
            // of empty parent bones. Spare outfits, bows and offhand sword/pike are pruned at export.
            int weapon = equipment(boss);
            int tick = boss.getPoseTick();
            visible("RelicRightSword", weapon == 1);
            visible("RelicRightTrident", weapon == 3);
            visible("RelicRightCrossbow", weapon == 2 || weapon == FinaleSkill.RAPID);
            visible("RelicLeftCrossbow", weapon == 2);
            visible("RelicMantle", weapon == 5 || weapon == 6);
            visible("RelicRightWing", weapon == 5 || weapon == 6);
            visible("RelicLeftWing", weapon == 5 || weapon == 6);
            var bow=weapon==2 ? FinaleSkill.CROSSBOW : FinaleSkill.BARRAGE;
            boolean live=(weapon==2 || weapon==FinaleSkill.RAPID) && tick<=bow.lastHit;
            boolean rightLoaded=live && (!bow.fires(tick) || bow.leftShot(tick)) && tick<=bow.lastHit-(weapon==2 ? 2 : 0);
            boolean leftLoaded=live && weapon==2 && (!bow.fires(tick) || !bow.leftShot(tick));
            visible("RelicRightCrossbowStarfall", rightLoaded);
            visible("RelicLeftCrossbowStarfall", leftLoaded);
            visible("ysmGlow_RelicRightCrossbowCorona", rightLoaded);
            visible("ysmGlow_RelicLeftCrossbowCorona", leftLoaded);
            boolean sleeping = boss.isSleeping() || boss.getTailKillDoom() || boss.getAttackState() == 8;
            eyelid("RightEyelid", sleeping);
            eyelid("LeftEyelid", sleeping);
        }

        private void eyelid(String name, boolean closed) {
            CoreGeoBone lid = getAnimationProcessor().getBone(name);
            // EyesBase lives under the eyelid. Preserve blink scale and authored eyebrow/head motion.
            if (lid != null) visible(name, !closed && lid.getScaleY() > .011F);
        }

        private void visible(String name, boolean show) {
            CoreGeoBone bone = getAnimationProcessor().getBone(name);
            if (bone != null) {
                bone.setHidden(!show);
                bone.setChildrenHidden(!show);
            }
        }
    }

    private static final class RelicLight extends GeoRenderLayer<FinaleEndsustainEntity> {
        RelicLight(FinaleRenderer renderer) { super(renderer); }

        @Override
        public void render(PoseStack stack, FinaleEndsustainEntity boss, BakedGeoModel model, RenderType type,
                           MultiBufferSource buffers, VertexConsumer buffer, float partial, int light, int overlay) {
            if (equipment(boss) == 0 || boss.isInvisible()) return;
            RenderType glow = RenderType.eyes(GLOW);
            getRenderer().reRender(model, stack, buffers, boss, glow, buffers.getBuffer(glow), partial,
                    LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
        }
    }
}
