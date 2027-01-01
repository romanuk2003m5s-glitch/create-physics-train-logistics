package com.roma.kreiatdispatch.mixin;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.content.schedule.SchedulePath;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = SableScheduleRuntime.class, remap = false)
public interface RuntimeAccessor {

    @Accessor("path")
    SchedulePath kreiat$path();

    @Accessor("quietReplan")
    void kreiat$quiet(boolean v);

    @Accessor("lastStatus")
    String kreiat$lastStatus();
}
