package com.roma.kreiatdispatch.mixin;

import com.lycoris.loconautics.content.schedule.*;
import com.lycoris.loconautics.content.schedule.destination.DestinationInstruction;
import com.roma.kreiatdispatch.Service;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * For dispatcher trips: this very station and only along the permitted path, no matter how many times Loconautics
 * plans again.
 */
@Mixin(value = DestinationInstruction.class, remap = false)
public abstract class DestinationMixin {

    @Inject(method = "start", at = @At("HEAD"), cancellable = true)
    private void kreiat$onlyPermittedWay(SableScheduleRuntime runtime, Level level,
            CallbackInfoReturnable<SchedulePath> cir) {
        var data = ((ScheduleDataEntry) (Object) this).getData();
        if (data.hasUUID("KreiatStation")) {
            cir.setReturnValue(Service.route(runtime, data.getUUID("KreiatStation")));
        }
    }
}
