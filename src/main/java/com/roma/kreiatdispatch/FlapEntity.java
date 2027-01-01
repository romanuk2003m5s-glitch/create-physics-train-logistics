package com.roma.kreiatdispatch;

import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.ValueBoxTransform;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.INamedIconOptions;
import com.simibubi.create.foundation.blockEntity.behaviour.scrollValue.ScrollOptionBehaviour;
import com.simibubi.create.foundation.gui.AllIcons;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class FlapEntity extends KineticBlockEntity {

    public enum Mode implements INamedIconOptions {
        TIMES(AllIcons.I_VIEW_SCHEDULE), SCHEME(AllIcons.I_SCHEMATIC), GRAPH(AllIcons.I_FOLLOW_DIAGONAL),
                PLACE(AllIcons.I_HOUR_HAND_FIRST), STOCK(AllIcons.I_TOOLBOX), TRAINS(AllIcons.I_CART_ROTATE);

        private final AllIcons icon;

        Mode(AllIcons allIcons) {
            icon = allIcons;
        }

        @Override
        public AllIcons getIcon() {
            return icon;
        }

        @Override
        public String getTranslationKey() {
            return "kreiat_dispatch.flap.mode." + name().toLowerCase(Locale.ROOT);
        }
    }

    private ScrollOptionBehaviour<Mode> mode;
    private boolean known;
    private GlobalPos link;
    private List<Ink> ink = List.of();
    private Side.Area area;
    private long measured;
    public Object screen;

    public FlapEntity(BlockEntityType<?> t, BlockPos pos, BlockState state) {
        super(t, pos, state);
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> l) {
        super.addBehaviours(l);
        mode = new ScrollOptionBehaviour<>(Mode.class, Component.translatable("kreiat_dispatch.flap.mode"), this,
                new ValueBoxTransform.Sided() {

            @Override
            protected Vec3 getSouthLocation() {
                return new Vec3(.5, .5, 12.6 / 16);
            }

            @Override
            protected boolean isSideActive(BlockState state, Direction side) {
                return side == state.getValue(Side.FACING);
            }

            @Override
            public Vec3 getLocalOffset(LevelAccessor l, BlockPos pos, BlockState state) {
                Side.Area a = area();
                Vec3 front = Vec3.atLowerCornerOf(state.getValue(Side.FACING).getNormal());
                return Vec3.atCenterOf(a.corner())
                        .add(Vec3.atCenterOf(a.at(a.w() - 1, a.h() - 1)))
                        .scale(.5)
                        .subtract(Vec3.atLowerCornerOf(pos))
                        .add(front.scale(4.6 / 16));
            }

            @Override
            public boolean testHit(LevelAccessor l, BlockPos pos, BlockState state, Vec3 hit) {
                return hit.distanceTo(getLocalOffset(l, pos, state)) < .4;
            }
        }) {

            @Override
            public boolean bypassesInput(ItemStack stack) {
                return stack.getItem() instanceof FlapItem || super.bypassesInput(stack);
            }
        };
        mode.withCallback(v -> {
            known = true;
            spread(v);
        });
        mode.requiresWrench();
        l.add(mode);
    }

    private void spread(int v) {
        if (level == null || level.isClientSide) return;
        Side.Area a = area();
        for (int x = 0; x < a.w(); x++) {
            for (int y = 0; y < a.h(); y++) {
                if (level.getBlockEntity(a.at(x, y)) instanceof FlapEntity flapEntity) {
                    flapEntity.known = true;
                    if (flapEntity.mode.value != v) {
                        flapEntity.mode.value = v;
                        flapEntity.notifyUpdate();
                    }
                    if (flapEntity.head()) flapEntity.draw();
                }
            }
        }
    }

    public GlobalPos link() {
        return link;
    }

    void link(GlobalPos globalPos) {
        Set<BlockPos> all = new LinkedHashSet<>(List.of(getBlockPos()));
        ArrayDeque<BlockPos> next = new ArrayDeque<>(all);
        while (!next.isEmpty() && all.size() < Side.MOST * Side.MOST) {
            BlockPos pos = next.poll();
            for (Direction side : Direction.values()) {
                if (side.getAxis() != getBlockState().getValue(Side.FACING).getAxis()
                        && Side.same(level, pos.relative(side), getBlockState()) && all.add(pos.relative(side))) {
                    next.add(pos.relative(side));
                }
            }
        }
        for (BlockPos pos : all) {
            if (level.getBlockEntity(pos) instanceof FlapEntity flapEntity) {
                flapEntity.link = globalPos;
                flapEntity.area = null;
                flapEntity.setChanged();
            }
        }
        for (BlockPos pos : all) {
            if (level.getBlockEntity(pos) instanceof FlapEntity flapEntity && flapEntity.head()) {
                flapEntity.draw();
            }
        }
    }

    public Mode mode() {
        return Mode.values()[Math.clamp(mode.value, 0, Mode.values().length - 1)];
    }

    public Side.Area area() {
        if (area == null || Math.abs(level.getGameTime() - measured) > 10) {
            area = Side.area(level, getBlockPos(), getBlockState());
            measured = level.getGameTime();
        }
        return area;
    }

    public int wide() {
        return area().w();
    }

    public int high() {
        return area().h();
    }

    public int fine() {
        return mode() == Mode.SCHEME || mode() == Mode.GRAPH ? 2 : 1;
    }

    public boolean head() {
        return area().corner().equals(getBlockPos());
    }

    public List<Ink> ink() {
        return ink;
    }

    public static CompoundTag sample() {
        String k = "kreiat_dispatch.flap.", e = "kreiat_dispatch.ponder.demo.";
        int w = 120;
        return Ink.save(List.of(Ink.text(Slate.WHITE, 4, 1, 0, w - 46, e + "train"),
                Ink.text(Slate.GREEN, w - 4, 1, 2, 40, k + "min", "2"),
                Ink.text(Slate.AMBER, 4, 17, 0, w - 8, e + "runs"),
                Ink.text(Slate.WHITE, 4, 33, 0, w - 8, e + "second"),
                Ink.text(Slate.GREEN, 4, 49, 0, w - 8, e + "loads")));
    }

    public boolean inner() {
        BlockState state = getBlockState();
        return state.getValue(Side.UP) && state.getValue(Side.DOWN) && state.getValue(Side.LEFT)
                && state.getValue(Side.RIGHT);
    }

    @Override
    public void tick() {
        super.tick();
        if (level.isClientSide) return;

        if (!known) {
            known = true;
            for (Direction side : Direction.values()) {
                if (Side.same(level, getBlockPos().relative(side), getBlockState())
                        && level.getBlockEntity(getBlockPos().relative(side)) instanceof FlapEntity flapEntity
                        && flapEntity.known) {
                    mode.value = flapEntity.mode.value;
                    if (link == null) link = flapEntity.link;
                    notifyUpdate();
                    break;
                }
            }
        }
        if ((level.getGameTime() + Math.floorMod(getBlockPos().asLong(), 20)) % 20 == 0 && getSpeed() != 0
                && !isOverStressed() && head()) {
            draw();
        }
    }

    private void draw() {
        if (getSpeed() == 0) return;
        List<Ink> now = Slate.draw(level, getBlockPos(), mode(), link, (wide() * 32 - 8) * fine(),
                (high() * 32 - 8) * fine());
        if (!now.equals(ink)) {
            ink = now;
            notifyUpdate();
        }
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean client) {
        super.write(tag, registries, client);
        tag.putBoolean("Known", known);
        tag.put("Ink", Ink.save(ink));
        if (link != null) {
            GlobalPos.CODEC.encodeStart(NbtOps.INSTANCE, link).ifSuccess(x -> tag.put("Desk", x));
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean client) {
        super.read(tag, registries, client);
        known = tag.getBoolean("Known");
        ink = Ink.load(tag.getCompound("Ink"));
        link = tag.contains("Desk") ? GlobalPos.CODEC.parse(NbtOps.INSTANCE, tag.get("Desk")).result().orElse(null)
                : null;
    }

    @Override
    protected AABB createRenderBoundingBox() {
        return new AABB(getBlockPos()).inflate(1);
    }

    @Override
    public AABB getRenderBoundingBox() {
        if (level == null || !head()) return super.getRenderBoundingBox();
        Side.Area a = area();
        return AABB.encapsulatingFullBlocks(a.corner(), a.at(a.w() - 1, a.h() - 1));
    }
}
