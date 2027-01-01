package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Fleet;
import com.roma.kreiatdispatch.Fleet.Car;
import com.roma.kreiatdispatch.Purpose;
import com.simibubi.create.content.trains.station.NoShadowFontWrapper;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.lwjgl.glfw.GLFW;

final class FleetScreen extends Sheet {
    static Fleet.Cars all;

    static void forget() {
        all = null;
        chosen = null;
        every = common = false;
        look = "";
    }

    private static String look = "";
    private static boolean common;
    private static UUID chosen;
    private static boolean every;

    private final Roll list = new Roll(), card = new Roll();
    private final Map<AbstractWidget, Integer> fields = new LinkedHashMap<>();
    private Object shown;
    private int edited = -1;
    private String typed = "";
    private long since;
    private List<UUID> named = List.of();
    private EditBox name;

    FleetScreen() {
        super(Component.translatable("kreiat_dispatch.fleet"));
    }

    @Override
    int watch() {
        return 3;
    }

    private static Component role(int r) {
        return t(r < 0 ? "fleet.role.auto" : "fleet.role." + r);
    }

    private static Component load(String x) {
        return t(x.equals("*") ? "fleet.mixed" : "fleet.load." + (x.isEmpty() ? "all" : x));
    }

    static Component spot(Component where) {
        if (!(where.getContents() instanceof TranslatableContents c) || c.getArgs().length == 0) {
            return where;
        }
        Object last = c.getArgs()[c.getArgs().length - 1];
        Component text = last instanceof Component x ? x : Component.literal(String.valueOf(last));
        return c.getKey().equals(K + "fleet.in") ? t("fleet.train.of", text) : c.getKey().equals(K + "fleet.at") ? text
                : where;
    }

    private static String order(Component text) {
        return Pattern.compile("\\d+")
                .matcher(text.getString().toLowerCase(Locale.ROOT))
                .replaceAll(m -> String.format("%9s", m.group()));
    }

    private static Map<String, List<Car>> parts() {
        Map<String, List<Car>> r = new TreeMap<>();
        if (all == null) return r;
        for (Car car : all.cars()) {
            if (car.common() != common
                    || !found(look, car.called(), car.ownerName(), role(car.role()), Purpose.plain(car.load()) ? ""
                        : load(car.load()), car.where())) {
                continue;
            }

            boolean in = car.where().getContents() instanceof TranslatableContents x
                    && x.getKey().equals(K + "fleet.in");
            r.computeIfAbsent(car.role() == Fleet.LOCO ? "0" : (in ? "1" : "2") + spot(car.where()).getString(),
                    k -> new ArrayList<>()).add(car);
        }
        for (List<Car> l : r.values()) {
            l.sort(Comparator.comparing((Car car) -> car.name().isBlank())
                    .thenComparing(c -> order(c.called()))
                    .thenComparing(Car::id));
        }
        return r;
    }

    private static Car chosen() {
        return Crew.car(chosen);
    }

    private static List<Car> same(Car car) {
        List<Car> r = new ArrayList<>(List.of(car));
        if (car.role() != Fleet.LOCO) {
            for (Car o : all.cars()) {
                if (o != car && o.role() == car.role() && o.look() == car.look() && o.mine() == car.mine()) {
                    r.add(o);
                }
            }
        }
        return r;
    }

    void pick(UUID u) {
        chosen = u;
        card.home();
        rebuildWidgets();
    }

    void set(String what, String value) {
        send(picked(), what, value);
    }

    private static List<Car> picked() {
        Car car = chosen();
        return car == null ? List.of() : every ? same(car) : List.of(car);
    }

    private static String owner(List<Car> l) {
        String o = l.get(0).ownerName();
        for (Car car : l) {
            if (!car.ownerName().equals(o)) return "*";
        }
        return o;
    }

    private static String load(List<Car> l) {
        String o = l.get(0).load();
        for (Car car : l) {
            if (!car.load().equals(o)) return "*";
        }
        return Purpose.plain(o) ? "" : o;
    }

    private static Object flags() {
        List<Object> r = new ArrayList<>(List.of(common, every));
        for (Car car : picked()) {
            r.addAll(List.of(car.id(), car.can(), car.mine(), car.role(), car.load(), car.ownerName(), car.no(),
                    car.common(), car.base()));
        }
        return r;
    }

    private static void send(List<Car> l, String what, String value) {
        Panel.send(new Fleet.Edit(l.stream().map(Car::id).toList(), what, value));
    }

    private void commit() {
        if (edited < 0) return;
        edited = -1;
        if (!named.isEmpty()) Panel.send(new Fleet.Edit(named, "name", typed.trim()));
    }

    @Override
    public void removed() {
        commit();
        super.removed();
    }

    private int side() {
        return out - Math.clamp((out - in) * 36 / 100, 140, 200);
    }

    @Override
    void build() {
        tabs(2);
        task();
        int x = in, side = side();
        for (boolean k : new boolean[] {false, true}) {
            Component text = t("fleet.page." + (k ? "common" : "mine"));
            int w = font.width(text) + 14;
            hint(addRenderableWidget(new Skin.Tab(font, x, 50, w, text, common == k, b -> {
                if (common != k) {
                    commit();
                    common = k;
                    chosen = null;
                    list.home();
                    rebuildWidgets();
                }
            })), "fleet.page." + (k ? "common" : "mine"));
            x += w + 2;
        }
        addRenderableWidget(new Find(x + 2, 50, side - 8 - x, look, s -> {
            look = s;
            list.home();
        }));
        fields.clear();
        name = null;
        shown = flags();
        List<Car> l = picked();
        if (l.isEmpty()) return;
        boolean mine = l.stream().allMatch(Car::mine), loco = l.get(0).role() == Fleet.LOCO;
        int fx = field(), fw = out - 8 - fx, y = 72;
        name = hint(new EditBox(new NoShadowFontWrapper(font), fx + 5, 0, fw - 9, 10, t("fleet.name")),
                l.size() > 1 ? "fleet.name.all" : loco ? "fleet.name.train" : "fleet.name");
        name.setBordered(false);
        name.setTextColor(Skin.TITLE);
        name.setTextColorUneditable(0xFF7D6558);
        name.setMaxLength(24);
        name.setHint((l.size() > 1 ? t("fleet.name.empty") : l.get(0).called())
                .copy()
                .withStyle(s -> s.withColor(0xB5A48F).withItalic(true)));
        if (edited < 0) {
            String n = l.get(0).name();
            typed = l.stream().allMatch(c -> c.name().equals(n)) ? n : "";
        }
        name.setValue(typed);
        name.setEditable(mine);
        named = l.stream().map(Car::id).toList();
        name.setResponder(s -> {
            if (!s.equals(typed)) {
                typed = s;
                edited = 1;
                since = Util.getMillis();
            }
        });
        put(name, y + 5, true);
        y += 22;
        String[] loads = Purpose.of(l.get(0).role());
        String now = load(l), who = owner(l);
        if (loads.length > 0) {
            put(mark("load", new Pick(fx, 0, fw, 18, () -> now.isEmpty() ? load(loads[0]) : load(now),
                    () -> Arrays.stream(loads).map(FleetScreen::load).toList(),
                    () -> now.isEmpty() ? 0 : Arrays.asList(loads).indexOf(now),
                    i -> send(l, "load", loads[i]))), y, mine);
            y += 22;
        }
        if (shunter(l)) {
            String base = l.get(0).base();
            List<String> stops = new ArrayList<>(BoardScreen.view == null ? List.of() : BoardScreen.view.stations());
            if (!base.isEmpty() && !stops.contains(base)) stops.add(base);
            put(hint(mark("base",
                    new Pick(fx, 0, fw, 18, () -> base.isEmpty() ? t("fleet.base.none")
                        : Component.literal(base), () -> {
                List<Component> r = new ArrayList<>(List.of(t("fleet.base.none")));
                r.addAll(names(stops));
                return r;
            }, () -> stops.indexOf(base) + 1, i -> send(l, "base", i == 0 ? "" : stops.get(i - 1)))), "fleet.base"), y,
                    mine);
            y += 22;
        }
        List<Map.Entry<UUID, String>> people = all == null ? List.of() : new ArrayList<>(all.people().entrySet());
        put(hint(new Pick(fx, 0, fw, 18, () -> who.equals("*") ? t("fleet.mixed") : who.isEmpty() ? t("fleet.nobody")
                : Component.literal(who), () -> names(people.stream().map(Map.Entry::getValue).toList()), () -> {
            for (int i = 0; i < people.size(); i++) {
                if (people.get(i).getValue().equals(who)) return i;
            }
            return -1;
        }, i -> send(l, "owner", people.get(i).getKey().toString())), "fleet.owner"), y, mine);
        y += 22;
        put(hint(new Pick(fx, 0, fw, 18, () -> role(l.get(0).role()), () -> {
            List<Component> r = new ArrayList<>();
            for (int i = -1; i < Fleet.ROLES; i++) r.add(role(i));
            return r;
        }, () -> l.get(0).role() + 1, i -> send(l, "role", String.valueOf(i - 1))), "fleet.type"), y, mine);
    }

    private static boolean shunter(List<Car> l) {
        return l.size() == 1 && l.get(0).role() == Fleet.LOCO && l.get(0).hired() && l.get(0).load().equals("shunt");
    }

    private <T extends AbstractWidget> void put(T w, int y, boolean active) {
        addRenderableWidget(w);
        w.active = active;
        fields.put(w, y);
    }

    private int field() {
        int w = 0;
        for (String s : new String[] {"name", "for", "base", "whose", "kind"}) {
            w = Math.max(w, font.width(t("fleet." + s)));
        }
        return side() + 8 + Math.min(w + 8, (out - side()) / 2);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (name != null && name.isFocused()) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                commit();
                setFocused(null);
                return true;
            }
            return super.keyPressed(key, scan, mods) || key != GLFW.GLFW_KEY_ESCAPE;
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    void body(GuiGraphics graphics, int mx, int my) {
        if (edited > 0 && Util.getMillis() - since > 1500) commit();
        if (all != null && chosen != null && chosen() == null) chosen = null;
        if (!flags().equals(shown)) rebuildWidgets();
        list(graphics, mx, my);
        card(graphics, mx, my);
        if (all == null) return;
        long n = all.cars()
                .stream()
                .filter(c -> c.role() != Fleet.LOCO && c.common() == common)
                .count(), free = Crew.groups()
                .stream()
                .flatMap(q -> q.cars().stream())
                .map(Crew::car)
                .filter(c -> c != null && c.role() != Fleet.LOCO && c.common() == common)
                .count();
        status(graphics, t("fleet.sum", WhoScreen.count("cars", n), free), Skin.SOFT, mx, my);
    }

    private void list(GuiGraphics graphics, int mx, int my) {
        int b = bottom(), x1 = side() - 6;
        Skin.hole(graphics, in, 72, x1, b);
        int y = list.open(graphics, in, 72, x1, b), end = list.tall() ? x1 - 8
                : x1, n = Math.max(1, (end - in) / 98), cw = (end - in) / n;
        var parts = parts();
        if (parts.isEmpty()) {
            note(graphics, in + 8, 80, end - in - 16,
                    t(all == null ? "fleet.wait" : look.isEmpty() ? "fleet.empty" : "fleet.nothing"), Skin.SOFT, mx,
                    my);
        }
        Set<UUID> on = new HashSet<>();
        for (Car c : picked()) on.add(c.id());
        for (var e : parts.entrySet()) {
            List<Car> l = e.getValue();
            boolean loco = e.getKey().equals("0");
            head(graphics, in, y, end, loco ? t("fleet.roles.0", l.size())
                    : Component.empty()
                        .append(spot(l.get(0).where()))
                        .append(": ")
                        .append(WhoScreen.count("cars", l.size())));
            y += HEAD + 1;
            for (int k = 0; k < l.size(); k++) {
                Car c = l.get(k);
                int x = in + k % n * cw, z = y + k / n * 40;
                boolean over = at(mx, my, x, z, x + cw - 1, z + 39);
                if (on.contains(c.id())) {
                    graphics.fill(x, z, x + cw - 1, z + 39, PICKED);
                    if (c.id().equals(chosen)) graphics.renderOutline(x, z, cw - 1, 39, Skin.INK);
                } else if (over) graphics.fill(x, z, x + cw - 1, z + 39, OVER);
                Picture.car(graphics, c.id(), x + 5, z + 2, cw - 12, 24, false, 0);
                note(graphics, x + 6, z + 28, cut(c.called().getString(), cw - 9), Skin.INK);
                zone(x, z, x + cw - 1, z + 39, () -> {
                    commit();
                    if (!c.id().equals(chosen)) every = false;
                    chosen = c.id();
                    card.home();
                    rebuildWidgets();
                });
                mark("car" + c.id(), x, z, x + cw - 1, z + 39);
                if (over) tip = WhoScreen.about(c.id());
            }
            y += Math.ceilDiv(l.size(), n) * 40;
        }
        list.close(graphics, y);
    }

    private void card(GuiGraphics graphics, int mx, int my) {
        int b = bottom(), x = side();
        Skin.hole(graphics, x, TOP, out, b);
        List<Car> l = picked();
        if (l.isEmpty()) {
            int y = TOP + 10;
            for (var s : font.split(t("fleet.about"), out - x - 16)) {
                graphics.drawString(font, s, x + 8, y, Skin.SOFT, false);
                y += 11;
            }
            return;
        }
        Car c = l.get(0);
        boolean mine = l.stream().allMatch(Car::mine), loco = c.role() == Fleet.LOCO;
        int y = card.open(graphics, x, TOP, out, b), fx = field();
        Picture.car(graphics, c.id(), x + 10, y + 6, out - x - 20, 44, false, 0);
        note(graphics, x + 8, y + 56, out - x - 16,
                Component.empty().append(role(c.role())).append(", ").append(c.where()), Skin.DIM, mx, my);
        String[] names = Purpose.of(c.role()).length > 0 ? new String[] {"name", loco ? "sort" : "for", "whose", "kind"}
                : new String[] {"name", "whose", "kind"};
        if (shunter(l)) names = new String[] {"name", "sort", "base", "whose", "kind"};
        for (int i = 0; i < names.length; i++) {
            note(graphics, x + 8, y + 77 + 22 * i, fx - x - 12, t("fleet." + names[i]), Skin.INK, mx, my);
        }
        for (var e : fields.entrySet()) {
            int z = y + e.getValue(), h = e.getKey() == name ? 18 : e.getKey().getHeight(), t0 = e.getKey() == name
                    ? z - 5 : z;
            e.getKey().setY(z);
            e.getKey().visible = t0 >= TOP - 1 && t0 + h <= b + 1;
        }
        int ny = y + 72;
        graphics.fill(fx, ny, out - 8, ny + 18, 0xFF000000);
        graphics.fill(fx + 1, ny + 1, out - 9, ny + 17, !mine ? 0xFFCDBCA8 : name != null && name.isFocused()
                ? 0xFFFFFFFF : Skin.INK);
        graphics.fill(fx + 1, ny + 15, out - 9, ny + 16, 0xFFD9C3A5);
        int z = y + 78 + 22 * names.length;
        boolean use = l.stream().allMatch(Car::use), shift = l.stream().allMatch(Car::shift),
                open = l.stream().allMatch(Car::common);
        if (c.can()) {
            check(graphics, x + 8, z, t("fleet.can." + (loco ? "loco" : "cargo")), use, mx, my,
                    "fleet.use." + (loco ? "loco" : "cargo"), mine ? () -> send(l, "use", use ? "0" : "1") : null);
            mark("use", x + 6, z - 2, x + 26, z + 13);
            z += 17;
        }
        check(graphics, x + 8, z, t("fleet.can.shift"), shift, mx, my, "fleet.shift", mine
                ? () -> send(l, "shift", shift ? "0" : "1") : null);
        z += 17;
        if (!loco) {
            check(graphics, x + 8, z, t("fleet.can.common"), open, mx, my, "fleet.common", mine
                    ? () -> send(l, "owner", open ? minecraft.getUser().getProfileId().toString() : "common") : null);
            z += 17;
        }
        int n = same(c).size();
        if (n > 1) {
            graphics.fill(x + 8, z + 1, out - 8, z + 2, LINE);
            check(graphics, x + 8, z + 7, t("fleet.every", n), every, mx, my, "fleet.every", () -> {
                commit();
                every = !every;
                rebuildWidgets();
            });
            z += 24;
        }
        card.close(graphics, z);
    }
}
