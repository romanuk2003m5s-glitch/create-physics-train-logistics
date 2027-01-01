package com.roma.kreiatdispatch.mixin.optional;

import com.lycoris.loconautics.trainphysics.spawn.StationAssembly;
import com.roma.kreiatdispatch.Builder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = StationAssembly.class, remap = false)
public class StationBuildMixin {

    @Inject(method = "assembleFromStation", at = @At("HEAD"))
    private static void kreiat$who(ServerPlayer player, BlockPos pos, CallbackInfo callbackInfo) {
        Builder.assembles(player);
    }
}
