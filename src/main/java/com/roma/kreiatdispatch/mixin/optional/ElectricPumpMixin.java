package com.roma.kreiatdispatch.mixin.optional;

import com.simibubi.create.content.fluids.pump.PumpBlockEntity;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

/**
 * Electro Energetics: on every volt of change the pump drops its pressure and starts again. While the train speeds up
 * or brakes, the voltage drifts every tick, fuel does not reach the engine and the locomotive stalls with a full
 * tank.
 */
@Pseudo
@Mixin(targets = "com.george_vi.electroenergetics.content.electric_pump.ElectricPumpBlockEntity", remap = false)
public abstract class ElectricPumpMixin {

    @Shadow
    public abstract float getSpeed();

    @Unique
    private float kreiat$pushed;

    @Redirect(method = "setVoltage",
            at = @At(value = "INVOKE",
                target =
                    "Lcom/george_vi/electroenergetics/content/electric_pump/ElectricPumpBlockEntity;updatePressureChange()V"))
    private void kreiat$keepFlow(@Coerce PumpBlockEntity self) {
        float now = getSpeed();
        if (now != 0 && Math.signum(now) == Math.signum(kreiat$pushed)
                && Math.abs(now - kreiat$pushed) < 0.1f * Math.abs(kreiat$pushed)) {
            return;
        }
        kreiat$pushed = now;
        self.updatePressureChange();
    }
}
