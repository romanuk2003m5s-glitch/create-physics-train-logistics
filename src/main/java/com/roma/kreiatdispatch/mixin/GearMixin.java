package com.roma.kreiatdispatch.mixin;

import com.lycoris.loconautics.content.bearingaxle.BearingAxleBlock;
import com.roma.kreiatdispatch.Service;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Dispatcher trains always run in neutral gear, whatever signal was left on the axle.
 */
@Mixin(value = BearingAxleBlock.class, remap = false, priority = 1500)
public abstract class GearMixin {

    @Inject(method = "gearSignal", at = @At("HEAD"), cancellable = true)
    private static void kreiat$alwaysZero(Level level, BlockPos pos, BlockState state,
            CallbackInfoReturnable<Integer> cir) {
        if (Service.driven(level, pos)) cir.setReturnValue(0);
    }
}
