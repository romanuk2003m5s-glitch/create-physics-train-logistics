package kreiat.dispatch.core;

import java.util.*;
import kreiat.dispatch.core.Dispatcher.*;

public final class Tests {

    static void ok(boolean b, String m) {
        if (!b) throw new AssertionError(m);
    }

    interface T {

        String run() throws Exception;
    }

    static Work dwell(int ticks) {
        return new Work() {
            long from = -1;

            public boolean step(String t, long now) {
                if (from < 0) from = now;
                return now - from >= ticks;
            }
        };
    }

    static Stop to(String place) {
        return new Stop(place, dwell(100));
    }

    static Trip trip(String id, String client, int pr, String train, Stop... stop) {
        return new Trip(id, client, pr, train, List.of(stop));
    }

    static void runAll(Sim sim, int trips, long limit) {
        long last = sim.now;
        int had = sim.done();
        while (sim.done() < trips) {
            sim.step();
            if (sim.done() > had) {
                had = sim.done();
                last = sim.now;
            }
            ok(sim.now - last < limit, "затор: " + had + " з " + trips + ", " + sim.state());
        }
    }

    static Net line(int k, int loops, boolean rev) {
        Net net = new Net();
        List<List<String>> st = new ArrayList<>();
        for (int i = 0; i <= loops + 1; i++) {
            boolean end = i == 0 || i > loops;
            String p = i == 0 ? "Захід" : end ? "Схід" : "Р" + i;
            List<String> l = new ArrayList<>();
            for (int a = 1; a <= (end ? k : 2); a++) {
                net.berth(p + "-" + a, p, 100, end || rev);
                l.add(p + "-" + a);
            }
            st.add(l);
        }
        for (int i = 0; i <= loops; i++) {
            for (String a : st.get(i)) {
                for (String b : st.get(i + 1)) {
                    net.link(a, 1, b, 0, 600, "ст" + i + "сх", "пер" + i, "ст" + (i + 1) + "зх");
                }
            }
        }
        return net;
    }

    static String jammedLoops() {
        for (boolean rev : new boolean[] {true, false}) {
            Sim sim = new Sim(line(2, 2, rev), 1);
            var d = sim.depot("Рута");
            sim.train("С1", d, 80, "Р1-1", 0);
            sim.train("С2", d, 80, "Р1-2", 0);
            sim.train("З1", d, 80, "Р2-1", 1);
            sim.train("З2", d, 80, "Р2-2", 1);
            for (String t : List.of("С1", "С2")) d.addTrip(trip(t, "Рута", 0, t, to("Схід")), 0);
            for (String t : List.of("З1", "З2")) d.addTrip(trip(t, "Рута", 0, t, to("Захід")), 0);
            if (rev) {
                runAll(sim, 4, 60000);
            } else {
                for (int i = 0; i < 3000; i++) sim.step();
                ok(sim.moves == 0, "рушив у глухий кут");
                ok(sim.j.reason("С1").why() == Journal.Why.NO_TRACK, "причина " + sim.j.reason("С1"));
            }
        }

        for (int seed = 0; seed < 30; seed++) {
            Sim sim = new Sim(line(4, 2, false), seed);
            var d = sim.depot("Рута");
            int n = 0;
            for (int i = 1; i <= 3; i++) {
                sim.train("С" + i, d, 80, "Захід-" + i, 0);
                sim.train("З" + i, d, 80, "Схід-" + i, 1);
            }
            for (int r = 0; r < 6; r++) {
                for (int i = 1; i <= 3; i++) {
                    d.addTrip(trip("с" + n++, "Рута", 0, "С" + i, to(r % 2 == 0 ? "Схід" : "Захід")), 0);
                    d.addTrip(trip("з" + n++, "Рута", 0, "З" + i, to(r % 2 == 0 ? "Захід" : "Схід")), 0);
                }
            }
            runAll(sim, n, 120000);
        }
        return "осаджування розв'язує, без нього - причина, з кінців 30 разів без затору";
    }

    static String swap() {
        Sim sim = new Sim(line(1, 1, true), 2);
        var d = sim.depot("Рута");
        sim.train("А", d, 80, "Захід-1", 0);
        sim.train("Б", d, 80, "Схід-1", 1);
        d.addTrip(trip("1", "Рута", 0, "А", to("Схід")), 0);
        d.addTrip(trip("2", "Рута", 0, "Б", to("Захід")), 0);
        runAll(sim, 2, 30000);
        ok(sim.j.at("А").equals("Схід-1") && sim.j.at("Б").equals("Захід-1"), sim.state());

        Net net = line(1, 1, true);
        Sim q = new Sim(net, 3);
        var e = q.depot("Рута");
        net.berth("далеко", "Далеко", 500, true);
        q.j = new Journal(net);
        var f = new Dispatcher("Рута", q.j);
        q.ds.set(0, f);
        q.onBerth.add(new HashSet<>());
        q.train("Довгий", f, 300, "далеко", 0);
        q.j.request("Довгий", net.place("Схід"), 0);
        q.step();
        ok(q.j.reason("Довгий").why() == Journal.Why.NO_WAY, q.state());
        return "помінялися місцями; задовгому відмовлено з причиною";
    }

    static String factory() {
        Sim sim = new Sim(line(1, 1, true), 4);
        var d = sim.depot("Рута");
        int[] product = {0};
        sim.train("А", d, 80, "Р1-1", 0);
        sim.train("Б", d, 80, "Захід-1", 0);
        Work take = new Work() {

            public boolean step(String t, long now) {
                return product[0] > 0 && product[0]-- > 0;
            }
        };
        Work give = new Work() {

            public boolean step(String t, long now) {
                product[0]++;
                return true;
            }
        };
        d.addTrip(trip("продукт", "Рута", 0, "А", new Stop("Схід", take)), 0);
        for (int i = 0; i < 100; i++) sim.step();
        ok(sim.j.at("А").equals("Схід-1") && sim.done() == 0, "А має чекати на заводі " + sim.state());
        d.addTrip(trip("сировина", "Рута", 0, "Б", new Stop("Схід", give)), sim.now);
        runAll(sim, 2, 60000);
        return "той, що чекав, пропустив сировину й забрав продукт";
    }

    static String pouring() {
        String r = "";
        for (boolean busy : new boolean[] {true, false}) {
            Sim sim = new Sim(line(1, 1, true), 4);
            var d = sim.depot("Рута");
            boolean[] left = {false}, done = {false};
            long[] at = {-1};
            sim.train("А", d, 80, "Р1-1", 0);
            sim.train("Б", d, 80, "Захід-1", 0);
            Work pour = new Work() {

                public boolean step(String t, long now) {
                    if (at[0] < 0) at[0] = now;
                    return done[0] = now - at[0] >= 4000;
                }

                public boolean busy() {
                    return busy;
                }
            };
            d.addTrip(trip("налив", "Рута", 0, "А", new Stop("Схід", pour)), 0);
            for (int i = 0; i < 100; i++) sim.step();
            d.addTrip(trip("слідом", "Рута", 0, "Б", new Stop("Схід", (t, now) -> true)), sim.now);
            for (int i = 0; i < 20000 && sim.done() < 2; i++) {
                sim.step();
                if (at[0] >= 0 && !done[0] && !"Схід-1".equals(sim.j.at("А"))) left[0] = true;
            }
            ok(sim.done() == 2, "обидва мають доїхати " + sim.state());
            ok(left[0] != busy, busy ? "відсунули посеред наливу" : "не відсунули того, хто просто стоїть");
            r += (busy ? "наливався - дочекались" : ", стояв - відсунули");
        }
        return r;
    }

    static Net random(Random r, int stations) {
        Net net = new Net();
        List<List<String>> st = new ArrayList<>();
        for (int i = 0; i < stations; i++) {
            List<String> l = new ArrayList<>();
            int k = 2 + r.nextInt(3);
            for (int a = 0; a < k; a++) {
                String b = "М" + i + "-" + a;
                net.berth(b, "М" + i, 200, true);
                l.add(b);
            }
            st.add(l);
        }

        for (int i = 1; i < stations; i++) join(net, st, r.nextInt(i), i, "п" + i, r);
        for (int i = 0; i < stations / 5; i++) {
            int a = r.nextInt(stations), b = r.nextInt(stations);
            if (a != b) join(net, st, a, b, "к" + i, r);
        }
        return net;
    }

    static void loop(Net net, String x, int ex, String y, int ey, double len, String id, double fit) {
        for (String side : List.of("п", "б")) {
            String b = id + side;
            if (net.resources.stream().noneMatch(r -> r.name().equals("роз" + b))) {
                net.res("роз" + b);
                net.berth(b, b, fit, true);
            }
            boolean new1 = net.legs.stream().noneMatch(l -> net.berths.get(l.from())
                    .name()
                    .equals(x) && l.fromEnd() == ex && net.berths.get(l.to())
                    .name()
                    .equals(b)), new2 = net.legs.stream().noneMatch(l -> net.berths.get(l.from())
                    .name()
                    .equals(y) && l.fromEnd() == ey && net.berths.get(l.to())
                    .name()
                    .equals(b));
            if (new1) {
                net.link(x, ex, b, 0, len / 2, "!" + x.split("-")[0] + "г" + ex, "1" + id, "!1с" + id);
            }
            if (new2) {
                net.link(b, 1, y, ey, len / 2, "!2с" + id, "2" + id, "!" + y.split("-")[0] + "г" + ey);
            }
            net.link(x, ex, y, ey, len, "!" + x.split("-")[0] + "г" + ex, "1" + id, "!1с" + id, "@" + b, "!2с" + id,
                    "2" + id, "!" + y.split("-")[0] + "г" + ey);
        }
    }

    static void join(Net net, List<List<String>> st, int a, int b, String id, Random random) {
        int ea = random.nextInt(2), eb = random.nextInt(2);
        double len = 300 + random.nextInt(2000);
        if (random.nextInt(3) == 0) {
            double fit = 60 + random.nextInt(150);
            for (String x : st.get(a)) {
                for (String y : st.get(b)) loop(net, x, ea, y, eb, len, "о" + id, fit);
            }
            return;
        }
        for (String x : st.get(a)) {
            for (String y : st.get(b)) {
                net.link(x, ea, y, eb, len, "!г" + a + ea, "пер" + id, "!г" + b + eb);
            }
        }
    }

    static String big(int seeds, int from, int trips, boolean breakdowns) {
        long moves = 0, yields = 0, worst = 0, ticks = 0, spent = 0;
        int same = 0;
        for (int seed = from; seed < from + seeds; seed++) {
            Random r = new Random(seed);
            Net net = random(r, 18);
            Sim sim = new Sim(net, seed);
            var a = sim.depot("Рута");
            var b = sim.depot("Арсен");
            for (int i = 0; i < 20; i++) {
                sim.train("п" + i, i % 3 == 0 ? a : b, 50 + r.nextInt(150), "М" + i % 18 + "-" + i / 18, r.nextInt(2));
            }
            for (int i = 0; i < 20; i += 3) sim.j.heavy("п" + i, true);
            for (int i = 0; i < trips; i++) {
                boolean ra = i % 2 == 0;
                List<Stop> l = new ArrayList<>();
                for (int k = 0; k <= r.nextInt(3); k++) {
                    l.add(new Stop("М" + r.nextInt(18), dwell(r.nextInt(600))));
                }
                (ra ? a
                        : b).addTrip(new Trip("р" + i, ra ? "Рута" : "Арсен", r.nextInt(12) == 0 ? 1 + r.nextInt(3) : 0,
                            null, l), 0);
            }
            if (breakdowns) sim.breakEvery = 3000;
            try {
                runAll(sim, trips, 100000);
            } catch (AssertionError assertionError) {
                throw new AssertionError("seed " + seed + ": " + assertionError.getMessage());
            }
            moves += sim.moves;
            yields += sim.yields;
            worst = Math.max(worst, sim.worst);
            spent += sim.spent;
            ticks += sim.now / 10;
            same = Math.max(same, sim.maxSame);
        }
        return String.format(Locale.ROOT,
                "%d мереж × %d рейсів, %d ходів (%d відсунути), попутних до %d, журнал: середнє %.2f мс, найдовше %.0f мс",
                seeds, trips, moves, yields, same, spent / 1e6 / ticks, worst / 1e6);
    }

    static void cut() {
        Net net = new Net();
        for (String p : List.of("А", "Б", "В")) net.berth(p, p, 100, true);
        net.link("А", 1, "Б", 0, 500, "аб");
        net.link("Б", 1, "В", 0, 500, "бв");
        Sim sim = new Sim(net, 5);
        var d = sim.depot("Рута");
        sim.train("X", d, 80, "Б", 0);
        sim.train("Y", d, 80, "А", 0);
        ok(sim.j.cutBy("Y", net.place("В")) == null, "справний, а винен");
        sim.halted.add("X");
        sim.j.broken("X", "немає пального");
        ok(sim.j.distance("Y", net.place("В")) == Planner.INF
                && "X".equals(sim.j.cutBy("Y", net.place("В"))), "винен " + sim.j.cutBy("Y", net.place("В")));
        ok(sim.j.distance("Y", net.place("В")) == Planner.INF, "після перевірки дорога відкрилася");
        sim.j.close("аб", true);
        ok(sim.j.cutBy("Y", net.place("В")) == null, "дорогу закрито, а винен X");
    }

    static String broken() {
        Net net = new Net();
        for (String p : List.of("А", "Б", "В")) {
            for (int i = 1; i <= 3; i++) net.berth(p + i, p, 100, true);
        }
        for (int i = 1; i <= 3; i++) {
            for (int k = 1; k <= 3; k++) {
                net.link("А" + i, 1, "Б" + k, 0, 500, "а", "аб", "б");
                net.link("Б" + i, 1, "В" + k, 0, 500, "б2", "бв", "в");
                net.link("А" + i, 0, "В" + k, 1, 900, "а0", "ав", "в1");
            }
        }
        Sim sim = new Sim(net, 5);
        var d = sim.depot("Рута");
        sim.train("X", d, 80, "А1", 0);
        sim.train("Y", d, 80, "А2", 0);
        sim.train("Z", d, 80, "В1", 1);
        d.addTrip(trip("x", "Рута", 0, "X", to("Б")), 0);
        while (!sim.onRes.get(net.res("аб")).containsKey("X")) sim.step();
        sim.halted.add("X");
        sim.j.broken("X", "немає пального");
        for (int i = 0; i < 10; i++) {
            d.addTrip(trip("y" + i, "Рута", 0, "Y", to(i % 2 == 0 ? "Б" : "А")), sim.now);
            d.addTrip(trip("z" + i, "Рута", 0, "Z", to(i % 2 == 0 ? "А" : "В")), sim.now);
        }
        runAll(sim, 20, 60000);
        ok(sim.j.reason("X").why() == Journal.Why.BROKEN, "причина " + sim.j.reason("X"));
        ok(sim.j.cutBy("Y", net.place("В")) == null
                || sim.j.distance("Y", net.place("В")) == Planner.INF, "обхід є, а винен X");
        cut();
        sim.halted.clear();
        sim.j.broken("X", null);
        runAll(sim, 21, 60000);

        d.addTrip(trip("ще", "Рута", 0, "Y", to("Б")), sim.now);
        sim.j.close("аб", true);
        runAll(sim, 22, 60000);
        return "решта обминула зламаного, він доїхав після ремонту; закритий перегін обминають";
    }

    static String litter() {
        Net net = new Net();
        for (String p : List.of("А", "Б")) {
            for (int i = 1; i <= 2; i++) net.berth(p + i, p, 100, true);
        }
        for (int i = 1; i <= 2; i++) {
            for (int k = 1; k <= 2; k++) net.link("А" + i, 1, "Б" + k, 0, 500, "а", "аб", "б");
        }
        Sim sim = new Sim(net, 3);
        var d = sim.depot("Рута");
        sim.train("X", d, 80, "А1", 0);
        sim.train("Y", d, 80, "А2", 0);
        Set<Integer> bad = new TreeSet<>();
        for (Net.Leg leg : net.legs) bad.add(leg.idx());
        sim.j.litter(bad);
        sim.j.sweeps("Y", bad);
        d.addTrip(trip("x", "Рута", 0, "X", to("Б")), 0);
        for (int i = 0; i < 300; i++) sim.step();
        ok(!sim.j.moving("X") && sim.j.at("X").equals("А1")
                && sim.done() == 0, "звичайний: " + sim.j.reason("X") + " " + sim.state());
        ok(Double.isInfinite(sim.j.distance("X", net.place("Б"))) && sim.j.distance("Y", net.place("Б")) < 1e6,
                "дорога: " + sim.j.distance("X", net.place("Б")) + " " + sim.j.distance("Y", net.place("Б")));
        Journal journal = sim.j.copy();
        journal.litter(Set.of());
        ok(!Double.isInfinite(journal.distance("X", net.place("Б"))), "копія без блоків");
        d.addTrip(trip("y", "Рута", 0, "Y", to("Б")), sim.now);
        runAll(sim, 1, 20000);
        ok(!sim.j.moving("X"), "звичайний поїхав через блоки");
        sim.j.litter(Set.of());
        sim.j.sweeps("Y", Set.of());
        runAll(sim, 2, 20000);
        return "звичайний чекав, очиститель проїхав, потім поїхали всі";
    }

    static String oneTick() {
        Sim sim = new Sim(line(2, 0, true), 6);
        var a = sim.depot("Рута");
        var b = sim.depot("Арсен");
        sim.train("Р", a, 80, "Захід-1", 0);
        sim.train("А", b, 80, "Схід-1", 1);
        sim.j.request("Р", sim.net.place("Схід"), 0);
        sim.j.request("А", sim.net.place("Захід"), 0);
        var p = sim.j.tick(1);
        ok(p.size() == 1, "дозволів " + p.size());
        String other = p.get(0).train().equals("Р") ? "А" : "Р";
        ok(sim.j.reason(other).why() != Journal.Why.NONE
                && sim.j.reason(other).other().equals(p.get(0).train()), "" + sim.j.reason(other));
        return "дозвіл отримав один, другий знає, кого чекає";
    }

    static String depotStop() {
        Sim sim = new Sim(line(4, 3, true), 7);
        var a = sim.depot("Рута");
        var b = sim.depot("Арсен");
        for (int i = 1; i <= 2; i++) {
            sim.train("Р" + i, a, 80, "Захід-" + i, 0);
            sim.train("А" + i, b, 80, "Схід-" + i, 1);
        }
        for (int i = 0; i < 40; i++) {
            a.addTrip(trip("р" + i, "Рута", 0, null, to(i % 2 == 0 ? "Схід" : "Захід")), 0);
            b.addTrip(trip("а" + i, "Арсен", 0, null, to(i % 2 == 0 ? "Захід" : "Схід")), 0);
        }
        for (int i = 0; i < 300; i++) sim.step();
        b.stop(true);
        int had = b.finished().size();
        while (a.finished().size() < 40) {
            sim.step();
            ok(sim.now < 1_000_000, "Рута стоїть " + sim.state());
        }
        ok(b.finished().size() <= had + 2, "зупинене депо їздить");
        b.stop(false);
        runAll(sim, 80, 60000);
        return "Рута їздить без Арсена, Арсен продовжив після «Стоп»";
    }

    static String changedMind() {
        Sim sim = new Sim(line(1, 3, true), 3);
        var a = sim.depot("Рута");
        boolean[] go = {true};
        sim.train("Р", a, 80, "Захід-1", 0);
        a.addTrip(new Trip("р", "Рута", 0, "Р", List.of(new Stop("Схід", new Work() {

            public boolean step(String t, long now) {
                return true;
            }

            public boolean canStart() {
                return go[0];
            }
        }))), 0);
        while (sim.moves == 0) sim.step();
        go[0] = false;
        long had = sim.moves;
        for (int i = 0; i < 2000; i++) sim.step();
        ok(!sim.j.moving("Р") && sim.j.at("Р").startsWith("Р1") && sim.moves == had, "поїхав далі: " + sim.state());
        var b = sim.depot("Арсен");
        sim.train("А", b, 80, "Схід-1", 1);
        b.addTrip(trip("а", "Арсен", 0, null, to("Захід")), 0);
        runAll(sim, 1, 60000);
        go[0] = true;
        b.addTrip(trip("а2", "Арсен", 0, null, to("Схід")), 0);
        sim.step();
        while (sim.done() < 2 && sim.now < 200000) sim.step();
        ok(sim.done() >= 2, "не продовжив: " + sim.state());
        return "став на Р1, пропустив зустрічного, потім продовжив";
    }

    static String fair() {
        Sim sim = new Sim(line(6, 2, true), 8);
        var a = sim.depot("Рута");
        var b = sim.depot("Арсен");
        for (int i = 1; i <= 2; i++) sim.train("Р" + i, a, 80, "Захід-" + i, 0);
        for (int i = 1; i <= 4; i++) sim.train("А" + i, b, 80, "Схід-" + i, 1);
        for (int i = 0; i < 400; i++) {
            a.addTrip(trip("р" + i, "Рута", 0, null, to(i % 2 == 0 ? "Схід" : "Захід")), 0);
            b.addTrip(trip("а" + i, "Арсен", 3, null, to(i % 2 == 0 ? "Захід" : "Схід")), 0);
        }
        while (sim.now < 200000) sim.step();
        double x = a.finished().size() / 2.0, y = b.finished().size() / 4.0;
        ok(x > 0 && y > 0 && x >= y * 0.7, "на потяг: Рута " + x + ", Арсен " + y);
        return "рейсів на потяг: Рута " + x + ", Арсен " + y + "; попутних на перегоні до " + sim.maxSame;
    }

    static double run(int prio, int emergencies) {
        Sim sim = new Sim(line(4, 3, true), 11);
        var d = sim.depot("Рута");
        double sum = 0;
        for (int i = 1; i <= 3; i++) {
            sim.train("С" + i, d, 80, "Захід-" + i, 0);
            if (i < 3) sim.train("З" + i, d, 80, "Схід-" + i, 1);
        }
        sim.train("А", d, 80, "Схід-3", 1);
        int n = 0;
        for (int k = 0; k < emergencies; k++) {
            for (int r = 0; r < 3; r++) {
                for (int i = 1; i <= 3; i++) {
                    d.addTrip(trip("с" + n++, "Рута", 0, "С" + i, to((r + k * 3) % 2 == 0 ? "Схід" : "Захід")),
                            sim.now);
                    if (i < 3) {
                        d.addTrip(trip("з" + n++, "Рута", 0, "З" + i, to((r + k * 3) % 2 == 0 ? "Захід" : "Схід")),
                                sim.now);
                    }
                }
            }
            for (int i = 0; i < 60 + 7 * k; i++) sim.step();
            long t = sim.now;
            d.addTrip(trip("а" + k, "Рута", prio, "А", to(k % 2 == 0 ? "Захід" : "Схід")), t);
            while (!d.finished().contains("а" + k)) {
                sim.step();
                ok(sim.now - t < 60000, "аварійний стоїть " + sim.state());
            }
            sum += sim.now - t;
            runAll(sim, n + k + 1, 60000);
        }
        return sum / emergencies;
    }

    static String emergency() {
        double usual = run(0, 12), first = run(3, 12);
        ok(first < usual * 0.75, "звичайний " + usual + ", аварійний " + first);
        return String.format("рейс на людній одноколійці: звичайний %.0f с, аварійний %.0f с, решта доїхала",
                usual / 20, first / 20);
    }

    static double shuttle(boolean keep, int others) {
        Sim sim = new Sim(line(3, 1, true), 5);
        var d = sim.depot("Рута");
        sim.j.keepTicks = keep ? 200 : -1;
        List<Stop> l = new ArrayList<>();
        for (int i = 0; i < 20; i++) l.add(new Stop(i % 2 == 0 ? "Схід" : "Захід", dwell(60)));
        sim.train("А", d, 80, "Захід-1", 0);
        for (int i = 2; i <= 3; i++) {
            sim.train("С" + i, d, 80, "Захід-" + i, 0);
            sim.train("З" + i, d, 80, "Схід-" + i, 1);
        }
        d.addTrip(new Trip("а", "Рута", 3, "А", l), 0);
        int n = 0;
        for (int r = 0; r < others; r++) {
            for (int i = 2; i <= 3; i++) {
                d.addTrip(trip("с" + n++, "Рута", 0, "С" + i, to(r % 2 == 0 ? "Схід" : "Захід")), 0);
                d.addTrip(trip("з" + n++, "Рута", 0, "З" + i, to(r % 2 == 0 ? "Захід" : "Схід")), 0);
            }
        }
        while (!d.finished().contains("а")) {
            sim.step();
            ok(sim.now < 400000, sim.state());
        }
        double t = sim.now;
        runAll(sim, n + 1, 60000);
        return t;
    }

    static String keeping() {
        double one = shuttle(true, 0), a = shuttle(false, 12), b = shuttle(true, 12);
        String r = String.format("20 поїздок аварійного: сам %.0f с, без броні %.0f с, з бронею %.0f с", one / 20,
                a / 20, b / 20);
        ok(b < a, r);
        return r;
    }

    static String reach() {
        Supply sup = new Supply();
        List<Supply.Shelf> l = new ArrayList<>();
        for (String s : new String[] {"Завод", "Близько", "Далеко"}) {
            var x = new Supply.Shelf(s, "f:лава", "Рута", s.equals("Завод") ? Supply.Role.SOURCE : Supply.Role.STORE,
                    100);
            x.see(s.equals("Завод") ? 1000 : 0, 1000, false, 1);
            l.add(x);
        }
        Supply.Way way = (id, a, b) -> a.equals(b) ? 0 : a.equals("Далеко") || b.equals("Далеко") ? 3000 : 500;
        Map<String, String> got = new TreeMap<>();
        for (String no : new String[] {"", "Близько", "Далеко", "великий"}) {
            List<Supply.Truck> t = new ArrayList<>();
            for (String id : new String[] {"великий", "малий"}) {
                t.add(new Supply.Truck(id, "Рута", id.equals("великий"), true, "Завод", Map.of(), new Supply.Load() {

                    public long room(String g, List<String> p) {
                        return p.contains(no) || id.equals("великий") && no.equals("великий") ? 0 : 200;
                    }

                    public long aboard(String g, List<String> p) {
                        return 0;
                    }
                }));
            }
            StringBuilder text = new StringBuilder();
            for (var h : sup.plan(l, t, List.of(), way)) {
                for (var d : h.drops()) text.append(h.train()).append('>').append(d.place()).append(' ');
            }
            got.put(no, text.toString().trim());
        }
        if (!got.get("").contains("великий>Далеко") || !got.get("").contains("малий>Близько")) {
            throw new AssertionError("усе дістає: " + got);
        }
        if (got.get("Близько").contains("Близько") || got.get("Далеко").contains("Далеко")) {
            throw new AssertionError("рейс туди, куди не дістає: " + got);
        }
        if (!got.get("великий").contains("малий>") || got.get("великий").contains("великий>")) {
            throw new AssertionError("малий не підмінив: " + got);
        }
        return got.toString();
    }

    static String words() {
        String[][] all = {{"ENGINE", "Двигун", "Ствртер", "стартер", "Зажигание", "зажигання", "зажиганеи",
                "Двигатель 1", "двигатиль", "двигу", "Мотор", "запуск двигуна", "Старт", "Вкл/выкл двигатель",
                "engine"}, {"ENGINE_CAR", "двигун тягача", "Дизель тягача", "Двигатель вагона", "стартер тягач",
                "мотор вагон-тягач"}, {"ENGINE_STOP", "стоп двигатель", "Заглушить мотор", "вимкнути двигун"}, {"LIGHT",
                "Фара", "Світло", "свет", "Фари", "фари перед", "Фары вперёд", "Прожектор", "свтло", "прожктор",
                "light"}, {"LIGHT_REAR", "фари назад", "Фары зад", "задние фары", "світло ззаду",
                "Фары сзади"}, {"CLEANER", "Очиститель", "очиститель пути", "Очисник", "Ковш", "Ківш", "отвал", "Бур",
                "plough"}, {"HORN", "Гудок", "гудк", "ГУДОК 5 сек", "Свисток", "horn"}, {"COUPLER", "Вагон перід",
                "вагон вперед", "Сцепка перед", "сцепка", "Розцеплення", "расцепление", "Відчепити", "сцепление перед",
                "отцепка", "сцепление вагонов", "розчеплення", "кулак"}, {"COUPLER_REAR", "Вагон назад", "сцепка назад",
                "сцепка зад", "расцепка сзади", "зчеплення ззаду"}, {"null", "Сцепление", "зчеплення", "Стоп кран", "",
                "БАК 2", "Аварийный тормоз", "Передача", "Реверс", "Двери", "Отопление", "123", "Насос", "Гальма",
                "цвет", "пара"}};
        int n = 0;
        for (String[] r : all) {
            for (int i = 1; i < r.length; i++, n++) {
                ok(String.valueOf(Words.role(r[i])).equals(r[0]),
                        "«" + r[i] + "» -> " + Words.role(r[i]) + ", а треба " + r[0]);
            }
        }
        return n + " назв, з помилками й двома мовами";
    }

    static String ways() {
        StringBuilder text = new StringBuilder();

        for (String who : List.of("звичайний", "важкий", "аварійний")) {
            for (boolean busy : new boolean[] {false, true}) {
                Net net = new Net();
                net.berth("А", "А", 400, true);
                net.berth("Б", "Б", 400, true);
                net.berth("коротка", "к", 400, true);
                net.berth("довга", "д", 400, true);
                net.berth("тупик", "т", 400, true);
                bent(net, "А", 1, "коротка", 0, 500, 60, 1, "!сА", "к1");
                bent(net, "коротка", 1, "Б", 0, 500, 60, 1, "к2", "!сБ");
                bent(net, "А", 1, "довга", 0, 750, 0, 0, "!сА", "д1");
                bent(net, "довга", 1, "Б", 0, 750, 0, 0, "д2", "!сБ");
                bent(net, "тупик", 1, "коротка", 1, 200, 0, 0, "к2");
                Sim sim = new Sim(net, 1);
                var d = sim.depot("Рута");
                sim.train("X", d, 300, "А", 0);
                sim.j.heavy("X", who.equals("важкий"));
                if (busy) {
                    sim.train("Y", d, 300, "тупик", 0);
                    sim.j.request("Y", net.place("к"), 0);
                    sim.j.tick(1);
                    sim.j.tick(2);
                }
                sim.j.request("X", net.place("Б"), who.equals("аварійний") ? 3 : 0);
                Planner.Routes r = routes(sim.j, "X");
                String way = net.berths.get(r.next[0].to()).name();
                ok(way.equals(who.equals("важкий") || busy && who.equals("звичайний") ? "довга" : "коротка"),
                        who + (busy ? " людно" : " вільно") + " -> " + way);
                text.append(who).append(busy ? " людно: " : ": ").append(way).append("; ");
            }
        }
        return text.toString();
    }

    static void bent(Net net, String a, int ea, String b, int eb, double len, double slow, int bends, String... thr) {
        int from = net.legs.size();
        net.link(a, ea, b, eb, len, thr);
        for (int i = from; i < net.legs.size(); i++) {
            Net.Leg leg = net.legs.get(i), x = new Net.Leg(leg.idx(), leg.from(), leg.fromEnd(), leg.to(), leg.toEnd(),
                    len, slow, bends, leg.uses(), leg.turn(), leg.zone(), leg.behind(), leg.room());
            net.legs.set(i, x);
            var o = net.out.get(leg.from());
            o.set(o.indexOf(leg), x);
        }
    }

    static Planner.Routes routes(Journal journal, String t) {
        return journal.routesOf(t);
    }

    static String shortLoops() {
        int longMoves = 0;
        for (int seed = 0; seed < 20; seed++) {
            Net n = new Net();
            for (String p : List.of("Захід", "Середина", "Схід")) {
                for (int i = 1; i <= 3; i++) n.berth(p + "-" + i, p, 500, true);
            }
            for (int i = 1; i <= 3; i++) {
                for (int k = 1; k <= 3; k++) {
                    loop(n, "Захід-" + i, 1, "Середина-" + k, 0, 900, "р1", 100);
                    loop(n, "Середина-" + i, 1, "Схід-" + k, 0, 900, "р2", 100);
                }
            }
            Sim sim = new Sim(n, seed);
            var d = sim.depot("Рута");
            sim.train("Довгий", d, 400, "Захід-1", 0);
            sim.train("М1", d, 60, "Захід-2", 0);
            sim.train("М2", d, 60, "Схід-1", 1);
            sim.train("М3", d, 60, "Схід-2", 1);
            sim.j.heavy("Довгий", true);
            int k = 0;
            for (int i = 0; i < 6; i++) {
                for (String t : List.of("Довгий", "М1", "М2", "М3")) {
                    d.addTrip(trip("р" + k++, "Рута", 0, t,
                            to((i % 2 == 0) == (t.equals("Довгий") || t.equals("М1")) ? "Схід" : "Захід")), 0);
                }
            }
            runAll(sim, k, 60000);
            for (String x : List.of("р1п", "р1б", "р2п", "р2б")) {
                ok(sim.net.berths.get(sim.net.berthIdx(x)).length() == 100, x);
            }
            longMoves += 6;
        }
        return longMoves + " рейсів довгого повз короткі роз'їзди, малі розминалися на них";
    }

    static String support() {
        Sim sim = new Sim(line(2, 0, true), 9);
        var d = sim.depot("Підтримка");
        sim.train("Сорт", d, 50, "Захід-1", 0);
        for (String c : List.of("Рута", "Арсен")) {
            for (int i = 0; i < 20; i++) {
                d.addTrip(trip(c + i, c, 0, null, to(i % 2 == 0 ? "Схід" : "Захід")), 0);
            }
        }
        runAll(sim, 40, 60000);
        int bal = 0;
        for (String f : d.finished()) {
            bal += f.startsWith("Рута") ? 1 : -1;
            ok(Math.abs(bal) <= 1, "не по черзі " + d.finished());
        }
        return "40 заявок по черзі";
    }

    static String restart() {
        for (int seed = 0; seed < 40; seed++) {
            Net net = line(3, 2, true);
            Sim sim = new Sim(net, seed);
            var a = sim.depot("Рута");
            sim.train("1", a, 80, "Захід-1", 0);
            sim.train("2", a, 80, "Схід-1", 1);
            sim.train("3", a, 80, "Захід-2", 0);
            sim.j.park("бочка", "Арсен", "Схід-3");
            sim.j.request("1", net.place("Схід"), 0);
            sim.j.request("2", net.place("Захід"), 0);
            sim.j.request("3", net.place("Схід"), 1);
            for (int i = 0; i < 5 + seed * 5; i++) sim.step();
            var old = sim.j;
            var j = Journal.load(net, old.save());
            sim.j = j;
            ok(j.tick(sim.now).isEmpty() && j.reason("1").why() != null, "рушив без звірки");
            sim.ds.clear();
            sim.ds.add(new Dispatcher("Рута", j));
            for (var e : sim.body.entrySet()) {
                var b = e.getValue();
                if (b.todo.isEmpty()) {
                    j.check(e.getKey(), old.at(e.getKey()), end(old, net, e.getKey()));
                } else {
                    while (b.todo.size() > 1) b.todo.pollLast();
                    var l = (Net.Leg) b.todo.peek()[0];
                    j.checkBetween(e.getKey(), net.berths.get(l.from()).name(), net.berths.get(l.to()).name(),
                            sim.onBerth.get(l.from()).contains(e.getKey()));
                }
            }
            for (int i = 0; i < 3000; i++) sim.step();
            for (String t : List.of("1", "2", "3")) {
                ok(!j.hasGoal(t), "seed " + seed + " не доїхав " + t + sim.state());
            }
        }
        return "40 перезапусків у різні миті: без звірки ніхто не рушає, потім усі доїжджають";
    }

    static int end(Journal journal, Net net, String t) {
        for (var x : journal.save().trains()) {
            if (x.id().equals(t)) return x.end();
        }
        return 0;
    }

    static String onWay() {
        Net n = new Net();
        n.berth("A", "A", 100, true);
        n.berth("B1", "B", 100, true);
        n.berth("B2", "B", 100, true);
        n.link("A", 1, "B1", 0, 500, "лінія", "!стрілка");
        n.link("A", 1, "B2", 0, 500, "лінія", "!стрілка");
        Journal journal = new Journal(n);
        Net.Leg leg = null, ba = null;
        for (Net.Leg l : n.legs) {
            if (l.from() == 0 && l.to() == 1) leg = l;
        }
        journal.addOnWay("в дорозі", "Рута", 50, true, List.of(leg), 0);
        journal.addTrain("одна кабіна", "Рута", 50, false, "B2", 0);
        try {
            journal.addTrain("зайвий", "Рута", 50, "A", 0);
            ok(false, "колія A ще під хвостом");
        } catch (IllegalStateException e) {}
        journal.request("в дорозі", Set.of(1), 0);
        journal.request("одна кабіна", Set.of(0), 0);
        for (int i = 0; i < 50; i++) ok(journal.tick(i * 10).isEmpty(), "дозвіл зайвий");
        ok(journal.moving("в дорозі")
                && journal.reason("одна кабіна").why() == Journal.Why.NO_WAY,
                    "причина " + journal.reason("одна кабіна"));
        {
            Journal k = new Journal(journal.net);
            k.addOnWay("далі", "Рута", 50, true, List.of(leg), leg.uses().size() + 1);
            k.addTrain("позаду", "Рута", 50, journal.net.berths.get(leg.from()).name(), 0);
            ok(k.moving("далі"), "ще їде");
        }

        journal.passed("в дорозі", true, 0);
        for (Net.Use use : leg.uses()) journal.passed("в дорозі", false, use.res());
        ok(journal.moving("в дорозі"), "ще їде");
        ok(journal.arrived("в дорозі"), "мета");
        journal.addTrain("дві кабіни", "Арсен", 50, true, "A", 0);
        ok(!journal.moving("в дорозі"), "стоїть");
        journal.request("в дорозі", Set.of(0), 0);
        for (int i = 50; i < 100; i++) ok(journal.tick(i * 10).isEmpty(), "місця немає");
        return "";
    }

    static String motion() {
        Motion m = new Motion(1.4, 0.003, 0.006);
        for (double total : new double[] {50, 400, 900, 5000}) {
            double was = -1;
            for (double x = 0; x <= total; x += total / 200) {
                double t = m.at(x, total);
                ok(t >= was, "час назад " + x + "/" + total);
                was = t;
            }
            double x = 0, v = 0;
            int t = 0;
            while (x < total - 0.05 && t < 100000) {
                v = Math.min(Math.min(1.4, v + 0.003), Math.sqrt(2 * 0.006 * (total - x)) + 0.002);
                x += v;
                t++;
            }
            ok(Math.abs(m.at(total, total) - t) < 25 + t * 0.03, total + ": " + m.at(total, total) + " замість " + t);
        }
        Times times = new Times();
        for (double v : new double[] {9, 1, 2, 100, 3, 4}) times.add("a", v);
        ok(times.get("a", 0) == 3 && times.count("a") == 5 && times.get("b", 7) == 7, "середній з останніх п'яти");
        ok(Forecast.following(1000, 500, 1100) == 1500 && Forecast.following(1000, 500, 1500) == 2000
                && Forecast.following(1000, 500, 3100) == 3500, "інтервал");
        return "";
    }

    static Net uneven(Random random, int loops, int k) {
        Net net = new Net();
        List<List<String>> st = new ArrayList<>();
        for (int i = 0; i <= loops + 1; i++) {
            boolean end = i == 0 || i > loops;
            String p = i == 0 ? "Захід" : end ? "Схід" : "Р" + i;
            List<String> l = new ArrayList<>();
            for (int a = 1; a <= (end ? k : 2); a++) {
                net.berth(p + "-" + a, p, 330, true);
                l.add(p + "-" + a);
            }
            st.add(l);
        }
        for (int i = 0; i <= loops; i++) {
            double len = 700 + random.nextInt(1800), slow = random.nextInt(300);
            for (String a : st.get(i)) {
                for (String b : st.get(i + 1)) {
                    bent(net, a, 1, b, 0, len, slow, 1, "ст" + i + "сх", "пер" + i, "ст" + (i + 1) + "зх");
                }
            }
        }
        return net;
    }

    static final Motion HEAVY = new Motion(1.4, 0.0022, 0.005), LIGHT = new Motion(1.4, 0.01, 0.01);

    static String forecast() {
        List<Double> after = new ArrayList<>(), before = new ArrayList<>();
        double ms = 0, worst = 0;
        int runs = 0;
        for (int seed = 0; seed < 12; seed++) {
            Random random = new Random(seed);
            int loops = 1 + random.nextInt(3);
            Rail rail = new Rail(uneven(random, loops, 3), seed);
            rail.horizon = 36000;
            int n = 2 + random.nextInt(2);
            for (int i = 0; i < n; i++) {
                boolean w = i % 2 == 0;
                rail.train("П" + i, w ? 300 : 40, w ? HEAVY : LIGHT, (w ? "Захід-" : "Схід-") + (i + 1), w ? 0 : 1, w
                        ? new String[] {"Схід", "Захід"} : new String[] {"Захід", "Схід"});
                if (seed % 3 == 0) {
                    rail.body.get("П" + i).every = 24000;
                    rail.body.get("П" + i).next = 3000 * i;
                }
            }
            while (rail.body.values().stream().mapToInt(b -> b.trips).min().getAsInt() < 9) {
                rail.step();
                ok(rail.now < 3000000, "затор");
            }
            for (double[] e : rail.errors) (e[0] >= 3 ? after : before).add(e[1]);
            ms += rail.spent / 1e6;
            worst = Math.max(worst, rail.worst / 1e6);
            runs += rail.runs;
        }
        Collections.sort(after);
        Collections.sort(before);
        double mid = after.get(after.size() / 2), most = after.get(after.size() * 9 / 10);
        String x = String.format(Locale.ROOT,
                "похибка: перші 3 поїздки %.1f%%, далі середня %.1f%%, 9 з 10 до %.1f%%, найгірша %.0f%% (%d прибуттів); прогноз на 30 хв %.2f мс, найдовший %.0f",
                100 * before.get(before.size() / 2), 100 * mid, 100 * most, 100 * after.get(after.size() - 1),
                after.size(), ms / runs, worst);
        ok(most <= 0.15, x);
        return x;
    }

    static String forecastBig() {
        Rail rail = new Rail(random(new Random(5), 14), 5);
        rail.horizon = 72000;
        Random r = new Random(6);
        int k = 0;
        for (int i = 0; i < 14 && k < 15; i++) {
            for (int a = 0; a < 2 && k < 15; a++) {
                int to = r.nextInt(14);
                if (to == i) to = (i + 1) % 14;
                if (a == 1 && rail.net.place("М" + i).size() < 3) continue;
                rail.train("П" + k++, 100, k % 3 == 0 ? HEAVY : LIGHT, "М" + i + "-" + a, 0, "М" + to, "М" + i);
            }
        }
        for (int i = 0; i < 6000; i++) rail.step();
        String was = rail.j.save().toString() + rail.j.ids().stream().map(rail.j::reason).toList();
        long t = System.nanoTime();
        var f = rail.look();
        double ms = (System.nanoTime() - t) / 1e6;
        ok(was.equals(rail.j.save().toString() + rail.j.ids().stream().map(rail.j::reason).toList()),
                "прогноз змінив журнал");
        ok(f.arrivals().size() > 20, "прибуттів " + f.arrivals().size());
        for (var b : f.bars()) {
            ok(b.end() >= b.start() && b.start() >= f.from() && b.end() <= f.until() + 5, "смуга " + b);
        }
        Map<String, Long> end = new HashMap<>();
        for (var b : f.bars()) {
            ok(b.start() >= end.getOrDefault(b.train(), 0L) - 2,
                    "смуги накладаються " + b + " після " + end.get(b.train()));
            end.put(b.train(), b.end());
        }
        return k + " потягів на годину вперед: " + Math.round(ms) + " мс, прибуттів " + f.arrivals().size() + ", смуг "
                + f.bars().size();
    }

    static final class Economy {
        final Rail s;
        final Supply sup = new Supply();
        final List<Supply.Shelf> shelves = new ArrayList<>();
        final Map<String, double[]> stock = new LinkedHashMap<>();
        final Map<String, Map<String, Long>> aboard = new HashMap<>();
        final Map<String, Supply.Haul> hauls = new LinkedHashMap<>();
        final Map<String, String> kind = new HashMap<>();
        final Map<String, Long> cap = new HashMap<>();
        final Set<String> heavy = new HashSet<>();
        final Map<String, Integer> trips = new TreeMap<>();
        final Map<String, Long> dry = new TreeMap<>(), stalled = new TreeMap<>();
        int near, stuck;
        long lost;

        Economy(Rail rail) {
            this.s = rail;
        }

        void shelf(String place, String good, boolean source, long have, long cap, double change, long target) {
            var h = new Supply.Shelf(place, good, "Рута", source ? Supply.Role.SOURCE : Supply.Role.STORE, target);
            h.see(have, cap - have, false, 0);
            shelves.add(h);
            stock.put(place + "|" + good, new double[] {have, cap, change});
        }

        void truck(String id, boolean big, String good, long c, String berth) {
            s.train(id, big ? 300 : 60, big ? HEAVY : LIGHT, berth, 0);
            aboard.put(id, new TreeMap<>());
            kind.put(id, good);
            cap.put(id, c);
            if (big) heavy.add(id);
        }

        String at(String t) {
            return s.net.berths.get(s.net.berthIdx(s.j.at(t))).place();
        }

        double blocks(String t, String a, String b) {
            return s.j.between(t, s.net.place(a), s.net.place(b));
        }

        final Map<String, Double> far = new HashMap<>();

        boolean load(Supply.Haul haul, Supply.Handling handling, boolean in, int drop, long now) {
            double[] x = stock.get((in ? haul.from() : haul.drops().get(drop).place()) + "|" + haul.good());
            var m = aboard.get(haul.train());
            long on = m.getOrDefault(haul.good(), 0L);
            long n = (long) Math.min(40,
                    in ? Math.min(x[0], haul.amount() - on) : Math.min(on - haul.after(drop), x[1] - x[0]));
            x[0] += in ? -n : n;
            on += in ? n : -n;
            if (on == 0) {
                m.remove(haul.good());
            } else {
                m.put(haul.good(), on);
            }
            var st = handling.step(on, now);
            if (st == Supply.Handling.State.WORKING) return false;
            if (st != Supply.Handling.State.DONE) stuck++;
            return true;
        }

        void step() {
            s.step();
            for (var e : stock.entrySet()) {
                double[] x = e.getValue();
                double was = x[0];
                x[0] = Math.max(0, Math.min(x[1], x[0] + x[2]));
                if (x[2] < 0 && was < 1) dry.merge(e.getKey(), 1L, Long::sum);
                if (x[2] > 0 && was >= x[1]) stalled.merge(e.getKey(), 1L, Long::sum);
            }
            if (s.now % 100 != 0) return;
            for (var h : shelves) {
                double[] x = stock.get(h.place + "|" + h.good);
                h.see((long) x[0], (long) (x[1] - x[0]),
                        hauls.values().stream().anyMatch(q -> !s.j.moving(q.train()) && at(q.train()).equals(h.place)),
                        s.now);
            }
            List<Supply.Truck> t = new ArrayList<>();
            for (String id : aboard.keySet().stream().sorted().toList()) {
                t.add(new Supply.Truck(id, "Рута", heavy.contains(id), !hauls.containsKey(id)
                        && !s.j.moving(id), at(id), aboard.get(id), g -> g.matches(kind.get(id))
                        && aboard.get(id).keySet().stream().allMatch(q -> q.equals(g) || !kind.get(id).startsWith("f"))
                            ? cap.get(id) - aboard.get(id).values().stream().mapToLong(q -> q).sum() : 0));
            }
            for (var h : sup.plan(shelves, t, hauls.values(),
                    (id, a, b) -> far.computeIfAbsent((heavy.contains(id) ? "H" : "L") + a + ">" + b,
                        k -> blocks(id, a, b)))) {
                hauls.put(h.train(), h);
                trips.merge(h.good() + " " + (h.from() == null ? "?" : h.from()) + ">"
                        + h.drops().stream().map(q -> q.place()).toList(), 1, Integer::sum);
                if (heavy.contains(h.train()) && h.from() != null
                        && blocks(h.train(), h.from(), h.drops().get(0).place()) < sup.far) {
                    near++;
                }
                List<Dispatcher.Stop> st = new ArrayList<>();
                if (h.from() != null) {
                    var w = new Supply.Handling(true, h.amount());
                    st.add(new Dispatcher.Stop(h.from(), (id, now) -> load(h, w, true, 0, now)));
                }
                for (int q = 0; q < h.drops().size(); q++) {
                    int k = q;
                    var w = new Supply.Handling(false, h.after(q));
                    st.add(new Dispatcher.Stop(h.drops().get(q).place(), (id, now) -> {
                        if (!load(h, w, false, k, now)) return false;
                        var left = hauls.get(h.train()).without(0);
                        if (left.drops().isEmpty()) {
                            hauls.remove(h.train());
                        } else {
                            hauls.put(h.train(), left);
                        }
                        return true;
                    }));
                }
                s.d.addTrip(new Dispatcher.Trip(h.toString(), "Рута", h.priority(), h.train(), st), s.now);
            }
        }
    }

    static Net player() {
        Net net = new Net();
        Map<String, Integer> k = new LinkedHashMap<>();
        k.put("Кар'єр", 2);
        k.put("Цех", 4);
        k.put("Склад Р", 3);
        k.put("Склад А", 3);
        k.put("Лава", 2);
        k.put("Станція", 2);
        k.put("Нафта", 2);
        k.put("Заправка", 2);
        k.put("Ферма", 2);
        k.put("Вузол", 3);
        k.put("Вузол2", 3);
        k.forEach((p, c) -> {
            for (int i = 1; i <= c; i++) net.berth(p + "-" + i, p, 330, true);
        });
        Object[][] l = {{"Кар'єр", 0, "Вузол", 0, 2600}, {"Вузол", 1, "Цех", 0, 500}, {"Вузол", 1, "Вузол2", 0, 900},
                {"Вузол2", 1, "Склад Р", 0, 450}, {"Вузол2", 1, "Склад А", 0, 500}, {"Вузол", 0, "Лава", 0, 2400},
                {"Вузол2", 1, "Станція", 0, 600}, {"Вузол2", 0, "Нафта", 0, 650}, {"Вузол", 1, "Заправка", 0, 400},
                {"Вузол2", 0, "Ферма", 0, 800}};
        int q = 0;
        for (Object[] x : l) {
            q++;
            for (int a = 1; a <= k.get(x[0]); a++) {
                for (int b = 1; b <= k.get(x[2]); b++) {
                    net.link(x[0] + "-" + a, (int) x[1], x[2] + "-" + b, (int) x[3], (int) x[4], x[0] + "г" + x[1],
                            "п" + q, x[2] + "г" + x[3]);
                }
            }
        }
        return net;
    }

    static Economy world(int seed) {
        Economy economy = new Economy(new Rail(player(), seed));
        economy.truck("В1", true, "i.*", 6000, "Кар'єр-1");
        economy.truck("В2", true, "f:лава", 6000, "Лава-1");
        economy.truck("М4", false, "f:дизель", 2000, "Нафта-1");
        economy.truck("М5", false, "i.*", 3000, "Ферма-1");
        economy.truck("М3", false, "i.*", 3000, "Цех-1");
        economy.shelf("Кар'єр", "i:порода", true, 3000, 20000, 0.5, 0);
        economy.shelf("Цех", "i:порода", false, 2000, 12000, -0.45, 6000);
        economy.shelf("Цех", "i:залізо", true, 1000, 8000, 0.3, 0);
        economy.shelf("Склад Р", "i:залізо", false, 2000, 20000, -0.14, 5000);
        economy.shelf("Склад А", "i:залізо", false, 500, 20000, -0.1, 5000);
        economy.shelf("Лава", "f:лава", true, 8000, 30000, 0.6, 0);
        economy.shelf("Станція", "f:лава", false, 6000, 16000, -0.35, 10000);
        economy.shelf("Склад Р", "f:лава", false, 0, 20000, -0.05, 4000);
        economy.shelf("Склад А", "f:лава", false, 0, 20000, -0.05, 4000);
        economy.shelf("Нафта", "f:дизель", true, 3000, 16000, 0.3, 0);
        economy.shelf("Заправка", "f:дизель", false, 1500, 8000, -0.12, 4000);
        economy.shelf("Склад А", "f:дизель", false, 0, 8000, -0.05, 2000);
        economy.shelf("Ферма", "i:дерево", true, 1000, 6000, 0.25, 0);
        economy.shelf("Склад Р", "i:дерево", false, 500, 20000, -0.1, 3000);
        economy.shelf("Склад А", "i:дерево", false, 0, 20000, -0.1, 3000);
        return economy;
    }

    static String economy(int seed, int days) {
        Economy e = world(seed);

        for (int i = 0; i < 48000; i++) e.step();
        e.dry.clear();
        e.stalled.clear();
        int before = e.trips.values().stream().mapToInt(x -> x).sum();
        for (int i = 0; i < 24000 * days; i++) e.step();
        int n = e.trips.values().stream().mapToInt(x -> x).sum() - before;
        StringBuilder text = new StringBuilder();
        e.stock.forEach((k, x) -> {
            if (x[2] < 0) text.append(k).append(" ").append(Math.round(x[0])).append(", ");
        });
        String r = n + " рейсів за " + days + " діб після розгону; порожніли " + e.dry + ", переповнені " + e.stalled
                + ", великий близько " + e.near + ", зупинок без вантажу " + e.stuck + "; " + text;
        ok(e.dry.isEmpty(), "склад порожній: " + r + e.trips);
        ok(e.near == 0, r);
        return r;
    }

    static String wagons() {
        int took = 0, none = 0;
        for (int seed = 0; seed < 60; seed++) {
            Sim s = new Sim(line(3, 2, true), seed);
            var d = s.depot("Рута");
            var e = s.depot("Арсен");
            Random q = new Random(seed);
            int end = seed % 2, n = 0;
            s.train("А", d, 80, "Захід-1", 0);
            s.train("Б", d, 30, "Схід-1", 1);
            s.train("В", e, 80, "Схід-2", 1);
            String home = q.nextInt(3) == 0 ? "Захід" : q.nextBoolean() ? "Р1" : "Р2";
            boolean[] gone = {false};
            int[] rounds = {0};
            s.hitcher = "А";
            Work leave = new Work() {

                public boolean step(String t, long now) {
                    s.j.leave("А", "ваг", 25, end);
                    s.onBerth.get(s.j.wagons("ваг")).add("ваг");
                    gone[0] = true;
                    ok(s.j.join("А", "ваг", end) == null, "під'їзд до самого себе");
                    return true;
                }
            };
            Work take = new Work() {
                boolean asked;

                public Set<Integer> berths(String t) {
                    return s.j.wagons("ваг") < 0 ? null : s.j.doors("А", "ваг", 1 - end);
                }

                public boolean step(String t, long now) {
                    int b = s.j.wagons("ваг");
                    if (!asked && !s.j.at("А").equals(s.net.berths.get(b).name())) {
                        var p = s.j.join("А", "ваг", 1 - end);
                        if (p == null) return false;
                        ok(p.leg().to() == b && p.leg().toEnd() == 1 - end, "не туди");
                        s.extra.add(p);
                        asked = true;
                        return false;
                    }
                    if (s.j.moving("А")) return false;
                    asked = false;
                    s.onBerth.get(b).remove("ваг");
                    s.j.joined("А", "ваг", 80);
                    rounds[0]++;
                    return true;
                }
            };
            for (int i = 0; i < 4; i++) {
                d.addTrip(trip("в" + n++, "Рута", 0, "А", new Stop(home, leave), to(q.nextBoolean() ? "Схід" : "Захід"),
                        new Stop(home, take), to(q.nextBoolean() ? "Схід" : "Захід")), 0);
            }
            for (int i = 0; i < 12; i++) {
                d.addTrip(trip("б" + n++, "Рута", 0, "Б", to(i % 2 == 0 ? "Захід" : "Схід")), 0);
                e.addTrip(trip("в" + n++, "Арсен", 0, "В", to(i % 2 == 0 ? "Захід" : "Схід")), 0);
            }

            boolean dead = home.equals("Захід") && end == 1;
            if (dead) {
                for (int i = 0; i < 3000; i++) s.step();
                ok(s.j.distance("А", s.net.place("Схід")) == Planner.INF, "замкнений вагонами, а шлях є");
                none++;
                continue;
            }
            runAll(s, n, 60000);
            ok(rounds[0] == 4, "забрав " + rounds[0]);
            took += rounds[0];
        }
        return "забрав " + took + " разів, замкнений вагонами в тупику " + none;
    }

    static String besideOwn() {
        for (int side = 0; side < 2; side++) {
            Net n = line(3, 2, true);
            Sim q = new Sim(n, side);
            q.train("А", q.depot("Рута"), 60, "Р1-1", 0);
            Journal journal = q.j;
            journal.leave("А", "свої", 30, side);
            journal.stand("інші", "Рута", "Р2-1", 0);
            int at = n.berthIdx("Р1-1"), to = n.berthIdx("Р2-1");
            ok(journal.doors("А", "інші", 0).contains(at) == (side == 0),
                    "під'їзд із колії, де лишив свої, бік " + side);
            q.step();
            for (int f = 0; f < 2 && side == 0; f++) {
                Journal c = journal.copy();
                c.front("А", f);
                ok(c.behind("А", "інші", 0) == (f == 0), "хвостом, локомотив біля " + f);
            }
            ok(journal.doors("А", "свої", 1 - side).equals(Set.of(at)), "свої поруч");
            var far = journal.around("А", "свої", 1 - side);
            ok(!far.isEmpty() && !far.contains(at), "об'їхати до своїх з іншого боку: " + far);
            Journal before = journal.copy();
            var p = journal.join("А", "інші", 0);
            ok((p != null) == (side == 0), "дозвіл на під'їзд, бік " + side);
            if (p != null) ok(p.leg().from() == at && p.leg().to() == to, "не туди");

            if (p != null) {
                for (Net.Use use : p.leg().uses()) {
                    if (!use.berth()) {
                        String r = n.resources.get(use.res()).name();
                        Journal x = before.copy(), y = before.copy();
                        x.close(r, true, to);
                        y.close(r, true);
                        x.tick(9);
                        y.tick(9);
                        ok(x.copy().join("А", "інші", 0) != null, "по самі вагони через " + r);
                        ok(y.join("А", "інші", 0) == null, "крізь закрите " + r);
                        x.close(r, false);
                        x.close(r, true);
                        x.tick(10);
                        ok(x.join("А", "інші", 0) == null, "закрито знову, вже не через них: " + r);
                    }
                }
            }

            if (p != null) {
                Journal c = journal.copy();
                int road = journal.legsHeld("А").size();
                journal.arrived("А", true);
                ok(!journal.moving("А") && journal.at("А").equals("Р2-1") && road > 0, "став біля вагонів");
                Set<String> line = new HashSet<>();
                for (Net.Use use : p.leg().uses()) {
                    if (!use.berth()) line.add(n.resources.get(use.res()).name());
                }
                ok(!line.isEmpty() && line.stream().allMatch(x -> journal.holds("А", x)), "перегін лишився за ним");
                c.arrived("А");
                ok(line.stream().noneMatch(x -> c.holds("А", x)), "звичайне прибуття звільняє");
            }
        }

        Net n = line(3, 2, true);
        Sim q = new Sim(n, 0);
        q.train("А", q.depot("Рута"), 60, "Р1-1", 0);
        q.train("Б", q.depot("Рута"), 40, "Р2-1", 0);
        q.j.stand("ваг", "Рута", "Р2-1", 0);
        int to = n.berthIdx("Р2-1");
        q.step();
        ok(q.j.join("А", "ваг", 0) == null, "під'їзд крізь того, хто стоїть");
        var w = q.j.idle("А", "ваг", 0);
        ok(w != null && w.train().equals("Б") && w.way().contains(to), "хто стоїть на дорозі: " + w);
        return "з вільного боку дозволено, крізь свої вагони ні";
    }

    static List<Net.Use> toward(Net net, int from, int out, Set<String> held, Set<Integer> his, int depth) {
        for (Net.Leg leg : net.legs) {
            if (leg.from() == from && (out < 0 || leg.fromEnd() == out)) {
                List<Net.Use> r = new ArrayList<>(List.of(new Net.Use(from, 0, true)));
                for (Net.Use use : leg.uses()) {
                    r.add(use);
                    if (held.contains((use.berth() ? "b" : "r") + use.res())) return r;
                }
                r.add(new Net.Use(leg.to(), 0, true));
                if (held.contains("b" + leg.to())) return r;
                if (!his.contains(leg.to()) || depth > 3) continue;
                var next = toward(net, leg.to(), 1 - leg.toEnd(), held, his, depth + 1);
                if (next != null) {
                    r.remove(r.size() - 1);
                    r.addAll(next);
                    return r;
                }
            }
        }
        return null;
    }

    static String tractor() {
        int came = 0, no = 0, parted = 0, waits = 0;
        for (int seed = 0; seed < 80; seed++) {
            Sim sim = new Sim(line(3, 2, true), seed);
            var d = sim.depot("Рута");
            var e = sim.depot("Арсен");
            Random random = new Random(seed);
            sim.train("А", d, 80, "Захід-1", 0);
            sim.train("Т", d, 12, random.nextBoolean() ? "Схід-1" : "Захід-2", random.nextInt(2));
            sim.train("В", e, 80, "Схід-2", 1);
            d.addTrip(trip("а", "Рута", 0, "А", to("Схід")), 0);
            for (int i = 0; i < 8; i++) {
                e.addTrip(trip("в" + i, "Арсен", 0, "В", to(i % 2 == 0 ? "Захід" : "Схід")), 0);
            }
            int when = 5 + random.nextInt(150);
            boolean[] there = {false};
            for (int i = 0; i < when; i++) sim.step();
            sim.halted.add("А");
            sim.j.broken("А", "важко");
            Set<String> held = new HashSet<>();
            for (int i = 0; i < sim.net.berths.size(); i++) {
                if (sim.onBerth.get(i).contains("А")) held.add("b" + i);
            }
            for (int i = 0; i < sim.net.resources.size(); i++) {
                if (sim.onRes.get(i).containsKey("А")) held.add("r" + i);
            }
            Set<Integer> his = new HashSet<>();
            for (Net.Leg leg : sim.j.legsHeld("А")) his.add(leg.to());
            Work work = new Work() {

                public Set<Integer> berths(String t) {
                    Set<Integer> r = new TreeSet<>();
                    for (var b : sim.net.berths) {
                        if (!held.contains("b" + b.idx()) && !his.contains(b.idx())
                                && toward(sim.net, b.idx(), -1, held, his, 0) != null) {
                            r.add(b.idx());
                        }
                    }
                    return r;
                }

                public boolean step(String t, long now) {
                    if (there[0]) return false;
                    var way = toward(sim.net, sim.net.berthIdx(sim.j.at("Т")), -1, held, his, 0);
                    if (way == null || !sim.j.assist("Т", "А", way)) return false;
                    there[0] = true;

                    for (Net.Use use : way) {
                        if (use.berth()) {
                            ok(sim.onBerth.get(use.res()).stream().allMatch(x -> x.equals("А") || x.equals("Т")),
                                    "чужий на дорозі");
                            sim.onBerth.get(use.res()).add("Т");
                        } else {
                            ok(sim.onRes.get(use.res()).keySet().stream().allMatch(x -> x.equals("А")),
                                    "чужий на дорозі");
                            sim.onRes.get(use.res()).put("Т", 0);
                        }
                    }
                    return false;
                }
            };
            d.addTrip(trip("т", "Рута", 0, "Т", new Stop("Р1", work)), 0);
            for (int i = 0; i < 6000; i++) sim.step();
            if (there[0]) {
                came++;
            } else {
                no++;
                if (no < 9) {
                    System.out.println(seed + " тримає " + held + " двері " + work.berths("Т") + " " + sim.state());
                }
            }
        }
        ok(came > 60, "доїхав лише " + came + ", ні - " + no);
        for (int seed = 0; seed < 80; seed++) {
            Sim sim = new Sim(line(3, 2, true), seed);
            var d = sim.depot("Рута");
            var e = sim.depot("Арсен");
            Random random = new Random(seed);
            int end = seed % 2, n = 0;
            String at = List.of("Р1-1", "Р2-2", "Захід-1", "Схід-1").get(random.nextInt(4));

            if (at.equals("Захід-1")) end = 1;
            if (at.equals("Схід-1")) end = 0;
            sim.train("А", d, 80, at, random.nextInt(2));
            sim.train("В", e, 80, at.equals("Схід-1") ? "Захід-2" : "Схід-2", 0);
            sim.j.beside("Т", "Рута", 12, true, at, random.nextInt(2), end);
            d.addTrain("Т");
            sim.put("Т", at);
            d.addTrip(trip("т", "Рута", 0, "Т",
                    to(at.startsWith("З") || !at.startsWith("С") && end == 1 ? "Схід" : "Захід")), 0);
            try {
                sim.j.beside("третій", "Рута", 12, true, at, 0, end);
                ok(false, "третій на колії");
            } catch (IllegalStateException x) {}
            for (int i = 0; i < 4; i++) {
                for (String t : List.of("А", "Т", "В")) {
                    String o = t.equals("В") ? "Арсен" : "Рута";
                    (t.equals("В") ? e
                            : d).addTrip(trip(t + n++, o, 0, t, to(random.nextBoolean() ? "Захід" : "Схід")), 0);
                }
            }
            runAll(sim, n + 1, 90000);
            parted += n + 1;
        }

        int back = 0;
        for (int seed = 0; seed < 40; seed++) {
            Net net = new Net();
            for (String b : List.of("Тупик", "Депо")) net.berth(b + "-1", b, 30, true);
            for (String b : List.of("Завод-1", "Схід-1", "Схід-2")) {
                net.berth(b, b.substring(0, b.length() - 2), 100, true);
            }
            net.link("Тупик-1", 1, "Завод-1", 0, 200, "туп");
            for (String b : List.of("Схід-1", "Схід-2", "Депо-1")) {
                net.link("Завод-1", 1, b, 0, 600, "ст", "пер");
            }
            Sim sim = new Sim(net, seed);
            var d = sim.depot("Рута");
            Random random = new Random(seed);
            sim.train("А", d, 80, "Завод-1", random.nextInt(2));
            sim.j.beside("Т", "Рута", 12, true, "Завод-1", random.nextInt(2), 0);
            d.addTrain("Т");
            sim.put("Т", "Завод-1");
            d.addTrip(trip("т", "Рута", 0, "Т", to("Депо")), 0);
            if (seed % 2 == 0) d.addTrip(trip("а", "Рута", 0, "А", to("Схід")), 0);
            runAll(sim, seed % 2 == 0 ? 2 : 1, 60000);
            back++;
        }
        return "під'їхав " + came + " з 80, розійшлися й доїхали " + parted + ", з тупика " + back;
    }

    static String tractorFar() {
        int came = 0, blind = 0, none = 0, over = 0, waited = 0;
        for (int seed = 0; seed < 120; seed++) {
            Net net = new Net();
            Random random = new Random(seed);
            for (String b : List.of("Захід-1", "Захід-2", "Схід-1", "Схід-2")) {
                net.berth(b, b.substring(0, b.length() - 2), 100, true);
            }
            for (String b : List.of("Р-1", "Р-2", "Депо-1")) {
                net.berth(b, b.substring(0, b.length() - 2), 30, true);
            }
            for (String r : List.of("Р-1", "Р-2")) {
                for (String w : List.of("Захід-1", "Захід-2")) net.link(w, 1, r, 0, 400, "зс", "зп", "рз");
                net.link("Депо-1", 1, r, 0, 300, "дс", "зп", "рз");
                for (String e : List.of("Схід-1", "Схід-2")) net.link(r, 1, e, 0, 400, "рс", "сп", "сс");
                for (String w : List.of("Захід-1", "Захід-2")) {
                    for (String e : List.of("Схід-1", "Схід-2")) {
                        net.link(w, 1, e, 0, 900, "зс", "зп", "рз", "@" + r, "рс", "сп", "сс");
                    }
                }
            }
            Sim sim = new Sim(net, seed);
            var d = sim.depot("Рута");
            var e = sim.depot("Арсен");
            sim.train("А", d, 80, "Схід-1", 1);
            sim.train("Т", d, 12, "Депо-1", random.nextInt(2));
            sim.train("В", e, random.nextBoolean() ? 80 : 12, "Захід-2", 0);
            d.addTrip(trip("а", "Рута", 0, "А", to("Захід")), 0);
            for (int i = 0; i < 4; i++) {
                e.addTrip(trip("в" + i, "Арсен", 0, "В", to(i % 2 == 0 ? "Схід" : "Захід")), 0);
            }
            boolean stop = false;
            for (int i = 0, n = random.nextInt(5); i < 400 && !stop; i++) {
                sim.step();
                stop = !sim.j.held("А").get(0).berth() && sim.onRes.stream().anyMatch(m -> m.containsKey("А"))
                        && n-- <= 0;
            }
            if (!stop) {
                none++;
                continue;
            }
            sim.halted.add("А");
            sim.j.broken("А", "важко");
            var items = sim.j.held("А");
            int n = 0;
            for (int i = 0; i < items.size(); i++) {
                var x = items.get(i);
                if (x.berth() ? sim.onBerth.get(x.idx()).contains("А") : sim.onRes.get(x.idx()).containsKey("А")) {
                    n = i + 1;
                }
            }
            Set<Integer> r = net.place("Р");
            int seen = n;
            r = new TreeSet<>(r);
            r.removeIf(b -> items.stream().limit(seen).anyMatch(x -> x.berth() && x.idx() == b));
            if (sim.j.distance("Т", r) == Planner.INF) blind++;
            sim.j.body("А", n);
            if (r.isEmpty() || sim.j.distance("Т", r, "А") == Planner.INF) {
                over++;
                continue;
            }
            sim.j.guest("Т", "А");
            d.addTrip(trip("т", "Рута", 0, "Т", to("Р")), 0);

            int fix = random.nextBoolean() ? random.nextInt(200) : 100000;
            boolean fixed = false, home = false;
            for (int i = 0; i < 9000 && sim.done() < 7; i++) {
                sim.step();
                boolean there = sim.j.at("Т").startsWith("Р-") && !sim.j.moving("Т") && d.finished().contains("т");
                if (!fixed && (i >= fix || there)) {
                    fixed = true;
                    if (there) came++;
                    sim.j.broken("А", null);
                }
                if (there && !home) {
                    home = true;
                    d.addTrip(trip("д", "Рута", 0, "Т", to("Депо")), 0);
                }
                boolean shared = sim.j.shared("А");
                if (fixed && shared) waited++;
                if (fixed && !shared && sim.halted.remove("А")) sim.j.body("А", -1);
                if (home && !sim.j.using("Т")) sim.j.guest("Т", null);
            }
            ok(sim.done() == 7, "застрягли, випадок " + seed + " " + sim.state());
        }
        ok(blind > 60 && came > 40 && waited > 0, "перевіряє не те: " + blind + " " + came + " " + waited);
        return "раніше не бачив дороги " + blind + ", тепер доїхав " + came + ", состав чекав тягача " + waited
                + " кроків; не ставали " + none + ", без дороги " + over;
    }

    static String headFirst() {
        int legs = 0, back = 0, plain = 0;
        for (int mode = 0; mode < 2; mode++) {
            for (int seed = 0; seed < 40; seed++) {
                Net net = new Net();
                Random random = new Random(seed);
                for (int i = 0; i < 4; i++) {
                    for (int k = 1; k <= 2; k++) net.berth("К" + i + "-" + k, "К" + i, 100, true);
                }
                for (int i = 0; i < 4; i++) {
                    for (int a = 1; a <= 2; a++) {
                        for (int b = 1; b <= 2; b++) {
                            net.link("К" + i + "-" + a, 1, "К" + (i + 1) % 4 + "-" + b, 0, 500, "с" + i, "п" + i,
                                    "з" + (i + 1) % 4);
                        }
                    }
                }
                Sim sim = new Sim(net, seed);
                var d = sim.depot("Рута");
                int n = 1 + seed % 3;
                for (int i = 0; i < n; i++) {
                    String id = "П" + i;
                    sim.train(id, d, 80, "К" + i + "-1", random.nextInt(2));
                    if (mode == 0) sim.j.front(id, random.nextInt(2));
                }
                for (int i = 0; i < 8; i++) {
                    d.addTrip(trip("р" + i, "Рута", 0, "П" + i % n, to("К" + random.nextInt(4))), 0);
                }
                Map<String, Integer> was = new HashMap<>();
                for (int i = 0; i < 60000 && sim.done() < 8; i++) {
                    sim.step();
                    for (int k = 0; k < n; k++) {
                        int m = sim.body.get("П" + k).todo.size(), w = was.getOrDefault("П" + k, 0);
                        if (m > w && mode == 0) {
                            legs++;
                            if (sim.j.back("П" + k)) {
                                back++;
                                if (Sim.LOG) {
                                    System.out.println("ЗАДОМ П" + k + " потягів " + n + " зерно " + seed
                                            + (sim.j.hasGoal("П" + k) ? " їде" : " поступається"));
                                }
                            }
                        }
                        was.put("П" + k, m);
                    }
                }
                ok(sim.done() == 8, "кільце: не доїхали " + mode + " " + seed + " " + sim.state());
                if (mode == 1) plain++;
            }
        }
        ok(legs > 200 && back * 50 <= legs, "кільце: задом " + back + " з " + legs);

        int stub = 0, far = 0;
        for (int seed = 0; seed < 20; seed++) {
            Net net = new Net();
            net.berth("Тупик-1", "Тупик", 100, true);
            for (int i = 0; i < 3; i++) net.berth("К" + i, "К" + i, 100, true);
            for (int i = 0; i < 3; i++) net.link("К" + i, 1, "К" + (i + 1) % 3, 0, 900, "п" + i);
            net.link("К0", 1, "Тупик-1", 0, 300, "туп");
            Sim sim = new Sim(net, seed);
            var d = sim.depot("Рута");
            sim.train("П", d, 80, "К0", 0);
            sim.j.front("П", 1);
            d.addTrip(trip("р", "Рута", 0, "П", to("Тупик"), to("К2"), to("Тупик"), to("К1")), 0);
            boolean rear = false;
            for (int i = 0, m = 0; i < 60000 && sim.done() < 1; i++) {
                sim.step();
                int k = sim.body.get("П").todo.size();
                if (k > m && sim.j.back("П")) {
                    stub++;
                    var l = (Net.Leg) sim.body.get("П").todo.peekLast()[0];
                    if (l.length() > 300) far++;
                }
                m = k;
            }
            ok(sim.done() == 1, "тупик: не доїхав " + sim.state());
        }
        ok(far == 0 && stub > 0 && stub <= 40, "тупик: задом " + stub + ", здалеку " + far);

        Net net = line(3, 2, true);
        Journal journal = new Journal(net);
        journal.addTrain("П", "Рута", 80, "Захід-1", 0);
        journal.front("П", 0);
        double[] around = new double[net.berths.size() * 2];
        Arrays.fill(around, Planner.INF);
        for (var b : net.berths) {
            if (b.place().startsWith("Р")) around[b.idx() * 2] = around[b.idx() * 2 + 1] = 1500;
        }
        int b = journal.swap("П", net.place("Схід"), i -> around[i], 500);
        ok(b >= 0 && net.berths.get(b).place().equals("Р1"), "перечеплення: " + b);
        ok(journal.swap("П", net.place("Р1"), i -> around[i], 500) < 0, "до сусідньої колії перечіпляти нема сенсу");
        journal.front("П", 1);
        ok(journal.swap("П", net.place("Схід"), i -> around[i], 500) < 0, "і так їде вперед");
        journal.front("П", -1);
        ok(journal.swap("П", net.place("Схід"), i -> around[i], 500) < 0, "локомотив з обох боків");

        for (int far2 : new int[] {1500, 4000}) {
            Net c = new Net();
            c.berth("Захід", "Захід", 100, true);
            c.berth("Схід", "Схід", 100, true);
            c.berth("Кільце", "Кільце", 100, true);
            c.link("Захід", 1, "Схід", 0, 3000, "лінія");
            c.link("Захід", 0, "Кільце", 0, far2, "к1");
            c.link("Захід", 0, "Кільце", 1, far2, "к2");
            Journal y = new Journal(c);
            y.addTrain("П", "Рута", 80, "Захід", 0);
            y.front("П", 0);
            ok(y.swap("П", c.place("Схід"), i -> 1500, 500) >= 0, "перечепити ближче, ніж через кільце");
            ok(y.swap("П", c.place("Схід"), i -> 1500, 500, 3000) < 0 == (far2 == 1500), "кільце " + far2);
        }

        for (boolean ring : new boolean[] {true, false}) {
            Net c = new Net();
            c.berth("Захід", "Захід", 100, true);
            c.berth("Схід", "Схід", 100, true);
            c.berth("Кільце", "Кільце", 100, true);
            c.link("Захід", 1, "Схід", 0, 3000, "лінія");
            c.link("Захід", 0, "Кільце", 0, 100, "к1");
            if (ring) c.link("Захід", 0, "Кільце", 1, 100, "к2");
            Sim sim = new Sim(c, 1);
            var d = sim.depot("Рута");
            sim.train("П", d, 20, "Захід", 0);
            sim.j.front("П", 0, true);
            d.addTrip(trip("р", "Рута", 0, "П", to("Схід")), 0);
            runAll(sim, 1, 60000);
            ok(sim.j.back("П") != ring, "локомотив сам, кільце " + ring);
        }

        for (boolean past : new boolean[] {true, false}) {
            Net c = new Net();
            for (String n : new String[] {"Старт", "Далі", "Депо"}) c.berth(n, n, 100, true);
            if (past) {
                c.link("Старт", 1, "Далі", 0, 300, "лінія");
                c.link("Депо", 1, "Далі", 0, 200, "депо");
            } else {
                c.link("Старт", 1, "Депо", 1, 300, "лінія");
            }
            ok(c.blind(2) && c.door(2) == 1 && c.blind(0) == true, "тупик видно");
            Journal y = new Journal(c);
            double[] w = y.ways(0, 1, 30);
            ok(w[2 * 2 + 1] < 5000 == past, "дорога задом у депо: " + Arrays.toString(w));
            Sim sim = new Sim(c, 1);
            var d = sim.depot("Рута");
            sim.train("П", d, 20, "Старт", 0);
            sim.j.front("П", 1, true);
            ok(sim.j.distance("П", Set.of(2), z -> 1) != Planner.INF == past, "депо задом " + past);
            if (!past) continue;
            d.addTrip(new Dispatcher.Trip("р", "Рута", 0, "П",
                    List.of(new Dispatcher.Stop("Депо", new Dispatcher.Work() {

                public boolean step(String t, long now) {
                    return true;
                }

                public int face(String t, int z) {
                    return c.door(z);
                }
            }))), 0);
            runAll(sim, 1, 60000);
            ok(sim.j.at("П").equals("Депо")
                    && sim.j.front("П") == 1, "став у депо біля виїзду: " + sim.j.at("П") + " " + sim.j.front("П"));
        }

        for (boolean by : new boolean[] {true, false}) {
            Net c = new Net();
            for (String n : new String[] {"С", "О", "П", "Х"}) c.berth(n, n, 100, true);
            c.link("С", 1, "О", 0, 200, "а");
            c.link("О", 1, "Х", 0, 100, "б");
            if (by) {
                c.link("С", 1, "П", 0, 200, "в");
                c.link("П", 1, "Х", 0, 100, "г");
            }
            Journal y = new Journal(c);
            double[] w = y.ways(0, 1, 30);
            ok(w[1 * 2 + 1] < 1000 && w[1 * 2] > 3000, "дорога до об'їзду: " + Arrays.toString(w));
            ok(y.round(1, 1, 30, 0, 1) < 5000 == by, "вернутися паралельною: " + y.round(1, 1, 30, 0, 1));
            ok(y.round(1, 0, 30, 0, 1) < 1000, "вернутися тим самим боком");
        }

        {
            Net c = new Net();
            c.berth("Станція", "Станція", 400, true);
            c.berth("Сусідня", "Сусідня", 400, true);
            c.berth("Перегін", "Перегін", 3000, true);
            c.berth("Петля", "Петля", 400, true);
            c.berth("Далека", "Далека", 3000, true);

            for (String[] q : new String[][] {{"Станція", "Перегін", "стрілка"}, {"Сусідня", "Перегін", "стрілка"},
                    {"Перегін", "Петля", "далі"}, {"Петля", "Далека", "ще далі"}}) {
                int f = c.berthIdx(q[0]), e = c.berthIdx(q[1]);
                List<Net.Use> u = List.of(new Net.Use(c.res(q[2]), 0));
                c.leg(f, 1, e, 0, 100 + c.berths.get(e).length(), u);
                c.leg(e, 0, f, 1, 100 + c.berths.get(f).length(), u);
            }
            Journal y = new Journal(c);
            double[] slow = y.ways(0, 1, 100), quick = y.ways(0, 1, 100, true);
            ok(quick[1 * 2 + 1] < quick[3 * 2 + 1] && quick[1 * 2 + 1] < 2500 && slow[1 * 2 + 1] > quick[1 * 2 + 1]
                    + 3000, "маневри: " + Arrays.toString(quick) + " " + Arrays.toString(slow));
            ok(y.round(1, 1, 60, 0, 1, true) < 2500 && y.round(1, 1, 60, 0, 1) > 3000, "назад на маневрах");
            Sim sim = new Sim(c, 1);
            var d = sim.depot("Рута");
            sim.train("П", d, 100, "Станція", 0);
            sim.j.front("П", 1, false);
            sim.j.shunt("П");
            ok(sim.j.copy().distance("П", Set.of(1), z -> 1) < 2500,
                    "шлях маневрового: " + sim.j.distance("П", Set.of(1), z -> 1));
        }
        return "кільце: ходів " + legs + ", задом " + back + "; без локомотива з одного боку " + plain
                + "; тупик: задом лише " + stub + " коротких ходів; перечеплення на першому роз'їзді";
    }

    static String wagonsAhead() {
        StringBuilder text = new StringBuilder();
        for (int kind = 0; kind < 4; kind++) {
            Journal j = new Journal(line(3, 2, true));
            j.addTrain("А", "Рута", kind == 2 ? 25 : 80, kind == 2 ? "Схід-1" : "Захід-1", kind == 2 ? 0 : 0);
            j.addTrain("Б", "Рута", 30, "Схід-2", 0);

            if (kind == 2) j.stand("ваг", "Рута", "Р1-1", 0);
            List<Forecast.Hook> h = List.of(new Forecast.Hook(0, false, "ваг", 25, -1),
                    new Forecast.Hook(2, true, "ваг", 80, kind == 2 ? 1 : -1));
            List<String> way = kind == 3 ? List.of("Р1", "Захід", "Р1", "Схід") : List.of("Р1", "Схід", "Р1", "Захід");
            int left = kind == 1 || kind == 3 ? 3 : 1, stop = kind == 2 ? 1 : 0;
            var lines = List.of(new Forecast.Line("А", way, stop, kind == 2 ? 0 : -1, Collections.nCopies(4, 100L),
                    false, left, 0, 0, 0, false, h, 0, kind == 3 ? 0 : 1), new Forecast.Line("Б",
                    List.of("Захід", "Схід"), 0, -1, List.of(100L, 100L), false, 50, 0, 0, 0));
            var f = Forecast.run(j, new Times(), Map.of(), lines, List.of(), Map.of(), 5, 1000, 72000);
            long n = f.arrivals().stream().filter(x -> x.train().equals("А")).count(), other = f.arrivals().size() - n;
            long wait = f.bars()
                    .stream()
                    .filter(x -> x.train().equals("А") && x.kind() == Forecast.Kind.WAIT)
                    .mapToLong(x -> x.end() - x.start())
                    .max()
                    .orElse(0);

            for (String id : List.of("А", "Б")) {
                String at = null;
                for (var x : f.bars()) {
                    if (x.train().equals(id)) {
                        ok(at == null
                                || at.equals(x.from()),
                                    "варіант " + kind + ": " + id + " був на " + at + ", а далі " + x);
                        at = x.to();
                    }
                }
            }
            ok(n == 4L * left - stop, "варіант " + kind + ": зупинок " + n + " "
                    + f.arrivals().stream().filter(x -> x.train().equals("А")).toList());
            ok(wait < 6000, "варіант " + kind + ": чекає " + wait);
            ok(other > 10, "другий потяг стоїть: " + other);
            text.append(n).append("/").append(wait).append(" ");
        }

        Journal j = new Journal(line(3, 2, true)), real;
        j.addAssist("А", "Рута", 25, true, "Р1-1", null, List.of(new Net.Use(j.net.berthIdx("Р1-1"), 0, true)));
        j.addTrain("Б", "Рута", 30, "Схід-2", 0);
        real = j.copy();
        real.settle("А", "Р1-1", 80);
        var f = Forecast.run(real, new Times(), Map.of(),
                List.of(new Forecast.Line("А", List.of("Р1", "Схід"), 0, 50, List.of(300L, 100L), false, 1, 0, 0, 0)),
                List.of(), Map.of(), 5, 1000, 72000);
        var a = f.arrivals().stream().filter(x -> x.train().equals("А")).toList();
        ok(a.size() == 2 && a.get(0).leave() == 1250 && a.get(1).at() > 1250 && a.get(1).at() < 6000
                && j.length("А") == 25, "об'їзд своїх вагонів: " + a);
        return "зупинок/найдовше чекання: " + text;
    }

    static String batches() {
        var W = Supply.Handling.State.WORKING;
        long now = 0, on = 0;
        var h = new Supply.Handling(true, Long.MAX_VALUE);
        for (int k = 0; k < 20; k++) {
            on += 64;
            for (int i = 0; i < 26; i++, now += 20) {
                ok(h.step(on, now, on * 1000 + i / 5) == W, "покинув пачку " + k + " на " + i * 20);
            }
        }
        long from = now;
        while (h.step(on, now, 7) == W) now += 20;
        ok(h.step(on, now, 7) == Supply.Handling.State.STUCK && now - from <= 820, "стояв після кінця " + (now - from));

        var x = new Supply.Handling(true, Long.MAX_VALUE);
        x.step(0, 0, 0);
        x.step(5, 20, 1);
        long t = 40;
        while (x.step(5, t, t) == W) t += 20;
        ok(t <= 1300, "чекав " + t);

        var q = new Supply.Handling(true, 100);
        q.step(0, 0);
        q.step(5, 20);
        ok(q.step(5, 400) == W && q.step(5, 420) == Supply.Handling.State.STUCK, "рідина");
        return "20 пачок, після кінця " + (now - from) + " тіків";
    }

    static String relay() {
        Supply sup = new Supply();
        List<Supply.Shelf> l = new ArrayList<>();
        var a = new Supply.Shelf("Завод", "f:лава", "Рута", Supply.Role.SOURCE, 0);
        a.see(1000, 1000, false, 1);
        l.add(a);
        var b = new Supply.Shelf("Цех", "f:лава", "Рута", Supply.Role.STORE, 300);
        b.see(0, 1000, false, 1);
        l.add(b);
        Supply.Way way = (id, x, y) -> x.equals(y) ? 0 : 500;
        var other = new Supply.Truck("другий", "Рута", false, true, "Завод", Map.of(), g -> 400);
        var sick = sup.plan(l, List.of(new Supply.Truck("перший", "Рута", false, true, "Завод", Map.of(), g -> 400)),
                List.of(), way).get(0);
        var r = new Supply.Relay();
        long took = -1;
        for (long t = 0; t <= 20000 && took < 0; t += 5) {
            boolean over = r.over("перший", true, false, t);
            var fresh = sup.plan(l, List.of(other), over ? List.of() : List.of(sick), way);
            if (!fresh.isEmpty()) {
                took = t;
                ok(fresh.size() == 1 && fresh.get(0).train().equals("другий")
                        && fresh.get(0).amount() == sick.amount(), "узяв не те " + fresh);
            }
        }
        ok(took == Supply.Relay.WAIT, "інший узяв за " + took);

        ok(!r.over("перший", false, false, took + 5) && !r.over("перший", true, false, took + 10)
                && !r.over("перший", true, false, took + Supply.Relay.WAIT)
                && r.over("перший", true, false, took + 10 + Supply.Relay.WAIT), "відлік після ремонту");

        r.clear();
        r.over("перший", true, true, 0);
        ok(!r.over("перший", true, true, Supply.Relay.WAIT)
                && r.over("перший", true, true, Supply.Relay.LONG), "з тягачем");
        return "інший узяв через " + took / 1200 + " хв";
    }

    static String together() {
        Supply sup = new Supply();
        List<Supply.Shelf> l = new ArrayList<>();
        for (String g : new String[] {"item:a", "item:b", "item:c"}) {
            var x = new Supply.Shelf("Завод", g, "Рута", Supply.Role.SOURCE, 0);
            x.see(1000, 1000, false, 1);
            l.add(x);
        }
        long[][] need = {{500, 0}, {300, 290}, {400, 0}};
        int i = 0;
        for (String g : new String[] {"item:a", "item:b", "item:c"}) {
            var x = new Supply.Shelf("Цех", g, "Рута", Supply.Role.STORE, need[i][0]);
            x.see(need[i++][1], 2000, false, 1);
            l.add(x);
        }
        Supply.Way way = (id, a, b) -> a.equals(b) ? 0 : 500;
        var big = new Supply.Truck("малий", "Рута", false, true, "Завод", Map.of(), g -> 6400);
        var h = sup.plan(l, List.of(big), List.of(), way);
        ok(h.size() == 1 && h.get(0).goods().equals(Map.of("item:a", 500L, "item:c", 400L)), "великий вагон " + h);
        ok(sup.plan(l, List.of(new Supply.Truck("другий", "Рута", false, true, "Завод", Map.of(), g -> 6400)), h,
                way).isEmpty(), "другий рейс по те саме");
        var small = new Supply.Truck("малий", "Рута", false, true, "Завод", Map.of(), g -> 640);
        var k = sup.plan(l, List.of(small), List.of(), way).get(0);
        ok(k.total() <= 640 && k.total() > 600 && k.goods().size() == 2, "малий вагон " + k);
        var left = new Supply.Truck("малий", "Рута", false, true, "Завод",
                new TreeMap<>(Map.of("item:a", 100L, "item:c", 50L)), g -> 0);
        var q = sup.plan(l, List.of(left), List.of(), way);
        ok(q.size() == 1 && q.get(0).from() == null
                && q.get(0).goods().equals(Map.of("item:a", 100L, "item:c", 50L)), "залишок у вагоні " + q);
        return k.goods() + "";
    }

    static String pull() {
        for (boolean may : new boolean[] {true, false}) {
            Net net = new Net();
            for (String b : new String[] {"A", "Б", "депо", "Г"}) net.berth(b, b, 200, true);
            net.link("A", 1, "Б", 0, 1600, "!дорога 1", "!стрілка", "!дорога 2");
            net.link("депо", 0, "Б", 0, 900, "!стрілка", "!дорога 2");
            net.link("Б", 1, "Г", 0, 900, "!дорога 3");
            net.link("Г", 1, "Б", 1, 900, "!дорога 4", "!дорога 3");
            int a = net.berthIdx("A"), d = net.berthIdx("депо");
            Net.Leg in = net.pull(a, 1, d, 0, 1000, 0, 0,
                    List.of(new Net.Use(net.res("дорога 1"), 0), new Net.Use(net.res("дорога 2"), 0),
                        new Net.Use(net.res("стрілка"), 0)),
                    1, 1, 160, 110);
            ok(net.blind(d) && net.door(d) == 0, "витяжка не робить тупик прохідним");
            Journal journal = new Journal(net);
            journal.addTrain("П", "Рута", 100, "A", 0);
            journal.addTrain("Д", "Рута", 100, "Г", 0);
            journal.front("П", 1);
            journal.pulls("П", may);
            journal.request("П", Set.of(d), b -> 0, null, Journal.NORMAL);
            List<Journal.Permit> l = first(journal, "П");
            ok(l.size() == 1 && l.get(0).leg().idx() == in.idx(), "їде витяжкою: " + l);
            ok(journal.back("П"), "останній шматок - хвостом");

            journal.request("Д", Set.of(a), Journal.NORMAL);
            for (int i = 0; i < 20; i++) {
                for (Journal.Permit permit : journal.tick(1000 + i)) {
                    ok(permit.train().equals("Д")
                            && permit.leg().to() == net.berthIdx("Б"), "на дорозі маневр, а дозвіл " + permit);
                    journal.arrived("Д");
                }
            }
            journal.passed("П", true, a);
            journal.passed("П", false, net.res("дорога 1"));
            ok(journal.held("П").size() == 3, "за ним ще дорога за стрілкою, стрілка й депо: " + journal.held("П"));
            ok(journal.tick(1100).isEmpty(), "стрілка ще за ним");
            ok(journal.arrived("П"), "у депо");
            ok(journal.front("П") == 0, "локомотив біля виїзду");
            boolean went = false;
            for (int i = 0; i < 20; i++) {
                for (Journal.Permit permit : journal.tick(1200 + i)) {
                    went |= permit.train().equals("Д") && permit.leg().to() == a;
                }
            }
            ok(went, "дорога вільна, а другий стоїть");
            journal.arrived("Д");
            journal.request("П", Set.of(net.berthIdx("Б")), Journal.NORMAL);
            l = first(journal, "П");
            ok(l.size() == 1 && !journal.back("П"), "з депо передом: " + l);
        }

        {
            Net net = new Net();
            for (String b : new String[] {"A", "Б", "депо", "Г"}) net.berth(b, b, 200, true);
            net.link("A", 1, "Б", 0, 1600, "!дорога 1", "!стрілка", "!дорога 2");
            net.link("депо", 0, "Б", 0, 900, "!стрілка", "!дорога 2");
            net.link("Б", 1, "Г", 0, 9000, "!дорога 3");
            net.link("Г", 1, "Б", 1, 9000, "!дорога 4", "!дорога 3");
            net.link("депо", 1, "Г", 1, 9000, "!дорога 5");
            net.pull(net.berthIdx("A"), 1, net.berthIdx("депо"), 0, 1000, 0, 0,
                    List.of(new Net.Use(net.res("дорога 1"), 0), new Net.Use(net.res("дорога 2"), 0),
                        new Net.Use(net.res("стрілка"), 0)),
                    1, 1, 160, 110);
            long[] at = new long[2];
            for (int k = 0; k < 2; k++) {
                Journal journal = new Journal(net);
                journal.addTrain("П", "Рута", 100, "A", 0);
                journal.front("П", 1);
                var a = Forecast.run(journal, new Times(), Map.of(),
                        List.of(new Forecast.Line("П", List.of("депо"), 0, -1, List.of(100L), false, 1, 0, 0, 0, false,
                            List.of(), 0, -1, k == 0 ? Set.of() : Set.of(0))),
                        List.of(), Map.of(), 4, 0, 200000).next("П");
                at[k] = a == null ? -1 : a.at();
            }
            ok(at[1] > 0 && at[1] < 5000
                    && (at[0] < 0 || at[0] > at[1]), "прогноз витяжкою " + at[1] + ", без неї " + at[0]);
        }

        {
            Net net = new Net();
            for (String b : new String[] {"A", "Б", "C"}) net.berth(b, b, 200, true);
            net.link("A", 0, "Б", 0, 700, "!дорога 1");
            net.link("Б", 1, "C", 0, 800, "!дорога 4");
            int a = net.berthIdx("A"), c = net.berthIdx("C");
            net.pull(a, 1, c, 1, 3000, 0, 0,
                    List.of(new Net.Use(net.res("дорога 2"), 0), new Net.Use(net.res("дорога 3"), 0),
                        new Net.Use(net.res("стрілка"), 0)),
                    1, 1, 1400, 110);
            Journal journal = new Journal(net);
            journal.addTrain("П", "Рута", 100, "A", 1);
            journal.front("П", 0);
            journal.pulls("П", true);
            journal.request("П", Set.of(c), Journal.NORMAL);
            List<Journal.Permit> l = first(journal, "П");
            ok(l.size() == 1 && !l.get(0).leg().pull(), "передом ближче, а він витяжкою: " + l);
        }

        {
            Net net = new Net();
            for (String b : new String[] {"A", "П", "Б", "C"}) net.berth(b, b, 200, true);
            net.link("A", 0, "П", 0, 500, "!дорога 1");
            net.link("П", 1, "A", 0, 230, "!дорога 2");
            net.link("A", 1, "Б", 0, 900, "!дорога 3");
            net.link("A", 1, "C", 0, 1250, "!дорога 4", "!стрілка");
            int a = net.berthIdx("A"), b = net.berthIdx("Б"), c = net.berthIdx("C");
            net.pull(b, 1, c, 0, 456, 0, 0,
                    List.of(new Net.Use(net.res("дорога 5"), 0), new Net.Use(net.res("дорога 6"), 0),
                        new Net.Use(net.res("стрілка"), 0)),
                    1, 1, 160, 110);
            Journal journal = new Journal(net);
            journal.addTrain("П", "Рута", 100, "A", 1);
            journal.front("П", 0);
            journal.request("П", Set.of(c), z -> 0, null, Journal.NORMAL);
            List<Journal.Permit> l = first(journal, "П");
            ok(l.size() == 1
                    && l.get(0).leg().to() == net.berthIdx("П"), "1250 блоків хвостом замість розвороту: " + l);
        }

        String r = "";
        for (int k = 0; k < 4; k++) {
            Net net = new Net();
            for (String b : new String[] {"A", "Б", "C"}) net.berth(b, b, 200, true);
            net.link("A", 1, "Б", 0, 1600, "!дорога 1", "!стрілка", "!дорога 2");
            net.link("C", 0, "Б", 0, 900, "!стрілка", "!дорога 2");
            net.link("C", 1, "Б", 1, 5000, "!дорога 5");
            Net.Leg in = net.pull(0, 1, 2, 0, 1000, 0, 0,
                    List.of(new Net.Use(net.res("дорога 1"), 0), new Net.Use(net.res("дорога 2"), 0),
                        new Net.Use(net.res("стрілка"), 0)),
                    1, 1, 160, k == 0 ? 90 : 110);
            Journal journal = new Journal(net);
            journal.addTrain("П", "Рута", 100, k != 1, "A", 0);
            journal.front("П", 1);
            journal.pulls("П", k != 2);
            journal.request("П", Set.of(2), Journal.NORMAL);
            List<Journal.Permit> l = first(journal, "П");
            boolean pulled = !l.isEmpty() && l.get(0).leg().idx() == in.idx();
            ok(pulled == (k == 3), "витяжка там, де не можна (" + k + "): " + l);
            r += pulled ? "+" : "-";
        }

        {
            Net net = new Net();
            for (String b : new String[] {"A", "Б", "C"}) net.berth(b, b, 200, true);
            net.link("A", 1, "Б", 0, 1600, "!дорога 1", "!стрілка", "!дорога 2");
            Net.Leg in = net.pull(0, 1, 2, 0, 1000, 0, 0,
                    List.of(new Net.Use(net.res("дорога 1"), 0), new Net.Use(net.res("дорога 2"), 0),
                        new Net.Use(net.res("стрілка"), 0)),
                    1, 1, 160, 110);
            Journal journal = new Journal(net);
            journal.addTrain("П", "Рута", 100, "A", 0);
            journal.front("П", 1);
            Dispatcher dispatcher = new Dispatcher("Рута", journal);
            dispatcher.addTrain("П");
            List<Set<Integer>> seen = new ArrayList<>();
            dispatcher.addTrip(new Dispatcher.Trip("т", "Рута", 0, "П",
                    List.of(new Dispatcher.Stop("C", new Dispatcher.Work() {

                public boolean step(String t, long now) {
                    return true;
                }

                public boolean pulls(String t) {
                    return true;
                }

                public Set<Integer> berths(String t) {
                    Set<Integer> z = Double.isInfinite(journal.distance(t, Set.of(2))) ? Set.of(1) : Set.of(2);
                    seen.add(z);
                    return z;
                }
            }))), 0);
            List<Journal.Permit> l = List.of();
            for (int i = 0; i < 40 && l.isEmpty(); i++) {
                dispatcher.tick(i);
                l = journal.tick(i);
            }
            ok(l.size() == 1 && l.get(0).leg().idx() == in.idx(),
                    "туди лише витяжка, а рейсу нема: " + l + " " + journal.reason("П"));
            ok(seen.stream().allMatch(z -> z.contains(2)), "дорогу міряли до дозволу на витяжку: " + seen);
        }
        return "у депо задом, з депо передом; решті " + r;
    }

    private static List<Journal.Permit> first(Journal journal, String train) {
        for (int i = 0; i < 40; i++) {
            List<Journal.Permit> l = new ArrayList<>(journal.tick(i));
            l.removeIf(p -> !p.train().equals(train));
            if (!l.isEmpty()) return l;
        }
        return List.of();
    }

    static String shuttle() {
        StringBuilder out = new StringBuilder();
        for (boolean siding : new boolean[] {true, false}) {
            Net net = new Net();
            for (String x : List.of("А", "Б")) {
                net.berth(x, x, 330, true);
                net.berth("П" + x, "Петля " + x, 460, true);
                net.link(x, 0, "П" + x, 0, 500, "!п" + x);
                net.link(x, 0, "П" + x, 1, 500, "!п" + x);
            }
            net.berth("Г", "Гілка", 170, true);
            net.berth("З", "Захід", 440, true);
            net.berth("Р", "Роз'їзд", 460, true);
            net.link("А", 1, "Б", 1, 1400, "!к1", "!к2", "!к3");
            net.link("А", 1, "Р", 0, 400, "!к1");
            net.link("Р", 1, "Б", 1, 700, "!к3");
            net.link("А", 1, "Г", 1, 1700, "!к1", "!к2", "!г");
            net.link("Б", 1, "Г", 1, 880, "!к3", "!г");
            net.link("А", 0, "З", 1, 840, "!з");
            Sim sim = new Sim(net, 1);
            var d = sim.depot("Рута");
            String[] id = {"Великий", "Малий"};
            sim.train(id[0], d, 43, "А", 1);
            sim.j.front(id[0], 0);
            sim.train(id[1], d, 42, "Г", 1);
            sim.j.front(id[1], 1);
            if (!siding) sim.j.park("ваг", "Рута", "Р");
            Map<String, Integer> was = new HashMap<>();
            int[] sent = {0, 0};
            long[] free = {1, 1500};
            double far = 0, back = 0;
            while (sim.now < 150000) {
                for (int i = 0; i < 2; i++) {
                    int k = i;
                    if (d.finished().stream().filter(x -> x.startsWith(id[k])).count() != sent[i]) continue;
                    if (free[i] == 0) free[i] = sim.now + 2600;
                    if (sim.now >= free[i]) {
                        free[i] = 0;
                        Dispatcher.Work work = pause(3500);
                        d.addTrip(new Dispatcher.Trip(id[i] + sent[i]++, "Рута", 1, id[i],
                                List.of(new Dispatcher.Stop("А", work), new Dispatcher.Stop("Б", work))), sim.now);
                    }
                }
                sim.step();
                for (String t : id) {
                    var q = sim.body.get(t).todo;
                    if (q.size() > was.getOrDefault(t, 0)) {
                        double l = ((Net.Leg) q.peekLast()[0]).length();
                        far += l;
                        if (sim.j.back(t)) back += l;
                    }
                    was.put(t, q.size());
                }
            }
            int trips = d.finished().size();
            out.append(siding ? "з роз'їздом: " : "без нього: ")
                    .append(trips)
                    .append(" рейсів, хвостом уперед ")
                    .append(Math.round(back))
                    .append(" з ")
                    .append(Math.round(far))
                    .append("; ");
            ok(trips >= 16, "замало рейсів: " + out);
            if (siding) ok(back == 0, "є де розвернутися, а їдуть хвостом уперед: " + out);
        }
        return out.toString();
    }

    static String exits() {
        Net net = new Net();
        for (String x : List.of("К", "П", "С", "Р")) net.berth(x, x, 300, true);
        net.link("К", 0, "П", 0, 200, "!п");
        net.link("К", 0, "П", 1, 200, "!п");
        net.link("К", 1, "С", 0, 500, "!1");
        net.link("С", 1, "Р", 0, 500, "!2");
        net.link("Р", 1, "С", 0, 900, "!1", "!3");
        int k = net.berthIdx("К"), p = net.berthIdx("П"), c = net.berthIdx("С"), r = net.berthIdx("Р");
        ok(net.door(k) == -1, "з К є виїзд в обидва боки");
        ok(net.exit(k, Set.of(r)) == 1 && net.exit(k, Set.of()) == 1
                && net.exit(k, Set.of(k)) == 1, "далі - не в петлю");
        ok(net.exit(k, Set.of(p)) == 0, "а коли саме туди - то туди");
        ok(net.exit(r, Set.of(k)) == -1, "на кільці байдуже: " + net.exit(r, Set.of(k)));
        return "К: " + net.exit(k, Set.of(r)) + ", на кільці " + net.exit(r, Set.of(k));
    }

    static Dispatcher.Work pause(long ticks) {
        return new Dispatcher.Work() {
            long at = -1;

            public boolean busy() {
                return true;
            }

            public boolean step(String t, long now) {
                if (at < 0) at = now;
                if (now - at < ticks) return false;
                at = -1;
                return true;
            }
        };
    }

    public static void main(String[] a) {
        Map<String, T> m = new LinkedHashMap<>();
        m.put("бік виїзду", Tests::exits);
        m.put("пачки різних предметів", Tests::batches);
        m.put("кілька товарів разом", Tests::together);
        m.put("рейс зламаного іншому", Tests::relay);
        m.put("1 забиті роз'їзди", Tests::jammedLoops);
        m.put("2 обмін місцями", Tests::swap);
        m.put("5 налив не переривати", Tests::pouring);
        m.put("3 завод з однією колією", Tests::factory);
        m.put("зламаний потяг", Tests::broken);
        m.put("одна одноколійка в один тік", Tests::oneTick);
        m.put("«Стоп» депо", Tests::depotStop);
        m.put("блоки на рейках", Tests::litter);
        m.put("вагони поруч зі своїми", Tests::besideOwn);
        m.put("передумав дорогою", Tests::changedMind);
        m.put("чесна черга", Tests::fair);
        m.put("служба підтримки", Tests::support);
        m.put("перезапуск", Tests::restart);
        m.put("вибір траси", Tests::ways);
        m.put("вагони", Tests::wagons);
        m.put("вагони в прогнозі", Tests::wagonsAhead);
        m.put("тягач на допомогу", Tests::tractor);
        m.put("тягач чужою дорогою", Tests::tractorFar);
        m.put("локомотивом уперед", Tests::headFirst);
        m.put("двоє туди-сюди", Tests::shuttle);
        m.put("витяжка", Tests::pull);
        m.put("аварійний", Tests::emergency);
        m.put("бронь аварійного", Tests::keeping);
        m.put("назви кнопок", Tests::words);
        m.put("5 куди дістає вагон", Tests::reach);
        m.put("короткі роз'їзди", Tests::shortLoops);
        m.put("журнал наново в дорозі", Tests::onWay);
        m.put("модель руху", Tests::motion);
        for (int i = 1; i <= 6; i++) {
            int seed = i;
            m.put("5 мережа гравця " + i, () -> economy(seed, 5));
        }
        m.put("прогноз", Tests::forecast);
        m.put("прогноз великої мережі", Tests::forecastBig);
        String part = a.length > 1 ? a[1] : "";
        if (a.length > 1 && a[0].equals("only")) {
            m.keySet().removeIf(k -> !k.contains(part));
            a = new String[] {"0", "0"};
        } else if (a.length > 0 && a[0].equals("base")) {
            a = new String[] {"0", "0"};
        } else if (a.length > 0) m.clear();
        int from = a.length > 0 ? Integer.parseInt(a[0]) : 0, seeds = a.length > 1 ? Integer.parseInt(a[1])
                : 2, trips = a.length > 2 ? Integer.parseInt(a[2]) : 250;
        if (seeds > 0) m.put("4 двадцять потягів", () -> big(seeds, from, trips, false));
        if (seeds > 0) m.put("двадцять потягів із поломками", () -> big(seeds, from + 1000, trips, true));
        int bad = 0;
        for (var e : m.entrySet()) {
            long t = System.nanoTime();
            String r;
            boolean good = true;
            try {
                r = e.getValue().run();
            } catch (Throwable error) {
                good = false;
                bad++;
                r = error
                        + (error instanceof AssertionError ? ""
                            : " " + Arrays.stream(error.getStackTrace()).limit(6).toList());
            }
            System.out.printf(Locale.ROOT, "%s %s [%.1f с] %s%n", good ? "ОК  "
                    : "ЗБІЙ", e.getKey(), (System.nanoTime() - t) / 1e9, r);
        }
        System.exit(bad == 0 ? 0 : 1);
    }
}
