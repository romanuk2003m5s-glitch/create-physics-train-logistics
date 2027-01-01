package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.sable.SubLevelBlocks;
import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.TrainConsist;
import com.lycoris.loconautics.trainphysics.station.TrainStations;
import com.roma.kreiatdispatch.DispatchData.*;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.*;
import kreiat.dispatch.core.Net;
import kreiat.dispatch.core.Supply;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import org.joml.Vector3d;

/**
 * Docking: the mouth of the working wagon has to stop opposite the station's loading point, not "nose at the
 * station".
 */
final class Dock {
    private static final double CLOSE = 0.4;
    private static final double NEAR = 1.4;

    // Loconautics counts an arrival 3 blocks before the marker and pulls the train up to it; it does not see our
    // virtual marker, so we do the pulling.
    private static final double SNAP = 4.5;
    private static final int ASIDE = 9;
    private static final int TRIES = 4;

    private static final class Settle {
        GlobalPos hold;
        BlockPos own;
        int way;
        int tries, snaps, sign = 1;
        double was, from, asked, glide, pace;
        boolean push, fresh;
        String lack = "";
        long since;
        boolean moving, done, cold;
        String key = "";
    }

    private static final Map<UUID, Settle> SETTLE = new HashMap<>();
    private static final Set<UUID> ROLLED = new HashSet<>();

    static boolean rolled(UUID train) {
        return ROLLED.contains(train);
    }

    static void issued(UUID train) {
        ROLLED.remove(train);
    }

    static void forget() {
        CLOSED.clear();
        SETTLE.clear();
        ROLLED.clear();
        MISSED.clear();
        REACH.clear();
        HELD.clear();
        DULL.clear();
        fresh = 0;
    }

    static void drop(UUID t) {
        SETTLE.remove(t);
    }

    static boolean stands(TrainRec t) {
        Settle settle = SETTLE.get(t.train);
        return settle != null && settle.done;
    }

    static boolean hatch(BlockEntity be, boolean fluid) {
        String id = path(be.getBlockState());
        if (id.contains("decoration") || id.contains("clamp")) return false;
        if (id.endsWith("hose_connector")) return id.contains("item") != fluid;
        if (id.equals("docking_connector")) return true;
        if (fluid ? id.equals("portable_fluid_interface") || id.equals("fluid_hose")
                : id.equals("portable_storage_interface") || id.equals("item_hose")) {
            return true;
        }
        return shown(be, fluid);
    }

    private static String path(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
    }

    private static boolean shown(BlockEntity be, boolean fluid) {
        DispatchData d = Service.data();
        if (d == null || d.ports.isEmpty() && d.spots.isEmpty()) return false;
        if (be.getLevel() != null && d.spots.contains(GlobalPos.of(be.getLevel().dimension(), be.getBlockPos()))) {
            return true;
        }
        return d.ports.contains(BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock()).toString())
                && passes(be, fluid);
    }

    static boolean passes(BlockEntity be, boolean fluid) {
        if (be.getLevel() != null) {
            for (Direction side : SIDES) {
                if (fluid ? be.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, be.getBlockPos(), side) != null
                        : be.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, be.getBlockPos(), side) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    private enum Kin {
        MAGNET, PORTABLE, DOCKING, HAND, MARK, STORE
    }

    private static Kin kin(BlockState state) {
        String id = path(state);
        return id.contains("magnet") && id.endsWith("connector") ? Kin.MAGNET : id.startsWith("portable_")
                ? Kin.PORTABLE : id.equals("docking_connector") ? Kin.DOCKING
                : id.endsWith("hose_connector") || id.endsWith("_hose") ? Kin.HAND : Kin.MARK;
    }

    private static String maker(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace();
    }

    private static Vec3 face(BlockState state) {
        for (var q : state.getProperties()) {
            if (q.getName().equals("facing") && state.getValue(q) instanceof Direction side) {
                return Vec3.atLowerCornerOf(side.getNormal());
            }
        }
        return null;
    }

    private record Mouth(BlockPos pos, Vec3 at, Kin kin, String maker, double off, double all, double side, double up,
            Vec3 face, boolean mark) {

        double off(int way) {
            return way > 0 ? off : all - off;
        }
    }

    private record Spot(double at, Kin kin, String maker, double side, double up, Vec3 face) {}
    private record Fit(double cost, String bad, int by) {}

    private static final Vec3 UP = new Vec3(0, 1, 0);

    private static Vec3 turn(Vec3 v, Vec3 way) {
        return v == null ? null : new Vec3(v.dot(way), v.dot(way.cross(UP)), v.y);
    }

    private static Spot spot(ServerLevel level, TrackMap.Cluster track, ShelfRec shelf) {
        double at = spot(track, shelf);
        if (Double.isNaN(at) || !level.isLoaded(shelf.dock)) return null;
        BlockState state = level.getBlockState(shelf.dock);
        Vec3 way = track.seg.pos(Math.min(track.seg.len(), at + 0.5))
                .subtract(track.seg.pos(Math.max(0, at - 0.5)))
                .multiply(1, 0, 1)
                .normalize(), v = Vec3.atCenterOf(shelf.dock)
                .subtract(track.seg.pos(at));

        // a Create wheel is measured from the rail top, one block above the track node
        return new Spot(at, kin(state), maker(state), v.dot(way.cross(UP)), v.y - 1, turn(face(state), way));
    }

    private static Fit fit(Mouth mouth, Spot spot, int way) {
        if (mouth.kin == Kin.STORE) return new Fit(0, "", 0);
        double side = (way > 0 ? -mouth.side : mouth.side) - spot.side, up = mouth.up - spot.up,
                far = Math.hypot(side, up);
        Vec3 look = mouth.face == null ? null : way > 0 ? new Vec3(-mouth.face.x, -mouth.face.y, mouth.face.z)
                : mouth.face;

        if (mouth.mark || mouth.kin == Kin.MARK || spot.kin == Kin.MARK) {
            return new Fit(far - (mouth.mark ? 3 : 0) + (mouth.kin == spot.kin || mouth.mark ? 0 : 5), "", 0);
        }
        if (mouth.kin != spot.kin && (mouth.kin == Kin.MAGNET || mouth.kin == Kin.HAND) != (spot.kin == Kin.MAGNET
                || spot.kin == Kin.HAND) || !mouth.maker.equals(spot.maker)) {
            return new Fit(200 + far, "kind", 0);
        }
        if (mouth.kin == Kin.HAND || spot.kin == Kin.HAND) {
            return far > HAND ? new Fit(100 + far, "far", 0) : new Fit(far + (mouth.kin == spot.kin ? 0 : 5), "", 0);
        }
        if (look == null || spot.face == null || Math.abs(spot.face.x) > 0.7) return new Fit(far, "", 0);
        double d = side * spot.face.y + up * spot.face.z, ds = side - d * spot.face.y, du = up - d * spot.face.z;

        // the magnet reaches one block sideways and five ahead, the Create interface works straight across, the
        // Simulated connector extends exactly three blocks between centres
        double may = spot.kin == Kin.MAGNET ? 1.45 : spot.kin == Kin.PORTABLE ? 0.7
                : 0.45, min = spot.kin == Kin.DOCKING ? 2.55 : 0.5, max = spot.kin == Kin.MAGNET ? 5.4
                : spot.kin == Kin.PORTABLE ? 2.5 : 3.45;
        if (look.dot(spot.face) > -0.7 || d <= 0) return new Fit(150 + far, "side", 0);
        if (Math.abs(du) > may) {
            return new Fit(100 + far, du > 0 ? "higher" : "lower", (int) Math.max(1, Math.round(Math.abs(du))));
        }
        if (Math.abs(ds) > may || d > max) return new Fit(100 + far, "far", 0);
        return d < min ? new Fit(100 + far, "near", 0) : new Fit(far, "", 0);
    }

    private static final double HAND = 9.5;

    private static Mouth best(List<Mouth> all, Spot spot, int way) {
        Mouth mouth = null;
        for (Mouth m : all) {
            if (mouth == null || spot != null && fit(m, spot, way).cost < fit(mouth, spot, way).cost) {
                mouth = m;
            }
        }
        return mouth;
    }

    static double[] project(TrackMap.Seg seg, double around, Vec3 p, double reach) {
        double best = Double.MAX_VALUE, at = 0;
        for (double x = Math.max(0, around - reach); x <= Math.min(seg.len(), around + reach); x++) {
            double d = flat(seg.pos(x), p);
            if (d < best) {
                best = d;
                at = x;
            }
        }
        double mid = at;
        for (double x = Math.max(0, mid - 1); x <= Math.min(seg.len(), mid + 1); x += 0.05) {
            double d = flat(seg.pos(x), p);
            if (d < best) {
                best = d;
                at = x;
            }
        }
        return new double[] {at, Math.sqrt(best)};
    }

    static double[] along(TrackMap.Cluster track, Vec3 p) {
        return project(track.seg, (track.left + track.right) / 2, p, (track.right - track.left) / 2 + 8);
    }

    private static double flat(Vec3 a, Vec3 b) {
        return (a.x - b.x) * (a.x - b.x) + (a.z - b.z) * (a.z - b.z);
    }

    static boolean gone(ServerLevel level, ShelfRec shelf) {
        return shelf.dock == null || level.isLoaded(shelf.dock)
                && (level.getBlockEntity(shelf.dock) == null
                    || !hatch(level.getBlockEntity(shelf.dock), !shelf.items()));
    }

    static BlockPos find(ServerLevel level, TrackMap map, ShelfRec x) {
        Set<BlockPos> taken = new HashSet<>();
        for (ShelfRec y : DispatchData.get(level.getServer()).shelves) {
            if (y != x && y.dock != null
                    && !(y.fuel == x.fuel && y.shelf.role == x.shelf.role
                        && y.blocks.stream().anyMatch(x.blocks::contains))) {
                taken.add(y.dock);
            }
        }
        boolean fluid = x.shelf.good.startsWith("fluid:");
        BlockPos best = null;
        double near = Double.MAX_VALUE;
        for (TrackMap.Cluster track : map.clusters) {
            for (TrackMap.Mark mark : track.marks) {
                if (mark.station() != null && mark.name().equals(x.shelf.place)) {
                    Vec3 at = track.seg.pos(mark.at());
                    Set<Long> chunks = new LinkedHashSet<>();
                    for (double u = Math.max(0, track.left); u <= Math.min(track.seg.len(), track.right); u += 8) {
                        Vec3 v = track.seg.pos(u);
                        for (int i = -1; i <= 1; i++) {
                            for (int k = -1; k <= 1; k++) {
                                chunks.add(ChunkPos.asLong((int) Math.floor(v.x / 16) + i,
                                        (int) Math.floor(v.z / 16) + k));
                            }
                        }
                    }
                    for (long u : chunks) {
                        var chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(u), ChunkPos.getZ(u));
                        if (chunk == null) continue;
                        for (BlockEntity be : chunk.getBlockEntities().values()) {
                            if (!hatch(be, fluid) || taken.contains(be.getBlockPos())
                                    || Math.abs(be.getBlockPos().getY() - at.y) > ASIDE) {
                                continue;
                            }
                            double[] q = along(track, Vec3.atCenterOf(be.getBlockPos()));
                            double d = x.blocks.isEmpty() ? q[1] : be.getBlockPos().distSqr(x.blocks.get(0));
                            if (q[1] <= ASIDE && d < near) {
                                near = d;
                                best = be.getBlockPos().immutable();
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    static String place(ServerLevel level, TrackMap map, BlockPos pos) {
        String r = null;
        double best = Double.MAX_VALUE;
        Vec3 p = Vec3.atCenterOf(pos);
        for (TrackMap.Cluster track : map.clusters) {
            double[] q = along(track, p);
            if (q[1] > ASIDE || Math.abs(track.seg.pos(q[0]).y - pos.getY()) > ASIDE) continue;
            for (TrackMap.Mark mark : track.marks) {
                if (mark.station() != null && q[1] * 1000 + Math.abs(mark.at() - q[0]) < best) {
                    best = q[1] * 1000 + Math.abs(mark.at() - q[0]);
                    r = mark.name();
                }
            }
        }
        return r;
    }

    static String wrong(ServerLevel level, TrackMap map, ShelfRec x, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !hatch(be, x.shelf.good.startsWith("fluid:"))) {
            return x.shelf.good.startsWith("fluid:") ? "bad_dock.fluid" : "bad_dock.item";
        }
        for (TrackMap.Cluster track : map.clusters) {
            for (TrackMap.Mark mark : track.marks) {
                if (mark.station() != null && mark.name().equals(x.shelf.place)
                        && along(track, Vec3.atCenterOf(pos))[1] <= ASIDE) {
                    return null;
                }
            }
        }
        return "far_dock";
    }

    private static double spot(TrackMap.Cluster track, ShelfRec shelf) {
        if (shelf == null || shelf.dock == null) return Double.NaN;
        double[] q = along(track, Vec3.atCenterOf(shelf.dock));
        return q[1] <= ASIDE ? q[0] : Double.NaN;
    }

    private static final Set<GlobalPos> CLOSED = new HashSet<>();

    static void gate(MinecraftServer server, DispatchData data) {
        if (data.shelves.isEmpty() && CLOSED.isEmpty()) return;
        Map<GlobalPos, Boolean> want = new HashMap<>();
        for (GlobalPos globalPos : CLOSED) want.put(globalPos, false);
        Map<TrainRec, List<Vec3>> cars = new HashMap<>();
        Set<GlobalPos> open = new HashSet<>();
        for (ShelfRec x : data.shelves) {
            if (x.dock != null) {
                GlobalPos globalPos =
                        GlobalPos.of(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(x.dimension)),
                            x.dock);
                Vec3 at = Vec3.atCenterOf(x.dock);
                for (TrainRec t : data.trains.values()) {
                    if (Control.placed(t.train) && t.dimension.equals(x.dimension)) {
                        if (cars.computeIfAbsent(t, Dock::bodies)
                                .stream()
                                .noneMatch(v -> v.distanceToSqr(at) < NIGH * NIGH)) {
                            continue;
                        }
                        Settle settle = SETTLE.get(t.train);
                        if (t.run != null && t.run.arrivedAt >= 0 && settle != null && settle.done && Stock.busy(t)
                                && shelf(data, t) != null && shelf(data, t).point() == x.point()) {
                            open.add(globalPos);
                        } else {
                            want.put(globalPos, true);
                        }
                    }
                }
            }
        }
        for (GlobalPos globalPos : open) want.put(globalPos, false);

        for (var e : SETTLE.entrySet()) {
            TrainRec t = data.trains.get(e.getKey());
            if (e.getValue().hold != null && t != null && t.run != null && t.run.arrivedAt >= 0 && e.getValue().done
                    && Stock.busy(t)) {
                open.add(e.getValue().hold);
            }
        }
        Set<GlobalPos> was = Set.copyOf(HELD);
        for (GlobalPos globalPos : was) {
            if (!open.contains(globalPos)) {
                HELD.remove(globalPos);
                extend(server, globalPos, null);
            }
        }
        want.forEach((p, shut) -> {
            if (!was.contains(p) || shut) set(server, p, shut);
        });
        for (GlobalPos globalPos : open) {
            if (extend(server, globalPos, true)) HELD.add(globalPos);
        }
    }

    private static final Set<GlobalPos> HELD = new HashSet<>();

    private static boolean extend(MinecraftServer server, GlobalPos globalPos, Boolean on) {
        ServerLevel level = server.getLevel(globalPos.dimension());
        if (level == null || !level.isLoaded(globalPos.pos())) return false;
        var state = level.getBlockState(globalPos.pos());
        if (kin(state) != Kin.DOCKING || !state.hasProperty(BlockStateProperties.POWERED)) return false;
        boolean out = on == null ? level.hasNeighborSignal(globalPos.pos()) : on;
        if (state.getValue(BlockStateProperties.POWERED) != out) {
            level.setBlock(globalPos.pos(), state.setValue(BlockStateProperties.POWERED, out), 2);
        }
        return true;
    }

    static void letGo(MinecraftServer server, TrainRec t) {
        Settle settle = SETTLE.get(t.train);
        if (settle == null || settle.hold == null) return;
        GlobalPos own = settle.hold;
        settle.hold = null;
        if (HELD.remove(own)) extend(server, own, null);
    }

    private static final double NIGH = 32;

    private static List<Vec3> bodies(TrainRec t) {
        List<Vec3> r = new ArrayList<>();
        SableTrain x = Loco.train(t.train);
        if (x != null) {
            for (SableTrain c : SableScheduleRuntime.consistCars(x)) {
                Vec3 a = c.car().carriage().leadingPos(), b = c.car().carriage().trailingPos();
                if (a != null) r.add(a);
                if (b != null) r.add(b);
            }
        }
        return r;
    }

    private static void set(MinecraftServer server, GlobalPos globalPos, boolean shut) {
        ServerLevel level = server.getLevel(globalPos.dimension());
        if (level == null || !level.isLoaded(globalPos.pos())) return;
        var state = level.getBlockState(globalPos.pos());
        if (kin(state) == Kin.DOCKING) {
            if (shut) {
                CLOSED.add(globalPos);
            } else {
                CLOSED.remove(globalPos);
            }
            extend(server, globalPos, shut ? false : null);
            return;
        }
        if (!state.hasProperty(BlockStateProperties.POWERED) || kin(state) != Kin.MAGNET) {
            CLOSED.remove(globalPos);
            return;
        }
        if (shut) {
            CLOSED.add(globalPos);
        } else {
            CLOSED.remove(globalPos);
        }
        boolean off = shut || level.hasNeighborSignal(globalPos.pos());
        if (state.getValue(BlockStateProperties.POWERED) != off) {
            level.setBlock(globalPos.pos(), state.setValue(BlockStateProperties.POWERED, off), 2);
        }
    }

    static void release(MinecraftServer server) {
        for (GlobalPos globalPos : List.copyOf(CLOSED)) set(server, globalPos, false);
        for (GlobalPos globalPos : List.copyOf(HELD)) extend(server, globalPos, null);
        HELD.clear();
    }

    private static List<BlockEntity> hatches(SubLevel sub, ShelfRec x) {
        boolean fluid = x.shelf.good.startsWith("fluid:");
        List<BlockEntity> all = new ArrayList<>(), fit = new ArrayList<>();
        for (BlockEntity be : SubLevelBlocks.blockEntities(sub)) {
            if (hatch(be, fluid)) {
                all.add(be);
                if (fluid
                        || !BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock())
                            .getPath()
                            .endsWith("hose_connector")
                        || !(be instanceof KineticBlockEntity k)
                        || Math.abs(k.getSpeed()) >= ITEM_RPM == (x.shelf.role == Supply.Role.STORE)) {
                    fit.add(be);
                }
            }
        }
        return fit.isEmpty() ? all : fit;
    }

    private static final int ITEM_RPM = 32;

    static void flush(TrainRec train, SableTrain car, ShelfRec x) {
        var sub = Loco.body(car);
        ServerLevel level = Service.level(x.dimension);
        BlockPos dock = x.point().dock;
        if (sub == null || level == null || dock == null || !x.shelf.good.startsWith("fluid:")) return;
        List<BlockEntity> all = new ArrayList<>(hatches(sub, x));
        if (level.isLoaded(dock) && level.getBlockEntity(dock) != null) all.add(level.getBlockEntity(dock));
        for (BlockEntity be : all) {
            if (path(be.getBlockState()).endsWith("hose_connector")) {
                var odd = odd(be, x.shelf.good);
                if (odd == null || odd.getAmount() > 1000) continue;
                for (Direction side : SIDES) {
                    var h = be.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, be.getBlockPos(), side);
                    if (h != null && !h.drain(odd.copy(), IFluidHandler.FluidAction.EXECUTE).isEmpty()) {
                        Service.LOG.info("Train {}: drained the rest from the hose, {}", train.name, odd);
                        break;
                    }
                }
            }
        }
    }

    private static final Direction[] SIDES = {null, Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH,
            Direction.WEST, Direction.EAST};

    static FluidStack odd(BlockEntity be, String good) {
        for (Direction side : SIDES) {
            var h = be.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, be.getBlockPos(), side);
            if (h != null) {
                for (int i = 0; i < h.getTanks(); i++) {
                    if (!h.getFluidInTank(i).isEmpty()
                            && !good.equals("fluid:"
                                + BuiltInRegistries.FLUID.getKey(h.getFluidInTank(i).getFluid()))) {
                        return h.getFluidInTank(i).copy();
                    }
                }
            }
        }
        return null;
    }

    private static List<Mouth> mouths(List<SableTrain> order, List<Vec3> w, SableTrain car, ShelfRec shelf) {
        List<Mouth> r = new ArrayList<>();
        int i = 2 * order.indexOf(car);
        var sub = Loco.body(car);
        if (sub == null || w.isEmpty() || i < 0) return r;
        double all = 0, before = 0;
        for (int k = 1; k < w.size(); k++) {
            if (k == i + 1) before = all;
            all += w.get(k).distanceTo(w.get(k - 1));
        }
        Vec3 a = w.get(i), b = w.get(i + 1), way = b.subtract(a).normalize(),
                flat = b.subtract(a).multiply(1, 0, 1).normalize(), right = flat.cross(UP);
        double base = (a.y + b.y) / 2;
        Set<BlockPos> marks = marks(car);
        Set<BlockPos> use = new LinkedHashSet<>(marks);
        for (BlockEntity be : hatches(sub, shelf)) use.add(be.getBlockPos());
        for (BlockPos p : use) {
            Vec3 v = world(sub, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5);
            BlockState state = sub.getLevel().getBlockState(p);
            Vec3 f = face(state);
            if (f != null) {
                Vector3d q = sub.logicalPose().transformNormal(new Vector3d(f.x, f.y, f.z));
                f = turn(new Vec3(q.x, q.y, q.z), flat);
            }
            r.add(new Mouth(p, v, kin(state), maker(state), before + v.subtract(a).dot(way), all,
                    v.subtract(a).dot(right), v.y - base, f, marks.contains(p)));
        }
        Set<BlockPos> dull = DULL.get(car.id() + "|" + shelf.dock);
        if (dull != null && r.stream().anyMatch(m -> !dull.contains(m.pos))) {
            r.removeIf(m -> dull.contains(m.pos));
        }
        if (!r.isEmpty()) return r;
        boolean fluid = !shelf.items();
        Vec3 sum = Vec3.ZERO;
        int n = 0;
        for (BlockEntity be : SubLevelBlocks.blockEntities(sub)) {
            if (Cargo.holds(sub.getLevel(), be, fluid)) {
                BlockPos p = be.getBlockPos();
                sum = sum.add(p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5);
                n++;
            }
        }
        if (n == 0) return r;
        Vec3 v = world(sub, sum.x / n, sum.y / n, sum.z / n);
        r.add(new Mouth(null, v, Kin.STORE, "", before + v.subtract(a).dot(way), all, 0, 0, null, false));
        return r;
    }

    private static Vec3 world(SubLevel sub, double x, double y, double z) {
        Vector3d v = sub.logicalPose().transformPosition(new Vector3d(x, y, z));
        return new Vec3(v.x, v.y, v.z);
    }

    private static final Map<String, Set<BlockPos>> DULL = new HashMap<>();

    static boolean other(DispatchData data, TrainRec t, SableTrain car, ShelfRec shelf) {
        Settle settle = SETTLE.get(t.train);
        SableTrain lead = Loco.train(t.train);
        if (settle == null || settle.own == null || lead == null || shelf == null || shelf.dock == null
                || Control.map() == null || !(lead.level() instanceof ServerLevel level)) {
            return false;
        }
        String k = car.id() + "|" + shelf.dock;
        DULL.computeIfAbsent(k, q -> new HashSet<>()).add(settle.own);
        List<SableTrain> order = new ArrayList<>();
        List<Mouth> all = mouths(order, wheels(lead, order), car, shelf);
        for (TrackMap.Cluster track : Control.map().clusters) {
            if (Control.map().net.berths.get(track.idx).name().equals(t.at)) {
                Spot stop = spot(level, track, shelf);
                if (stop != null) {
                    for (Mouth mouth : all) {
                        if (mouth.pos != null && !DULL.get(k).contains(mouth.pos)
                                && fit(mouth, stop, settle.way).bad.isEmpty()) {
                            Service.LOG.info("Train {}: nothing moves through this connector, trying another one", t.name);
                            letGo(Service.server(), t);
                            SETTLE.remove(t.train);
                            return true;
                        }
                    }
                }
            }
        }
        DULL.remove(k);
        return false;
    }

    static Set<BlockPos> marks(SableTrain car) {
        DispatchData d = Service.data();
        CarRec c = d == null ? null : d.cars.get(car.id());
        var sub = c == null || c.marks.isEmpty() ? null : Loco.body(car);
        if (sub == null) return Set.of();
        Set<BlockPos> r = new LinkedHashSet<>();
        for (long m : c.marks) {
            BlockPos pos = BlockPos.of(m).offset(corner(sub));
            if (!sub.getLevel().getBlockState(pos).isAir()) r.add(pos);
        }
        return r;
    }

    static BlockPos corner(SubLevel sub) {
        ChunkPos chunk = sub.getPlot().getChunkMin();
        return new BlockPos(chunk.getMinBlockX(), 0, chunk.getMinBlockZ());
    }

    static boolean mark(DispatchData data, SableTrain car, SubLevel sub, BlockPos pos, boolean off) {
        CarRec c = Fleet.rec(data, car.id());
        long m = pos.subtract(corner(sub)).asLong();
        boolean on = !c.marks.contains(m) && !off;
        if (on) {
            c.marks.add(m);
        } else {
            c.marks.remove(m);
        }
        fresh = 0;
        data.setDirty();
        return on;
    }

    static void renew() {
        fresh = 0;
        REACH.clear();
    }

    static boolean mouths(SableTrain car, boolean fluid) {
        var sub = Loco.body(car);
        if (sub != null) {
            for (BlockEntity be : SubLevelBlocks.blockEntities(sub)) {
                if (hatch(be, fluid)) return true;
            }
        }
        return !marks(car).isEmpty();
    }

    static boolean suits(SableTrain car, ShelfRec x) {
        TrackMap map = Control.map();
        if (map == null || x.dock == null || !(car.level() instanceof ServerLevel level)) return true;
        List<SableTrain> order = new ArrayList<>();
        List<Mouth> all = mouths(order, wheels(car, order), car, x);
        if (all.isEmpty()) return false;
        boolean seen = false;
        for (TrackMap.Cluster track : map.clusters) {
            for (TrackMap.Mark mark : track.marks) {
                if (mark.name().equals(x.shelf.place)) {
                    Spot s = spot(level, track, x);
                    if (s == null) continue;
                    seen = true;
                    for (int way = -1; way < 2; way += 2) {
                        if (fit(best(all, s, way), s, way).bad.isEmpty()) return true;
                    }
                }
            }
        }
        return !seen;
    }

    private static final Map<String, Long> MISSED = new HashMap<>();
    private static final int REMEMBER = 72000;

    static boolean missed(TrainRec train, ShelfRec shelf, UUID car) {
        return shelf != null && MISSED.getOrDefault(missedKey(train, shelf, car), 0L) > Service.time();
    }

    private static String missedKey(TrainRec t, ShelfRec x, UUID car) {
        return t.train + "|" + car + "|" + x.shelf.place + "|" + x.dock;
    }

    static boolean beside(TrackMap map, ShelfRec x) {
        if (map == null || x.dock == null || map.place(x.shelf.place) == null) return true;
        String p = map.place(x.shelf.place);
        for (TrackMap.Cluster track : map.clusters) {
            if (track.place.equals(p)) {
                double q = spot(track, x);
                if (!Double.isNaN(q) && q > track.left - 1 && q < track.right + 1) return true;
            }
        }
        return false;
    }

    static boolean reaches(TrackMap map, TrainRec train, ShelfRec shelf, SableTrain car) {
        if (map == null || shelf == null || shelf.dock == null) return true;
        long now = Service.time();
        String key = missedKey(train, shelf, car.id());
        if (missed(train, shelf, car.id())) return false;

        if (now >= fresh || now < fresh - 200) {
            REACH.clear();
            fresh = now + 200;
        }
        Boolean known = REACH.get(key);
        if (known == null) REACH.put(key, known = fits(map, train, shelf, car));
        return known;
    }

    static String why(TrackMap map, TrainRec t, ShelfRec x, SableTrain car) {
        SableTrain lead = Loco.train(t.train);
        if (map == null || lead == null || x == null || x.dock == null
                || !(lead.level() instanceof ServerLevel level)) {
            return "";
        }
        List<SableTrain> order = new ArrayList<>();
        List<Mouth> all = mouths(order, wheels(lead, order), car, x);
        String r = "";
        if (!all.isEmpty()) {
            for (TrackMap.Cluster track : map.clusters) {
                for (TrackMap.Mark mark : track.marks) {
                    if (mark.name().equals(x.shelf.place)) {
                        Spot s = spot(level, track, x);
                        if (s != null) {
                            for (int way : ways(t, track)) {
                                Fit f = fit(best(all, s, way), s, way);
                                if (f.bad.isEmpty()) return "";
                                if (r.isEmpty() || f.by > 0) r = f.by > 0 ? f.bad + ":" + f.by : f.bad;
                            }
                        }
                    }
                }
            }
        }
        return r;
    }

    private static int[] ways(TrainRec train, TrackMap.Cluster track) {
        int side = side(train, track);
        return side == 0 ? new int[] {1, -1} : new int[] {side};
    }

    private static final Map<String, Boolean> REACH = new HashMap<>();
    private static long fresh;

    private static boolean fits(TrackMap map, TrainRec t, ShelfRec x, SableTrain car) {
        SableTrain lead = Loco.train(t.train);
        if (lead == null) return true;
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> w = wheels(lead, order);
        List<Mouth> all = mouths(order, w, car, x);
        if (all.isEmpty() || !(lead.level() instanceof ServerLevel level)) return true;
        boolean seen = false;
        for (TrackMap.Cluster track : map.clusters) {
            boolean here = false;
            for (TrackMap.Mark mark : track.marks) here |= mark.name().equals(x.shelf.place);
            double dock = here ? spot(track, x) : Double.NaN;
            if (Double.isNaN(dock)) continue;
            seen = true;
            Spot s = spot(level, track, x);
            for (int way : ways(t, track)) {
                Mouth mouth = best(all, s, way);
                if (s != null && !fit(mouth, s, way).bad.isEmpty()) continue;
                double off = mouth.off(way);
                if (Math.abs(track.inside(dock + off, 1, t.length) - dock - off) <= NEAR) return true;
            }
        }
        return !seen;
    }

    private static int side(TrainRec t, TrackMap.Cluster track) {
        double[] was = DispatchData.get(Loco.train(t.train).level().getServer()).times.all().get(sideKey(t, track));
        if (was == null) return 0;
        for (double v : was) {
            if (v != was[0]) return 0;
        }
        return (int) was[0];
    }

    private static String sideKey(TrainRec t, TrackMap.Cluster track) {
        return t.train + "|side|" + Control.map().net.berths.get(track.idx).name();
    }

    static void arrived(DispatchData data, TrainRec t) {
        SableTrain car = Loco.train(t.train);
        TrackMap map = Control.map();
        if (car == null || map == null) return;
        List<Vec3> w = wheels(car, new ArrayList<>());
        if (w.size() < 2) return;
        for (TrackMap.Cluster track : map.clusters) {
            if (map.net.berths.get(track.idx).name().equals(t.at)) {
                double a = project(track.seg, track.seg.len() / 2, w.get(0), track.seg.len())[0],
                        b = project(track.seg, track.seg.len() / 2, w.get(w.size() - 1), track.seg.len())[0];
                if (Math.abs(a - b) > 1) {
                    data.times.add(sideKey(t, track), a > b ? 1 : -1);
                    fresh = 0;
                }
            }
        }
    }

    static List<Vec3> wheels(SableTrain t, List<SableTrain> order) {
        Map<UUID, SableTrain> by = new HashMap<>();
        for (SableTrain c : SableScheduleRuntime.consistCars(t)) by.put(c.car().subLevelId(), c);
        List<Vec3> r = new ArrayList<>();
        for (UUID u : TrainConsist.orderedChain(t.level(), t.car().subLevelId())) {
            SableTrain c = by.get(u);
            if (c == null || c.car().carriage().leadingPos() == null || c.car().carriage().trailingPos() == null) {
                return List.of();
            }
            order.add(c);
            r.add(c.car().carriage().leadingPos());
            r.add(c.car().carriage().trailingPos());
        }

        for (int i = 0; i < r.size(); i += 2) {
            Vec3 a = r.get(i), b = r.get(i + 1);
            boolean swap = i > 0 ? b.distanceToSqr(r.get(i - 1)) < a.distanceToSqr(r.get(i - 1)) : r.size() > 2
                    && Math.min(a.distanceToSqr(r.get(2)),
                        a.distanceToSqr(r.get(3))) < Math.min(b.distanceToSqr(r.get(2)), b.distanceToSqr(r.get(3)));
            if (swap) {
                r.set(i, b);
                r.set(i + 1, a);
            }
        }
        return r;
    }

    static ShelfRec shelf(DispatchData data, TrainRec train) {
        Run r = train.run;
        return r == null || r.haul == null && r.fuel.isEmpty() || r.stop >= r.stops.size() ? null : !r.fuel.isEmpty()
                ? data.shelf(r.stops.get(r.stop), good(r), train.owner, true, null)
                : data.takes(r.stops.get(r.stop), good(r), train.owner, r.haul.from() != null && r.stop == 0
                    ? Supply.Role.SOURCE : Supply.Role.STORE);
    }

    static Set<Integer> doors(DispatchData data, TrainRec train, Run run, int n) {
        TrackMap m = Control.map();
        String at = run.stops.get(n), p = m.place(at);
        if (p == null || m.net.place(p).size() < 2 || run.home || run.sort
                || n < run.ops.size() && !run.ops.get(n).isEmpty()) {
            return null;
        }
        ShelfRec x = null;
        if (!run.fuel.isEmpty()) {
            x = data.shelf(at, run.fuel, train.owner, true, null);
        } else if (run.haul != null && !run.act) {
            x = data.takes(at, run.haul.good(), train.owner,
                    run.haul.from() != null && n == 0 ? Supply.Role.SOURCE : Supply.Role.STORE);
        } else if (n < run.acts.size() && !Build.good(run.acts.get(n)).isEmpty()) {
            x = data.takes(at, Build.good(run.acts.get(n)), train.owner,
                    run.acts.get(n).startsWith("in:") ? Supply.Role.SOURCE : Supply.Role.STORE);
        }
        if (x == null || x.dock == null) return null;
        Set<Integer> s = new HashSet<>();
        for (TrackMap.Cluster track : m.clusters) {
            if (track.place.equals(p)) {
                double q = spot(track, x);
                if (!Double.isNaN(q) && q > track.left - 1 && q < track.right + 1) s.add(track.idx);
            }
        }
        return s.isEmpty() || s.size() == m.net.place(p).size() ? null : s;
    }

    private static String good(Run run) {
        return run.fuel.isEmpty() ? run.haul.good() : run.fuel;
    }

    static void aim(DispatchData data, TrackMap map, TrainRec t, SableTrain x, Net.Leg leg, UUID mark, boolean ahead) {
        t.aim = null;
        t.aimCar = null;
        ShelfRec shelf = shelf(data, t);
        if (shelf == null || shelf.dock == null) return;
        for (TrackMap.Cluster track : map.clusters) {
            if (track.idx == leg.to()) {
                for (TrackMap.Mark m : track.marks) {
                    if (m.id().equals(mark)) {
                        double dock = spot(track, shelf);
                        List<SableTrain> order = new ArrayList<>(), cars = new ArrayList<>();
                        List<Vec3> w = wheels(x, order);
                        var nose = TrainStations.nosePoint(x);
                        if (Double.isNaN(dock) || w.isEmpty() || nose == null || nose.edge == null) return;
                        Vec3 p = nose.getPosition(x.car().carriage().graph());
                        boolean first = leads(map, t, x, leg, w, order,
                                p.distanceToSqr(w.get(0)) < p.distanceToSqr(w.get(w.size() - 1)) == ahead) != leg.pull();
                        if (t.run.fuel.isEmpty()) {
                            cars.addAll(Stock.choices(data, t, t.run, t.run.stop));
                        } else if (Stock.target(data, t, t.run) != null) {
                            cars.add(Stock.target(data, t, t.run));
                        }
                        Spot stop = x.level() instanceof ServerLevel level ? spot(level, track, shelf) : null;

                        SableTrain car = null;
                        String key = "";
                        double fix = 0, at = 0, in = 0;
                        for (SableTrain q : cars) {
                            List<Mouth> all = mouths(order, w, q, shelf);
                            int way = first ? m.sense() : -m.sense();
                            Mouth mouth = best(all, stop, way);
                            if (mouth == null) continue;
                            String k = t.train + "|dock2|" + shelf.shelf.place + "|" + good(t.run) + "|"
                                    + order.indexOf(q) + "|" + (first ? 0 : 1) + m.sense();
                            double f = data.times.get(k, 0), a = dock + m.sense() * (mouth.off(way) - f),
                                    b = track.inside(a, m.sense(), t.length);
                            if (car != null && Math.abs(b - a) >= Math.abs(in - at)) continue;
                            car = q;
                            key = k;
                            fix = f;
                            at = a;
                            in = b;
                            if (Math.abs(in - at) <= CLOSE) break;
                        }
                        if (car == null) return;
                        t.aimCar = car.id();
                        if (Math.abs(in - at) > CLOSE) {
                            Service.LOG.info("Train {}: the wagon does not reach the loading point at '{}', {} blocks of track missing",
                                    t.name, shelf.shelf.place, Math.round(Math.abs(in - at)));
                        }
                        t.aim = m.id();
                        t.aimAt = in;
                        t.aimFix = fix;
                        t.aimKey = key;
                        Service.LOG.info("Train {}: wagon {} to the loading point at '{}', past the station by {}", t.name,
                                Loco.numbers(x).getOrDefault(car.car().subLevelId(), 0), shelf.shelf.place,
                                Math.round((in - m.at(t.length)) * 10) / 10.0);
                        return;
                    }
                }
            }
        }
    }

    private static boolean leads(TrackMap map, TrainRec train, SableTrain x, Net.Leg leg, List<Vec3> w,
            List<SableTrain> order, boolean other) {
        double v = x.speed();
        int i = 2 * order.indexOf(x);
        Vec3 a = x.car().carriage().leadingPos(), b = x.car().carriage().trailingPos();
        if (Math.abs(v) > 0.01 && i >= 0 && i + 1 < w.size() && a != null && b != null) {
            return a.subtract(b).scale(v).dot(w.get(i).subtract(w.get(i + 1))) > 0;
        }
        for (TrackMap.Cluster track : map.clusters) {
            if (track.idx == leg.from() && map.net.berths.get(track.idx).name().equals(train.at)) {
                double p = along(track, w.get(0))[0], q = along(track, w.get(w.size() - 1))[0];
                if (Math.abs(p - q) > 1) return p > q == (leg.fromEnd() == 1);
            }
        }
        return other;
    }

    private static boolean miss(Settle settle, TrainRec train, ShelfRec shelf, SableTrain car, double off, long now) {
        if (Math.abs(off) > NEAR) MISSED.put(missedKey(train, shelf, car.id()), now + REMEMBER);
        return settle.done = true;
    }

    private static final double EASE = 0.0012, ROLL = 0.07, SLOW = 0.012;
    private static final int LOST = 160;
    private static final double FAR = 24;

    private static double edge(TrackMap.Cluster track, SableTrain car, double near, int sense, double length) {
        double edge = Double.NaN;
        for (Vec3 w : wheels(car, new ArrayList<>())) {
            double[] q = project(track.seg, near, w, length + 16);
            if (q[1] < 2 && (Double.isNaN(edge) || sense * (q[0] - edge) > 0)) edge = q[0];
        }
        return edge;
    }

    private static boolean free(TrackMap.Cluster track, SableTrain car, double near, double off, double length) {
        int sense = off < 0 ? 1 : -1;
        double edge = edge(track, car, near, sense, length);
        return !Double.isNaN(edge) && Math.abs(track.inside(edge - off, sense, length) - (edge - off)) < 0.5;
    }

    static void glide() {
        for (var e : SETTLE.entrySet()) {
            Settle settle = e.getValue();
            if (settle.glide == 0) continue;
            SableTrain car = Loco.train(e.getKey());

            if (car == null || Math.abs(car.speed()) > 0.02) {
                settle.glide = 0;
                continue;
            }
            double left = Math.abs(settle.glide);
            settle.pace = Math.max(SLOW,
                    Math.min(Math.min(settle.pace + EASE, left > SNAP ? 2 * ROLL : Math.max(ROLL, settle.pace - EASE)),
                        Math.sqrt(2 * EASE * left)));
            double step = Math.min(left, settle.pace);
            Loco.snap(car, Math.copySign(step, settle.glide));
            settle.glide = left - step < 1e-6 ? 0 : settle.glide - Math.copySign(step, settle.glide);
        }
    }

    static boolean settle(DispatchData data, TrackMap map, TrainRec t, long now) {
        SableTrain car = Stock.target(data, t, t.run);

        String key = System.identityHashCode(t.run) + "/" + t.done + "/" + t.run.stop + "/"
                + (car == null ? "" : car.id());
        Settle s = SETTLE.get(t.train);
        if (s == null || !s.key.equals(key)) {
            letGo(Service.server(), t);
            SETTLE.put(t.train, s = new Settle());
            s.key = key;
            s.since = now;
            arrived(data, t);
            s.fresh = true;
        }
        if (s.done) return true;

        if (s.glide != 0 || Cab.stranded(t)) {
            s.since = now;
            return false;
        }
        SableTrain x = Loco.train(t.train);
        ShelfRec shelf = shelf(data, t);
        if (x == null || map == null) return false;
        if (shelf == null || shelf.dock == null) return s.done = true;
        boolean still = Math.abs(x.speed()) < 0.001;
        if (s.moving) {
            Cab.roll(t);
            SableScheduleRuntime runtime = SableScheduleRuntime.forConsist(x);

            // Loconautics sometimes finds no path for a few blocks: do not wait, roll the train there
            boolean stuck = still && runtime != null && runtime.state == SableScheduleRuntime.State.PRE_TRANSIT
                    && now - s.since > LOST;
            if (!stuck
                    && (!still || runtime != null && runtime.state != SableScheduleRuntime.State.POST_TRANSIT
                        && now - s.since < 600)) {
                return false;
            }
            if (stuck) {
                s.push = true;
                s.lack = "";
                s.snaps = 0;
                Loco.stay(x, t.move, Control.station(t.train, t.aim));
                Service.LOG.info("Train {}: could not reach the loading point by itself, rolling it there", t.name);
            }
            s.moving = false;
            s.since = now;
        }

        if (!still || now - s.since < 20) return false;
        if (s.fresh) {
            s.fresh = false;
            Loco.reseat(x);
        }
        Vec3 dock = Vec3.atCenterOf(shelf.dock);
        TrackMap.Cluster track = null;
        for (TrackMap.Cluster q : map.clusters) {
            if (map.net.berths.get(q.idx).name().equals(t.at)) track = q;
        }
        double at = track == null ? Double.NaN : spot(track, shelf);
        if (car == null || Double.isNaN(at)) return s.done = true;
        List<SableTrain> order = new ArrayList<>();
        List<Vec3> w = wheels(x, order);
        if (w.size() < 2) return s.done = true;
        Spot stop = x.level() instanceof ServerLevel level ? spot(level, track, shelf) : null;
        int way = project(track.seg, track.seg.len() / 2, w.get(0), track.seg.len())[0] > project(track.seg,
                track.seg.len() / 2, w.get(w.size() - 1), track.seg.len())[0] ? 1 : -1;
        Mouth own = best(mouths(order, w, car, shelf), stop, way);
        Vec3 mouth = own == null ? null : own.at;
        if (mouth == null) return s.done = true;
        s.own = own.pos;
        s.way = way;
        s.hold = own.kin == Kin.DOCKING && stop != null && stop.kin == Kin.DOCKING
                ? GlobalPos.of(x.level().dimension(), own.pos) : null;
        double close = s.hold == null ? CLOSE : 0.12;
        double off = along(track, mouth)[0] - at;
        if (s.tries == 0 && t.aim != null && !t.aimKey.isEmpty()) {
            for (TrackMap.Mark mark : track.marks) {
                if (mark.id().equals(t.aim)) data.times.add(t.aimKey, t.aimFix + mark.sense() * off);
            }
        }
        t.aimKey = "";
        if (!s.cold) {
            Service.LOG.info("Train {}: {} along the track to the loading point, {} overall", t.name, Math.round(off * 100) / 100.0,
                    Math.round(mouth.distanceTo(dock) * 10) / 10.0);
        }

        // Loconautics stops a few blocks short, and differently forwards and backwards: remember how much to add
        if (!s.lack.isEmpty()) {
            data.times.add(s.lack, Math.clamp(s.asked - Math.abs(s.from - off), 0, 12));
            s.lack = "";
        }
        if (Math.abs(off) <= close) return s.done = true;
        if (Math.abs(off) <= (s.push && free(track, x, at + off, off, t.length) ? FAR : SNAP) && s.snaps < 3) {
            if (s.snaps > 0 && Math.abs(off) > Math.abs(s.was) + 0.1) s.sign = -s.sign;
            s.was = off;
            s.snaps++;
            s.since = now;
            s.glide = -off * Control.look(x) * s.sign;
            ROLLED.add(t.train);
            s.pace = 0;
            return false;
        }
        if (s.tries >= TRIES) return miss(s, t, shelf, car, off, now);

        int sense = off < 0 ? 1 : -1;
        double edge = edge(track, x, at + off, sense, t.length);
        if (Double.isNaN(edge)) return s.done = true;
        String lack = t.train + "|roll|" + sense + Control.look(x);
        double to = track.inside(edge - off + sense * data.times.get(lack, 0), sense, t.length);
        if (sense * (to - edge) < 0.5 || Control.look(x) != sense && !Loco.twoCabs(x)) {
            Service.LOG.info("Train {}: no room to move up to the loading point", t.name);
            return miss(s, t, shelf, car, off, now);
        }

        if (s.cold = !Cab.roll(t)) return false;
        for (TrackMap.Mark mark : track.marks) {
            if (mark.sense() == sense) {
                t.aim = mark.id();
                t.aimAt = to;
                t.move = UUID.randomUUID();
                s.tries++;
                s.lack = lack;
                s.from = off;
                s.asked = sense * (to - edge);
                s.moving = true;
                s.since = now;
                data.setDirty();
                Loco.creep(x, t.move, Control.station(t.train, mark.id()));
                return false;
            }
        }
        return s.done = true;
    }
}
