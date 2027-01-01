package com.roma.kreiatdispatch.mixin.optional;

import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.Builder;
import java.util.UUID;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = SableTrainRegistry.class, remap = false)
public class BornMixin {

    @Inject(method = "register", at = @At("TAIL"))
    private static void kreiat$born(SableTrain car, CallbackInfo callbackInfo) {
        Builder.born(car);
    }

    @Inject(method = "remove", at = @At("HEAD"))
    private static void kreiat$gone(UUID id, CallbackInfoReturnable<SableTrain> ci) {
        Builder.gone(id);
    }
}
