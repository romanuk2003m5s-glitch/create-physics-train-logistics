package com.roma.kreiatdispatch;

import com.simibubi.create.content.equipment.wrench.IWrenchable;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class Signal extends Block implements EntityBlock, IWrenchable {

    enum Kind {
        MAIN, FORK, SHUNT, ALARM;

        int height() {
            return this == SHUNT ? 1 : 4;
        }
    }

    public enum Aspect implements StringRepresentable {
        OFF, RED, YELLOW, GREEN, SIDE;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final IntegerProperty PART = IntegerProperty.create("part", 0, 3);
    public static final EnumProperty<Aspect> ASPECT = EnumProperty.create("aspect", Aspect.class);
    public static final BooleanProperty LEFT = BooleanProperty.create("left");
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final VoxelShape MAST = box(6, 0, 6, 10, 16, 10), BASE = Shapes.or(box(3, 0, 3, 13, 5, 13), MAST),
            LOW = box(1, 0, 2, 15, 16, 14), HEAD = box(2, 0, 2, 14, 16, 14), WIDE_Z = box(0, 0, 4, 16, 16, 12),
            WIDE_X = box(4, 0, 0, 12, 16, 16);

    final Kind kind;

    Signal(Properties properties, Kind k) {
        super(properties);
        kind = k;
        registerDefaultState(defaultBlockState()
                .setValue(FACING, Direction.NORTH)
                .setValue(PART, 0)
                .setValue(ASPECT, Aspect.OFF)
                .setValue(LEFT, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        b.add(FACING, PART, ASPECT, LEFT);
    }

    static boolean lamps(BlockState state) {
        return state.getBlock() instanceof Signal signal && state.getValue(PART) == signal.kind.height() - 1;
    }

    static int light(BlockState state) {
        return state.getValue(ASPECT) == Aspect.OFF ? 0 : 6;
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext c) {
        for (int i = 1; i < kind.height(); i++) {
            BlockPos pos = c.getClickedPos().above(i);
            if (c.getLevel().isOutsideBuildHeight(pos) || !c.getLevel().getBlockState(pos).canBeReplaced(c)) {
                return null;
            }
        }
        return defaultBlockState().setValue(FACING, c.getHorizontalDirection().getOpposite());
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity who, ItemStack stack) {
        for (int k = 1; k < kind.height(); k++) {
            level.setBlock(pos.above(k), state.setValue(PART, k), Block.UPDATE_ALL);
        }
    }

    private boolean part(BlockState state, int n) {
        return state.is(this) && state.getValue(PART) == n;
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction side, BlockState by, LevelAccessor level, BlockPos pos,
            BlockPos q) {
        int n = state.getValue(PART);
        if (side == Direction.UP && n < kind.height() - 1 && !part(by, n + 1)
                || side == Direction.DOWN && n > 0 && !part(by, n - 1)) {
            return Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, side, by, level, pos, q);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player who) {
        int n = state.getValue(PART);
        if (!level.isClientSide && who.isCreative() && n > 0 && part(level.getBlockState(pos.below(n)), 0)) {
            level.setBlock(pos.below(n), Blocks.AIR.defaultBlockState(),
                    Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS);
        }
        return super.playerWillDestroy(level, pos, state, who);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror m) {
        return rotate(state, m.getRotation(state.getValue(FACING)));
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        Level level = context.getLevel();
        if (level.isClientSide) return InteractionResult.SUCCESS;
        BlockPos pos = context.getClickedPos().below(state.getValue(PART));
        for (int i = 0; i < kind.height(); i++) {
            BlockState x = level.getBlockState(pos.above(i));
            if (part(x, i)) {
                level.setBlock(pos.above(i),
                        x.setValue(FACING, x.getValue(FACING).getClockWise()).setValue(ASPECT, Aspect.OFF), QUIET);
            }
        }
        IWrenchable.playRotateSound(level, context.getClickedPos());
        return InteractionResult.SUCCESS;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext c) {
        int n = state.getValue(PART);
        if (kind == Kind.SHUNT) return LOW;
        if (n < 3) return n == 0 ? BASE : MAST;
        return kind == Kind.MAIN ? HEAD : state.getValue(FACING).getAxis() == Direction.Axis.Z ? WIDE_Z : WIDE_X;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return lamps(state) ? new Entity(KreiatDispatch.SIGNAL_ENTITY.get(), pos, state) : null;
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> t) {
        return level.isClientSide || t != KreiatDispatch.SIGNAL_ENTITY.get() ? null
                : (BlockEntityTicker<T>) (BlockEntityTicker<Entity>) Entity::tick;
    }

    public static final class Entity extends BlockEntity {
        final Lights.Place place = new Lights.Place();

        public Entity(BlockEntityType<?> t, BlockPos pos, BlockState state) {
            super(t, pos, state);
        }

        private static void tick(Level level, BlockPos pos, BlockState state, Entity entity) {
            if (!(level instanceof ServerLevel w) || !lamps(state)
                    || (w.getServer().getTickCount() + pos.hashCode()) % 10 != 0) {
                return;
            }
            Kind k = ((Signal) state.getBlock()).kind;
            BlockState now = Lights.show(w, pos.below(k.height() - 1), state, k, entity.place);
            if (now != state) level.setBlock(pos, now, QUIET);
        }
    }
}
