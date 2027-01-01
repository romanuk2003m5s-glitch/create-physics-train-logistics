package kreiat.dispatch.core;

import java.util.*;
import java.util.function.UnaryOperator;

/**
 * How long everything really takes.
 */
public final class Times {
    public static final int KEEP = 5;

    private final Map<String, double[]> seen = new TreeMap<>();

    public void add(String key, double value) {
        double[] old = seen.getOrDefault(key, new double[0]);
        int n = Math.min(KEEP - 1, old.length);
        double[] x = new double[n + 1];
        System.arraycopy(old, old.length - n, x, 0, n);
        x[n] = value;
        seen.put(key, x);
    }

    public int count(String key) {
        double[] x = seen.get(key);
        return x == null ? 0 : x.length;
    }

    public double get(String key, double other) {
        double[] x = seen.get(key);
        if (x == null || x.length == 0) return other;
        x = x.clone();
        Arrays.sort(x);
        int n = x.length;
        return n % 2 == 1 ? x[n / 2] : (x[n / 2 - 1] + x[n / 2]) / 2;
    }

    public Map<String, double[]> all() {
        return Collections.unmodifiableMap(seen);
    }

    public void put(String key, double[] x) {
        seen.put(key, x.length > KEEP ? Arrays.copyOfRange(x, x.length - KEEP, x.length) : x.clone());
    }

    public void forget(String train) {
        seen.keySet().removeIf(k -> k.startsWith(train + "|"));
    }

    public void rename(UnaryOperator<String> f) {
        Map<String, double[]> was = new TreeMap<>(seen);
        seen.clear();
        was.forEach((k, v) -> {
            StringBuilder text = new StringBuilder();
            for (String x : k.split("(?<=[|>])|(?=[|>])")) text.append(f.apply(x));
            seen.put(text.toString(), v);
        });
    }

    public Times copy() {
        Times times = new Times();
        seen.forEach(times::put);
        return times;
    }

    public static String leg(Net net, Net.Leg l) {
        StringBuilder text = new StringBuilder(net.berths.get(l.from()).name())
                .append('>')
                .append(net.berths.get(l.to()).name());
        for (Net.Use use : l.uses()) {
            if (use.berth()) text.append('@').append(net.berths.get(use.res()).name());
        }
        return l.pull() ? text.append('<').toString() : text.toString();
    }

    double ratio(Net net, String train, Net.Leg l, boolean fromStop, boolean toStop) {
        String k = train + "|" + leg(net, l) + "|";
        return get(k + (fromStop ? "s" : "g") + (toStop ? "s" : "g"), get(k, get(train + "|", 1.05)));
    }

    void ratio(Net net, String train, Net.Leg l, boolean fromStop, boolean toStop, double r) {
        String k = train + "|" + leg(net, l) + "|";
        add(k + (fromStop ? "s" : "g") + (toStop ? "s" : "g"), r);
        add(k, r);
        add(train + "|", r);
    }

    double start(String train, boolean cold) {
        return get(train + "|start" + (cold ? "cold" : "warm"), cold ? 120 : 40);
    }

    void start(String train, boolean cold, double ticks) {
        add(train + "|start" + (cold ? "cold" : "warm"), ticks);
    }
}
