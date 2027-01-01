package com.roma.kreiatdispatch.mixin.optional;

import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.spacing.Footprint;
import com.roma.kreiatdispatch.Service;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * After a world opens Loconautics does not enable physics for trains standing right next to each other and pushes
 * them along the track until they come apart, and they never do.
 */
@Mixin(targets = "com.lycoris.loconautics.trainphysics.spacing.TrainSpacing", remap = false)
abstract class SpacingMixin {

    @Inject(method = "firstOverlap", at = @At("RETURN"), cancellable = true)
    private static void kreiat$beside(SableTrain train, Footprint mine, CallbackInfoReturnable<Footprint> cir) {
        Footprint other = cir.getReturnValue();
        if (other != null && Service.ours(train.id()) && Service.ours(other.train().id())) {
            cir.setReturnValue(null);
        }
    }
}
