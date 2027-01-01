package com.roma.kreiatdispatch.client;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import com.roma.kreiatdispatch.Fleet;
import com.roma.kreiatdispatch.Portrait;
import com.roma.kreiatdispatch.Portrait.*;
import java.util.*;
import net.createmod.catnip.levelWrappers.SchematicLevel;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.common.NeoForge;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

final class Picture {
    private static final int PX = 24, ASK = 10000, HURRY = 1500, MOST = 60, EARLY = 40;

    private static final class Shot {
        long stamp;
        Look[] got = {};
        RenderTarget shot;
        double wide, high;
        float u0, v0, u1 = 1, v1 = 1;
        boolean failed;
        long asked = -ASK, used;
    }

    private record Key(UUID id, boolean one) {}

    private static final Map<Key, Shot> ALL = new LinkedHashMap<>();

    static void start() {
        Portrait.looks = Picture::accept;
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Pre pre) -> develop());
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> forget());
    }

    static void fresh() {
        for (Shot shot : ALL.values()) shot.asked = -ASK;
    }

    static void forget() {
        for (Shot shot : ALL.values()) wipe(shot);
        ALL.clear();
    }

    private static void wipe(Shot s) {
        if (s.shot != null) {
            s.shot.destroyBuffers();
            s.shot = null;
        }
        s.failed = false;
    }

    static boolean has(UUID id, boolean one) {
        Shot s = ALL.get(new Key(id, one));
        return s != null && (s.shot != null || s.failed || s.got.length > 0);
    }

    static void accept(Look look) {
        Shot shot = ALL.computeIfAbsent(new Key(look.train(), look.one()), k -> new Shot());

        if (shot.stamp != look.stamp() || shot.got.length != look.cars()) {
            shot.got = new Look[look.cars()];
            shot.stamp = look.stamp();
        }
        shot.got[look.car()] = look;
    }

    static int draw(GuiGraphics graphics, UUID train, int x, int y, int w, int h, boolean right) {
        return draw(graphics, new Key(train, false), x, y, w, h, right, 0);
    }

    static int car(GuiGraphics graphics, UUID car, int x, int y, int w, int h, boolean right, double scale) {
        return draw(graphics, new Key(car, true), x, y, w, h, right, scale);
    }

    private static int draw(GuiGraphics graphics, Key train, int x, int y, int w, int h, boolean right, double scale) {
        Shot s = ALL.computeIfAbsent(train, k -> new Shot());
        long now = Util.getMillis();
        s.used = now;
        ask(train, s, now);
        if (s.shot == null) return shade(graphics, train.one, x, y, w, h, right);
        double k = Math.min(h / s.high, w / s.wide);
        if (scale > 0) k = Math.min(k, scale);
        float bx = (float) (right ? x + w : x + s.wide * k), ax = (float) (bx - s.wide * k),
                by = (float) (y + (h + s.high * k) / 2), ay = (float) (by - s.high * k);
        graphics.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.setShaderTexture(0, s.shot.getColorTextureId());
        Matrix4f matrix = graphics.pose().last().pose();
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,
                DefaultVertexFormat.POSITION_TEX);
        buffer.addVertex(matrix, ax, ay, 0).setUv(s.u0, s.v1);
        buffer.addVertex(matrix, ax, by, 0).setUv(s.u0, s.v0);
        buffer.addVertex(matrix, bx, by, 0).setUv(s.u1, s.v0);
        buffer.addVertex(matrix, bx, ay, 0).setUv(s.u1, s.v1);
        BufferUploader.drawWithShader(buffer.buildOrThrow());
        return (int) Math.ceil(s.wide * k);
    }

    private static void ask(Key key, Shot s, long now) {
        if (now - s.asked < (s.shot == null && !s.failed ? HURRY : ASK)) return;
        s.asked = now;
        Panel.send(new Want(key.id, key.one, s.shot == null ? 0 : s.stamp));
    }

    static void soon(List<Fleet.Car> cars) {
        if (Demo.live != null) return;
        long now = Util.getMillis();
        int n = 0;

        List<Fleet.Car> l = new ArrayList<>(cars);
        l.sort(Comparator.comparing(c -> c.role() != Fleet.LOCO));
        for (var c : l) {
            Key key = new Key(c.id(), true);
            if (ALL.containsKey(key)) continue;
            if (++n > EARLY || ALL.size() >= MOST) return;
            Shot shot = new Shot();
            shot.used = now;
            ALL.put(key, shot);
            ask(key, shot, now);
        }
    }

    private static int shade(GuiGraphics graphics, boolean one, int x, int y, int w, int h, boolean right) {
        int high = Math.min(h, 26), wide = Math.min(w, high * (one ? 3 : 5)), a = right ? x + w - wide
                : x, top = y + (h - high) / 2, c = 0x30F2DFC0;
        int floor = top + high * 3 / 4, wheel = Math.max(2, high / 6);
        graphics.fill(a + wide / 12, top + high / 5, a + wide - wide / 12, floor - 1, c);
        graphics.fill(a, floor, a + wide, floor + 1, c);
        for (int k : new int[] {1, 2, 7, 8}) {
            int q = a + wide * k / 10 + (k > 5 ? wide / 20 : 0);
            graphics.fill(q, floor + 2, q + wheel, floor + 2 + wheel, c);
        }
        return wide;
    }

    private static void develop() {
        if (ALL.isEmpty() || Minecraft.getInstance().level == null) return;
        long until = System.nanoTime() + 10_000_000;
        for (Shot shot : ALL.values()) {
            if (shot.failed || shot.got.length == 0 || Arrays.asList(shot.got).contains(null)) continue;
            Look[] l = shot.got;
            shot.got = new Look[l.length];
            wipe(shot);
            try {
                shoot(shot, l);
            } catch (RuntimeException | LinkageError e) {
                shot.failed = true;
                LogUtils.getLogger().warn("Could not draw a train", e);
            }
            if (System.nanoTime() > until) return;
        }

        if (ALL.size() > MOST) {
            ALL.entrySet().stream().min(Comparator.comparingLong(e -> e.getValue().used)).ifPresent(e -> {
                wipe(e.getValue());
                ALL.remove(e.getKey());
            });
        }
    }

    private static int along(BlockPos pos, Direction front) {
        return -pos.getX() * front.getStepX() - pos.getZ() * front.getStepZ();
    }

    private static void shoot(Shot shot, Look[] all) {
        Minecraft mc = Minecraft.getInstance();

        float y0 = 1e9f, y1 = -1e9f;
        double[] at = new double[all.length];
        double end = 0;
        for (int i = 0; i < all.length; i++) {
            Look look = all[i];
            int a = Integer.MAX_VALUE, b = Integer.MIN_VALUE, low = Integer.MAX_VALUE, top = Integer.MIN_VALUE;
            for (Cell cell : look.cells()) {
                int p = along(cell.at(), look.front());
                a = Math.min(a, p);
                b = Math.max(b, p);
                low = Math.min(low, cell.at().getY());
                top = Math.max(top, cell.at().getY());
            }
            if (a > b) {
                at[i] = end;
                continue;
            }

            if (look.front().getStepX() + look.front().getStepZ() > 0) {
                a--;
                b--;
            }
            at[i] = end - a;
            y0 = Math.min(y0, low - look.rail());
            y1 = Math.max(y1, top + 1 - look.rail());
            end += b - a + 1;
        }
        if (end <= 0) {
            shot.failed = true;
            return;
        }

        float x0 = -2, x1 = (float) end + 2;
        y0 -= 2;
        y1 += 3;
        shot.wide = x1 - x0;
        shot.high = y1 - y0;
        int px = (int) Math.max(4, Math.min(PX, 2000 / Math.max(shot.wide, shot.high)));
        RenderTarget target = new TextureTarget(Math.max(1, (int) Math.ceil(shot.wide * px)),
                Math.max(1, (int) Math.ceil(shot.high * px)), true, Minecraft.ON_OSX);
        target.setClearColor(0, 0, 0, 0);
        target.clear(Minecraft.ON_OSX);
        target.bindWrite(true);
        RenderSystem.backupProjectionMatrix();
        RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(x0, x1, y0, y1, -200, 200),
                VertexSorting.ORTHOGRAPHIC_Z);
        var mv = RenderSystem.getModelViewStack();
        mv.pushMatrix();
        mv.identity();
        RenderSystem.applyModelViewMatrix();
        FogRenderer.setupNoFog();
        RenderSystem.setShaderColor(1, 1, 1, 1);
        Lighting.setupLevel();
        try (ByteBufferBuilder memory = new ByteBufferBuilder(1 << 18)) {
            MultiBufferSource.BufferSource out = MultiBufferSource.immediate(memory);
            for (int i = 0; i < all.length; i++) {
                if (!all[i].cells().isEmpty()) {
                    Look look = all[i];
                    BlockPos base = look.cells().get(0).at();
                    int fx = look.front().getStepX(), fz = look.front().getStepZ();
                    PoseStack pose = new PoseStack();

                    double side = fx != 0 ? (base.getZ() - look.side()) * -fx : (base.getX() - look.side()) * fz;
                    pose.translate(at[i] + along(base, look.front()), base.getY() - look.rail(), side);
                    pose.mulPose(Axis.YP.rotation((float) Math.atan2(-fz, -fx)));
                    car(mc, look, base, pose, out);
                }
            }
        } finally {
            mv.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.restoreProjectionMatrix();

            RenderSystem.bindTexture(target.getColorTextureId());
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
            mc.getMainRenderTarget().bindWrite(true);
        }
        shot.shot = target;
        trim(shot, target);
    }

    private static void trim(Shot shot, RenderTarget target) {
        int w = target.width, h = target.height, x0 = w, x1 = -1, y0 = h, y1 = -1;
        try (var image = new NativeImage(w, h, false)) {
            RenderSystem.bindTexture(target.getColorTextureId());
            image.downloadTexture(0, false);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    if ((image.getPixelRGBA(x, y) >>> 24) > 40) {
                        x0 = Math.min(x0, x);
                        x1 = Math.max(x1, x);
                        y0 = Math.min(y0, y);
                        y1 = Math.max(y1, y);
                    }
                }
            }
        }
        if (x1 < 0) {
            shot.u0 = shot.v0 = 0;
            shot.u1 = shot.v1 = 1;
            return;
        }
        x0 = Math.max(0, x0 - 2);
        y0 = Math.max(0, y0 - 2);
        x1 = Math.min(w, x1 + 3);
        y1 = Math.min(h, y1 + 3);
        shot.wide *= (x1 - x0) / (double) w;
        shot.high *= (y1 - y0) / (double) h;
        shot.u0 = x0 / (float) w;
        shot.u1 = x1 / (float) w;
        shot.v0 = y0 / (float) h;
        shot.v1 = y1 / (float) h;
    }

    /**
     * Blocks of other mods may fail outside a real world. Such a block is left out, the rest of the wagon is drawn.
     */
    private static void car(Minecraft mc, Look look, BlockPos base, PoseStack ps, MultiBufferSource.BufferSource out) {
        SchematicLevel level = new SchematicLevel(mc.level);
        for (Cell cell : look.cells()) level.setBlock(cell.at(), cell.state(), 0);
        List<BlockEntity> live = new ArrayList<>();
        for (Cell cell : look.cells()) {
            if (cell.state().hasBlockEntity()) {
                try {
                    BlockEntity be = level.getBlockEntity(cell.at());
                    if (be == null) continue;
                    if (cell.tag() != null) be.handleUpdateTag(cell.tag(), mc.level.registryAccess());
                    live.add(be);
                } catch (RuntimeException | LinkageError e) {}
            }
        }
        RandomSource random = RandomSource.create();
        var blocks = mc.getBlockRenderer();
        for (Cell cell : look.cells()) {
            if (cell.state().getRenderShape() == RenderShape.MODEL) {
                var model = blocks.getBlockModel(cell.state());
                BlockEntity be = cell.state().hasBlockEntity() ? level.getBlockEntity(cell.at()) : null;
                ps.pushPose();
                ps.translate(cell.at().getX() - base.getX(), cell.at().getY() - base.getY(),
                        cell.at().getZ() - base.getZ());
                try {
                    ModelData data = model.getModelData(level, cell.at(), cell.state(),
                            be == null ? ModelData.EMPTY : be.getModelData());
                    long seed = cell.state().getSeed(cell.at());
                    random.setSeed(seed);
                    for (RenderType type : model.getRenderTypes(cell.state(), random, data)) {
                        blocks.getModelRenderer().tesselateBlock(level, model, cell.state(), cell.at(), ps,
                                out.getBuffer(type), true, random, seed, OverlayTexture.NO_OVERLAY, data, type);
                    }
                } catch (RuntimeException | LinkageError z) {}
                ps.popPose();
            }
        }
        out.endBatch();

        for (BlockEntity be : live) {
            var r = mc.getBlockEntityRenderDispatcher().getRenderer(be);
            if (r == null) continue;
            BlockPos pos = be.getBlockPos();
            PoseStack own = new PoseStack();
            own.last().pose().set(ps.last().pose());
            own.last().normal().set(ps.last().normal());
            own.translate(pos.getX() - base.getX(), pos.getY() - base.getY(), pos.getZ() - base.getZ());
            try {
                r.render(be, 0, own, out, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
            } catch (RuntimeException | LinkageError x) {}
        }
        out.endBatch();
    }

    private Picture() {}
}
