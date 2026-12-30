package com.endsustain.client.renderer;

import com.endsustain.item.ZhajiangDollItem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoItemRenderer;

public class ZhajiangDollRenderer extends GeoItemRenderer<ZhajiangDollItem> {
    public ZhajiangDollRenderer() {
        super(new DollModel());
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext displayContext,
                             PoseStack poseStack, MultiBufferSource bufferSource,
                             int packedLight, int packedOverlay) {
        if (stack == null || stack.isEmpty()) return;
        poseStack.pushPose();
        try {
            // 两件物品共用小蘸酱的骨架中心，抵消 GeckoLib 4.4.9 的物品平移。
            float height = displayContext == ItemDisplayContext.GUI ? .91F : .78F;
            float scale = height * 16F / 36.5F;
            poseStack.translate(.5, .5, .5);
            poseStack.scale(scale, scale, scale);
            poseStack.mulPose(Axis.YP.rotationDegrees(180));
            poseStack.translate(-.5, -.51 - 18.25 / 16, -.5);
            super.renderByItem(stack, displayContext, poseStack, bufferSource, packedLight, packedOverlay);
        } finally {
            poseStack.popPose();
        }
    }

    private static final class DollModel extends GeoModel<ZhajiangDollItem> {
        @Override
        public ResourceLocation getModelResource(ZhajiangDollItem item) {
            return SmallZhanjiangAssets.MODEL;
        }

        @Override
        public ResourceLocation getTextureResource(ZhajiangDollItem item) {
            return SmallZhanjiangAssets.TEXTURE;
        }

        @Override
        public ResourceLocation getAnimationResource(ZhajiangDollItem item) {
            return SmallZhanjiangAssets.ANIMATIONS;
        }
    }
}
