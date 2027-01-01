package com.roma.kreiatdispatch;

import com.lycoris.loconautics.content.schedule.SableScheduleRuntime;
import com.lycoris.loconautics.trainphysics.SableTrain;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import kreiat.dispatch.core.Supply.*;
import net.minecraft.world.phys.Vec3;

/**
 * Wagons for cargo.
 */
final class Yard {
    private static final int LIGHT = 2, HEAVY = 8;
    private static final int AGAIN = 2400;
    private static final double CUT = 600, PLAIN = 3000, OTHER = 2000, SWAP = 4000;
    private static final Map<UUID, Long> WAIT = new HashMap<>();
    private static final int REST = 400;
    private static long next;

    static void forget() {
        WAIT.clear();
        next = early = 0;
    }

    private record Pick(WagonRec from, List<UUID> cars, long room, int cuts, boolean meant, double length) {}

    static void tick(DispatchData data, TrackMap map, Collection<Shelf> open, Collection<Haul> hauls, double low,
            double far, long now) {
        if (now < next && now >= next - REST) return;
        List<TrainRec> locos = new ArrayList<>();
        for (TrainRec t : data.trains.values()) {
            if (now >= WAIT.getOrDefault(t.train, 0L) && free(t) && (bare(t) || idle(data, t))) {
                locos.add(t);
            }
        }
        if (locos.isEmpty() || data.wagons.isEmpty()) {
            ahead(data, open, hauls, far, now);
            return;
        }
        List<ShelfRec> hungry = new ArrayList<>();
        for (ShelfRec x : data.shelves) {
            if (!x.fuel && x.shelf.role == Role.STORE && x.shelf.target > 0 && x.shelf.seen >= 0
                    && open.contains(x.shelf) && !x.shelf.good.equals(Cargo.ALL)) {
                hungry.add(x);
            }
        }
        next = now + REST;
        hungry.sort(Comparator.comparingDouble(x -> (x.shelf.have
                + coming(data, x.shelf, hauls)) / (double) x.shelf.target));
        for (ShelfRec to : hungry) {
            Shelf s = to.shelf;
            long due = coming(data, s, hauls);
            if (s.have + due >= low * s.target) continue;
            TrainRec who = null;
            ShelfRec source = null;
            Pick take = null;
            double cost = 1e9;
            for (ShelfRec from : data.shelves) {
                Shelf f = from.shelf;
                if (from.fuel || f.role != Role.SOURCE || f.seen < 0 || !f.good.equals(s.good)
                        || !f.owner.equals(s.owner) || f.place.equals(s.place) || !open.contains(f)) {
                    continue;
                }
                long n = Math.min(Math.min(s.target - s.have - due, s.room - due), f.have - leaving(data, f));
                if (n <= 0) continue;
                for (TrainRec t : locos) {
                    if (t.owner.toString().equals(s.owner)) {
                        double way = Stock.blocks(data, t, f.place, s.place);
                        if (way >= 1e9) continue;

                        boolean swap = !bare(t);
                        if (swap
                                && (Stock.cars(t).stream().anyMatch(q -> q.room(s.good) > 0)
                                    || served(data, t, s.good))) {
                            continue;
                        }
                        for (WagonRec w : data.wagons.values()) {
                            double go = Stock.blocks(data, t, t.at, w.at) + Stock.blocks(data, t, w.at, f.place)
                                    + (swap ? SWAP : 0);
                            if (go >= cost) continue;
                            Pick pick = choose(data, t, w, from, to, n, way >= far);
                            if (pick == null) continue;
                            double c = go + pick.cuts * CUT + (pick.meant ? 0 : PLAIN)
                                    + (Stock.heavy(t) == way >= far ? 0 : OTHER);
                            if (c < cost) {
                                cost = c;
                                who = t;
                                source = from;
                                take = pick;
                            }
                        }
                    }
                }
            }
            if (who == null) continue;
            next = 0;
            locos.remove(who);
            WAIT.put(who.train, now + AGAIN);
            if (bare(who)) {
                fetch(data, who, take, s, source.shelf.place);
                continue;
            }
            Service.LOG.info("Train {}: '{}' is short of {}, but these wagons do not suit, leaving them in the depot first",
                    who.name, s.place, s.good);
            Build.stow(data, who, "", true);

            if (who.run == null) {
                WAIT.put(who.train, now + 5 * AGAIN);
            } else {
                who.run.wish = take.room + "|" + s.good + "|" + s.place;
                WAIT.remove(who.train);
            }
        }
    }

    static boolean free(TrainRec t) {
        if (!t.cargo || t.run != null || t.kind.equals("shunt") || t.hold || t.lean || !t.trouble.isEmpty()
                || !t.where.isEmpty() || !t.legs.isEmpty() || !Control.placed(t.train) || Rescue.due(t)
                || Rescue.fetching(t) || !Fuel.ready(t)) {
            return false;
        }
        SableTrain car = Loco.train(t.train);
        return car != null && !Loco.partial(car);
    }

    static boolean bare(TrainRec t) {
        SableTrain car = Loco.train(t.train);
        Flip.Head a = Flip.head(car);
        if (car == null) return t.cars.size() == 1;
        List<SableTrain> l = SableScheduleRuntime.consistCars(car);

        return a == null ? l.size() == 1 || l.stream().allMatch(Flip::pulls) : a.together() >= a.order().size();
    }

    private static boolean idle(DispatchData data, TrainRec t) {
        Flip.Head a = Flip.head(Loco.train(t.train));
        if (a == null || Rescue.depots(data, t.owner).isEmpty()) return false;
        for (int i = a.together(); i < a.order().size(); i++) {
            if (!Rescue.may(data, a.car(i).id())) return false;
        }
        for (Stock.Car c : Stock.cars(t)) {
            if (c.content().fuel() < 0 && !c.content().empty()) return false;
        }
        return true;
    }

    private static boolean served(DispatchData data, TrainRec train, String good) {
        for (TrainRec x : data.trains.values()) {
            if (x != train && x.cargo && !x.hold && x.owner.equals(train.owner) && !x.kind.equals("shunt")
                    && x.trouble.isEmpty()) {
                for (Stock.Car car : Stock.cars(x)) {
                    if (car.content().fuel() < 0 && car.carries(good) && car.mouth(good)
                            && Purpose.takes(car.load(), good)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    static double own(TrainRec t) {
        Flip.Head a = Flip.head(Loco.train(t.train));
        return a == null ? t.length : t.length * a.together() / a.order().size();
    }

    static long coming(DispatchData data, Shelf shelf, Collection<Haul> hauls) {
        long n = 0;
        for (Haul haul : hauls) {
            for (Drop drop : haul.drops()) {
                if (drop.place().equals(shelf.place)) {
                    n += haul.good().equals(shelf.good) ? drop.amount() : haul.also().getOrDefault(shelf.good, 0L);
                }
            }
        }
        for (TrainRec train : data.trains.values()) {
            if (train.run != null && !train.run.wish.isEmpty()) {
                String[] w = train.run.wish.split("\\|", 3);
                if (w[1].equals(shelf.good) && w[2].equals(shelf.place) && train.owner.toString().equals(shelf.owner)) {
                    n += Long.parseLong(w[0]);
                }
            }
        }
        return n;
    }

    static long leaving(DispatchData data, Shelf shelf) {
        long n = 0;
        for (TrainRec train : data.trains.values()) {
            Run r = train.run;
            while (r != null && r.haul == null) r = r.back;
            if (r != null && r.stop == 0 && shelf.place.equals(r.haul.from())) {
                n += r.haul.goods().getOrDefault(shelf.good, 0L);
            }
        }
        return n;
    }

    static int most(TrainRec train) {
        return train.kind.equals("heavy") || train.kind.equals("auto") && own(train) >= Control.HEAVY ? HEAVY : LIGHT;
    }

    static List<SableTrain> order(WagonRec wagons) {
        TrackMap.Cluster track = Control.cluster(wagons.at);
        List<SableTrain> live = track == null ? null : Shunt.live(wagons);
        if (live == null) return null;
        List<SableTrain> l = new ArrayList<>(live);
        l.sort(Comparator.comparingDouble(x -> {
            var p = x.car().carriage().center();
            return p == null ? 0 : (wagons.open == 0 ? 1 : -1) * Dock.along(track, new Vec3(p.x, p.y, p.z))[0];
        }));
        return l;
    }

    private static long early;

    private static void ahead(DispatchData data, Collection<Shelf> open, Collection<Haul> hauls, double far, long now) {
        if (now < early && now >= early - REST) return;
        early = now + REST;
        if (data.wagons.isEmpty() || data.trains.values().stream().noneMatch(t -> Shunter.base(t) != null)) {
            return;
        }
        List<ShelfRec> l = new ArrayList<>();
        for (ShelfRec x : data.shelves) {
            if (!x.fuel && x.shelf.role == Role.STORE && x.shelf.target > 0 && x.shelf.seen >= 0
                    && open.contains(x.shelf) && !x.shelf.good.equals(Cargo.ALL)) {
                l.add(x);
            }
        }
        l.sort(Comparator.comparingDouble(x -> (x.shelf.have
                + coming(data, x.shelf, hauls)) / (double) x.shelf.target));
        for (ShelfRec to : l) {
            for (ShelfRec from : data.shelves) {
                Shelf s = to.shelf, f = from.shelf;
                if (from.fuel || f.role != Role.SOURCE || f.seen < 0 || !f.good.equals(s.good)
                        || !f.owner.equals(s.owner) || f.place.equals(s.place) || !open.contains(f)) {
                    continue;
                }
                long due = coming(data, s, hauls),
                        n = Math.min(Math.min(s.target - s.have - due, s.room - due), f.have - leaving(data, f));
                if (n <= 0) continue;
                for (TrainRec t : data.trains.values()) {
                    if (t.cargo && !t.hold && !t.kind.equals("shunt") && t.trouble.isEmpty()
                            && t.owner.toString().equals(s.owner) && Loco.train(t.train) != null) {
                        double way = Stock.blocks(data, t, f.place, s.place);
                        if (way >= 1e9) continue;
                        Pick best = null;
                        boolean ready = false;
                        for (WagonRec w : data.wagons.values()) {
                            Pick pick = choose(data, t, w, from, to, n, way >= far);
                            if (pick == null) continue;
                            if (pick.cuts == 0 || w.cars.size() <= most(t)) {
                                ready = true;
                                break;
                            }
                            if (Shunter.of(data, Control.map().berth(w.at), t.owner) != null
                                    && (best == null || pick.cuts < best.cuts
                                        || pick.cuts == best.cuts && pick.room > best.room)) {
                                best = pick;
                            }
                        }
                        if (!ready && best != null && Shunter.make(data, best.from, best.cars)) return;
                        break;
                    }
                }
            }
        }
    }

    private static Pick choose(DispatchData data, TrainRec train, WagonRec wagons, ShelfRec from, ShelfRec to, long n,
            boolean far) {
        TrackMap.Cluster track = Control.cluster(wagons.at);
        if (track == null || !wagons.dimension.equals(train.dimension) || !Fleet.may(data, wagons, train.owner)
                || wagons.around != null || !wagons.ready.isEmpty() || Rescue.wanted(data, wagons)) {
            return null;
        }
        List<SableTrain> l = order(wagons);
        if (l == null || l.isEmpty()) return null;
        String good = to.shelf.good;
        long[] room = new long[l.size()];
        boolean[] meant = new boolean[l.size()];
        for (int i = 0; i < room.length; i++) {
            SableTrain car = l.get(i);
            if (!Dock.suits(car, to)) continue;
            room[i] = room(data, car, from, good);
            meant[i] = Purpose.meant(Fleet.load(car.id()), good);
        }
        double each = Shunt.len(wagons) / l.size(), own = own(train);
        int most = most(train);
        Pick best = null;
        for (int pass = 0; pass < 2 && best == null; pass++) {
            for (int i = 0; i < room.length; i++) {
                long sum = 0;
                int k = i;
                while (k < room.length && k - i < most && room[k] > 0 && (pass > 0 || meant[k]) && sum < n
                        && stands(data, train, own + each * (k - i + 1), good, from, to, far)) {
                    sum += room[k++];
                }

                if (k == i || Math.min(sum, n) * 4 < room[i]) continue;
                int cuts = (i > 0 ? 2 : 0) + (k < room.length ? 1 : 0);
                if (best == null || Math.min(sum, n) > Math.min(best.room, n)
                        || Math.min(sum, n) == Math.min(best.room, n) && cuts < best.cuts) {
                    best = new Pick(wagons, l.subList(i, k).stream().map(SableTrain::id).toList(), sum, cuts, pass == 0,
                            each * (k - i));
                }
            }
        }
        return best;
    }

    static long room(DispatchData data, SableTrain x, ShelfRec from, String good) {
        String load = Fleet.load(x.id());
        if (!Rescue.may(data, x.id()) || !Purpose.takes(load, good) || Fleet.loco(x)) return 0;
        var car = new Stock.Car(x, Fleet.cargo(x), Dock.mouths(x, true), Dock.mouths(x, false), load);
        return car.content().fuel() >= 0 || !car.carries(good) || !car.mouth(good) || !Dock.suits(x, from) ? 0
                : car.room(good);
    }

    private static boolean stands(DispatchData data, TrainRec train, double length, String good, ShelfRec from,
            ShelfRec to, boolean far) {
        try {
            Build.fits(train, length, List.of(from.shelf.place, to.shelf.place));
        } catch (CommandSyntaxException error) {
            return false;
        }
        boolean heavy = train.kind.equals("heavy") || train.kind.equals("auto") && length >= Control.HEAVY;
        if (heavy == far) return true;
        for (TrainRec x : data.trains.values()) {
            if (x != train && x.cargo && x.owner.equals(train.owner) && Stock.heavy(x) != heavy) {
                for (Stock.Car car : Stock.cars(x)) {
                    if (car.room(good) > 0 || car.content().count(good) > 0) return false;
                }
            }
        }
        return true;
    }

    private static void fetch(DispatchData data, TrainRec train, Pick s, Shelf shelf, String from) {
        WagonRec wagons = s.from;
        Fleet.lend(data, wagons, train.owner, train.ownerName);
        String wish = s.room + "|" + shelf.good + "|" + shelf.place;
        Run r = new Run();
        r.owner = train.owner;
        r.pick = true;
        r.wish = wish;
        r.stops.add(Control.cluster(wagons.at).place);
        r.ops.add("+" + wagons.name);
        List<UUID> extra = wagons.cars.stream().filter(u -> !s.cars.contains(u)).toList();
        if (!extra.isEmpty()) {
            r.back = Sort.run(train, extra, "", wagons.name);
            r.back.wish = wish;
        }
        train.run = r;
        data.setDirty();
        Service.LOG.info("Train {}: '{}' is short of {}, taking wagons '{}' ({} of {}) from '{}', then to '{}'",
                train.name, shelf.place, shelf.good, wagons.name, s.cars.size(), wagons.cars.size(), r.stops.get(0),
                from);
        Control.begin(data, train);
    }

    private Yard() {}
}
