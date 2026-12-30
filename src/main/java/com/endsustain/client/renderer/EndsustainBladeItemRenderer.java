package com.endsustain.client.renderer;

import com.endsustain.EndSustain;
import com.endsustain.item.weapon.EndsustainBladeItem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoItemRenderer;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;

public final class EndsustainBladeItemRenderer extends GeoItemRenderer<EndsustainBladeItem> {
    static final ResourceLocation SKIN = new ResourceLocation(EndSustain.MOD_ID, "textures/entity/finale/boss.png");
    private static final ResourceLocation GLOW = new ResourceLocation(EndSustain.MOD_ID, "textures/entity/finale/boss_glow.png");
    private static final ResourceLocation MODEL = new ResourceLocation(EndSustain.MOD_ID, "geo/endsustain_blade.geo.json");
    private static final ResourceLocation ANIMATION = new ResourceLocation(EndSustain.MOD_ID, "animations/endsustain_blade.animation.json");

    public EndsustainBladeItemRenderer() {
        super(new BladeModel());
        addRenderLayer(new GeoRenderLayer<EndsustainBladeItem>(this) {
            @Override
            public void render(PoseStack pose, EndsustainBladeItem item, BakedGeoModel model, RenderType type,
                               MultiBufferSource buffers, VertexConsumer buffer, float partial, int light, int overlay) {
                RenderType glow = RenderType.eyes(GLOW);
                getRenderer().reRender(model, pose, buffers, item, glow, buffers.getBuffer(glow), partial,
                        LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
            }
        });
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers,
                             int light, int overlay) {
        pose.pushPose();
        try {
            // Vanilla translates by -.5; GeoItemRenderer adds (.5,.51,.5). Keep the grip at the origin.
            pose.translate(0, -.01F, 0);
            super.renderByItem(stack, context, pose, buffers, light, overlay);
        } finally {
            pose.popPose();
        }
    }

    private static final class BladeModel extends GeoModel<EndsustainBladeItem> {
        @Override public ResourceLocation getModelResource(EndsustainBladeItem item) { return MODEL; }
        @Override public ResourceLocation getTextureResource(EndsustainBladeItem item) { return SKIN; }
        @Override public ResourceLocation getAnimationResource(EndsustainBladeItem item) { return ANIMATION; }
    }
}
