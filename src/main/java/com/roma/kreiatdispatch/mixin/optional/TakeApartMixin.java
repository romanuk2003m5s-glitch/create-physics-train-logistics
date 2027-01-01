package com.roma.kreiatdispatch.mixin.optional;

import com.lycoris.loconautics.trainphysics.spawn.SableTrainSpawner;
import com.roma.kreiatdispatch.Builder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SableTrainSpawner.class, remap = false)
public class TakeApartMixin {

    @Inject(method = "disassembleFromStation", at = @At("HEAD"))
    private static void kreiat$before(ServerPlayer player, BlockPos pos, CallbackInfoReturnable<Boolean> ci) {
        Builder.takesApart(player, pos);
    }
}
