package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.sable.SubLevelBlocks;
import com.lycoris.loconautics.content.industrial.IndustrialTankBlockEntity;
import com.lycoris.loconautics.content.industrial.TankMultiblock;
import com.simibubi.create.content.contraptions.actors.psi.PortableStorageInterfaceBlockEntity;
import com.simibubi.create.content.fluids.tank.CreativeFluidTankBlockEntity;
import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.IItemHandler;

final class Cargo {
    private static final int TANK = 8000, SLOTS = 9;
    static final String ALL = "item:*";

    record Content(Map<String, Long> goods, long fluidRoom, int slots, int freeSlots, long fuel, long fuelRoom,
            boolean starved, long way) {

        long count(String good) {
            if (!good.equals(ALL)) return goods.getOrDefault(good, 0L);
            long n = 0;
            for (var e : goods.entrySet()) {
                if (e.getKey().startsWith("item:")) n += e.getValue();
            }
            return n;
        }

        boolean empty() {
            return goods.isEmpty();
        }

        boolean drained() {
            long wet = 0;
            for (var e : goods.entrySet()) {
                if (e.getKey().startsWith("fluid:")) {
                    wet += e.getValue();
                } else {
                    return false;
                }
            }
            return wet * 20 <= fluidRoom;
        }

        boolean wet() {
            return fluidRoom * 20.0 / TANK >= slots;
        }

        Content only(boolean wet) {
            if (fluidRoom == 0 || slots == 0) return this;
            Map<String, Long> g = new TreeMap<>(goods);
            g.keySet().removeIf(k -> k.startsWith("fluid:") != wet);
            return wet ? new Content(g, fluidRoom, 0, 0, fuel, fuelRoom, starved, 0)
                    : new Content(g, 0, slots, freeSlots, fuel, fuelRoom, starved, way);
        }
    }

    static final Content NONE = new Content(Map.of(), 0, 0, 0, -1, 0, false, 0);

    static Content scan(ServerSubLevel sub) {
        return sub == null ? NONE
                : scan(sub.getLevel(), SubLevelBlocks.blockEntities(sub),
                    DispatchData.get(sub.getLevel().getServer()).tanks);
    }

    static Content scan(Level level, Collection<BlockEntity> all) {
        return scan(level, all, null);
    }

    static boolean prime(ServerSubLevel sub, int amount) {
        if (sub == null) return false;
        Level level = sub.getLevel();
        Collection<BlockEntity> all = SubLevelBlocks.blockEntities(sub);
        List<IFluidHandler> engines = new ArrayList<>(), tanks = new ArrayList<>();
        for (BlockEntity be : all) {
            IFluidHandler iFluidHandler = level.getCapability(Capabilities.FluidHandler.BLOCK, be.getBlockPos(), null);
            if (iFluidHandler == null || iFluidHandler.getTanks() == 0) continue;
            if (be instanceof GeneratingKineticBlockEntity && be.getClass().getSimpleName().contains("Engine")) {
                for (int i = 0; i < iFluidHandler.getTanks(); i++) {
                    if (!iFluidHandler.getFluidInTank(i).isEmpty()) return false;
                }
                engines.add(iFluidHandler);
            } else if (!through(level, be, true)) tanks.add(iFluidHandler);
        }
        for (IFluidHandler iFluidHandler : engines) {
            for (IFluidHandler from : tanks) {
                FluidStack fluid = from.drain(amount, IFluidHandler.FluidAction.SIMULATE);
                int n = fluid.isEmpty() ? 0 : iFluidHandler.fill(fluid, IFluidHandler.FluidAction.SIMULATE);
                if (n <= 0) continue;
                iFluidHandler.fill(from.drain(n, IFluidHandler.FluidAction.EXECUTE), IFluidHandler.FluidAction.EXECUTE);
                return true;
            }
        }
        return false;
    }

    private static Content scan(Level level, Collection<BlockEntity> all, LongSet tanks) {
        List<IFluidHandler> engines = new ArrayList<>();
        for (BlockEntity be : all) {
            if (be instanceof GeneratingKineticBlockEntity && be.getClass().getSimpleName().contains("Engine")) {
                IFluidHandler iFluidHandler = level.getCapability(Capabilities.FluidHandler.BLOCK, be.getBlockPos(),
                        null);
                if (iFluidHandler != null && iFluidHandler.getTanks() > 0) engines.add(iFluidHandler);
            }
        }
        Map<String, Long> goods = new TreeMap<>(), way = new TreeMap<>();

        boolean starved = !engines.isEmpty();
        for (IFluidHandler iFluidHandler : engines) {
            for (int i = 0; i < iFluidHandler.getTanks(); i++) {
                starved &= iFluidHandler.getFluidInTank(i).isEmpty();
            }
        }
        long room = 0, fuel = 0, fuelRoom = 0, dry = 0, biggest = 0;
        boolean main = false;
        Map<Object, List<BlockPos>> spots = new IdentityHashMap<>();
        if (tanks != null && !engines.isEmpty()) {
            for (BlockEntity be : all) {
                IFluidHandler iFluidHandler = level.getCapability(Capabilities.FluidHandler.BLOCK, be.getBlockPos(),
                        null);
                if (iFluidHandler != null && iFluidHandler.getTanks() > 0 && iFluidHandler.getTankCapacity(0) >= TANK) {
                    spots.computeIfAbsent(whole(be, iFluidHandler), x -> new ArrayList<>()).add(be.getBlockPos());
                }
            }
        }
        long most = 0;
        int slots = 0, free = 0;

        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<BlockPos> chests = new HashSet<>();
        for (BlockEntity be : all) {
            IFluidHandler iFluidHandler = level.getCapability(Capabilities.FluidHandler.BLOCK, be.getBlockPos(), null);
            if (iFluidHandler != null && !through(level, be, true) && seen.add(whole(be, iFluidHandler))) {
                for (int i = 0; i < iFluidHandler.getTanks(); i++) {
                    FluidStack fluid = iFluidHandler.getFluidInTank(i);
                    boolean burns = !fluid.isEmpty() && burns(engines, fluid);
                    var own = spots.getOrDefault(whole(be, iFluidHandler), List.of());

                    if (burns) {
                        fuel += be instanceof CreativeFluidTankBlockEntity ? iFluidHandler.getTankCapacity(i)
                                : fluid.getAmount();
                        fuelRoom += iFluidHandler.getTankCapacity(i);
                        if (iFluidHandler.getTankCapacity(i) >= TANK) {
                            main = true;
                            biggest = Math.max(biggest, iFluidHandler.getTankCapacity(i));
                        }
                        for (var p : own) tanks.add(p.asLong());
                    }
                    if (iFluidHandler.getTankCapacity(i) < TANK || burns) continue;
                    if (!fluid.isEmpty()) {
                        for (var p : own) tanks.remove(p.asLong());
                    } else if (own.stream().anyMatch(p -> tanks.contains(p.asLong()))) {
                        fuelRoom += iFluidHandler.getTankCapacity(i);
                        main = true;
                        biggest = Math.max(biggest, iFluidHandler.getTankCapacity(i));
                        continue;
                    }
                    room += iFluidHandler.getTankCapacity(i);
                    if (fluid.isEmpty()) {
                        dry += iFluidHandler.getTankCapacity(i);
                        most = Math.max(most, iFluidHandler.getTankCapacity(i));
                    }
                    if (!fluid.isEmpty()) {
                        goods.merge("fluid:" + BuiltInRegistries.FLUID.getKey(fluid.getFluid()),
                                (long) fluid.getAmount(), Long::sum);
                    }
                }
            }
            IItemHandler iItemHandler = level.getCapability(Capabilities.ItemHandler.BLOCK, be.getBlockPos(), null);

            if (iItemHandler != null && iItemHandler.getSlots() < SLOTS && passes(be) && seen.add(iItemHandler)) {
                for (int i = 0; i < iItemHandler.getSlots(); i++) {
                    ItemStack stack = iItemHandler.getStackInSlot(i);
                    if (!stack.isEmpty()) {
                        way.merge("item:" + BuiltInRegistries.ITEM.getKey(stack.getItem()), (long) stack.getCount(),
                                Long::sum);
                    }
                }
            }
            if (iItemHandler != null && iItemHandler.getSlots() >= SLOTS && !through(level, be, false)
                    && seen.add(iItemHandler) && (half(be) == null || chests.add(half(be)))) {
                for (int i = 0; i < iItemHandler.getSlots(); i++) {
                    ItemStack stack = iItemHandler.getStackInSlot(i);
                    slots++;
                    if (stack.isEmpty()) {
                        free++;
                    } else {
                        goods.merge("item:" + BuiltInRegistries.ITEM.getKey(stack.getItem()), (long) stack.getCount(),
                                Long::sum);
                    }
                }
            }
        }
        if (slots > 0) way.forEach((g, n) -> goods.merge(g, n, Long::sum));

        if (!engines.isEmpty() && (!main || starved && most > biggest)) {
            fuelRoom += dry;
            room -= dry;
        }
        return new Content(goods, room, slots, free, engines.isEmpty() ? -1
                : fuel, fuelRoom, starved, way.values().stream().mapToLong(Long::longValue).sum());
    }

    /**
     * A wagon copied with a schematic carries a Loconautics tank whose blocks point to the original one, so nothing
     * can fill it. Rebuilds such a tank and keeps its contents. Returns how many were rebuilt.
     */
    static int mend(ServerSubLevel sub) {
        if (sub == null) return 0;
        int n = 0;
        for (BlockEntity be : List.copyOf(SubLevelBlocks.blockEntities(sub))) {
            if (!(be instanceof IndustrialTankBlockEntity t) || t.isController() || t.getControllerBE() != null) {
                continue;
            }
            TankMultiblock.Group group = TankMultiblock.collect(sub.getLevel(), List.of(be.getBlockPos()), Set.of());
            if (!group.complete() || !TankMultiblock.fitsSize(group.cells())) continue;
            TankMultiblock.reform(sub.getLevel(), be.getBlockPos());
            n++;
        }
        return n;
    }

    /**
     * Every block of a Loconautics tank exposes the whole contents as a separate object: count the tank once.
     */
    private static Object whole(BlockEntity be, IFluidHandler iFluidHandler) {
        return be instanceof IndustrialTankBlockEntity t && t.getControllerBE() != null ? t.getControllerBE()
                : iFluidHandler;
    }

    private static boolean passes(BlockEntity be) {
        String n = be.getClass().getSimpleName();
        return be instanceof PortableStorageInterfaceBlockEntity || n.contains("Hopper")
                || n.contains("DockingConnector") || n.contains("Chute") || n.contains("HoseConnector");
    }

    private static final Set<String> DOORS = Set.of("port", "bridge", "interface", "hatch", "connector", "proxy",
            "access");

    static boolean mirror(Level level, BlockEntity be, boolean fluid) {
        var id = BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock());
        if (id.getNamespace().equals("minecraft") || Arrays.stream(id.getPath().split("_")).noneMatch(DOORS::contains)
                || !holds(level, be, fluid)) {
            return false;
        }
        for (var q : Direction.values()) {
            BlockEntity n = level.getBlockEntity(be.getBlockPos().relative(q));
            if (n != null && n.getBlockState().getBlock() != be.getBlockState().getBlock() && holds(level, n, fluid)) {
                return true;
            }
        }
        return false;
    }

    private static boolean through(Level level, BlockEntity be, boolean fluid) {
        return passes(be) || mirror(level, be, fluid);
    }

    private static BlockPos half(BlockEntity be) {
        var s = be.getBlockState();
        if (!(s.getBlock() instanceof ChestBlock) || s.getValue(ChestBlock.TYPE) == ChestType.SINGLE) {
            return null;
        }
        var o = be.getBlockPos().relative(ChestBlock.getConnectedDirection(s));
        return o.compareTo(be.getBlockPos()) < 0 ? o : be.getBlockPos();
    }

    static boolean holds(Level level, BlockEntity be, boolean fluid) {
        if (fluid) {
            IFluidHandler iFluidHandler = level.getCapability(Capabilities.FluidHandler.BLOCK, be.getBlockPos(), null);
            return iFluidHandler != null && iFluidHandler.getTanks() > 0 && iFluidHandler.getTankCapacity(0) >= TANK;
        }
        IItemHandler iItemHandler = level.getCapability(Capabilities.ItemHandler.BLOCK, be.getBlockPos(), null);
        return iItemHandler != null && iItemHandler.getSlots() >= SLOTS;
    }

    private static boolean burns(List<IFluidHandler> engines, FluidStack fluid) {
        for (IFluidHandler iFluidHandler : engines) {
            for (int i = 0; i < iFluidHandler.getTanks(); i++) {
                if (iFluidHandler.isFluidValid(i, fluid) || fluid.is(iFluidHandler.getFluidInTank(i).getFluid())) {
                    return true;
                }
            }
        }
        return false;
    }
}
