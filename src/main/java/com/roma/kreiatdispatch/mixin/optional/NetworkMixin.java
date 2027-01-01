package com.roma.kreiatdispatch.mixin.optional;

import com.roma.kreiatdispatch.Ghost;
import com.simibubi.create.content.kinetics.KineticNetwork;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * After entering a world Create subtracts a share of every block from the saved network load as soon as the block
 * loads.
 */
@Mixin(value = KineticNetwork.class, remap = false)
abstract class NetworkMixin implements Ghost {
    @Shadow
    private float unloadedCapacity;
    @Shadow
    private float unloadedStress;
    @Shadow
    private int unloadedMembers;

    @Shadow
    public abstract void updateNetwork();

    @Override
    public boolean kreiat$settle() {
        if (unloadedMembers == 0 && unloadedStress == 0 && unloadedCapacity == 0) return false;
        unloadedMembers = 0;
        unloadedCapacity = unloadedStress = 0;
        updateNetwork();
        return true;
    }

    @Inject(method = "addSilently", at = @At("TAIL"))
    private void kreiat$noGhosts(KineticBlockEntity be, float lastCapacity, float lastStress,
            CallbackInfo callbackInfo) {
        if (unloadedMembers == 0) unloadedCapacity = unloadedStress = 0;
    }
}
