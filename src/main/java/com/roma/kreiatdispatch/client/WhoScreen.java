package com.roma.kreiatdispatch.client;

import com.roma.kreiatdispatch.Build.Group;
import com.roma.kreiatdispatch.Fleet;
import com.roma.kreiatdispatch.Fleet.Car;
import com.roma.kreiatdispatch.Purpose;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class WhoScreen extends Sheet {
    private final Screen back;
    private final Crew crew;
    private final Roll locos = new Roll(), wagons = new Roll();

    WhoScreen(Screen back, Crew crew) {
        super(Component.translatable("kreiat_dispatch.who"));
        this.back = back;
        this.crew = crew;
    }

    @Override
    int watch() {
        return 4;
    }

    @Override
    public void onClose() {
        Panel.enter(back);
    }

    static List<UUID> train(UUID loco) {
        return Crew.consist(loco);
    }

    static List<Component> about(UUID u) {
        Car c = Crew.car(u);
        if (c == null) return null;
        List<Component> r = new ArrayList<>(List.of(c.called()));
        r.add(c.where());
        if (!Purpose.plain(c.load())) r.add(t("fleet.load." + c.load()));
        return r;
    }

    static Component count(String key, long n) {
        if (!Minecraft.getInstance().getLanguageManager().getSelected().startsWith("ru")) {
            return t(key + (n == 1 ? ".one" : ".many"), n);
        }
        long a = Math.abs(n) % 100, b = a % 10;
        return t(key + (a > 10 && a < 20 || b == 0 || b > 4 ? ".many" : b == 1 ? ".one" : ".few"), n);
    }

    static Component sum(Crew crew) {
        Car c = Crew.car(crew.loco());
        int n = crew.wagons().size();
        return c == null ? Component.empty() : n == 0 ? c.called() : t("who.sum", c.called(), count("cars", n));
    }

    @Override
    void build() {
        int bw = font.width(Component.translatable("gui.back")) + 14;
        hint(addRenderableWidget(new Skin.Key(font, out - bw, 25, bw, 17, Component.translatable("gui.back"),
                b -> onClose())), "back");
        mark("done",
                addRenderableWidget(new Skin.Arrow(font, left + wide, bottom() + 8, Math.min(120, wide / 3),
                    t("who.done"), b -> onClose())));
    }

    private record Part(Component head, List<UUID> cars) {}

    private List<Part> parts() {
        List<Part> r = new ArrayList<>();
        UUID me = crew.loco();
        List<UUID> own = Crew.consist(me).stream().filter(u -> crew.suits(Crew.car(u))).toList();
        if (!own.isEmpty()) {
            r.add(new Part(t("who.own", Crew.car(me) == null ? "" : Crew.car(me).called()), own));
        }
        Map<String, List<UUID>> by = new LinkedHashMap<>();
        Map<String, Component> name = new HashMap<>();
        for (Group group : Crew.groups()) {
            List<UUID> l = group.cars().stream().filter(u -> crew.suits(Crew.car(u))).toList();
            if (l.isEmpty()) continue;
            by.computeIfAbsent(group.where().getString(), k -> new ArrayList<>()).addAll(l);
            name.put(group.where().getString(), FleetScreen.spot(group.where()));
        }
        by.forEach((k, l) -> r.add(new Part(name.get(k), l)));
        return r;
    }

    @Override
    void think() {
        crew.tick();
    }

    void loco(UUID u) {
        crew.pick(u);
    }

    void cars(UUID... l) {
        crew.toggle(List.of(l));
    }

    @Override
    void body(GuiGraphics graphics, int mx, int my) {
        crew.tick();
        boolean auto = crew.auto();
        check(graphics, in + 2, 28, t(crew.move ? "who.auto.loco" : "who.auto"), auto, mx, my, "who.auto",
                () -> crew.free(!auto));
        int b = bottom(), strip = low() ? 26
                : 38, half = in + (out - in) * 38 / 100, y0 = 66, y1 = b - strip - (low() ? 5 : 18);
        List<Part> parts = parts();
        int free = parts.stream().mapToInt(x -> x.cars.size()).sum();
        note(graphics, in + 2, 54, t("who.loco"), Skin.SOFT);
        note(graphics, half + 4, 54, out - half - 6, crew.goods.size() == 1 && !crew.move
                ? t("who.cars.for", TaskScreen.good(crew.goods.get(0)), free) : t("who.cars", free), Skin.SOFT, mx, my);
        Skin.hole(graphics, in, y0, half - 2, y1);
        Skin.hole(graphics, half + 2, y0, out, y1);
        locos(graphics, half - 2, y0, y1, mx, my);
        int y = wagons.open(graphics, half + 2, y0, out, y1), end = wagons.tall() ? out - 8
                : out, x0 = half + 2, n = Math.max(1, (end - x0) / 104), cw = (end - x0) / n;
        if (free == 0) {
            note(graphics, x0 + 8, y0 + 8, end - x0 - 16, t(FleetScreen.all == null ? "fleet.wait" : "who.none.cars"),
                    Skin.SOFT, mx, my);
        }
        Set<UUID> on = crew.manual ? crew.cars : new HashSet<>(crew.wagons());
        for (Part part : parts) {
            boolean all = on.containsAll(part.cars), lit = at(mx, my, x0, y, end, y + 15);
            graphics.fill(x0, y, end, y + 15, PLUM);
            tick(graphics, x0 + 4, y + 2, all, lit, false);
            note(graphics, x0 + 20, y + 4, end - x0 - 24,
                    Component.literal(big(Component.empty()
                        .append(part.head)
                        .append(": ")
                        .append(count("cars", part.cars.size())))),
                    Skin.SOFT, mx, my);
            zone(x0, y, end, y + 15, () -> crew.toggle(part.cars));
            mark("head" + part.cars.get(0), x0, y, x0 + 90, y + 15);
            y += 16;
            for (int k = 0; k < part.cars.size(); k++) {
                UUID u = part.cars.get(k);
                Car c = Crew.car(u);
                int x = x0 + k % n * cw, z = y + k / n * 40;
                boolean over = at(mx, my, x, z, x + cw - 1, z + 39), yes = on.contains(u);
                if (yes || over) graphics.fill(x, z, x + cw - 1, z + 39, yes ? PICKED : OVER);
                tick(graphics, x + 4, z + 9, yes, over, false);
                Picture.car(graphics, u, x + 18, z + 3, cw - 22, 23, false, 0);
                note(graphics, x + 5, z + 28, cut(c.called().getString(), cw - 8), Skin.INK);
                zone(x, z, x + cw - 1, z + 39, () -> crew.toggle(List.of(u)));
                mark("car" + u, x, z, x + cw - 1, z + 39);
                if (over) tip = about(u);
            }
            y += Math.ceilDiv(part.cars.size(), n) * 40;
        }
        wagons.close(graphics, y);
        if (!low()) note(graphics, in + 4, b - strip - 12, t("who.goes"), Skin.SOFT);
        strip(graphics, in, b - strip, out, b, crew.row(), mx, my, u -> tip = about(u));
        boolean bad = !crew.wrong().getString().isEmpty();
        note(graphics, in + 4, b + 14, wide - Math.min(120, wide / 3) - 40, bad ? crew.wrong() : sum(crew), bad
                ? Skin.WARN : Skin.INK, mx, my);
    }

    private void locos(GuiGraphics graphics, int x1, int y0, int y1, int mx, int my) {
        List<Car> l = FleetScreen.all == null ? List.of() : FleetScreen.all.cars()
                .stream()
                .filter(c -> c.role() == Fleet.LOCO && c.mine())
                .sorted(Comparator.comparing(Car::busy)
                    .thenComparing((Car c) -> !c.hired())
                    .thenComparing(Car::name)
                    .thenComparing(Car::id))
                .toList();
        int y = locos.open(graphics, in, y0, x1, y1), end = locos.tall() ? x1 - 8
                : x1, shot = Math.min(84, (end - in) * 42 / 100);
        if (l.isEmpty()) {
            note(graphics, in + 8, y0 + 8, end - in - 16, t(FleetScreen.all == null ? "fleet.wait" : "who.none.locos"),
                    Skin.SOFT, mx, my);
        }
        UUID now = crew.loco();
        for (Car c : l) {
            boolean on = c.id().equals(now), over = !c.busy() && at(mx, my, in, y, end, y + 34);
            if (on || over) graphics.fill(in, y, end, y + 34, on ? PICKED : OVER);
            tick(graphics, in + 5, y + 11, on, over, c.busy());
            Picture.car(graphics, c.id(), in + 21, y + 4, shot, 26, false, 0);
            int x = in + shot + 27, w = end - x - 3;
            note(graphics, x, y + 8, w, c.called(), Skin.INK, mx, my);
            note(graphics, x, y + 19, w, t(c.busy() ? "who.busy" : "who.free"), c.busy() ? Skin.WARN
                    : Skin.DIM, mx, my);
            if (!c.busy()) zone(in, y, end, y + 34, () -> crew.pick(c.id()));
            mark("car" + c.id(), in, y, end, y + 34);
            y += 35;
        }
        locos.close(graphics, y);
    }
}
