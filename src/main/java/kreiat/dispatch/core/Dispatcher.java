package kreiat.dispatch.core;

import java.util.*;
import java.util.function.IntUnaryOperator;

public final class Dispatcher {

    public interface Work {

        default boolean canStart() {
            return true;
        }

        default boolean busy() {
            return false;
        }

        default Set<Integer> berths(String train) {
            return null;
        }

        default int face(String train, int berth) {
            return -1;
        }

        default boolean pulls(String train) {
            return false;
        }

        boolean step(String train, long now);
    }

    public record Stop(String place, Work work) {}

    public record Trip(String id, String client, int priority, String onlyTrain, List<Stop> stops, String then) {

        public Trip(String id, String client, int priority, String onlyTrain, List<Stop> stops) {
            this(id, client, priority, onlyTrain, stops, null);
        }
    }

    private static final class Queued {
        final Trip trip;
        final long since;

        Queued(Trip t, long s) {
            trip = t;
            since = s;
        }
    }

    private static final class Run {
        final Trip trip;
        int stop, told = -1;
        boolean asked, working;
        long arrivedAt;

        Run(Trip t) {
            trip = t;
        }
    }

    public long maxStand = 2400;
    public long maxBusy = 24000;
    public final String owner;
    private final Journal journal;
    private final Set<String> trains = new LinkedHashSet<>();
    private final List<Queued> queue = new ArrayList<>();
    private final Map<String, Run> runs = new LinkedHashMap<>();
    private final Map<String, Long> servedClients = new HashMap<>();
    private final List<String> finished = new ArrayList<>();
    private boolean stopped;
    private long turn;

    public Dispatcher(String owner, Journal journal) {
        this.owner = owner;
        this.journal = journal;
    }

    public void addTrain(String id) {
        if (!journal.owner(id).equals(owner)) throw new IllegalArgumentException("not the owner of train: " + id);
        trains.add(id);
    }

    public void addTrip(Trip trip, long now) {
        if (trip.stops.isEmpty()) throw new IllegalArgumentException("trip without stops");
        for (Stop stop : trip.stops) journal.net.place(stop.place);
        if (trip.onlyTrain != null && !trains.contains(trip.onlyTrain)) {
            throw new IllegalArgumentException("not the owner of train: " + trip.onlyTrain);
        }
        queue.add(new Queued(trip, now));
    }

    void adopt(String train, Trip trip) {
        Run run = new Run(trip);
        run.asked = journal.hasGoal(train);
        runs.put(train, run);
    }

    public void stop(boolean stop) {
        if (stopped == stop) return;
        stopped = stop;
        if (stop) {
            runs.forEach((t, r) -> {
                if (r.asked) {
                    journal.cancel(t);
                    r.asked = false;
                }
            });
        }
    }

    public List<String> finished() {
        return finished;
    }

    public void arrived(String train, long now) {
        arrived(train, now, false);
    }

    public void arrived(String train, long now, boolean wide) {
        boolean goal = journal.arrived(train, wide);
        Run run = runs.get(train);
        if (goal && run != null && run.asked) start(train, run, now);
    }

    private Set<Integer> to(Stop stop, String train) {
        Set<Integer> b = stop.work.berths(train);
        return b == null ? journal.net.place(stop.place) : b;
    }

    private static IntUnaryOperator face(Stop stop, String train) {
        return b -> stop.work.face(train, b);
    }

    private void start(String train, Run run, long now) {
        run.asked = false;
        run.working = true;
        run.arrivedAt = now;
        journal.ready(train, false);
    }

    private void tell(String train, Run run) {
        if (run.told == run.stop) return;
        run.told = run.stop;
        journal.heading(train, run.stop + 1 < run.trip.stops.size() ? run.trip.stops.get(run.stop + 1).place
                : run.trip.then != null ? run.trip.then : run.trip.stops.get(0).place);
    }

    public void tick(long now) {
        for (Iterator<Map.Entry<String, Run>> it = runs.entrySet().iterator(); it.hasNext();) {
            var e = it.next();
            String t = e.getKey();
            Run run = e.getValue();
            Stop s = run.trip.stops.get(run.stop);
            tell(t, run);
            if (run.working) {
                if (s.work.step(t, now)) {
                    run.working = false;
                    journal.ready(t, true);
                    if (++run.stop == run.trip.stops.size()) {
                        finished.add(run.trip.id);
                        it.remove();
                        continue;
                    }
                } else if (now - run.arrivedAt > (s.work.busy() ? maxBusy : maxStand) && journal.inTheWay(t)) {
                    run.working = false;
                    journal.ready(t, true);
                    continue;
                } else {
                    continue;
                }
                s = run.trip.stops.get(run.stop);
                tell(t, run);
            }
            if (run.asked && !s.work.canStart()) {
                journal.cancel(t);
                run.asked = false;
            }
            if (run.asked) {
                if (journal.stands(t, to(s, t), face(s, t)) && journal.arrived(t)) start(t, run, now);
                continue;
            }
            if (stopped || !s.work.canStart()) continue;
            journal.pulls(t, s.work.pulls(t));
            Set<Integer> to = to(s, t);
            if (to.isEmpty()) continue;
            if (journal.stands(t, to, face(s, t))) {
                if (!journal.inTheWay(t)) start(t, run, now);
                continue;
            }
            String then = run.stop + 1 < run.trip.stops.size() ? run.trip.stops.get(run.stop + 1).place : run.trip.then;
            journal.request(t, to, face(s, t), then == null ? null : journal.net.place(then), run.trip.priority);
            run.asked = true;
        }
        if (!stopped) assign(now);
    }

    private void assign(long now) {
        List<Queued> order = new ArrayList<>(queue);
        order.sort(Comparator.comparingLong((Queued queued) ->
                -(queued.trip.priority + (now - queued.since) / journal.agingTicks)).thenComparingLong(q ->
                servedClients.getOrDefault(q.trip.client, 0L)).thenComparingLong(q -> q.since));
        for (Queued queued : order) {
            if (runs.size() == trains.size()) return;
            Stop first = queued.trip.stops.get(0);
            if (!first.work.canStart()) continue;
            String best = null;
            double d = Double.POSITIVE_INFINITY;
            for (String t : trains) {
                if (!runs.containsKey(t) && (queued.trip.onlyTrain == null || queued.trip.onlyTrain.equals(t))) {
                    journal.pulls(t, first.work.pulls(t));
                    double x = journal.distance(t, to(first, t));
                    if (x < d) {
                        d = x;
                        best = t;
                    }
                }
            }
            if (best == null) continue;
            queue.remove(queued);
            servedClients.put(queued.trip.client, ++turn);
            runs.put(best, new Run(queued.trip));
            return;
        }
    }
}
