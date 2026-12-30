package com.endsustain.client.renderer;

import com.endsustain.compat.CompatHandler;
import com.endsustain.entity.boss.FinaleEndsustainEntity;
import com.endsustain.entity.boss.FinaleSkill;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import mods.flammpfeil.slashblade.client.renderer.model.BladeModelManager;
import mods.flammpfeil.slashblade.client.renderer.util.BladeRenderState;
import mods.flammpfeil.slashblade.item.ItemSlashBlade;
import mods.flammpfeil.slashblade.registry.slashblade.SlashBladeDefinition;
import net.minecraft.world.item.ItemStack;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;
import software.bernie.geckolib.util.RenderUtils;

/** The belt is cosmetic. Never equip, tick or save its display stack on the boss. */
final class PigBladeLayer extends GeoRenderLayer<FinaleEndsustainEntity> {
    private SlashBladeDefinition cachedDefinition;
    private ItemStack display = ItemStack.EMPTY;
    static void attach(FinaleRenderer renderer) { renderer.addRenderLayer(new PigBladeLayer(renderer)); }
    private PigBladeLayer(FinaleRenderer renderer) { super(renderer); }

    private ItemStack wornBlade(FinaleEndsustainEntity boss) {
        // A registry sync can replace the definition. Don't cache the baked OBJ across resource reloads.
        var definition = boss.level().registryAccess().registry(SlashBladeDefinition.REGISTRY_KEY)
                .flatMap(registry -> registry.getOptional(CompatHandler.PIG_BLADE)).orElse(null);
        if (definition != cachedDefinition) {
            cachedDefinition = definition;
            display = definition == null ? ItemStack.EMPTY : definition.getBlade();
        }
        return display;
    }

    @Override public void renderForBone(PoseStack stack, FinaleEndsustainEntity boss, GeoBone bone, RenderType type,
            MultiBufferSource buffers, VertexConsumer consumer, float partial, int light, int overlay) {
        String name = bone.getName();
        boolean belt = name.equals("PigBelt");
        boolean sheath = belt || name.equals("PigSheath");
        if (!sheath && !name.equals("PigGrip")) return;
        if (boss.isInvisible() || boss.isSleeping() || boss.getTailKillDoom() || !boss.isAlive()) return;
        boolean drawn = FinaleSkill.bladeDrawn(boss.getAttackState(), boss.getPoseTick());
        // Exactly one rig: the entire sheathed sword on the belt, or one part in each hand.
        if (belt == drawn) return;
        var blade = wornBlade(boss);
        if (blade.isEmpty()) return;
        var state=blade.getCapability(ItemSlashBlade.BLADESTATE).orElse(null);
        if (state==null || state.getTexture().isEmpty() || state.getModel().isEmpty()) return;
        var texture=state.getTexture().get();
        var model=BladeModelManager.getInstance().getModel(state.getModel().get());
        stack.pushPose();
        try {
            RenderUtils.translateToPivotPoint(stack,bone);
            // Local +Y runs from the grip to the tip. The feibi OBJ points down -X;
            // its guard is 38 OBJ units from the palm, the sheath is held at 56.
            stack.mulPose(Axis.ZP.rotationDegrees(-90));
            stack.scale(.00445f,.00445f,.00445f);
            stack.translate(sheath ? 56 : 0,-12,0);
            if (sheath) BladeRenderState.renderOverrided(blade,model,"sheath",texture,stack,buffers,light);
            if (!sheath || belt) {
                BladeRenderState.renderOverrided(blade,model,"blade",texture,stack,buffers,light);
                BladeRenderState.renderOverridedLuminous(blade,model,"blade_luminous",texture,stack,buffers,LightTexture.FULL_BRIGHT);
            }
        } finally {
            stack.popPose();
            // Resume the parent pass after SlashBlade's alternate vertex formats.
            buffers.getBuffer(type);
        }
    }
}
