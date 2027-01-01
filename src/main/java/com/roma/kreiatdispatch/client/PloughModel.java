package com.roma.kreiatdispatch.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.roma.kreiatdispatch.Plough;
import com.roma.kreiatdispatch.Plough.Form;
import com.roma.kreiatdispatch.PloughEntity;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import net.neoforged.neoforge.client.model.pipeline.QuadBakingVertexConsumer;

final class PloughModel extends BakedModelWrapper<BakedModel> {

    private record Look(Form form, float lift, BlockState skin, BlockState trim, ModelData skinData, ModelData trimData,
            ModelData[] front, ModelData alone) {}

    private static final ModelProperty<Look> LOOK = new ModelProperty<>();

    private List<BakedQuad> item;

    PloughModel(BakedModel plain) {
        super(plain);
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter l, BlockPos pos, BlockState state, ModelData data) {
        PloughEntity plough = l.getBlockEntity(pos) instanceof PloughEntity x ? x : null;
        BlockState a = plough == null ? PloughEntity.BARE : plough.look(0), b = plough == null ? PloughEntity.BARE
                : plough.look(1);
        Form f = Plough.form(l, pos, state);
        ModelData[] front = new ModelData[stripes(f)];
        for (int i = 0; i < front.length; i++) {
            front[i] = model(a).getModelData(new Wall(l, pos, f, a, i, front.length), pos, a, ModelData.EMPTY);
        }
        return data.derive().with(LOOK, new Look(f, plough == null ? Plough.UP : plough.lift(), a, b,
                model(a).getModelData(l, pos, a, ModelData.EMPTY), model(b).getModelData(l, pos, b, ModelData.EMPTY),
                front, model(a).getModelData(new Wall(l, pos, null, a, 0, 1), pos, a, ModelData.EMPTY))).build();
    }

    private static int stripes(Form form) {
        return Math.max(1, (int) Math.round(form.arc().length() / 16));
    }

    private record Wall(BlockAndTintGetter world, BlockPos at, Form form, BlockState skin, int stripe,
            int all) implements BlockAndTintGetter {

        @Override
        public BlockState getBlockState(BlockPos pos) {
            BlockState air = Blocks.AIR.defaultBlockState();
            if (pos.equals(at)) return skin;
            if (form == null) return air;
            Direction f = form.facing(), w = f.getClockWise();
            int x = pos.getX() - at.getX(), y = pos.getY() - at.getY(), z = pos.getZ() - at.getZ(),
                    side = x * w.getStepX() + z * w.getStepZ();
            if (x * f.getStepX() + z * f.getStepZ() != 0 || stripe + y < 0 || stripe + y >= all || Math.abs(side) > 1) {
                return air;
            }
            if (side == 0) return skin;
            if (side < 0 ? form.left() : form.right()) return air;
            return world.getBlockEntity(at.relative(w, side)) instanceof PloughEntity plough ? plough.look(0) : air;
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return Fluids.EMPTY.defaultFluidState();
        }

        @Override
        public float getShade(Direction side, boolean shade) {
            return world.getShade(side, shade);
        }

        @Override
        public LevelLightEngine getLightEngine() {
            return world.getLightEngine();
        }

        @Override
        public int getBlockTint(BlockPos pos, ColorResolver colorResolver) {
            return world.getBlockTint(pos, colorResolver);
        }

        @Override
        public int getHeight() {
            return world.getHeight();
        }

        @Override
        public int getMinBuildHeight() {
            return world.getMinBuildHeight();
        }
    }

    static BakedModel model(BlockState state) {
        return Minecraft.getInstance().getBlockRenderer().getBlockModel(state);
    }

    @Override
    public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource randomSource, ModelData modelData) {
        return ChunkRenderTypeSet.of(RenderType.cutoutMipped());
    }

    @Override
    public List<RenderType> getRenderTypes(ItemStack stack, boolean fabulous) {
        return List.of(Sheets.cutoutBlockSheet());
    }

    @Override
    public List<BakedModel> getRenderPasses(ItemStack stack, boolean fabulous) {
        return List.of(this);
    }

    @Override
    public BakedModel applyTransform(ItemDisplayContext c, PoseStack pose, boolean left) {
        originalModel.applyTransform(c, pose, left);
        return this;
    }

    @Override
    public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource randomSource) {
        return getQuads(state, side, randomSource, ModelData.EMPTY, null);
    }

    @Override
    public TextureAtlasSprite getParticleIcon(ModelData modelData) {
        Look look = modelData.get(LOOK);
        return look == null ? super.getParticleIcon(modelData) : model(look.skin).getParticleIcon(look.skinData);
    }

    @Override
    public List<BakedQuad> getQuads(BlockState state, Direction side, RandomSource randomSource, ModelData data,
            RenderType type) {
        if (side != null) return List.of();
        Look look = data.get(LOOK);
        if (look != null) return new Build(look, randomSource).all(false);
        if (state == null) {
            if (item == null) item = icon(randomSource);
            return item;
        }
        {
            Direction f = state == null ? Direction.NORTH : state.getValue(Plough.HORIZONTAL_FACING);
            var a = Plough.ALONE;
            var q =
                    new Build(new Look(new Form(f, a.arc(), 0, 0, true, true, true, false, false, true, true,
                        a.jacks()),
                    Plough.UP, PloughEntity.BARE, PloughEntity.BARE, ModelData.EMPTY, ModelData.EMPTY,
                    new ModelData[] {ModelData.EMPTY}, ModelData.EMPTY), randomSource).all(true);
            return q;
        }
    }

    private static List<BakedQuad> icon(RandomSource randomSource) {
        BlockState bare = PloughEntity.BARE;
        List<BakedQuad> out = new ArrayList<>();
        for (int x = 0; x < 2; x++) {
            for (int[] at : new int[][] {{0, 0}, {0, 1}, {1, 1}}) {
                int high = at[0], deep = at[1];
                Form form = new Form(Direction.NORTH, Plough.SCOOP, deep, high, x == 0, x == 1, deep == 1,
                        high == 0 && deep == 1, high == 1, false, false, 0);
                ModelData[] front = new ModelData[stripes(form)];
                Arrays.fill(front, ModelData.EMPTY);
                Build build = new Build(new Look(form, Plough.UP, bare, bare, ModelData.EMPTY, ModelData.EMPTY, front,
                        ModelData.EMPTY), randomSource);
                build.size = .5;
                build.move = new double[] {x, high, deep};
                out.addAll(build.all(false));
            }
        }
        return out;
    }

    private static final class Build {
        private static final int SKIN = 0, TRIM = 1, PORT = 2, IRON = 3, AXIS = 4, ROD = 5, POLE = 6, ALONE = 7,
                FRONT = 8;
        private static final String[] FIXED = {null, null, "create:block/mechanical_drill_top",
                "create:block/industrial_iron_block", "create:block/axis_top", "create:block/mechanical_press_pole",
                "create:block/axis"};

        private record V(double x, double y, double z, double s, double t) {}
        private record Map(TextureAtlasSprite sprite, double u, double v, double us, double vs, double ut, double vt) {}

        private final Look look;
        private final Form form;
        private final Plough.Arc arc;
        private final RandomSource random;
        private final int turns;
        private final Map[][] maps;
        private final List<BakedQuad> out = new ArrayList<>();
        private double shift;
        private double size = 1;
        private double[] move = new double[3];

        Build(Look k, RandomSource randomSource) {
            look = k;
            form = k.form;
            arc = form.arc();
            random = randomSource;
            turns = Math.floorMod(form.facing().get2DDataValue() - Direction.NORTH.get2DDataValue(), 4);
            maps = new Map[FRONT + k.front.length][6];
        }

        List<BakedQuad> all(boolean still) {
            double lo = form.lo(), hi = form.hi(), end = form.end();
            shift = look.lift;
            front();
            if (form.left()) side(false);
            if (form.right()) side(true);
            double top = clamp(form.at(hi)), low = clamp(form.at(lo));
            if (form.roof() && top < end - .05) {
                for (double[] q : cut(end - top)) {
                    quad(SKIN, Direction.UP, new V(0, hi, top + q[0], 0, q[2]), new V(0, hi, top + q[1], 0, q[3]),
                            new V(16, hi, top + q[1], 16, q[3]), new V(16, hi, top + q[0], 16, q[2]));
                }
            }
            if (form.floor() && low < end - .05) {
                for (double[] q : cut(end - low)) {
                    quad(SKIN, Direction.DOWN, new V(0, lo, end - q[0], 0, q[2]), new V(0, lo, end - q[1], 0, q[3]),
                            new V(16, lo, end - q[1], 16, q[3]), new V(16, lo, end - q[0], 16, q[2]));
                }
            }

            double foot = form.foot() - shift;
            if (form.back() && !form.below() && lo < foot) {
                quad(SKIN, Direction.SOUTH, new V(0, foot, end, 0, 16 - foot + lo), new V(0, lo, end, 0, 16),
                        new V(16, lo, end, 16, 16), new V(16, foot, end, 16, 16 - foot + lo));
            }
            if (form.lip()) {
                double dz = arc.z[2] - arc.z[0], dy = arc.y[2] - arc.y[0], n = Math.hypot(dz, dy);
                dz /= n;
                dy /= n;
                double z = arc.z[0], y = arc.y[0];

                prism(new double[][] {{z - .8 * dz - .45 * dy, y - .8 * dy + .45 * dz},
                        {z + dz - .45 * dy, y + dy + .45 * dz}, {z + dz + .7 * dy, y + dy - .7 * dz},
                        {z - .8 * dz + .7 * dy, y - .8 * dy - .7 * dz}});
            }
            if (form.rim()) {
                double z = form.at(Plough.TOP);
                prism(new double[][] {{z - .9, Plough.TOP - 1.4}, {z - .9, Plough.TOP + .1}, {z + 2.1, Plough.TOP + .1},
                        {z + 2.1, Plough.TOP - 1.4}});
            }
            if (form.drill()) port();
            shift = 0;
            if (form.back()) back(still);
            return out;
        }

        private double clamp(double z) {
            return Math.clamp(z, 0, form.end());
        }

        private static double[][] cut(double n) {
            return n >= 16 ? new double[][] {{0, n, 0, 16}}
                    : new double[][] {{0, n / 2, 0, n / 2}, {n / 2, n, 16 - n / 2, 16}};
        }

        private static double fold(double at, double n, boolean first) {
            return n >= 16 ? at * 16 / n : first ? at : 16 - n + at;
        }

        private void front() {
            int n = look.front.length;
            double part = arc.length() / n, z0 = 16 * form.deep(), y0 = 16 * form.high(), low = y0 + form.lo(),
                    top = y0 + form.hi(), end = z0 + form.end();
            for (int i = 1; i < arc.y.length; i++) {
                double[] a = {arc.y[i - 1], arc.z[i - 1], arc.s[i - 1]}, b = {arc.y[i], arc.z[i], arc.s[i]};
                TreeSet<Double> ks = new TreeSet<>(List.of(0.0, 1.0));
                for (double y : new double[] {low, top}) slice(ks, a[0], b[0], y);
                for (double z : new double[] {z0, end}) slice(ks, a[1], b[1], z);
                for (int k = 0; k < 2 * n; k++) slice(ks, a[2], b[2], k * part / 2);
                Double from = null;
                for (double k1 : ks) {
                    if (from != null) {
                        double k0 = from, m = (k0 + k1) / 2, y = mix(a[0], b[0], m), z = mix(a[1], b[1], m),
                                s = mix(a[2], b[2], m);
                        if (y > low && y < top && z > z0 && z < end) {
                            int p = Math.clamp((int) (s / part), 0, n - 1);
                            boolean first = (p + 1) * part - s < part / 2;
                            double ya = mix(a[0], b[0], k0) - y0, yb = mix(a[0], b[0], k1) - y0,
                                    za = mix(a[1], b[1], k0) - z0, zb = mix(a[1], b[1], k1) - z0;
                            double ta = fold((p + 1) * part - mix(a[2], b[2], k0), part, first),
                                    tb = fold((p + 1) * part - mix(a[2], b[2], k1), part, first);
                            quad(FRONT + p, Direction.NORTH, new V(16, yb, zb, 0, tb), new V(16, ya, za, 0, ta),
                                    new V(0, ya, za, 16, ta), new V(0, yb, zb, 16, tb));
                        }
                    }
                    from = k1;
                }
            }
        }

        private static double mix(double a, double b, double k) {
            return a + (b - a) * k;
        }

        private static void slice(TreeSet<Double> to, double a, double b, double at) {
            if (Math.abs(b - a) > 1e-9) {
                double k = (at - a) / (b - a);
                if (k > 1e-4 && k < 1 - 1e-4) to.add(k);
            }
        }

        private void side(boolean right) {
            double lo = form.lo(), hi = form.hi(), z0 = 16 * form.deep(), y0 = 16 * form.high(), n = hi - lo,
                    end = z0 + form.end();
            TreeSet<Double> ys = new TreeSet<>(List.of(lo, hi, (lo + hi) / 2));
            for (int i = 1; i < arc.y.length; i++) {
                double a = arc.y[i - 1], b = arc.y[i];
                TreeSet<Double> ks = new TreeSet<>(List.of(0.0, 1.0));
                for (double z : new double[] {z0, end}) {
                    slice(ks, arc.z[i - 1], arc.z[i], z);
                    slice(ks, arc.z[i - 1] + arc.w[i - 1], arc.z[i] + arc.w[i], z);
                }
                for (double k : ks) {
                    double y = mix(a, b, k) - y0;
                    if (y > lo + .01 && y < hi - .01) ys.add(y);
                }
            }
            Double from = null;
            for (double b : ys) {
                if (from != null && b - from > .005) {
                    double a = from;
                    boolean first = (a + b) / 2 > (lo + hi) / 2;
                    double ta = fold(hi - a, n, first), tb = fold(hi - b, n, first), za = form.at(a), zb = form.at(b),
                            wa = arc.edge(a + y0), wb = arc.edge(b + y0);
                    double ea = clamp(za), eb = clamp(zb), ia = clamp(za + wa), ib = clamp(zb + wb);
                    face(ALONE, right, a, b, ta, tb, ea, eb, ia, ib, 2 * (ea - za) / wa, 2 * (eb - zb) / wb,
                            2 * (ia - za) / wa, 2 * (ib - zb) / wb);
                    face(SKIN, right, a, b, ta, tb, ia, ib, form.end(), form.end(), ia, ib, form.end(), form.end());
                }
                from = b;
            }
        }

        private void face(int slot, boolean right, double y0, double y1, double t0, double t1, double a0, double a1,
                double b0, double b1, double sa0, double sa1, double sb0, double sb1) {
            if (b0 - a0 < 1e-3 && b1 - a1 < 1e-3) return;
            if (!right) {
                quad(slot, Direction.WEST, new V(0, y1, a1, sa1, t1), new V(0, y0, a0, sa0, t0),
                        new V(0, y0, b0, sb0, t0), new V(0, y1, b1, sb1, t1));
            } else {
                quad(slot, Direction.EAST, new V(16, y1, b1, 16 - sb1, t1), new V(16, y0, b0, 16 - sb0, t0),
                        new V(16, y0, a0, 16 - sa0, t0), new V(16, y1, a1, 16 - sa1, t1));
            }
        }

        private void back(boolean still) {
            double z = Plough.WALL, top = form.beam() ? Plough.BEAM : 16, low = form.foot();
            if (!form.shaft()) {
                wall(0, low, 16, top, SKIN);
            } else {
                wall(0, low, 4, top, SKIN);
                wall(12, low, 16, top, SKIN);
                wall(4, 12, 12, top, SKIN);
                wall(4, 4, 6, 12, PORT);
                wall(10, 4, 12, 12, PORT);
                wall(6, 4, 10, 6, PORT);
                wall(6, 10, 10, 12, PORT);
                if (still) wall(6, 6, 10, 10, AXIS);
            }
            if (form.left()) face(SKIN, false, low, top, 16 - low, 16 - top, z, z, 16, 16, z, z, 16, 16);
            if (form.right()) face(SKIN, true, low, top, 16 - low, 16 - top, z, z, 16, 16, z, z, 16, 16);
            if (!form.below()) {
                quad(SKIN, Direction.DOWN, new V(0, low, 16, 0, 0), new V(0, low, z, 0, 16 - z),
                        new V(16, low, z, 16, 16 - z), new V(16, low, 16, 16, 0));
            }
            if (!form.beam()) return;
            double roof = Plough.TOP + look.lift, a = Plough.SHELF, y = Plough.BEAM;
            if (roof < y) {
                quad(SKIN, Direction.NORTH, new V(16, y, z, 0, 16 - y), new V(16, roof, z, 0, 16 - roof),
                        new V(0, roof, z, 16, 16 - roof), new V(0, y, z, 16, 16 - y));
            }

            quad(TRIM, Direction.NORTH, new V(16, 16, a, 0, 0), new V(16, y, a, 0, 2), new V(0, y, a, 16, 2),
                    new V(0, 16, a, 16, 0));
            for (double[] q : cut(16 - a)) {
                quad(TRIM, Direction.UP, new V(0, 16, a + q[0], 0, q[2]), new V(0, 16, a + q[1], 0, q[3]),
                        new V(16, 16, a + q[1], 16, q[3]), new V(16, 16, a + q[0], 16, q[2]));
            }
            for (double[] q : cut(16 - a)) {
                quad(TRIM, Direction.DOWN, new V(0, y, 16 - q[0], 0, q[2]), new V(0, y, 16 - q[1], 0, q[3]),
                        new V(16, y, 16 - q[1], 16, q[3]), new V(16, y, 16 - q[0], 16, q[2]));
            }
            quad(TRIM, Direction.SOUTH, new V(0, 16, 16, 0, 0), new V(0, y, 16, 0, 2), new V(16, y, 16, 16, 2),
                    new V(16, 16, 16, 16, 0));
            for (double[] q : cut(16 - a)) {
                if (form.left()) {
                    quad(TRIM, Direction.WEST, new V(0, 16, a + q[0], q[2], 0), new V(0, y, a + q[0], q[2], 2),
                            new V(0, y, a + q[1], q[3], 2), new V(0, 16, a + q[1], q[3], 0));
                }
                if (form.right()) {
                    quad(TRIM, Direction.EAST, new V(16, 16, 16 - q[0], q[2], 0), new V(16, y, 16 - q[0], q[2], 2),
                            new V(16, y, 16 - q[1], q[3], 2), new V(16, 16, 16 - q[1], q[3], 0));
                }
            }
            double[] at = form.jacks() == 2 ? new double[] {3.8, 12.2} : form.jacks() == 1 ? new double[] {8}
                    : new double[0];
            for (double x : at) jack(x, 12, roof);
        }

        private void jack(double x, double z, double roof) {
            double y = Plough.BEAM, n = y - roof;
            box(IRON, x - 2.6, 13.4, 8.9, x + 2.6, 15.6, 9.6, 3, 3);
            if (n < .3) return;
            double foot = Math.min(.9, n / 3), k = (n - foot) / 3;
            box(IRON, x - 2.3, y - k, z - 2.3, x + 2.3, y, z + 2.3, 5, 4);
            box(POLE, x - 1.75, y - 2 * k, z - 1.75, x + 1.75, y - k, z + 1.75, 7.2, 2);
            box(ROD, x - 1.2, roof + foot, z - 1.2, x + 1.2, y - 2 * k, z + 1.2, 11.2, 1);
            box(IRON, x - 2.1, roof, z - 2.1, x + 2.1, roof + foot, z + 2.1, 5, 1);
        }

        private void box(int slot, double x0, double y0, double z0, double x1, double y1, double z1, double s,
                double t) {
            double w = x1 - x0, h = y1 - y0, d = z1 - z0;
            quad(slot, Direction.NORTH, new V(x1, y1, z0, s, t), new V(x1, y0, z0, s, t + h),
                    new V(x0, y0, z0, s + w, t + h), new V(x0, y1, z0, s + w, t));
            quad(slot, Direction.SOUTH, new V(x0, y1, z1, s, t), new V(x0, y0, z1, s, t + h),
                    new V(x1, y0, z1, s + w, t + h), new V(x1, y1, z1, s + w, t));
            quad(slot, Direction.WEST, new V(x0, y1, z0, s, t), new V(x0, y0, z0, s, t + h),
                    new V(x0, y0, z1, s + d, t + h), new V(x0, y1, z1, s + d, t));
            quad(slot, Direction.EAST, new V(x1, y1, z1, s, t), new V(x1, y0, z1, s, t + h),
                    new V(x1, y0, z0, s + d, t + h), new V(x1, y1, z0, s + d, t));
            quad(slot, Direction.UP, new V(x0, y1, z0, s, t), new V(x0, y1, z1, s, t + d),
                    new V(x1, y1, z1, s + w, t + d), new V(x1, y1, z0, s + w, t));
            quad(slot, Direction.DOWN, new V(x0, y0, z1, s, t), new V(x0, y0, z0, s, t + d),
                    new V(x1, y0, z0, s + w, t + d), new V(x1, y0, z1, s + w, t));
        }

        private void wall(double x0, double y0, double x1, double y1, int slot) {
            quad(slot, Direction.SOUTH, new V(x0, y1, 16, x0, 16 - y1), new V(x0, y0, 16, x0, 16 - y0),
                    new V(x1, y0, 16, x1, 16 - y0), new V(x1, y1, 16, x1, 16 - y1));
        }

        private void prism(double[][] p) {
            for (int i = 0; i < p.length; i++) {
                double[] a = p[i], b = p[(i + 1) % p.length];
                double n = Math.hypot(b[0] - a[0], b[1] - a[1]);
                for (double[] q : cut(n)) {
                    double z0 = a[0] + (b[0] - a[0]) * q[0] / n, y0 = a[1] + (b[1] - a[1]) * q[0] / n,
                            z1 = a[0] + (b[0] - a[0]) * q[1] / n, y1 = a[1] + (b[1] - a[1]) * q[1] / n;
                    quad(TRIM, Direction.NORTH, new V(16, y1, z1, 0, 16 - q[3]), new V(16, y0, z0, 0, 16 - q[2]),
                            new V(0, y0, z0, 16, 16 - q[2]), new V(0, y1, z1, 16, 16 - q[3]));
                }
            }
            if (form.left()) {
                quad(TRIM, Direction.WEST, new V(0, p[1][1], p[1][0], 0, 0), new V(0, p[0][1], p[0][0], 0, 1.6),
                        new V(0, p[3][1], p[3][0], 1.6, 1.6), new V(0, p[2][1], p[2][0], 1.6, 0));
            }
            if (form.right()) {
                quad(TRIM, Direction.EAST, new V(16, p[2][1], p[2][0], 0, 0), new V(16, p[3][1], p[3][0], 0, 1.6),
                        new V(16, p[0][1], p[0][0], 1.6, 1.6), new V(16, p[1][1], p[1][0], 1.6, 0));
            }
        }

        private void port() {
            double z = form.hole(), y0 = Plough.DRILL - 3, y1 = Plough.DRILL + 3, x0 = 4.5, x1 = 11.5, e = z;
            for (double y = y0; y <= y1; y++) e = Math.max(e, form.at(y) + .4);
            double d = e - z, h = y1 - y0, w = x1 - x0;
            quad(PORT, Direction.NORTH, new V(x1, y1, z, 3, 3), new V(x1, y0, z, 3, 13), new V(x0, y0, z, 13, 13),
                    new V(x0, y1, z, 13, 3));
            quad(TRIM, Direction.WEST, new V(x0, y1, z, 0, 0), new V(x0, y0, z, 0, h), new V(x0, y0, e, d, h),
                    new V(x0, y1, e, d, 0));
            quad(TRIM, Direction.EAST, new V(x1, y1, e, 0, 0), new V(x1, y0, e, 0, h), new V(x1, y0, z, d, h),
                    new V(x1, y1, z, d, 0));
            quad(TRIM, Direction.UP, new V(x0, y1, z, 0, 0), new V(x0, y1, e, 0, d), new V(x1, y1, e, w, d),
                    new V(x1, y1, z, w, 0));
            quad(TRIM, Direction.DOWN, new V(x0, y0, e, 0, 0), new V(x0, y0, z, 0, d), new V(x1, y0, z, w, d),
                    new V(x1, y0, e, w, 0));
        }

        private void quad(int slot, Direction face, V... p) {
            Direction side = turned(face);
            Map m = maps[slot][side.ordinal()];
            if (m == null) m = maps[slot][side.ordinal()] = map(slot, side);
            double[][] w = new double[4][];
            for (int i = 0; i < 4; i++) {
                double x = p[i].x, z = p[i].z;
                for (int k = 0; k < turns; k++) {
                    double q = x;
                    x = 16 - z;
                    z = q;
                }
                w[i] = new double[] {(x / 16 + move[0]) * size, ((p[i].y + shift) / 16 + move[1]) * size,
                        (z / 16 + move[2]) * size};
            }
            double ax = w[2][0] - w[0][0], ay = w[2][1] - w[0][1], az = w[2][2] - w[0][2], bx = w[3][0] - w[1][0],
                    by = w[3][1] - w[1][1], bz = w[3][2] - w[1][2];
            double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx,
                    n = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (n < 1e-9) return;
            var c = new QuadBakingVertexConsumer();
            c.setSprite(m.sprite);
            c.setDirection(Direction.getNearest(nx, ny, nz));
            c.setTintIndex(-1);
            c.setShade(true);
            c.setHasAmbientOcclusion(true);
            for (int i = 0; i < 4; i++) {
                double s = p[i].s, t = p[i].t;

                if (face == Direction.UP) {
                    for (int k = 0; k < turns; k++) {
                        double q = s;
                        s = 16 - t;
                        t = q;
                    }
                }
                if (face == Direction.DOWN) {
                    for (int k = 0; k < turns; k++) {
                        double q = s;
                        s = t;
                        t = 16 - q;
                    }
                }
                c.addVertex((float) w[i][0], (float) w[i][1], (float) w[i][2])
                        .setColor(255, 255, 255, 255)
                        .setUv((float) (m.u + s * m.us + t * m.ut), (float) (m.v + s * m.vs + t * m.vt))
                        .setUv2(0, 0)
                        .setNormal((float) (nx / n), (float) (ny / n), (float) (nz / n));
            }
            out.add(c.bakeQuad());
        }

        private Direction turned(Direction side) {
            if (side.getAxis() != Direction.Axis.Y) {
                for (int k = 0; k < turns; k++) side = side.getClockWise();
            }
            return side;
        }

        private Map map(int slot, Direction side) {
            if (slot < 2 || slot >= ALONE) {
                BlockState state = slot == TRIM ? look.trim : look.skin;
                ModelData data = slot == SKIN ? look.skinData : slot == TRIM ? look.trimData : slot == ALONE
                        ? look.alone : look.front[slot - FRONT];
                BakedModel bakedModel = model(state);
                BakedQuad best = null;
                double size = 0;
                List<BakedQuad> l = new ArrayList<>(bakedModel.getQuads(state, side, random, data, null));
                for (BakedQuad bakedQuad : bakedModel.getQuads(state, null, random, data, null)) {
                    if (bakedQuad.getDirection() == side) l.add(bakedQuad);
                }
                for (BakedQuad bakedQuad : l) {
                    double a = area(bakedQuad.getVertices(), side);
                    if (a > size + 1e-4) {
                        size = a;
                        best = bakedQuad;
                    }
                }
                Map r = best == null ? null : read(best, side);
                return r != null ? r : plain(bakedModel.getParticleIcon(data));
            }
            return plain(Minecraft.getInstance()
                    .getTextureAtlas(InventoryMenu.BLOCK_ATLAS)
                    .apply(ResourceLocation.parse(FIXED[slot])));
        }

        private static Map plain(TextureAtlasSprite s) {
            return new Map(s, s.getU0(), s.getV0(), (s.getU1() - s.getU0()) / 16, 0, 0, (s.getV1() - s.getV0()) / 16);
        }

        private static double[] place(int[] v, int i, Direction side) {
            int k = i * v.length / 4;
            double x = Float.intBitsToFloat(v[k]) * 16, y = Float.intBitsToFloat(v[k + 1]) * 16,
                    z = Float.intBitsToFloat(v[k + 2]) * 16;
            double[] r = switch(side) {
                case NORTH ->
                    new double[] {16 - x, 16 - y};
                case SOUTH ->
                    new double[] {x, 16 - y};
                case WEST ->
                    new double[] {z, 16 - y};
                case EAST ->
                    new double[] {16 - z, 16 - y};
                case UP ->
                    new double[] {x, z};
                default ->
                    new double[] {x, 16 - z};
            };
            return new double[] {r[0], r[1], Float.intBitsToFloat(v[k + 4]), Float.intBitsToFloat(v[k + 5])};
        }

        private static double area(int[] v, Direction side) {
            double[] a = place(v, 0, side), b = place(v, 1, side), c = place(v, 2, side), e = place(v, 3, side);
            return Math.abs((c[0] - a[0]) * (e[1] - b[1]) - (c[1] - a[1]) * (e[0] - b[0])) / 2;
        }

        private static Map read(BakedQuad bakedQuad, Direction side) {
            double[] a = place(bakedQuad.getVertices(), 0, side), b = place(bakedQuad.getVertices(), 1, side),
                    c = place(bakedQuad.getVertices(), 3, side);

            double p = b[0] - a[0], r = b[1] - a[1], s = c[0] - a[0], t = c[1] - a[1], det = p * t - r * s;
            if (Math.abs(det) < 1e-6) return null;
            double us = ((b[2] - a[2]) * t - (c[2] - a[2]) * r) / det,
                    ut = ((c[2] - a[2]) * p - (b[2] - a[2]) * s) / det;
            double vs = ((b[3] - a[3]) * t - (c[3] - a[3]) * r) / det,
                    vt = ((c[3] - a[3]) * p - (b[3] - a[3]) * s) / det;
            return new Map(bakedQuad.getSprite(), a[2] - a[0] * us - a[1] * ut, a[3] - a[0] * vs - a[1] * vt, us, vs,
                    ut, vt);
        }
    }
}
