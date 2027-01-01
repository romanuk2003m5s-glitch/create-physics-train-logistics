package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.DispatchData.*;
import com.roma.kreiatdispatch.Settings.Key;
import com.simibubi.create.content.trains.track.ITrackBlock;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import it.unimi.dsi.fastutil.booleans.BooleanArrayList;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.longs.*;
import java.util.*;
import kreiat.dispatch.core.Journal;
import kreiat.dispatch.core.Net;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * Ordinary blocks on the rails or right next to them: endermen, cave-ins.
 */
final class Litter {
    private static final int ROUND = 200;
    private static final long BUILD = 1_500_000;
    private static final double SHORT = 5, REACH = 0.9, BRAKE = 1.5, CREEP = 0.8;
    private static final int REFUSE = 2400, AGAIN = 1200;
    static int WAIT = 3600;

    private record Thing(BlockPos pos, ServerLevel level, BlockState state, List<TrackMap.Spot> spots, String place,
            int since) {

        boolean fresh() {
            return Service.now - since < WAIT;
        }
    }

    private static final class Zone {
        final ServerLevel level;
        final LongArrayList pos = new LongArrayList();
        final FloatArrayList rail = new FloatArrayList();
        final BooleanArrayList side = new BooleanArrayList();
        final Long2IntOpenHashMap index = new Long2IntOpenHashMap();
        final LongOpenHashSet here = new LongOpenHashSet(), away = new LongOpenHashSet();
        int at;

        Zone(ServerLevel l) {
            level = l;
            index.defaultReturnValue(-1);
        }

        void add(BlockPos p, double y, boolean aside) {
            int i = index.putIfAbsent(p.asLong(), pos.size());
            if (i < 0) {
                pos.add(p.asLong());
                rail.add((float) y);
                side.add(aside);
            } else if (!aside && side.getBoolean(i)) {
                side.set(i, false);
                rail.set(i, (float) y);
            }
        }
    }

    private record Part(TrackMap.Seg seg, double from) {}

    private static final Map<BlockPos, Thing> FOUND = new LinkedHashMap<>();
    private static final Map<String, Zone> ZONES = new HashMap<>();
    private static final Deque<Part> TODO = new ArrayDeque<>();
    private static final Map<String, Long> TOLD = new HashMap<>();
    private static final Set<BlockPos> HEARD = new HashSet<>();
    private static TrackMap map;
    private static int half = 1;

    private static boolean wider(DispatchData data) {
        if (half == 2) return false;
        for (TrainRec t : data.trains.values()) {
            SableTrain car = Loco.train(t.train);
            if (car != null) {
                for (SableTrain c : SableScheduleRuntime.consistCars(car)) {
                    var s = Loco.body(c);
                    if (s == null) continue;
                    var b = s.getPlot().getBoundingBox();
                    if (Math.min(b.maxX() - b.minX(), b.maxZ() - b.minZ()) >= 4) {
                        half = 2;
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static String seen(String w) {
        return half == 1 ? w : w + "#" + half;
    }

    static void drop(UUID t) {
        NEAR.remove(t);
        WORK.remove(t);
    }

    static void forget() {
        FOUND.clear();
        ZONES.clear();
        TODO.clear();
        TOLD.clear();
        HEARD.clear();
        LIVE.clear();
        NEAR.clear();
        WORK.clear();
        REFUSED.clear();
        dirty = young = Set.of();
        map = null;
        half = 1;
    }

    static void tick(MinecraftServer server, DispatchData data) {
        TrackMap m = Control.map();
        if (m == null || Service.starting()) return;
        if (server.getTickCount() % 100 == 3 && wider(data) || m != map) {
            map = m;
            ZONES.clear();
            TODO.clear();
            for (TrackMap.Seg seg : m.segs()) {
                for (double x = 0; x <= seg.len(); x += 64) TODO.add(new Part(seg, x));
            }

            for (Thing thing : List.copyOf(FOUND.values())) {
                FOUND.remove(thing.pos);
                keep(thing.level, thing.pos, thing.state, thing.since);
            }
        }
        for (long t0 = System.nanoTime(); !TODO.isEmpty() && System.nanoTime() - t0 < BUILD;) {
            build(server, TODO.poll());
        }
        if (TODO.isEmpty()) {
            for (Zone z : ZONES.values()) scan(data, z);
        }
        int now = server.getTickCount();
        if (now % 5 == 0) {
            FOUND.values().removeIf(t -> {
                Zone z = zone(t.level);
                int i = z == null ? -1 : z.index.get(t.pos.asLong());
                if (!t.level.isLoaded(t.pos)
                        || (i < 0 ? !TODO.isEmpty() || lies(t.level, t.pos, t.pos.getY() - 1)
                            : lies(t.level, t.pos, z.rail.getFloat(i)))) {
                    return false;
                }
                Service.LOG.info("Tracks: block at {} removed", t.pos.toShortString());
                return true;
            });
        }
        if (now % 20 == 7) {
            HEARD.retainAll(FOUND.keySet());
            FOUND.values().forEach(Litter::tell);
        }
        if (now % 40 == 17) send(data, Service.time());
    }

    private static String name(ServerLevel level) {
        return level.dimension().location().toString();
    }

    private static LongSet all(Map<String, LongOpenHashSet> m, String w) {
        LongSet ids = m.get(w);
        return ids == null ? LongSets.EMPTY_SET : ids;
    }

    private static Zone zone(ServerLevel level) {
        return ZONES.get(name(level));
    }

    private static void build(MinecraftServer server, Part part) {
        TrackMap.Seg g = part.seg;
        ServerLevel level = server.getLevel(g.nodes.get(0).getLocation().getDimension());
        if (level == null) return;
        Zone zone = ZONES.computeIfAbsent(name(level), k -> new Zone(level));
        for (double x = part.from; x < Math.min(part.from + 64, g.len() + .01); x += .5) {
            cells(g, Math.min(x, g.len()), zone::add);
        }
    }

    private interface Cell {

        void add(BlockPos pos, double rail, boolean aside);
    }

    private static void cells(TrackMap.Seg seg, double x, Cell cell) {
        Vec3 p = seg.pos(x), a = seg.pos(Math.max(0, x - .5)), b = seg.pos(Math.min(seg.len(), x + .5));
        double dx = b.x - a.x, dz = b.z - a.z, n = Math.hypot(dx, dz);
        if (n < 1e-6) return;
        dx /= n;
        dz /= n;
        for (int k = -half; k <= half; k++) {
            for (int h = Math.abs(k) > 1 ? 1 : 0; h < 3; h++) {
                cell.add(new BlockPos((int) Math.floor(p.x - dz * k), (int) Math.floor(p.y + .01) + h,
                        (int) Math.floor(p.z + dx * k)), p.y, k != 0);
            }
        }
    }

    private static boolean lies(BlockGetter level, BlockPos pos, double rail) {
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || state.hasBlockEntity() || state.getBlock() instanceof ITrackBlock) {
            return false;
        }
        var v = state.getCollisionShape(level, pos);
        return !v.isEmpty() && pos.getY() + v.max(Direction.Axis.Y) > rail + .45;
    }

    private static void scan(DispatchData data, Zone zone) {
        int n = zone.pos.size() / ROUND + 20;
        String w = name(zone.level);
        LongSet seen = data.seen.computeIfAbsent(seen(w), k -> new LongOpenHashSet()),
                fine = data.fine.computeIfAbsent(w, k -> new LongOpenHashSet());
        LevelChunk chunk = null;
        long last = Long.MIN_VALUE;
        for (BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(); n-- > 0 && !zone.pos.isEmpty(); zone.at++) {
            if (zone.at >= zone.pos.size()) {
                zone.at = 0;

                zone.here.removeAll(zone.away);
                if (seen.addAll(zone.here)) data.setDirty();
                zone.here.clear();
                zone.away.clear();
                return;
            }
            p.set(zone.pos.getLong(zone.at));
            long k = ChunkPos.asLong(p.getX() >> 4, p.getZ() >> 4);
            if (k != last) {
                last = k;
                chunk = zone.level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                (chunk == null ? zone.away : zone.here).add(k);
            }
            if (chunk == null) continue;
            boolean lies = lies(chunk, p, zone.rail.getFloat(zone.at));
            if (!lies) {
                if (!fine.isEmpty() && fine.remove(p.asLong())) data.setDirty();
                continue;
            }
            if (FOUND.containsKey(p) || fine.contains(p.asLong())) continue;
            if (zone.side.getBoolean(zone.at) && !seen.contains(k)) {
                fine.add(p.asLong());
                data.setDirty();
                continue;
            }
            keep(zone.level, p.immutable(), chunk.getBlockState(p), Service.now);
        }
    }

    private static void look(DispatchData data, ServerLevel level, List<Vec3> path) {
        Zone z = zone(level);
        if (z == null) return;
        String w = name(level);
        LongSet seen = all(data.seen, seen(w)), fine = all(data.fine, w);
        for (Vec3 v : path) {
            for (BlockPos pos : BlockPos.betweenClosed((int) Math.floor(v.x) - half, (int) Math.floor(v.y + .01),
                    (int) Math.floor(v.z) - half, (int) Math.floor(v.x) + half, (int) Math.floor(v.y + .01) + 2,
                    (int) Math.floor(v.z) + half)) {
                int i = z.index.get(pos.asLong());
                if (i < 0 || FOUND.containsKey(pos) || !level.isLoaded(pos) || !lies(level, pos, z.rail.getFloat(i))
                        || fine.contains(pos.asLong())) {
                    continue;
                }
                if (z.side.getBoolean(i) && !seen.contains(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4))) {
                    continue;
                }
                keep(level, pos.immutable(), level.getBlockState(pos), Service.now);
            }
        }
    }

    private static void keep(ServerLevel level, BlockPos p, BlockState state, int since) {
        List<TrackMap.Spot> spots = new ArrayList<>();
        for (TrackMap.Seg g : map.segs()) {
            if (g.nodes.get(0).getLocation().getDimension() == level.dimension()) {
                double best = 9, at = -1;
                for (double x = 0; x <= g.len(); x += 2) {
                    Vec3 v = g.pos(x);
                    double q = Math.hypot(v.x - p.getX() - .5, v.z - p.getZ() - .5);
                    if (q < best && Math.abs(v.y - p.getY()) < 4) {
                        best = q;
                        at = x;
                    }
                }
                if (at < 0) continue;
                boolean[] on = {false};
                double near = 9, where = at;
                for (double x = Math.max(0, at - 3); x <= Math.min(g.len(), at + 3); x += .5) {
                    cells(g, x, (b, y, k) -> on[0] |= b.equals(p));
                    Vec3 v = g.pos(x);
                    double q = Math.hypot(v.x - p.getX() - .5, v.z - p.getZ() - .5);
                    if (q < near) {
                        near = q;
                        where = x;
                    }
                }
                if (on[0]) spots.add(new TrackMap.Spot(g, where, 1));
            }
        }
        if (spots.isEmpty()) return;
        String place = "";
        double near = Double.POSITIVE_INFINITY;
        for (TrackMap.Cluster track : map.clusters) {
            for (TrackMap.Mark mark : track.marks) {
                if (mark.station() != null) {
                    Vec3 v = track.seg.pos(mark.at());
                    double q = Math.hypot(v.x - p.getX(), v.z - p.getZ());
                    if (q < near) {
                        near = q;
                        place = mark.name();
                    }
                }
            }
        }
        FOUND.put(p, new Thing(p, level, state, spots, place, since));
        Service.LOG.info("Tracks: block {} at {}, near '{}'", state.getBlock().getName().getString(), p.toShortString(),
                place);
    }

    private static void tell(Thing thing) {
        if (!Settings.on(Key.CHAT) || thing.fresh() || !HEARD.add(thing.pos)
                || TOLD.getOrDefault(thing.place, -9999999L) + AGAIN > Service.time()) {
            return;
        }
        TOLD.put(thing.place, Service.time());
        Component say = Component.translatable("kreiat_dispatch.litter.found", thing.state.getBlock().getName(),
                thing.place).withStyle(ChatFormatting.RED);
        Set<UUID> to = new HashSet<>();
        for (TrainRec train : Service.data().trains.values()) {
            if (train.dimension.equals(name(thing.level))) to.add(train.owner);
        }
        for (ServerPlayer player : thing.level.getServer().getPlayerList().getPlayers()) {
            if (to.contains(player.getUUID())) player.sendSystemMessage(say);
        }
    }

    static void ignore(ServerPlayer player, BlockPos pos) {
        DispatchData d = Service.data();
        Thing thing = FOUND.get(pos);
        if (thing == null || !player.hasPermissions(2)
                && d.trains.values().stream().noneMatch(x -> x.owner.equals(player.getUUID()))) {
            return;
        }
        FOUND.remove(pos);
        d.fine.computeIfAbsent(name(thing.level), k -> new LongOpenHashSet()).add(pos.asLong());
        d.setDirty();
    }

    static List<Chart.Body> marks(String world) {
        List<Chart.Body> r = new ArrayList<>();
        for (Thing thing : FOUND.values()) {
            if (name(thing.level).equals(world)) {
                r.add(new Chart.Body(new UUID(3, thing.pos.asLong()), 3, thing.state.getBlock().getDescriptionId(), 0,
                        new int[] {2 * thing.pos.getX() + 1, 2 * thing.pos.getZ() + 1},
                        new int[] {thing.pos.getY(), 0}));
            }
        }
        return r;
    }

    static void on(TrackMap m, Set<Integer> r) {
        if (m == map) {
            for (Thing thing : FOUND.values()) {
                for (TrackMap.Spot spot : thing.spots) m.items(r, spot, false);
            }
        }
    }

    static boolean ahead(TrackMap m, TrackMap.Spot from, double limit) {
        return m == map && !FOUND.isEmpty() && ahead(m, from, limit, 0);
    }

    private static boolean ahead(TrackMap map, TrackMap.Spot spot, double limit, int deep) {
        for (Thing thing : FOUND.values()) {
            for (TrackMap.Spot s : thing.spots) {
                double d = (s.at() - spot.at()) * spot.sense();
                if (s.seg() == spot.seg() && d >= 0 && d <= limit) return true;
            }
        }
        double left = limit - (spot.sense() > 0 ? spot.seg().len() - spot.at() : spot.at());
        if (left > 0 && deep < 12) {
            for (TrackMap.Spot n : map.next(spot)) {
                if (ahead(map, n, left, deep + 1)) return true;
            }
        }
        return false;
    }

    private static Set<Integer> dirty = Set.of(), young = Set.of();

    static void mark(DispatchData data) {
        Journal j = Control.journal();
        TrackMap m = Control.map();
        if (j == null || m == null) return;
        if (m == map) {
            dirty = legs(data, m, false);
            young = legs(data, m, true);
        } else if (!FOUND.isEmpty()) return;
        j.litter(dirty);
        for (TrainRec t : data.trains.values()) {
            if (Control.placed(t.train)) {
                j.sweeps(t.train.toString(), dirty.isEmpty() ? Set.of() : able(m, t).keySet());
            }
        }
    }

    private static Set<Integer> legs(DispatchData data, TrackMap map, boolean fresh) {
        Set<Integer> r = new TreeSet<>();
        for (Thing thing : FOUND.values()) {
            if (!fresh || thing.fresh()) {
                for (TrackMap.Spot spot : thing.spots) {
                    Set<Integer> on = new HashSet<>();
                    map.items(on, spot, false);
                    for (int i : on) {
                        for (Net.Leg leg : map.net.legs) {
                            boolean hit = i < TrackMap.RES
                                    && (leg.to() == i || leg.from() == i && leg.fromEnd() == side(data, map, spot, i));
                            for (Net.Use use : leg.uses()) {
                                hit |= use.berth() ? use.res() == i : use.res() == i - TrackMap.RES;
                            }
                            if (hit) r.add(leg.idx());
                        }
                    }
                }
            }
        }
        return r;
    }

    private static int side(DispatchData data, TrackMap map, TrackMap.Spot spot, int berth) {
        TrackMap.Cluster track = map.clusters.stream().filter(x -> x.idx == berth).findFirst().orElse(null);
        if (track == null) return 0;
        for (TrainRec t : data.trains.values()) {
            if (t.legs.isEmpty() && t.at.equals(map.net.berths.get(berth).name())) {
                SableTrain car = Loco.train(t.train);
                double sum = 0;
                List<Vec3> v = car == null ? List.of() : Dock.wheels(car, new ArrayList<>());
                for (Vec3 p : v) sum += Dock.along(track, p)[0];
                if (!v.isEmpty()) return spot.at() > sum / v.size() ? 1 : 0;
            }
        }
        return spot.at() > stand(track) ? 1 : 0;
    }

    private static double stand(TrackMap.Cluster track) {
        for (TrackMap.Mark mark : track.marks) {
            if (mark.station() != null) return mark.at();
        }
        return (track.left + track.right) / 2;
    }

    private static boolean through(DispatchData data, TrackMap map, Net.Leg leg) {
        for (Thing thing : FOUND.values()) {
            for (TrackMap.Spot spot : thing.spots) {
                Set<Integer> on = new HashSet<>();
                map.items(on, spot, false);
                for (int i : on) {
                    if (i < TrackMap.RES && leg.from() == i && leg.fromEnd() == side(data, map, spot, i)) {
                        return true;
                    }
                    if (i < TrackMap.RES && leg.to() == i) {
                        for (TrackMap.Cluster track : map.clusters) {
                            if (track.idx == i && (spot.at() > stand(track) ? 1 : 0) == leg.toEnd()) {
                                return true;
                            }
                        }
                    }
                    for (Net.Use use : leg.uses()) {
                        if (use.berth() ? use.res() == i && i != leg.to() && i != leg.from()
                                : use.res() == i - TrackMap.RES) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static final Map<PloughEntity, Integer> LIVE = new WeakHashMap<>();

    static void alive(PloughEntity plough) {
        LIVE.put(plough, Service.now);
    }

    record Nose(PloughEntity plough, Vec3 at, Vec3 way) {}

    static Nose nose(PloughEntity plough) {
        BlockPos pos = plough.getBlockPos();
        Direction side = plough.getBlockState().getValue(Plough.HORIZONTAL_FACING);
        Vector3d a = new Vector3d(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5),
                w = new Vector3d(side.getStepX(), 0, side.getStepZ());
        if (Sable.HELPER.getContaining(plough.getLevel(), pos) instanceof ServerSubLevel sub) {
            sub.logicalPose().transformPosition(a);
            sub.logicalPose().orientation().transform(w);
        }
        double n = Math.hypot(w.x, w.z);
        return n < 1e-3 ? null : new Nose(plough, new Vec3(a.x, a.y, a.z), new Vec3(w.x / n, 0, w.z / n));
    }

    private static List<Nose> noses(TrainRec train) {
        List<Nose> r = new ArrayList<>();
        LIVE.entrySet().removeIf(e -> e.getKey().isRemoved() || Service.now - e.getValue() > 40);
        for (PloughEntity plough : LIVE.keySet()) {
            var s = Sable.HELPER.getContaining(plough.getLevel(), plough.getBlockPos());
            SableTrain car = s == null ? null : SableTrainRegistry.bySubLevel(s.getUniqueId());
            if (car == null || Service.rec(car.id()) != train) continue;
            Nose n = nose(plough);
            if (n != null) r.add(n);
        }
        return r;
    }

    private static Map<Integer, Integer> able(TrackMap map, TrainRec t) {
        Map<Integer, Integer> r = new TreeMap<>();
        for (Nose nose : noses(t)) {
            int b, end;
            if (t.legs.isEmpty()) {
                TrackMap.Cluster track = Control.cluster(t.at);
                if (track == null) continue;
                b = track.idx;
                end = Dock.along(track, nose.at.add(nose.way.scale(3)))[0] > Dock.along(track, nose.at)[0] ? 1 : 0;
            } else {
                Net.Leg l = Control.leg(t);
                Vector3d way = Alarm.way(t.train);
                if (l == null || way == null) continue;
                b = l.to();
                end = way.x * nose.way.x + way.z * nose.way.z > 0 ? 1 - l.toEnd() : l.toEnd();
            }

            Map<Integer, Integer> far = new HashMap<>(Map.of(b * 2 + end, 0));
            Deque<Integer> next = new ArrayDeque<>(far.keySet());
            while (!next.isEmpty()) {
                int q = next.poll();
                for (Net.Leg l : map.net.legs) {
                    if (!l.pull() && l.from() == q >> 1 && map.net.berths.get(l.to()).length() >= t.length) {
                        boolean lead = l.fromEnd() == (q & 1);
                        if (dirty.contains(l.idx()) && !lead || young.contains(l.idx())) continue;
                        if (far.putIfAbsent(l.to() * 2 + (lead ? 1 - l.toEnd() : l.toEnd()), far.get(q) + 1) == null) {
                            next.add(l.to() * 2 + (lead ? 1 - l.toEnd() : l.toEnd()));
                        }
                    }
                }
            }
            for (int i : dirty) {
                if (!young.contains(i)) {
                    Net.Leg l = map.net.legs.get(i);
                    if (l.pull()) continue;
                    Integer a = far.get(l.from() * 2 + l.fromEnd()), z = far.get(l.from() * 2 + 1 - l.fromEnd());
                    if (a != null && (z == null || a <= z)) r.merge(i, a, Math::min);
                }
            }
        }
        return r;
    }

    private record Job(String leg, String origin, String place) {}

    private static final Map<UUID, Job> WORK = new HashMap<>();
    private static final Map<String, Long> REFUSED = new HashMap<>();
    private static final Set<String> still = new HashSet<>();

    private static String key(TrackMap map, Net.Leg leg) {
        return map.net.berths.get(leg.from()).name() + ">" + map.net.berths.get(leg.to()).name();
    }

    private static void send(DispatchData data, long now) {
        TrackMap m = Control.map();
        Journal j = Control.journal();
        if (j == null || m != map) return;
        still.clear();
        for (int i : dirty) still.add(key(m, m.net.legs.get(i)));
        for (var it = WORK.entrySet().iterator(); it.hasNext();) {
            var e = it.next();
            TrainRec t = data.trains.get(e.getKey());
            Job job = e.getValue();
            if (t != null && t.run != null && t.run.clean.equals(job.leg)) {
                if (still.contains(job.leg) || !t.legs.isEmpty()) continue;
                t.run = null;
                Control.rebuild();
            }
            it.remove();
            if (still.contains(job.leg)) {
                REFUSED.put(e.getKey() + job.leg, now + REFUSE);
            } else if (t != null && t.run == null) Rescue.leave(data, t, job.origin);
        }
        if (dirty.isEmpty() || !Settings.on(Key.CLEANERS)) return;
        TrainRec best = null;
        Net.Leg to = null;
        double near = Double.POSITIVE_INFINITY;
        for (TrainRec t : data.trains.values()) {
            if (!free(data, t)) continue;
            int at = m.berth(t.at);
            for (int i : able(m, t).keySet()) {
                Net.Leg l = m.net.legs.get(i);
                if (REFUSED.getOrDefault(t.train + key(m, l), 0L) > now
                        || WORK.values().stream().anyMatch(x -> x.leg.equals(key(m, l)))) {
                    continue;
                }
                if (at != l.to() && !Control.free(l.to(), t.train)
                        || at != l.from() && !Control.free(l.from(), t.train)) {
                    continue;
                }
                if (!j.opens(t.train.toString(), l)) continue;

                double way = (at == l.from() ? 0 : j.distance(t.train.toString(), Set.of(l.from()))) + l.length()
                        + (through(data, m, l) ? 0 : 1e6);
                if (way < near) {
                    near = way;
                    best = t;
                    to = l;
                }
            }
        }

        if (best == null || !WORK.isEmpty() || near >= 1e15) return;
        Run r = new Run();
        r.owner = best.owner;
        r.clean = key(m, to);
        if (m.berth(best.at) != to.from()) r.stops.add(m.net.berths.get(to.from()).place());
        r.stops.add(m.net.berths.get(to.to()).place());
        int goal = to.idx();
        String place = FOUND.values().stream().filter(x -> x.spots.stream().anyMatch(s -> {
            Set<Integer> on = new HashSet<>();
            m.items(on, s, false);
            Net.Leg l = m.net.legs.get(goal);
            return on.contains(l.to()) || on.contains(l.from())
                    || l.uses().stream().anyMatch(u -> on.contains(u.berth() ? u.res() : u.res() + TrackMap.RES));
        })).map(x -> x.place).findFirst().orElse("");
        WORK.put(best.train, new Job(r.clean, best.at, place));
        best.run = r;
        data.setDirty();
        Control.rebuild();
        Service.LOG.info("Train {}: going to clear a block off the tracks near '{}', {}", best.name, place, r.clean);
    }

    private static boolean free(DispatchData data, TrainRec t) {
        return Shunter.base(t) == null && (t.run == null || t.run.home) && !t.hold && t.legs.isEmpty()
                && t.toward == null && !data.helps.containsKey(t.train) && t.trouble.isEmpty() && t.where.isEmpty()
                && Control.placed(t.train) && Fuel.ready(t) && !Flip.active(t);
    }

    static Set<Integer> doors(Run run, int n) {
        String[] q = run.clean.split(">");
        int b = map == null ? -1 : Control.map().berth(q[n < run.stops.size() - 1 ? 0 : 1]);
        return b < 0 ? Set.of() : Set.of(b);
    }

    private static final class Memo {
        double far = Double.POSITIVE_INFINITY;
        boolean lead, still;
    }

    private static final Map<UUID, Memo> NEAR = new HashMap<>();

    static void watch(DispatchData data, TrainRec t, SableTrain train, List<SableTrain> cars, int now) {
        int phase = now + Math.floorMod(t.train.hashCode(), 9);
        if (phase % 3 != 0) return;
        Memo memo = NEAR.computeIfAbsent(t.train, k -> new Memo());
        Vector3d way = Alarm.way(t.train);
        memo.far = Double.POSITIVE_INFINITY;
        if (t.legs.isEmpty() || way == null || FOUND.isEmpty() && phase % 9 != 0) return;
        double v = Math.abs(train.speed()) * 20, reach = Math.max(40, v * v / 2 / BRAKE + 30);
        for (Nose nose : FOUND.isEmpty() ? List.<Nose>of() : noses(t)) {
            if (nose.way.x * way.x + nose.way.z * way.z > .5) {
                for (Thing thing : FOUND.values()) {
                    double a = thing.pos.getX() + .5 - nose.at.x, b = thing.pos.getZ() + .5 - nose.at.z,
                            on = a * way.x + b * way.z;
                    if (thing.level != train.level() || thing.fresh() || on < -2 || on > 3
                            || Math.abs(a * way.z - b * way.x) > half + 1
                            || Math.abs(thing.pos.getY() + .5 - nose.at.y) > 3.6) {
                        continue;
                    }
                    memo.lead = true;
                    memo.still = nose.plough.getSpeed() == 0;
                    memo.far = Math.min(memo.far, Math.max(0, on - 1));
                }
            }
        }
        if (memo.far < 9) return;
        List<Vec3> path = Alarm.ahead(t.train, cars, way, phase % 9 == 0 || near(train, reach) ? reach : 0, true);
        if (path.isEmpty()) return;
        if (phase % 9 == 0) look(data, train.level(), path);
        List<Nose> noses = null;
        for (int i = 0; i < path.size(); i++) {
            for (Thing thing : FOUND.values()) {
                Vec3 p = path.get(i);
                if (thing.level != train.level() || Math.abs(thing.pos.getX() + .5 - p.x) > half + 1
                        || Math.abs(thing.pos.getZ() + .5 - p.z) > half + 1 || thing.pos.getY() < p.y - 1
                        || thing.pos.getY() > p.y + 3) {
                    continue;
                }
                double far = i * 2;
                noses = noses(t);
                memo.lead = memo.still = false;
                if (!thing.fresh()) {
                    for (Nose nose : noses) {
                        if (nose.way.x * way.x + nose.way.z * way.z > .5) {
                            memo.lead = true;
                            memo.still = nose.plough.getSpeed() == 0;
                            double q = (thing.pos.getX() + .5 - nose.at.x) * way.x
                                    + (thing.pos.getZ() + .5 - nose.at.z) * way.z - 1;

                            if (far < 12) far = Math.max(0, q);
                        }
                    }
                }
                memo.far = far;
                return;
            }
        }
    }

    private static boolean near(SableTrain x, double reach) {
        Vector3d c = x.car().carriage().center();
        for (Thing thing : FOUND.values()) {
            if (c != null && Math.hypot(thing.pos.getX() - c.x, thing.pos.getZ() - c.z) < reach + 60) {
                return true;
            }
        }
        return false;
    }

    static boolean close(TrainRec t) {
        Memo memo = NEAR.get(t.train);
        return memo != null && memo.lead && memo.far < 40;
    }

    static double slow(UUID car) {
        if (FOUND.isEmpty()) return Double.POSITIVE_INFINITY;
        TrainRec t = Service.rec(car);
        Memo memo = t == null ? null : NEAR.get(t.train);
        if (memo == null || memo.far == Double.POSITIVE_INFINITY) return Double.POSITIVE_INFINITY;
        boolean go = memo.lead && !memo.still;
        double left = memo.far - (go ? REACH : SHORT);
        return left <= 0 ? 0 : Math.max(go ? CREEP : 0, Math.sqrt(2 * BRAKE * left)) / 20;
    }

    static Component state(TrainRec t) {
        Memo memo = NEAR.get(t.train);
        if (!t.legs.isEmpty() && memo != null && memo.far < 12) {
            return Component.translatable("kreiat_dispatch.litter."
                    + (!memo.lead ? "stand" : memo.still ? "still" : "clean"));
        }
        Job job = WORK.get(t.train);
        return job != null && still.contains(job.leg) && t.run != null && t.run.clean.equals(job.leg)
                && t.run.arrivedAt < 0 ? Component.translatable("kreiat_dispatch.litter.way", job.place) : null;
    }

    static String shuts(TrainRec t, Set<Integer> goal) {
        Journal j = Control.journal();
        if (dirty.isEmpty() || j == null || goal.isEmpty()) return null;
        Journal c = j.copy();
        c.litter(Set.of());
        if (Double.isInfinite(c.distance(t.train.toString(), goal))
                || !Double.isInfinite(j.distance(t.train.toString(), goal))) {
            return null;
        }
        return FOUND.values().iterator().next().place;
    }

    static Component shut(String at, String place) {
        TrainRec train = WORK.keySet()
                .stream()
                .map(u -> Service.data().trains.get(u))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        return train == null
                ? Component.translatable("kreiat_dispatch.litter.nobody", Service.place(at), Service.place(place))
                : Component.translatable("kreiat_dispatch.litter.going", Service.place(at), Service.place(place),
                    train.name);
    }

    static BlockPos before(Nose nose, double reach) {
        ServerLevel level = (ServerLevel) nose.plough.getLevel();
        Zone z = zone(level);
        LongSet fine = Service.data() == null ? LongSets.EMPTY_SET : all(Service.data().fine, name(level));
        for (double f = -1.4; f <= reach + .5; f += .5) {
            for (int k : half == 1 ? new int[] {0, -1, 1} : new int[] {0, -1, 1, -2, 2}) {
                for (int h = f < .6 ? 1 : -2; h <= 3; h++) {
                    BlockPos pos = BlockPos.containing(nose.at.x + nose.way.x * f - nose.way.z * k * 1.1, nose.at.y + h,
                            nose.at.z + nose.way.z * f + nose.way.x * k * 1.1);
                    Thing thing = FOUND.get(pos);
                    if (!level.isLoaded(pos) || fine.contains(pos.asLong()) || thing != null && thing.fresh()) {
                        continue;
                    }
                    int i = z == null ? -1 : z.index.get(pos.asLong());

                    if (i >= 0 && thing == null) continue;
                    if (i >= 0 ? lies(level, pos, z.rail.getFloat(i))
                            : track(level, pos) && lies(level, pos, pos.getY())) {
                        return pos;
                    }
                }
            }
        }
        return null;
    }

    private static boolean track(ServerLevel level, BlockPos pos) {
        if (level.getBlockState(pos.below()).getBlock() instanceof ITrackBlock) return true;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            for (int h = 0; h < 2; h++) {
                if (level.getBlockState(pos.relative(side).below(h)).getBlock() instanceof ITrackBlock) {
                    return true;
                }
            }
        }
        return false;
    }

    private Litter() {}
}
