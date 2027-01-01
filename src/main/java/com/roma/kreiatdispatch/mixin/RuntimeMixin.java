package com.roma.kreiatdispatch.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import com.lycoris.loconautics.content.analogcontroller.AnalogControllerBlockEntity;
import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.content.schedule.SchedulePath;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.Service;
import com.simibubi.create.content.trains.graph.TrackGraphLocation;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SableScheduleRuntime.class, remap = false)
public abstract class RuntimeMixin {
    @Shadow
    private SchedulePath path;
    @Shadow
    private boolean leftStartEdge;
    @Shadow
    private SableTrain train;

    @Shadow
    private boolean onTargetEdge(TrackGraphLocation loc) {
        throw new AssertionError();
    }

    @Shadow
    private double signedTerminalOffset(TrackGraphLocation loc) {
        throw new AssertionError();
    }

    @Shadow
    private int noseDirection() {
        throw new AssertionError();
    }

    @Inject(method = "tickSelf", at = @At("HEAD"), cancellable = true)
    private void kreiat$waitForWholeConsist(SableTrain car, AnalogControllerBlockEntity c, CallbackInfo info) {
        if (!Service.frozen(car.id())) return;
        car.setTargetSpeed(0.0);
        if (Math.abs(car.speed()) > 0.001) {
            car.setServoBrake(true);
            if (c != null) c.setScheduleTargetPower(0);
        } else if (c != null && Service.strained(car.id())) c.setScheduleTargetPower(0);
        info.cancel();
    }

    /**
     * The path is planned from the cab, but the opposite end of the train may be the one going ahead. If it already
     * stands on the station's edge before the marker, Loconautics takes the edge for the starting one and runs past
     * the station. Tell it that the goal is ahead.
     */
    @Inject(method = "tickPreTransit", at = @At("RETURN"))
    private void kreiat$stopIsAlreadyAhead(AnalogControllerBlockEntity c, CallbackInfo info) {
        if (leftStartEdge || path == null || path.hop() != null || path.station() == null
                || !Service.serves(train.id())) {
            return;
        }
        if (((SableScheduleRuntime) (Object) this).state != SableScheduleRuntime.State.IN_TRANSIT
                || !onTargetEdge(path.target())) {
            return;
        }
        if (noseDirection() * signedTerminalOffset(path.target()) > -1.0) leftStartEdge = true;
    }

    /**
     * More than 3 blocks from the arrival point Loconautics decides that a parked train was knocked away and puts it
     * back. It was us who rolled it.
     */
    @Inject(method = "driftedOffStop", at = @At("HEAD"), cancellable = true)
    private void kreiat$movedOnPurpose(CallbackInfoReturnable<Boolean> cir) {
        if (Service.rolled(train.id())) cir.setReturnValue(false);
    }

    @Unique
    private boolean kreiat$quiet;

    @WrapWithCondition(method = "hold",
            at = @At(value = "INVOKE",
                target =
                    "Lcom/lycoris/loconautics/common/train/TrainStatusChat;cannotContinue(Lcom/lycoris/loconautics/trainphysics/SableTrain;Lnet/minecraft/network/chat/Component;)V"))
    private boolean kreiat$engineOffIsFine(SableTrain car, Component text, @Local(argsOnly = true) String reason) {
        kreiat$quiet = reason.equals("no_rotation") && Service.quiet(car);
        return !kreiat$quiet && !Service.silent(car);
    }

    @WrapWithCondition(method = "tickSelf",
            at = @At(value = "INVOKE",
                target =
                    "Lcom/lycoris/loconautics/common/train/TrainStatusChat;successfulNavigation(Lcom/lycoris/loconautics/trainphysics/SableTrain;)V"))
    private boolean kreiat$noNewsAfterSilence(SableTrain car) {
        boolean say = !kreiat$quiet && !Service.silent(car);
        kreiat$quiet = false;
        return say;
    }
}
