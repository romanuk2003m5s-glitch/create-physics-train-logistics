package com.roma.kreiatdispatch.client;

import com.mojang.logging.LogUtils;
import com.roma.kreiatdispatch.Build;
import com.roma.kreiatdispatch.Chart;
import com.roma.kreiatdispatch.Choice;
import com.roma.kreiatdispatch.Fleet;
import com.roma.kreiatdispatch.KreiatDispatch;
import com.roma.kreiatdispatch.Portrait;
import com.roma.kreiatdispatch.Way;
import com.roma.kreiatdispatch.Wire;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.createmod.catnip.gui.element.BoxElement;
import net.createmod.ponder.api.element.PonderOverlayElement;
import net.createmod.ponder.foundation.PonderScene;
import net.createmod.ponder.foundation.element.PonderElementBase;
import net.createmod.ponder.foundation.element.TextWindowElement;
import net.createmod.ponder.foundation.ui.PonderUI;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Real dispatcher windows inside a ponder scene: the same screens with a made-up railway, and the scene moves the
 * mouse.
 */
final class Demo extends PonderElementBase implements PonderOverlayElement {
    static Demo live;
    private static final List<Field> FIELDS = new ArrayList<>();

    static {
        for (Class<?> c : new Class<?>[] {BoardScreen.class, FleetScreen.class, MapScreen.class, NeedScreen.class,
                StockScreen.class, Crew.class, Panel.class}) {
            for (Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) && !Modifier.isFinal(field.getModifiers())
                        && !field.isSynthetic()) {
                    field.setAccessible(true);
                    FIELDS.add(field);
                }
            }
        }
    }

    private Object[] mine;

    private static Object zero(Class<?> c) {
        return c == boolean.class ? (Object) false : c == int.class ? (Object) 0 : c == long.class ? (Object) 0L
                : c == double.class ? (Object) 0.0 : c == String.class ? "" : null;
    }

    private void swap() {
        try {
            for (int i = 0; i < mine.length; i++) {
                Field field = FIELDS.get(i);
                Object o = field.get(null);
                field.set(null, mine[i]);
                mine[i] = o;
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    void with(Runnable runnable) {
        if (live == this || mine == null) {
            runnable.run();
            return;
        }
        Demo before = live;
        live = this;
        swap();

        try {
            runnable.run();
        } catch (RuntimeException e) {
            screen = null;
            LogUtils.getLogger().error("Menu in a ponder scene", e);
        } finally {
            swap();
            live = before;
        }
    }

    private static final int SLIDE = 8, MOVE = 14, PUSH = 5, TOP = 44, LOW = 84;

    private Panel screen;
    private Supplier<String> text;
    private boolean open;
    private int shown, was, step, down;
    private double fromX, fromY;
    private String to;
    private int wide, high;
    private double scale;

    void start() {
        mine = FIELDS.stream().map(f -> zero(f.getType())).toArray();
        screen = null;
        text = null;
        to = null;
        open = false;
        shown = was = down = 0;
        step = MOVE;
        size();
        fromX = wide * .5;
        fromY = high * .72;
        with(this::fill);
    }

    private void size() {
        var w = Minecraft.getInstance().getWindow();
        double k = w.getGuiScale();
        for (int p = (int) k + 1; p > 0; p--) {
            wide = (int) Math.min(540, (w.getGuiScaledWidth() - 48) * k / p);
            high = (int) Math.min(312, (w.getGuiScaledHeight() - TOP - LOW) * k / p);
            scale = p / k;
            if (wide >= 420 && high >= 270) return;
        }
    }

    void open(Screen s) {
        if (s instanceof Panel panel) {
            screen = panel;
            open = true;
            panel.lay(wide, high);
        }
    }

    void close() {
        open = false;
    }

    void say(Supplier<String> s) {
        text = s;
    }

    Screen screen() {
        return screen;
    }

    void go(String id) {
        double[] at = mouse(0);
        fromX = at[0];
        fromY = at[1];
        to = id;
        step = 0;
    }

    void push(String id, Consumer<Demo> act) {
        if (screen == null) return;
        double[] at = mouse(0);
        down = PUSH;
        fromX = at[0];
        fromY = at[1];
        to = null;
        if (act == null) {
            screen.press(id);
        } else {
            act.accept(this);
        }
    }

    private double[] mouse(float partial) {
        int[] r = to == null || screen == null ? null : screen.spot(to);
        if (r == null) return new double[] {fromX, fromY};
        double k = Math.min(1, (step + partial) / MOVE);
        k = k * k * (3 - 2 * k);
        return new double[] {fromX + (r[0] + (r[2] - r[0]) * .5 - fromX) * k,
                fromY + (r[1] + (r[3] - r[1]) * .55 - fromY) * k};
    }

    @Override
    public void tick(PonderScene scene) {
        was = shown;
        shown = Math.clamp(shown + (open ? 1 : -1), 0, SLIDE);
        if (step < MOVE) step++;
        if (down > 0) down--;
        if (screen instanceof Sheet sheet && shown > 0) with(sheet::think);
    }

    @Override
    public void render(PonderScene scene, PonderUI ponderUI, GuiGraphics graphics, float partial) {
        double up = (was + (shown - was) * (double) partial) / SLIDE;
        if (up <= 0 || screen == null) return;
        double k = Minecraft.getInstance().getWindow().getGuiScale(),
                gone = (1 - up) * (1 - up) * (graphics.guiHeight() - TOP);
        var last = graphics.pose().last();
        with(() -> {
            size();
            if (screen.width != wide || screen.height != high) screen.lay(wide, high);
            double x = Math.round((graphics.guiWidth() - wide * scale) / 2 * k) / k,
                    y = Math.round((TOP + gone) * k) / k;
            var p = graphics.pose();
            p.pushPose();
            p.translate(x, y, 400);
            p.scale((float) scale, (float) scale, 1);
            double[] at = mouse(partial);
            screen.render(graphics, (int) at[0], (int) at[1], partial);
            arrow(graphics, (int) at[0], (int) at[1], down > 0);
            p.popPose();
            if (text != null) caption(graphics, y + high * scale + 7);
            graphics.flush();
        });
        while (graphics.pose().last() != last) graphics.pose().popPose();
    }

    private void caption(GuiGraphics graphics, double y) {
        var font = Minecraft.getInstance().font;
        var l = font.split(Component.literal(text.get()), Math.min(360, graphics.guiWidth() - 60));
        int w = l.stream().mapToInt(font::width).max().orElse(0), h = l.size() * 9, x = (graphics.guiWidth() - w) / 2;
        BoxElement boxElement = new BoxElement()
                .withBackground(BoxElement.COLOR_BACKGROUND_FLAT)
                .gradientBorder(TextWindowElement.COLOR_WINDOW_BORDER);
        boxElement.at(x - 6, (int) y + 3, 400);
        boxElement.withBounds(w + 12, h + 2);
        boxElement.render(graphics);
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 500);
        for (int i = 0; i < l.size(); i++) {
            graphics.drawString(font, l.get(i), x, (int) y + 5 + 9 * i, 0xFFEEEEEE, false);
        }
        graphics.pose().popPose();
    }

    private static final String[] ARROW = {"#", "##", "#.#", "#..#", "#...#", "#....#", "#.....#", "#......#",
            "#.......#", "#.....####", "#..#..#", "#.# #..#", "##  #..#", "#    #..#", "     #..#", "      ##"};

    private static void arrow(GuiGraphics graphics, int x, int y, boolean down) {
        graphics.pose().pushPose();
        graphics.pose().translate(0, 0, 450);
        if (down) {
            graphics.renderOutline(x - 5, y - 5, 11, 11, 0xFFFFC857);
            graphics.renderOutline(x - 4, y - 4, 9, 9, 0x90FFC857);
        }
        for (int r = 0; r < ARROW.length; r++) {
            for (int c = 0; c < ARROW[r].length(); c++) {
                char q = ARROW[r].charAt(c);
                if (q != ' ') {
                    graphics.fill(x + c, y + r, x + c + 1, y + r + 1, q == '#' ? 0xFF000000 : down ? 0xFFFFE9A8
                            : 0xFFFFFFFF);
                }
            }
        }
        graphics.pose().popPose();
    }

    static final UUID TRAIN = id(1), SHUNTER = id(2), ORE = id(3), ORE2 = id(4), BOX = id(5), TANK = id(6);
    static final String IRON = "item:minecraft:raw_iron", COAL = "item:minecraft:coal";

    private static UUID id(int n) {
        return new UUID(0x6B72656961744CL, n);
    }

    private static String word(String key) {
        return Component.translatable("kreiat_dispatch.ponder.demo." + key).getString();
    }

    static String iron() {
        return name(IRON).getString();
    }

    static String mine() {
        return word("mine");
    }

    static String plant() {
        return word("place");
    }

    static String depot() {
        return word("depot");
    }

    static String store() {
        return word("store");
    }

    private static ItemStack icon(String good) {
        return new ItemStack(good.equals(IRON) ? Items.RAW_IRON : Items.COAL);
    }

    private static Component name(String good) {
        return icon(good).getHoverName();
    }

    private void fill() {
        pictures();
        String who = Minecraft.getInstance().getUser().getName();
        Component here = Component.translatable("kreiat_dispatch.fleet.at", depot()),
                there = Component.translatable("kreiat_dispatch.fleet.at", store());
        FleetScreen.all = new Fleet.Cars(List.of(car(TRAIN, Fleet.LOCO, word("train"), who, "auto", here,
                true), car(SHUNTER, Fleet.LOCO, word("shunter"), who, "auto", here, true), car(ORE, Fleet.BOX,
                word("ore") + " 1", who, "ore", here, false), car(ORE2, Fleet.BOX, word("ore") + " 2", who, "ore", here,
                false), car(BOX, Fleet.BOX, word("box"), who, "", there, false), car(TANK, Fleet.TANK, word("tank"),
                who, "", there, false)), Map.of(id(9), who), List.of(new Build.Group(ORE, word("ore"),
                List.of(ORE, ORE2), here, true), new Build.Group(BOX, word("box"), List.of(BOX, TANK), there,
                true)), List.of(new Build.Group(TRAIN, word("train"), List.of(TRAIN), here,
                true), new Build.Group(SHUNTER, word("shunter"), List.of(SHUNTER), here, true)));
        view(List.of());
        NeedScreen.all = List.of();
        MapScreen.accept(new Chart.Plan(List.of(LEFT, MAIN, RIGHT, DOWN, IN, YARD, OUT, IN2, YARD2,
                OUT2), List.of(new Chart.Stop(mine(), 0, -165, 45), new Chart.Stop(plant(), 0, 165, -45),
                new Chart.Stop(depot(), 2, 0, 24), new Chart.Stop(store(), 0, 165, 38))));
        MapScreen.accept(new Chart.Moves(List.of(new Chart.Body(TRAIN, 0, word("train"), 0,
                new int[] {-30, 48, -14, 48}, new int[0]), new Chart.Body(SHUNTER, 0, word("shunter"), 0,
                new int[] {-26, 86, -10, 86}, new int[0]))));
    }

    private static Fleet.Car car(UUID id, int role, String name, String who, String load, Component where,
            boolean loco) {
        return new Fleet.Car(id, role, role * 10L + id.getLeastSignificantBits(), name, Optional.of(id(9)), who, true,
                loco, true, !loco || !id.equals(SHUNTER), true, where, load,
                role == Fleet.TANK ? 1 : role == Fleet.BOX ? 2 : 0, false, (int) id.getLeastSignificantBits(), false,
                "");
    }

    private void view(List<Way.Halt> way) {
        String who = Minecraft.getInstance().getUser().getName();
        List<Wire.Load> loads = List.of(new Wire.Load(mine(), IRON, true, icon(IRON), name(IRON), 2480, 0),
                new Wire.Load(mine(), COAL, true, icon(COAL), name(COAL), 960, 0),
                new Wire.Load(plant(), IRON, false, icon(IRON), name(IRON), 320, 1700),
                new Wire.Load(store(), IRON, false, icon(IRON), name(IRON), 1500, 548),
                new Wire.Load(plant(), COAL, false, icon(COAL), name(COAL), 64, 960));
        List<Wire.Shelf> shelves = List.of(shelf(plant(), IRON, who, 320, 1024), shelf(store(), IRON, who, 1500, 1024),
                shelf(plant(), COAL, who, 64, 512));
        BoardScreen.view = new Wire.View(0,
                List.of(train(TRAIN, "train", who, way), train(SHUNTER, "shunter", who, List.of())),
                List.of(depot(), plant(), mine(), store()), shelves, loads, depot(), List.of(), Component.empty());
    }

    private static Wire.Shelf shelf(String place, String good, String who, long have, long target) {
        return new Wire.Shelf(place, good, who, true, 1, icon(good), name(good), have, 2048 - have, target, false,
                Component.empty(), Component.empty(), Optional.empty());
    }

    private static Wire.Train train(UUID id, String key, String who, List<Way.Halt> way) {
        Component state = way.isEmpty() ? Component.translatable("kreiat_dispatch.why.free") : Component.empty()
                .append(Component.translatable("kreiat_dispatch.why.going", way.get(0).place()))
                .append(Component.translatable("kreiat_dispatch.arrives",
                    Component.translatable("kreiat_dispatch.time.min", 2)));
        return new Wire.Train(id, word(key), Component.translatable("kreiat_dispatch.type.loco"), Component.empty(),
                who, true, state, Component.empty(), way.stream().map(Way.Halt::place).toList(), 0, 0, 0, 0, false,
                false, 0, List.of(), List.of(), Optional.empty(), false, way.isEmpty() ? 0 : 140,
                key.equals("train") ? 84 : 71, way);
    }

    void sent(boolean leave, String... places) {
        List<Way.Halt> l = new ArrayList<>();
        for (int i = 0; i < places.length; i++) {
            Component what = leave ? Component.translatable("kreiat_dispatch.halt.leave") : i == 0
                    ? Component.translatable("kreiat_dispatch.halt.load", name(IRON)) : i == 1
                    ? Component.translatable("kreiat_dispatch.halt.unload", name(IRON))
                    : Component.translatable("kreiat_dispatch.halt.stop");
            l.add(new Way.Halt(places[i], what, 2400L * (i + 1), false, 0, ItemStack.EMPTY));
        }
        view(l);
        BoardScreen.chosen = TRAIN;
        open(new BoardScreen());
    }

    void got(CustomPacketPayload p) {
        if (p instanceof Choice.Ask a) {
            Crew.accept(answer(a));
        } else if (p instanceof Wire.Order order && order.action().equals("path")) {
            MapScreen.accept(new Chart.Route(order.train(), road(order.stops())));
        } else if (p instanceof Fleet.Edit edit) {
            Fleet.Cars a = FleetScreen.all;
            FleetScreen.all = new Fleet.Cars(a.cars().stream().map(c -> edit.cars().contains(c.id())
                    ? change(c, edit.what(), edit.value()) : c).toList(), a.people(), a.groups(), a.trains());
        }
    }

    private static Fleet.Car change(Fleet.Car car, String what, String v) {
        return new Fleet.Car(car.id(), car.role(), car.look(), car.name(), car.owner(), car.ownerName(), car.mine(),
                car.hired(), car.can(), what.equals("use") ? v.equals("1") : car.use(), car.shift(), car.where(),
                what.equals("load") ? v : car.load(), car.mouth(), car.busy(), car.no(), car.common(),
                what.equals("base") ? v : car.base());
    }

    private static Choice.Answer answer(Choice.Ask ask) {
        if (ask.goods().isEmpty() && ask.cars().isEmpty() && ask.loco().isEmpty()) {
            return new Choice.Answer(ask.no(), Optional.empty(), List.of(), -1, List.of(), Component.empty(), false);
        }
        UUID loco = ask.loco().orElse(ask.move() ? SHUNTER : TRAIN);
        List<UUID> row = new ArrayList<>(List.of(loco));
        if (!ask.cars().isEmpty()) {
            row.addAll(ask.cars());
        } else if (!ask.goods().isEmpty()) row.addAll(List.of(ORE, ORE2));
        return new Choice.Answer(ask.no(), Optional.of(loco), row, 2 + 2 * ask.stops().size(), ask.stops(),
                Component.empty(), false);
    }

    private static final int[] LEFT = bend(-330, 90, -140, 0), MAIN = {-140, 0, 140, 0}, RIGHT = bend(140, 0, 330, -90),
            DOWN = bend(140, 0, 330, 76), IN = bend(-140, 0, -60, 48), YARD = {-60, 48, 60, 48},
            OUT = bend(60, 48, 140, 0), IN2 = bend(-60, 48, -30, 86), YARD2 = {-30, 86, 30, 86},
            OUT2 = bend(30, 86, 60, 48);

    private static int[] bend(int ax, int az, int bx, int bz) {
        int n = 16;
        int[] r = new int[2 * n + 2];
        for (int i = 0; i <= n; i++) {
            double k = i / (double) n;
            r[2 * i] = (int) Math.round(ax + (bx - ax) * k);
            r[2 * i + 1] = (int) Math.round(az + (bz - az) * k * k * (3 - 2 * k));
        }
        return r;
    }

    private static List<int[]> road(List<String> stops) {
        List<int[]> r = new ArrayList<>();
        String was = depot();
        for (String s : stops) {
            boolean a = was.equals(mine()), b = s.equals(mine());
            if (s.equals(was)) continue;
            for (String q : new String[] {was, s}) {
                r.addAll(q.equals(mine()) ? List.of(LEFT) : q.equals(plant()) ? List.of(RIGHT) : q.equals(store())
                        ? List.of(DOWN) : a || b ? List.of(IN, YARD) : List.of(YARD, OUT));
            }
            if (a != b && !was.equals(depot()) && !s.equals(depot())) r.add(MAIN);
            was = s;
        }
        return r;
    }

    private static void pictures() {
        UUID[][] rows = {{TRAIN}, {SHUNTER}, {ORE, ORE2, BOX}, {TANK}};
        if (Arrays.stream(rows).flatMap(Arrays::stream).allMatch(u -> Picture.has(u, true))) return;
        try (var in = Minecraft.getInstance().getResourceManager().open(KreiatDispatch.id("ponder/cars.nbt"))) {
            CompoundTag tag = NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
            List<BlockState> all = new ArrayList<>();
            for (Tag x : tag.getList("palette", Tag.TAG_COMPOUND)) {
                all.add(NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), (CompoundTag) x));
            }
            List<List<Portrait.Cell>> cells = new ArrayList<>();
            for (UUID[] r : rows) cells.add(new ArrayList<>());
            for (Tag x : tag.getList("blocks", Tag.TAG_COMPOUND)) {
                CompoundTag b = (CompoundTag) x;
                ListTag listTag = b.getList("pos", Tag.TAG_INT);
                cells.get(listTag.getInt(2) / 4)
                        .add(new Portrait.Cell(new BlockPos(listTag.getInt(0), listTag.getInt(1), listTag.getInt(2)),
                            all.get(b.getInt("state")), b.contains("nbt") ? b.getCompound("nbt") : null));
            }
            for (int i = 0; i < rows.length; i++) {
                for (UUID u : rows[i]) {
                    for (boolean one : new boolean[] {true, false}) {
                        Picture.accept(new Portrait.Look(u, one, 1, 0, 1, Direction.WEST, 1, i * 4 + 1.5f,
                                cells.get(i)));
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            LogUtils.getLogger().warn("Could not show trains in a ponder scene", e);
        }
    }
}
