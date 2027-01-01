package com.roma.kreiatdispatch.mixin.optional;

import com.roma.kreiatdispatch.client.BigMap;
import com.simibubi.create.compat.trainmap.TrainMapManager;
import com.simibubi.create.content.trains.entity.Train;
import java.util.List;
import net.minecraft.network.chat.FormattedText;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Under the mouse the Create map shows the same as the dispatcher map; trains and stations without a dispatcher stay
 * as they were.
 */
@Mixin(value = TrainMapManager.class, remap = false)
abstract class TrainMapMixin {

    @Inject(method = "listTrainDetails", at = @At("HEAD"), cancellable = true)
    private static void kreiat$train(Train train, CallbackInfoReturnable<List<FormattedText>> cir) {
        if (BigMap.train(train.id)) cir.setReturnValue(null);
    }

    @Inject(method = "renderAndPick", at = @At("RETURN"), cancellable = true)
    private static void kreiat$station(CallbackInfoReturnable<List<FormattedText>> cir) {
        List<FormattedText> l = cir.getReturnValue();
        if (l != null && l.size() == 1 && BigMap.station(l.get(0).getString())) cir.setReturnValue(null);
    }
}
