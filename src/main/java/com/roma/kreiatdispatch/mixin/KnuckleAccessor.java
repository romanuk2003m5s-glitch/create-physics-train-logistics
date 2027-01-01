package com.roma.kreiatdispatch.mixin;

import com.lycoris.loconautics.content.knuckle.KnuckleBlockEntity;
import java.util.UUID;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = KnuckleBlockEntity.class, remap = false)
public interface KnuckleAccessor {

    @Accessor("holdSubLevelId")
    UUID kreiat$held();

    @Invoker("releaseHold")
    void kreiat$release();
}
