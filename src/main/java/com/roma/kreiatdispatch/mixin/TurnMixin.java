package com.roma.kreiatdispatch.mixin;

import com.lycoris.loconautics.trainphysics.rail.RailCarriage;
import com.lycoris.loconautics.trainphysics.rail.TurnMemory;
import com.roma.kreiatdispatch.Follow;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.*;
import java.util.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = RailCarriage.class, remap = false)
abstract class TurnMixin {
    @Shadow
    private TurnMemory.BogeyId turnId;

    @Inject(method = "settleTurn", at = @At("RETURN"), cancellable = true)
    private void kreiat$stayTogether(TrackGraph graph, TravellingPoint point, boolean forward,
            List<Map.Entry<TrackNode, TrackEdge>> options, Map.Entry<TrackNode, TrackEdge> picked,
            CallbackInfoReturnable<Map.Entry<TrackNode, TrackEdge>> cir) {
        if (turnId == null || options.size() < 2) return;
        var now = cir.getReturnValue();
        var better = Follow.pick(turnId.car(), graph, point, forward, options, now);
        if (better != now) cir.setReturnValue(better);
    }
}
