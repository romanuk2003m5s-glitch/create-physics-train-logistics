package com.roma.kreiatdispatch;

import com.simibubi.create.content.kinetics.base.HorizontalKineticBlock;
import com.simibubi.create.content.kinetics.simpleRelays.ICogWheel;
import com.simibubi.create.foundation.block.IBE;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class Flap extends HorizontalKineticBlock implements ICogWheel, IBE<FlapEntity> {
    private static final VoxelShape Z = box(0, 0, 3, 16, 16, 13), X = box(3, 0, 0, 13, 16, 16);

    public Flap(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState()
                .setValue(Side.LEFT, false)
                .setValue(Side.RIGHT, false)
                .setValue(Side.UP, false)
                .setValue(Side.DOWN, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        super.createBlockStateDefinition(b.add(Side.LEFT, Side.RIGHT, Side.UP, Side.DOWN));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext c) {
        return Side.place(c, this);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction side, BlockState o, LevelAccessor level, BlockPos pos,
            BlockPos q) {
        return Side.join(level, pos, state);
    }

    @Override
    public InteractionResult onWrenched(BlockState state, UseOnContext context) {
        return context.getClickedFace() == state.getValue(HORIZONTAL_FACING) ? InteractionResult.PASS
                : super.onWrenched(state, context);
    }

    @Override
    public BlockState updateAfterWrenched(BlockState state, UseOnContext context) {
        return Side.join(context.getLevel(), context.getClickedPos(), state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext c) {
        return state.getValue(HORIZONTAL_FACING).getAxis() == Direction.Axis.Z ? Z : X;
    }

    @Override
    public Direction.Axis getRotationAxis(BlockState state) {
        return state.getValue(HORIZONTAL_FACING).getAxis();
    }

    @Override
    protected boolean areStatesKineticallyEquivalent(BlockState state, BlockState b) {
        return state.is(b.getBlock()) && state.getValue(HORIZONTAL_FACING) == b.getValue(HORIZONTAL_FACING);
    }

    @Override
    public Class<FlapEntity> getBlockEntityClass() {
        return FlapEntity.class;
    }

    @Override
    public BlockEntityType<? extends FlapEntity> getBlockEntityType() {
        return KreiatDispatch.FLAP_ENTITY.get();
    }
}
