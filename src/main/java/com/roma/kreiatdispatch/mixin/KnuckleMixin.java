package com.roma.kreiatdispatch.mixin;

import com.roma.kreiatdispatch.Service;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Loconautics only couples knuckles that face each other almost exactly (up to 0.3 blocks off), so nothing can be
 * coupled on a curve.
 */
@Mixin(targets = "com.lycoris.loconautics.content.knuckle.KnuckleConnectionManager", remap = false)
abstract class KnuckleMixin {

    @Inject(method = "canConnect", at = @At("RETURN"), cancellable = true)
    private static void kreiat$curve(@Coerce Object a, @Coerce Object b, CallbackInfoReturnable<Boolean> cir) {
        if (Service.mates(a, b)) {
            cir.setReturnValue(true);
        } else if (cir.getReturnValueZ() && Service.apart(a, b)) cir.setReturnValue(false);
    }
}
