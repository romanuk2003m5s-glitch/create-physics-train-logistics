package kreiat.dispatch.core;

import java.util.*;
import kreiat.dispatch.core.Net.Leg;
import kreiat.dispatch.core.Net.Use;

/**
 * One uninterrupted run of a train: from start to stop over several legs in a row.
 */
final class Path {

    record Mark(double x, boolean berth, int idx) {}

    final Net net;
    final String train;
    final double length;
    final Motion motion;
    final Times times;
    final List<Leg> legs = new ArrayList<>();
    final List<Double> ends = new ArrayList<>();

    Path(Net net, String train, double length, Motion motion, Times times, List<Leg> legs) {
        this.net = net;
        this.train = train;
        this.length = length;
        this.motion = motion;
        this.times = times;
        legs.forEach(this::add);
    }

    void add(Leg leg) {
        ends.add(total() + leg.length() + leg.slow());
        legs.add(leg);
    }

    double total() {
        return ends.isEmpty() ? 0 : ends.get(ends.size() - 1);
    }

    double leaves(int i) {
        double a = i == 0 ? 0 : ends.get(i - 1);
        return a + Math.min(ends.get(i) - a, length);
    }

    double time(double x) {
        double t = 0, was = 0, total = total();
        for (int i = 0; i < legs.size(); i++) {
            double to = i + 1 < legs.size() ? leaves(i + 1) : total, at = motion.at(Math.min(x, to), total);
            t += (at - was) * times.ratio(net, train, legs.get(i), i == 0, i + 1 == legs.size());
            if (x <= to) return t;
            was = at;
        }
        return t;
    }

    double where(double t) {
        double a = 0, b = total();
        if (t >= time(b)) return b;
        for (int i = 0; i < 40; i++) {
            double m = (a + b) / 2;
            if (time(m) < t) {
                a = m;
            } else {
                b = m;
            }
        }
        return a;
    }

    List<Mark> marks(int i) {
        List<Mark> r = new ArrayList<>();
        Leg leg = legs.get(i);
        double a = i == 0 ? 0 : ends.get(i - 1), b = ends.get(i), tail = leaves(i);
        r.add(new Mark(tail, true, leg.from()));
        int n = leg.uses().size(), k = 0;
        for (Use use : leg.uses()) {
            r.add(new Mark(Math.max(tail, a + Math.min(b - a, length + (b - a - length) * ++k / (n + 1.0))),
                    use.berth(), use.res()));
        }
        return r;
    }
}
