package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.condition.ScheduleWaitCondition;
import com.lycoris.loconautics.trainphysics.SableTrain;
import java.util.UUID;
import net.createmod.catnip.data.Pair;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public final class PermitCondition extends ScheduleWaitCondition {
    static final ResourceLocation ID = KreiatDispatch.id("permit");

    static CompoundTag data(UUID move) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Run", move);
        return tag;
    }

    @Override
    public boolean tickCompletion(Level level, SableTrain train, CompoundTag context) {
        return false;
    }

    @Override
    public ResourceLocation getId() {
        return ID;
    }

    @Override
    public Pair<ItemStack, Component> getSummary() {
        return Pair.of(ItemStack.EMPTY, Component.translatable("kreiat_dispatch.permit"));
    }

    @Override
    public MutableComponent getWaitingStatus(Level level, SableTrain train, CompoundTag tag) {
        return Component.translatable("kreiat_dispatch.permit.waiting");
    }
}
