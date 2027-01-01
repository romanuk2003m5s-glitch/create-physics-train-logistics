package com.roma.kreiatdispatch.mixin.optional;

import com.roma.kreiatdispatch.client.BigMap;
import com.simibubi.create.compat.trainmap.TrainMapSyncClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = TrainMapSyncClient.class, remap = false)
abstract class TrainMapAskMixin {

    @Inject(method = "requestData", at = @At("HEAD"))
    private static void kreiat$open(CallbackInfo callbackInfo) {
        BigMap.open();
    }

    @Inject(method = "stopRequesting", at = @At("HEAD"))
    private static void kreiat$shut(CallbackInfo callbackInfo) {
        BigMap.shut();
    }
}
