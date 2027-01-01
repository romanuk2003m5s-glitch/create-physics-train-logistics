package com.roma.kreiatdispatch.mixin.optional;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.roma.kreiatdispatch.Shafts;
import com.simibubi.create.content.kinetics.RotationPropagator;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Create breaks a shaft when the speeds of its neighbours disagree. On a train without a player this kills the engine
 * or the gearbox in the middle of the way.
 */
@Mixin(value = RotationPropagator.class, remap = false)
abstract class ShaftMixin {

    @WrapOperation(method = "propagateNewSource",
            at = @At(value = "INVOKE",
                target = "Lnet/minecraft/world/level/Level;destroyBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private static boolean kreiat$keep(Level level, BlockPos pos, boolean drop, Operation<Boolean> old,
            @Local(argsOnly = true) KineticBlockEntity current) {
        return !Shafts.keep(level, pos, current) && old.call(level, pos, drop);
    }
}
