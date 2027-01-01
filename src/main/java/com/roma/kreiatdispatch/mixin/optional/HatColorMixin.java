package com.roma.kreiatdispatch.mixin.optional;

import com.lycoris.loconautics.client.LoconauticsPartialModels;
import com.lycoris.loconautics.content.conductorshat.ConductorsGogglesItem;
import com.lycoris.loconautics.content.conductorshat.ConductorsHatItem;
import com.roma.kreiatdispatch.Hat;
import com.roma.kreiatdispatch.Machinist;
import com.simibubi.create.AllPartialModels;
import com.simibubi.create.content.equipment.hats.EntityHats;
import dev.engine_room.flywheel.lib.model.baked.PartialModel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The driver wears the hat it was given: ours, or the Loconautics one of the same colour.
 */
@Mixin(value = EntityHats.class, remap = false)
public abstract class HatColorMixin {

    @Inject(method = "getHatFor", at = @At("RETURN"), cancellable = true)
    private static void kreiat$colour(LivingEntity entity, CallbackInfoReturnable<PartialModel> cir) {
        if (!(entity instanceof Machinist machinist) || machinist.outfit() != Machinist.MACHINIST) return;
        var i = machinist.getItemBySlot(EquipmentSlot.HEAD).getItem();
        if (i instanceof Hat) {
            cir.setReturnValue(AllPartialModels.TRAIN_HAT);
            return;
        }
        var c = i instanceof ConductorsHatItem h ? h.getColor() : i instanceof ConductorsGogglesItem g ? g.getColor()
                : null;
        PartialModel hat = c == null ? null : LoconauticsPartialModels.CONDUCTORS_HATS.get(c);
        if (hat != null) cir.setReturnValue(hat);
    }
}
