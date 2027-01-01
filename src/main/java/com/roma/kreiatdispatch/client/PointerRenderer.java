package com.roma.kreiatdispatch.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.roma.kreiatdispatch.KreiatDispatch;
import com.roma.kreiatdispatch.Pointer;
import com.simibubi.create.Create;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollValueHandler;
import com.simibubi.create.foundation.item.render.*;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import net.createmod.catnip.animation.AnimationTickHolder;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

final class PointerRenderer extends CustomRenderedItemModelRenderer {
    private static final PartialModel GEAR = PartialModel.of(Create.asResource("item/wrench/gear"));
    private static final PartialModel[] LAMP = {null, PartialModel.of(KreiatDispatch.id("item/railway_pointer_1")),
            PartialModel.of(KreiatDispatch.id("item/railway_pointer_2"))};

    static void init() {}

    @Override
    protected void render(ItemStack stack, CustomRenderedItemModel m, PartialItemModelRenderer r, ItemDisplayContext c,
            PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        int k = Pointer.kind(stack);
        r.render(k > 0 && k < 3 ? LAMP[k].get() : m.getOriginalModel(), light);

        pose.mulPose(Axis.YP.rotationDegrees(ScrollValueHandler.getScroll(AnimationTickHolder.getPartialTicks())));
        pose.translate(-1 / 16f, 0, 0);
        r.render(GEAR.get(), light);
    }
}
