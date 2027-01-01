package com.roma.kreiatdispatch.mixin;

import com.lycoris.loconautics.content.schedule.ScheduleCurveSpeed;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.drive.TrainPropulsion;
import com.lycoris.loconautics.trainphysics.glue.CarriageRoll;
import com.roma.kreiatdispatch.Service;
import com.roma.kreiatdispatch.Settings;
import com.roma.kreiatdispatch.Settings.Key;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.*;
import java.util.List;
import net.createmod.catnip.data.Couple;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * With derailOnCurve off a Loconautics schedule does not brake before curves at all, although a wagon can still tip
 * over there (light locomotive at the tail, 36 blocks/s). For dispatcher trains the careful speed on curves always
 * applies.
 */
@Mixin(value = ScheduleCurveSpeed.class, remap = false)
public abstract class CurveSpeedMixin {
    @Unique
    private static final double STABLE = 0.7;
    @Unique
    private static double kreiat$wish;

    @Redirect(method = "allowedBpt",
            at = @At(value = "INVOKE", target = "Ljava/lang/Boolean;booleanValue()Z", ordinal = 0))
    private static boolean kreiat$alwaysSlowDown(Boolean on, SableTrain train, TravellingPoint nose, TrackGraph graph,
            List<Couple<TrackNode>> route, double decel) {
        boolean ours = Service.serves(train.id());
        kreiat$wish = ours ? TrainPropulsion.gearedTopBpt(train) * 20 * Settings.share(Key.CURVES) : 0;
        return on || ours;
    }

    @Inject(method = "allowedBpt", at = @At("RETURN"), cancellable = true)
    private static void kreiat$gently(SableTrain train, TravellingPoint nose, TrackGraph graph,
            List<Couple<TrackNode>> route, double decel, CallbackInfoReturnable<Double> cir) {
        double most = Service.limit(train.id());
        if (Settings.get(Key.SPEED) < 100 && Service.serves(train.id())) {
            most = Math.min(most, TrainPropulsion.gearedTopBpt(train) * Settings.share(Key.SPEED));
        }
        if (most < cir.getReturnValueD()) cir.setReturnValue(most);
    }

    @Redirect(method = "capFor",
            at = @At(value = "INVOKE",
                target =
                    "Lcom/lycoris/loconautics/trainphysics/glue/CarriageRoll;safeCurveSpeed(Lcom/lycoris/loconautics/trainphysics/glue/CarriageRoll$Roll;DDD)D"))
    private static double kreiat$faster(CarriageRoll.Roll roll, double g, double curvature, double share) {
        double safe = CarriageRoll.safeCurveSpeed(roll, g, curvature, share);
        return kreiat$wish <= safe ? safe
                : Math.max(safe, Math.min(kreiat$wish, CarriageRoll.safeCurveSpeed(roll, g, curvature, STABLE)));
    }
}
