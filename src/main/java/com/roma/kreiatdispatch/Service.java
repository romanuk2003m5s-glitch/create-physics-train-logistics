package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.train.TrainStatusChat;
import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.content.schedule.SchedulePath;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.DispatchData.*;
import com.roma.kreiatdispatch.Settings.Key;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.EdgePointType;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.*;
import kreiat.dispatch.core.Journal;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Service {
    static final Logger LOG = LoggerFactory.getLogger("kreiat-dispatch");
    static final int DWELL = 60;
    private static final int SETTLE = 100;
    private static final int STUCK = 600;
    private static int startedAt;
    private static final Map<UUID, UUID> CARS = new HashMap<>();
    private static final Set<UUID> FROZEN = new HashSet<>();
    private static final Map<UUID, Integer> MOVED = new HashMap<>();

    public static boolean strained(UUID car) {
        TrainRec train = rec(car);
        return train != null && Cab.halting(train);
    }

    public static boolean serves(UUID car) {
        return CARS.containsKey(car);
    }

    public static boolean driven(Level level, BlockPos pos) {
        if (CARS.isEmpty() || level.isClientSide
                || !(Sable.HELPER.getContaining(level, pos) instanceof ServerSubLevel sub)) {
            return false;
        }
        SableTrain car = SableTrainRegistry.bySubLevel(sub.getUniqueId());
        TrainRec train = car == null ? null : rec(car.id());
        return train != null && !train.trouble.equals("player") && !train.trouble.equals("foreign");
    }

    static String trainAt(Level level, BlockPos pos) {
        if (level.isClientSide || !(Sable.HELPER.getContaining(level, pos) instanceof ServerSubLevel sub)) {
            return null;
        }
        if (data == null || starting()) return "?";
        SableTrain car = SableTrainRegistry.bySubLevel(sub.getUniqueId());
        TrainRec train = car == null ? null : rec(car.id());
        return train == null ? null : train.name;
    }

    /**
     * Whether to couple these two free knuckles even though they are offset: only when the dispatcher is coupling.
     * Called from a Loconautics mixin.
     */
    public static boolean mates(Object a, Object b) {
        return data != null && Hooks.mates(a, b);
    }

    public static boolean apart(Object a, Object b) {
        return data != null && Hooks.apart(a, b);
    }

    public static double limit(UUID car) {
        return Math.min(Litter.slow(car), Math.min(Math.min(Rescue.slow(car), Control.slow(car)), Flip.slow(car)));
    }

    public static boolean frozen(UUID car) {
        UUID t = CARS.get(car);
        return t != null && FROZEN.contains(t);
    }

    public static boolean rolled(UUID car) {
        UUID t = CARS.get(car);
        return t != null && Dock.rolled(t);
    }

    public static boolean ours(UUID car) {
        return CARS.containsKey(car)
                || data != null && data.wagons.values().stream().anyMatch(w -> w.cars.contains(car));
    }

    static TrainRec rec(UUID train) {
        return data == null ? null : data.trains.get(CARS.getOrDefault(train, train));
    }

    public static SchedulePath route(SableScheduleRuntime runtime, UUID station) {
        return Loco.route(runtime, station);
    }

    private static final Map<UUID, Integer> REST = new HashMap<>();

    static int rests(TrainRec t) {
        return REST.containsKey(t.train) ? (now - REST.get(t.train)) / 5 : 0;
    }

    static boolean jammed(TrainRec train) {
        return train.trouble.isEmpty() && !train.legs.isEmpty()
                && (Gauge.snag(train) != null || Gauge.idle(train, now) > STUCK);
    }

    static int idle(TrainRec t) {
        return MOVED.containsKey(t.train) ? (now - MOVED.get(t.train)) / 5 : 0;
    }

    static boolean starting() {
        return now - startedAt < 1200;
    }

    private static DispatchData data;
    static int now;
    private static long clock;

    static void forget() {
        data = null;
        Control.forget();
        Board.forget();
        Wire.forget();
        Portrait.forget();
        Fleet.forget();
        Builder.forget();
        Sweep.forget();
        Shunter.forget();
        Litter.forget();
        Gauge.forget();
        Chart.forget();
        Fuel.forget();
        Stock.forget();
        Feed.forget();
        Pointer.forget();
        Shunt.forget();
        Rescue.forget();
        Flip.forget();
        Points.forget();
        Shafts.forget();
        CARS.clear();
        FROZEN.clear();
        MOVED.clear();
        REST.clear();
        SPLIT.clear();
        TORN.clear();
        Cab.forget();
        Alarm.forget();
    }

    private static final Map<UUID, Set<UUID>> SPLIT = new HashMap<>();

    static void add(TrainRec t) {
        CARS.put(t.train, t.train);
        for (UUID c : t.cars) CARS.put(c, t.train);
    }

    static void quit(TrainRec t) {
        CARS.values().removeIf(t.train::equals);
        FROZEN.remove(t.train);
        MOVED.remove(t.train);
        REST.remove(t.train);
        SPLIT.remove(t.train);
        TORN.remove(t.train);
        Litter.drop(t.train);
        Gauge.drop(t.train);
        Shunt.drop(t.train);
        Flip.drop(t.train);
        Cab.drop(t.train);
        Points.drop(t.train);
        Alarm.drop(t.train);
        Board.drop(t.train);
        Fuel.drop(t.train);
        Stock.drop(t.train);
    }

    static void drop(TrainRec t) {
        quit(t);
        if (data != null) data.times.forget(t.train.toString());
    }

    private static final Set<UUID> SHUT = new HashSet<>();
    private static final String LAME = "held:lame";

    static void started(MinecraftServer server) {
        startedAt = server.getTickCount();
        DispatchData data = DispatchData.get(server);
        for (TrainRec t : data.trains.values()) {
            add(t);
            FROZEN.add(t.train);
            ServerLevel level = level(server, t);
            if (level == null || t.chunks.length == 0) continue;
            Set<Long> c = new HashSet<>();
            for (long x : t.chunks) c.add(x);
            TrainChunks.hold(level, t.train, c);
        }
    }

    static MinecraftServer server() {
        return ServerLifecycleHooks.getCurrentServer();
    }

    static ServerLevel level(String dimension) {
        MinecraftServer s = server();
        return s == null ? null
                : s.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(dimension)));
    }

    static ServerLevel level(MinecraftServer server, TrainRec train) {
        return server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(train.dimension)));
    }

    static void tick(MinecraftServer server) {
        DispatchData d = data = DispatchData.get(server);
        now = server.getTickCount();
        clock = server.overworld().getGameTime();
        for (TrainRec t : d.trains.values()) {
            try {
                tick(server, d, t);
            } catch (RuntimeException e) {
                if (!t.trouble.equals("error")) LOG.error("Train {}: dispatcher error", t.name, e);
                t.trouble = "error";
            }
        }
        try {
            Dock.glide();
            Shafts.tick();
            Feed.tick(server, d);
            if (server.getTickCount() % 5 == 0) Dock.gate(server, d);
            Shunt.tick(server, d);
            Rescue.tick(server, d);
            Flip.tick(d);
            Control.tick(server, d);
            Sweep.tick(server, d);
            Shunter.tick(server, d);
            Litter.tick(server, d);
            Gauge.tick(server, d);
        } catch (RuntimeException e) {
            LOG.error("Track journal error, building it again", e);
            Control.rebuild();
        }
        Pointer.broken(server, d);
        Pointer.tick(server);
        if (now % 20 == 0) {
            Needs.tick(d);
            Wire.tick(server);
        }
        Chart.tick(server, d);
        Portrait.tick(server);
        Fleet.tick(server, d);
        Builder.tick(server, d);
        if (now % 20 == 0) {
            for (TrainRec t : d.trains.values()) Loco.label(Loco.train(t.train), t.name, describe(t));
        }
    }

    private static final Set<UUID> TORN = new HashSet<>();
    private static final double APART = 24;

    private static boolean torn(SableTrain car) {
        List<Vec3> w = Dock.wheels(car, new ArrayList<>());
        for (int i = 2; i < w.size(); i += 2) {
            if (w.get(i).distanceTo(w.get(i - 1)) > APART) return true;
        }
        return false;
    }

    private static void tick(MinecraftServer server, DispatchData data, TrainRec t) {
        SableTrain train = Loco.train(t.train);
        if (train == null) {
            t.trouble = starting() ? "loading" : "lost";
            keepSaved(server, t);
            return;
        }
        List<SableTrain> cars = SableScheduleRuntime.consistCars(train);
        boolean settling = now - startedAt < SETTLE;
        if ((now + Math.floorMod(t.train.hashCode(), 10)) % 10 == 0) {
            Set<Long> want = TrainChunks.wanted(train, cars);
            if (settling) {
                for (long c : t.chunks) want.add(c);
            }
            Stock.chunks(data, t, want);
            t.chunks = TrainChunks.hold(train.level(), t.train, want);
            Set<UUID> ids = new LinkedHashSet<>();
            for (SableTrain car : cars) ids.add(car.id());
            if (!settling) {
                if (ids.equals(t.cars) || Shunt.busy(t, ids) || Rescue.busy(t, ids) || Flip.busy(t, ids)) {
                    SPLIT.remove(t.train);
                } else {
                    SPLIT.put(t.train, ids);
                }
            }
            data.setDirty();
        }
        var sub = Loco.body(train);
        boolean whole = !settling && sub != null;
        for (SableTrain car : cars) whole &= !car.isGhost();
        if (!whole) {
            FROZEN.add(t.train);
            t.trouble = "loading";
            return;
        }
        if (train.isDerailed()) {
            t.trouble = "derailed";
            return;
        }

        if (SPLIT.containsKey(t.train)) {
            FROZEN.add(t.train);
            t.trouble = "split";
            return;
        }

        if ((now + 3) % 5 == 0) {
            if (torn(train)) {
                TORN.add(t.train);
            } else {
                TORN.remove(t.train);
            }
        }
        if (TORN.contains(t.train)) {
            FROZEN.add(t.train);
            t.trouble = "torn";
            return;
        }
        SableScheduleRuntime runtime = SableScheduleRuntime.forConsist(train);

        if (Control.placed(t.train) && !Shunt.braking(t) && !Flip.braking(t) && !Rescue.holds(t) && !Control.shared(t)
                || runtime != null && runtime.paused) {
            FROZEN.remove(t.train);
        } else {
            FROZEN.add(t.train);
        }
        if (now % 20 == 0 || t.trouble.equals("no_seat") || t.trouble.equals("no_driver")) {
            if (!Loco.ensureMachinist(train, sub)) {
                t.trouble = t.crewed ? "no_seat" : "no_driver";
                return;
            }
        }
        if (Loco.foreignSchedule(train)) {
            t.trouble = "foreign";
            return;
        }
        if (runtime != null && runtime.paused && !runtime.completed) {
            t.trouble = "player";
            return;
        }
        String held = runtime == null || runtime.heldReason() == null ? "" : String.valueOf(runtime.heldReason());
        t.trouble = held.isEmpty() || held.equals("no_rotation") && Cab.canStart(t, cars) ? "" : "held:" + held;
        if (Math.abs(train.speed()) > 0.001 || t.legs.isEmpty()
                || runtime != null && (runtime.heldAtSignal() || runtime.heldReason() != null)) {
            MOVED.put(t.train, now);
        } else {
            MOVED.putIfAbsent(t.train, now);
        }
        if (t.run == null && t.legs.isEmpty() && Math.abs(train.speed()) <= 0.001) {
            REST.putIfAbsent(t.train, now);
        } else {
            REST.remove(t.train);
        }
        Fuel.tick(data, t, cars, now);

        if (Cab.tick(t, train, sub, cars, now)) {
            FROZEN.add(t.train);
            MOVED.put(t.train, now);
        } else {
            Alarm.tick(t, train, cars, now);
        }
        Litter.watch(data, t, train, cars, now);
        if ((t.trouble.isEmpty() || t.trouble.equals("held:no_rotation")) && Cab.stranded(t)) {
            t.trouble = LAME;
        }

        if (now % 5 == 0) {
            if (Points.ahead(train)) {
                SHUT.remove(t.train);
            } else {
                SHUT.add(t.train);
            }
        }
        if (SHUT.contains(t.train)) {
            FROZEN.add(t.train);
            MOVED.put(t.train, now);
            if (t.trouble.isEmpty()) t.trouble = "points";
        }
        Gauge.watch(t, train, cars, !t.legs.isEmpty() && t.trouble.isEmpty() && !FROZEN.contains(t.train)
                && (runtime == null || !runtime.heldAtSignal()), now);
    }

    static void tell(SableTrain train, Component text) {
        if (Settings.on(Key.CHAT)) TrainStatusChat.cannotContinue(train, text);
    }

    public static boolean silent(SableTrain train) {
        return !Settings.on(Key.CHAT) && serves(train.id());
    }

    public static boolean quiet(SableTrain train) {
        UUID id = CARS.get(train.id());
        TrainRec t = id == null || data == null ? null : data.trains.get(id);
        return t != null && Cab.canStart(t, SableScheduleRuntime.consistCars(train));
    }

    static DispatchData data() {
        return data;
    }

    static void recar(TrainRec t, Set<UUID> cars) {
        t.cars = new LinkedHashSet<>(cars);
        SPLIT.remove(t.train);
        CARS.values().removeIf(t.train::equals);
        add(t);
    }

    static boolean stuck(TrainRec t) {
        return SPLIT.containsKey(t.train) || t.trouble.equals("player") || Cab.stranded(t);
    }

    static void accept(TrainRec t) {
        Set<UUID> ids = SPLIT.remove(t.train);
        if (ids != null) {
            t.cars = ids;
            CARS.values().removeIf(t.train::equals);
            add(t);
            Shunt.aboard(data, t);
            if (t.trouble.equals("split")) t.trouble = "";
            Control.rebuild();
        }
        Cab.accept(t);
        SableScheduleRuntime.resume(t.train);
    }

    private static void keepSaved(MinecraftServer server, TrainRec t) {
        ServerLevel level = level(server, t);
        if (level == null || server.getTickCount() % 20 != 0 || server.getTickCount() - startedAt > 1200) {
            return;
        }
        Set<Long> c = new HashSet<>();
        for (long x : t.chunks) c.add(x);
        TrainChunks.hold(level, t.train, c);
    }

    static String near(ServerPlayer player) {
        TrackMap m = Control.map();
        String r = "";
        double best = Double.MAX_VALUE;
        if (m != null) {
            for (var c : m.clusters) {
                for (var x : c.marks) {
                    if (x.station() != null) {
                        double q = c.seg.pos(x.at()).distanceToSqr(player.position());
                        if (q < best) {
                            best = q;
                            r = x.name();
                        }
                    }
                }
            }
        }
        return r;
    }

    static List<String> near(Vec3 p, double reach) {
        TrackMap m = Control.map();
        Map<String, Double> r = new HashMap<>();
        if (m != null) {
            for (var c : m.clusters) {
                for (var x : c.marks) {
                    if (x.station() != null) {
                        double q = Dock.along(c, p)[1], far = c.seg.pos(x.at()).distanceTo(p);
                        if (q <= reach) r.merge(x.name(), q + far / 1000, Math::min);
                    }
                }
            }
        } else {
            for (var g : Create.RAILWAYS.trackNetworks.values()) {
                for (var x : g.getPoints(EdgePointType.STATION)) {
                    if (x.blockEntityPos != null) {
                        double q = Vec3.atCenterOf(x.blockEntityPos).distanceTo(p);
                        if (q <= reach * 2) r.merge(x.name, q, Math::min);
                    }
                }
            }
        }
        List<String> l = new ArrayList<>(r.keySet());
        l.sort(Comparator.comparingDouble(r::get));
        return l;
    }

    static List<String> stations(UUID owner) {
        Set<String> r = new TreeSet<>();
        TrackMap m = Control.map();
        if (m != null) {
            for (var c : m.clusters) {
                if (Control.runs(owner, c.seg.graph.id)) {
                    for (var x : c.marks) {
                        if (x.station() != null) r.add(x.name());
                    }
                }
            }
        }
        return List.copyOf(r);
    }

    static boolean stationExists(String name) {
        for (var g : Create.RAILWAYS.trackNetworks.values()) {
            for (var st : g.getPoints(EdgePointType.STATION)) {
                if (st.name.equals(name)) return true;
            }
        }
        return false;
    }

    public static Component place(String s) {
        String key = own(s);
        if (key == null) return Component.literal(s);
        String by = s.substring(s.indexOf(')') + 1).trim();
        Component text = Component.translatable(key);
        return by.isEmpty() ? text : Component.translatable("kreiat_dispatch.place.near", text, by);
    }

    static String near(String s) {
        String by = own(s) == null ? "" : s.substring(s.indexOf(')') + 1).trim();
        return by.isEmpty() ? s : by;
    }

    public static Component brief(String s) {
        return own(s) == null ? Component.literal(s) : Component.translatable(own(s));
    }

    private static String own(String s) {
        String[][] own = {{"разъезд", "loop"}, {"петля", "turn"}, {"тупик", "stub"}};
        for (String[] x : own) {
            if (s.startsWith(x[0] + " (") && s.indexOf(')') > 0) return "kreiat_dispatch.place." + x[1];
        }
        return null;
    }

    static Component describe(TrainRec train) {
        String e = Cab.engine(train);
        if (e.equals("starting") && train.trouble.isEmpty()) {
            return Component.translatable("kreiat_dispatch.why.engine.starting");
        }
        Component text = state(train);
        return e.isEmpty() || e.equals("starting") ? text
                : Component.empty().append(text).append(Component.translatable("kreiat_dispatch.why.engine." + e));
    }

    private static Component state(TrainRec t) {
        String k = "kreiat_dispatch.why.";
        Run r = t.run;
        if (t.trouble.equals(LAME)) return Cab.why(t);
        if (t.trouble.equals("held:no_rotation") && Power.why(t) != null) return Power.why(t);
        if (t.trouble.startsWith("held:")) {
            return Component.translatable(k + "held",
                    Component.translatable("loconautics.schedule.hold." + t.trouble.substring(5)));
        }
        if (t.trouble.equals("split")) {
            return Component.translatable(k + "split", t.cars.size(), SPLIT.getOrDefault(t.train, Set.of()).size());
        }
        if (!t.trouble.isEmpty()) return Component.translatable(k + t.trouble);
        if (!t.where.isEmpty()) return Component.translatable(k + t.where);
        if (Control.shared(t)) return Component.translatable(k + "shared");
        Component helps = Rescue.state(t);
        if (helps != null) return helps;
        Component marshal = Shunter.state(t);
        if (marshal != null) return marshal;
        Component swap = Swap.state(t);
        if (swap != null) return swap;
        Component flip = Flip.state(t);
        if (flip != null) return flip;
        Component shunt = Shunt.state(t);
        if (shunt != null) return shunt;
        Component sort = Sort.state(t);
        if (sort != null) return sort;
        Component litter = Litter.state(t);
        if (litter != null) return litter;
        if (!t.legs.isEmpty()) {
            var st = Control.station(t.train, t.legs.get(t.legs.size() - 1).station());
            String at = st == null ? "?" : st.name;
            SableTrain train = Loco.train(t.train);
            SableScheduleRuntime runtime = train == null ? null : SableScheduleRuntime.forConsist(train);
            if (runtime != null && runtime.heldAtSignal()) {
                return Component.translatable(k + "signal", place(at));
            }
            Gauge.Snag snag = Gauge.snag(t);
            if (snag != null) return Component.translatable(k + "snag", snag.place(), snag.name());
            if (jammed(t)) return Component.translatable(k + "stuck");
            if (Control.backing(t)) return Component.translatable(k + "backing", place(at));
            if (r == null) return Component.translatable(k + "aside", place(at));
            if (!r.fuel.isEmpty()) {
                return with(r.back == null || r.back.home ? Component.translatable(k + "pump",
                        place(r.stops.get(r.stop))) : Component.translatable(k + "pump.then",
                        place(r.stops.get(r.stop)),
                        place(r.back.stops.get(r.back.stop))), "arrives", Board.arrival(t) - time());
            }
            boolean get = r.pick && r.ops.get(r.stop).startsWith("+");
            if (r.pick || r.then == 2) {
                return with(Component.translatable(k + (get ? "pick" : r.pick ? "swap" : "stow"),
                        get ? r.ops.get(r.stop).substring(1) : place(r.stops.get(r.stop))), "arrives",
                            Board.arrival(t) - time());
            }
            return Component.empty().append(with(r.stops.get(r.stop).equals(at) ? Component.translatable(k + "going",
                    place(at)) : Component.translatable(k + "via", place(r.stops.get(r.stop)),
                    place(at)), "arrives", Board.arrival(t) - time())).append(Stock.carries(t));
        }
        Component beyond = r == null ? t.lean ? Stock.beyond(data, t) : null : r.dry && !r.pump ? Stock.beyond(data, t)
                : null;
        if (beyond != null) return Component.translatable(k + "beyond", beyond);
        if (r == null) {
            return Component.translatable(k + (Stock.stranded(data, t) ? "stranded" : t.lean ? "lean" : "free"));
        }
        String at = r.stops.get(r.stop);
        if (r.dry) {
            return Component.translatable(k + (r.pump ? "thirsty" : "dry"), r.arrivedAt >= 0
                    || Control.cluster(t.at) == null ? place(at) : place(Control.cluster(t.at).place));
        }
        if (!r.fuel.isEmpty() && r.arrivedAt >= 0) {
            return Component.translatable(k + "refuels", place(at), fuel(t));
        }
        if (r.arrivedAt >= 0 && r.haul != null) return Stock.state(t, at);
        if (r.arrivedAt >= 0) {
            return Control.stays(t) && !r.go ? Component.translatable(k + "waiting", place(at))
                    : with(Component.translatable(k + "standing", place(at)), "leaves", r.every > 0 && r.stop == 0
                        && !r.go ? r.next - time() : -1);
        }
        if (Control.kept(t)) {
            return Component.translatable(k + "waiting",
                    place(r.stops.get((r.stop + r.stops.size() - 1) % r.stops.size())));
        }
        var why = Control.reason(t);

        if (why == null
                || why.why() == Journal.Why.BROKEN && why.other() == null && t.trouble.isEmpty() && !r.ops.isEmpty()) {
            return Component.translatable(k + "loading");
        }
        Component sweep = Sweep.state(t);
        if (sweep != null) return sweep;
        if (why.other() != null && why.other().startsWith("!")) {
            return Litter.shut(at, why.other().substring(1));
        }
        if ("=".equals(why.other())) return Component.translatable("kreiat_dispatch.state.long", place(at));
        if (why.other() != null && why.other().startsWith("#")) {
            return Component.translatable("kreiat_dispatch.shunt.shut", place(at), why.other().substring(1));
        }
        String other = why.other() == null || why.other().isEmpty() ? "" : name(why.other());
        String key = "kreiat_dispatch.reason." + why.why().name().toLowerCase(Locale.ROOT);
        return with(Component.translatable(k + "wait", place(at), other.isEmpty() ? Component.translatable(key)
                : Component.translatable(key + ".by", other)),
                "leaves",
                why.why() == Journal.Why.NO_WAY || why.why() == Journal.Why.BROKEN || why.why() == Journal.Why.SHUNTS
                    ? -1 : Board.departure(t) - time());
    }

    static long time() {
        return data == null ? 0 : clock;
    }

    private static Component with(Component text, String key, long ticks) {
        if (ticks == -1 || ticks < -1200) return text;
        return Component.empty().append(text).append(Component.translatable("kreiat_dispatch." + key, minutes(ticks)));
    }

    static long standLeft(TrainRec train) {
        Run r = train.run;
        return r == null || r.every <= 0 || r.stop != 0 || r.arrivedAt < 0 || r.go || train.hold ? -1
                : Math.max(0, r.next - time());
    }

    static Component fuel(TrainRec t) {
        var r = Component.empty();
        double trips = -1;
        List<Fuel.Tank> l = Fuel.tanks(t.train);
        if (l.isEmpty()) return r;
        Map<UUID, Integer> no = Loco.numbers(l.get(0).car());
        for (Fuel.Tank tank : l) {
            r.append(r.getSiblings().isEmpty() ? "" : ", ")
                    .append(Cab.name(no, tank.car(), true))
                    .append(" " + (tank.room() == 0 ? 0 : 100 * tank.now() / tank.room()) + "%");
            if (tank.trips() >= 0) trips = trips < 0 ? tank.trips() : Math.min(trips, tank.trips());
        }
        if (trips >= 0) r.append(Component.translatable("kreiat_dispatch.fuel.trips", (long) trips));
        return r;
    }

    static Component power(TrainRec t) {
        var r = Component.empty().append(Power.describe(t));
        double trips = -1;
        for (Fuel.Tank tank : Fuel.tanks(t.train)) {
            if (tank.trips() >= 0) trips = trips < 0 ? tank.trips() : Math.min(trips, tank.trips());
        }
        if (trips >= 0) r.append(Component.translatable("kreiat_dispatch.fuel.trips", (long) trips));
        return r;
    }

    static Component minutes(long ticks) {
        return ticks < 1200 ? Component.translatable("kreiat_dispatch.time.soon")
                : Component.translatable("kreiat_dispatch.time.min", Math.round(ticks / 1200.0));
    }

    static String name(String id) {
        if (id.startsWith("@")) return id.substring(1);
        try {
            TrainRec train = rec(UUID.fromString(id));
            return train == null ? "" : train.name;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    static void onTouch(PlayerInteractEvent.EntityInteractSpecific e) {
        boolean main = !e.getLevel().isClientSide && e.getHand() == InteractionHand.MAIN_HAND;
        if (main && !(e.getTarget() instanceof Machinist)
                && Guest.cap((ServerPlayer) e.getEntity(), e.getTarget(), e.getEntity().getMainHandItem())) {
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.SUCCESS);
            return;
        }
        if (!(e.getTarget() instanceof Machinist m)) {
            if (!main || !Desk.hire(e.getEntity(), e.getTarget())) return;
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.SUCCESS);

            var by = (ServerPlayer) e.getEntity();
            var hired = by.serverLevel().getEntitiesOfClass(Machinist.class, e.getTarget().getBoundingBox().inflate(2),
                    m -> m.outfit() == Machinist.DISPATCHER);
            hired.sort(Comparator.comparingDouble(m -> m.distanceToSqr(e.getTarget())));
            if (hired.isEmpty()) {
                Wire.open(by, null);
            } else {
                Desk.open(by, hired.get(0));
            }
            return;
        }
        e.setCanceled(true);
        e.setCancellationResult(InteractionResult.SUCCESS);
        if (!main) return;
        var p = (ServerPlayer) e.getEntity();
        if (m.outfit() == Machinist.DISPATCHER) {
            Desk.touch(p, m);
            return;
        }
        String who = m.getPersistentData().hasUUID("AdvTrain") ? "AdvTrain" : Loco.REST;
        if (!m.getPersistentData().hasUUID(who)) return;
        TrainRec train = rec(m.getPersistentData().getUUID(who));
        if (train == null || Guest.touch(p, train, m)) return;
        if (!train.owner.equals(p.getUUID())) {
            p.displayClientMessage(Component.translatable("kreiat_dispatch.map.train", train.ownerName), true);
            return;
        }

        if (p.isShiftKeyDown()) {
            p.displayClientMessage(Component.literal(train.name + ": ").append(describe(train)), true);
        } else {
            Wire.open(p, train);
        }
    }
}
