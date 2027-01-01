package com.roma.kreiatdispatch.mixin.optional;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.roma.kreiatdispatch.Feed;
import com.simibubi.create.content.logistics.chute.ChuteBlockEntity;
import com.simibubi.create.foundation.item.ItemHelper.ExtractionCountMode;
import java.util.function.Predicate;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.IItemHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = ChuteBlockEntity.class, remap = false)
abstract class ChuteMixin {

    @WrapOperation(method = "handleInput",
            at = @At(value = "INVOKE",
                target =
                    "Lcom/simibubi/create/foundation/item/ItemHelper;extract(Lnet/neoforged/neoforge/items/IItemHandler;Ljava/util/function/Predicate;Lcom/simibubi/create/foundation/item/ItemHelper$ExtractionCountMode;IZ)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack kreiat$only(IItemHandler inv, Predicate<ItemStack> test, ExtractionCountMode mode, int amount,
            boolean simulate, Operation<ItemStack> old) {
        BlockEntity be = (BlockEntity) (Object) this;
        return Feed.pull(be.getLevel(), be.getBlockPos(), test, mode, amount, simulate,
                (p, m, n) -> old.call(inv, p, m, n, simulate));
    }
}
