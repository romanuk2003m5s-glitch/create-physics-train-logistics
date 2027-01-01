package com.roma.kreiatdispatch;

import com.lycoris.loconautics.common.train.TrainStatusChat;
import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import kreiat.dispatch.core.*;
import kreiat.dispatch.core.Supply.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidUtil;

/**
 * Storages and cargo trips.
 */
final class Stock {
    private static final int EVERY = 100;
    private static final int PENALTY = 12000;
    private static final int DUE = 2400;
    static final Supply SUPPLY = new Supply();

    private static final class Job {
        final Run run;
        final int stop;
        final long start;
        final Set<UUID> cars, done = new HashSet<>();
        UUID car, last;
        Handling handling;
        long first = -1;
        boolean ordered;
        Map<String, Long> need = Map.of();
        final Map<String, Long> fed = new HashMap<>(), base = new HashMap<>(), had = new HashMap<>();

        Job(Run run, int stop, long start, Set<UUID> cars) {
            this.run = run;
            this.stop = stop;
            this.start = start;
            this.cars = cars;
        }
    }

    private static final Map<UUID, Job> JOBS = new HashMap<>();
    private static final Map<UUID, Run> SHORT = new HashMap<>();

    private static final class Fill {
        Run run;
        UUID car, pick;
        Handling handling;
        long best, start, gained;
        final Set<UUID> done = new HashSet<>();
    }

    private static final Map<UUID, Fill> FILLS = new HashMap<>();
    private static final double FULL = 0.95, LOW = 0.4;
    private static final double HUNGRY = 0.85;
    private static final double REST = 0.7;
    private static final int CALM = 120;
    private static final double SAFE = 0.3;
    private static final Map<UUID, List<Car>> CARS = new HashMap<>();
    private static final Map<String, Double> FAR = new HashMap<>();
    private static TrackMap known;

    record Car(SableTrain car, Cargo.Content content, boolean pipe, boolean chute, String load) {

        boolean mouth(String good) {
            return good.startsWith("fluid:") ? pipe : chute;
        }

        long room(String good) {
            Cargo.Content c = content;
            if (good.startsWith("fluid:")) {
                for (String g : c.goods().keySet()) {
                    if (g.startsWith("fluid:") && !g.equals(good)) return 0;
                }
                long n = c.fluidRoom() - c.count(good);
                return n * 50 < c.fluidRoom() ? 0 : n;
            }
            return (long) c.freeSlots() * stack(good);
        }

        boolean carries(String good) {
            return good.startsWith("fluid:") ? content.fluidRoom() > 0 : content.slots() > 0;
        }
    }

    static void forget() {
        RELAY.clear();
        GIVEN.clear();
        Dock.forget();
        Yard.forget();
        JOBS.clear();
        FILLS.clear();
        CARS.clear();
        FAR.clear();
        TOPPED.clear();
        known = null;
    }

    static void drop(UUID t) {
        RELAY.drop(t.toString());
        GIVEN.remove(t);
        Dock.drop(t);
        JOBS.remove(t);
        FILLS.remove(t);
        CARS.remove(t);
    }

    static int stack(String good) {
        return good.equals(Cargo.ALL) ? 64 : Math.max(1, BuiltInRegistries.ITEM.get(id(good)).getDefaultMaxStackSize());
    }

    private static ResourceLocation id(String good) {
        return ResourceLocation.parse(good.substring(good.indexOf(':') + 1));
    }

    static ItemStack icon(String good) {
        return good.equals(Cargo.ALL) ? new ItemStack(Items.CHEST) : new ItemStack(good.startsWith("fluid:")
                ? BuiltInRegistries.FLUID.get(id(good)).getBucket() : BuiltInRegistries.ITEM.get(id(good)));
    }

    private static boolean mixed(ShelfRec x) {
        BlockPos pos = x.point().dock;
        ServerLevel level = Service.level(x.dimension);
        if (pos == null || level == null || !x.shelf.good.startsWith("fluid:") || !level.isLoaded(pos)
                || level.getBlockEntity(pos) == null) {
            return false;
        }
        return Dock.odd(level.getBlockEntity(pos), x.shelf.good) != null;
    }

    static Component name(String good) {
        return good.equals(Cargo.ALL) ? Component.translatable("kreiat_dispatch.good.all") : good.startsWith("fluid:")
                ? BuiltInRegistries.FLUID.get(id(good)).getFluidType().getDescription()
                : BuiltInRegistries.ITEM.get(id(good)).getDescription();
    }

    static Component name(Haul haul) {
        return haul.also().isEmpty() ? name(haul.good())
                : Component.translatable("kreiat_dispatch.good.more", name(haul.good()), haul.also().size());
    }

    static Component amount(String good, long n) {
        return good.startsWith("fluid:") ? Component.translatable("kreiat_dispatch.buckets", n / 1000)
                : Component.literal(String.valueOf(n));
    }

    static void tick(MinecraftServer server, DispatchData data, Journal journal, TrackMap map, long now) {
        if (Service.now % EVERY != 0 || data.shelves.isEmpty()) return;
        for (ShelfRec x : List.copyOf(data.shelves)) {
            if (x.head == null) see(server, data, x, now);
        }
        if (journal == null || map == null) return;
        if (known != map) {
            known = map;
            FAR.clear();
        }
        for (TrainRec t : data.trains.values()) {
            if (Control.placed(t.train) && t.trouble.isEmpty() && t.where.isEmpty() && t.legs.isEmpty()
                    && !first(data, t, now)) {
                refuel(data, journal, map, t, now);
            }
        }
        List<Shelf> open = new ArrayList<>();
        for (ShelfRec x : data.shelves) {
            if (!x.fuel && x.plans() && now >= x.blockedUntil && map.place(x.shelf.place) != null
                    && data.shelf(x.shelf.place, x.shelf.good, UUID.fromString(x.shelf.owner), false,
                        x.shelf.role) == x) {
                open.add(x.shelf);
            }
        }
        List<Truck> trucks = new ArrayList<>();
        List<Haul> hauls = new ArrayList<>();
        for (TrainRec t : data.trains.values()) {
            Run on = t.run;
            while (on != null && on.haul == null && (!on.fuel.isEmpty() || on.tug != null || on.pick || on.sort)) {
                on = on.back;
            }

            if (lost(t, now)) {
                give(data, t, on);
                continue;
            }
            GIVEN.remove(t.train);
            if (on != null && on.haul != null) {
                Haul h = on.haul;
                int done = Math.max(0, on.stop - (h.from() == null ? 0 : 1));
                hauls.add(new Haul(h.train(), h.good(), h.from(),
                        h.drops().subList(Math.min(done, h.drops().size()), h.drops().size()), h.priority(),
                        done >= h.drops().size() ? Map.of() : h.also()));
            }
            if (!t.cargo) continue;
            look(t);
            List<Car> cars = CARS.getOrDefault(t.train, List.of());
            boolean free = t.run == null && !t.kind.equals("shunt") && !Rescue.due(t) && Control.placed(t.train)
                    && t.trouble.isEmpty() && t.where.isEmpty() && t.legs.isEmpty() && !t.hold && Fuel.ready(t)
                    && !Sweep.needed(data, t);
            Map<String, Long> aboard = new TreeMap<>();
            for (Car car : cars) car.content.goods().forEach((g, n) -> aboard.merge(g, n, Long::sum));

            long items = 0;
            for (Car car : cars) items += car.content.count(Cargo.ALL);
            Map<String, Long> cargo = new LinkedHashMap<>(aboard);
            if (items > 0) cargo.put(Cargo.ALL, items);
            trucks.add(new Truck(t.train.toString(), t.owner.toString(), heavy(t), free, t.at, cargo,
                    new Supply.Load() {

                public long room(String g, List<String> p) {
                    long n = 0;
                    for (Car car : working(cars, g, true)) {
                        if (serves(data, map, t, car, g, p)) n += car.room(g);
                    }
                    return n;
                }

                public long aboard(String g, List<String> p) {
                    long n = 0;
                    for (Car car : working(cars, g, false)) {
                        if (serves(data, map, t, car, g, p)) n += car.content.count(g);
                    }
                    return n;
                }

                public int suit(String g, List<String> p) {
                    for (Car car : working(cars, g, true)) {
                        if (Purpose.meant(car.load, g) && serves(data, map, t, car, g, p)) return 0;
                    }
                    return 1;
                }
            }));
        }
        for (ShelfRec x : data.shelves) reach(data, map, x);

        Shunter.swap(data, open, hauls, SUPPLY.low);
        trucks.removeIf(x -> {
            TrainRec t = data.trains.get(UUID.fromString(x.train()));
            return t != null && t.run != null && t.run.pick;
        });
        List<Haul> fresh = SUPPLY.plan(open, trucks, hauls,
                (train, from, to) -> blocks(data, journal, map, train, from, to));
        for (Haul h : fresh) {
            TrainRec t = data.trains.get(UUID.fromString(h.train()));
            double way = h.from() == null ? 0 : blocks(data, t, t.at, h.from());

            String at = h.from() == null ? t.at : h.from();
            for (Drop drop : h.drops()) {
                way += blocks(data, t, at, drop.place());
                at = drop.place();
            }
            double pump = Double.POSITIVE_INFINITY;
            for (ShelfRec x : data.shelves) {
                if (x.fuel && x.shelf.owner.equals(t.owner.toString()) && map.place(x.shelf.place) != null) {
                    pump = Math.min(pump, blocks(data, t, at, x.shelf.place));
                }
            }
            if (pump < 1e9) way += pump;
            boolean lean = t.lean;
            if (t.lean = Fuel.below(t, HUNGRY) && !Fuel.lasts(data, t, way, h.drops().size() + 1, false)
                    && pump(data, t, h.from() == null ? at : h.from(), HUNGRY, now) == null
                    && (Fuel.below(t, SAFE) || !Fuel.lasts(data, t, way, 0, true))) {
                if (!lean) {
                    Service.LOG.info("Train {}: not enough fuel for a trip of {} blocks", t.name, Math.round(way));
                }
                continue;
            }
            Run r = new Run();
            r.owner = t.owner;
            r.haul = h;
            if (h.from() != null) r.stops.add(h.from());
            for (Drop drop : h.drops()) r.stops.add(drop.place());
            t.run = r;
            Service.LOG.info("Train {}: carrying {} from '{}' to {}", t.name, h.goods(), h.from() == null ? "wagon"
                    : h.from(), h.drops());
            data.setDirty();
            Control.begin(data, t);
        }

        hauls.addAll(fresh);
        Shunter.fill(data, open, hauls, now);
        Yard.tick(data, map, open, hauls, SUPPLY.low, SUPPLY.far, now);

        for (TrainRec t : data.trains.values()) {
            if (t.run == null && Control.placed(t.train) && t.trouble.isEmpty() && t.where.isEmpty()
                    && t.legs.isEmpty()) {
                refuel(data, journal, map, t, now);
            }
        }
    }

    static boolean lost(TrainRec t, long now) {
        return RELAY.over(t.train.toString(), broken(t), Rescue.helped(t) || t.trouble.equals("player")
                || t.trouble.equals("foreign"), now);
    }

    private static final Supply.Relay RELAY = new Supply.Relay();
    private static final Set<UUID> GIVEN = new HashSet<>();

    private static boolean broken(TrainRec train) {
        return !train.trouble.isEmpty() && !train.trouble.equals("loading") || !train.where.isEmpty()
                || Cab.stranded(train) || Service.jammed(train)
                || train.run != null && train.run.dry && !train.run.pump && train.legs.isEmpty();
    }

    private static void give(DispatchData data, TrainRec t, Run on) {
        if (on == null || on.haul == null || !GIVEN.add(t.train)) return;
        boolean empty = on.haul.from() != null && on.stop == 0;
        if (empty) {
            for (Car car : cars(t)) {
                for (String g : on.haul.goods().keySet()) empty &= car.content.count(g) == 0;
            }
        }
        Service.LOG.info("Train {}: broken down, others will carry {} from '{}'", t.name, on.haul.goods(),
                on.haul.from() == null ? "wagon" : on.haul.from());
        if (!empty) return;
        if (t.run == on) {
            t.run = null;
        } else if (!t.run.fuel.isEmpty() && t.run.back == on) {
            t.run.back = null;
        } else {
            return;
        }
        data.setDirty();
        Control.rebuild();
    }

    private static boolean first(DispatchData data, TrainRec train, long now) {
        if (train.run != null || !train.cargo || train.lean || !Fuel.ready(train)) return false;
        for (ShelfRec x : data.shelves) {
            if (!x.fuel && x.plans() && x.shelf.role == Role.STORE && now >= x.blockedUntil
                    && x.shelf.owner.equals(train.owner.toString()) && x.shelf.have * 4 < x.shelf.target) {
                return true;
            }
        }
        return false;
    }

    static long pours(DispatchData data, String place, String good, boolean load, long amount) {
        String k = pour(place, good, load);
        return data.times.count(k) == 0 ? SUPPLY.handling : Math.round(200 + amount * data.times.get(k, 0));
    }

    private static String pour(String place, String good, boolean load) {
        return "|pour|" + place + "|" + good + (load ? "|in" : "|out");
    }

    static long stands(DispatchData data, Run run, int n) {
        Haul h = run.haul;
        boolean load = h.from() != null && n == 0;
        return pours(data, run.stops.get(n), h.good(), load, load || !h.also().isEmpty() ? h.total()
                : h.drops().get(n - (h.from() == null ? 0 : 1)).amount());
    }

    static long acts(DispatchData data, TrainRec train, Run run, int n) {
        String a = run.acts.get(n), good = Build.good(a);
        boolean load = a.startsWith("in:");
        if (!load && !a.startsWith("out:")) return 0;
        Set<UUID> want = Build.cars(a);
        long all = 0;
        for (Car c : cars(train)) {
            if (want.contains(c.car.id())) {
                all += good.isEmpty() ? 0 : load ? c.room(good) : c.content.count(good);
            }
        }
        return all == 0 ? SUPPLY.handling : pours(data, run.stops.get(n), good, load, all);
    }

    static Component[] type(TrainRec train) {
        List<Car> l = cars(train);
        int all = l.isEmpty() ? train.cars.size() : l.size(), pull = 0, tanks = 0, boxes = 0;
        for (Car car : l) {
            if (car.content.fuel() >= 0) {
                pull++;
            } else if (car.content.slots() > 0) {
                boxes++;
            } else if (car.content.fluidRoom() > 0) tanks++;
        }
        String k = "kreiat_dispatch.type.";
        Component name = Component.translatable(k + (all <= 1 ? "loco" : tanks > 0 && boxes == 0 ? "tank"
                : tanks + boxes > 0 ? "cargo" : "plain"), all);
        var parts = Component.empty();
        int[] n = {pull, tanks, boxes, Math.max(0, all - pull - tanks - boxes)};
        String[] w = {"pull", "tanks", "boxes", "other"};
        for (int i = 0; i < 4; i++) {
            if (n[i] > 0 && all > 1) {
                parts.append(Component.literal(parts.getSiblings().isEmpty() ? ""
                        : ", ")).append(Component.translatable(k + w[i], n[i]));
            }
        }
        return new Component[] {train.kind.equals("auto") ? name : Component.empty()
                .append(Component.translatable("kreiat_dispatch.kind." + train.kind))
                .append(", ")
                .append(name), parts};
    }

    static boolean heavy(TrainRec train) {
        return train.kind.equals("heavy") || train.kind.equals("auto") && train.length >= Control.HEAVY;
    }

    static double blocks(DispatchData data, TrainRec t, String from, String to) {
        return Control.journal() == null || Control.map() == null || !Control.placed(t.train) ? Double.POSITIVE_INFINITY
                : blocks(data, Control.journal(), Control.map(), t.train.toString(), from, to);
    }

    private static double blocks(DispatchData data, Journal journal, TrackMap map, String train, String from,
            String to) {
        TrainRec t = data.trains.get(UUID.fromString(train));
        return FAR.computeIfAbsent(Math.round(t.length) + "|" + Loco.twoCabs(Loco.train(t.train)) + "|" + from + ">"
                + to, k -> journal.between(train, berths(map, from), berths(map, to)));
    }

    private static Set<Integer> berths(TrackMap map, String x) {
        for (Net.Berth berth : map.net.berths) {
            if (berth.name().equals(x)) return Set.of(berth.idx());
        }
        String p = map.place(x);
        return p == null ? Set.of() : map.net.place(p);
    }

    private static List<Car> open(List<Car> cars, String good) {
        List<Car> r = new ArrayList<>(), any = new ArrayList<>();
        for (Car car : cars) {
            if (Purpose.takes(car.load, good)) {
                r.add(car);
                if (Purpose.plain(car.load) && car.carries(good)) any.add(car);
            }
        }
        return good.equals(Cargo.ALL) && !any.isEmpty() ? any : r;
    }

    static List<Car> working(List<Car> cars, String good, boolean load) {
        List<Car> r = new ArrayList<>();
        if (load) cars = open(cars, good);
        boolean mouths = false;
        for (Car car : cars) mouths |= car.carries(good) && car.mouth(good);
        for (int i = 0; i < 4; i++) {
            for (Car car : cars) {
                boolean has = car.content.count(good) > 0;
                if (!car.carries(good) || (load ? car.room(good) <= 0 : !has)
                        || i != (has ? 0 : car.content.fuel() >= 0 ? 3 : Purpose.meant(car.load, good) ? 1 : 2)
                        || mouths && !car.mouth(good)) {
                    continue;
                }
                if (i < 3 || r.isEmpty()) r.add(car);
            }
        }
        return r;
    }

    static List<SableTrain> choices(DispatchData data, TrainRec train, Run run, int n) {
        List<SableTrain> fit = fit(data, train, run, n);
        if (!fit.isEmpty()) return fit;
        List<SableTrain> all = new ArrayList<>();
        for (String g : run.haul.goods().keySet()) {
            for (Car c : working(cars(train, run), g, run.haul.from() != null && n == 0)) {
                if (!all.contains(c.car)) all.add(c.car);
            }
        }
        return all;
    }

    private static List<SableTrain> fit(DispatchData data, TrainRec train, Run run, int n) {
        boolean load = run.haul.from() != null && n == 0;
        List<SableTrain> fit = new ArrayList<>();
        for (String g : run.haul.goods().keySet()) {
            for (Car c : working(cars(train, run), g, load)) {
                if (!fit.contains(c.car) && serves(data, Control.map(), train, c, g, stops(run, n, load))) {
                    fit.add(c.car);
                }
            }
        }
        return fit;
    }

    private static List<String> stops(Run run, int n, boolean load) {
        if (!load) return List.of(run.stops.get(n));
        List<String> l = new ArrayList<>(run.stops);
        if (run.act) {
            for (Drop drop : run.haul.drops()) l.add(drop.place());
        }
        return l;
    }

    private static Collection<Car> union(List<Car> cars, String good) {
        Set<Car> r = new LinkedHashSet<>(working(cars, good, false));
        r.addAll(working(cars, good, true));
        return r;
    }

    private static void reach(DispatchData data, TrackMap map, ShelfRec x) {
        if (!Dock.beside(map, x)) {
            x.problem = "aside";
            return;
        }
        if (x.problem.equals("aside")) x.problem = "";
        if (x.head != null && x.shelf.role == Role.SOURCE) return;
        boolean any = false, ok = false, shy = false, fits = false;
        String off = "";
        for (TrainRec t : data.trains.values()) {
            if (t.cargo && t.owner.toString().equals(x.shelf.owner)) {
                Collection<Car> all = union(CARS.getOrDefault(t.train, List.of()), x.shelf.good);
                for (Car c : CARS.getOrDefault(t.train, List.of())) {
                    if (c.carries(x.shelf.good)) {
                        if (Purpose.takes(c.load, x.shelf.good)) {
                            fits = true;
                        } else {
                            shy = true;
                        }
                    }
                }
                List<SableTrain> who = new ArrayList<>();
                for (Car c : all) who.add(c.car);

                if (x.fuel) {
                    who.clear();
                    for (Fuel.Tank tank : Fuel.tanks(t.train)) who.add(tank.car());
                }
                for (SableTrain c : who) {
                    any = true;
                    if (Dock.reaches(map, t, x, c)) {
                        ok = true;
                    } else if (off.isEmpty()) off = Dock.why(map, t, x, c);
                }
            }
        }
        String apart = null;
        if (ok && !x.fuel && x.shelf.role == Role.STORE) {
            if (x.plans()) {
                for (ShelfRec from : data.shelves) {
                    if (from.shelf.role == Role.SOURCE && from.shelf.good.equals(x.shelf.good)
                            && from.shelf.owner.equals(x.shelf.owner)) {
                        boolean both = false;
                        for (TrainRec t : data.trains.values()) {
                            if (t.cargo && t.owner.toString().equals(x.shelf.owner)) {
                                for (Car c : union(CARS.getOrDefault(t.train, List.of()), x.shelf.good)) {
                                    both |= serves(data, map, t, c, x.shelf.good,
                                            List.of(from.shelf.place, x.shelf.place));
                                }
                            }
                        }
                        if (both) {
                            apart = null;
                            break;
                        }
                        apart = from.shelf.place;
                    }
                }
            }
        }
        if (x.head != null && !Feed.offered(data, x)) {
            x.problem = "nosource";
        } else if (apart != null) {
            x.problem = "apart:" + apart;
        } else if (!any && shy && !fits && !x.fuel) {
            x.problem = "purpose";
        } else if (any && !ok) {
            x.problem = off.isEmpty() ? "reach" : off;
        } else if (Set.of("reach", "side", "far", "near", "kind").contains(x.problem) || x.problem.equals("nosource")
                || x.problem.equals("purpose") || x.problem.contains(":")) {
            x.problem = "";
        }
    }

    private static boolean serves(DispatchData data, TrackMap map, TrainRec train, Car c, String good,
            List<String> places) {
        for (String p : places) {
            for (Role role : Role.values()) {
                if (!Dock.reaches(map, train, data.takes(p, good, train.owner, role), c.car)) return false;
            }
        }
        return true;
    }

    private static void look(TrainRec t) {
        SableTrain x = Loco.train(t.train);
        if (x == null) return;
        List<Car> r = new ArrayList<>();
        Map<UUID, Integer> no = Loco.numbers(x);
        for (SableTrain c : SableScheduleRuntime.consistCars(x)) {
            if (Rescue.helper(c.id())) continue;
            var sub = Loco.body(c);
            if (sub == null) return;
            if (t.cargo && Cargo.mend(sub) > 0) {
                Service.LOG.info("Train {}: rebuilt the tank of wagon {}", t.name,
                        no.getOrDefault(c.car().subLevelId(), 0));
            }
            r.add(new Car(c, Fleet.use(c.id()) ? Fleet.cargo(c)
                    : Cargo.NONE, Dock.mouths(c, true), Dock.mouths(c, false), Fleet.load(c.id())));
        }
        r.sort(Comparator.comparingInt(c -> no.getOrDefault(c.car.car().subLevelId(), 99)));
        CARS.put(t.train, r);
    }

    static boolean busy(TrainRec t) {
        Job job = JOBS.get(t.train);
        Fill fill = FILLS.get(t.train);
        return t.run != null && (job != null && job.run == t.run && job.stop == t.run.stop && job.car != null
                || fill != null && fill.run == t.run && fill.car != null);
    }

    static List<Car> cars(TrainRec t) {
        look(t);
        return CARS.getOrDefault(t.train, List.of());
    }

    private static List<Car> cars(TrainRec train, Run run) {
        return run.only.isEmpty() ? cars(train)
                : cars(train).stream().filter(c -> run.only.contains(c.car.id())).toList();
    }

    static boolean pending(TrainRec train, Run r, int n) {
        return train.run == r && n == r.stop && n < r.acts.size() && !r.acts.get(n).isEmpty() && !r.acted.equals("*")
                && r.arrivedAt < 0;
    }

    static boolean act(DispatchData data, TrainRec t) {
        Run r = t.run;
        if (r == null || r.stop >= r.stops.size() || !pending(t, r, r.stop) || !t.legs.isEmpty()
                || !Control.placed(t.train) || !t.trouble.isEmpty() || Rescue.due(t) || Rescue.fetching(t)) {
            return false;
        }
        int n = r.stop;
        boolean load = r.acts.get(n).startsWith("in:");
        String place = r.stops.get(n), to = "", good = null;
        for (int i = n + 1; load && to.isEmpty() && i < r.acts.size(); i++) {
            if (r.acts.get(i).startsWith("out:")) to = r.stops.get(i);
        }
        Set<UUID> want = Build.cars(r.acts.get(n));
        String just = Build.good(r.acts.get(n));
        Set<String> did = new HashSet<>(List.of(r.acted.split(";")));
        List<Car> all = cars(t), take = new ArrayList<>();
        boolean far = false;
        if (all.isEmpty()) return false;
        for (Car c : all) {
            if (want.contains(c.car.id())) {
                String g = load ? gets(data, t, place, c, did, just) : gives(data, t, place, c, did, just);
                if (g == null || good != null && !g.equals(good)) continue;

                ShelfRec at = data.takes(place, g, t.owner, load ? Role.SOURCE : Role.STORE);
                if (at != null && !Dock.beside(Control.map(), at) || !Dock.reaches(Control.map(), t, at, c.car)) {
                    far = true;
                    continue;
                }
                good = g;
                take.add(c);
            }
        }
        if (good == null) {
            if (r.acted.isEmpty()) {
                Service.LOG.info("Train {}: at '{}' the chosen wagons {} {}", t.name, place, far
                        ? "do not reach the point to" : "have nothing to", load ? "load" : "unload");
                TrainStatusChat.cannotContinue(Loco.train(t.train),
                        Component.translatable("kreiat_dispatch.build.nothing." + (far ? "far" : load ? "in" : "out"),
                            t.name, place));
            }

            if (!load && !far && r.acted.isEmpty() && (n >= r.ops.size() || r.ops.get(n).isEmpty()) && all.stream()
                    .filter(c -> want.contains(c.car.id()))
                    .allMatch(c -> c.content.goods().values().stream().allMatch(v -> v <= 0))) {
                Service.LOG.info("Train {}: the wagons are empty, skipping '{}'", t.name, place);
                r.acted = "";
                r.did = 0;
                r.looked = "";
                r.vain = r.acts.subList(0, n).stream().noneMatch(x -> x.startsWith("out:"));
                data.setDirty();
                Control.passed(data, t, r, n);
                return true;
            }
            r.acted = "*";
            data.setDirty();
            return false;
        }
        long n0 = 0, room = 0;
        for (Car c : take) {
            n0 += c.content.count(good);
            room += c.room(good);
        }
        ShelfRec x = data.takes(place, good, t.owner, load ? Role.SOURCE : Role.STORE);
        Run q = new Run();
        q.owner = t.owner;
        q.act = true;
        q.stops.add(place);
        for (Car c : take) q.only.add(c.car.id());
        q.haul = new Haul(t.train.toString(), good, load ? place : null,
                List.of(new Drop(load ? to : place, load ? n0 + Math.min(room, x.shelf.have) : n0)), Journal.NORMAL);
        q.back = r;
        t.run = q;
        Service.LOG.info("Train {}: {} at '{}' {} {}, {} wagons", t.name, load ? "load"
                : "unload", place, q.haul.amount(), good, take.size());
        data.setDirty();
        return true;
    }

    static void acted(Run run) {
        if (run.back == null || run.back.acted.equals("*")) return;
        StringBuilder text = new StringBuilder(run.back.acted);
        for (UUID u : run.only) text.append(u).append('|').append(run.haul.good()).append(';');
        run.back.acted = text.toString();
    }

    private static String gets(DispatchData data, TrainRec train, String place, Car c, Set<String> did, String just) {
        for (String s : did) {
            if (s.startsWith(c.car.id() + "|")) return null;
        }
        String best = null;
        double top = -1;
        for (ShelfRec x : data.shelves) {
            if (!x.fuel && x.plans() && x.shelf.role == Role.SOURCE && x.shelf.place.equals(place)
                    && x.shelf.owner.equals(train.owner.toString()) && x.shelf.have > 0) {
                String g = x.shelf.good;
                if (!just.isEmpty() && !just.equals(g) && !g.equals(Cargo.ALL)) continue;
                if (!c.carries(g) || c.room(g) <= 0 || !Purpose.takes(c.load, g)
                        || !Dock.reaches(Control.map(), train, x, c.car)) {
                    continue;
                }
                double v = (c.content.count(g) > 0 ? 8 : 0) + (c.mouth(g) ? 4 : 0) + (Purpose.meant(c.load, g) ? 2 : 0)
                        + x.shelf.have / (x.shelf.have + 1000.0);
                if (v > top) {
                    top = v;
                    best = g;
                }
            }
        }
        return best;
    }

    private static String gives(DispatchData data, TrainRec train, String place, Car c, Set<String> did, String just) {
        String best = null;
        long top = 0;
        for (var e : c.content.goods().entrySet()) {
            if (e.getValue() > top && (just.isEmpty() || just.equals(e.getKey()) || just.equals(Cargo.ALL))
                    && !did.contains(c.car.id() + "|" + e.getKey())) {
                ShelfRec shelf = data.takes(place, e.getKey(), train.owner, Role.STORE);
                if (shelf != null && Dock.reaches(Control.map(), train, shelf, c.car)) {
                    top = e.getValue();
                    best = e.getKey();
                }
            }
        }
        return best;
    }

    private static void see(MinecraftServer server, DispatchData data, ShelfRec x, long now) {
        ServerLevel level =
                server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(x.dimension)));
        if (level == null) return;
        List<BlockEntity> all = new ArrayList<>();

        for (BlockPos pos : x.blocks) {
            if (!level.isLoaded(pos)) return;
            BlockEntity be = level.getBlockEntity(pos);
            if (be != null) all.add(be);
        }
        x.missing = all.size() < x.blocks.size();
        if (all.isEmpty()) return;
        Cargo.Content c = Feed.content(level, all);
        if (c == null) return;
        String g = x.shelf.good;
        long have = c.count(g), room;
        if (g.startsWith("fluid:")) {
            long other = 0;
            for (var e : c.goods().entrySet()) {
                if (e.getKey().startsWith("fluid:")) other += e.getValue();
            }
            room = c.fluidRoom() - other;
        } else {
            room = (long) c.freeSlots() * stack(g);
        }
        if (x.dockSet && x.dock != null && Dock.gone(level, x)) x.dockSet = false;
        if (!x.dockSet && Control.map() != null && Service.now % (EVERY * 3) == 0 && Dock.gone(level, x)) {
            x.dock = Dock.find(level, Control.map(), x);
        }
        if (x.items()) {
            Feed.split(data, level, x, c, now);
            have = x.shelf.role == Role.SOURCE ? Feed.offers(level, x, c) : x.due(have, now);
        }
        x.shelf.see(have, room, serving(data, x), now);
        data.setDirty();
    }

    static boolean serving(DispatchData data, ShelfRec x) {
        for (TrainRec train : data.trains.values()) {
            if (train.run != null && train.run.haul != null && train.run.arrivedAt >= 0
                    && train.run.stops.get(train.run.stop).equals(x.shelf.place)) {
                var g = train.run.haul.goods();
                if (g.containsKey(x.shelf.good) || x.items() && (g.containsKey(Cargo.ALL)
                        || x.shelf.good.equals(Cargo.ALL)
                            && g.keySet().stream().anyMatch(k -> k.startsWith("item:")))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<ShelfRec> pumps(DispatchData data, TrainRec t, double part, long now) {
        List<ShelfRec> r = new ArrayList<>();
        TrackMap map = Control.map();
        for (ShelfRec x : data.shelves) {
            if (x.fuel && x.shelf.have > 0 && now >= x.blockedUntil && x.shelf.owner.equals(t.owner.toString())
                    && map.place(x.shelf.place) != null
                    && Fuel.tanks(t.train)
                        .stream()
                        .anyMatch(q -> q.now() < part * q.room() && Dock.reaches(map, t, x, q.car()))) {
                r.add(x);
            }
        }
        return r;
    }

    private static ShelfRec pump(DispatchData data, TrainRec train, String next, double part, long now) {
        return pump(data, train, train.at, next, part, now);
    }

    private static ShelfRec pump(DispatchData data, TrainRec train, String from, String next, double part, long now) {
        ShelfRec best = null;
        double near = 1e9;
        for (ShelfRec x : pumps(data, train, part, now)) {
            double there = blocks(data, train, from, x.shelf.place),
                    way = there + (next == null || map(next) == null ? 0 : blocks(data, train, x.shelf.place, next));
            if (way < near && (Fuel.lasts(data, train, there, 1, true) || !Fuel.below(train, SAFE))) {
                near = way;
                best = x;
            }
        }
        return best;
    }

    static boolean dry(DispatchData data, TrainRec train, double blocks, int stops) {
        return !Fuel.lasts(data, train, blocks, stops, false)
                && pump(data, train, null, HUNGRY, Service.time()) == null;
    }

    private record Spent(long at, boolean yes) {}

    private static final Map<UUID, Spent> SPENT = new HashMap<>();

    static boolean spent(DispatchData data, TrainRec t) {
        if (!t.legs.isEmpty() || Control.map() == null || !Control.placed(t.train)) {
            SPENT.remove(t.train);
            return false;
        }
        Spent s = SPENT.get(t.train);
        if (s != null && Service.now - s.at < 40 && Service.now >= s.at) return s.yes;
        boolean yes = false;
        int b = Control.map().berth(t.at);
        if (b >= 0 && Fuel.below(t, SAFE)) {
            double far = 0;
            for (Net.Leg leg : Control.map().net.legs) {
                if (leg.from() == b && !leg.pull()) far = Math.max(far, leg.length());
            }
            yes = !Fuel.lasts(data, t, far, 1, true) && pump(data, t, null, HUNGRY, Service.time()) == null;
        }
        if (yes && (s == null || !s.yes)) {
            Service.LOG.info("Train {}: not enough fuel even for the next station, staying here", t.name);
        }
        SPENT.put(t.train, new Spent(Service.now, yes));
        return yes;
    }

    private static String map(String station) {
        return Control.map() == null ? null : Control.map().place(station);
    }

    static boolean onward(DispatchData data, TrainRec train, Run run) {
        run.pump = false;
        if (Control.journal() == null || Control.map() == null) return true;
        String to = run.stops.get(run.stop);
        double way = blocks(data, train, train.at, to);

        if (way < 1 || way >= 1e9) return true;
        if (!Fuel.below(train, HUNGRY)) return true;
        long now = Service.time();

        List<String> l = ahead(run);
        double on = 0, near = 1e9;
        String last = to;
        for (String s : l) {
            double q = blocks(data, train, last, s);
            if (q < 1e9) on += q;
            last = s;
        }
        for (ShelfRec x : pumps(data, train, 2, now)) {
            near = Math.min(near, blocks(data, train, last, x.shelf.place));
        }

        boolean first = Sweep.before(data, train, run);
        if (first) {
            near = 1e9;
            for (ShelfRec x : pumps(data, train, 2, now)) {
                near = Math.min(near, blocks(data, train, to, x.shelf.place));
            }
            if (Fuel.lasts(data, train, Math.max(way, road(train, List.of(to))) + (near < 1e9 ? near : 0), 1, true)) {
                return true;
            }
        }
        if (near < 1e9) on += near;

        List<String> all = new ArrayList<>(l);
        all.add(0, to);
        if (Fuel.lasts(data, train, Math.max(way + on, road(train, all) + (near < 1e9 ? near : 0)), l.size() + 1,
                false)) {
            return true;
        }

        boolean asked = false;
        for (Run q = run.back; q != null && first; q = q.back) asked |= !q.fuel.isEmpty();
        if (!asked && pump(data, train, to, HUNGRY, now) != null) {
            run.pump = true;
            return false;
        }
        return !Fuel.below(train, SAFE) || Fuel.lasts(data, train, way, 0, true);
    }

    private static double road(TrainRec train, List<String> to) {
        return Control.road(train, to.stream().map(s -> berths(Control.map(), s)).filter(s -> !s.isEmpty()).toList());
    }

    private static List<String> ahead(Run run) {
        List<String> l = new ArrayList<>(run.stops.subList(Math.min(run.stop + 1, run.stops.size()), run.stops.size()));
        if (run.every > 0 || run.left > 1) l.add(run.stops.get(0));
        for (Run q = run; q.back != null && (q.pick || q.act || q.sort) && l.size() < 20;) {
            q = q.back;
            l.addAll(q.stops.subList(Math.min(q.stop, q.stops.size()), q.stops.size()));
        }
        return l;
    }

    static boolean reaches(DispatchData data, TrainRec t, Run run, String end) {
        if (Control.journal() == null || Control.map() == null || !Fuel.below(t, HUNGRY)) return true;
        String to = run.stops.get(run.stop);
        SableTrain car = Loco.train(t.train);
        double way = blocks(data, t, end, to);
        if (car == null || way < 1 || way >= 1e9) return true;
        way = Math.max(way, road(t, List.of(to)));
        List<Vec3> l = Points.line(car);
        for (int i = 1; i < l.size(); i++) way += l.get(i).distanceTo(l.get(i - 1));
        long now = Service.time();

        double near = 1e9;
        for (ShelfRec q : pumps(data, t, 2, now)) near = Math.min(near, blocks(data, t, to, q.shelf.place));
        return Fuel.lasts(data, t, way + (near < 1e9 ? near : 0), near < 1e9 && near >= 1 ? 2 : 0, true)
                || pump(data, t, end, to, HUNGRY, now) == null;
    }

    static Component beyond(DispatchData data, TrainRec t) {
        TrackMap map = Control.map();
        SableTrain x = Loco.train(t.train);
        if (map == null || x == null) return null;
        List<ShelfRec> l = data.shelves.stream()
                .filter(q -> q.fuel && q.shelf.have > 0 && q.shelf.owner.equals(t.owner.toString())
                    && map.place(q.shelf.place) != null)
                .toList();
        if (!l.isEmpty()) {
            for (Fuel.Tank tank : Fuel.tanks(t.train)) {
                if (tank.now() < LOW * tank.room() && l.stream().noneMatch(s -> Dock.reaches(map, t, s, tank.car()))) {
                    return Cab.name(Loco.numbers(x), tank.car(), true);
                }
            }
        }
        return null;
    }

    static boolean stranded(DispatchData data, TrainRec t) {
        long now = Service.time();
        return t.run == null && t.cargo && Control.placed(t.train) && Control.map() != null && Control.journal() != null
                && Fuel.below(t, LOW) && !pumps(data, t, HUNGRY, now).isEmpty()
                && pump(data, t, null, HUNGRY, now) == null;
    }

    private static boolean low(DispatchData data, TrainRec train, long now) {
        if (!Fuel.below(train, REST)) return false;

        if (!Fuel.measured(data, train)) return Fuel.below(train, LOW);
        double near = 1e9, work = 0;
        for (ShelfRec x : pumps(data, train, FULL, now)) {
            near = Math.min(near, blocks(data, train, train.at, x.shelf.place));
        }
        if (near >= 1e9) return false;
        for (TrackMap.Cluster track : Control.map().clusters) {
            if (track.marks.stream().anyMatch(m -> m.station() != null)) {
                double q = blocks(data, train, train.at, track.place);
                if (q < 1e9) work = Math.max(work, q);
            }
        }
        return !Fuel.lasts(data, train, work + near, 2, false);
    }

    private static final Set<UUID> TOPPED = new HashSet<>();

    static void worked(TrainRec t) {
        TOPPED.remove(t.train);
    }

    static boolean thirsty(DispatchData data, Journal journal, TrackMap map, TrainRec t, long now) {
        if (!Control.placed(t.train) || !t.trouble.isEmpty() || !t.where.isEmpty() || !t.legs.isEmpty()) {
            return false;
        }
        Run r = t.run;
        refuel(data, journal, map, t, now);
        return t.run != r;
    }

    private static void refuel(DispatchData data, Journal journal, TrackMap map, TrainRec t, long now) {
        Run r = t.run;
        if (r != null && !r.home && r.fuel.isEmpty()) TOPPED.remove(t.train);
        if (r == null && Rescue.due(t)) return;
        Run back = r == null ? Rescue.back(data, t) : r;

        if (back == null && !t.cargo && Control.cluster(t.at) != null) {
            back = Rescue.trip(t, Control.cluster(t.at).place);
        }
        if (r == null ? t.hold || !(t.cargo
                && (t.lean ? Fuel.below(t, HUNGRY) : low(data, t, now)) || !TOPPED.contains(t.train)
                && Service.rests(t) >= CALM
                && low(data, t, now)) : !r.dry || !r.pump || !t.legs.isEmpty() || !r.fuel.isEmpty()) {
            return;
        }
        ShelfRec best = pump(data, t, r == null ? null : r.stops.get(r.stop), r == null && !t.lean ? FULL : HUNGRY,
                now);
        if (best == null) return;
        if (r == null && !t.cargo && best.shelf.place.equals(t.at)) back = null;
        Run q = new Run();
        q.owner = t.owner;
        q.stops.add(best.shelf.place);
        q.fuel = best.shelf.good;
        q.back = back;
        t.run = q;
        Service.LOG.info("Train {}: going to refuel, '{}'", t.name, best.shelf.place);
        data.setDirty();
        if (r == null) TOPPED.add(t.train);
        if (r == null) {
            Control.begin(data, t);
        } else {
            Control.rebuild();
        }
    }

    static SableTrain target(DispatchData data, TrainRec t, Run r) {
        if (r.fuel.isEmpty()) {
            Job job = JOBS.get(t.train);
            if (job != null && job.run == r && job.stop == r.stop) {
                return job.car == null ? null : Loco.train(job.car);
            }
            List<SableTrain> l = choices(data, t, r, r.stop);
            for (SableTrain c : l) {
                if (c.id().equals(t.aimCar)) return c;
            }
            return l.isEmpty() ? null : l.get(0);
        }
        Fill fill = FILLS.get(t.train);
        SableTrain x = Loco.train(t.train);
        if (x == null) return null;

        if (fill != null && fill.run == r && fill.pick != null && Loco.train(fill.pick) != null) {
            return Loco.train(fill.pick);
        }
        Map<UUID, Integer> no = Loco.numbers(x);
        ShelfRec shelf = data.shelf(r.stops.get(0), r.fuel, t.owner, true, null);
        return Fuel.tanks(t.train)
                .stream()
                .filter(q -> q.now() < FULL * q.room() && Dock.reaches(Control.map(), t, shelf, q.car())
                    && (fill == null || fill.run != r || !fill.done.contains(q.car().id())))
                .map(Fuel.Tank::car)
                .min(Comparator.comparingInt(c -> no.getOrDefault(c.car().subLevelId(), 99)))
                .orElse(null);
    }

    private static boolean fill(DispatchData data, TrainRec t, Run r, long now) {
        if (r.go) return true;
        if (Service.now % 20 != 0) return false;
        Fuel.refresh(data, t);
        Fill f = FILLS.get(t.train);
        if (f == null || f.run != r) {
            FILLS.put(t.train, f = new Fill());
            f.run = r;
            f.start = now;
        }
        SableTrain car = f.car == null ? target(data, t, r) : Loco.train(f.car);
        ShelfRec shelf = data.shelf(r.stops.get(0), r.fuel, t.owner, true, null);
        if (car == null || shelf == null) {
            FILLS.remove(t.train);
            Service.LOG.info("Train {}: refuelled, +{} in {} s", t.name, f.gained, (now - f.start) / 20);

            boolean dry = f.gained < 1000;
            if (shelf != null) {
                shelf.problem = !dry ? "" : mixed(shelf) ? "mixed" : "load";
                if (dry) shelf.blockedUntil = now + PENALTY;
            }
            return true;
        }
        f.pick = car.id();
        if (!Dock.settle(data, Control.map(), t, now)) return false;
        for (Fuel.Tank tank : Fuel.tanks(t.train)) {
            if (tank.car().id().equals(car.id())) {
                if (f.car == null) {
                    Dock.flush(t, car, shelf);
                    f.car = car.id();
                    f.best = tank.now();
                    f.handling = new Handling(true, (long) (FULL * tank.room()));
                    f.handling.step(f.best, now);
                    return false;
                }

                f.gained += Math.max(0, tank.now() - f.best);
                f.best = Math.max(f.best, tank.now());
                if (f.handling.step(f.best, now) == Handling.State.WORKING) return false;
            }
        }
        f.done.add(car.id());
        f.car = f.pick = null;
        return false;
    }

    private static void relist(DispatchData data, TrainRec t, Run run, String place) {
        Haul h = run.haul;
        if (h.drops().size() != 1 || !h.good().startsWith("item:")) return;
        for (String g : h.goods().keySet()) {
            if (data.takes(place, g, t.owner, Role.STORE) != null) return;
        }
        Map<String, Long> m = new LinkedHashMap<>();
        for (ShelfRec y : data.shelves) {
            if (y.head != null && y.shelf.role == Role.STORE && y.shelf.place.equals(place)
                    && y.shelf.owner.equals(t.owner.toString())) {
                long has = 0;
                for (Car car : cars(t, run)) has += car.content.count(y.shelf.good);
                if ((has = Math.min(has, y.shelf.target - y.shelf.have)) > 0) m.put(y.shelf.good, has);
            }
        }
        if (m.isEmpty()) return;
        String first = m.keySet().iterator().next();
        run.haul = new Haul(h.train(), first, h.from(), List.of(new Drop(place, m.remove(first))), h.priority(), m);
        JOBS.remove(t.train);
        data.setDirty();
        Service.LOG.info("Train {}: the list at '{}' changed, unloading {}", t.name, place, run.haul.goods());
    }

    static boolean work(DispatchData data, TrainRec train, Run run, int n, long now) {
        boolean over = labour(data, train, run, n, now);
        if (over) Dock.letGo(Service.server(), train);
        return over;
    }

    private static boolean labour(DispatchData data, TrainRec t, Run r, int n, long now) {
        if (!r.fuel.isEmpty()) return fill(data, t, r, now);
        boolean load = r.haul.from() != null && n == 0;
        String place = r.stops.get(n);
        if (!load) relist(data, t, r, place);
        Haul h = r.haul;

        Map<String, Long> goals = h.goods();
        if (!load) {
            goals.replaceAll((g, v) -> g.equals(h.good()) ? h.after(h.from() == null ? n : n - 1) : 0L);
        }
        long goal = 0;
        for (long g : goals.values()) goal += g;
        Job job = JOBS.get(t.train);
        if (job == null || job.run != r || job.stop != n) {
            Set<UUID> cars = new LinkedHashSet<>();
            for (String g : goals.keySet()) {
                for (Car c : union(cars(t, r), g)) {
                    if (serves(data, Control.map(), t, c, g, stops(r, n, load))) cars.add(c.car.id());
                }
            }
            JOBS.put(t.train, job = new Job(r, n, now, cars));
        }
        if (r.go) {
            if (r.act && r.back != null) r.back.acted = "*";
            JOBS.remove(t.train);
            return true;
        }
        if (Service.now % 20 != 0) return false;
        ShelfRec x = null;
        for (String g : goals.keySet()) {
            if (x == null) x = data.takes(place, g, t.owner, load ? Role.SOURCE : Role.STORE);
        }
        List<Car> all = cars(t, r);
        long aboard = 0;

        Map<String, Long> left = new LinkedHashMap<>();
        for (var e : goals.entrySet()) {
            long has = 0;
            for (Car c : all) {
                if (job.cars.contains(c.car.id())) has += c.content.count(e.getKey());
            }
            aboard += has;
            job.base.putIfAbsent(e.getKey(), has);
            ShelfRec y = data.takes(place, e.getKey(), t.owner, load ? Role.SOURCE : Role.STORE);
            if (y != null) job.had.putIfAbsent(e.getKey(), y.shelf.have);

            if (y != null && !load && y.items() && y.shelf.good.equals(e.getKey())) {
                y.due = job.had.get(e.getKey()) + Math.max(0, job.base.get(e.getKey()) - has);
                y.dueUntil = now + DUE;
            }
            if (load ? has < e.getValue() : has > e.getValue()) {
                left.put(e.getKey(), Math.abs(e.getValue() - has));
            }
        }
        if (job.first < 0) job.first = aboard;
        r.aboard = aboard;
        job.need = left;

        r.far = 0;
        if (!load && x != null && left.isEmpty()) {
            long total = 0, keep = 0;
            for (var e : goals.entrySet()) {
                keep += e.getValue();
                for (Car c : all) {
                    long has = c.content.count(e.getKey());
                    total += has;
                    if (has > 0 && r.far == 0 && !job.cars.contains(c.car.id())) {
                        r.far = Loco.numbers(Loco.train(t.train)).getOrDefault(c.car.car().subLevelId(), 0);
                    }
                }
            }
            if (total > keep + (h.good().startsWith("fluid:") ? 1000 : 0) && r.far > 0) {
                if (SHORT.put(t.train, r) != r) {
                    Service.LOG.warn("Train {}: wagon {} does not reach the unloading point at '{}', cargo stays in the wagon",
                            t.name, r.far, place);
                }
                r.aboard = total;
                JOBS.remove(t.train);
                return false;
            }
            r.far = 0;
        }
        Handling.State state = Handling.State.WORKING;
        if (left.isEmpty()) {
            state = Handling.State.DONE;
        } else {
            if (job.car == null) next(t, job, all, left.keySet(), load);

            if (job.car == null || x == null) {
                state = aboard != job.first ? Handling.State.STUCK : Handling.State.NOTHING;
            } else {
                if (!Dock.settle(data, Control.map(), t, now)) return false;
                boolean slow = Feed.slow(x.point());
                if (load && !job.ordered) job.ordered = Feed.order(data, t, x.point(), left);
                Car c = null;
                for (Car q : all) {
                    if (q.car.id().equals(job.car)) c = q;
                }
                if (c != null) Dock.flush(t, c.car, x);
                long has = 0;
                boolean full = load;
                if (c != null) {
                    for (String g : goals.keySet()) {
                        has += c.content.count(g);
                        if (left.containsKey(g)) full &= c.room(g) <= 0;
                    }
                }

                if (c != null && h.good().startsWith("item:")) has = c.content.count(Cargo.ALL);
                if (job.handling == null) {
                    job.handling = new Handling(load, load ? Long.MAX_VALUE : 0, slow ? 3 : 1);
                }
                boolean miss = c == null || Dock.missed(t, x, job.car);
                Handling.State one = miss ? Handling.State.STUCK : full ? Handling.State.DONE
                        : job.handling.step(has, now, h.good().startsWith("item:")
                            ? c.content.way() * 1_000_003 + x.point().shelf.have : 0);
                if (one == Handling.State.WORKING) return false;

                if (one == Handling.State.NOTHING && !miss
                        && (load
                            ? x.point().shelf.have > 1000 || h.good().startsWith("item:") && x.point().shelf.have > 0
                            : aboard == job.first)
                        && Dock.other(data, t, c.car, x)) {
                    job.handling = null;
                    return false;
                }
                job.done.add(job.car);
                job.last = job.car;
                job.car = null;
                job.handling = null;

                boolean over = one == Handling.State.NOTHING
                        || one == Handling.State.STUCK && !miss && (load || has * 50 > c.content.fluidRoom());
                if (!over) return false;
                state = aboard != job.first ? Handling.State.STUCK : Handling.State.NOTHING;
            }
        }
        JOBS.remove(t.train);
        long moved = Math.abs(aboard - job.first);

        if (moved > 0 && now - job.start > 400) {
            data.times.add(pour(place, h.good(), load), Math.max(0, now - job.start - 200) / (double) moved);
        }
        ShelfRec at = x;
        boolean missed = !job.done.isEmpty() && x != null && job.done.stream().allMatch(c -> Dock.missed(t, at, c))
                || job.cars.isEmpty();
        Service.LOG.info("Train {}: {} at '{}' {}: {} {}, {} wagons, {} s", t.name, load ? "loading" : "unloading",
                place, state, aboard, String.join("+", goals.keySet()), job.done.size() + (job.car == null ? 0 : 1),
                (now - job.start) / 20);

        boolean poor = load && state != Handling.State.DONE && aboard * 4 < goal;
        if (!missed) {
            for (String g : goals.keySet()) {
                ShelfRec y = data.takes(place, g, t.owner, load ? Role.SOURCE : Role.STORE);
                if (y == null) continue;
                boolean bad = state == Handling.State.NOTHING || poor && y.shelf.have * 4 > goals.get(g);
                y.problem = bad ? mixed(y) ? "mixed" : load ? "load" : "unload" : "";
                if (bad) y.blockedUntil = now + PENALTY;
            }
        }
        if (load && (aboard == 0 || poor)) {
            r.vain = aboard == 0;
            r.stop = r.stops.size() - 1;
            Control.rebuild();
        }
        return true;
    }

    static Map<String, Long> feeding(TrainRec t, boolean load) {
        Job job = JOBS.get(t.train);
        if (t.run == null || t.run.haul == null || t.run.arrivedAt < 0 || t.run.go || job == null || job.run != t.run
                || job.stop != t.run.stop || job.car == null || job.first < 0
                || load != (t.run.haul.from() != null && job.stop == 0) || !Dock.stands(t)) {
            return null;
        }
        if (!load) return job.need;
        Map<String, Long> r = new LinkedHashMap<>();
        var goals = t.run.haul.goods();

        job.need.forEach((g, n) -> {
            long m = Math.min(n, goals.get(g) - job.base.getOrDefault(g, 0L) - job.fed.getOrDefault(g, 0L));
            if (m > 0) r.put(g, m);
        });
        return r;
    }

    static void fed(TrainRec t, String good, long n) {
        Job job = JOBS.get(t.train);
        if (job != null) job.fed.merge(good, n, Long::sum);
    }

    private static void next(TrainRec t, Job job, List<Car> all, Collection<String> goods, boolean load) {
        Map<UUID, Integer> no = Loco.numbers(Loco.train(t.train));
        int last = -1;
        for (Car c : all) {
            if (c.car.id().equals(job.last == null ? t.aimCar : job.last)) {
                last = no.getOrDefault(c.car.car().subLevelId(), 0);
            }
        }
        int best = Integer.MAX_VALUE;
        for (String good : goods) {
            for (Car c : working(all, good, load)) {
                if (job.cars.contains(c.car.id()) && !job.done.contains(c.car.id())) {
                    int far = last < 0 ? 0 : Math.abs(no.getOrDefault(c.car.car().subLevelId(), 0) - last);
                    if (far < best) {
                        best = far;
                        job.car = c.car.id();
                    }
                }
            }
        }
    }

    static String dock(MinecraftServer server, DispatchData data, ShelfRec any, ServerLevel level, BlockPos pos) {
        ShelfRec shelf = any.point();
        if (Control.map() == null) return "no_map";
        if (pos != null) {
            String wrong = Dock.wrong(level, Control.map(), shelf, pos);
            if (wrong != null) return wrong;
            shelf.dock = pos.immutable();
        } else {
            boolean seen = shelf.dimension.equals(level.dimension().location().toString()) && !shelf.blocks.isEmpty()
                    && level.isLoaded(shelf.blocks.get(0));
            if (!seen) return "far";
            shelf.dock = Dock.find(level, Control.map(), shelf);
        }
        shelf.dockSet = pos != null;
        data.same(shelf);
        data.setDirty();
        return shelf.dock == null ? "no_dock" : null;
    }

    static String held(ServerPlayer player, Cargo.Content content) {
        if (player == null || player.getMainHandItem().isEmpty()) return null;
        var fluid = content.fluidRoom() == 0 ? null
                : FluidUtil.getFluidContained(player.getMainHandItem()).orElse(null);
        if (fluid != null) return "fluid:" + BuiltInRegistries.FLUID.getKey(fluid.getFluid());
        return content.slots() == 0 ? null
                : "item:" + BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()).toString();
    }

    static String add(MinecraftServer server, DispatchData data, ServerLevel level, BlockPos pos, String place,
            String good, UUID owner, String ownerName, Role role, long target, boolean fuel) {
        BlockEntity be = level.getBlockEntity(pos);
        Cargo.Content c = be == null ? Cargo.NONE : Feed.content(level, List.of(be));
        if (c == null) c = Feed.FAR;
        if (c.fluidRoom() == 0 && c.slots() == 0) return "no_store";
        if (good == null) {
            good = c.goods().entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        }
        if (good == null) good = held(server.getPlayerList().getPlayer(owner), c);
        if (good == null) return "no_good";
        if (good.startsWith("fluid:") ? c.fluidRoom() == 0 : c.slots() == 0) return "no_store";
        ShelfRec x = null;
        if (good.startsWith("item:")) {
            Want want = good.equals(Cargo.ALL) ? null : new Want(icon(good), target);
            for (ShelfRec y : data.shelves) {
                if (y.head == null && y.items() && y.shelf.role == role && y.shelf.place.equals(place)
                        && y.shelf.owner.equals(owner.toString())
                        && (y.blocks.contains(pos)
                            || want != null && y.list.stream().anyMatch(q -> q.item.is(want.item.getItem())))) {
                    x = y;
                }
            }
            if (x == null) {
                x = point(data, level, new Shelf(place, Cargo.ALL, owner.toString(), role, target), ownerName);
            }
            if (want != null) {
                x.list.removeIf(q -> q.item.is(want.item.getItem()));
                x.list.add(want);
            }
        } else {
            x = data.shelf(place, good, owner, fuel, null);
            if (x != null && x.shelf.role != role) {
                data.remove(x);
                x = null;
            }
            if (x == null) {
                x = point(data, level, new Shelf(place, good, owner.toString(), role, target), ownerName);
            }
        }
        x.shelf.target = target;
        x.fuel = fuel;
        x.blockedUntil = 0;
        x.problem = "";

        List<BlockEntity> all = new ArrayList<>();
        for (BlockPos p : x.blocks) {
            if (level.getBlockEntity(p) != null) all.add(level.getBlockEntity(p));
        }
        Cargo.Content was = Cargo.scan(level, all);
        all.add(be);
        Cargo.Content with = Cargo.scan(level, all);
        if (!x.blocks.contains(pos)
                && (Feed.net(be) != null || with.fluidRoom() > was.fluidRoom() || with.slots() > was.slots())) {
            x.blocks.add(pos.immutable());
        }
        if (!x.dockSet && Control.map() != null) x.dock = Dock.find(level, Control.map(), x);
        see(server, data, x, server.overworld().getGameTime());
        data.same(x);
        data.setDirty();
        return null;
    }

    static ShelfRec point(DispatchData data, ServerLevel level, Shelf shelf, String ownerName) {
        ShelfRec x = new ShelfRec(shelf);
        x.ownerName = ownerName;
        x.dimension = level.dimension().location().toString();
        data.shelves.add(x);
        return x;
    }

    static ShelfRec move(DispatchData data, ServerLevel level, ShelfRec x, String place) {
        if (x.shelf.place.equals(place)) return x;
        data.remove(x);
        ShelfRec n = point(data, level, new Shelf(place, x.shelf.good, x.shelf.owner, x.shelf.role, x.shelf.target),
                x.ownerName);
        n.dimension = x.dimension;
        n.fuel = x.fuel;
        n.blocks.addAll(x.blocks);
        n.list.addAll(x.list);
        n.shelf.restore(x.shelf.have, x.shelf.room, x.shelf.seen, x.shelf.first(), x.shelf.rate);
        return n;
    }

    static void look(MinecraftServer server, DispatchData data, ShelfRec shelf) {
        see(server, data, shelf.point(), server.overworld().getGameTime());
        data.same(shelf.point());
    }

    private static final int ROAD = 100;

    static void chunks(DispatchData data, TrainRec t, Set<Long> want) {
        Run r = t.run;
        if (r == null || r.arrivedAt < 0) return;
        ShelfRec x = Dock.shelf(data, t);
        if (x == null || !x.dimension.equals(t.dimension)) return;
        List<BlockPos> all = new ArrayList<>(x.blocks);
        if (x.dock != null) all.add(x.dock);
        var level = Loco.train(t.train) == null ? null : Loco.train(t.train).level();
        if (level != null) {
            for (BlockPos pos : x.blocks) {
                if (level.isLoaded(pos)) all.addAll(Feed.links(level.getBlockEntity(pos), t.dimension));
            }
        }
        all.addAll(x.point().valves);
        int x0 = Integer.MAX_VALUE, z0 = x0, x1 = Integer.MIN_VALUE, z1 = x1;
        for (BlockPos pos : all) {
            want.add(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
            x0 = Math.min(x0, pos.getX() - 8 >> 4);
            x1 = Math.max(x1, pos.getX() + 8 >> 4);
            z0 = Math.min(z0, pos.getZ() - 8 >> 4);
            z1 = Math.max(z1, pos.getZ() + 8 >> 4);
        }

        if (x.items() && all.size() > 1 && (long) (x1 - x0 + 1) * (z1 - z0 + 1) <= ROAD) {
            for (int i = x0; i <= x1; i++) {
                for (int k = z0; k <= z1; k++) want.add(ChunkPos.asLong(i, k));
            }
        }
    }

    static Component carries(TrainRec t) {
        if (t.run == null || t.run.haul == null) return Component.empty();
        String good = t.run.haul.good();
        long n = 0;
        for (Car car : CARS.getOrDefault(t.train, List.of())) {
            for (String g : t.run.haul.goods().keySet()) n += car.content.count(g);
        }
        return n < (good.startsWith("fluid:") ? 1000 : 1) ? Component.empty()
                : Component.translatable("kreiat_dispatch.carries", name(t.run.haul), amount(good, n));
    }

    static boolean handles(Run run) {
        return run.haul != null || !run.fuel.isEmpty();
    }

    static Component state(TrainRec train, String at) {
        Haul h = train.run.haul;
        boolean load = h.from() != null && train.run.stop == 0;
        long n = Math.max(0, train.run.aboard);
        if (train.run.far > 0) {
            return Component.translatable("kreiat_dispatch.why.far", Service.place(at), train.run.far);
        }
        return load ? Component.translatable("kreiat_dispatch.why.loads", Service.place(at), name(h),
                amount(h.good(), n),
                amount(h.good(), h.total())) : Component.translatable("kreiat_dispatch.why.unloads", Service.place(at),
                name(h), amount(h.good(), Math.max(0, n - h.after(train.run.stop - (h.from() == null ? 0 : 1)))));
    }
}
