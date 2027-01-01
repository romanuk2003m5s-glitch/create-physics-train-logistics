package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Build.Group;
import com.roma.kreiatdispatch.Fleet.Car;
import com.roma.kreiatdispatch.Queue;
import com.roma.kreiatdispatch.Queue.Point;
import com.roma.kreiatdispatch.Wire;
import com.roma.kreiatdispatch.Wire.Load;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

final class TaskScreen extends Sheet {
    private static final int CARGO = 0, MOVE = 1, ROUTE = 2, MANY = 8;
    private static final int STOP = 0, IN = 1, OUT = 2, LEAVE = 3;

    private static final class Stop {
        String place;
        int act;
        String good = "";
        final Set<UUID> off = new HashSet<>();
        AbstractWidget what, where, drop;
    }

    private final Screen back;
    private final Crew crew = new Crew();
    private int mode, every = -1;
    private String good, from, to, place;
    private final List<Stop> stops = new ArrayList<>(List.of(new Stop(), new Stop()));
    private final Roll list = new Roll();
    private AbstractWidget add;
    private final Map<String, AbstractWidget> field = new HashMap<>();
    private Skin.Arrow go;
    private Object asked;

    TaskScreen(Screen back, UUID loco) {
        super(Component.translatable("kreiat_dispatch.task"));
        this.back = back;
        crew.loco = loco;
    }

    @Override
    int watch() {
        return 4;
    }

    @Override
    public void onClose() {
        Panel.enter(back);
    }

    private static List<Load> loads(boolean source, String good) {
        return BoardScreen.view == null ? List.of() : BoardScreen.view.loads()
                .stream()
                .filter(l -> l.source() == source
                    && (good == null || l.good().equals(good)
                        || !source && l.good().equals("item:*") && good.startsWith("item:")))
                .toList();
    }

    private static List<String> goods(boolean source) {
        return loads(source, null)
                .stream()
                .sorted(Comparator.comparing((Load load) -> load.good()
                    .equals("item:*")).thenComparing(l -> l.name()
                    .getString()))
                .map(Load::good)
                .distinct()
                .toList();
    }

    static Component good(String good) {
        for (boolean s : new boolean[] {true, false}) {
            for (Load load : loads(s, null)) {
                if (load.good().equals(good)) return load.name();
            }
        }
        return Component.literal(good == null ? "" : good);
    }

    private static ItemStack icon(String good) {
        for (boolean s : new boolean[] {true, false}) {
            for (Load load : loads(s, null)) {
                if (load.good().equals(good)) return load.icon();
            }
        }
        return ItemStack.EMPTY;
    }

    static Component amount(String good, long n) {
        return good.startsWith("fluid:") ? WhoScreen.count("buckets", n / 1000) : t("pieces", n);
    }

    private static List<String> places(boolean source, String good) {
        return loads(source, good)
                .stream()
                .sorted(Comparator.comparingLong((Load load) -> source ? -load.have() : -load.free()))
                .map(Load::place)
                .distinct()
                .toList();
    }

    private static Load load(boolean source, String good, String place) {
        for (Load l : loads(source, good)) {
            if (l.place().equals(place)) return l;
        }
        return null;
    }

    private static String wants(String good, String from) {
        String best = null;
        double top = -1e18;
        for (String p : places(false, good)) {
            if (!p.equals(from)) {
                double v = 0;
                for (Wire.Shelf shelf : BoardScreen.view.shelves()) {
                    if (shelf.kind() == 1 && shelf.place().equals(p) && shelf.good().equals(good)) {
                        v = shelf.target() - shelf.have();
                    }
                }
                if (v > top) {
                    top = v;
                    best = p;
                }
            }
        }
        return best;
    }

    private static List<String> stations() {
        return BoardScreen.view == null ? List.of() : BoardScreen.view.stations();
    }

    private List<UUID> here(Stop stop) {
        List<UUID> r = new ArrayList<>(crew.wagons());
        for (Stop q : stops) {
            if (q == stop) break;
            if (q.act == LEAVE) r.removeAll(cars(q));
        }
        return r;
    }

    private static boolean suits(Stop stop, UUID u) {
        return stop.act == LEAVE || stop.act != STOP && Crew.fits(Crew.car(u), stop.good);
    }

    private List<UUID> cars(Stop stop) {
        return here(stop).stream().filter(u -> suits(stop, u) && !stop.off.contains(u)).toList();
    }

    private String missing() {
        if (mode == CARGO) {
            if (good == null) return "good";
            if (from == null) return "from";
            if (to == null) return "to";
        } else if (mode == MOVE) {
            if (crew.cars.isEmpty()) return "cars";
            if (place == null) return "place";
        } else {
            Stop was = null;
            for (Stop stop : stops) {
                if (stop.place == null) return "stop";
                if (was != null && was.place.equals(stop.place)) return "same";
                was = stop;
            }
            if (every > 0 && stops.get(0).place.equals(was.place)) return "same";
            if (every > 0 && stops.stream().anyMatch(s -> s.act == LEAVE)) return "leave";
        }
        if (crew.manual && crew.cars.isEmpty()) return "cars";
        if (!crew.ready()) return crew.wrong().getString().isEmpty() ? "wait" : "wrong";
        Car c = Crew.car(crew.loco());
        boolean busy = c != null && c.busy();
        if (busy && crew.wagons().isEmpty()) return "busy";
        if (mode == CARGO && crew.wagons().stream().noneMatch(u -> Crew.fits(Crew.car(u), good))) {
            return "wagons";
        }
        if (mode == ROUTE) {
            for (Stop stop : stops) {
                if (stop.act != STOP && cars(stop).isEmpty()) return "tick";
            }
        }
        return busy ? "busy" : null;
    }

    private boolean later(String miss) {
        return miss != null && (miss.equals("busy") || miss.equals("wrong") && crew.later());
    }

    private Component say(String m) {
        Car c = Crew.car(crew.loco());
        return m.equals("wrong") ? crew.wrong() : m.equals("busy") ? t("task.miss.busy", c == null ? "" : c.called())
                : t("task.miss." + m);
    }

    private void take(String g) {
        good = g;
        List<String> l = places(true, g);
        from = l.isEmpty() ? null : l.get(0);
        to = wants(g, from);
    }

    private void mode(int k) {
        if (k == ROUTE && mode == CARGO && good != null && stops.stream().allMatch(s -> s.place == null)) {
            Stop stop = stops.get(0), b = stops.get(1);
            stop.act = IN;
            b.act = OUT;
            stop.good = b.good = good;
            stop.place = from;
            b.place = to;
        }

        if ((k == MOVE) != crew.move) {
            crew.move = k == MOVE;
            crew.manual = k == MOVE;
            crew.cars.clear();
        }
        mode = k;
        rebuildWidgets();
    }

    private int mid() {
        return in + (out - in) * 56 / 100;
    }

    private int strip() {
        return low() ? 24 : 42;
    }

    private int end() {
        return bottom() - strip() - 26;
    }

    private int names() {
        int w = 0;
        for (String s : new String[] {"good", "from", "to", "cars"}) {
            w = Math.max(w, font.width(t("task." + s)));
        }
        return w + 12;
    }

    private int row(int k) {
        return TOP + (low() ? 2 : 8) + k * Math.clamp((end() + 4 - TOP) / 3, 24, 44);
    }

    private boolean roomy() {
        return row(1) - row(0) >= 31;
    }

    @Override
    void build() {
        if (map == null) map = MapScreen.small(minecraft);
        asked = null;
        field.clear();
        add = null;
        int bw = font.width(Component.translatable("gui.back")) + 14, y = bottom() + 9, mid = mid(), fx = in + names(),
                fw = mid - 8 - fx;
        hint(addRenderableWidget(new Skin.Key(font, out - bw, 25, bw, 17, Component.translatable("gui.back"),
                b -> onClose())), "back");
        bigs(in, List.of(t("task.0"), t("task.1"), t("task.2")),
                List.of(item("create:item_vault"), item("create:railway_casing"), item("create:schedule")), mode,
                bw + 4, -1, () -> 0, k -> {
            if (k != mode) mode(k);
        });
        if (mode == CARGO) {
            List<String> all = goods(true);
            field.put("good", mark("good", addRenderableWidget(new Pick(fx + 20, row(0), fw - 20, 18,
                    () -> good == null ? t("task.pick.good") : good(good),
                    () -> all.stream().map(TaskScreen::good).toList(), () -> index(all, good),
                    i -> take(all.get(i))))));
            field.put("from", mark("from", addRenderableWidget(new Pick(fx, row(1), fw, 18,
                    () -> good == null ? Component.empty() : name(from),
                    () -> places(true, good()).stream().map(p -> with(true, p)).toList(),
                    () -> index(places(true, good()), from), i -> {
                from = places(true, good()).get(i);
                if (from.equals(to)) to = wants(good, from);
            }))));
            field.put("to", mark("to", addRenderableWidget(new Pick(fx, row(2), fw, 18,
                    () -> good == null ? Component.empty() : name(to),
                    () -> takers().stream().map(p -> with(false, p)).toList(), () -> index(takers(), to),
                    i -> to = takers().get(i)))));
        } else if (mode == MOVE) {
            field.put("cars", mark("cars", addRenderableWidget(new Skin.Key(font, fx,
                    crew.cars.isEmpty() ? row(0) : row(1) + 4, Math.min(fw, 124), 18,
                    t(crew.cars.isEmpty() ? "task.pick.cars" : "task.other"), b -> who()))));
            field.put("place",
                    mark("place", addRenderableWidget(new Pick(fx, row(2) + 4, fw, 18, () -> name(place),
                        () -> names(stations()), () -> index(stations(), place), i -> place = stations().get(i)))));
        } else {
            for (Stop stop : stops) {
                int x = in + 22, w = mid - 34 - x;
                stop.what = addRenderableWidget(new Pick(x, 0, w * 54 / 100, 18, () -> act(stop.act, stop.good),
                        () -> acts().stream().map(a -> act(a.act, a.good)).toList(), () -> {
                    List<Stop> l = acts();
                    for (int i = 0; i < l.size(); i++) {
                        if (l.get(i).act == stop.act && l.get(i).good.equals(stop.good)) return i;
                    }
                    return 0;
                }, i -> choose(stop, acts().get(i))));
                stop.where = addRenderableWidget(new Pick(x + w * 54 / 100 + 2, 0, w - w * 54 / 100 - 2, 18,
                        () -> name(stop.place), () -> names(fit(stop)), () -> index(fit(stop), stop.place),
                        i -> stop.place = fit(stop).get(i)));
                stop.drop =
                        hint(addRenderableWidget(new Skin.Key(font, mid - 32, 0, 18, 18, Component.literal("x"), b -> {
                    stops.remove(stop);
                    rebuildWidgets();
                })), "build.drop");
                stop.drop.active = stops.size() > 2;
                mark("what" + stops.indexOf(stop), stop.what);
                mark("where" + stops.indexOf(stop), stop.where);
            }
        }
        if (mode == ROUTE && stops.size() < MANY) {
            add =
                    hint(mark("add",
                        addRenderableWidget(new Skin.Key(font, in + 22, 0, Math.min(124, mid - in - 40), 18,
                            t("build.add"), b -> {
                stops.add(new Stop());
                list.show(9999, 9999);
                rebuildWidgets();
            }))), "build.add");
        }
        int arrow = Math.min(120, wide / 3), pw = pick();
        if (mode != MOVE) {
            hint(mark("often", addRenderableWidget(new Pick(in, y, pw, 18, () -> TripScreen.often(every),
                    () -> Arrays.stream(TripScreen.EVERY).mapToObj(TripScreen::often).toList(), () -> {
                int n = 0;
                for (int i = 0; i < TripScreen.EVERY.length; i++) {
                    if (TripScreen.EVERY[i] <= every) n = i;
                }
                return n;
            }, i -> every = TripScreen.EVERY[i]))), "trip.often");
        }
        int cw = font.width(t("task.change")) + 14;
        hint(mark("change",
                addRenderableWidget(new Skin.Key(font, out - cw, bottom() - strip() - 21, cw, 18, t("task.change"),
                    b -> who()))),
                    "task.change");
        go = mark("go",
                addRenderableWidget(new Skin.Arrow(font, left + wide, y - 1, arrow, t("build.go"), b -> send())));
        go.active = false;
    }

    private int pick() {
        return Math.min(190, (out - in - Math.min(120, wide / 3)) * 62 / 100);
    }

    private void who() {
        crew.goods = goods();
        Panel.enter(new WhoScreen(this, crew));
    }

    private String good() {
        return good == null ? "" : good;
    }

    private List<String> takers() {
        return places(false, good()).stream().filter(p -> !p.equals(from)).toList();
    }

    private static int index(List<String> l, String s) {
        return s == null ? -1 : l.indexOf(s);
    }

    private static Component name(String place) {
        return place == null ? t("task.pick.place") : Component.literal(place);
    }

    private Component with(boolean source, String p) {
        Load l = load(source, good(), p);
        return Component.empty()
                .append(p)
                .append(": ")
                .append(amount(good(), l == null ? 0 : source ? l.have() : l.free()));
    }

    private static Component act(int act, String good) {
        return act == IN || act == OUT ? Component.empty().append(t("build.act." + act)).append(": ").append(good(good))
                : t("build.act." + act);
    }

    private List<Stop> acts() {
        List<Stop> r = new ArrayList<>();
        Set<String> out = new LinkedHashSet<>(goods(false));
        for (String s : goods(true)) {
            if (!places(false, s).isEmpty()) out.add(s);
        }
        out.remove("item:*");
        if (goods(true).contains("item:*") && !places(false, "item:*").isEmpty()) out.add("item:*");
        for (int k : new int[] {STOP, IN, OUT, LEAVE}) {
            for (String s : k == IN ? goods(true) : k == OUT ? out : List.of("")) {
                Stop stop = new Stop();
                stop.act = k;
                stop.good = s;
                r.add(stop);
            }
        }
        return r;
    }

    private List<String> fit(Stop stop) {
        return stop.act == IN ? places(true, stop.good) : stop.act == OUT ? places(false, stop.good) : stations();
    }

    private void choose(Stop stop, Stop a) {
        stop.act = a.act;
        stop.good = a.good;
        stop.off.clear();
        List<String> l = fit(stop);

        if (!l.contains(stop.place)) stop.place = l.size() == 1 ? l.get(0) : null;

        int i = stops.indexOf(stop);
        if (stop.act == IN && i + 1 < stops.size() && stops.get(i + 1).act == STOP && stops.get(i + 1).place == null
                && !places(false, stop.good).isEmpty()) {
            Stop q = stops.get(i + 1);
            q.act = OUT;
            q.good = stop.good;
            q.place = wants(stop.good, stop.place);
        }
    }

    private List<String> goods() {
        return mode == CARGO ? good == null ? List.of() : List.of(good) : mode == MOVE ? List.of()
                : stops.stream().filter(s -> s.act == IN || s.act == OUT).map(s -> s.good).distinct().toList();
    }

    private List<String> route() {
        List<String> r = new ArrayList<>();
        if (mode == CARGO) {
            if (from != null) r.add(from);
            if (to != null) r.add(to);
        } else if (mode == MOVE) {
            if (place != null) r.add(place);
        } else {
            for (Stop stop : stops) {
                if (stop.place != null) r.add(stop.place);
            }
        }
        return r;
    }

    private static String ids(Collection<UUID> l) {
        return String.join(",", l.stream().map(UUID::toString).toList());
    }

    private void queue() {
        List<Point> l = new ArrayList<>();
        if (mode == CARGO) {
            l.add(new Point(from, IN, good, List.of()));
            l.add(new Point(to, OUT, good, List.of()));
        } else if (mode == MOVE) {
            l.add(new Point(place, LEAVE, "", List.of()));
        } else {
            for (Stop stop : stops) {
                l.add(new Point(stop.place, stop.act, stop.good, List.copyOf(stop.off)));
            }
        }
        Panel.send(new Queue.Ask(Optional.ofNullable(crew.loco), mode == MOVE, crew.manual ? List.copyOf(crew.cars)
                : List.of(), mode == MOVE ? -1 : every, l));
        BoardScreen.queued();
        tab(1);
    }

    private void send() {
        String miss = missing();
        if (later(miss)) queue();
        if (miss != null) return;
        UUID loco = crew.loco();
        List<UUID> cars = crew.wagons(), own = Crew.consist(loco).stream().filter(u -> !Crew.motor(u)).toList(),
                drop = own.stream().filter(u -> !cars.contains(u)).toList();
        List<String> l = new ArrayList<>();

        if (!drop.isEmpty()) l.add("=#" + ids(drop));
        Set<UUID> been = new HashSet<>();
        for (UUID u : cars) {
            for (Group group : Crew.groups()) {
                if (group.cars().contains(u) && been.add(group.id())) {
                    l.add("+#" + group.id()
                            + (cars.containsAll(group.cars()) ? ""
                                : ":" + ids(group.cars().stream().filter(cars::contains).toList())));
                }
            }
        }
        if (mode == CARGO) {
            String fit = ids(cars.stream().filter(u -> Crew.fits(Crew.car(u), good)).toList());
            l.addAll(List.of(from, "*#in:" + fit + "@" + good, to, "*#out:" + fit + "@" + good));
        } else if (mode == MOVE) {
            l.addAll(List.of(place, "*#leave:" + ids(cars)));
        } else {
            for (Stop stop : stops) {
                l.add(stop.place);
                if (stop.act != STOP) {
                    l.add(stop.act == LEAVE ? "*#leave:" + ids(cars(stop))
                            : (stop.act == IN ? "*#in:" : "*#out:") + ids(cars(stop)) + "@" + stop.good);
                }
            }
        }
        Panel.send(new Wire.Order(loco, "build", l, mode == MOVE ? -1 : every));
        BoardScreen.chosen = loco;
        tab(1);
    }

    @Override
    void think() {
        crew.goods = goods();
        crew.stops = route();
        crew.tick();
    }

    TaskScreen with(String good) {
        take(good);
        return this;
    }

    @Override
    void body(GuiGraphics graphics, int mx, int my) {
        think();
        int b = bottom(), mid = mid(), fx = in + names(), fw = mid - 8 - fx, dy = 20;
        String miss = missing();
        boolean later = later(miss);
        go.active = miss == null || later;
        go.setMessage(t(later ? "task.queue" : "build.go"));
        if (mode == CARGO) {
            String[] s = {"good", "from", "to"};
            for (int k = 0; k < 3; k++) note(graphics, in + 4, row(k) + 5, t("task." + s[k]), Skin.INK);
            Skin.slot(graphics, fx, row(0));
            if (good != null) graphics.renderItem(icon(good), fx + 1, row(0) + 1);
            field.get("from").active = field.get("to").active = good != null;
            if (roomy() && good != null) {
                Load a = load(true, good, from), z = load(false, good, to);
                if (a != null) {
                    note(graphics, fx + 5, row(1) + dy, fw, t("task.have", amount(good, a.have())), Skin.DIM, mx, my);
                }
                if (z != null) {
                    note(graphics, fx + 5, row(2) + dy, fw, t("task.free", amount(good, z.free())), z.free() < 1000
                            && z.free() * (good.startsWith("fluid:") ? 1 : 1000) < 1000 ? Skin.WARN : Skin.DIM, mx, my);
                }
            }
            if (good != null && takers().isEmpty()) {
                note(graphics, fx + 5, row(2) + dy, fw, t("task.no_takers"), Skin.WARN, mx, my);
            }
            if (goods(true).isEmpty()) {
                note(graphics, fx + 5, row(0) + dy, fw, t("task.no_goods"), Skin.WARN, mx, my);
            }
        } else if (mode == MOVE) {
            note(graphics, in + 4, row(0) + 5, t("task.cars"), Skin.INK);
            note(graphics, in + 4, row(2) + 9, t("task.to"), Skin.INK);
            List<UUID> l = List.copyOf(crew.cars);
            field.get("cars").setY(l.isEmpty() ? row(0) : row(1) + 4);
            field.get("cars").setMessage(t(l.isEmpty() ? "task.pick.cars" : "task.other"));
            int n = Math.min(l.size(), Math.max(1, fw / 58)), w = Math.min(92, fw / Math.max(1, n));
            for (int k = 0; k < n; k++) {
                Picture.car(graphics, l.get(k), fx + k * w, row(0) - 2, w - 4, roomy() ? 28 : 20, false, 0);
            }
            if (n > 0 && roomy()) {
                note(graphics, fx + 5, row(0) + 31, fw, Component.empty()
                        .append(WhoScreen.count("cars", l.size()))
                        .append(", ")
                        .append(Crew.car(l.get(0)) == null ? Component.empty() : Crew.car(l.get(0)).where()), Skin.DIM,
                            mx, my);
            }
        } else {
            stops(graphics, mid, mx, my);
        }

        UUID me = crew.loco();
        List<String> way = crew.way();
        BoardScreen.chosen = me != null ? me : BoardScreen.chosen;
        if (me != null && !List.of(me, way).equals(asked)) {
            asked = List.of(me, way);
            Panel.send(new Wire.Order(me, "path", way, 0));
        }
        List<Component> over = map.small(graphics, mid + 2, TOP, out, end(), me == null ? new UUID(0, 0) : me, way, mx,
                my);
        if (over != null) tip = over;

        int top = b - strip(), room = out - in - font.width(t("task.change")) - 26;
        boolean bad = !crew.wrong().getString().isEmpty();
        if (bad) {
            note(graphics, in + 4, top - 15, room, crew.wrong(), later ? Skin.SOFT : Skin.WARN, mx, my);
        } else if (crew.loco() != null) {
            Component s = t("task.goes", WhoScreen.sum(crew));
            note(graphics, in + 4, top - 15, room, s, Skin.INK, mx, my);
            if (font.width(s) + 90 < room) {
                note(graphics, in + 12 + font.width(s), top - 15, t(crew.auto() ? "task.by" : "task.mine"), Skin.DIM);
            }
        } else {
            note(graphics, in + 4, top - 15, room, t("task.nobody"), Skin.DIM, mx, my);
        }
        strip(graphics, in, top, out, b, crew.row(), mx, my, u -> tip = WhoScreen.about(u));
        if (crew.row().isEmpty()) {
            graphics.drawCenteredString(font, t(crew.move ? "who.auto.loco" : "task.auto"), (in + out) / 2,
                    top + strip() / 2 - 4, Skin.DIM);
        }

        int x = mode == MOVE ? in + 4 : in + pick() + 8, w = left + wide + 2 - Math.min(120, wide / 3) - x;
        Component s = miss == null ? crew.minutes() < 0 ? Component.empty() : t("task.about", crew.minutes()) : later
                ? miss.equals("busy") ? say(miss) : t("task.later") : miss.equals("wait") || miss.equals("wrong")
                ? Component.empty() : say(miss);
        note(graphics, x, b + 14, w, s, miss == null || later ? Skin.SOFT : Skin.WARN, mx, my);
    }

    @Override
    void over(GuiGraphics graphics, int mx, int my) {
        String m = missing();
        AbstractWidget abstractWidget = m == null ? null : field.get(m);
        if (m != null && mode == ROUTE && m.equals("stop")) {
            for (Stop stop : stops) {
                if (stop.place == null) {
                    abstractWidget = stop.where;
                    break;
                }
            }
        }
        if (abstractWidget != null && abstractWidget.visible && abstractWidget.active) {
            frame(graphics, abstractWidget);
        }
    }

    private void stops(GuiGraphics graphics, int mid, int mx, int my) {
        int y0 = TOP, y1 = end(), y = list.open(graphics, in, y0, mid - 6, y1) + 2, end = mid - 14,
                n = Math.max(1, (end - in - 22) / 108), cw = (end - in - 22) / n;
        List<int[]> dots = new ArrayList<>();
        for (Stop stop : stops) {
            List<UUID> l = stop.act == STOP ? List.of() : here(stop).stream().filter(u -> suits(stop, u)).toList();
            for (AbstractWidget abstractWidget : new AbstractWidget[] {stop.what, stop.where, stop.drop}) {
                abstractWidget.setY(y);
                abstractWidget.visible = y >= y0 - 1 && y + 18 <= y1 + 1;
            }
            dots.add(new int[] {in + 4, y + 3});
            y += 21;
            for (int k = 0; k < l.size(); k++) {
                UUID u = l.get(k);
                boolean on = !stop.off.contains(u);
                int x = in + 22 + k % n * cw, z = y + k / n * 30;
                boolean over = at(mx, my, x, z, x + cw - 4, z + 29);
                graphics.fill(x, z, x + cw - 4, z + 29, on ? 0x384FA84A : 0x18000000);
                tick(graphics, x + 3, z + 9, on, over, false);
                Picture.car(graphics, u, x + 18, z + 1, cw - 26, 26, false, 0);
                zone(x, z, x + cw - 4, z + 29, () -> {
                    if (!stop.off.remove(u)) stop.off.add(u);
                });
                if (over) tip = WhoScreen.about(u);
            }
            if (stop.act != STOP && l.isEmpty()) {
                note(graphics, in + 26, y + 2, end - in - 28,
                        t(crew.wagons().isEmpty() ? "task.no_cars" : "task.no_fit"), Skin.DIM, mx, my);
                y += 14;
            }
            y += Math.ceilDiv(l.size(), n) * 30 + 4;
        }
        for (int i = 0; i + 1 < dots.size(); i++) {
            graphics.fill(dots.get(i)[0] + 5, dots.get(i)[1] + 11, dots.get(i)[0] + 8, dots.get(i + 1)[1] + 2,
                    Skin.SHINE);
        }
        for (int i = 0; i < dots.size(); i++) {
            badge(graphics, dots.get(i)[0], dots.get(i)[1], "" + (i + 1), 0);
        }
        if (add != null) {
            add.setY(y);
            add.visible = y >= y0 - 1 && y + 18 <= y1 + 1;
            y += 22;
        }
        list.close(graphics, y);
    }
}
