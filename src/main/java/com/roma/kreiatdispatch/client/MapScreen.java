package com.roma.kreiatdispatch.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.roma.kreiatdispatch.Chart;
import com.roma.kreiatdispatch.Needs;
import com.roma.kreiatdispatch.Needs.Need;
import com.roma.kreiatdispatch.Pointer;
import com.roma.kreiatdispatch.Service;
import com.roma.kreiatdispatch.Wire;
import com.roma.kreiatdispatch.Wire.Shelf;
import com.roma.kreiatdispatch.Wire.Train;
import com.simibubi.create.foundation.gui.AllGuiTextures;
import java.util.*;
import java.util.function.Consumer;
import kreiat.dispatch.core.Forecast.Bar;
import kreiat.dispatch.core.Forecast.Kind;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import org.joml.Matrix4f;

final class MapScreen extends Sheet {
    static final int RAIL = 0xFFB59370;
    private static final int EDGE = 0xFF2E1B1D, ROAD = 0xFF6A95F2, LATER = 0xFFB9CCF7;
    static final int NEW = 0xFF7BD66B;
    private static final double LEAST = 0.02, MOST = 8;
    private static final double STEP = 200;
    private static Chart.Plan plan;
    private static Chart.Moves was, now;
    private static long came;
    private static double cx, cz, zoom;
    private static boolean follow;

    static void accept(Chart.Plan v) {
        plan = v;
    }

    static void accept(Chart.Moves moves) {
        was = now;
        now = moves;
        came = Util.getMillis();
    }

    private static Chart.Route path;

    static void accept(Chart.Route route) {
        path = route;
    }

    static void forget() {
        plan = null;
        path = null;
        was = now = null;
        zoom = 0;
        follow = false;
    }

    private Need issue;
    private boolean aim;

    void show(Need need) {
        if (need != issue) {
            issue = need;
            aim = need != null;
            moved = false;
            fitted = null;
        }
    }

    private int x0, x1, y0, y1;
    private String station = "";
    private boolean drag;
    private long clicked;
    private final List<int[]> taken = new ArrayList<>();
    private final List<int[]> bodies = new ArrayList<>();

    MapScreen() {
        super(Component.translatable("kreiat_dispatch.map"));
    }

    private List<String> order;
    private UUID who;
    private int keys;
    private double vx, vz, vk;
    private Object fitted;
    private boolean moved;

    static MapScreen small(Minecraft mc) {
        MapScreen mapScreen = new MapScreen();
        mapScreen.minecraft = mc;
        mapScreen.font = mc.font;
        mapScreen.order = List.of();
        return mapScreen;
    }

    private void swap() {
        double a = cx, b = cz, c = zoom;
        cx = vx;
        cz = vz;
        zoom = vk;
        vx = a;
        vz = b;
        vk = c;
    }

    List<Component> small(GuiGraphics graphics, int ax, int ay, int bx, int by, UUID id, List<String> stops, int mx,
            int my) {
        x0 = ax;
        y0 = ay;
        x1 = bx;
        y1 = by;
        order = stops;
        who = id;
        tip = null;
        Skin.hole(graphics, x0, y0, x1, y1);
        if (plan == null || plan.lines().isEmpty()) {
            graphics.drawCenteredString(font,
                    Component.translatable("kreiat_dispatch.map." + (plan == null ? "wait" : "empty")), (x0 + x1) / 2,
                    (y0 + y1) / 2 - 4, Skin.SOFT);
            return null;
        }
        swap();
        List<int[]> way = path != null && path.train().equals(id) ? path.lines() : List.of();
        List<Object> now = List.of(System.identityHashCode(way.isEmpty() ? plan : way), x1 - x0, y1 - y0);
        if (aim) {
            aim();
            moved = true;
        } else if (!moved && !now.equals(fitted)) {
            fitted = now;
            fit(way.isEmpty() ? plan.lines() : way, way.isEmpty() ? null : body(id));
        }
        Skin.clip(graphics, x0, y0, x1, y1);
        field(graphics, mx, my);
        Skin.unclip(graphics);
        swap();
        return tip;
    }

    boolean scroll(double x, double y, double v) {
        if (!inside(x, y) || vk == 0) return false;
        swap();
        double wx = wx(x), wz = wz(y);
        zoom = Math.clamp(zoom * Math.pow(1.25, v), LEAST, MOST);
        cx = wx - (x - (x0 + x1) / 2.0) / zoom;
        cz = wz - (y - (y0 + y1) / 2.0) / zoom;
        swap();
        return moved = true;
    }

    boolean grab(double x, double y) {
        return drag = inside(x, y);
    }

    void drop() {
        drag = false;
    }

    boolean pull(double dx, double dy) {
        if (!drag || vk == 0) return false;
        vx -= dx / vk;
        vz -= dy / vk;
        return moved = true;
    }

    private String turn(String name) {
        StringJoiner stringJoiner = new StringJoiner(", ");
        if (order != null) {
            for (int i = 0; i < order.size(); i++) {
                if (order.get(i).equals(name)) stringJoiner.add("" + (i + 1));
            }
        }
        return stringJoiner.toString();
    }

    @Override
    int watch() {
        return 2;
    }

    private int side() {
        return out - Math.clamp((out - in) * 32 / 100, 118, 178);
    }

    @Override
    void build() {
        tabs(0);
        task();
        int x = in + 4, y = TOP + 4;
        for (int k = 0; k < 4; k++) {
            String[] key = {"map.near", "map.far", "map.all", "map.me"};
            int to = k, w = k < 2 ? 17 : font.width(t(key[k])) + 10;
            hint(addRenderableWidget(new Skin.Key(font, x, y, w, 17, t(key[k]), b -> move(to))), key[k]);
            x += w + 2;
        }
        keys = x;
    }

    private void move(int k) {
        if (zoom == 0) return;
        if (k < 2) {
            zoom = Math.clamp(zoom * (k == 0 ? 1.5 : 1 / 1.5), LEAST, MOST);
            return;
        }
        follow = false;
        if (k == 2) {
            zoom = 0;
        } else if (minecraft.player != null) {
            cx = minecraft.player.getX();
            cz = minecraft.player.getZ();
            zoom = Math.max(zoom, 1);
        }
    }

    private void trip() {
        Train t = BoardScreen.train(BoardScreen.chosen);
        if (t != null) Panel.enter(new TripScreen(this, t));
    }

    static void show(String station) {
        if (plan != null) {
            for (Chart.Stop stop : plan.stops()) {
                if (stop.name().equals(station)) {
                    show((int) stop.x(), (int) stop.z());
                    return;
                }
            }
        }
    }

    static void show(int x, int z) {
        follow = false;
        cx = x;
        cz = z;
        zoom = Math.max(zoom, 1.5);
    }

    private boolean inside(double x, double y) {
        return x >= x0 && x < x1 && y >= y0 && y < y1;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double h, double v) {
        if (super.mouseScrolled(x, y, h, v)) return true;
        if (!inside(x, y) || zoom == 0) return false;
        double wx = wx(x), wz = wz(y);
        zoom = Math.clamp(zoom * Math.pow(1.25, v), LEAST, MOST);

        if (!follow) {
            cx = wx - (x - (x0 + x1) / 2.0) / zoom;
            cz = wz - (y - (y0 + y1) / 2.0) / zoom;
        }
        return true;
    }

    @Override
    public boolean mouseClicked(double x, double y, int b) {
        if (super.mouseClicked(x, y, b)) return true;
        if (!inside(x, y)) return false;
        drag = true;
        Chart.Body body = train(x, y);
        if (body != null && body.kind() == 3) {
            if (b == 1) {
                Panel.send(new Wire.Store("ignore", "", "", "", 0, 0,
                        new BlockPos(Math.floorDiv(body.cars()[0], 2), body.way()[0],
                            Math.floorDiv(body.cars()[1], 2))));
            }
            return true;
        }
        if (body != null && body.kind() == 0) {
            boolean twice = body.id().equals(BoardScreen.chosen) && Util.getMillis() - clicked < 400;
            BoardScreen.chosen = body.id();
            station = "";
            clicked = Util.getMillis();
            if (twice) trip();
            return true;
        }
        Chart.Stop s = stop(x, y);
        if (s != null) {
            boolean twice = s.name().equals(station) && Util.getMillis() - clicked < 400;
            station = s.name();
            clicked = Util.getMillis();
            if (twice) {
                StockScreen.show(station);
                tab(3);
            }
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int b, double dx, double dy) {
        if (!drag) return super.mouseDragged(x, y, b, dx, dy);
        follow = false;
        cx -= dx / zoom;
        cz -= dy / zoom;
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int b) {
        drag = false;
        return super.mouseReleased(x, y, b);
    }

    private double px(double x) {
        return (x0 + x1) / 2.0 + (x - cx) * zoom;
    }

    private double py(double z) {
        return (y0 + y1) / 2.0 + (z - cz) * zoom;
    }

    private double wx(double x) {
        return cx + (x - (x0 + x1) / 2.0) / zoom;
    }

    private double wz(double y) {
        return cz + (y - (y0 + y1) / 2.0) / zoom;
    }

    private void fit() {
        fit(plan.lines(), null);
    }

    private void fit(List<int[]> lines, Chart.Body with) {
        double ax = 1e9, bx = -1e9, az = 1e9, bz = -1e9;
        if (with != null) {
            lines = new ArrayList<>(lines);
            lines.add(with.cars());
            lines.add(with.way());
        }
        for (int[] l : lines) {
            for (int i = 0; i + 1 < l.length; i += 2) {
                ax = Math.min(ax, l[i] / 2.0);
                bx = Math.max(bx, l[i] / 2.0);
                az = Math.min(az, l[i + 1] / 2.0);
                bz = Math.max(bz, l[i + 1] / 2.0);
            }
        }
        if (ax > bx) return;
        cx = (ax + bx) / 2;
        cz = (az + bz) / 2;

        double edge = order == null ? 34 : Math.min(52, (y1 - y0) * 0.36), side = order == null ? 70
                : Math.min(88, (x1 - x0) * 0.36);
        zoom = Math.clamp(Math.min((x1 - x0 - side) / Math.max(20, bx - ax), (y1 - y0 - edge) / Math.max(20, bz - az)),
                LEAST, 2);
    }

    private void aim() {
        aim = false;
        double ax = issue.x(), bx = ax, az = issue.z(), bz = az;
        for (int[] l : issue.lines()) {
            for (int i = 0; i + 1 < l.length; i += 2) {
                ax = Math.min(ax, l[i] / 2.0);
                bx = Math.max(bx, l[i] / 2.0);
                az = Math.min(az, l[i + 1] / 2.0);
                bz = Math.max(bz, l[i + 1] / 2.0);
            }
        }
        cx = (ax + bx) / 2;
        cz = (az + bz) / 2;
        zoom = Math.clamp(Math.min((x1 - x0) * 0.6 / Math.max(60, bx - ax), (y1 - y0) * 0.6 / Math.max(60, bz - az)),
                LEAST, 3);
    }

    private static void dash(Pen pen, double[] l, double w, int c) {
        double run = 0;
        for (int i = 0; i + 3 < l.length; i += 2) {
            double dx = l[i + 2] - l[i], dy = l[i + 3] - l[i + 1], len = Math.hypot(dx, dy);
            for (double s = 0; s < len;) {
                double in = (run + s) % 12, e = Math.min(len, s + (in < 6 ? 6 - in : 12 - in) + 1e-3);
                if (in < 6) {
                    pen.line(l[i] + dx * s / len, l[i + 1] + dy * s / len, l[i] + dx * e / len, l[i + 1] + dy * e / len,
                            w, c);
                }
                s = e;
            }
            run += len;
        }
    }

    private double[] screen(int[] l) {
        double[] r = half(l);
        for (int i = 0; i + 1 < r.length; i += 2) {
            r[i] = px(r[i]);
            r[i + 1] = py(r[i + 1]);
        }
        return r;
    }

    private static double[] at(Chart.Body body) {
        double[] r = new double[body.cars().length];
        Chart.Body o = null;
        if (was != null) {
            for (Chart.Body x : was.all()) {
                if (x.id().equals(body.id()) && x.cars().length == r.length) o = x;
            }
        }
        double k = o == null ? 1 : Math.clamp((Util.getMillis() - came) / STEP, 0, 1);
        for (int i = 0; i < r.length; i++) {
            r[i] = (o == null ? body.cars()[i] : o.cars()[i] + (body.cars()[i] - o.cars()[i]) * k) / 2;
        }
        return r;
    }

    private static double far(double x, double y, double ax, double ay, double bx, double by) {
        double dx = bx - ax, dy = by - ay,
                k = Math.clamp(((x - ax) * dx + (y - ay) * dy) / Math.max(1e-9, dx * dx + dy * dy), 0, 1);
        return Math.hypot(ax + dx * k - x, ay + dy * k - y);
    }

    private Chart.Body train(double x, double y) {
        Chart.Body best = null;
        double near = 7;
        if (now != null && inside(x, y)) {
            for (Chart.Body body : now.all()) {
                double[] c = at(body);
                for (int i = 0; i + 1 < c.length; i += 2) {
                    int j = Math.min(i + 2, c.length - 2);
                    double d = far(x, y, px(c[i]), py(c[i + 1]), px(c[j]), py(c[j + 1])) + body.kind();
                    if (d < near) {
                        near = d;
                        best = body;
                    }
                }
            }
        }
        return best;
    }

    private Chart.Stop stop(double x, double y) {
        Chart.Stop best = null;
        double near = 8;
        if (plan != null && inside(x, y)) {
            for (Chart.Stop s : plan.stops()) {
                double d = Math.hypot(px(s.x()) - x, py(s.z()) - y) + (s.kind() == 1 ? 2 : 0);
                if (d < near) {
                    near = d;
                    best = s;
                }
            }
        }
        return best;
    }

    static final class Pen {
        private final Matrix4f m;
        private final BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,
                DefaultVertexFormat.POSITION_COLOR);

        Pen(GuiGraphics graphics) {
            graphics.flush();
            m = graphics.pose().last().pose();
        }

        void line(double ax, double ay, double bx, double by, double w, int c) {
            double dx = bx - ax, dy = by - ay, l = Math.hypot(dx, dy);
            if (l < 1e-6) {
                dx = 1;
                dy = 0;
                l = 1;
            }

            double ux = dx / l * w / 2, uy = dy / l * w / 2;
            quad(ax - ux - uy, ay - uy + ux, ax - ux + uy, ay - uy - ux, bx + ux + uy, by + uy - ux, bx + ux - uy,
                    by + uy + ux, c);
        }

        void quad(double ax, double ay, double bx, double by, double cx, double cy, double dx, double dy, int c) {
            for (double[] p : new double[][] {{ax, ay}, {bx, by}, {cx, cy}, {dx, dy}}) {
                b.addVertex(m, (float) p[0], (float) p[1], 0).setColor(c);
            }
        }

        void done() {
            MeshData meshData = b.build();
            if (meshData == null) return;
            RenderSystem.enableBlend();
            RenderSystem.disableCull();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferUploader.drawWithShader(meshData);
            RenderSystem.enableCull();
        }
    }

    private void path(Pen pen, double[] l, double w, int c) {
        if (l.length == 2) pen.line(px(l[0]), py(l[1]), px(l[0]), py(l[1]), w, c);
        for (int i = 0; i + 3 < l.length; i += 2) {
            double ax = px(l[i]), ay = py(l[i + 1]), bx = px(l[i + 2]), by = py(l[i + 3]);
            if (Math.max(ax, bx) < x0 - 9 || Math.min(ax, bx) > x1 + 9 || Math.max(ay, by) < y0 - 9
                    || Math.min(ay, by) > y1 + 9) {
                continue;
            }
            pen.line(ax, ay, bx, by, w, c);
            if (c == EDGE) mark(ax, ay, bx, by);
        }
    }

    private final BitSet rails = new BitSet();

    private void mark(double ax, double ay, double bx, double by) {
        int n = (int) Math.min(700, Math.hypot(bx - ax, by - ay) / 3 + 1);
        for (int i = 0; i <= n; i++) {
            double x = ax + (bx - ax) * i / n, y = ay + (by - ay) * i / n;
            if (inside(x, y)) rails.set((int) y / 3 * 2000 + (int) x / 3);
        }
    }

    private boolean bare(int ax, int ay, int bx, int by) {
        for (int y = ay / 3; y <= by / 3; y++) {
            int i = rails.nextSetBit(y * 2000 + ax / 3);
            if (i >= 0 && i <= y * 2000 + bx / 3) return false;
        }
        return true;
    }

    private static double[] half(int[] l) {
        double[] r = new double[l.length];
        for (int i = 0; i < r.length; i++) r[i] = l[i] / 2.0;
        return r;
    }

    private final Roll cards = new Roll();

    @Override
    void body(GuiGraphics graphics, int mx, int my) {
        x0 = in;
        y0 = TOP;
        x1 = side() - 6;
        y1 = bottom();
        Skin.hole(graphics, x0, y0, x1, y1);
        if (plan == null || plan.lines().isEmpty()) {
            graphics.drawCenteredString(font, t("map." + (plan == null ? "wait" : "empty")), (x0 + x1) / 2,
                    (y0 + y1) / 2 - 4, Skin.SOFT);
        } else {
            if (zoom == 0) fit();
            Chart.Body mine = body(BoardScreen.chosen);
            if (follow && mine != null && mine.cars().length > 1) {
                double[] c = at(mine);
                cx = c[0];
                cz = c[1];
            }
            Skin.clip(graphics, x0, y0, x1, y1);
            field(graphics, mx, my);
            Skin.unclip(graphics);
            ruler(graphics);
        }
        cards(graphics, mx, my);
        BoardScreen.sum(this, graphics, mx, my);
    }

    private void cards(GuiGraphics graphics, int mx, int my) {
        int x = side(), b = bottom(), shot = low() ? 20 : 28, deep = 87 + shot;
        Skin.hole(graphics, x, TOP, out, b);
        if (BoardScreen.view == null || BoardScreen.view.trains().isEmpty()) {
            note(graphics, x + 8, TOP + 8, out - x - 16, t(BoardScreen.view == null ? "map.wait" : "empty"), Skin.SOFT,
                    mx, my);
            return;
        }
        int y = cards.open(graphics, x, TOP, out, b), w = out - x - 16;
        for (Train train : BoardScreen.view.trains()) {
            boolean own = train.id().equals(BoardScreen.chosen);
            zone(x, y, out, y + deep, () -> {
                BoardScreen.chosen = train.id();
                if (zoom > 0) {
                    Chart.Body c = body(train.id());
                    if (c != null && c.cars().length > 1) {
                        cx = c.cars()[0] / 2.0;
                        cz = c.cars()[1] / 2.0;
                    }
                }
            });
            if (own) {
                graphics.fill(x, y, out, y + deep, 0x30F8F8EC);
                graphics.fill(x, y, x + 2, y + deep, Skin.INK);
            } else if (at(mx, my, x, y, out, y + deep)) graphics.fill(x, y, out, y + deep, OVER);
            graphics.fill(x, y + deep, out, y + deep + 1, PLUM);
            note(graphics, x + 8, y + 6, w, Component.literal(train.name()), Skin.INK, mx, my);
            Picture.draw(graphics, train.id(), x + 8, y + 17, w, shot, false);
            var l = font.getSplitter().splitLines(train.state(), w - 6, Style.EMPTY);
            for (int i = 0; i < Math.min(2, l.size()); i++) {
                note(graphics, x + 8, y + 22 + shot + 11 * i,
                        l.get(i).getString() + (i == 1 && l.size() > 2 ? "..." : ""), Skin.INK);
            }
            if (l.size() > 2 && at(mx, my, x + 8, y + 20 + shot, out, y + 44 + shot)) {
                tip = List.of(train.state());
            }
            fuel(graphics, x + 8, y + 47 + shot, Math.min(w, 130), train.tank());
            int half = (w - 2) / 2;
            plank(graphics, x + 8, y + 64 + shot, half, 17, t("open"), mx, my,
                    () -> Panel.enter(new TripScreen(this, train)));
            boolean on = follow && own;
            plank(graphics, x + 10 + half, y + 64 + shot, half, 17, t("map.follow." + on), mx, my, () -> {
                BoardScreen.chosen = train.id();
                follow = !on;
                if (follow) zoom = Math.max(zoom, 0.8);
            });
            y += deep + 1;
        }
        cards.close(graphics, y);
    }

    private static Chart.Body body(UUID id) {
        if (now != null) {
            for (Chart.Body b : now.all()) {
                if (b.id().equals(id)) return b;
            }
        }
        return null;
    }

    private void field(GuiGraphics graphics, int mx, int my) {
        List<double[]> lines = new ArrayList<>();
        for (int[] l : plan.lines()) lines.add(half(l));
        List<Chart.Body> all = now == null ? List.of() : now.all();
        Chart.Body hot = train(mx, my);
        Chart.Stop spot = hot != null ? null : stop(mx, my);
        boolean tiny = order != null && y1 - y0 < 120;
        rails.clear();
        double w = zoom > 1.5 ? 3 : 2;
        Pen pen = new Pen(graphics);
        for (double[] l : lines) path(pen, l, w + 2, EDGE);
        for (double[] l : lines) path(pen, l, w, RAIL);

        if (order != null && path != null && path.train().equals(who)) {
            for (int[] l : path.lines()) path(pen, half(l), w, LATER);
        }

        for (int pass = 0; pass < 2; pass++) {
            for (Chart.Body body : all) {
                boolean own = body.id().equals(BoardScreen.chosen) || body == hot;
                if (own == (pass == 1) && body.way().length > 2) {
                    path(pen, half(body.way()), own ? w + 1 : w, own ? ROAD : 0xFF7F8FB4);
                }
            }
        }
        if (issue != null) {
            for (int[] l : issue.lines()) {
                double[] r = screen(l);
                for (int i = 0; i + 3 < r.length; i += 2) mark(r[i], r[i + 1], r[i + 2], r[i + 3]);
            }
            for (int[] l : issue.lines()) {
                dash(pen, screen(l), w + 1, issue.idea() ? NEW : BoardScreen.WAIT);
            }
            for (int[] l : issue.marks()) box(pen, px(l[0] / 2.0), py(l[1] / 2.0), 3.5, NEW);
            if (issue.lines().isEmpty()) {
                box(pen, px(issue.x()), py(issue.z()), 5 + Math.abs(Util.getMillis() % 1000 - 500) / 150.0,
                        BoardScreen.WAIT);
            }
        }
        for (Chart.Stop s : plan.stops()) {
            if (s.kind() == 1) box(pen, px(s.x()), py(s.z()), tiny ? 1.5 : 2.5, Skin.SOFT);
        }
        for (Chart.Stop s : plan.stops()) {
            if (s.kind() != 1) {
                box(pen, px(s.x()), py(s.z()), (s == spot || s.name().equals(station) ? 5 : 4) - (tiny ? 1.5 : 0),
                        s.kind() == 2 ? Skin.WARN : Skin.INK);
            }
        }
        for (int pass = 0; pass < 2; pass++) {
            for (Chart.Body body : all) {
                if (body.kind() == 0 == (pass == 1) && body.kind() != 3) under(pen, body);
            }
        }
        for (Chart.Body body : all) {
            if (body.kind() == 3) {
                box(pen, px(body.cars()[0] / 2.0), py(body.cars()[1] / 2.0), body == hot ? 5
                        : 4, Util.getMillis() / 500 % 2 == 0 ? 0xFFE0432E : 0xFFFF8A66);
            }
        }
        pen.done();
        for (int pass = 0; pass < 2; pass++) {
            for (Chart.Body body : all) {
                if (body.kind() == 0 == (pass == 1)) wagons(graphics, body);
            }
        }
        pen = new Pen(graphics);
        for (Chart.Body body : all) {
            if (body.kind() == 0) head(pen, body);
        }
        var me = Demo.live == null ? minecraft.player : null;
        if (me != null) {
            arrow(pen, px(me.getX()), py(me.getZ()), Math.toRadians(me.getYRot() + 90), 6, 0xFF6FE07A);
        }
        pen.done();
        labels(graphics, all, hot, spot);
        points(graphics, mx, my, hot == null && spot == null);
        if (hot != null) {
            tip = about(hot);
        } else if (spot != null) {
            tip = about(spot);
        } else if (tip == null && me != null && Math.hypot(px(me.getX()) - mx, py(me.getZ()) - my) < 7) {
            tip = List.of(Component.translatable("kreiat_dispatch.map.you"));
        }
    }

    private void box(Pen pen, double x, double y, double r, int c) {
        if (x < x0 - 9 || x > x1 + 9 || y < y0 - 9 || y > y1 + 9) return;
        pen.line(x - 0.01, y, x + 0.01, y, 2 * r + 2, EDGE);
        pen.line(x - 0.01, y, x + 0.01, y, 2 * r, c);
    }

    private static void arrow(Pen pen, double x, double y, double dir, double r, int c) {
        for (double k : new double[] {r + 1.5, r}) {
            double ux = Math.cos(dir) * k, uy = Math.sin(dir) * k;
            pen.quad(x + ux, y + uy, x - ux * 0.7 - uy * 0.75, y - uy * 0.7 + ux * 0.75, x - ux * 0.35, y - uy * 0.35,
                    x - ux * 0.7 + uy * 0.75, y - uy * 0.7 - ux * 0.75, k > r ? EDGE : c);
        }
    }

    private static final double LITTLE = 0.45;

    private double size() {
        return Math.max(zoom, LITTLE);
    }

    private void under(Pen pen, Chart.Body body) {
        if (zoom < 0.3 && body.kind() != 2) path(pen, at(body), 8 * size() + 2, EDGE);
    }

    private void wagons(GuiGraphics graphics, Chart.Body body) {
        double[] c = at(body);

        boolean alien = body.kind() == 2;
        if (alien) {
            RenderSystem.enableBlend();
            graphics.setColor(0.72f, 0.72f, 0.75f, 0.55f);
        }
        for (int i = (c.length / 4 - 1) * 4; i >= 0; i -= 4) {
            car(graphics, c[i], c[i + 1], c[i + 2], c[i + 3], size(), tint(body));
        }
        if (alien) graphics.setColor(1, 1, 1, 1);
    }

    private static final int[] SX = {0, 1, 2, 2, 3, -2, -2, -1}, SY = {3, 2, 2, 1, 0, 1, 2, 2};

    private void car(GuiGraphics graphics, double ax, double az, double bx, double bz, double scale, int tint) {
        double x = px((ax + bx) / 2), y = py((az + bz) / 2), long1 = Math.hypot(ax - bx, az - bz) + 1;
        if (!inside(Math.clamp(x, x0, x1 - 1), Math.clamp(y, y0, y1 - 1)) || x < x0 - 30 * scale || x > x1 + 30 * scale
                || y < y0 - 30 * scale || y > y1 + 30 * scale) {
            return;
        }
        int dir = Math.floorMod((int) Math.floor(0.5 + Math.toDegrees(Math.atan2(bx - ax, bz - az)) / 22.5), 8);

        double least = dir % 4 == 0 ? 2 : dir % 2 == 0 ? 5 - 2 * Math.sqrt(2) : 5 - Math.sqrt(5), step = dir % 4 == 0
                ? 3 : dir % 2 == 0 ? 2 * Math.sqrt(2) : Math.sqrt(5);
        int n = Math.max(2, 2 + (int) Math.floor((long1 - least) / step + 0.5));
        var t = AllGuiTextures.TRAINMAP_SPRITES;
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        graphics.pose().scale((float) scale, (float) scale, 1);
        graphics.pose().translate(-7.5 - (n - 3) * SX[dir] / 2.0, -6.5 - (n - 3) * SY[dir] / 2.0, 0);
        for (int i = 0; i < n; i++) {
            int row = i == 0 ? 1 : i == n - 1 ? 2 : 3, at = i == 0 ? 0 : i == n - 1 ? i - 2 : i - 1;
            graphics.blit(t.location, at * SX[dir], at * SY[dir] - 3, dir * 16 + tint % 4 * 128,
                    row * 16 + tint / 4 * 64, 16, 16, t.getWidth(), t.getHeight());
        }
        graphics.pose().popPose();
    }

    private static int tint(Chart.Body body) {
        return body.kind() == 2 ? 0 : body.kind() == 1 ? 1 : switch(kind(body)) {
            case RUN ->
                3;
            case WAIT ->
                9;
            default ->
                12;
        };
    }

    private void head(Pen pen, Chart.Body body) {
        double[] c = at(body);
        if (c.length < 2) return;
        double dir = c.length > 3 ? Math.atan2(c[1] - c[3], c[0] - c[2]) : 0;

        int[] way = body.way();
        if (body.cars().length <= 4) {
            for (int k = 0; k + 1 < way.length; k += 2) {
                double dx = way[k] / 2.0 - c[0], dz = way[k + 1] / 2.0 - c[1];
                if (Math.hypot(dx, dz) < 12) continue;
                if (Math.cos(Math.atan2(dz, dx) - dir) < 0) dir += Math.PI;
                break;
            }
        }

        double fx = c[0], fz = c[1];
        if (c.length == 4 && Math.cos(dir) * (c[2] - fx) + Math.sin(dir) * (c[3] - fz) > 0) {
            fx = c[2];
            fz = c[3];
        }
        double off = 6 + 1.5 * size();
        arrow(pen, px(fx) + Math.cos(dir) * off, py(fz) + Math.sin(dir) * off, dir, 4, Skin.INK);
    }

    private static Kind kind(Chart.Body body) {
        if (body.speed() > 1) return Kind.RUN;
        Train t = BoardScreen.train(body.id());
        if (t != null) {
            for (Bar bar : BoardScreen.bars(t)) {
                if (bar.start() <= BoardScreen.view.time() && bar.end() >= BoardScreen.view.time()) {
                    return bar.kind() == Kind.RUN ? Kind.WAIT : bar.kind();
                }
            }
        }
        return Kind.STAND;
    }

    private void labels(GuiGraphics graphics, List<Chart.Body> all, Chart.Body hot, Chart.Stop spot) {
        taken.clear();
        if (order == null) taken.add(new int[] {x0, y0, keys, y0 + 23});
        bodies.clear();
        for (Chart.Body body : all) {
            if (body.kind() == 0) {
                double[] c = at(body);
                int r = (int) (4 * size()) + 1;
                for (int i = 0; i + 1 < c.length; i += 2) {
                    int x = (int) px(c[i]), y = (int) py(c[i + 1]);
                    bodies.add(new int[] {x - r, y - r, x + r, y + r});
                }
            }
        }
        if (issue != null) {
            for (int[] l : issue.marks()) {
                label(graphics, Component.translatable("kreiat_dispatch.need.switch").getString(), px(l[0] / 2.0),
                        py(l[1] / 2.0), 0xE02C5A2A, Skin.INK, false);
            }
        }
        for (int pass = 0; pass < 2; pass++) {
            for (Chart.Body body : all) {
                if (body.kind() == 0 && body.cars().length > 1) {
                    boolean own = body == hot || body.id().equals(BoardScreen.chosen);
                    if (own != (pass == 0) || order != null && !own) continue;
                    double[] c = at(body);
                    label(graphics, body.name(), px(c[0]), py(c[1]), own ? 0xF0F8F8EC : 0xE0EDD8BB, Skin.DARK, own);
                }
            }
        }
        Set<String> said = new HashSet<>();
        for (int pass = 0; pass < 2; pass++) {
            for (Chart.Stop stop : plan.stops()) {
                if (stop.kind() != 1) {
                    String n = turn(stop.name());
                    boolean own = stop == spot || stop.name().equals(station) || !n.isEmpty();

                    strict = order != null && !own;
                    if (own == (pass == 0) && said.add(stop.name())) {
                        label(graphics, n.isEmpty() ? stop.name()
                                : n + ". " + stop.name(), px(stop.x()), py(stop.z()), 0xD0301C1A, stop.kind() == 2
                                ? Skin.WARN : own || order == null ? Skin.INK : Skin.SOFT, own);
                    }
                }
            }
        }
        strict = false;
    }

    private boolean strict;

    private void label(GuiGraphics graphics, String s, double x, double y, int plate, int ink, boolean always) {
        if (!inside(x, y)) return;
        int w = font.width(s) + 5, h = 11, r = 8;
        int[][] can = {{(int) x + r, (int) y - h / 2}, {(int) x - r - w, (int) y - h / 2},
                {(int) x - w / 2, (int) y - r - h}, {(int) x - w / 2, (int) y + r}, {(int) x + r, (int) y - r - h},
                {(int) x + r, (int) y + r}, {(int) x - r - w, (int) y - r - h}, {(int) x - r - w, (int) y + r},
                {(int) x - w / 2, (int) y - r - h - 10}, {(int) x - w / 2, (int) y + r + 10},
                {(int) x + r, (int) y - r - h - 10}, {(int) x - r - w, (int) y - r - h - 10},
                {(int) x + r, (int) y + r + 10}, {(int) x - r - w, (int) y + r + 10}};

        int[] at = null;

        for (int pass = 0; pass < (strict ? 1 : 3) && at == null; pass++) {
            for (int[] c : can) {
                if ((pass > 0 || bare(c[0], c[1], c[0] + w, c[1] + h))
                        && (pass > 1 || clear(c[0], c[1], c[0] + w, c[1] + h))) {
                    if (c[0] >= x0 + 1 && c[0] + w < x1 && c[1] >= y0 + 1 && c[1] + h < y1
                            && free(c[0], c[1], c[0] + w, c[1] + h)) {
                        at = c;
                        break;
                    }
                }
            }
        }
        if (at == null) {
            if (!always) return;
            at = new int[] {Math.clamp((int) x + r, x0 + 1, Math.max(x0 + 1, x1 - w - 1)),
                    Math.clamp((int) y - h / 2, y0 + 1, y1 - h - 1)};
        }
        taken.add(new int[] {at[0], at[1], at[0] + w, at[1] + h});
        graphics.fill(at[0], at[1], at[0] + w, at[1] + h, plate);
        graphics.drawString(font, s, at[0] + 3, at[1] + 2, ink, false);
    }

    private boolean clear(int ax, int ay, int bx, int by) {
        for (int[] t : bodies) {
            if (ax < t[2] && bx > t[0] && ay < t[3] && by > t[1]) return false;
        }
        return true;
    }

    private boolean free(int ax, int ay, int bx, int by) {
        for (int[] t : taken) {
            if (ax < t[2] + 1 && bx > t[0] - 1 && ay < t[3] + 1 && by > t[1] - 1) return false;
        }
        return true;
    }

    private static List<Shelf> shelves() {
        return BoardScreen.view == null ? List.of() : BoardScreen.view.shelves();
    }

    private void points(GuiGraphics graphics, int mx, int my, boolean bare) {
        if (zoom < 0.35) return;
        for (Shelf shelf : shelves()) {
            if (shelf.at().isPresent()) {
                int x = (int) Math.round(px(shelf.at().get().getX() + 0.5)),
                        y = (int) Math.round(py(shelf.at().get().getZ() + 0.5));
                if (!inside(x, y)) continue;
                boolean over = bare && Math.abs(mx - x) <= 6 && Math.abs(my - y) <= 6;
                if (over) {
                    if (tip == null) tip = new ArrayList<>(List.of(Component.literal(shelf.place())));
                    tip.add(goods(shelf));
                }
                if (!over && !free(x - 6, y - 6, x + 6, y + 6)) continue;
                taken.add(new int[] {x - 6, y - 6, x + 6, y + 6});
                graphics.fill(x - 7, y - 7, x + 7, y + 7, 0xFF000000 | Pointer.color(shelf.kind()));
                graphics.fill(x - 6, y - 6, x + 6, y + 6, Skin.HOLE);
                graphics.pose().pushPose();
                graphics.pose().translate(x - 5, y - 5, 0);
                graphics.pose().scale(0.625f, 0.625f, 1);
                graphics.renderItem(shelf.icon(), 0, 0);
                graphics.pose().popPose();
            }
        }
    }

    private static Component goods(Shelf shelf) {
        long unit = shelf.good().startsWith("fluid:") ? 1000 : 1;
        Component text = Component.empty()
                .append(Component.translatable("kreiat_dispatch.map.kind."
                    + shelf.kind()).withStyle(x -> x.withColor(Pointer.color(shelf.kind()))))
                .append(" ")
                .append(shelf.name());
        return shelf.kind() == 0 ? Component.translatable("kreiat_dispatch.map.have", text, shelf.have() / unit)
                : Component.translatable("kreiat_dispatch.map.keep", text, shelf.have() / unit, shelf.target() / unit);
    }

    private List<Component> about(Chart.Body body) {
        List<Component> r = new ArrayList<>();
        if (body.kind() == 3) {
            return List.of(Component.translatable("kreiat_dispatch.map.litter", Component.translatable(body.name())),
                    Component.translatable("kreiat_dispatch.map.litter.fine"));
        }
        if (body.kind() > 0) {
            r.add(body.kind() == 2 ? body.name().startsWith("@")
                    ? Component.translatable("kreiat_dispatch.map.train", body.name().substring(1))
                    : Component.translatable("kreiat_dispatch.map.alien") : body.name().isEmpty()
                    ? Component.translatable("kreiat_dispatch.map.own")
                    : Component.translatable("kreiat_dispatch.map.wagons", body.name()));
            return r;
        }
        Train t = BoardScreen.train(body.id());
        r.add(Component.literal(body.name()));
        if (t == null) return r;
        r.addAll(about(font, t, body.speed()));
        return r;
    }

    static List<Component> about(Font font, Train train, int speed) {
        List<Component> r = new ArrayList<>();
        Consumer<Component> add = r::add;
        add.accept(Component.empty()
                .append(train.type())
                .append(train.parts().getString().isEmpty() ? "" : " (" + train.parts().getString() + ")"));
        r.add(train.state());
        if (speed > 1) {
            add.accept(Component.translatable("kreiat_dispatch.map.speed", Math.round(speed / 10.0)));
        }
        if (!train.stops().isEmpty()) {
            add.accept(Component.translatable("kreiat_dispatch.map.trip", TripScreen.text(train.stops())));
        }
        if (train.late() > 2400) {
            add.accept(Component.translatable("kreiat_dispatch.map.late", train.late() / 1200));
        }
        if (!train.fuel().getString().isEmpty()) {
            add.accept(Component.translatable("kreiat_dispatch.board.fuel", train.fuel()));
        }
        return r;
    }

    private List<Component> about(Chart.Stop stop) {
        List<Component> r = new ArrayList<>();
        r.add(Component.empty().append(Service.place(stop.name())).append(stop.kind() == 2
                ? Component.literal(" - ").append(Component.translatable("kreiat_dispatch.map.depot"))
                : Component.empty()));
        r.addAll(inside(stop.name()));
        return r;
    }

    static List<Component> inside(String name) {
        List<Component> r = new ArrayList<>();
        for (Shelf shelf : shelves()) {
            if (shelf.place().equals(name) && shelf.kind() != 3) r.add(goods(shelf));
        }
        if (BoardScreen.view == null) return r;
        long time = BoardScreen.view.time();
        for (Train train : BoardScreen.view.trains()) {
            List<Bar> all = BoardScreen.bars(train);
            for (int i = 0; i < all.size(); i++) {
                Bar bar = all.get(i);
                if (bar.end() < time) continue;
                if (bar.kind() != Kind.RUN && bar.start() <= time && bar.from().equals(name)) {
                    r.add(Component.translatable("kreiat_dispatch.map.here", train.name()));
                    break;
                }
                if (bar.kind() == Kind.RUN && bar.to().equals(name)) {
                    {
                        long m = Math.round((bar.end() - time) / 1200.0);
                        r.add(m < 1 ? Component.translatable("kreiat_dispatch.map.now", train.name())
                                : Component.translatable("kreiat_dispatch.map."
                                    + (i + 1 < all.size() && all.get(i + 1).kind() == Kind.RUN ? "pass" : "soon"),
                                        train.name(), m));
                    }
                    break;
                }
            }
        }
        return r;
    }

    private void ruler(GuiGraphics graphics) {
        long n = 1;
        for (long k = 1; k < 100000; k *= 10) {
            for (long q : new long[] {1, 2, 5}) {
                if (k * q * zoom <= 70) n = k * q;
            }
        }
        int w = (int) Math.round(n * zoom), x = x0 + 6, y = y1 - 6;
        graphics.fill(x, y - 1, x + w, y, Skin.INK);
        graphics.fill(x, y - 4, x + 1, y, Skin.INK);
        graphics.fill(x + w - 1, y - 4, x + w, y, Skin.INK);
        graphics.drawString(font, Component.translatable("kreiat_dispatch.map.blocks", n), x + w + 4, y - 7, Skin.SOFT,
                false);
    }
}
