package com.roma.kreiatdispatch;

import com.simibubi.create.AllBlocks;
import com.simibubi.create.api.schematic.nbt.PartialSafeNBT;
import com.simibubi.create.content.kinetics.base.IRotate;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import com.simibubi.create.content.trains.track.FakeTrackBlock;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.foundation.utility.BlockHelper;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3d;

public final class PloughEntity extends KineticBlockEntity implements PartialSafeNBT {
    public static final BlockState BARE = AllBlocks.COPYCAT_BASE.getDefaultState();
    private static final String[] NAMES = {"Skin", "Trim"};

    private final BlockState[] looks = {BARE, BARE};
    private final ItemStack[] items = {ItemStack.EMPTY, ItemStack.EMPTY};
    private int turn;
    private boolean work;
    private float out, was;
    int drill = -1, jacks = -1;
    private int drop = Plough.UP;
    private volatile float lift = Plough.UP;
    private boolean fresh = true;

    public PloughEntity(BlockEntityType<?> t, BlockPos pos, BlockState state) {
        super(t, pos, state);
    }

    public BlockState look(int part) {
        return looks[part];
    }

    void dress(int part, BlockState state, ItemStack from) {
        looks[part] = state;
        items[part] = from;
        turn++;
        notifyUpdate();
    }

    ItemStack strip(int part) {
        ItemStack stack = items[part];
        dress(part, BARE, ItemStack.EMPTY);
        return stack;
    }

    void regrouped() {
        turn++;
        crew = null;
        form = null;
        detachKinetics();
        removeSource();
        attachKinetics();
        notifyUpdate();
    }

    void drill(boolean on) {
        drill = on ? 1 : 0;
        changed();
        if (!on) work(false);
    }

    void jacks(int n) {
        jacks = n;
        changed();
    }

    private void changed() {
        turn++;
        form = null;
        notifyUpdate();
    }

    private Plough.Form form;
    private long formed;
    private VoxelShape shape;
    private Plough.Form shaped;
    private float shapedAt;

    public Plough.Form form() {
        if (form == null || level.getGameTime() - formed > 20 || level.getGameTime() < formed) {
            form = Plough.form(level, getBlockPos(), getBlockState());
            formed = level.getGameTime();
        }
        return form;
    }

    VoxelShape shape() {
        Plough.Form f = form();
        float at = Math.round(lift);
        if (shape == null || shaped != f || shapedAt != at) {
            shape = Plough.shape(f, at);
            shaped = f;
            shapedAt = at;
        }
        return shape;
    }

    public float lift() {
        return lift;
    }

    @Override
    public List<BlockPos> addPropagationLocations(IRotate gear, BlockState state, List<BlockPos> all) {
        super.addPropagationLocations(gear, state, all);
        for (BlockPos pos : BlockPos.betweenClosed(getBlockPos().offset(-1, -1, -1), getBlockPos().offset(1, 1, 1))) {
            if (!pos.equals(getBlockPos()) && level.isLoaded(pos) && level.getBlockState(pos) == state
                    && !all.contains(pos)) {
                all.add(pos.immutable());
            }
        }
        return all;
    }

    @Override
    public float propagateRotationTo(KineticBlockEntity to, BlockState from, BlockState other, BlockPos way,
            boolean axis, boolean cogs) {
        return to instanceof PloughEntity && from == other
                && Math.max(Math.max(Math.abs(way.getX()), Math.abs(way.getY())), Math.abs(way.getZ())) == 1 ? 1 : 0;
    }

    private List<BlockPos> crew;

    private void hoist() {
        if (crew == null || level.getGameTime() % 100 == 0) {
            crew = Plough.crew(level, getBlockPos(), getBlockState());
        }
        long me = getBlockPos().asLong();
        for (BlockPos pos : crew) {
            if (pos.asLong() < me) return;
        }
        int want = getSpeed() == 0 ? Plough.UP : ground(), is = drop;
        if (want != Plough.UP && is != Plough.UP && Math.abs(want - is) < 2) want = is;
        boolean any = false;
        for (BlockPos pos : crew) {
            if (level.getBlockEntity(pos) instanceof PloughEntity plough && plough.drop != want) {
                plough.drop = want;
                plough.lift = want;
                plough.notifyUpdate();
                any = true;
            }
        }
        if (any && Math.abs(want - is) > 2) {
            level.playSound(null, getBlockPos(), want == Plough.UP ? SoundEvents.PISTON_CONTRACT
                    : SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, .4f, .7f);
        }
    }

    private int ground() {
        int low = Integer.MAX_VALUE;
        for (BlockPos pos : crew) low = Math.min(low, pos.getY());
        double best = -99;
        Direction side = getBlockState().getValue(Plough.HORIZONTAL_FACING);
        var sub = Sable.HELPER.getContaining(level, getBlockPos()) instanceof ServerSubLevel s ? s : null;
        for (BlockPos pos : crew) {
            if (pos.getY() == low && !level.getBlockState(pos.relative(side)).is(getBlockState().getBlock())) {
                Vector3d v = new Vector3d(pos.getX() + .5 + side.getStepX() * .4, pos.getY(),
                        pos.getZ() + .5 + side.getStepZ() * .4);
                if (sub != null) sub.logicalPose().transformPosition(v);
                for (int k = 0; k < 3; k++) {
                    BlockPos q = BlockPos.containing(v.x, v.y + .3 - k, v.z);
                    BlockState s = level.getBlockState(q);
                    double top;
                    if (s.getBlock() instanceof ITrackBlock || s.getBlock() instanceof FakeTrackBlock) {
                        top = .4;
                    } else {
                        var c = s.getCollisionShape(level, q);
                        if (c.isEmpty()) continue;
                        top = c.max(Direction.Axis.Y);
                    }
                    if (q.getY() + top > v.y + .3) continue;
                    best = Math.max(best, (q.getY() + top - v.y) * 16);
                    break;
                }
            }
        }
        return Math.clamp(Math.round(best + .3), Plough.DOWN, 0);
    }

    void work(boolean on) {
        if (work == on) return;
        work = on;
        if (hasNetwork()) getOrCreateNetwork().updateStressFor(this, calculateStressApplied());
        notifyUpdate();
    }

    public float out(float partial) {
        return was + (out - was) * partial;
    }

    @Override
    public float calculateStressApplied() {
        return lastStressApplied = work ? 4 : 0;
    }

    @Override
    public void tick() {
        super.tick();
        if (level == null) return;
        if (level.isClientSide) {
            was = out;
            out = Math.clamp(out + (work ? .1f : -.1f), 0, 1);
            if (lift != drop) {
                lift = lift < drop ? Math.min(drop, lift + .5f) : Math.max(drop, lift - .5f);
                redraw();
            }
            return;
        }
        if ((level.getGameTime() + Math.floorMod(getBlockPos().getY(), 5)) % 5 == 0) hoist();
        boolean drills = form().drill();
        if (drills) {
            Litter.alive(this);
        } else if (target == null && !work) return;
        if (level.getGameTime() % 4 == 0) {
            Litter.Nose n = drills ? Litter.nose(this) : null;
            BlockPos pos = n == null ? null : Litter.before(n, SHOW);
            if (pos == null || !pos.equals(target)) {
                crack(-1);
                done = 0;
            }
            target = pos;
            idle = pos == null ? idle + 4 : 0;
            if (pos != null || idle > 12) work(pos != null);
            far = pos == null ? 99
                    : (pos.getX() + .5 - n.at().x) * n.way().x + (pos.getZ() + .5 - n.at().z) * n.way().z - 1;
        }
        if (target == null || getSpeed() == 0 || far > REACH) return;
        BlockState state = level.getBlockState(target);
        float hard = state.getDestroySpeed(level, target);
        if (state.isAir() || hard < 0) {
            target = null;
            return;
        }

        // like a Create drill: ten stages, each takes hardness divided by speed
        done += Math.min(1, Math.abs(getSpeed()) / 100 / Math.max(hard, .05f));
        crack((int) done);
        if (level.getGameTime() % 5 == 0) {
            level.playSound(null, target, state.getSoundType(level, target, null).getHitSound(), SoundSource.BLOCKS, .5f, 1);
        }
        if (done < 10) return;
        crack(-1);
        BlockHelper.destroyBlock(level, target, 1);
        target = null;
        done = 0;
    }

    private static final double SHOW = 7, REACH = 2.2;

    private BlockPos target;
    private double far;
    private float done;
    private int idle, crack = -1;

    private void crack(int n) {
        if (n != crack && target != null) level.destroyBlockProgress(getBlockPos().hashCode(), target, n);
        crack = n;
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean client) {
        super.write(tag, registries, client);
        looks(tag);
        for (int i = 0; i < 2; i++) {
            if (!items[i].isEmpty()) tag.put(NAMES[i] + "Item", items[i].save(registries));
        }
        choice(tag);
        tag.putByte("Drop", (byte) drop);
        if (client) {
            tag.putInt("Turn", turn);
            tag.putBoolean("Work", work);
        }
    }

    private void choice(CompoundTag tag) {
        if (drill >= 0) tag.putByte("Drill", (byte) drill);
        if (jacks >= 0) tag.putByte("Jacks", (byte) jacks);
    }

    private void looks(CompoundTag tag) {
        for (int i = 0; i < 2; i++) {
            if (looks[i] != BARE) tag.put(NAMES[i], NbtUtils.writeBlockState(looks[i]));
        }
    }

    @Override
    public void writeSafe(CompoundTag tag, HolderLookup.Provider registries) {
        looks(tag);
        choice(tag);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean client) {
        super.read(tag, registries, client);
        boolean other = false;
        for (int i = 0; i < 2; i++) {
            BlockState state = tag.contains(NAMES[i])
                    ? NbtUtils.readBlockState(blockHolderGetter(), tag.getCompound(NAMES[i])) : BARE;
            if (state.isAir()) state = BARE;
            other |= state != looks[i];
            looks[i] = state;
            items[i] = tag.contains(NAMES[i] + "Item")
                    ? ItemStack.parseOptional(registries, tag.getCompound(NAMES[i] + "Item")) : ItemStack.EMPTY;
        }
        drill = tag.contains("Drill") ? tag.getByte("Drill") : -1;
        jacks = tag.contains("Jacks") ? tag.getByte("Jacks") : -1;
        drop = tag.contains("Drop") ? tag.getByte("Drop") : Plough.UP;
        form = null;
        if (!client || fresh) lift = drop;
        if (!client) return;
        fresh = false;
        work = tag.getBoolean("Work");
        if (turn != tag.getInt("Turn") || other) {
            turn = tag.getInt("Turn");
            redraw();
        }
    }

    private void redraw() {
        if (hasLevel() && level.isClientSide) {
            level.sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), 16);
        }
    }

    @Override
    protected AABB createRenderBoundingBox() {
        return new AABB(getBlockPos()).inflate(1);
    }
}
