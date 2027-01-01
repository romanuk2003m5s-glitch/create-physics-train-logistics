package com.roma.kreiatdispatch;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;

/**
 * Blocks that merge with their neighbours: no frame where the neighbour is the same.
 */
public final class Side {
    static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    static final BooleanProperty LEFT = BooleanProperty.create("left"), RIGHT = BooleanProperty.create("right"),
            UP = BlockStateProperties.UP, DOWN = BlockStateProperties.DOWN;

    static boolean same(BlockGetter level, BlockPos pos, BlockState state) {
        BlockState o = level.getBlockState(pos);
        return o.is(state.getBlock()) && o.getValue(FACING) == state.getValue(FACING);
    }

    static BlockState join(BlockGetter level, BlockPos pos, BlockState state) {
        Direction left = state.getValue(FACING).getClockWise();
        state = state.setValue(LEFT, same(level, pos.relative(left), state)).setValue(RIGHT,
                same(level, pos.relative(left.getOpposite()), state));
        return state.hasProperty(UP)
                ? state.setValue(UP, same(level, pos.above(), state)).setValue(DOWN, same(level, pos.below(), state))
                : state;
    }

    static BlockState place(BlockPlaceContext c, Block block) {
        BlockState state = block.defaultBlockState().setValue(FACING, c.getHorizontalDirection().getOpposite());
        BlockState o = c.getLevel().getBlockState(c.getClickedPos().relative(c.getClickedFace().getOpposite()));
        if (o.is(block) && c.getClickedFace().getAxis() != o.getValue(FACING).getAxis()
                && (c.getPlayer() == null || !c.getPlayer().isShiftKeyDown())) {
            state = state.setValue(FACING, o.getValue(FACING));
        }
        return join(c.getLevel(), c.getClickedPos(), state);
    }

    public record Area(BlockPos corner, Direction right, int w, int h) {

        public BlockPos at(int x, int y) {
            return corner.relative(right, x).below(y);
        }

        boolean has(BlockPos pos) {
            for (int x = 0; x < w; x++) {
                for (int y = 0; y < h; y++) {
                    if (at(x, y).equals(pos)) return true;
                }
            }
            return false;
        }
    }

    static final int MOST = 24;

    static Area area(BlockGetter level, BlockPos pos, BlockState state) {
        Direction right = state.getValue(FACING).getCounterClockWise();
        boolean tall = state.hasProperty(UP);
        BlockPos c = pos;
        for (int i = 0; i < MOST && same(level, c.relative(right, -1), state); i++) {
            c = c.relative(right, -1);
        }
        if (tall) {
            for (int i = 0; i < MOST && same(level, c.above(), state); i++) c = c.above();
        }
        int w = 1, h = 1;
        while (w < MOST && same(level, c.relative(right, w), state)) w++;
        down: while (tall && h < MOST) {
            for (int x = 0; x < w; x++) {
                if (!same(level, c.relative(right, x).below(h), state)) break down;
            }
            h++;
        }
        Area a = new Area(c, right, w, h);
        return a.has(pos) ? a : new Area(pos, right, 1, 1);
    }

    private Side() {}
}
