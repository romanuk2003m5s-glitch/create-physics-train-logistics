package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.DispatchData.*;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import io.netty.handler.codec.DecoderException;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class Chart {
    private static final double HALF = 2;
    private static final int EVERY = 4;
    private static final int MOST = 200;

    public record Stop(String name, int kind, int x, int z) {}

    public record Plan(List<int[]> lines, List<Stop> stops) implements CustomPacketPayload {
        static final Type<Plan> TYPE = new Type<>(KreiatDispatch.id("plan"));
        static final StreamCodec<RegistryFriendlyByteBuf, Plan> CODEC = StreamCodec.of((b, v) -> {
            b.writeCollection(v.lines, (o, l) -> write(o, l));
            b.writeCollection(v.stops, (o, s) -> {
                o.writeUtf(s.name);
                o.writeByte(s.kind);
                o.writeInt(s.x);
                o.writeInt(s.z);
            });
        },
                b -> new Plan(b.readList(Chart::read),
                    b.readList(o -> new Stop(o.readUtf(), o.readByte(), o.readInt(), o.readInt()))));

        @Override
        public Type<Plan> type() {
            return TYPE;
        }
    }

    public record Body(UUID id, int kind, String name, int speed, int[] cars, int[] way) {}

    public record Moves(List<Body> all) implements CustomPacketPayload {
        static final Type<Moves> TYPE = new Type<>(KreiatDispatch.id("moves"));
        static final StreamCodec<RegistryFriendlyByteBuf, Moves> CODEC =
                StreamCodec.of((b, v) -> b.writeCollection(v.all, (o, s) -> {
            o.writeUUID(s.id);
            o.writeByte(s.kind);
            o.writeUtf(s.name);
            o.writeVarInt(s.speed);
            write(o, s.cars);
            write(o, s.way);
        }),
                b ->
                    new Moves(b.readList(o -> new Body(o.readUUID(), o.readByte(), o.readUtf(), o.readVarInt(), read(o),
                        read(o)))));

        @Override
        public Type<Moves> type() {
            return TYPE;
        }
    }

    public record Route(UUID train, List<int[]> lines) implements CustomPacketPayload {
        static final Type<Route> TYPE = new Type<>(KreiatDispatch.id("route"));
        static final StreamCodec<RegistryFriendlyByteBuf, Route> CODEC = StreamCodec.of((b, v) -> {
            b.writeUUID(v.train);
            b.writeCollection(v.lines, (o, l) -> write(o, l));
        }, b -> new Route(b.readUUID(), b.readList(Chart::read)));

        @Override
        public Type<Route> type() {
            return TYPE;
        }
    }

    static void write(FriendlyByteBuf buf, int[] l) {
        buf.writeVarInt(l.length);
        for (int i = 0; i < l.length; i++) {
            int d = l[i] - (i < 2 ? 0 : l[i - 2]);
            buf.writeVarInt(d << 1 ^ d >> 31);
        }
    }

    static int[] read(FriendlyByteBuf buf) {
        int n = buf.readVarInt();
        if (n < 0 || n > 200000) throw new DecoderException("points " + n);
        int[] l = new int[n];
        for (int i = 0; i < n; i++) {
            int d = buf.readVarInt();
            l[i] = (d >>> 1 ^ -(d & 1)) + (i < 2 ? 0 : l[i - 2]);
        }
        return l;
    }

    public static Consumer<Plan> plans = v -> {};
    public static Consumer<Moves> moves = v -> {};
    public static Consumer<Route> routes = v -> {};

    static void register(PayloadRegistrar r) {
        r.playToClient(Plan.TYPE, Plan.CODEC, (v, c) -> plans.accept(v));
        r.playToClient(Moves.TYPE, Moves.CODEC, (v, c) -> moves.accept(v));
        r.playToClient(Route.TYPE, Route.CODEC, (v, c) -> routes.accept(v));
    }

    private static final Map<UUID, Plan> WATCHING = new HashMap<>();
    private static final Map<String, Plan> PLANS = new HashMap<>();
    private static TrackMap from;
    private static Object depots;

    private static final class Asked {
        UUID train;
        List<String> stops;
        Set<Long> sent;
    }

    private static final Map<UUID, Asked> ASKED = new HashMap<>();

    static void ask(UUID player, UUID train, List<String> stops) {
        if (!WATCHING.containsKey(player) || stops.size() > 64) return;
        Asked asked = new Asked();
        asked.train = train;
        asked.stops = List.copyOf(stops);
        ASKED.put(player, asked);
    }

    static void forget() {
        ASKED.clear();
        WATCHING.clear();
        PLANS.clear();
        from = null;
        depots = null;
    }

    static boolean watched() {
        return !WATCHING.isEmpty();
    }

    static void watch(UUID player, boolean on) {
        if (on) {
            WATCHING.put(player, null);
        } else {
            WATCHING.remove(player);
            ASKED.remove(player);
        }
    }

    static void tick(MinecraftServer server, DispatchData data) {
        if (WATCHING.isEmpty() || server.getTickCount() % EVERY != 0) return;
        Map<String, List<Body>> now = new HashMap<>();
        for (var it = WATCHING.entrySet().iterator(); it.hasNext();) {
            var e = it.next();
            ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
            if (player == null) {
                it.remove();
                continue;
            }
            String world = player.level().dimension().location().toString();
            Plan plan = plan(data, world, e.getKey());
            if (plan != null && plan != e.getValue()) {
                e.setValue(plan);
                PacketDistributor.sendToPlayer(player, plan);
            }
            PacketDistributor.sendToPlayer(player,
                    new Moves(seen(data, now.computeIfAbsent(world, w -> bodies(data, w)), player.getUUID())));
            Asked asked = ASKED.get(e.getKey());
            if (asked != null && (asked.sent == null || server.getTickCount() % 40 == 0)) {
                route(player, data, world, asked);
            }
        }
    }

    private static void route(ServerPlayer player, DispatchData data, String world, Asked asked) {
        TrainRec t = data.trains.get(asked.train);
        TrackMap m = Control.map();
        Set<Long> r = t == null || m == null || !world.equals(t.dimension) ? Set.of()
                : Control.route(t, ahead(t, asked.stops));
        if (r.equals(asked.sent)) return;
        asked.sent = r;
        List<int[]> lines = new ArrayList<>();
        if (!r.isEmpty()) {
            for (TrackMap.Seg seg : m.segs()) {
                List<Vec3> l = new ArrayList<>();
                for (int i = 1; i <= seg.nodes.size(); i++) {
                    TrackEdge e = i < seg.nodes.size()
                            && r.contains(TrackMap.key(seg.nodes.get(i - 1), seg.nodes.get(i)))
                                ? seg.graph.getConnectionsFrom(seg.nodes.get(i - 1)).get(seg.nodes.get(i)) : null;
                    if (e != null) {
                        edge(l, seg.graph, e, 0, 1);
                    } else if (!l.isEmpty()) {
                        lines.add(flat(l));
                        l = new ArrayList<>();
                    }
                }
            }
        }
        PacketDistributor.sendToPlayer(player, new Route(asked.train, lines));
    }

    private static List<String> ahead(TrainRec train, List<String> stops) {
        Run x = Shunt.main(train.run);
        if (x == null || !stops.equals(Shunt.words(x))) return stops;
        List<String> r = new ArrayList<>();
        for (Run q = train.run; q != null; q = q.back) {
            int from = Math.min(q.stops.size(), q.stop + (q.arrivedAt >= 0 ? 1 : 0));
            r.addAll(q.stops.subList(from, q.stops.size()));
            if (q != x) continue;
            if (q.left > 1 || q.every > 0) r.addAll(q.stops.subList(0, from));
            break;
        }
        return r;
    }

    static Plan plan(DispatchData data, String world, UUID owner) {
        TrackMap m = Control.map();
        if (m == null) return null;
        List<Depot> now = List.copyOf(data.depots);
        if (m != from || !now.equals(depots)) {
            PLANS.clear();
            from = m;
            depots = now;
        }
        return PLANS.computeIfAbsent(world + new TreeSet<>(Control.roads(owner)), key -> {
            String w = world;
            List<TrackMap.Seg> segs = new ArrayList<>();
            for (TrackMap.Seg s : m.segs()) {
                if (w.equals(world(s)) && Control.runs(owner, s.graph.id)) segs.add(s);
            }

            segs.sort(Comparator.comparingDouble(s -> s.nodes.get(0).getLocation().getLocation().y
                    + s.end(1).getLocation().getLocation().y));
            List<int[]> lines = new ArrayList<>();
            for (TrackMap.Seg s : segs) {
                List<Vec3> l = new ArrayList<>();
                for (int i = 1; i < s.nodes.size(); i++) {
                    TrackEdge e = s.graph.getConnectionsFrom(s.nodes.get(i - 1)).get(s.nodes.get(i));
                    if (e != null) edge(l, s.graph, e, 0, 1);
                }
                lines.add(flat(l));
            }
            Set<String> homes = new HashSet<>();
            for (Depot depot : now) {
                String p = m.place(depot.place());
                if (p != null) homes.add(p);
            }
            List<Stop> stops = new ArrayList<>();
            for (TrackMap.Cluster track : m.clusters) {
                if (w.equals(world(track.seg)) && Control.runs(owner, track.seg.graph.id)) {
                    Set<String> said = new HashSet<>();
                    for (TrackMap.Mark mark : track.marks) {
                        if (mark.station() != null && said.add(mark.name())) {
                            Vec3 v = track.seg.pos(mark.at());
                            stops.add(new Stop(mark.name(), homes.contains(track.place) ? 2 : 0, (int) v.x, (int) v.z));
                        }
                    }
                    if (said.isEmpty()) {
                        Vec3 v = track.seg.pos((track.left + track.right) / 2);
                        stops.add(new Stop(track.place, homes.contains(track.place) ? 2 : 1, (int) v.x, (int) v.z));
                    }
                }
            }
            return new Plan(lines, stops);
        });
    }

    private static String world(TrackMap.Seg seg) {
        return seg.nodes.get(0).getLocation().getDimension().location().toString();
    }

    private static void edge(List<Vec3> out, TrackGraph graph, TrackEdge e, double a, double b) {
        int n = e.isTurn() ? Math.max(2, (int) Math.ceil(e.getLength() * Math.abs(b - a) / 3)) : 1;
        for (int i = out.isEmpty() ? 0 : 1; i <= n; i++) out.add(e.getPosition(graph, a + (b - a) * i / n));
    }

    static int[] flat(List<Vec3> l) {
        boolean[] keep = new boolean[l.size()];
        if (l.isEmpty()) return new int[0];
        keep[0] = keep[l.size() - 1] = true;
        ArrayDeque<int[]> q = new ArrayDeque<>(List.of(new int[] {0, l.size() - 1}));
        for (int[] r; (r = q.poll()) != null;) {
            Vec3 a = l.get(r[0]), b = l.get(r[1]);
            double dx = b.x - a.x, dz = b.z - a.z, len = Math.max(1e-6, dx * dx + dz * dz), far = 0;
            int at = -1;
            for (int i = r[0] + 1; i < r[1]; i++) {
                Vec3 p = l.get(i);
                double k = Math.clamp(((p.x - a.x) * dx + (p.z - a.z) * dz) / len, 0, 1),
                        d = Math.hypot(a.x + dx * k - p.x, a.z + dz * k - p.z);
                if (d > far) {
                    far = d;
                    at = i;
                }
            }
            if (far > 0.4) {
                keep[at] = true;
                q.add(new int[] {r[0], at});
                q.add(new int[] {at, r[1]});
            }
        }
        int n = 0;
        for (boolean k : keep) {
            if (k) n++;
        }
        int[] r = new int[2 * n];
        n = 0;
        for (int i = 0; i < keep.length; i++) {
            if (keep[i]) {
                r[n++] = (int) Math.round(l.get(i).x * HALF);
                r[n++] = (int) Math.round(l.get(i).z * HALF);
            }
        }
        return r;
    }

    private static int[] cars(List<Vec3> l) {
        int[] r = new int[2 * l.size()];
        for (int i = 0; i < l.size(); i++) {
            r[2 * i] = (int) Math.round(l.get(i).x * HALF);
            r[2 * i + 1] = (int) Math.round(l.get(i).z * HALF);
        }
        return r;
    }

    private static List<Body> seen(DispatchData data, List<Body> all, UUID desk) {
        List<Body> r = new ArrayList<>();
        for (Body body : all) {
            if (owns(data, body, desk)) {
                r.add(body);
            } else if (near(data, body, desk)) {
                r.add(new Body(body.id, 2, "@" + whose(data, body), body.speed, body.cars, new int[0]));
            }
        }
        return r;
    }

    static String whose(DispatchData data, Body body) {
        return body.kind == 0 ? data.trains.get(body.id).ownerName : data.wagons.get(body.id).ownerName;
    }

    static boolean near(DispatchData data, Body body, UUID desk) {
        TrackMap.Cluster track = Control.cluster(body.kind == 0 ? data.trains.get(body.id).at
                : data.wagons.get(body.id).at);
        return track == null || Control.runs(desk, track.seg.graph.id);
    }

    static boolean owns(DispatchData data, Body body, UUID desk) {
        TrainRec train = body.kind == 0 ? data.trains.get(body.id) : null;
        WagonRec w = body.kind == 1 ? data.wagons.get(body.id) : null;
        return (train == null || train.owner.equals(desk)) && (w == null || w.owner.equals(desk));
    }

    static List<Body> bodies(DispatchData data, String world) {
        List<Body> r = new ArrayList<>();
        Set<UUID> ours = new HashSet<>();
        for (TrainRec t : data.trains.values()) {
            ours.addAll(t.cars);
            SableTrain x = Loco.train(t.train);
            if (x == null || x.isGhost() || !world.equals(t.dimension)) continue;
            List<SableTrain> order = new ArrayList<>();
            List<Vec3> v = new ArrayList<>(Dock.wheels(x, order));
            if (v.isEmpty()) continue;
            if (order.size() > 1 && Loco.numbers(x).getOrDefault(order.get(0).car().subLevelId(), 0) != 1) {
                Collections.reverse(v);
            }
            r.add(new Body(t.train, 0, t.name, (int) Math.round(Math.abs(x.speed()) * 200), cars(v), t.legs.isEmpty()
                    ? new int[0] : flat(Points.line(x))));
        }
        r.addAll(Litter.marks(world));
        for (WagonRec w : data.wagons.values()) {
            ours.addAll(w.cars);
            List<SableTrain> l = w.dimension.equals(world) ? Shunt.live(w) : null;
            if (l != null) {
                r.add(new Body(w.id, 1, w.name, 0, cars(Dock.wheels(l.get(0), new ArrayList<>())), new int[0]));
            }
        }
        int n = 0;
        for (SableTrain c : SableTrainRegistry.all()) {
            if (!ours.contains(c.id()) && c.car() != null && !c.isGhost()
                    && c.level().dimension().location().toString().equals(world)) {
                Vec3 a = c.car().carriage().leadingPos(), b = c.car().carriage().trailingPos();
                if (a != null && b != null && n++ < MOST) {
                    r.add(new Body(c.id(), 2, Fleet.name(c.id()), (int) Math.round(Math.abs(c.speed()) * 200),
                            cars(List.of(a, b)), new int[0]));
                }
            }
        }
        return r;
    }

    private Chart() {}

    static Optional<BlockPos> spot(ServerPlayer player, ShelfRec shelf) {
        ShelfRec q = shelf.point();
        BlockPos pos = q.dock != null ? q.dock : q.blocks.isEmpty() ? null : q.blocks.get(0);
        return pos == null || !player.level().dimension().location().toString().equals(q.dimension) ? Optional.empty()
                : Optional.of(pos);
    }
}
