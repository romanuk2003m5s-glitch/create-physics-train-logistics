package com.roma.kreiatdispatch.client;

import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import com.roma.kreiatdispatch.FlapEntity;
import com.roma.kreiatdispatch.Ink;
import com.roma.kreiatdispatch.KreiatDispatch;
import com.roma.kreiatdispatch.Service;
import com.simibubi.create.AllSoundEvents;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.phys.Vec3;

final class FlapScreen {
    private static final int BACK = -1, PLATE = 0x2B2B2D, WORD_W = 8, WORD_H = 16, DOT = 8;
    private static final Set<FlapScreen> ALL = new HashSet<>();
    private static int count;

    final int w, h, fine;
    final ResourceLocation id;
    private final RenderType look;
    private final DynamicTexture texture;
    private final int[] now, want;
    private byte[] step = new byte[0];
    private int cw = 1, ch = 1;
    private boolean plain, ready, dirty = true;
    private List<Ink> drawn;
    private String clock = "";
    private int fonts = -1;
    private long seen;
    private float speed, rest;
    private Vec3 at = Vec3.ZERO;

    private FlapScreen(int w, int h, int fine) {
        this.w = w;
        this.h = h;
        this.fine = fine;
        now = new int[w * h];
        want = new int[w * h];
        Arrays.fill(now, BACK);
        texture = new DynamicTexture(w, h, false);
        id = KreiatDispatch.id("flap/" + count++);
        Minecraft.getInstance().getTextureManager().register(id, texture);
        look = RenderType.entityCutoutNoCull(id);
        ALL.add(this);
    }

    static FlapScreen of(FlapEntity flapEntity) {
        int k = flapEntity.fine(), w = (flapEntity.wide() * 32 - 8) * k, h = (flapEntity.high() * 32 - 8) * k;
        FlapScreen flapScreen = flapEntity.screen instanceof FlapScreen o && o.w == w && o.h == h && o.fine == k
                && ALL.contains(o) ? o : new FlapScreen(w, h, k);
        flapEntity.screen = flapScreen;
        flapScreen.seen = System.nanoTime();
        flapScreen.speed = Math.abs(flapEntity.getSpeed());
        flapScreen.at = Vec3.atCenterOf(flapEntity.getBlockPos());
        if (flapScreen.speed > 0 || flapScreen.drawn == null) flapScreen.aim(flapEntity);
        return flapScreen;
    }

    static void tick() {
        for (Iterator<FlapScreen> it = ALL.iterator(); it.hasNext();) {
            FlapScreen flapScreen = it.next();
            if (System.nanoTime() - flapScreen.seen > 10_000_000_000L) {
                it.remove();
                Minecraft.getInstance().getTextureManager().release(flapScreen.id);
            } else {
                flapScreen.flip();
            }
        }
    }

    static void forget() {
        for (FlapScreen flapScreen : ALL) {
            Minecraft.getInstance().getTextureManager().release(flapScreen.id);
        }
        ALL.clear();
    }

    RenderType look() {
        if (dirty) upload();
        return look;
    }

    private void aim(FlapEntity flapEntity) {
        var level = flapEntity.getLevel();
        long day = Math.floorMod(level.getDayTime() + 6000, 24000);
        String t = String.format(Locale.ROOT, "%02d:%d0", day / 1000, day % 1000 * 6 / 1000);
        if (flapEntity.ink() == drawn && t.equals(clock) && fonts == Pixels.version) return;
        drawn = flapEntity.ink();
        clock = t;
        fonts = Pixels.version;
        FlapEntity.Mode m = flapEntity.mode();
        boolean words = m == FlapEntity.Mode.TIMES || m == FlapEntity.Mode.PLACE || m == FlapEntity.Mode.STOCK
                || m == FlapEntity.Mode.TRAINS;
        if (words != plain || step.length == 0) {
            plain = words;
            cw = words ? WORD_W : DOT;
            ch = words ? WORD_H : DOT;
            step = new byte[((w + cw - 1) / cw) * ((h + ch - 1) / ch)];
            dirty = true;
        }
        Arrays.fill(want, BACK);
        List<int[]> busy = new ArrayList<>();
        for (Ink k : drawn) {
            switch(k.kind()) {
                case Ink.LINE ->
                    line(k.x(), k.y(), k.a(), k.b(), k.color(), fine);
                case Ink.THICK ->
                    line(k.x(), k.y(), k.a(), k.b(), k.color(), 2 * fine);
                case Ink.BOX ->
                    {
                        box(k.x(), k.y(), k.a(), k.b(), k.color());
                    }
                default ->
                    {}
            }
        }
        for (Ink k : drawn) {
            if (k.kind() == Ink.TEXT || k.kind() == Ink.SMALL) {
                int big = k.kind() == Ink.TEXT ? fine : 1;
                String s = Pixels.fit(say(k), k.b() / big);
                int n = Pixels.width(s) * big, x = k.a() == 0 ? k.x() : k.a() == 2 ? k.x() - n : k.x() - n / 2;
                write(s, x, k.y(), k.color(), big, !words);
                busy.add(new int[] {x - 1, k.y(), x + n + 1, k.y() + 8 * big});
            }
        }
        for (Ink k : drawn) {
            if (k.kind() == Ink.NAME) name(k, busy);
        }
        ready = true;
    }

    private String say(Ink ink) {
        List<String> l = ink.words();
        if (l.isEmpty()) return "";
        if (l.get(0).equals(Ink.CLOCK)) return clock;
        return l.get(0).startsWith("kreiat_dispatch.") || I18n.exists(l.get(0))
                ? Component.translatable(l.get(0),
                    l.subList(1, l.size()).stream().map(Service::place).toArray()).getString()
                : Service.place(l.get(0)).getString();
    }

    private void name(Ink ink, List<int[]> busy) {
        String s = Pixels.fit(say(ink), w / 2);
        int n = Pixels.width(s), best = Integer.MAX_VALUE, bx = 0, by = 0;
        for (int r = 6; r <= 22; r += 4) {
            for (int[] d : new int[][] {{0, 1}, {0, -1}, {1, 0}, {-1, 0}, {1, 1}, {-1, 1}, {1, -1}, {-1, -1}}) {
                int x = ink.x() + (d[0] == 0 ? -n / 2 : d[0] > 0 ? r : -r - n),
                        y = ink.y() + (d[1] == 0 ? -4 : d[1] > 0 ? r : -r - 7);
                if (x < 3 || y < 3 || x + n + 3 > w || y + 11 > h) continue;
                boolean free = true;
                for (int[] b : busy) {
                    if (x < b[2] + 2 && x + n + 2 > b[0] && y < b[3] + 1 && y + 9 > b[1]) {
                        free = false;
                        break;
                    }
                }
                if (!free) continue;
                int bad = r;
                for (int j = y - 2; j < y + 10; j++) {
                    for (int i = x - 2; i < x + n + 2; i++) {
                        if (want[j * w + i] != BACK) bad += 20;
                    }
                }
                if (bad < best) {
                    best = bad;
                    bx = x;
                    by = y;
                }
            }
        }
        if (best == Integer.MAX_VALUE) return;
        busy.add(new int[] {bx - 1, by, bx + n + 1, by + 8});
        write(s, bx, by, ink.color(), 1, best >= 20);
    }

    private void dot(int x, int y, int c) {
        if (x >= 0 && y >= 0 && x < w && y < h) want[y * w + x] = c;
    }

    private void box(int x0, int y0, int x1, int y1, int c) {
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) dot(x, y, c);
        }
    }

    private void line(int x0, int y0, int x1, int y1, int c, int thick) {
        int n = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= n; i++) {
            int x = n == 0 ? x0 : Math.round(x0 + (x1 - x0) * (float) i / n), y = n == 0 ? y0
                    : Math.round(y0 + (y1 - y0) * (float) i / n);
            dot(x, y, c);
            for (int j = 1; j < thick; j++) {
                int o = j % 2 == 1 ? j / 2 + 1 : -j / 2;
                if (Math.abs(x1 - x0) >= Math.abs(y1 - y0)) {
                    dot(x, y + o, c);
                } else {
                    dot(x + o, y, c);
                }
            }
        }
    }

    private void write(String s, int x, int y, int c, int big, boolean plate) {
        if (plate) {
            int n = Pixels.width(s) * big;
            for (int j = y - 1; j < y + 8 * big + 1; j++) {
                for (int i = x - 1; i <= x + n; i++) {
                    if (i >= 0 && j >= 0 && i < w && j < h) want[j * w + i] = PLATE;
                }
            }
        }
        Pixels.write(s, 0, 0, (i, j) -> {
            for (int a = 0; a < big; a++) {
                for (int b = 0; b < big; b++) dot(x + i * big + a, y + j * big + b, c);
            }
        });
    }

    private void flip() {
        if (!ready || speed == 0) return;
        rest += Math.clamp(speed / 32, .25f, 3);
        int cols = (w + cw - 1) / cw, moved = 0;
        for (; rest >= 1; rest--) {
            for (int c = 0; c < step.length; c++) {
                int cx = c % cols * cw, cy = c / cols * ch;
                if (step[c] == 0) {
                    if (same(cx, cy)) continue;
                    step[c] = (byte) (2 + Math.floorMod(c * 31 + (int) (seen >> 20), plain ? 6 : 3));
                }
                moved++;
                dirty = true;
                if (--step[c] == 1) {
                    half(cx, cy, 0, ch / 2);
                } else if (step[c] == 0) {
                    half(cx, cy, 0, ch);
                } else {
                    blur(cx, cy, c + step[c]);
                }
            }
        }
        var p = Minecraft.getInstance().player;
        if (moved > 0 && p != null && Minecraft.getInstance().level.getGameTime() % 3 == 0) {
            float loud = Math.min(.12f, .02f + moved / 800f);
            AllSoundEvents.SCROLL_VALUE.playAt(p.level(), at, loud, 1.4f, false);
        }
    }

    private boolean same(int cx, int cy) {
        for (int y = cy; y < Math.min(h, cy + ch); y++) {
            for (int x = cx; x < Math.min(w, cx + cw); x++) {
                if (now[y * w + x] != want[y * w + x]) return false;
            }
        }
        return true;
    }

    private void half(int cx, int cy, int from, int to) {
        for (int y = cy + from; y < Math.min(h, cy + to); y++) {
            for (int x = cx; x < Math.min(w, cx + cw); x++) now[y * w + x] = want[y * w + x];
        }
    }

    private void blur(int cx, int cy, int salt) {
        int ox = Math.floorMod(salt * 7, Math.max(1, w / cw)) * cw;
        for (int y = cy; y < Math.min(h, cy + ch); y++) {
            for (int x = cx; x < Math.min(w, cx + cw); x++) {
                now[y * w + x] = plain && ox + x - cx < w ? want[y * w + ox + x - cx] : BACK;
            }
        }
    }

    private void upload() {
        dirty = false;
        NativeImage nativeImage = texture.getPixels();
        if (nativeImage == null) return;
        int cols = (w + cw - 1) / cw;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = now[y * w + x];
                if (v == BACK) v = Pixels.back(x, y);

                if (step[y / ch * cols + x / cw] > 0 && y % ch == (plain ? 4 : ch / 2)) {
                    v = (v >> 1) & 0x7F7F7F;
                }
                nativeImage.setPixelRGBA(x, y, 0xFF000000 | (v & 255) << 16 | v & 0xFF00 | v >> 16 & 255);
            }
        }
        texture.upload();
    }

    static final class Grid extends RenderType {

        private Grid() {
            super("", null, null, 0, false, false, null, null);
        }

        private static final ResourceLocation ID = KreiatDispatch.id("flap_grid");
        static final int TILE = 8, DOTS = 8;
        private static RenderType look;

        static RenderType look() {
            if (look != null) return look;
            Minecraft.getInstance().getTextureManager().register(ID, new Lines());
            return look = RenderType.create("kreiat_flap_grid", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS,
                    1536, false, true, CompositeState.builder()
                    .setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                    .setTextureState(new TextureStateShard(ID, true, true))
                    .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                    .setCullState(NO_CULL)
                    .setLightmapState(LIGHTMAP)
                    .setOverlayState(OVERLAY)
                    .setWriteMaskState(COLOR_WRITE)
                    .createCompositeState(false));
        }

        private static final class Lines extends AbstractTexture {

            @Override
            public void load(ResourceManager m) {
                int n = TILE * DOTS, most = Integer.numberOfTrailingZeros(n);
                double[] a = new double[n * n];
                for (int y = 0; y < n; y++) {
                    for (int x = 0; x < n; x++) {
                        int i = x % DOTS, j = y % DOTS;
                        a[y * n + x] = i == 0 || j == 0 ? 0.62 : (i == DOTS - 1 || j == DOTS - 1) ? 0.3
                                : (i == 1 || j == 1) && (i == DOTS - 2 || j == DOTS - 2 || i == j) ? 0.12 : 0;
                    }
                }
                TextureUtil.prepareImage(getId(), most, n, n);
                for (int l = 0; l <= most; l++, n /= 2) {
                    try (NativeImage nativeImage = new NativeImage(n, n, false)) {
                        for (int y = 0; y < n; y++) {
                            for (int x = 0; x < n; x++) {
                                nativeImage.setPixelRGBA(x, y, (int) Math.round(a[y * n + x] * 255) << 24 | 0x0A0808);
                            }
                        }
                        nativeImage.upload(l, 0, 0, 0, 0, n, n, true, true, false, false);
                    }
                    if (n == 1) break;
                    double[] b = new double[n * n / 4];
                    for (int y = 0; y < n; y++) {
                        for (int x = 0; x < n; x++) b[y / 2 * (n / 2) + x / 2] += a[y * n + x] / 4;
                    }
                    a = b;
                }
                bind();
                GlStateManager._texParameter(3553, 10242, 10497);
                GlStateManager._texParameter(3553, 10243, 10497);
            }
        }
    }

    static final class Pixels {

        interface Dot {

            void at(int x, int y);
        }

        private record Glyph(int w, int h, int up, long[] rows) {}

        static int version;
        private static Map<Integer, Glyph> glyphs;

        static void forget() {
            glyphs = null;
            version++;
        }

        static int back(int x, int y) {
            int n = (x * 73428767 ^ y * 912931) * 668265263 >>> 29, c = 0x2B2B2D + n % 5 * 0x010101;
            return y % 2 == 0 ? c : c - 0x020202;
        }

        private static Map<Integer, Glyph> load() {
            Map<Integer, Glyph> r = new HashMap<>();
            var rm = Minecraft.getInstance().getResourceManager();
            try (var in =
                    new InputStreamReader(rm.open(ResourceLocation.withDefaultNamespace("font/include/default.json")),
                        StandardCharsets.UTF_8)) {
                for (var e : JsonParser.parseReader(in).getAsJsonObject().getAsJsonArray("providers")) {
                    var o = e.getAsJsonObject();
                    if (!o.get("type").getAsString().endsWith("bitmap")) continue;
                    ResourceLocation id = ResourceLocation.parse(o.get("file").getAsString());
                    try (var is = rm.open(id.withPrefix("textures/"));
                        NativeImage nativeImage = NativeImage.read(is)) {
                        var rows = o.getAsJsonArray("chars");
                        int tall = o.has("height") ? o.get("height").getAsInt() : 8, up = o.get("ascent").getAsInt();
                        for (int j = 0; j < rows.size(); j++) {
                            int[] cs = rows.get(j).getAsString().codePoints().toArray();
                            int gw = nativeImage.getWidth() / cs.length, gh = nativeImage.getHeight() / rows.size();
                            for (int i = 0; i < cs.length; i++) {
                                if (cs[i] != 0 && !r.containsKey(cs[i])) {
                                    int n = Math.max(1, gw * tall / gh), wide = 0;
                                    long[] px = new long[tall];
                                    for (int y = 0; y < tall; y++) {
                                        for (int x = 0; x < n; x++) {
                                            if ((nativeImage.getPixelRGBA(i * gw + x * gw / n + gw / n / 2,
                                                    j * gh + y * gh / tall + gh / tall / 2) >>> 24) > 100) {
                                                px[y] |= 1L << x;
                                                wide = Math.max(wide, x + 1);
                                            }
                                        }
                                    }
                                    r.put(cs[i], new Glyph(wide, tall, up, px));
                                }
                            }
                        }
                    }
                }
            } catch (Exception error) {
                LogUtils.getLogger().warn("Could not read the font for the board", error);
            }
            r.put((int) ' ', new Glyph(3, 0, 7, new long[0]));
            return r;
        }

        private static Glyph glyph(int c) {
            if (glyphs == null) glyphs = load();
            Glyph g = glyphs.get(c);
            return g != null ? g : glyphs.getOrDefault((int) '?', new Glyph(3, 0, 7, new long[0]));
        }

        static int width(String s) {
            return Math.max(0, s.codePoints().map(c -> glyph(c).w + 1).sum() - 1);
        }

        static String fit(String s, int most) {
            if (width(s) <= most) return s;
            while (!s.isEmpty() && width(s + ".") > most) {
                s = s.substring(0, s.offsetByCodePoints(s.length(), -1));
            }
            return s.isEmpty() ? "" : s.strip() + ".";
        }

        static void write(String s, int x, int y, Dot dot) {
            for (int c : s.codePoints().toArray()) {
                Glyph g = glyph(c);
                for (int j = 0; j < g.h; j++) {
                    for (int i = 0; i < g.w; i++) {
                        if ((g.rows[j] >> i & 1) != 0) dot.at(x + i, y + 7 - g.up + j);
                    }
                }
                x += g.w + 1;
            }
        }
    }
}
