package com.roma.kreiatdispatch.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import com.roma.kreiatdispatch.*;
import com.simibubi.create.AllPartialModels;
import com.simibubi.create.content.kinetics.base.KineticBlockEntityRenderer;
import com.simibubi.create.foundation.blockEntity.renderer.SafeBlockEntityRenderer;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import net.createmod.catnip.render.CachedBuffers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.AABB;

final class StationRenderers {
    static final PartialModel HOUR = PartialModel.of(KreiatDispatch.id("block/station_clock/hour")),
            MINUTE = PartialModel.of(KreiatDispatch.id("block/station_clock/minute"));

    static void init() {}

    private static void face(PoseStack pose, Direction side) {
        pose.translate(.5, 0, .5);
        pose.mulPose(Axis.YP.rotationDegrees(180 - side.toYRot()));
        pose.translate(-.5, 0, -.5);
    }

    static final class Board extends SafeBlockEntityRenderer<FlapEntity> {

        @Override
        public int getViewDistance() {
            return 128;
        }

        @Override
        public boolean shouldRenderOffScreen(FlapEntity flapEntity) {
            return flapEntity.getLevel() != null && flapEntity.head();
        }

        @Override
        public AABB getRenderBoundingBox(FlapEntity flapEntity) {
            return flapEntity.getRenderBoundingBox();
        }

        @Override
        protected void renderSafe(FlapEntity flapEntity, float partial, PoseStack pose, MultiBufferSource buffers,
                int light, int overlay) {
            BlockState state = flapEntity.getBlockState();
            if (flapEntity.getLevel() == null || !(state.getBlock() instanceof Flap)) return;
            Direction side = state.getValue(Flap.HORIZONTAL_FACING);
            if (!flapEntity.inner()) {
                KineticBlockEntityRenderer.kineticRotationTransform(CachedBuffers.partialFacingVertical(AllPartialModels.SHAFTLESS_COGWHEEL,
                        state, side),
                        flapEntity, side.getAxis(),
                        KineticBlockEntityRenderer.getAngleForBe(flapEntity, flapEntity.getBlockPos(), side.getAxis()),
                        light).renderInto(pose, buffers.getBuffer(RenderType.solid()));
            }
            if (!flapEntity.head()) return;
            FlapScreen screen = FlapScreen.of(flapEntity);
            int front = LevelRenderer.getLightColor(flapEntity.getLevel(), flapEntity.getBlockPos().relative(side)),
                    lit = LightTexture.pack(Math.max(9, LightTexture.block(front)), LightTexture.sky(front));
            pose.pushPose();
            face(pose, side);

            float x0 = 14 / 16f, x1 = x0 - screen.w / 32f / screen.fine, y1 = 14 / 16f,
                    y0 = y1 - screen.h / 32f / screen.fine, z = 4.2f / 16;
            VertexConsumer buffer = buffers.getBuffer(screen.look());
            PoseStack.Pose p = pose.last();
            vertex(buffer, p, x0, y1, z, 0, 0, lit);
            vertex(buffer, p, x0, y0, z, 0, 1, lit);
            vertex(buffer, p, x1, y0, z, 1, 1, lit);
            vertex(buffer, p, x1, y1, z, 1, 0, lit);
            buffer = buffers.getBuffer(FlapScreen.Grid.look());
            z -= 0.004f;
            float gu = (float) screen.w / FlapScreen.Grid.TILE, gv = (float) screen.h / FlapScreen.Grid.TILE;
            vertex(buffer, p, x0, y1, z, 0, 0, lit);
            vertex(buffer, p, x0, y0, z, 0, gv, lit);
            vertex(buffer, p, x1, y0, z, gu, gv, lit);
            vertex(buffer, p, x1, y1, z, gu, 0, lit);
            pose.popPose();
        }

        private static void vertex(VertexConsumer buffer, PoseStack.Pose pose, float x, float y, float z, float u,
                float w, int light) {
            buffer.addVertex(pose, x, y, z)
                    .setColor(-1)
                    .setUv(u, w)
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(light)
                    .setNormal(pose, 0, 1, 0);
        }
    }

    static final class Sign extends SafeBlockEntityRenderer<Plate.Entity> {
        private static final int INK = 0xFF26343B;

        @Override
        public AABB getRenderBoundingBox(Plate.Entity entity) {
            return entity.getRenderBoundingBox();
        }

        @Override
        public int getViewDistance() {
            return 96;
        }

        @Override
        protected void renderSafe(Plate.Entity entity, float partial, PoseStack pose, MultiBufferSource buffers,
                int light, int overlay) {
            BlockState state = entity.getBlockState();
            if (entity.getLevel() == null || !(state.getBlock() instanceof Plate) || entity.name().isEmpty()) {
                return;
            }
            var a = entity.area();
            if (!a.corner().equals(entity.getBlockPos())) return;
            Font font = Minecraft.getInstance().font;
            int n = Math.max(1, font.width(entity.name()) - 1);
            float room = a.w() * 16 - 7, k = Math.min(1.15f, room / n) / 16;
            for (int side = 0; side < 2; side++) {
                pose.pushPose();
                face(pose, state.getValue(Plate.FACING));
                pose.translate(1 - a.w() / 2f, .5, .5);
                if (side == 1) pose.mulPose(Axis.YP.rotationDegrees(180));
                pose.translate(0, 0, -2.15 / 16);
                pose.scale(-k, -k, k);
                font.drawInBatch(entity.name(), -n / 2f, -3.5f, INK, false, pose.last().pose(), buffers,
                        Font.DisplayMode.POLYGON_OFFSET, 0, light);
                pose.popPose();
            }
        }
    }

    static final class Clock extends SafeBlockEntityRenderer<Dial.Entity> {

        @Override
        public AABB getRenderBoundingBox(Dial.Entity entity) {
            return entity.box();
        }

        @Override
        public int getViewDistance() {
            return 96;
        }

        @Override
        protected void renderSafe(Dial.Entity entity, float partial, PoseStack pose, MultiBufferSource buffers,
                int light, int overlay) {
            BlockState state = entity.getBlockState();
            if (entity.getLevel() == null || !(state.getBlock() instanceof Dial)) return;
            AttachFace attachFace = state.getValue(Dial.FACE);
            float day = Math.floorMod(entity.getLevel().getDayTime() + 6000, 24000L) + partial,
                    minute = day % 1000 / 1000 * 360, hour = day % 12000 / 12000 * 360;
            float x = 8 / 16f,
                    y = (attachFace == AttachFace.FLOOR ? 25 : attachFace == AttachFace.CEILING ? 7.6f : 8) / 16;
            for (int side = 0; side < 2; side++) {
                for (int h = 0; h < 2; h++) {
                    pose.pushPose();
                    if (attachFace == AttachFace.WALL) {
                        Direction f = state.getValue(Dial.FACING);
                        pose.translate(f.getStepX() * .05, 0, f.getStepZ() * .05);
                    }
                    face(pose, Dial.faces(state));
                    pose.translate(x, y, .5);
                    if (side == 1) pose.mulPose(Axis.YP.rotationDegrees(180));
                    pose.mulPose(Axis.ZP.rotationDegrees(h == 0 ? hour : minute));
                    pose.translate(-.5, -.5, -.5);
                    CachedBuffers.partial(h == 0 ? HOUR : MINUTE, state)
                            .light(light)
                            .renderInto(pose, buffers.getBuffer(RenderType.solid()));
                    pose.popPose();
                }
            }
        }
    }

    private StationRenderers() {}
}
