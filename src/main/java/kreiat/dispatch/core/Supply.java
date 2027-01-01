package kreiat.dispatch.core;

import java.util.*;
import java.util.function.ToLongFunction;

/**
 * From a need to a trip: looks at the stocks and decides what to carry, from where, to where and with which train.
 */
public final class Supply {

    public enum Role {
        SOURCE, STORE
    }

    public static final class Shelf {
        public String place;
        public final String good, owner;
        public final Role role;
        public long have, room, target, seen = -1;
        public double rate;
        private long first = -1;

        public long first() {
            return first;
        }

        public void restore(long have, long room, long seen, long first, double rate) {
            this.have = have;
            this.room = room;
            this.seen = seen;
            this.first = first;
            this.rate = rate;
        }

        public Shelf(String place, String good, String owner, Role role, long target) {
            this.place = place;
            this.good = good;
            this.owner = owner;
            this.role = role;
            this.target = target;
        }

        public void see(long have, long room, boolean serving, long now) {
            if (seen >= 0 && now > seen && !serving) {
                double dt = now - seen,
                        used = Math.max(0, role == Role.STORE ? this.have - have : have - this.have) / dt;
                double a = Math.min(1, Math.max(dt / DAY, dt / Math.max(dt, now - first)));
                rate += (used - rate) * a;
            }
            if (first < 0) first = now;
            this.have = have;
            this.room = room;
            seen = now;
        }
    }

    public record Truck(String train, String owner, boolean heavy, boolean free, String at, Map<String, Long> aboard,
            Load load) {

        public Truck(String train, String owner, boolean heavy, boolean free, String at, Map<String, Long> aboard,
                ToLongFunction<String> room) {
            this(train, owner, heavy, free, at, aboard, new Load() {

                public long room(String good, List<String> places) {
                    return room.applyAsLong(good);
                }

                public long aboard(String good, List<String> places) {
                    return aboard.getOrDefault(good, 0L);
                }
            });
        }
    }

    public interface Load {

        long room(String good, List<String> places);

        long aboard(String good, List<String> places);

        default int suit(String good, List<String> places) {
            return 0;
        }
    }

    public record Drop(String place, long amount) {}

    public record Haul(String train, String good, String from, List<Drop> drops, int priority, Map<String, Long> also) {

        public Haul(String train, String good, String from, List<Drop> drops, int priority) {
            this(train, good, from, drops, priority, Map.of());
        }

        public long amount() {
            long n = 0;
            for (Drop drop : drops) n += drop.amount;
            return n;
        }

        public Map<String, Long> goods() {
            Map<String, Long> m = new LinkedHashMap<>();
            m.put(good, amount());
            m.putAll(also);
            return m;
        }

        public long total() {
            long n = amount();
            for (long x : also.values()) n += x;
            return n;
        }

        long to(String place, String g) {
            long n = 0;
            for (Drop drop : drops) {
                if (drop.place.equals(place)) n += good.equals(g) ? drop.amount : also.getOrDefault(g, 0L);
            }
            return n;
        }

        public long after(int i) {
            long n = 0;
            for (Drop drop : drops.subList(i + 1, drops.size())) n += drop.amount;
            return n;
        }

        public Haul without(int i) {
            List<Drop> l = new ArrayList<>(drops);
            l.remove(i);
            return new Haul(train, good, from, l, priority, l.isEmpty() ? Map.of() : also);
        }
    }

    public interface Way {

        double blocks(String train, String from, String to);
    }

    static final double DAY = 24000;

    public double low = 0.75;
    public double urgent = 0.25;
    public double flood = 0.85;
    public double far = 2000;
    public double speed = 0.8;
    public long handling = 1200;
    public long ahead = 9600;

    public List<Haul> plan(Collection<Shelf> shelves, Collection<Truck> trucks, Collection<Haul> hauls, Way way) {
        List<Haul> all = new ArrayList<>(hauls), fresh = new ArrayList<>();
        Map<String, Truck> free = new LinkedHashMap<>(), known = new HashMap<>();
        for (Truck truck : trucks) {
            known.put(truck.train, truck);
            if (truck.free) free.put(truck.train, truck);
        }

        for (Truck truck : List.copyOf(free.values())) {
            for (var e : truck.aboard.entrySet()) {
                Shelf shelf = null;
                for (Shelf s : shelves) {
                    if (s.role == Role.STORE && s.owner.equals(truck.owner) && s.good.equals(e.getKey())
                            && s.room - coming(s, all, known) > 0
                            && way.blocks(truck.train, truck.at, s.place) < Planner.INF
                            && truck.load.aboard(s.good, List.of(s.place)) > 0) {
                        if (shelf == null || left(s, all, known) < left(shelf, all, known)) shelf = s;
                    }
                }
                if (shelf == null || !free.containsKey(truck.train)) continue;
                long has = truck.load.aboard(shelf.good, List.of(shelf.place));
                if (has < shelf.target / 20) continue;
                Haul haul = more(new Haul(truck.train, shelf.good, null,
                        List.of(new Drop(shelf.place, Math.min(has, shelf.room - coming(shelf, all, known)))),
                        priority(shelf, all, known)), has, shelves, truck, all, known, way);
                haul = along(haul, shelves, truck, all, known, way);
                free.remove(truck.train);
                all.add(haul);
                fresh.add(haul);
            }
        }

        List<Shelf> hungry = new ArrayList<>();
        for (Shelf shelf : shelves) {
            if (shelf.role == Role.STORE && shelf.target > 0 && shelf.seen >= 0) hungry.add(shelf);
        }
        hungry.sort(Comparator.comparingDouble((Shelf shelf) -> -(double) priority(shelf, all,
                known)).thenComparingDouble(s -> left(s, all, known)));
        for (Shelf shelf : hungry) {
            Haul best = null;
            double cost = Planner.INF;
            long most = 0;
            int suit = 0;
            for (Shelf from : shelves) {
                if (from.role != Role.SOURCE || from.seen < 0 || !from.good.equals(shelf.good)
                        || !from.owner.equals(shelf.owner) || from.place.equals(shelf.place)) {
                    continue;
                }
                boolean flooded = from.have > flood * (from.have + from.room);
                for (Truck truck : free.values()) {
                    long fits = !truck.owner.equals(shelf.owner) ? 0
                            : truck.load.room(shelf.good, List.of(from.place, shelf.place));
                    if (fits <= 0) continue;
                    double go = way.blocks(truck.train, truck.at, from.place),
                            haul = way.blocks(truck.train, from.place, shelf.place);
                    if (go + haul >= Planner.INF
                            || !fits(truck, haul, trucks, shelf.good, List.of(from.place, shelf.place))) {
                        continue;
                    }
                    double lead = (go + haul) / speed + 2 * handling;
                    double lacks = shelf.target + shelf.rate * lead - shelf.have - coming(shelf, all, known);
                    boolean needs = shelf.have + coming(shelf, all, known) - shelf.rate * lead < low * shelf.target;
                    long space = shelf.room - coming(shelf, all, known), there = from.have - leaving(from, all, known);

                    there += (long) Math.min(from.rate * go / speed, from.room);
                    long amount = Math.min(Math.min(space, there), fits);
                    if (needs) {
                        amount = (long) Math.min(amount, Math.max(lacks, 0));
                    } else if (!flooded) continue;

                    if (amount <= 0 || amount < Math.min(needs ? lacks : there, fits) / 4) continue;

                    double c = go + haul;

                    int s = truck.load.suit(shelf.good, List.of(from.place, shelf.place));
                    if (best == null || s < suit || s == suit && c < cost) {
                        cost = c;
                        suit = s;
                        most = Math.min(there, fits);
                        best = new Haul(truck.train, shelf.good, from.place, List.of(new Drop(shelf.place, amount)),
                                needs ? priority(shelf, all, known) : Journal.NORMAL);
                    }
                }
            }
            if (best == null) continue;
            best = more(best, most, shelves, known.get(best.train), all, known, way);
            best = along(best, shelves, known.get(best.train), all, known, way);
            free.remove(best.train);
            all.add(best);
            fresh.add(best);
        }
        return fresh;
    }

    private Haul more(Haul haul, long most, Collection<Shelf> shelves, Truck truck, List<Haul> all,
            Map<String, Truck> known, Way way) {
        List<Drop> drops = new ArrayList<>(haul.drops);
        String first = drops.get(0).place;
        double base = way.blocks(truck.train, haul.from == null ? truck.at : haul.from, first);
        List<Shelf> rest = new ArrayList<>(shelves);
        rest.sort(Comparator.comparingDouble(s -> left(s, all, known)));
        long spare = most - haul.amount();
        for (Shelf shelf : rest) {
            if (spare <= 0 || drops.size() >= 4) break;
            if (shelf.role != Role.STORE || shelf.seen < 0 || !shelf.good.equals(haul.good)
                    || !shelf.owner.equals(truck.owner) || shelf.place.equals(haul.from)
                    || drops.stream().anyMatch(d -> d.place.equals(shelf.place))) {
                continue;
            }
            if (way.blocks(truck.train, first, shelf.place) > base / 2) continue;
            List<String> stops = new ArrayList<>(List.of(shelf.place));
            if (haul.from != null) stops.add(haul.from);
            for (Drop drop : drops) stops.add(drop.place);
            double lead = base / speed + 2 * handling;
            long n = (long) Math.min(Math.min(spare, shelf.room - coming(shelf, all, known)),
                    shelf.target + shelf.rate * lead - shelf.have - coming(shelf, all, known));

            n = Math.min(n,
                    (haul.from == null ? truck.load.aboard(haul.good, stops)
                        : truck.load.room(haul.good, stops)) - (most - spare));
            if (n < Math.max(most / 20, shelf.target / 10)) continue;
            drops.add(new Drop(shelf.place, n));
            spare -= n;
        }

        for (int i = 1; i < drops.size(); i++) {
            for (int k = i + 1; k < drops.size(); k++) {
                if (way.blocks(truck.train, drops.get(i - 1).place, drops.get(k).place) < way.blocks(truck.train,
                        drops.get(i - 1).place, drops.get(i).place)) {
                    Collections.swap(drops, i, k);
                }
            }
        }
        return new Haul(haul.train, haul.good, haul.from, List.copyOf(drops), haul.priority);
    }

    private Haul along(Haul haul, Collection<Shelf> shelves, Truck truck, List<Haul> all, Map<String, Truck> known,
            Way way) {
        if (haul.drops.size() != 1 || !haul.good.startsWith("item:") || haul.good.endsWith(":*")) {
            return haul;
        }
        String to = haul.drops.get(0).place;
        List<String> stops = haul.from == null ? List.of(to) : List.of(haul.from, to);
        double left = haul.from == null ? 1
                : 1 - haul.amount() / (double) Math.max(1, truck.load.room(haul.good, stops)), space = 1;
        Map<String, Long> also = new LinkedHashMap<>();
        List<Shelf> rest = new ArrayList<>();
        for (Shelf shelf : shelves) {
            if (shelf.role == Role.STORE && shelf.seen >= 0 && shelf.place.equals(to) && shelf.owner.equals(truck.owner)
                    && shelf.good.startsWith("item:")) {
                if (shelf.good.equals(haul.good)) {
                    space -= haul.amount() / (double) Math.max(1, shelf.room);
                } else if (!shelf.good.endsWith(":*")) rest.add(shelf);
            }
        }
        rest.sort(Comparator.comparingDouble(s -> left(s, all, known)));
        for (Shelf shelf : rest) {
            if (also.containsKey(shelf.good) || also.size() >= ALONG) continue;
            long n = Math.min((long) (space * shelf.room), shelf.room - coming(shelf, all, known));
            if (haul.from == null) {
                n = Math.min(n, truck.load.aboard(shelf.good, stops));
            } else {
                Shelf f = null;
                for (Shelf q : shelves) {
                    if (q.role == Role.SOURCE && q.seen >= 0 && q.place.equals(haul.from) && q.good.equals(shelf.good)
                            && q.owner.equals(shelf.owner)) {
                        f = q;
                    }
                }
                if (f == null) continue;
                long room = truck.load.room(shelf.good, stops);
                double lead = way.blocks(truck.train, haul.from, to) / speed + 2 * handling;
                n = (long) Math.min(Math.min(n, f.have - leaving(f, all, known)),
                        Math.min(left * room,
                            shelf.target + shelf.rate * lead - shelf.have - coming(shelf, all, known)));
                if (n < Math.max(1, shelf.target / 10)) continue;
                left -= n / (double) room;
            }
            if (n <= 0) continue;
            space -= n / (double) Math.max(1, shelf.room);
            also.put(shelf.good, n);
        }
        return also.isEmpty() ? haul
                : new Haul(haul.train, haul.good, haul.from, haul.drops, haul.priority,
                    Collections.unmodifiableMap(also));
    }

    private static final int ALONG = 8;

    private boolean fits(Truck truck, double haul, Collection<Truck> trucks, String good, List<String> stops) {
        if (truck.heavy == haul >= far) return true;
        for (Truck x : trucks) {
            if (x.heavy != truck.heavy && x.owner.equals(truck.owner)
                    && (x.load.room(good, stops) > 0 || x.load.aboard(good, stops) > 0)) {
                return false;
            }
        }
        return true;
    }

    private static long coming(Shelf shelf, List<Haul> all, Map<String, Truck> known) {
        long n = 0;
        for (Haul haul : all) n += haul.to(shelf.place, shelf.good);
        return n;
    }

    private static long leaving(Shelf shelf, List<Haul> all, Map<String, Truck> known) {
        long n = 0;

        for (Haul haul : all) {
            if (shelf.place.equals(haul.from)) {
                n += Math.max(0, haul.goods().getOrDefault(shelf.good, 0L) - aboard(haul, shelf.good, known));
            }
        }
        return n;
    }

    private static long aboard(Haul haul, String good, Map<String, Truck> known) {
        Truck truck = known.get(haul.train);
        return truck == null ? 0 : truck.aboard.getOrDefault(good, 0L);
    }

    private double left(Shelf shelf, List<Haul> all, Map<String, Truck> known) {
        return shelf.target <= 0 ? 1 : (shelf.have + coming(shelf, all, known) - shelf.rate * ahead) / shelf.target;
    }

    private int priority(Shelf shelf, List<Haul> all, Map<String, Truck> known) {
        return left(shelf, all, known) < urgent ? Journal.URGENT : Journal.NORMAL;
    }

    public static final class Relay {
        public static final long WAIT = 3600, LONG = 12000;

        private final Map<String, Long> since = new HashMap<>();

        public boolean over(String train, boolean bad, boolean soon, long now) {
            if (!bad) {
                since.remove(train);
                return false;
            }
            long from = since.computeIfAbsent(train, k -> now);
            return now - from >= (soon ? LONG : WAIT);
        }

        public void drop(String train) {
            since.remove(train);
        }

        public void clear() {
            since.clear();
        }
    }

    public static final class Handling {

        public enum State {
            WORKING, DONE, STUCK, NOTHING
        }

        public static final long STILL = 400, EMPTY = 2400;
        public static final long BATCH = 1200;

        private final boolean load;
        private final long goal;
        private final int patience;
        private long last = -1, start = -1, changed, mark, moved;

        public Handling(boolean load, long goal) {
            this(load, goal, 1);
        }

        public Handling(boolean load, long goal, int patience) {
            this.load = load;
            this.goal = goal;
            this.patience = patience;
        }

        public State step(long aboard, long now) {
            return step(aboard, now, 0);
        }

        public State step(long aboard, long now, long mark) {
            if (start < 0) {
                start = aboard;
                last = aboard;
                changed = now;
                this.mark = mark;
                moved = now;
            }
            if (mark != this.mark) {
                this.mark = mark;
                moved = now;
            }
            if (aboard != last) {
                last = aboard;
                changed = now;
            }
            if (load ? aboard >= goal : aboard <= goal) return State.DONE;
            if (aboard != start && moved > changed && now - moved < STILL && now - changed < BATCH * patience) {
                return State.WORKING;
            }
            if (now - changed >= (aboard != start ? STILL : EMPTY) * patience) {
                return aboard != start ? State.STUCK : State.NOTHING;
            }
            return State.WORKING;
        }
    }
}
