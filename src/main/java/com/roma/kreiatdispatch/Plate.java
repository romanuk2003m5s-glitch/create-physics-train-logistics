package com.roma.kreiatdispatch;

import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.equipment.wrench.IWrenchable;
import com.simibubi.create.foundation.block.IBE;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class Plate extends HorizontalDirectionalBlock implements IWrenchable, IBE<Plate.Entity> {
    private static final MapCodec<Plate> CODEC = simpleCodec(Plate::new);
    static final BooleanProperty POSTS = BooleanProperty.create("posts");
    private static final VoxelShape Z = box(0, 0, 5, 16, 16, 11), X = box(5, 0, 0, 11, 16, 16);

    public Plate(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState()
                .setValue(FACING, Direction.NORTH)
                .setValue(Side.LEFT, false)
                .setValue(Side.RIGHT, false)
                .setValue(POSTS, false));
    }

    @Override
    protected MapCodec<Plate> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        b.add(FACING, Side.LEFT, Side.RIGHT, POSTS);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext c) {
        return posts(c.getLevel(), c.getClickedPos(), Side.place(c, this));
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction side, BlockState o, LevelAccessor level, BlockPos pos,
            BlockPos q) {
        return posts(level, pos, Side.join(level, pos, state));
    }

    @Override
    public BlockState updateAfterWrenched(BlockState state, UseOnContext context) {
        return posts(context.getLevel(), context.getClickedPos(),
                Side.join(context.getLevel(), context.getClickedPos(), state));
    }

    private static BlockState posts(LevelReader level, BlockPos pos, BlockState state) {
        BlockPos g = pos.below(2);
        return state.setValue(POSTS, level.getBlockState(pos.below()).canBeReplaced()
                && level.getBlockState(g).isFaceSturdy(level, g, Direction.UP, SupportType.CENTER));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext c) {
        return state.getValue(FACING).getAxis() == Direction.Axis.Z ? Z : X;
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    public Class<Entity> getBlockEntityClass() {
        return Entity.class;
    }

    @Override
    public BlockEntityType<? extends Entity> getBlockEntityType() {
        return KreiatDispatch.PLATE_ENTITY.get();
    }

    public static final class Held extends BlockItem {

        public Held(Block block, Item.Properties properties) {
            super(block, properties);
        }

        @Override
        public BlockPlaceContext updatePlacementContext(BlockPlaceContext c) {
            BlockPos pos = c.getClickedPos().above();
            var hit = c.getLevel().getBlockState(c.getClickedPos().below());
            if (c.getClickedFace() != Direction.UP || hit.is(getBlock())
                    || c.getPlayer() != null && c.getPlayer().isShiftKeyDown()
                    || !c.getLevel().getBlockState(pos).canBeReplaced()) {
                return c;
            }
            return BlockPlaceContext.at(c, pos, Direction.UP);
        }
    }

    public static final class Entity extends SmartBlockEntity {
        private String name = "";

        public Entity(BlockEntityType<?> t, BlockPos pos, BlockState state) {
            super(t, pos, state);
            setLazyTickRate(40);
        }

        @Override
        public void addBehaviours(List<BlockEntityBehaviour> l) {}

        @Override
        public void initialize() {
            super.initialize();
            lazyTick();
        }

        @Override
        public void lazyTick() {
            super.lazyTick();
            if (level.isClientSide) return;
            String n = Slate.station(level, getBlockPos());

            if (n != null && !n.equals(name)) {
                name = n;
                notifyUpdate();
            }
        }

        public String name() {
            return name;
        }

        public Side.Area area() {
            return Side.area(level, getBlockPos(), getBlockState());
        }

        @Override
        protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean client) {
            super.write(tag, registries, client);
            tag.putString("Name", name);
        }

        @Override
        protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean client) {
            super.read(tag, registries, client);
            name = tag.getString("Name");
        }

        @Override
        public AABB getRenderBoundingBox() {
            if (level == null) return super.getRenderBoundingBox();
            Side.Area a = area();
            return AABB.encapsulatingFullBlocks(a.corner(), a.at(a.w() - 1, 0));
        }
    }
}
