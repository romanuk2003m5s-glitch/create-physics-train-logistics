package com.roma.kreiatdispatch;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class Console extends PostBlock {
    private static final MapCodec<Console> CODEC = simpleCodec(Console::new);
    private static final VoxelShape[] SHAPES = new VoxelShape[4];

    static {
        SHAPES[Direction.NORTH.get2DDataValue()] = Shapes.or(box(0, 0, 3, 16, 11, 16), box(0, 11, 8, 16, 14, 16),
                box(0, 14, 13, 16, 16, 16));
        SHAPES[Direction.SOUTH.get2DDataValue()] = Shapes.or(box(0, 0, 0, 16, 11, 13), box(0, 11, 0, 16, 14, 8),
                box(0, 14, 0, 16, 16, 3));
        SHAPES[Direction.WEST.get2DDataValue()] = Shapes.or(box(3, 0, 0, 16, 11, 16), box(8, 11, 0, 16, 14, 16),
                box(13, 14, 0, 16, 16, 16));
        SHAPES[Direction.EAST.get2DDataValue()] = Shapes.or(box(0, 0, 0, 13, 11, 16), box(0, 11, 0, 8, 14, 16),
                box(0, 14, 0, 3, 16, 16));
    }

    public Console(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState()
                .setValue(FACING, Direction.NORTH)
                .setValue(Side.LEFT, false)
                .setValue(Side.RIGHT, false));
    }

    @Override
    protected MapCodec<Console> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        b.add(FACING, Side.LEFT, Side.RIGHT);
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
    public BlockState updateAfterWrenched(BlockState state, UseOnContext context) {
        return Side.join(context.getLevel(), context.getClickedPos(), state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext c) {
        return SHAPES[state.getValue(FACING).get2DDataValue()];
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player who,
            BlockHitResult hit) {
        if (who instanceof ServerPlayer player) {
            if (Post.mine(player, player.serverLevel(), pos)) Wire.open(player, null);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
