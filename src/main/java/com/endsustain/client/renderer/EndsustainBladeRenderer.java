package com.endsustain.client.renderer;

import com.endsustain.entity.boss.EndsustainBladeEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;

public class EndsustainBladeRenderer extends EntityRenderer<EndsustainBladeEntity> {
    private static final float BOSS_SCALE = 1.8F * 16 / 36.5F;
    private final ItemRenderer itemRenderer;

    public EndsustainBladeRenderer(EntityRendererProvider.Context context) {
        super(context);
        this.itemRenderer = context.getItemRenderer();
        this.shadowRadius = 0.0F;
    }

    @Override
    public void render(EndsustainBladeEntity blade, float entityYaw, float partialTick,
                       PoseStack poseStack, MultiBufferSource buffer, int packedLight) {
        poseStack.pushPose();
        try {
            // Spawn velocity precedes the first rotateToMovement; use the last angles while stopped.
            Vec3 v = blade.getDeltaMovement();
            boolean moving = v.lengthSqr() > 1.0E-6;
            float yaw = moving ? (float) Math.toDegrees(Math.atan2(v.x, v.z))
                    : Mth.rotLerp(partialTick, blade.yRotO, blade.getYRot());
            float pitch = moving ? (float) Math.toDegrees(Math.atan2(-v.y, v.horizontalDistance()))
                    : Mth.lerp(partialTick, blade.xRotO, blade.getXRot());

            // Match the release pose: local +Y points along v, origin is the grip, not the blade centre.
            poseStack.mulPose(Axis.YP.rotationDegrees(180 + yaw));
            poseStack.mulPose(Axis.XP.rotationDegrees(-90 - pitch));
            poseStack.scale(BOSS_SCALE, BOSS_SCALE, BOSS_SCALE);
            itemRenderer.renderStatic(blade.getItem(), ItemDisplayContext.NONE, packedLight,
                    OverlayTexture.NO_OVERLAY, poseStack, buffer, blade.level(), blade.getId());
        } finally {
            poseStack.popPose();
        }
        super.render(blade, entityYaw, partialTick, poseStack, buffer, packedLight);
    }

    @Override
    public ResourceLocation getTextureLocation(EndsustainBladeEntity entity) {
        return EndsustainBladeItemRenderer.SKIN;
    }
}
