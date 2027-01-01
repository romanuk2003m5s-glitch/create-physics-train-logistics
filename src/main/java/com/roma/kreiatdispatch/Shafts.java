package com.roma.kreiatdispatch;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

/**
 * Shafts of dispatcher trains that Create wanted to break: leave them in place and reconnect them a little later.
 */
public final class Shafts {

    private Shafts() {}

    private static final Map<KineticBlockEntity, Integer> AGAIN = new LinkedHashMap<>();
    private static final Map<BlockPos, Integer> TOLD = new HashMap<>();
    private static final int WAIT = 20;

    public static boolean keep(Level level, BlockPos pos, KineticBlockEntity e) {
        String train = Service.trainAt(level, pos);
        if (train == null) return false;
        if (AGAIN.putIfAbsent(e, WAIT) == null && TOLD.merge(pos.immutable(), 1, Integer::sum) <= 3) {
            StringBuilder text = new StringBuilder();
            for (var d : Direction.values()) {
                if (level.getBlockEntity(pos.relative(d)) instanceof KineticBlockEntity k) {
                    text.append(' ')
                            .append(d.getName())
                            .append(' ')
                            .append(k.getBlockState().getBlock().getName().getString())
                            .append(' ')
                            .append(k.getTheoreticalSpeed());
                }
            }
            Service.LOG.warn("Train {}: Create wanted to break {} at {}, speed {}, flickers {}, neighbours:{}", train,
                    e.getBlockState().getBlock().getName().getString(), pos.toShortString(), e.getTheoreticalSpeed(),
                    e.getFlickerScore(), text);
        }
        return true;
    }

    static void tick() {
        if (AGAIN.isEmpty()) return;
        List<KineticBlockEntity> now = new ArrayList<>();
        AGAIN.replaceAll((e, n) -> {
            if (n <= 1) now.add(e);
            return n - 1;
        });
        for (KineticBlockEntity e : now) {
            AGAIN.remove(e);
            if (e.isRemoved() || e.getLevel() == null || !e.getLevel().isLoaded(e.getBlockPos())) continue;
            e.detachKinetics();
            e.removeSource();
            e.attachKinetics();
        }
    }

    static void forget() {
        AGAIN.clear();
        TOLD.clear();
    }
}
