package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.DispatchData.*;
import com.roma.kreiatdispatch.TrackMap.Cluster;
import com.roma.kreiatdispatch.TrackMap.Mark;
import com.roma.kreiatdispatch.TrackMap.Seg;
import com.simibubi.create.content.trains.graph.TrackNode;
import java.util.*;
import java.util.function.Consumer;
import kreiat.dispatch.core.Journal.Why;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class Needs {
    public static final int TRAIN = 0, LITTER = 1, SHORT = 2, CLOSE = 3, CROSS = 4, APART = 5, TIGHT = 6, WAGON = 7,
            OFF = 8, FUEL = 9, IDEA = 10, SIDING = 10, BYPASS = 11, RING = 12, LINK = 13, YARD = 14;
    public static final int NOWHERE = Integer.MIN_VALUE;

    public record Need(int kind, Component title, Component text, int x, int z, List<int[]> lines, List<int[]> marks) {

        public boolean idea() {
            return kind >= IDEA;
        }

        public boolean grave() {
            return kind < IDEA || kind == YARD;
        }
    }

    public record All(List<Need> list) implements CustomPacketPayload {
        static final Type<All> TYPE = new Type<>(KreiatDispatch.id("needs"));
        static final StreamCodec<RegistryFriendlyByteBuf, All> CODEC = StreamCodec.of((b, v) -> {
            b.writeVarInt(v.list.size());
            for (Need need : v.list) {
                b.writeByte(need.kind);
                ComponentSerialization.STREAM_CODEC.encode(b, need.title);
                ComponentSerialization.STREAM_CODEC.encode(b, need.text);
                b.writeInt(need.x);
                b.writeInt(need.z);
                b.writeCollection(need.lines, (o, l) -> Chart.write(o, l));
                b.writeCollection(need.marks, (o, l) -> Chart.write(o, l));
            }
        }, b -> {
            List<Need> r = new ArrayList<>();
            for (int n = b.readVarInt(); n > 0; n--) {
                r.add(new Need(b.readByte(), ComponentSerialization.STREAM_CODEC.decode(b),
                        ComponentSerialization.STREAM_CODEC.decode(b), b.readInt(), b.readInt(),
                        b.readList(Chart::read), b.readList(Chart::read)));
            }
            return new All(r);
        });

        @Override
        public Type<All> type() {
            return TYPE;
        }
    }

    public static Consumer<All> show = v -> {};

    static void register(PayloadRegistrar r) {
        r.playToClient(All.TYPE, All.CODEC, (v, c) -> show.accept(v));
    }

    private static final int PATIENCE = 3600;
    private static final Set<Why> SHUT = Set.of(Why.TRACK_BUSY, Why.ONCOMING, Why.WOULD_JAM, Why.NO_WAY, Why.NO_TRACK);
    private static final Map<UUID, Long> WAITS = new HashMap<>();
    private static final Map<UUID, String> SENT = new HashMap<>();

    private record Found(String world, Need need) {}

    private static List<Found> built = List.of();
    private static TrackMap from;
    private static String made = "";

    static void forget() {
        WAITS.clear();
        SENT.clear();
        built = List.of();
        from = null;
        made = "";
    }

    static void fresh(UUID player) {
        SENT.remove(player);
    }

    static void tick(DispatchData data) {
        long now = Service.time();
        WAITS.keySet().retainAll(data.trains.keySet());
        for (TrainRec t : data.trains.values()) {
            var why = t.run == null || !t.legs.isEmpty() || t.run.arrivedAt >= 0 || !t.trouble.isEmpty() ? null
                    : Control.reason(t);
            if (why != null && SHUT.contains(why.why())) {
                WAITS.putIfAbsent(t.train, now);
            } else {
                WAITS.remove(t.train);
            }
        }
    }

    static void send(ServerPlayer player, DispatchData data) {
        String world = player.level().dimension().location().toString();
        List<Need> l = new ArrayList<>(live(data, world, player.getUUID()));
        TrackMap m = Control.map();
        if (m != null) {
            StringBuilder k = new StringBuilder();
            for (TrainRec t : data.trains.values()) {
                k.append(Math.round(t.length))
                        .append(t.run == null ? "" : t.run.stops)
                        .append(Loco.train(t.train) == null)
                        .append(t.kind.equals("shunt") ? t.base : "");
            }
            k.append(data.depots);
            if (m != from || !k.toString().equals(made)) {
                from = m;
                made = k.toString();
                built = new Plan(m, data).all;
            }
            for (Found found : built) {
                if (found.world.equals(world)) l.add(found.need);
            }
        }
        StringBuilder k = new StringBuilder(world);
        for (Need n : l) {
            k.append('\n')
                    .append(n.kind)
                    .append(n.title.getString())
                    .append(n.text.getString())
                    .append(n.x)
                    .append(' ')
                    .append(n.z);
        }
        if (!k.toString().equals(SENT.put(player.getUUID(), k.toString()))) {
            PacketDistributor.sendToPlayer(player, new All(l));
        }
    }

    private static final Set<String> BROKEN = Set.of("lost", "derailed", "split", "torn", "no_seat", "no_driver",
            "points", "error");

    private static boolean bad(DispatchData data, TrainRec t) {
        Run r = t.run;
        return BROKEN.contains(t.trouble) || t.trouble.isEmpty() && !t.where.isEmpty() || Cab.stranded(t)
                || Service.jammed(t) || r != null && r.dry && !r.pump || r == null && Stock.stranded(data, t)
                || Service.time() - WAITS.getOrDefault(t.train, Long.MAX_VALUE / 2) > PATIENCE;
    }

    private static final double HEAP = 16;

    private static List<Need> live(DispatchData data, String world, UUID desk) {
        List<Need> r = new ArrayList<>();
        for (TrainRec t : data.trains.values()) {
            if (t.owner.equals(desk) && t.dimension.equals(world) && bad(data, t)) {
                SableTrain x = Loco.train(t.train);
                var c = x == null ? null : x.car().carriage().center();
                Cluster track = Control.cluster(t.at);
                Gauge.Snag snag = Service.jammed(t) ? Gauge.snag(t) : null;
                Vec3 v = snag != null ? Vec3.atCenterOf(snag.pos()) : c != null ? new Vec3(c.x, c.y, c.z)
                        : track != null ? track.seg.pos((track.left + track.right) / 2) : null;
                r.add(new Need(TRAIN, Component.literal(t.name), Service.describe(t), v == null ? NOWHERE
                        : (int) v.x, v == null ? NOWHERE : (int) v.z, List.of(), List.of()));
            }
        }
        for (Control.Stray stray : Control.STRAY) {
            if (stray.owner().equals(desk) && stray.dimension().equals(world)) {
                Component name = stray.name().isEmpty() ? Component.translatable("kreiat_dispatch.build.wagons")
                        : Service.place(stray.name());
                r.add(new Need(stray.off() ? OFF : WAGON, say(stray.off() ? "off" : "wagon"),
                        say("wagon.text", name, near(Control.map(), stray.at())), (int) stray.at().x,
                        (int) stray.at().z, List.of(), List.of()));
            }
        }

        for (ShelfRec s : data.shelves) {
            if (s.fuel && s.head == null && !s.missing && s.dock != null && s.dimension.equals(world)
                    && s.shelf.owner.equals(desk.toString()) && s.shelf.room > 0
                    && s.shelf.have < (s.items() ? 1 : 1000)) {
                r.add(new Need(FUEL, say("fuel"), say("fuel.text", s.shelf.place, Stock.name(s.shelf.good)),
                        s.dock.getX(), s.dock.getZ(), List.of(), List.of()));
            }
        }

        List<Vec3> heaps = new ArrayList<>();
        for (Chart.Body body : Litter.marks(world)) {
            int x = body.cars()[0] / 2, z = body.cars()[1] / 2;
            if (heaps.stream().anyMatch(v -> Math.hypot(v.x - x, v.z - z) < HEAP)) continue;
            heaps.add(new Vec3(x, 0, z));
            r.add(new Need(LITTER, say("litter"),
                    say("litter.text", Component.translatable(body.name()),
                        near(Control.map(), new Vec3(x, body.way()[0], z))),
                    x, z, List.of(), List.of()));
        }
        for (Gauge.Snag snag : Gauge.tight(world)) {
            if (heaps.stream().noneMatch(v -> Math.hypot(v.x - snag.pos().getX(), v.z - snag.pos().getZ()) < HEAP)) {
                r.add(new Need(TIGHT, say("tight"), say("tight.text", snag.name(), snag.place()), snag.pos().getX(),
                        snag.pos().getZ(), List.of(), List.of()));
            }
        }
        return r;
    }

    private static Component say(String key, Object... a) {
        for (int i = 0; i < a.length; i++) {
            if (a[i] instanceof String s) a[i] = Service.place(s);
        }
        return Component.translatable("kreiat_dispatch.need." + key, a);
    }

    static String near(TrackMap map, Vec3 v) {
        String r = "?";
        double best = Double.MAX_VALUE;
        if (map != null) {
            for (Cluster track : map.clusters) {
                for (Mark mark : track.marks) {
                    if (mark.station() != null) {
                        double q = track.seg.pos(mark.at()).distanceToSqr(v);
                        if (q < best) {
                            best = q;
                            r = mark.name();
                        }
                    }
                }
            }
        }
        return r;
    }

    private static final class Plan {
        private static final double SIDE = 8, RAMP = 40, STEP = 4;
        private static final double WORTH = 300, FAR = 700;
        private static final int MOST = 4;

        final List<Found> all = new ArrayList<>();
        private final TrackMap m;
        private final List<Seg> segs;
        private final Map<Seg, Integer> no = new HashMap<>();

        private record Bit(int seg, double at, Vec3 v) {}

        private final Map<Long, List<Bit>> grid = new HashMap<>();

        Plan(TrackMap m, DispatchData data) {
            this.m = m;
            segs = new ArrayList<>(m.segs());
            for (Seg seg : segs) no.put(seg, no.size());
            for (Seg seg : segs) {
                for (double x = 0; x <= seg.len(); x += STEP) {
                    Vec3 v = seg.pos(x);
                    grid.computeIfAbsent(cell(v.x, v.z), k -> new ArrayList<>()).add(new Bit(no.get(seg), x, v));
                }
            }
            Set<String> homes = new HashSet<>();
            for (Depot depot : data.depots) {
                String p = m.place(depot.place());
                if (p != null) homes.add(p);
            }
            List<Double> lengths = new ArrayList<>();
            double wagons = 0, single = 0;
            for (TrainRec t : data.trains.values()) {
                if (t.length > 0) lengths.add(t.length);

                if (Cab.tractor(t) || t.length <= wagons) continue;
                Flip.Head h = Flip.head(Loco.train(t.train));
                wagons = t.length;
                single = h == null ? 40 : Flip.single(h);
            }
            lengths.sort(Comparator.reverseOrder());

            boolean many = m.clusters.stream().filter(Plan::real).map(c -> c.place).distinct().limit(2).count() > 1;
            for (Cluster track : m.clusters) {
                if (real(track)) {
                    close(track);
                    cross(track);
                    if (many) apart(track);
                }
            }
            tight(data);
            for (TrainRec t : data.trains.values()) {
                if (Shunter.base(t) != null) yard(t, lengths.isEmpty() ? 60 : lengths.get(0));
            }
            if (wagons > 0) {
                for (Cluster track : m.clusters) {
                    if (real(track) && !homes.contains(track.place) && track.fit >= wagons) {
                        turn(track, wagons, single);
                    }
                }
            }
            if (lengths.size() > 1) sidings(lengths.get(1));
            links();
        }

        private static long cell(double x, double z) {
            return (long) Math.floor(x / 16) << 32 | (long) Math.floor(z / 16) & 0xffffffffL;
        }

        private boolean taken(Vec3 v, double reach, int not) {
            for (int i = -1; i <= 1; i++) {
                for (int j = -1; j <= 1; j++) {
                    for (Bit bit : grid.getOrDefault(cell(v.x + 16 * i, v.z + 16 * j), List.of())) {
                        if (bit.seg != not && Math.hypot(bit.v.x - v.x, bit.v.z - v.z) < reach
                                && Math.abs(bit.v.y - v.y) < 8) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        private static boolean real(Cluster track) {
            return track.marks.stream().anyMatch(k -> k.station() != null);
        }

        private static String world(Seg seg) {
            return seg.nodes.get(0).getLocation().getDimension().location().toString();
        }

        private void add(Seg seg, int kind, Component title, Component text, Vec3 at, List<List<Vec3>> lines,
                List<Vec3> marks) {
            List<int[]> l = new ArrayList<>(), k = new ArrayList<>();
            for (List<Vec3> x : lines) {
                if (x.size() > 1) l.add(Chart.flat(x));
            }
            for (Vec3 v : marks) k.add(new int[] {(int) Math.round(2 * v.x), (int) Math.round(2 * v.z)});
            all.add(new Found(world(seg), new Need(kind, title, text, (int) at.x, (int) at.z, l, k)));
        }

        private static List<Vec3> part(Seg seg, double a, double b) {
            List<Vec3> r = new ArrayList<>();
            a = Math.max(0, a);
            b = Math.min(seg.len(), b);
            for (double x = a; x < b; x += 3) r.add(seg.pos(x));
            r.add(seg.pos(b));
            return r;
        }

        private static Vec3 way(Seg seg, double x, int sense) {
            Vec3 a = seg.pos(Math.max(0, x - 2)), b = seg.pos(Math.min(seg.len(), x + 2));
            return b.subtract(a).multiply(sense, 0, sense).normalize();
        }

        private void close(Cluster track) {
            Seg s = track.seg;
            int i = s.clusters.indexOf(track);
            for (Mark mark : track.marks) {
                if (mark.station() != null && !mark.tail()) {
                    double lack = mark.sense() > 0
                            ? (i == s.clusters.size() - 1 ? s.clear[1] - (s.len() - mark.at()) : 0) : i == 0
                            ? s.clear[0] - mark.at() : 0;
                    if (lack < 1 || dead(s, mark.sense())) continue;
                    add(s, CLOSE, say("close"), say("close.text", mark.name(), (int) Math.ceil(lack)), s.pos(mark.at()),
                            List.of(part(s, Math.min(mark.at(), mark.at() - mark.sense() * lack),
                                Math.max(mark.at(), mark.at() - mark.sense() * lack))),
                            List.of());
                }
            }
        }

        private void cross(Cluster track) {
            for (Object[] x : track.seg.crossings) {
                if ((double) x[0] > track.lo - 6 && (double) x[0] < track.hi + 6) {
                    add(track.seg, CROSS, say("cross"), say("cross.text", track.place), track.seg.pos((double) x[0]),
                            List.of(), List.of());
                    return;
                }
            }
        }

        private void apart(Cluster track) {
            if (m.net.legs.stream().anyMatch(l -> l.from() == track.idx || l.to() == track.idx)) return;
            Vec3 a = null, z = null;
            double best = 400;
            for (int e : new int[] {-1, 1}) {
                Vec3 v = track.seg.pos(e > 0 ? track.seg.len() : 0);
                for (List<Bit> l : grid.values()) {
                    for (Bit bit : l) {
                        if (bit.seg != no.get(track.seg) && bit.v.distanceTo(v) < best
                                && world(segs.get(bit.seg)).equals(world(track.seg))) {
                            best = bit.v.distanceTo(v);
                            a = v;
                            z = bit.v;
                        }
                    }
                }
            }
            add(track.seg, APART, say("apart"), say("apart.text", track.place),
                    track.seg.pos((track.lo + track.hi) / 2), a == null ? List.of() : List.of(List.of(a, z)),
                    z == null ? List.of() : List.of(z));
        }

        private void tight(DispatchData data) {
            Set<String> said = new HashSet<>();
            for (TrainRec train : data.trains.values()) {
                if (train.run != null) {
                    for (String stop : train.run.stops) {
                        String place = m.place(stop);
                        Cluster best = null;
                        for (Cluster track : m.clusters) {
                            if (track.place.equals(place) && (best == null || track.fit > best.fit)) {
                                best = track;
                            }
                        }
                        if (best == null || best.fit >= train.length || !said.add(place)) continue;
                        double lack = train.length - best.fit;
                        Seg s = best.seg;
                        List<List<Vec3>> l = new ArrayList<>(List.of(part(s, best.left, best.right)));
                        for (int e : new int[] {1, -1}) {
                            if (l.size() == 1 && dead(s, e)) {
                                Vec3 v = s.pos(e > 0 ? s.len() : 0);
                                l.add(List.of(v, v.add(way(s, e > 0 ? s.len() : 0, e).scale(lack))));
                            }
                        }
                        add(s, SHORT, say("short"), say("short.text", place, train.name, (int) Math.ceil(lack)),
                                s.pos((best.left + best.right) / 2), l, List.of());
                    }
                }
            }
        }

        private void yard(TrainRec train, double length) {
            int lack = Shunter.lacks(train);
            String place = Shunter.base(train);
            Cluster best = null;
            for (Cluster track : m.clusters) {
                if (track.place.equals(place) && (best == null || track.fit > best.fit)) best = track;
            }
            if (lack <= 0 || best == null) return;
            Seg s = best.seg;
            double half = Math.min(s.len() / 2 - 5, length / 2 + RAMP),
                    mid = Math.clamp((best.left + best.right) / 2, half, s.len() - half), a = mid - half,
                    b = mid + half;
            int side = free(s, a, b);
            List<List<Vec3>> l = new ArrayList<>();
            for (int i = 0; i < Math.min(lack, 2); i++) l.add(beside(s, a, b, i == 0 ? side : -side));
            add(s, YARD, say("yard"),
                    say(Shunter.usable(train) < 2 ? "yard.pull" : "yard.text", place, train.name, lack), s.pos(mid), l,
                    List.of(s.pos(a), s.pos(b)));
        }

        private boolean dead(Seg seg, int sense) {
            return m.meet(seg.end(sense)).size() == 1 && seg.end(1) != seg.end(-1);
        }

        private void turn(Cluster track, double length, double single) {
            Seg s = track.seg;
            int e = dead(s, 1) ? 1 : dead(s, -1) ? -1 : 0;
            if (e == 0 || dead(s, -e) || s.clusters.indexOf(track) != (e > 0 ? s.clusters.size() - 1 : 0)
                    || !Double.isInfinite(m.around(track, e > 0 ? 1 : 0, single))) {
                return;
            }
            Vec3 end = s.pos(e > 0 ? s.len() : 0), u = way(s, e > 0 ? s.len() : 0, e), side = new Vec3(-u.z, 0, u.x);
            double r = Math.max(45, (length + 20) / 5.2);
            List<Vec3> ring = new ArrayList<>();

            for (int i = 0; i <= 12; i++) {
                double a = Math.toRadians(5 * i);
                ring.add(put(end, u, side, r * Math.sin(a), r * (1 - Math.cos(a))));
            }
            for (int i = 1; i <= 60; i++) {
                double a = Math.toRadians(150 - 5 * i);
                ring.add(put(end, u, side, r * Math.sqrt(3) + r * Math.cos(a), r * Math.sin(a)));
            }
            for (int i = 11; i >= 0; i--) {
                double a = Math.toRadians(5 * i);
                ring.add(put(end, u, side, r * Math.sin(a), -r * (1 - Math.cos(a))));
            }
            if (ring.stream().noneMatch(v -> taken(v, 8, no.get(s)))) {
                add(s, RING, say("ring"), say("ring.text", track.place, (int) Math.round(r)), end, List.of(ring),
                        List.of(end));
                return;
            }

            double nose = e > 0 ? s.len() : 0, tail = Math.clamp(nose - e * (length + 2 * RAMP), 5, s.len() - 5);
            double a = Math.min(nose, tail), b = Math.max(nose, tail);
            add(s, BYPASS, say("bypass"), say("bypass.text", track.place), s.pos((a + b) / 2),
                    List.of(beside(s, a, b, free(s, a, b)), List.of(end, end.add(u.scale(single + TrackMap.ROOM)))),
                    List.of(s.pos(a), s.pos(b)));
        }

        private static Vec3 put(Vec3 o, Vec3 u, Vec3 side, double x, double y) {
            return o.add(u.scale(x)).add(side.scale(y));
        }

        private static List<Vec3> beside(Seg seg, double a, double b, int side) {
            List<Vec3> r = new ArrayList<>();
            double ramp = Math.min(RAMP, (b - a) / 3);
            for (double x = a;; x = Math.min(b, x + 4)) {
                double k = Math.clamp(Math.min(x - a, b - x) / ramp, 0, 1);
                Vec3 u = way(seg, x, 1);
                r.add(seg.pos(x).add(new Vec3(-u.z, 0, u.x).scale(side * SIDE * k * k * (3 - 2 * k))));
                if (x >= b) return r;
            }
        }

        private int free(Seg seg, double a, double b) {
            return busy(seg, a, b, 1) <= busy(seg, a, b, -1) ? 1 : -1;
        }

        private int busy(Seg seg, double a, double b, int side) {
            int n = 0;
            for (double x = a + 10; x < b - 10; x += 8) {
                Vec3 u = way(seg, x, 1);
                if (taken(seg.pos(x).add(new Vec3(-u.z, 0, u.x).scale(side * SIDE)), 6, no.get(seg))) n++;
            }
            return n;
        }

        private record Src(Seg seg, double at) {}

        private Map<TrackNode, Double> reach(List<Seg> good, List<Src> more) {
            record W(TrackNode n, double d) {}
            Map<TrackNode, Double> r = new HashMap<>();
            PriorityQueue<W> q = new PriorityQueue<>(Comparator.comparingDouble(W::d));
            for (Seg s : good) {
                q.add(new W(s.end(1), 0));
                q.add(new W(s.end(-1), 0));
            }
            for (Src src : more) {
                q.add(new W(src.seg.end(1), src.seg.len() - src.at));
                q.add(new W(src.seg.end(-1), src.at));
            }
            for (W w; (w = q.poll()) != null;) {
                if (r.putIfAbsent(w.n, w.d) == null) {
                    for (Seg s : m.meet(w.n)) {
                        for (int d : new int[] {1, -1}) {
                            if (s.end(-d) == w.n) q.add(new W(s.end(d), w.d + s.len()));
                        }
                    }
                }
            }
            return r;
        }

        private void sidings(double need) {
            List<Seg> good = new ArrayList<>(), bare = new ArrayList<>();
            for (Seg s : segs) {
                double fit = 0;
                for (Cluster track : s.clusters) fit = Math.max(fit, track.fit);
                if (fit >= need && s.crossings.isEmpty()
                        && (dead(s, 1) || dead(s, -1) || s.end(1) == s.end(-1) || m.bypass(s))) {
                    good.add(s);
                } else {
                    bare.add(s);
                }
            }
            List<Src> made = new ArrayList<>();
            double wide = need + 2 * RAMP + 10;
            Map<Seg, Boolean> no = new HashMap<>();
            while (made.size() < MOST) {
                var near = reach(good, made);
                Seg best = null;
                double far = FAR, at = 0;
                for (Seg s : bare) {
                    if (s.len() > wide + 20 && !no.containsKey(s)) {
                        TreeSet<Double> cut = new TreeSet<>();
                        for (Src x : made) {
                            if (x.seg == s) cut.add(x.at);
                        }
                        double a = 0, da = near.getOrDefault(s.end(-1), 1e6);
                        for (double b : cut) {
                            double v = (b - a + da) / 2;
                            if (v > far) {
                                far = v;
                                best = s;
                                at = Math.clamp(b - v, a, b);
                            }
                            a = b;
                            da = 0;
                        }
                        double db = near.getOrDefault(s.end(1), 1e6), v = (s.len() - a + da + db) / 2;
                        if (v > far) {
                            far = v;
                            best = s;
                            at = Math.clamp(a + v - da, a, s.len());
                        }
                    }
                }
                if (best == null) return;

                double score = Double.MAX_VALUE, mid = at;
                for (double x = at - 320; x <= at + 320; x += 20) {
                    double off = Math.min(40, (best.len() - wide) / 2),
                            q = Math.clamp(x, wide / 2 + off, best.len() - wide / 2 - off), bend = 0;
                    Vec3 u = way(best, q - wide / 2, 1);
                    for (double y = q - wide / 2 + 8; y <= q + wide / 2; y += 8) {
                        Vec3 w = way(best, y, 1);
                        bend += Math.acos(Math.clamp(u.dot(w), -1, 1));
                        u = w;
                    }
                    double v = Math.abs(q - at) + 400 * bend
                            + 100 * busy(best, q - wide / 2, q + wide / 2, free(best, q - wide / 2, q + wide / 2));
                    if (v < score) {
                        score = v;
                        mid = q;
                    }
                }
                double a = mid - wide / 2, b = mid + wide / 2;
                Src src = new Src(best, mid);
                if (made.stream().anyMatch(x -> x.seg == src.seg && Math.abs(x.at - src.at) < FAR / 2)) {
                    no.put(best, true);
                    continue;
                }
                made.add(src);
                Vec3 v = best.pos(mid);
                add(best, SIDING, say("siding"), far > 1e5 ? say("siding.none", near(m, v),
                        (int) Math.ceil(need)) : say("siding.text", near(m, v), (int) Math.round(far / 50) * 50,
                        (int) Math.ceil(need)), v, List.of(beside(best, a, b, free(best, a, b))), List.of(best.pos(a),
                        best.pos(b)));
            }
        }

        private double[] spread(Cluster track, List<List<Integer>> next) {
            record W(int s, double d) {}
            double[] r = new double[2 * segs.size()];
            Arrays.fill(r, Double.POSITIVE_INFINITY);
            PriorityQueue<W> q = new PriorityQueue<>(Comparator.comparingDouble(W::d));
            double mid = (track.lo + track.hi) / 2;
            for (int k = 0; k < 2; k++) {
                for (int n : next.get(2 * no.get(track.seg) + k)) {
                    q.add(new W(n, k == 1 ? track.seg.len() - mid : mid));
                }
            }
            for (W w; (w = q.poll()) != null;) {
                if (Double.isInfinite(r[w.s])) {
                    r[w.s] = w.d;
                    Seg s = segs.get(w.s >> 1);
                    if (s.open(0, s.len(), (w.s & 1) == 1 ? 1 : -1)) {
                        for (int n : next.get(w.s)) {
                            if (Double.isInfinite(r[n])) q.add(new W(n, w.d + s.len()));
                        }
                    }
                }
            }
            return r;
        }

        private double to(Cluster track, double[] d, Seg s, double x, int sense) {
            double r = d[2 * no.get(s) + (sense > 0 ? 1 : 0)] + (sense > 0 ? x : s.len() - x),
                    mid = (track.lo + track.hi) / 2;
            return s == track.seg && (x - mid) * sense >= 0 ? Math.min(r, Math.abs(x - mid)) : r;
        }

        private record Pair(Seg a, double x, Seg b, double y, int same, double wide) {}

        private void links() {
            List<Cluster> st = new ArrayList<>();
            for (Cluster track : m.clusters) {
                if (real(track) && st.size() < 60) st.add(track);
            }
            List<Pair> all = new ArrayList<>();
            for (Seg s : segs) {
                for (double x = RAMP; x <= s.len() - RAMP && all.size() < 2000; x += 48) {
                    Vec3 v = s.pos(x), u = way(s, x, 1);
                    Map<Integer, Bit> best = new HashMap<>();
                    for (int i = -2; i <= 2; i++) {
                        for (int j = -2; j <= 2; j++) {
                            for (Bit bit : grid.getOrDefault(cell(v.x + 16 * i, v.z + 16 * j), List.of())) {
                                if (bit.seg > no.get(s) && Math.abs(bit.v.y - v.y) < 1 && bit.v.distanceTo(v) < 30) {
                                    best.merge(bit.seg, bit, (p, q) -> p.v.distanceTo(v) <= q.v.distanceTo(v) ? p : q);
                                }
                            }
                        }
                    }
                    for (Bit bit : best.values()) {
                        Seg o = segs.get(bit.seg);
                        double wide = bit.v.distanceTo(v), half = Math.max(RAMP / 2, wide * 2.5);
                        if (wide < 3 || bit.at < half + 10 || bit.at > o.len() - half - 10 || x < half + 10
                                || x > s.len() - half - 10) {
                            continue;
                        }
                        double turn = way(o, bit.at, 1).dot(u);
                        if (Math.abs(turn) < 0.97) continue;
                        int same = turn > 0 ? 1 : -1;
                        if (Math.abs(s.pos(x + half).distanceTo(o.pos(bit.at + same * half)) - wide) > 4
                                || Math.abs(s.pos(x - half).distanceTo(o.pos(bit.at - same * half)) - wide) > 4) {
                            continue;
                        }
                        all.add(new Pair(s, x, o, bit.at, same, wide));
                    }
                }
            }
            if (all.isEmpty() || st.size() < 2) return;
            List<List<Integer>> next = new ArrayList<>();
            for (Seg s : segs) {
                for (int k : new int[] {-1, 1}) {
                    List<Integer> l = new ArrayList<>();
                    TrackNode node = s.end(k);
                    for (Seg o : m.meet(node)) {
                        for (int e : new int[] {1, -1}) {
                            if (o.end(-e) == node && !(o == s && e == -k)
                                    && Points.joins(s.edge(k, true), o.edge(e, false))) {
                                l.add(2 * no.get(o) + (e > 0 ? 1 : 0));
                            }
                        }
                    }
                    next.add(l);
                }
            }
            double[][] d = new double[st.size()][];
            for (int i = 0; i < d.length; i++) d[i] = spread(st.get(i), next);
            double[][] now = new double[d.length][d.length];
            for (int i = 0; i < d.length; i++) {
                for (int j = 0; j < d.length; j++) {
                    Cluster track = st.get(j);
                    double mid = (track.lo + track.hi) / 2;
                    now[i][j] = i == j ? 0
                            : Math.min(to(st.get(i), d[i], track.seg, mid, 1), to(st.get(i), d[i], track.seg, mid, -1));
                }
            }
            Set<String> said = new HashSet<>();
            for (int n = 0; n < MOST; n++) {
                Pair best = null;
                double gain = WORTH;
                int bi = 0, bj = 0, bs = 1;
                for (Pair p : all) {
                    for (int k : new int[] {1, -1}) {
                        for (int i = 0; i < d.length; i++) {
                            double a = to(st.get(i), d[i], p.a, p.x, k);
                            if (Double.isInfinite(a)) continue;
                            for (int j = 0; j < d.length; j++) {
                                if (now[i][j] <= WORTH || Double.isInfinite(now[i][j])
                                        || said.contains(st.get(i).place + "|" + st.get(j).place)) {
                                    continue;
                                }
                                double g = now[i][j] - a - 3 * p.wide - to(st.get(j), d[j], p.b, p.y, -k * p.same);
                                if (g > gain && g > now[i][j] * 0.15) {
                                    gain = g;
                                    best = p;
                                    bi = i;
                                    bj = j;
                                    bs = k;
                                }
                            }
                        }
                    }
                }
                if (best == null) return;
                said.add(st.get(bi).place + "|" + st.get(bj).place);
                said.add(st.get(bj).place + "|" + st.get(bi).place);
                Pair p = best;
                double half = Math.max(RAMP / 2, p.wide * 2.5);
                List<Vec3> l = new ArrayList<>();
                for (int i = 0; i <= 12; i++) {
                    double k = i / 12.0, w = k * k * (3 - 2 * k), off = bs * half * (2 * k - 1);
                    l.add(p.a.pos(p.x + off).lerp(p.b.pos(p.y + p.same * off), w));
                }
                add(p.a, LINK, say("link"),
                        say("link.text", st.get(bi).place, st.get(bj).place, (int) Math.round(gain / 50) * 50),
                        p.a.pos(p.x), List.of(l), List.of(l.get(0), l.get(12)));
            }
        }
    }

    private Needs() {}
}
