package kreiat.dispatch.core;

import java.util.*;
import kreiat.dispatch.core.Net.Leg;

public final class Clock {

    private static final class Run {
        final List<Leg> legs = new ArrayList<>();
        final List<Long> passed = new ArrayList<>();
        long granted, moved = -1;
        boolean cold;
        double length;
    }

    private final Net net;
    private final Times times;
    private final Map<String, Motion> motion;
    private final Map<String, Run> runs = new HashMap<>();

    public Clock(Net net, Times times, Map<String, Motion> motion) {
        this.net = net;
        this.times = times;
        this.motion = motion;
    }

    public void granted(String train, double length, Leg leg, boolean cold, long now) {
        Run run = new Run();
        run.granted = now;
        run.cold = cold;
        run.length = length;
        run.legs.add(leg);
        runs.put(train, run);
    }

    public void extended(String train, Leg leg) {
        Run run = runs.get(train);
        if (run != null) run.legs.add(leg);
    }

    public void moving(String train, long now) {
        Run run = runs.get(train);
        if (run == null || run.moved >= 0) return;
        run.moved = now;
        times.start(train, run.cold, now - run.granted);
    }

    public void passed(String train, long now) {
        Run run = runs.get(train);
        if (run != null) run.passed.add(now);
    }

    public void abort(String train) {
        runs.remove(train);
    }

    public boolean serves(Net n) {
        return net == n;
    }

    public List<Forecast.Rolling> rolling(long now) {
        List<Forecast.Rolling> r = new ArrayList<>();
        runs.forEach((t, x) -> r.add(new Forecast.Rolling(t, List.copyOf(x.legs),
                x.moved >= 0 ? x.moved : Math.max(now, x.granted + Math.round(times.start(t, x.cold))))));
        return r;
    }

    public void arrived(String train, long now) {
        Run run = runs.remove(train);
        if (run == null || run.moved < 0 || run.passed.size() != run.legs.size() - 1) return;
        Motion m = motion.getOrDefault(train, Motion.USUAL);
        Path path = new Path(net, train, run.length, m, times, run.legs);
        double was = 0;
        long t = run.moved;
        for (int i = 0; i < run.legs.size(); i++) {
            boolean last = i + 1 == run.legs.size();
            double x = m.at(last ? path.total() : path.leaves(i + 1), path.total());
            long end = last ? now : run.passed.get(i);

            if (x - was > 40 && end > t) {
                times.ratio(net, train, run.legs.get(i), i == 0, last,
                        Math.max(0.3, Math.min(5, (end - t) / (x - was))));
            }
            was = x;
            t = end;
        }
    }
}
