package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.sable.SubLevelBlocks;
import com.lycoris.loconautics.common.sable.SubLevelData;
import com.lycoris.loconautics.content.analogcontroller.AnalogControllerBlockEntity;
import com.lycoris.loconautics.content.knuckle.KnuckleBlockEntity;
import com.lycoris.loconautics.content.schedule.*;
import com.lycoris.loconautics.network.packets.schedule.ConductorHatPacket;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.TrainConsist;
import com.lycoris.loconautics.trainphysics.TrainLength;
import com.lycoris.loconautics.trainphysics.drive.SableTrainDriver;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.lycoris.loconautics.trainphysics.station.StationLanding;
import com.lycoris.loconautics.trainphysics.station.TrainStations;
import com.roma.kreiatdispatch.DispatchData.TrainRec;
import com.roma.kreiatdispatch.mixin.RuntimeAccessor;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import com.simibubi.create.content.trains.entity.TravellingPoint;
import com.simibubi.create.content.trains.graph.*;
import com.simibubi.create.content.trains.station.GlobalStation;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.*;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Vector3d;

/**
 * Everything that moves Loconautics trains goes through here.
 */
public final class Loco {
    private static final String ADV_TRAIN = "AdvTrain";
    static final String STATION = "KreiatStation";

    static SableTrain train(UUID id) {
        return SableTrainRegistry.get(id);
    }

    static ServerSubLevel body(SableTrain t) {
        return t == null || t.isGhost() ? null : SubLevelData.resolve(t.level(), t.car().subLevelId());
    }

    private static TrainRec rec(ServerSubLevel sub) {
        for (SableTrain t : SableTrainRegistry.all()) {
            if (sub.getUniqueId().equals(t.car().subLevelId())) return Service.rec(t.id());
        }
        return null;
    }

    private static Machinist crew(ServerSubLevel sub) {
        for (Machinist machinist : sub.getLevel().getEntitiesOfClass(Machinist.class, plot(sub), Machinist::isAlive)) {
            if (machinist.outfit() == Machinist.MACHINIST && machinist.getVehicle() instanceof SeatEntity) {
                return machinist;
            }
        }
        return null;
    }

    static boolean manned(ServerSubLevel sub) {
        return crew(sub) != null;
    }

    static BlockPos seat(ServerSubLevel sub) {
        Machinist machinist = crew(sub);
        if (machinist != null) return machinist.getVehicle().blockPosition();
        TrainRec rec = rec(sub);
        if (rec == null) return null;
        if (rec.seat == null) return old(sub);
        BlockPos pos = BlockPos.of(rec.seat).offset(Dock.corner(sub));
        return free(sub, pos) ? pos : null;
    }

    private static boolean free(ServerSubLevel sub, BlockPos pos) {
        if (!(sub.getLevel().getBlockState(pos).getBlock() instanceof SeatBlock)) return false;
        for (SeatEntity seatEntity : sub.getLevel().getEntitiesOfClass(SeatEntity.class, new AABB(pos))) {
            if (!seatEntity.getPassengers().isEmpty()) return false;
        }
        return true;
    }

    private static BlockPos old(ServerSubLevel sub) {
        for (AnalogControllerBlockEntity c : SubLevelBlocks.findAll(sub, AnalogControllerBlockEntity.class)) {
            if (!LocomotiveHardware.validate(sub, c).ok()) continue;
            BlockPos front = c.getBlockPos().relative(c.getBlockState().getValue(HorizontalDirectionalBlock.FACING));
            for (BlockPos pos : new BlockPos[] {front, front.below()}) {
                if (free(sub, pos)) return pos;
            }
        }
        return null;
    }

    public static AnalogControllerBlockEntity desk(ServerSubLevel sub) {
        return desk(sub, seat(sub));
    }

    private static AnalogControllerBlockEntity desk(ServerSubLevel sub, BlockPos seat) {
        AnalogControllerBlockEntity best = null;
        for (AnalogControllerBlockEntity c : SubLevelBlocks.findAll(sub, AnalogControllerBlockEntity.class)) {
            BlockPos front = c.getBlockPos().relative(c.getBlockState().getValue(HorizontalDirectionalBlock.FACING));
            if (seat != null && (seat.equals(front) || seat.equals(front.below()))) return c;
            if (LocomotiveHardware.validate(sub, c).ok()
                    && (best == null
                        || seat != null && c.getBlockPos().distSqr(seat) < best.getBlockPos().distSqr(seat))) {
                best = c;
            }
        }
        return best;
    }

    public static AnalogControllerBlockEntity driven(ServerSubLevel sub, BlockPos seat) {
        Machinist machinist = seat == null || sub == null ? null : crew(sub);
        return machinist == null || !machinist.getVehicle().blockPosition().equals(seat) ? null : desk(sub, seat);
    }

    static Vec3 driver(SableTrain car) {
        ServerSubLevel sub = body(car);
        AnalogControllerBlockEntity c = sub == null ? null : desk(sub);
        if (c == null) return null;
        BlockPos pos = c.getBlockPos();
        var v = sub.logicalPose().transformPosition(new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
        return new Vec3(v.x, v.y, v.z);
    }

    static String unfit(ServerSubLevel sub) {
        var all = SubLevelBlocks.findAll(sub, AnalogControllerBlockEntity.class);
        if (all.isEmpty()) return "no_controller";
        boolean any = false;
        for (var c : all) any |= LocomotiveHardware.validate(sub, c).ok();
        return any ? null : "bad_hardware";
    }

    static boolean ensureMachinist(SableTrain car, ServerSubLevel sub) {
        ServerLevel level = (ServerLevel) sub.getLevel();
        var b = sub.getPlot().getBoundingBox();
        AABB box = new AABB(b.minX(), b.minY(), b.minZ(), b.maxX() + 1, b.maxY() + 1, b.maxZ() + 1);

        for (SeatEntity seatEntity : level.getEntitiesOfClass(SeatEntity.class, box)) {
            for (var e : seatEntity.getPassengers()) {
                if (e instanceof Machinist && level.getEntity(e.getUUID()) == null) {
                    seatEntity.positionRider(e);
                    Service.LOG.info("Wagon {}: driver put back on the seat, {}", car.id(), e.position());
                }
            }
        }
        Machinist good = null;
        for (Machinist m : level.getEntitiesOfClass(Machinist.class, box, Machinist::isAlive)) {
            if (good == null && m.getVehicle() instanceof SeatEntity seatEntity
                    && (ScheduleConductor.drives(m, car.id())
                        || m.getPersistentData().contains(REST) && seatEntity.blockPosition().equals(seat(sub)))) {
                good = m;
            } else {
                dismiss(m);
            }
        }
        TrainRec rec = Service.rec(car.id());
        if (good != null && good.getPersistentData().contains(REST)) {
            good.getPersistentData().remove(REST);
            hire(good, car.id());
        }
        if (good != null) {
            face(sub, good);
            if (rec != null) {
                good.look(Guest.look(rec));
                good.wear(Guest.hat(rec, level));
                rec.seat = good.getVehicle().blockPosition().subtract(Dock.corner(sub)).asLong();
            }
            return true;
        }
        BlockPos pos = rec != null && !rec.crewed ? null : seat(sub);
        if (pos == null) return false;
        Machinist m = KreiatDispatch.MACHINIST.get().create(level);
        m.setPos(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        hire(m, car.id());
        if (rec != null) {
            m.look(Guest.look(rec));
            m.wear(Guest.hat(rec, level));
            rec.seat = pos.subtract(Dock.corner(sub)).asLong();
        }
        level.addFreshEntity(m);
        SeatBlock.sitDown(level, pos, m);
        face(sub, m);
        PacketDistributor.sendToPlayersTrackingEntity(m, new ConductorHatPacket(m.getId(), true));
        return true;
    }

    private static void hire(Machinist machinist, UUID train) {
        machinist.getPersistentData().putBoolean(ScheduleConductor.TRAIN_HAT, true);
        machinist.getPersistentData().putUUID(ADV_TRAIN, train);
    }

    // Sits at the controls while another locomotive leads: for Loconautics it is not the driver then.
    static final String REST = "KreiatRest";

    static void rest(SableTrain car) {
        ServerSubLevel sub = body(car);
        if (sub != null) {
            for (Machinist machinist : sub.getLevel().getEntitiesOfClass(Machinist.class, plot(sub))) {
                var data = machinist.getPersistentData();
                data.remove(ScheduleConductor.TRAIN_HAT);
                data.remove(ADV_TRAIN);
                data.putUUID(REST, car.id());
            }
        }
    }

    private static AABB plot(ServerSubLevel sub) {
        var b = sub.getPlot().getBoundingBox();
        return new AABB(b.minX(), b.minY(), b.minZ(), b.maxX() + 1, b.maxY() + 1, b.maxZ() + 1);
    }

    private static void face(ServerSubLevel sub, Machinist machinist) {
        var way = Cab.facing(sub);
        if (way == null || machinist.getYRot() == way.toYRot() && machinist.yBodyRot == way.toYRot()
                && machinist.yHeadRot == way.toYRot()) {
            return;
        }
        machinist.setYRot(way.toYRot());
        machinist.setYBodyRot(way.toYRot());
        machinist.setYHeadRot(way.toYRot());
    }

    static void label(SableTrain car, String name, Component what) {
        ServerSubLevel sub = body(car);
        if (sub == null) return;
        var b = sub.getPlot().getBoundingBox();
        BlockPos seat = seat(sub);
        int roof = 0;
        for (int i = 1; seat != null && i <= 8; i++) {
            if (!sub.getLevel().getBlockState(seat.above(i)).isAir()) roof = i;
        }
        for (Machinist machinist : sub.getLevel().getEntitiesOfClass(Machinist.class,
                new AABB(b.minX(), b.minY(), b.minZ(), b.maxX() + 1, b.maxY() + 1, b.maxZ() + 1))) {
            machinist.setCustomName(Component.literal(name + ": ").append(what));
            machinist.setCustomNameVisible(true);
            machinist.lift(Math.max(0, roof - 1));
        }
    }

    static void dismiss(Machinist machinist) {
        machinist.getPersistentData().remove(ScheduleConductor.TRAIN_HAT);
        machinist.discard();
    }

    static void dismissAll(ServerSubLevel sub) {
        var b = sub.getPlot().getBoundingBox();
        for (Machinist machinist : sub.getLevel().getEntitiesOfClass(Machinist.class,
                new AABB(b.minX(), b.minY(), b.minZ(), b.maxX() + 1, b.maxY() + 1, b.maxZ() + 1))) {
            dismiss(machinist);
        }
    }

    static boolean standsAt(SableTrain t, GlobalStation station) {
        List<Vec3> wheels = new ArrayList<>();
        for (SableTrain c : SableScheduleRuntime.consistCars(t)) {
            var r = c.car().carriage();
            if (r.leadingPos() != null) wheels.add(r.leadingPos());
            if (r.trailingPos() != null) wheels.add(r.trailingPos());
        }
        if (wheels.isEmpty()) return false;
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            TrackNode node = graph.locateNode(station.edgeLocation.getFirst()),
                    b = graph.locateNode(station.edgeLocation.getSecond());
            TrackEdge edge = node == null || b == null ? null : graph.getConnectionsFrom(node).get(b);
            if (edge == null || !node.getLocation().getDimension().equals(t.level().dimension())) continue;
            Vec3 mark = edge.getPosition(graph, station.position / edge.getLength()),
                    way = edge.getDirectionAt(station.position).normalize();
            if (!station.canApproachFrom(b)) way = way.scale(-1);
            double front = -1e9, near = 1e9;
            for (Vec3 w : wheels) {
                front = Math.max(front, w.subtract(mark).multiply(1, 0, 1).dot(way));
                near = Math.min(near, w.distanceToSqr(mark));
            }
            if (near < 9 && front > -1.5 && front < 1) return true;
        }
        return false;
    }

    static boolean foreignSchedule(SableTrain car) {
        SableScheduleRuntime runtime = SableScheduleRuntime.forConsist(car);
        if (runtime != null) {
            return runtime.schedule != null && runOf(runtime.schedule.write(car.level().registryAccess())) == null;
        }
        UUID key = SableScheduleRuntime.consistKey(car);
        return key != null && runOf(ScheduleProgressStore.get(car.level().getServer()).getSchedule(key)) == null;
    }

    static UUID runOf(CompoundTag schedule) {
        if (schedule == null) return null;
        for (Tag tag : schedule.getList("Entries", Tag.TAG_COMPOUND)) {
            for (Tag col : ((CompoundTag) tag).getList("Conditions", Tag.TAG_LIST)) {
                for (Tag c : (ListTag) col) {
                    if (c instanceof CompoundTag x && x.getString("Id").equals(PermitCondition.ID.toString())
                            && x.getCompound("Data").hasUUID("Run")) {
                        return x.getCompound("Data").getUUID("Run");
                    }
                }
            }
        }
        return null;
    }

    static UUID currentRun(SableTrain car) {
        SableScheduleRuntime runtime = SableScheduleRuntime.forConsist(car);
        if (runtime != null && runtime.schedule != null) {
            return runOf(runtime.schedule.write(car.level().registryAccess()));
        }
        UUID key = SableScheduleRuntime.consistKey(car);
        return key == null ? null : runOf(ScheduleProgressStore.get(car.level().getServer()).getSchedule(key));
    }

    private static Schedule schedule(SableTrain car, UUID move, GlobalStation station) {
        CompoundTag to = new CompoundTag();
        to.putString("Text", station.name);
        to.putUUID(STATION, station.id);
        CompoundTag instruction = new CompoundTag();
        instruction.putString("Id", "create:destination");
        instruction.put("Data", to);
        CompoundTag wait = new CompoundTag();
        wait.putString("Id", PermitCondition.ID.toString());
        wait.put("Data", PermitCondition.data(move));
        ListTag column = new ListTag(), columns = new ListTag(), entries = new ListTag();
        column.add(wait);
        columns.add(column);
        CompoundTag entry = new CompoundTag(), tag = new CompoundTag();
        entry.put("Instruction", instruction);
        entry.put("Conditions", columns);
        entries.add(entry);
        tag.put("Entries", entries);
        tag.putBoolean("Cyclic", false);
        Schedule s = Schedule.fromTag(car.level().registryAccess(), tag);
        if (s.entries.size() != 1) throw new IllegalStateException("Loconautics did not accept the trip");
        return s;
    }

    static void extend(SableTrain car, SableScheduleRuntime runtime, UUID move, GlobalStation station) {
        Schedule s = schedule(car, move, station);
        runtime.schedule = s;
        runtime.currentEntry = 0;
        runtime.state = SableScheduleRuntime.State.PRE_TRANSIT;
        ((RuntimeAccessor) (Object) runtime).kreiat$quiet(true);
        UUID key = SableScheduleRuntime.consistKey(car);
        ScheduleProgressStore store = ScheduleProgressStore.get(car.level().getServer());
        store.putSchedule(key, s.write(car.level().registryAccess()));
        store.putProgress(key, runtime.saveProgress());
    }

    static void issue(SableTrain car, UUID move, GlobalStation station) {
        issue(car, move, station, standsAt(car, station));
    }

    static void snap(SableTrain car, double by) {
        StationLanding.snapConsist(car, by, 0);
        reseat(car);
    }

    /**
     * For a wagon with two bogies Loconautics tracks the position of the bogies (the body follows it) and the
     * position of the wagon itself (the path search uses it) separately. When the train is pushed back, the second
     * one stays behind and the train "stands" somewhere else than where it is seen.
     */
    static int reseat(SableTrain t) {
        int n = 0;
        for (SableTrain c : SableScheduleRuntime.consistCars(t)) {
            var chain = c.car().chain();
            if (chain.size() < 2) continue;
            var own = c.car().carriage();
            var a = chain.get(0).rail();
            var b = chain.get(chain.size() - 1).rail();
            TrackGraph g = a.graph();
            TravellingPoint from = a.seedPoint();
            if (g == null || g != b.graph() || from == null || from.edge == null || b.leading() == null
                    || b.leading().edge == null) {
                continue;
            }
            var pa = a.center();
            var pb = b.center();
            var at = own.center();
            if (pa == null || pb == null || at == null) continue;
            Vec3 one = new Vec3(pa.x, pa.y, pa.z), two = new Vec3(pb.x, pb.y, pb.z), mid = one.add(two).scale(0.5);
            double half = one.distanceTo(two) / 2;
            if (half < 0.5
                    || Math.abs(new Vec3(at.x, at.y, at.z).subtract(mid).dot(two.subtract(one).normalize())) < 0.25
                        && own.graph() == g) {
                continue;
            }
            TravellingPoint best = null;
            double near = 3;
            for (int sign = 1; sign >= -1; sign -= 2) {
                TravellingPoint p = new TravellingPoint(from.node1, from.node2, from.edge, from.position,
                        from.upsideDown);
                p.travel(g, sign * half, p.follow(b.leading()), p.ignoreEdgePoints(), p.ignoreTurns(),
                        p.ignorePortals());
                Vec3 w = p.edge == null ? null : p.getPosition(g);
                double d = w == null ? 99 : Math.hypot(w.x - mid.x, w.z - mid.z);
                if (d < near) {
                    near = d;
                    best = p;
                }
            }
            if (best == null) continue;
            Vec3 look = own.forward();
            own.recenterOn(best, g);
            if (look != null && own.forward() != null && look.dot(own.forward()) < 0) {
                best.reverse(g);
                own.recenterOn(best, g);
            }
            n++;
        }
        return n;
    }

    static void creep(SableTrain car, UUID move, GlobalStation station) {
        issue(car, move, station, false);
    }

    static void stay(SableTrain car, UUID move, GlobalStation station) {
        if (station != null) issue(car, move, station, true);
    }

    private static void issue(SableTrain car, UUID move, GlobalStation station, boolean there) {
        if (Math.abs(car.speed()) < 0.001) reseat(car);
        TrainRec rec = Service.rec(car.id());
        if (rec != null) Dock.issued(rec.train);
        var access = car.level().registryAccess();
        Schedule schedule = schedule(car, move, station);
        ScheduleProgressStore store = ScheduleProgressStore.get(car.level().getServer());

        CompoundTag old = null;
        UUID key = SableScheduleRuntime.consistKey(car);
        if (key != null) {
            SableScheduleRuntime was = SableScheduleRuntime.get(key);
            old = was != null ? was.saveProgress() : store.getProgress(key);
            SableScheduleRuntime.clear(key);
            store.remove(key);
        }
        CompoundTag progress = new CompoundTag();
        progress.putInt("Index", 0);

        // Loconautics cannot "arrive" where the train already stands: start right from the stop
        progress.putString("Phase", there ? "POST_TRANSIT" : "PRE_TRANSIT");
        progress.putBoolean("Running", true);
        progress.putBoolean("Completed", false);
        progress.putInt("Limit", -1);
        if (old != null) {
            progress.putInt("LeverSign", old.getInt("LeverSign"));
            if (old.contains("Former")) progress.put("Former", old.get("Former").copy());
        }
        store.putSchedule(car.id(), schedule.write(access));
        store.putProgress(car.id(), progress);
        SableScheduleRuntime runtime = SableScheduleRuntime.assign(car.id(), schedule);
        runtime.restoreProgress(progress);
    }

    static boolean partial(SableTrain car) {
        var all = SubLevelContainer.getContainer(car.level());
        for (SableTrain c : SableScheduleRuntime.consistCars(car)) {
            var sub = body(c);
            if (sub == null) return true;
            for (var e : SubLevelBlocks.blockEntities(sub)) {
                if (e instanceof KnuckleBlockEntity k && k.isConnected() && k.getPartnerSubLevelId() != null
                        && all.getSubLevel(k.getPartnerSubLevelId()) == null) {
                    return true;
                }
            }
        }
        return false;
    }

    static int apart(SableTrain car) {
        Set<UUID> mine = new HashSet<>();
        List<SableTrain> cars = SableScheduleRuntime.consistCars(car);
        for (SableTrain c : cars) mine.add(c.id());
        for (SableTrain x : SableTrainRegistry.all()) {
            if (mine.contains(x.id()) || x.level() != car.level()) continue;
            for (SableTrain c : cars) {
                List<Vec3> e = ends(c);
                if (e.isEmpty()) continue;

                Vec3 axis = e.get(1).subtract(e.get(0)).normalize();
                for (Vec3 a : e) {
                    for (Vec3 b : ends(x)) {
                        if (a.distanceToSqr(b) < 14 * 14 && b.subtract(a).cross(axis).length() < 2.5) {
                            return SableScheduleRuntime.consistCars(x).size();
                        }
                    }
                }
            }
        }
        return 0;
    }

    private static List<Vec3> ends(SableTrain c) {
        Vec3 a = c.car().carriage().leadingPos(), b = c.car().carriage().trailingPos();
        return a == null || b == null ? List.of() : List.of(a, b);
    }

    static boolean twoCabs(SableTrain car) {
        var r = ScheduleReadiness.reach(SableTrainDriver.axleSub(car), car.id(), SableTrainDriver.axleFacing(car));
        return r.forward() && r.backward();
    }

    static Map<UUID, Integer> numbers(SableTrain lead) {
        if (lead == null) return Map.of();
        UUID me = lead.car().subLevelId();
        List<UUID> row = TrainConsist.orderedChain(lead.level(), me);
        int at = row.indexOf(me);
        List<UUID> r = new ArrayList<>(List.of(me));

        // Loconautics may list wagons from either end; with the locomotive in the middle, first the wagons on one
        // side, then on the other
        boolean ahead = at > 0 && at < row.size() - 1 && Flip.pulls(SableTrainRegistry.bySubLevel(row.get(at - 1)))
                && !Flip.pulls(SableTrainRegistry.bySubLevel(row.get(at + 1)));
        if (ahead) {
            for (int i = at - 1; i >= 0; i--) r.add(row.get(i));
        }
        for (int i = at + 1; at >= 0 && i < row.size(); i++) r.add(row.get(i));
        if (!ahead) {
            for (int i = at - 1; i >= 0; i--) r.add(row.get(i));
        }

        List<UUID> guests = new ArrayList<>();
        for (UUID u : r) {
            SableTrain c = SableTrainRegistry.bySubLevel(u);
            if (c != null && Rescue.helper(c.id())) guests.add(u);
        }
        r.removeAll(guests);
        r.addAll(guests);
        Map<UUID, Integer> n = new HashMap<>();
        for (UUID u : r) n.putIfAbsent(u, n.size() + 1);
        return n;
    }

    static double length(SableTrain t) {
        return TrainLength.consistLength(t.level(), t.car().subLevelId());
    }

    static SchedulePath route(SableScheduleRuntime runtime, UUID station) {
        SableTrain t = runtime.train();
        Set<Long> allowed = Control.allowed(t.id(), station);
        TravellingPoint nose = TrainStations.nosePoint(t);
        TrackGraph g = t.car().carriage().graph();
        GlobalStation st = g == null ? null : Control.station(t.id(), station);
        if (allowed != null && st != null && nose != null && nose.edge != null) {
            TrackGraphLocation loc = SchedulePlanner.locationOf(g, st);
            int way = Control.heading(t.id(), station, nose);
            if (RouteDistance.onTargetEdge(nose, loc)) {
                SchedulePath schedulePath = SchedulePlanner.planTo(g, nose, loc, st, true);

                if (schedulePath != null && schedulePath.hop() == null && schedulePath.route() != null
                        && schedulePath.route().isEmpty()
                        && (way == 0 || schedulePath.direction() == way || !Control.around(t.id()))) {
                    Control.blind(t.id(), false);
                    runtime.clearStatus();
                    return schedulePath;
                }
            }
            Object[] r = TrackMap.route(g, nose, st, allowed, way);
            Control.blind(t.id(), r == null);
            if (r != null) {
                Control.heads(t.id(), (int) r[0]);
                Points.way(t, station, (List<Couple<TrackNode>>) r[2]);
                runtime.clearStatus();
                return new SchedulePath(loc, (int) r[0], (List<Couple<TrackNode>>) r[1], st);
            }
        }
        runtime.startCooldown();
        return null;
    }

    static void horn(SableTrain t, boolean big) {
        var p = t.car().carriage().center();
        if (p != null) {
            (big ? AllSoundEvents.WHISTLE_TRAIN_LOW : AllSoundEvents.WHISTLE_TRAIN).playOnServer(t.level(),
                    BlockPos.containing(p.x, p.y, p.z), 2, 1);
        }
    }

    static void clear(SableTrain car) {
        UUID key = SableScheduleRuntime.consistKey(car);
        if (key == null) return;
        clear(car, key);
    }

    static void clear(SableTrain car, UUID key) {
        SableScheduleRuntime.clear(key);
        ScheduleProgressStore.get(car.level().getServer()).remove(key);
    }
}
