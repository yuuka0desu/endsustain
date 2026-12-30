package com.endsustain.client.renderer;

import com.endsustain.EndSustain;
import com.endsustain.entity.companion.SmallZhanjiangCompanionEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.util.Mth;
import net.minecraft.resources.ResourceLocation;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

public class SmallZhanjiangCompanionRenderer extends GeoEntityRenderer<SmallZhanjiangCompanionEntity> {
    static final ResourceLocation MODEL = new ResourceLocation(EndSustain.MOD_ID,"geo/guide.geo.json");
    static final ResourceLocation TEXTURE = new ResourceLocation(EndSustain.MOD_ID,"textures/entity/finale/boss.png");
    static final ResourceLocation ANIMATIONS = new ResourceLocation(EndSustain.MOD_ID,"animations/guide.animation.json");

    public SmallZhanjiangCompanionRenderer(EntityRendererProvider.Context context) {
        super(context,new Model());
        // The owner anchor is 0.24 blocks below eye height.
        withScale(.48F * 16 / 36.5F);
        shadowRadius=0;
    }

    @Override
    protected void applyRotations(SmallZhanjiangCompanionEntity entity, PoseStack poseStack,
                                  float ageInTicks, float rotationYaw, float partialTick) {
        // 随飞行进度缩放而非重播独立动画，进退场中途反向时保持当前大小。
        float scale = entity.flightScale(partialTick);
        poseStack.scale(scale, scale, scale);
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.getCameraType().isFirstPerson() || mc.gameRenderer.getMainCamera() == null) {
            super.applyRotations(entity, poseStack, ageInTicks, rotationYaw, partialTick);
            return;
        }
        var camera = mc.gameRenderer.getMainCamera().getPosition();
        double dx = camera.x - entity.getX();
        double dz = camera.z - entity.getZ();
        if (dx * dx + dz * dz < 1.0E-6D) {
            super.applyRotations(entity, poseStack, ageInTicks, rotationYaw, partialTick);
            return;
        }
        float screenYaw = (float) (Mth.atan2(dz, dx) * 180.0D / Math.PI) - 90.0F;
        super.applyRotations(entity, poseStack, ageInTicks, screenYaw, partialTick);
    }

    private static final class Model extends GeoModel<SmallZhanjiangCompanionEntity> {
        @Override public ResourceLocation getModelResource(SmallZhanjiangCompanionEntity e) { return MODEL; }
        @Override public ResourceLocation getTextureResource(SmallZhanjiangCompanionEntity e) { return TEXTURE; }
        @Override public ResourceLocation getAnimationResource(SmallZhanjiangCompanionEntity e) { return ANIMATIONS; }
    }
}
