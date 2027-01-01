package com.roma.kreiatdispatch.mixin.optional;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.roma.kreiatdispatch.Feed;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.inventory.CapManipulationBehaviourBase;
import com.simibubi.create.foundation.blockEntity.behaviour.inventory.InvManipulationBehaviour;
import com.simibubi.create.foundation.item.ItemHelper.ExtractionCountMode;
import java.util.function.Predicate;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import org.spongepowered.asm.mixin.Mixin;

/**
 * A funnel the player marked with the pointer only lets out what the train needs.
 */
@Mixin(value = InvManipulationBehaviour.class, remap = false)
abstract class FunnelMixin extends CapManipulationBehaviourBase<IItemHandler, InvManipulationBehaviour> {

    private FunnelMixin(SmartBlockEntity be, InterfaceProvider target) {
        super(be, target);
    }

    @WrapMethod(method =
            "extract(Lcom/simibubi/create/foundation/item/ItemHelper$ExtractionCountMode;ILjava/util/function/Predicate;)Lnet/minecraft/world/item/ItemStack;")
    private ItemStack kreiat$only(ExtractionCountMode mode, int amount, Predicate<ItemStack> test,
            Operation<ItemStack> old) {
        boolean simulate = simulateNext;
        ItemStack stack = Feed.pull(blockEntity.getLevel(), blockEntity.getBlockPos(), test, mode, amount, simulate,
                (p, m, n) -> {
            simulateNext = simulate;
            return old.call(m, n, p);
        });
        simulateNext = false;
        return stack;
    }
}
