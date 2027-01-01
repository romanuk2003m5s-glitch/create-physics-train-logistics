package com.roma.kreiatdispatch.mixin;

import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.Queue;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ChunkMap;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;

/**
 * 1.21.1 hangs when leaving a world. processUnloads puts a chunk that is still generating back into the same queue,
 * and with no time limit on closing the loop never ends and the generation never finishes.
 */
@Mixin(ChunkMap.class)
public abstract class ExitHangMixin {
    @Shadow
    @Final
    private Queue<Runnable> unloadQueue;
    @Shadow
    @Final
    private LongSet toDrop;

    @ModifyVariable(method = "processUnloads", at = @At("HEAD"), argsOnly = true)
    private BooleanSupplier kreiat$finite(BooleanSupplier more) {
        int[] left = {2 * (unloadQueue.size() + toDrop.size()) + 200};
        return () -> left[0]-- > 0 && more.getAsBoolean();
    }
}
