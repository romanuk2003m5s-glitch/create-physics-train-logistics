package com.roma.kreiatdispatch;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class Dial extends FaceAttachedHorizontalDirectionalBlock implements IWrenchable, IBE<Dial.Entity> {
    private static final MapCodec<Dial> CODEC = simpleCodec(Dial::new);
    private static final VoxelShape FLOOR = Shapes.or(box(4, 0, 4, 12, 3, 12), box(6, 3, 6, 10, 18, 10)),
            Z = box(1, 1, 4, 15, 15, 12), X = box(4, 1, 1, 12, 15, 15);
    private static final VoxelShape TALL_Z = Shapes.or(FLOOR, box(1, 18, 4, 15, 32, 12)),
            TALL_X = Shapes.or(FLOOR, box(4, 18, 1, 12, 32, 15));

    public Dial(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACE, AttachFace.FLOOR).setValue(FACING, Direction.NORTH));
    }

    @Override
    protected MapCodec<Dial> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        b.add(FACE, FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext c) {
        Direction side = c.getClickedFace();
        BlockState state = side.getAxis()
                .isHorizontal() ? defaultBlockState()
                .setValue(FACE, AttachFace.WALL)
                .setValue(FACING, side) : defaultBlockState()
                .setValue(FACE, side == Direction.UP ? AttachFace.FLOOR : AttachFace.CEILING)
                .setValue(FACING, c.getHorizontalDirection().getOpposite());
        return state.canSurvive(c.getLevel(), c.getClickedPos()) ? state : null;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        Direction side = getConnectedDirection(state).getOpposite();
        BlockPos q = pos.relative(side);
        return !level.getBlockState(q).getBlockSupportShape(level, q).getFaceShape(side.getOpposite()).isEmpty();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext c) {
        boolean z = faces(state).getAxis() == Direction.Axis.Z;
        return state.getValue(FACE) == AttachFace.FLOOR ? z ? TALL_Z : TALL_X : z ? Z : X;
    }

    public static Direction faces(BlockState state) {
        return state.getValue(FACE) == AttachFace.WALL ? state.getValue(FACING).getCounterClockWise()
                : state.getValue(FACING);
    }

    @Override
    public Class<Entity> getBlockEntityClass() {
        return Entity.class;
    }

    @Override
    public BlockEntityType<? extends Entity> getBlockEntityType() {
        return KreiatDispatch.DIAL_ENTITY.get();
    }

    @Override
    public <S extends BlockEntity> BlockEntityTicker<S> getTicker(Level level, BlockState state, BlockEntityType<S> t) {
        return null;
    }

    public static final class Entity extends BlockEntity {

        public Entity(BlockEntityType<?> t, BlockPos pos, BlockState state) {
            super(t, pos, state);
        }

        public AABB box() {
            return new AABB(getBlockPos()).expandTowards(0, 1, 0);
        }
    }
}
