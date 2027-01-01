package com.roma.kreiatdispatch;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.content.decoration.copycat.CopycatBlock;
import com.simibubi.create.content.equipment.wrench.WrenchItem;
import com.simibubi.create.content.kinetics.base.HorizontalKineticBlock;
import com.simibubi.create.foundation.block.IBE;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class Plough extends HorizontalKineticBlock implements IBE<PloughEntity> {

    public Plough(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(HORIZONTAL_FACING, Direction.NORTH));
    }

    public static final int TOP = 11;
    public static final int UP = 3, DOWN = -8;
    public static final double BEAM = 14, SHELF = 9.5, WALL = 14.5;
    public static final double DRILL = 6.1;

    public static final class Arc {
        public final double[] y, z, w, s;
        public final int rows;

        Arc(double[] y, double[] z, int rows) {
            this.y = y;
            this.z = z;
            this.rows = rows;
            int n = y.length;
            w = new double[n];
            s = new double[n];
            for (int i = 1; i < n; i++) s[i] = s[i - 1] + Math.hypot(y[i] - y[i - 1], z[i] - z[i - 1]);
            for (int i = 0; i < n; i++) {
                int a = Math.max(0, i - 1), b = Math.min(n - 1, i + 1);
                double k = (z[b] - z[a]) / Math.max(.05, y[b] - y[a]);
                w[i] = Math.min(6, 2 * Math.sqrt(1 + k * k));
            }
        }

        private double value(double[] v, double at) {
            if (at <= y[0]) return v[0];
            for (int i = 1; i < y.length; i++) {
                if (at <= y[i]) {
                    return v[i - 1] + (v[i] - v[i - 1]) * (at - y[i - 1]) / Math.max(1e-9, y[i] - y[i - 1]);
                }
            }
            return v[v.length - 1];
        }

        public double at(double y) {
            return value(z, y);
        }

        public double edge(double y) {
            return value(w, y);
        }

        public double length() {
            return s[s.length - 1];
        }
    }

    private static final Map<String, Arc> ARCS = new ConcurrentHashMap<>();

    private static Arc arc(int[] first, int[] last) {
        int n = first.length, top = n - 1, m = 7 * n + 3;
        double y0 = 1.2, z0 = 1, y2 = top * 16 + TOP, best = Double.POSITIVE_INFINITY, nice = Math.min(6, 2.5 + n);
        double[] ys = new double[m], zs = new double[m], by = null, bz = null;
        for (double lean = nice; lean <= 11.5; lean++) {
            double z2 = first[top] * 16 + lean, dy = y2 - y0, dz = z2 - z0, l = Math.hypot(dy, dz),
                    want = 1.5 + .11 * l;
            for (double deep = .5; deep < 20; deep += .5) {
                double y1 = (y0 + y2) / 2 - 2 * deep * dz / l, z1 = (z0 + z2) / 2 + 2 * deep * dy / l;
                if (y1 < y0 || z1 < 0) break;
                double bad = Math.abs(deep - want) + (lean - nice) / 2;
                for (int i = 0; i < m; i++) {
                    double t = i / (m - 1.0);
                    ys[i] = (1 - t) * (1 - t) * y0 + 2 * t * (1 - t) * y1 + t * t * y2;
                    zs[i] = (1 - t) * (1 - t) * z0 + 2 * t * (1 - t) * z1 + t * t * z2;
                    bad += 20 * Math.abs(zs[i] - fit(first, last, ys[i], zs[i]));
                }
                if (bad < best) {
                    best = bad;
                    by = ys.clone();
                    bz = zs.clone();
                }
            }
        }
        for (int i = 0; i < m; i++) bz[i] = fit(first, last, by[i], bz[i]);
        return new Arc(by, bz, n);
    }

    private static double fit(int[] first, int[] last, double y, double z) {
        int r = Math.clamp((int) (y / 16), 0, first.length - 1);
        return Math.clamp(z, first[r] * 16.0,
                last[r] * 16 + (r + 1 < last.length && last[r + 1] > last[r] ? 16.0 : 13.0));
    }

    private record Spot(String key, Arc arc, int deep, int high) {

        boolean like(Spot spot) {
            return spot != null && spot.deep == deep && spot.high == high && spot.key.equals(key);
        }
    }

    private static final int[][] NEAR = {{0, 1}, {0, -1}, {1, 0}, {-1, 0}, {-1, -1}, {1, 1}};

    private static Spot spot(BlockGetter level, BlockPos pos, BlockState state) {
        Direction back = state.getValue(HORIZONTAL_FACING).getOpposite();
        Map<Integer, int[]> rows = new HashMap<>();
        Set<Integer> seen = new HashSet<>(Set.of(0));
        Deque<int[]> next = new ArrayDeque<>(List.of(new int[2]));
        while (!next.isEmpty()) {
            int[] q = next.poll();
            int[] r = rows.computeIfAbsent(q[1], k -> new int[] {q[0], q[0]});
            r[0] = Math.min(r[0], q[0]);
            r[1] = Math.max(r[1], q[0]);
            for (int[] d : NEAR) {
                int z = q[0] + d[0], y = q[1] + d[1];
                if (Math.abs(z) <= 6 && Math.abs(y) <= 6 && !seen.contains(y * 32 + z)
                        && same(level, pos.relative(back, z).above(y), state) && seen.add(y * 32 + z)) {
                    next.add(new int[] {z, y});
                }
            }
        }

        int a = 0, b = 0;
        while (rows.containsKey(b + 1) && rows.get(b + 1)[0] >= rows.get(b)[0]) b++;
        while (rows.containsKey(a - 1) && rows.get(a - 1)[0] <= rows.get(a)[0]) a--;
        int[] first = new int[b - a + 1], last = new int[b - a + 1];
        int from = rows.get(a)[0];
        for (int i = a; i <= b; i++) {
            first[i - a] = rows.get(i)[0] - from;
            last[i - a] = rows.get(i)[1] - from;
        }
        String key = Arrays.toString(first) + Arrays.toString(last);
        return new Spot(key, ARCS.computeIfAbsent(key, k -> arc(first, last)), -from, -a);
    }

    public record Form(Direction facing, Arc arc, int deep, int high, boolean left, boolean right, boolean back,
            boolean above, boolean below, boolean drill, boolean shaft, int jacks) {

        public double lo() {
            return high == 0 ? 1.2 : 0;
        }

        public double hi() {
            return high == arc.rows - 1 ? TOP : 16;
        }

        public boolean roof() {
            return high == arc.rows - 1 || !above;
        }

        public boolean floor() {
            return high == 0 || !below;
        }

        public boolean beam() {
            return back && !above && high == arc.rows - 1;
        }

        public double end() {
            return back ? WALL : 16;
        }

        public double foot() {
            return below ? 0 : 4;
        }

        public double at(double y) {
            return arc.at(y + 16 * high) - 16 * deep;
        }

        public boolean lip() {
            return high == 0 && in(arc.z[0]);
        }

        public boolean rim() {
            return high == arc.rows - 1 && in(arc.z[arc.z.length - 1]);
        }

        private boolean in(double z) {
            return z >= 16 * deep && z < 16 * deep + 16;
        }

        public boolean holds() {
            return at(DRILL) >= 0 && at(DRILL) < 16;
        }

        public double hole() {
            return Math.min(at(DRILL - 3), at(DRILL + 3)) - .1;
        }
    }

    public static final Form ALONE = new Form(Direction.NORTH, arc(new int[1], new int[1]), 0, 0, true, true, true,
            false, false, true, true, 2);
    public static final Arc SCOOP = arc(new int[] {0, 1}, new int[] {1, 1});

    private static boolean same(BlockGetter level, BlockPos pos, BlockState state) {
        BlockState o = level.getBlockState(pos);
        return o.getBlock() == state.getBlock() && o.getValue(HORIZONTAL_FACING) == state.getValue(HORIZONTAL_FACING);
    }

    static int[] row(BlockGetter level, BlockPos pos, BlockState state) {
        int[] n = new int[2];
        Direction side = state.getValue(HORIZONTAL_FACING);
        for (int i = 0; i < 2; i++) {
            Direction d = i == 0 ? side.getCounterClockWise() : side.getClockWise();
            while (n[i] < 8 && same(level, pos.relative(d, n[i] + 1), state)) n[i]++;
        }
        return n;
    }

    private static boolean middle(BlockGetter level, BlockPos pos, BlockState state) {
        if (same(level, pos.below(), state)) return false;
        int[] n = row(level, pos, state);
        return Math.abs(n[0] - n[1]) <= 1;
    }

    public static Form form(BlockGetter level, BlockPos pos, BlockState state) {
        Direction side = state.getValue(HORIZONTAL_FACING), w = side.getCounterClockWise();
        Spot at = spot(level, pos, state);
        boolean mid = middle(level, pos, state), back = !same(level, pos.relative(side.getOpposite()), state);
        int[] n = row(level, pos, state);
        PloughEntity plough = level.getBlockEntity(pos) instanceof PloughEntity x ? x : null;
        int jacks = plough != null && plough.jacks >= 0 ? plough.jacks : n[0] + n[1] == 0 ? 2 : n[0] == 0 || n[1] == 0
                ? 1 : 0;
        Form m = new Form(side, at.arc, at.deep, at.high, n[0] == 0 || !at.like(spot(level, pos.relative(w), state)),
                n[1] == 0 || !at.like(spot(level, pos.relative(w.getOpposite()), state)), back,
                same(level, pos.above(), state), same(level, pos.below(), state), true, mid && back, jacks);
        boolean drill = m.holds() && (plough != null && plough.drill >= 0 ? plough.drill == 1 : mid);
        return new Form(side, m.arc, m.deep, m.high, m.left, m.right, m.back, m.above, m.below, drill, m.shaft,
                m.jacks);
    }

    static List<BlockPos> crew(Level level, BlockPos pos, BlockState state) {
        Set<BlockPos> seen = new LinkedHashSet<>(Set.of(pos));
        Deque<BlockPos> next = new ArrayDeque<>(seen);
        while (!next.isEmpty() && seen.size() < 128) {
            BlockPos q = next.poll();
            for (BlockPos o : BlockPos.betweenClosed(q.offset(-1, -1, -1), q.offset(1, 1, 1))) {
                if (level.isLoaded(o) && same(level, o, state) && seen.add(o.immutable())) {
                    next.add(o.immutable());
                }
            }
        }
        return new ArrayList<>(seen);
    }

    private void regroup(Level level, BlockPos pos, BlockState state) {
        if (level.isClientSide) return;
        for (BlockPos q : crew(level, pos, state)) {
            if (!q.equals(pos) && level.getBlockEntity(q) instanceof PloughEntity plough) {
                plough.regrouped();
            }
        }
    }

    private static final VoxelShape[] SOLID = new VoxelShape[4];

    static {
        for (int i = 0; i < 4; i++) SOLID[i] = box(Direction.from2DDataValue(i), 0, 5, 4, 16, 13, 16);
    }

    private static VoxelShape box(Direction side, double x0, double y0, double z0, double x1, double y1, double z1) {
        return switch(side) {
            case EAST ->
                Block.box(16 - z1, y0, x0, 16 - z0, y1, x1);
            case SOUTH ->
                Block.box(16 - x1, y0, 16 - z1, 16 - x0, y1, 16 - z0);
            case WEST ->
                Block.box(z0, y0, 16 - x1, z1, y1, 16 - x0);
            default ->
                Block.box(x0, y0, z0, x1, y1, z1);
        };
    }

    static VoxelShape shape(Form form, double lift) {
        Direction side = form.facing;
        VoxelShape voxelShape = form.back ? box(side, 0, form.foot(), WALL, 16, 16, 16) : Shapes.empty();
        for (double y = form.lo(), hi = form.hi(); y < hi; y += 2) {
            double e = Math.min(hi, y + 2), z = Math.max(0, Math.min(form.at(y), form.at(e)));
            if (z < form.end() - .1) {
                voxelShape = Shapes.or(voxelShape, box(side, 0, y + lift, z, 16, e + lift, form.end()));
            }
        }
        if (form.beam()) voxelShape = Shapes.or(voxelShape, box(side, 0, BEAM, SHELF, 16, 16, 16));
        return voxelShape.isEmpty() ? SOLID[side.get2DDataValue()] : voxelShape;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext c) {
        return level.getBlockEntity(pos) instanceof PloughEntity plough && plough.getLevel() != null ? plough.shape()
                : SOLID[state.getValue(HORIZONTAL_FACING).get2DDataValue()];
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext c) {
        return SOLID[state.getValue(HORIZONTAL_FACING).get2DDataValue()];
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext c) {
        BlockState state = c.getLevel().getBlockState(c.getClickedPos().relative(c.getClickedFace().getOpposite()));
        return defaultBlockState().setValue(HORIZONTAL_FACING,
                state.getBlock() == this ? state.getValue(HORIZONTAL_FACING) : c.getHorizontalDirection());
    }

    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return state.getValue(HORIZONTAL_FACING).getAxis();
    }

    @Override
    public boolean hasShaftTowards(LevelReader level, BlockPos pos, BlockState state, Direction side) {
        Direction f = state.getValue(HORIZONTAL_FACING);
        return side == f.getOpposite() && middle(level, pos, state);
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moving) {
        super.onPlace(state, level, pos, old, moving);
        if (!moving) regroup(level, pos, state);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState now, boolean moving) {
        boolean gone = now.getBlock() != this;
        if (gone && !moving && level.getBlockEntity(pos) instanceof PloughEntity plough) {
            for (int i = 0; i < 2; i++) Block.popResource(level, pos, plough.strip(i));
        }
        super.onRemove(state, level, pos, now, moving);
        if (!moving) regroup(level, pos, state);
    }

    @Override
    public Class<PloughEntity> getBlockEntityClass() {
        return PloughEntity.class;
    }

    @Override
    public BlockEntityType<? extends PloughEntity> getBlockEntityType() {
        return KreiatDispatch.PLOUGH_ENTITY.get();
    }

    private static int part(PloughEntity plough, BlockPos pos, Vec3 hit) {
        Form m = plough.form();
        Direction side = m.facing();
        double y = (hit.y - pos.getY()) * 16, x = hit.x - pos.getX() - .5, z = hit.z - pos.getZ() - .5,
                h = y - plough.lift();
        double deep = (.5 - (x * side.getStepX() + z * side.getStepZ())) * 16;
        if (m.beam() && deep > SHELF - .9 && (y > BEAM - .1 || h > TOP + .1)) return 2;
        return m.lip() && h < 2.6 && deep < 4 || m.rim() && h > TOP - 1.8 && deep < m.at(TOP) + 2.3 ? 1 : 0;
    }

    private static BlockState accepts(Level level, BlockPos pos, ItemStack stack, Direction side) {
        return ((CopycatBlock) AllBlocks.COPYCAT_STEP.get()).getAcceptedBlockState(level, pos, stack, side);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player who,
            InteractionHand hand, BlockHitResult hit) {
        if (stack.getItem() instanceof WrenchItem) {
            return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        }
        BlockState m = who.mayBuild() ? accepts(level, pos, stack, hit.getDirection()) : null;
        if (m == null || !(level.getBlockEntity(pos) instanceof PloughEntity plough)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        int part = Math.min(1, part(plough, pos, hit.getLocation()));
        if (plough.look(part).getBlock() == m.getBlock()) {
            return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        }
        if (!level.isClientSide) {
            ItemStack old = plough.strip(part);
            if (!who.isCreative()) who.getInventory().placeItemBackInInventory(old);
            plough.dress(part, m, who.isCreative() ? ItemStack.EMPTY : stack.split(1));
            level.playSound(null, pos, m.getSoundType().getPlaceSound(), SoundSource.BLOCKS, 1, .75f);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player who,
            BlockHitResult hit) {
        if (!who.mayBuild() || !who.getMainHandItem().isEmpty()
                || !(level.getBlockEntity(pos) instanceof PloughEntity plough)) {
            return InteractionResult.PASS;
        }
        int part = Math.min(1, part(plough, pos, hit.getLocation()));
        if (plough.look(part) == PloughEntity.BARE) return InteractionResult.PASS;
        if (!level.isClientSide) {
            ItemStack old = plough.strip(part);
            if (!old.isEmpty()) who.getInventory().placeItemBackInInventory(old);
            level.playSound(null, pos, SoundType.COPPER.getBreakSound(), SoundSource.BLOCKS, .75f, 1);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        if (!(level.getBlockEntity(pos) instanceof PloughEntity plough)) return InteractionResult.PASS;
        Form m = plough.form();
        if (part(plough, pos, context.getClickLocation()) == 2) {
            if (!level.isClientSide) {
                int[] n = row(level, pos, state);
                Direction side = m.facing().getCounterClockWise();
                int have = m.jacks() == 1 ? 2 : 1;
                for (int i = -n[0]; i <= n[1]; i++) {
                    if (level.getBlockEntity(pos.relative(side, -i)) instanceof PloughEntity o) {
                        o.jacks(i == 0 || i == n[1] - n[0] ? have : 0);
                    }
                }
            }
        } else {
            PloughEntity at = null;
            for (int i = 0; i < 6 && at == null; i++) {
                for (int k : new int[] {i, -i}) {
                    BlockPos q = pos.relative(m.facing(), k);
                    if (at == null && same(level, q, state) && level.getBlockEntity(q) instanceof PloughEntity o
                            && o.form().holds()) {
                        at = o;
                    }
                }
            }
            if (at == null) return InteractionResult.PASS;
            if (!level.isClientSide) at.drill(!at.form().drill());
        }
        if (!level.isClientSide) {
            AllSoundEvents.WRENCH_ROTATE.playOnServer(level, pos, 1, level.random.nextFloat() + .5f);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public BlockState getAppearance(BlockState state, BlockAndTintGetter l, BlockPos pos, Direction side,
            BlockState asks, BlockPos from) {
        if (!(l.getBlockEntity(pos) instanceof PloughEntity plough)) return state;
        return asks != null && asks.getBlock() == plough.look(1).getBlock() ? plough.look(1) : plough.look(0);
    }

    @Override
    public SoundType getSoundType(BlockState state, LevelReader level, BlockPos pos, Entity who) {
        return level.getBlockEntity(pos) instanceof PloughEntity plough && plough.look(0) != PloughEntity.BARE
                ? plough.look(0).getSoundType() : super.getSoundType(state, level, pos, who);
    }
}
