package com.roma.kreiatdispatch.mixin;

import com.lycoris.loconautics.content.analogcontroller.AnalogControllerBlockEntity;
import com.lycoris.loconautics.content.schedule.ScheduleReadiness;
import com.roma.kreiatdispatch.Loco;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Our driver works from any seat of the locomotive, not only from the one right behind the controls.
 */
@Mixin(value = ScheduleReadiness.class, remap = false)
public abstract class ReadinessMixin {

    @Inject(method = "controllerAt", at = @At("RETURN"), cancellable = true)
    private static void kreiat$any(ServerSubLevel sub, BlockPos seat,
            CallbackInfoReturnable<AnalogControllerBlockEntity> cir) {
        if (cir.getReturnValue() == null) cir.setReturnValue(Loco.driven(sub, seat));
    }

    @Inject(method =
            "atControls(Lcom/lycoris/loconautics/content/analogcontroller/AnalogControllerBlockEntity;Lnet/minecraft/core/BlockPos;)Z",
                at =
            @At("RETURN"), cancellable = true)
    private static void kreiat$this(AnalogControllerBlockEntity c, BlockPos seat, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValue() && c.getLevel() != null && !c.getLevel().isClientSide
                && Sable.HELPER.getContaining(c.getLevel(), c.getBlockPos()) instanceof ServerSubLevel sub
                && Loco.driven(sub, seat) == c) {
            cir.setReturnValue(true);
        }
    }
}
