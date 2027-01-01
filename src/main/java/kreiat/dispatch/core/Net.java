package kreiat.dispatch.core;

import java.util.*;

public final class Net {

    public record Berth(int idx, String name, String place, double length, boolean reversible) {}
    public record Res(int idx, String name) {}

    public record Use(int res, int dir, boolean berth) {

        public Use(int res, int dir) {
            this(res, dir, false);
        }
    }

    public record Leg(int idx, int from, int fromEnd, int to, int toEnd, double length, double slow, int bends,
            List<Use> uses, int turn, int zone, double behind, double room) {

        public boolean pull() {
            return turn >= 0;
        }

        boolean turns(int i) {
            return pull() && i >= turn && i < turn + zone;
        }

        double share() {
            return length <= 0 ? 0 : Math.min(1, behind / length);
        }
    }

    public final List<Berth> berths = new ArrayList<>();
    public final List<Res> resources = new ArrayList<>();
    public final List<Leg> legs = new ArrayList<>();
    final List<List<Leg>> out = new ArrayList<>();
    private final Map<String, Integer> berthByName = new HashMap<>(), resByName = new HashMap<>();

    public int berth(String name, String place, double length, boolean reversible) {
        if (berthByName.putIfAbsent(name, berths.size()) != null) {
            throw new IllegalArgumentException("track already exists: " + name);
        }
        berths.add(new Berth(berths.size(), name, place, length, reversible));
        out.add(new ArrayList<>());
        return berths.size() - 1;
    }

    public int res(String name) {
        return resByName.computeIfAbsent(name, n -> {
            resources.add(new Res(resources.size(), n));
            return resources.size() - 1;
        });
    }

    public int berthIdx(String name) {
        Integer i = berthByName.get(name);
        if (i == null) throw new IllegalArgumentException("no such track: " + name);
        return i;
    }

    public void link(String a, int endA, String b, int endB, double length, String... through) {
        List<Use> there = new ArrayList<>(), back = new ArrayList<>();
        for (String s : through) {
            if (s.startsWith("@")) {
                Use use = new Use(berthIdx(s.substring(1)), 0, true);
                there.add(use);
                back.add(0, use);
                continue;
            }
            boolean single = s.startsWith("!");
            int r = res(single ? s.substring(1) : s);
            there.add(new Use(r, single ? 0 : 1));
            back.add(0, new Use(r, single ? 0 : -1));
        }
        leg(berthIdx(a), endA, berthIdx(b), endB, length, there);
        leg(berthIdx(b), endB, berthIdx(a), endA, length, back);
    }

    public Leg leg(int from, int fromEnd, int to, int toEnd, double length, List<Use> uses) {
        return leg(from, fromEnd, to, toEnd, length, 0, 0, uses);
    }

    public Leg leg(int from, int fromEnd, int to, int toEnd, double length, double slow, int bends, List<Use> uses) {
        return leg(from, fromEnd, to, toEnd, length, slow, bends, uses, -1, 0, 0, Double.MAX_VALUE);
    }

    public Leg pull(int from, int fromEnd, int to, int toEnd, double length, double slow, int bends, List<Use> uses,
            int turn, int zone, double behind, double room) {
        if (turn < 0 || zone < 1 || turn + zone > uses.size()) {
            throw new IllegalArgumentException("no section for the turn");
        }
        return leg(from, fromEnd, to, toEnd, length, slow, bends, uses, turn, zone, behind, room);
    }

    private Leg leg(int from, int fromEnd, int to, int toEnd, double length, double slow, int bends, List<Use> uses,
            int turn, int zone, double behind, double room) {
        if (from == to) throw new IllegalArgumentException("leg to the same track");
        if ((fromEnd | toEnd) >> 1 != 0) throw new IllegalArgumentException("a track end is 0 or 1");
        Leg l = new Leg(legs.size(), from, fromEnd, to, toEnd, length, slow, bends, List.copyOf(uses), turn, zone,
                behind, room);
        legs.add(l);
        out.get(from).add(l);
        return l;
    }

    public Set<Integer> place(String place) {
        Set<Integer> s = new TreeSet<>();
        for (Berth berth : berths) {
            if (berth.place.equals(place)) s.add(berth.idx);
        }
        if (s.isEmpty()) throw new IllegalArgumentException("no such place: " + place);
        return s;
    }

    static int pos(int berth, int end, boolean back) {
        return berth * 4 + (back ? 2 : 0) + end;
    }

    static int next(int pos, Leg leg) {
        return leg.to * 4 + (pos & 2 ^ (leg.fromEnd == (pos & 1) ? 2 : 0) ^ (leg.pull() ? 2 : 0)) + leg.toEnd;
    }

    static int front(int pos) {
        return (pos & 2) != 0 ? pos & 1 : 1 - (pos & 1);
    }

    public boolean blind(int berth) {
        return door(berth) >= 0;
    }

    public int door(int berth) {
        int r = -1;
        for (Leg leg : out.get(berth)) {
            if (!leg.pull()) {
                if (r >= 0 && r != leg.fromEnd) return -1;
                r = leg.fromEnd;
            }
        }
        return r;
    }

    private final Map<Integer, Set<Integer>> sides = new HashMap<>();

    public int exit(int berth, Set<Integer> then) {
        Set<Integer> a = beyond(berth, 0), b = beyond(berth, 1);
        boolean x = !Collections.disjoint(a, then), y = !Collections.disjoint(b, then);
        return x != y ? x ? 0 : 1 : x || a.size() == b.size() ? -1 : a.size() > b.size() ? 0 : 1;
    }

    private Set<Integer> beyond(int berth, int end) {
        Set<Integer> r = sides.get(2 * berth + end);
        if (r != null) return r;
        r = new HashSet<>();
        Deque<Integer> q = new ArrayDeque<>(List.of(berth));
        while (!q.isEmpty()) {
            int b = q.poll();
            for (Leg leg : out.get(b)) {
                if (leg.pull() || leg.to == berth || b == berth && leg.fromEnd != end || r.contains(leg.to)) {
                    continue;
                }
                boolean through = false;
                if (b != berth) {
                    for (Use use : leg.uses) through |= use.berth() && use.res() == berth;
                }
                if (through) continue;
                r.add(leg.to);
                q.add(leg.to);
            }
        }
        sides.put(2 * berth + end, r);
        return r;
    }

    public boolean canLeave(int pos, Leg leg, boolean turns) {
        return leg.from == pos >> 2 && (leg.fromEnd != (pos & 1) || turns && berths.get(leg.from).reversible);
    }
}
