package com.roma.kreiatdispatch;

import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.schedule.condition.ScheduleWaitCondition;
import net.createmod.catnip.data.Pair;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public final class PermitShadow extends ScheduleWaitCondition {

    @Override
    public boolean tickCompletion(Level level, Train train, CompoundTag context) {
        return false;
    }

    @Override
    public ResourceLocation getId() {
        return PermitCondition.ID;
    }

    @Override
    public Pair<ItemStack, Component> getSummary() {
        return Pair.of(ItemStack.EMPTY, Component.translatable("kreiat_dispatch.permit"));
    }

    @Override
    public MutableComponent getWaitingStatus(Level level, Train train, CompoundTag tag) {
        return Component.translatable("kreiat_dispatch.permit.waiting");
    }
}
