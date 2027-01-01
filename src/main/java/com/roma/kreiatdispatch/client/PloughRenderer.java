package com.roma.kreiatdispatch.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.roma.kreiatdispatch.Plough;
import com.roma.kreiatdispatch.PloughEntity;
import com.simibubi.create.AllPartialModels;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import com.simibubi.create.foundation.blockEntity.renderer.SafeBlockEntityRenderer;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

final class PloughRenderer extends SafeBlockEntityRenderer<PloughEntity> {

    PloughRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    protected void renderSafe(PloughEntity plough, float partial, PoseStack pose, MultiBufferSource buffers, int light,
            int overlay) {
        BlockState state = plough.getBlockState();
        if (plough.getLevel() == null || !(state.getBlock() instanceof Plough)) return;
        Plough.Form m = plough.form();
        if (!m.shaft() && !m.drill()) return;
        Direction side = m.facing();
        VertexConsumer buffer = buffers.getBuffer(RenderType.cutoutMipped());
        float angle = KineticBlockEntityRenderer.getAngleForBe(plough, plough.getBlockPos(), side.getAxis());
        if (m.shaft()) {
            int l = LevelRenderer.getLightColor(plough.getLevel(), plough.getBlockPos().relative(side.getOpposite()));
            KineticBlockEntityRenderer.kineticRotationTransform(CachedBuffers.partialFacing(AllPartialModels.SHAFT_HALF,
                    state, side.getOpposite()),
                    plough, side.getAxis(), angle, l).renderInto(pose, buffer);
        }
        float out = plough.out(partial);
        if (!m.drill() || out <= 0) return;
        double z = m.hole() + 5.6 - 5.4 * out, by = (8 - z) / 16;
        pose.pushPose();
        pose.translate(.5 + side.getStepX() * by, (Plough.DRILL + plough.lift()) / 16, .5 + side.getStepZ() * by);
        pose.scale(.42f, .42f, .42f);
        pose.translate(-.5, -.5, -.5);
        int l = LevelRenderer.getLightColor(plough.getLevel(), plough.getBlockPos().relative(side));
        KineticBlockEntityRenderer.kineticRotationTransform(CachedBuffers.partialFacing(AllPartialModels.DRILL_HEAD,
                state, side), plough, side.getAxis(), angle, l).renderInto(pose, buffer);
        pose.popPose();
    }
}
