package com.roma.kreiatdispatch;

import com.lycoris.loconautics.trainphysics.state.SableTrainRegistry;
import com.roma.kreiatdispatch.DispatchData.ShelfRec;
import com.roma.kreiatdispatch.DispatchData.Want;
import com.simibubi.create.AllItems;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.foundation.blockEntity.IMultiBlockEntityContainer;
import dev.ryanhcode.sable.Sable;
import java.util.*;
import kreiat.dispatch.core.Supply.Role;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.fluids.FluidUtil;

public final class Pointer extends Item {
    public static final int LOAD = 0, UNLOAD = 1, FUEL = 2;
    public static final String ALL = Cargo.ALL;
    private static final int NEAR = 96;

    Pointer(Properties properties) {
        super(properties);
    }

    public static int kind(ItemStack stack) {
        return Math.clamp(stack.getOrDefault(KreiatDispatch.KIND.get(), 0), 0, 2);
    }

    public static ItemStack held(Player player) {
        return player.getMainHandItem().getItem() instanceof Pointer ? player.getMainHandItem()
                : player.getOffhandItem().getItem() instanceof Pointer ? player.getOffhandItem() : ItemStack.EMPTY;
    }

    public static boolean wrench(ItemStack stack) {
        return stack.is(AllItems.WRENCH.get());
    }

    static void mode(Player player, int kind) {
        if (kind < 0 || kind > 3) return;
        var hand = player.getMainHandItem().getItem() instanceof Pointer || wrench(player.getMainHandItem())
                ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        ItemStack stack = player.getItemInHand(hand);
        if (!(stack.getItem() instanceof Pointer) && !wrench(stack)) return;
        ItemStack n = stack.transmuteCopy(kind == 3 ? AllItems.WRENCH.get() : KreiatDispatch.POINTER.get(),
                stack.getCount());
        if (kind == 3) {
            n.remove(KreiatDispatch.KIND.get());
        } else {
            n.set(KreiatDispatch.KIND.get(), kind);
        }
        player.setItemInHand(hand, n);
        if (kind < 3 && player instanceof ServerPlayer q) send(q);
    }

    @Override
    public Component getName(ItemStack stack) {
        return Component.translatable("item.kreiat_dispatch.railway_pointer.kind",
                Component.translatable("kreiat_dispatch.pointer.kind." + kind(stack)));
    }

    @Override
    public boolean shouldCauseReequipAnimation(ItemStack stack, ItemStack b, boolean slot) {
        return slot || stack.getItem() != b.getItem();
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        if (context.getPlayer() == null) return InteractionResult.PASS;
        if (context.getPlayer() instanceof ServerPlayer player) {
            click(player, context.getClickedPos(), kind(stack), player.isShiftKeyDown());
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext tooltipContext, List<Component> l,
            TooltipFlag tooltipFlag) {
        l.add(Component.translatable("kreiat_dispatch.pointer.now",
                Component.translatable("kreiat_dispatch.pointer.kind."
                    + kind(stack)).withStyle(ChatFormatting.WHITE)).withStyle(ChatFormatting.GRAY));
    }

    private record Pick(GlobalPos dock, ShelfRec point) {}

    private static final Map<UUID, Pick> PICKS = new HashMap<>();

    static void forget() {
        PICKS.clear();
    }

    private static Pick pick(ServerPlayer player, DispatchData data, int kind) {
        Pick k = PICKS.get(player.getUUID());
        if (k == null || k.dock != null && !k.dock.dimension().equals(player.level().dimension()) || k.point != null
                && (!data.shelves.contains(k.point) || kind(k.point) != kind
                    || !k.point.dimension.equals(player.level().dimension().location().toString()))) {
            PICKS.remove(player.getUUID());
            return null;
        }
        return k;
    }

    private static void click(ServerPlayer player, BlockPos pos, int kind, boolean sneak) {
        ServerLevel level = player.serverLevel();
        DispatchData data = DispatchData.get(player.server);

        // blocks of a wagon live in their own plot of the world; the Sable distance already goes to the wagon itself
        if (Sable.HELPER.getContaining(level, pos) != null) {
            wagon(player, data, level, pos, sneak);
            return;
        }
        BlockEntity be = level.getBlockEntity(pos);
        Pick now = pick(player, data, kind);
        ShelfRec shelf = at(data, level, pos, kind);
        if (sneak) {
            for (int k = 0; shelf == null && k < 3; k++) shelf = at(data, level, pos, k);
            PICKS.remove(player.getUUID());
            if (shelf == null && now == null && be != null && unlearn(data, level, be)) {
                AllSoundEvents.WRENCH_REMOVE.playOnServer(level, pos);
                say(player, "mark_off");
            } else if (shelf == null) {
                say(player, now == null ? "none" : "dropped");
            } else if (mine(player, shelf)) {
                AllSoundEvents.WRENCH_REMOVE.playOnServer(level, pos);
                Component was = title(shelf);
                if (shelf.valves.remove(pos)) {
                    Feed.renew(data);
                    data.setDirty();
                    say(player, "valve_off");
                } else {
                    forget(data, level, shelf, pos);
                    player.displayClientMessage(Component.translatable("kreiat_dispatch.pointer.removed", was), true);
                }
            }
            send(player);
            return;
        }
        if (be != null && (Dock.hatch(be, true) || Dock.hatch(be, false))) {
            hatch(player, data, level, be, kind, now, shelf);
            return;
        }

        if ((now == null || now.point == null && !holds(level, be, kind)) && be != null
                && learn(data, level, be, kind)) {
            hatch(player, data, level, be, kind, null, shelf);
            return;
        }

        Feed.Tap tap = kind == FUEL || holds(level, be, kind) ? null : Feed.tap(level, pos, kind == LOAD);
        if (tap != null) {
            pos = tap.store();
            be = level.isLoaded(pos) ? level.getBlockEntity(pos) : null;
            shelf = at(data, level, pos, kind);
            if (be == null || !Cargo.holds(level, be, false)) {
                say(player, "no_behind");
                return;
            }
        } else if (!holds(level, be, kind)) {
            say(player, kind == FUEL ? "no_tank" : "no_store");
            return;
        }
        BlockPos valve = tap == null || kind != LOAD ? null : tap.valve().immutable();
        if (now == null || now.point == null) {
            if (shelf != null && now == null && (valve == null || shelf.valves.contains(valve))) {
                if (mine(player, shelf)) {
                    PICKS.put(player.getUUID(), new Pick(null, shelf));
                    player.connection.send(menu(player, shelf, pos));
                }
                return;
            }
            if (shelf != null && !mine(player, shelf)) return;
            BlockPos dock = now == null ? null : now.dock.pos();
            boolean fresh = shelf == null, items = tap != null || (dock == null
                    ? !Cargo.holds(level, be, true) || Cargo.holds(level, be, false) && kind != FUEL
                    : both(level.getBlockEntity(dock)) ? Cargo.holds(level, be, false) && kind != FUEL
                    : Dock.hatch(level.getBlockEntity(dock), false));
            if (shelf == null) shelf = create(player, data, level, pos, kind, items, dock);
            if (shelf == null) return;
            if (dock != null) {
                String place = Control.map() == null ? null : Dock.place(level, Control.map(), dock);
                if (place != null) shelf = Stock.move(data, level, shelf, place);
                String wrong = Stock.dock(player.server, data, shelf, level, dock);
                if (wrong != null) {
                    if (fresh) data.remove(shelf);
                    err(player, wrong);
                    send(player);
                    return;
                }
            }
            if (valve != null) shelf.valves.add(valve);
        } else {
            shelf = now.point;
            if (!mine(player, shelf)) return;
            BlockPos root = root(level, pos);
            boolean has = shelf.blocks.stream().anyMatch(b -> root(level, b).equals(root));
            if (valve != null && shelf.valves.contains(valve)) {
                shelf.valves.remove(valve);
            } else if (has && valve == null) {
                Component was = title(shelf);
                BlockPos dock = shelf.dock;
                forget(data, level, shelf, pos);
                if (!data.shelves.contains(shelf)) {
                    PICKS.remove(player.getUUID());
                    if (dock != null) {
                        PICKS.put(player.getUUID(), new Pick(GlobalPos.of(level.dimension(), dock), null));
                    }
                    AllSoundEvents.WRENCH_REMOVE.playOnServer(level, pos);
                    player.displayClientMessage(Component.translatable("kreiat_dispatch.pointer.removed", was), true);
                    send(player);
                    return;
                }
            } else {
                if (!has) {
                    if (!(shelf.items() ? Cargo.holds(level, be, false) || Feed.net(be) != null
                            : Cargo.holds(level, be, true))) {
                        say(player, shelf.items() ? "no_store" : "no_tank");
                        return;
                    }
                    if (!free(player, data, level, pos, shelf)) return;
                    shelf.blocks.add(pos.immutable());
                }
                if (valve != null) shelf.valves.add(valve);
            }
        }
        Stock.look(player.server, data, shelf);
        Feed.renew(data);
        PICKS.put(player.getUUID(), new Pick(null, shelf));
        data.setDirty();
        AllSoundEvents.WRENCH_ROTATE.playOnServer(level, pos);
        tell(player, shelf);
        send(player);
    }

    private static boolean both(BlockEntity be) {
        return be != null && Dock.hatch(be, true) && Dock.hatch(be, false);
    }

    private static void wagon(ServerPlayer player, DispatchData data, ServerLevel level, BlockPos pos, boolean sneak) {
        var sub = Sable.HELPER.getContaining(level, pos);
        var car = sub == null ? null : SableTrainRegistry.bySubLevel(sub.getUniqueId());
        if (car == null || level.getBlockState(pos).isAir()) {
            say(player, "wagon");
            return;
        }
        UUID o = Fleet.owner(data, car.id());
        if (o != null && !o.equals(player.getUUID()) && !player.hasPermissions(2)) {
            say(player, "alien", Fleet.ownerName(data, car.id()));
            return;
        }
        boolean on = Dock.mark(data, car, sub, pos, sneak);
        (on ? AllSoundEvents.WRENCH_ROTATE : AllSoundEvents.WRENCH_REMOVE).playOnServer(level, player.blockPosition());
        player.displayClientMessage(on
                ? Component.translatable("kreiat_dispatch.pointer.mark", level.getBlockState(pos).getBlock().getName())
                : Component.translatable("kreiat_dispatch.pointer.mark_off"), true);
        send(player);
    }

    private static boolean learn(DispatchData data, ServerLevel level, BlockEntity be, int kind) {
        BlockPos pos = be.getBlockPos();
        boolean door = Cargo.mirror(level, be, true) || Cargo.mirror(level, be, false);
        if (!door && (Cargo.holds(level, be, true) || Cargo.holds(level, be, false)) || Feed.net(be) != null
                || kind != FUEL && Feed.tap(level, pos, kind == LOAD) != null) {
            return false;
        }
        if (Control.map() == null || Dock.place(level, Control.map(), pos) == null
                || at(data, level, pos, kind) != null) {
            return false;
        }
        var id = BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock());
        boolean flows = Dock.passes(be, true) || Dock.passes(be, false);
        if (flows && !id.getNamespace().equals("minecraft") && !id.getNamespace().equals("create")) {
            data.ports.add(id.toString());
        } else if (flows) {
            data.spots.add(GlobalPos.of(level.dimension(), pos.immutable()));
        } else {
            return false;
        }
        Dock.renew();
        data.setDirty();
        return true;
    }

    private static boolean unlearn(DispatchData data, ServerLevel level, BlockEntity be) {
        boolean r = data.spots.remove(GlobalPos.of(level.dimension(),
                be.getBlockPos())) | data.ports.remove(BuiltInRegistries.BLOCK.getKey(be.getBlockState().getBlock()).toString());
        if (r) {
            Dock.renew();
            data.setDirty();
        }
        return r;
    }

    private static void hatch(ServerPlayer player, DispatchData data, ServerLevel level, BlockEntity be, int kind,
            Pick now, ShelfRec shelf) {
        BlockPos pos = be.getBlockPos();
        if (kind == FUEL && !Dock.hatch(be, true)) {
            say(player, "no_tank");
            return;
        }
        ShelfRec y = now == null ? null : now.point;
        if (y != null && y != shelf && y.dock == null && Dock.hatch(be, !y.items())) {
            String place = Control.map() == null ? null : Dock.place(level, Control.map(), pos);
            if (place != null) y = Stock.move(data, level, y, place);
            String wrong = Stock.dock(player.server, data, y, level, pos);
            if (wrong != null) {
                PICKS.put(player.getUUID(), new Pick(null, y));
                err(player, wrong);
                return;
            }
            Stock.look(player.server, data, y);
            shelf = y;
        }
        if (shelf != null) {
            if (!mine(player, shelf)) return;
            PICKS.put(player.getUUID(), new Pick(null, shelf));
            player.connection.send(menu(player, shelf, pos));
            send(player);
            return;
        }
        if (Control.map() != null && Dock.place(level, Control.map(), pos) == null) {
            say(player, "far_hatch");
            return;
        }
        PICKS.put(player.getUUID(), new Pick(GlobalPos.of(level.dimension(), pos.immutable()), null));
        AllSoundEvents.WRENCH_ROTATE.playOnServer(level, pos);
        player.displayClientMessage(Component.translatable("kreiat_dispatch.pointer.first."
                + (kind == FUEL || Dock.hatch(be, true) && !both(be) ? "tank" : kind)), true);
        send(player);
    }

    private static void err(ServerPlayer player, String wrong) {
        player.displayClientMessage(Component.translatable("kreiat_dispatch.err."
                + wrong).withStyle(ChatFormatting.GOLD), true);
    }

    private static void tell(ServerPlayer player, ShelfRec x) {
        MutableComponent text = Component.translatable("kreiat_dispatch.pointer.set", title(x));
        if (x.dock != null && x.items() && x.shelf.role == Role.SOURCE) {
            text.append(Component.translatable("kreiat_dispatch.pointer.then").withStyle(ChatFormatting.GRAY));
        }
        if (x.dock == null) {
            text.append(Component.translatable(Control.map() == null ? "kreiat_dispatch.pointer.later"
                    : "kreiat_dispatch.pointer.no_dock").withStyle(ChatFormatting.GOLD));
        }
        player.displayClientMessage(text, true);
    }

    private static void say(ServerPlayer player, String key, Object... a) {
        player.displayClientMessage(Component.translatable("kreiat_dispatch.pointer." + key,
                a).withStyle(ChatFormatting.GOLD), true);
    }

    private static boolean mine(ServerPlayer player, ShelfRec shelf) {
        if (Commands.owns(player, shelf)) return true;
        player.displayClientMessage(Component.translatable("kreiat_dispatch.err.not_yours_point",
                shelf.ownerName).withStyle(ChatFormatting.GOLD), true);
        return false;
    }

    private static ShelfRec create(ServerPlayer player, DispatchData data, ServerLevel level, BlockPos pos, int kind,
            boolean items, BlockPos dock) {
        String place = dock == null || Control.map() == null ? null : Dock.place(level, Control.map(), dock);
        if (place == null) {
            List<String> near = Service.near(Vec3.atCenterOf(dock == null ? pos : dock), NEAR);

            if (near.isEmpty() && Control.map() != null) near = Service.near(Vec3.atCenterOf(pos), 1e6);
            if (near.isEmpty()) {
                say(player, Control.map() == null ? "no_map" : "no_station");
                return null;
            }
            place = near.get(0);
        }
        if (items && kind != FUEL) {
            if (!Cargo.holds(level, level.getBlockEntity(pos), false) && Feed.net(level.getBlockEntity(pos)) == null) {
                say(player, "no_store");
                return null;
            }
            return put(player, data, level, pos, kind, place, Cargo.ALL, -1);
        }
        if (!Cargo.holds(level, level.getBlockEntity(pos), true)) {
            say(player, "no_tank");
            return null;
        }
        List<String> goods = goods(level, List.of(pos));
        String good = goods.isEmpty() ? null : goods.get(0);
        if (good == null) {
            var f = FluidUtil.getFluidContained(player.getOffhandItem()).orElse(null);
            if (f == null) {
                say(player, "empty_tank");
                return null;
            }
            good = "fluid:" + BuiltInRegistries.FLUID.getKey(f.getFluid());
        }
        return put(player, data, level, pos, kind, place, good, -1);
    }

    private static boolean free(ServerPlayer player, DispatchData data, ServerLevel level, BlockPos pos, Role role,
            ShelfRec self) {
        if (Feed.net(level.getBlockEntity(pos)) != null) return true;
        BlockPos root = root(level, pos);
        for (ShelfRec y : List.copyOf(data.shelves)) {
            if (y != self && y.head == null && !y.fuel && y.shelf.role != role
                    && y.dimension.equals(level.dimension().location().toString())
                    && y.blocks.stream().anyMatch(b -> root(level, b).equals(root))) {
                if (!mine(player, y)) return false;
                forget(data, level, y, pos);
            }
        }
        return true;
    }

    private static boolean free(ServerPlayer player, DispatchData data, ServerLevel level, BlockPos pos, ShelfRec x) {
        return x.fuel || free(player, data, level, pos, x.shelf.role, x);
    }

    private static ShelfRec put(ServerPlayer player, DispatchData data, ServerLevel level, BlockPos pos, int kind,
            String place, String good, long target) {
        Role role = kind == LOAD ? Role.SOURCE : Role.STORE;
        UUID owner = player.getUUID();
        boolean items = good.startsWith("item:");
        ShelfRec was = items ? null : data.shelf(place, good, owner, kind == FUEL, null);
        BlockPos root = root(level, pos);
        if (was != null && was.shelf.role != role && was.blocks.stream().anyMatch(b -> !root(level, b).equals(root))) {
            say(player, "both", place, Stock.name(good), kindName(kind(was)));
            return null;
        }
        if (kind != FUEL && !free(player, data, level, pos, role, null)) return null;
        was = items ? null : data.shelf(place, good, owner, kind == FUEL, null);
        boolean full = target < 0 && (was == null || was.shelf.target >= was.shelf.have + was.shelf.room);
        String wrong = Stock.add(player.server, data, level, pos, place, good, owner, player.getScoreboardName(), role,
                kind == LOAD ? 0 : target >= 0 ? target : was == null ? 0 : was.shelf.target, kind == FUEL);
        if (wrong != null) {
            err(player, wrong);
            return null;
        }
        ShelfRec x = items ? at(data, level, pos, kind) : data.shelf(place, good, owner, kind == FUEL, role);
        if (x != null && kind != LOAD && full) x.shelf.target = x.shelf.have + x.shelf.room;
        data.setDirty();
        return x;
    }

    static int kind(ShelfRec x) {
        return x.fuel ? FUEL : x.shelf.role == Role.SOURCE ? LOAD : UNLOAD;
    }

    private static Component kindName(int k) {
        return Component.translatable("kreiat_dispatch.pointer.kind." + k);
    }

    private static final int[] COLORS = {0xF0953C, 0x5AA0EC, 0x55C078};

    public static int color(int kind) {
        return COLORS[Math.clamp(kind, 0, 2)];
    }

    private static Component title(ShelfRec x) {
        return kindName(kind(x))
                .copy()
                .withStyle(s -> s.withColor(color(kind(x))))
                .append(Component.literal(" «" + x.shelf.place + "», ")
                    .append(goods(x))
                    .withStyle(ChatFormatting.WHITE));
    }

    private static boolean holds(Level level, BlockEntity be, int kind) {
        return be != null
                && (Cargo.holds(level, be, true) || kind != FUEL && Feed.net(be) != null
                    || kind != FUEL && Cargo.holds(level, be, false));
    }

    static BlockPos root(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) return pos;
        if (level.getBlockEntity(pos) instanceof IMultiBlockEntityContainer m && m.getController() != null) {
            return m.getController();
        }
        var s = level.getBlockState(pos);
        if (s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) == ChestType.RIGHT) {
            return pos.relative(ChestBlock.getConnectedDirection(s));
        }
        return pos;
    }

    private static BlockPos[] box(Level level, BlockPos pos) {
        BlockPos a = root(level, pos);
        if (level.isLoaded(a) && level.getBlockEntity(a) instanceof IMultiBlockEntityContainer m) {
            int w = Math.max(1, m.getWidth()) - 1, h = Math.max(1, m.getHeight()) - 1;
            var axis = m.getMainConnectionAxis();
            return new BlockPos[] {a, axis == Direction.Axis.Y ? a.offset(w, h, w) : axis == Direction.Axis.X
                    ? a.offset(h, w, w) : a.offset(w, w, h)};
        }
        var s = level.getBlockState(a);
        return new BlockPos[] {a, s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE
                ? a.relative(ChestBlock.getConnectedDirection(s)) : a};
    }

    private static ShelfRec at(DispatchData data, ServerLevel level, BlockPos pos, int kind) {
        BlockPos root = root(level, pos);
        for (ShelfRec shelf : data.shelves) {
            if (shelf.head == null && kind(shelf) == kind
                    && shelf.dimension.equals(level.dimension().location().toString())) {
                if (pos.equals(shelf.dock) || shelf.valves.contains(pos)) return shelf;
                for (BlockPos b : shelf.blocks) {
                    if (root(level, b).equals(root)) return shelf;
                }
            }
        }
        return null;
    }

    private static void forget(DispatchData data, ServerLevel level, ShelfRec shelf, BlockPos pos) {
        BlockPos root = root(level, pos);
        if (!pos.equals(shelf.dock)) {
            shelf.blocks.removeIf(b -> root(level, b).equals(root));
        } else {
            shelf.blocks.clear();
        }
        if (shelf.blocks.isEmpty()) {
            data.remove(shelf);
        } else {
            shelf.missing = false;
        }
        Feed.renew(data);
        data.setDirty();
    }

    private static List<String> goods(ServerLevel level, List<BlockPos> blocks) {
        List<BlockEntity> all = new ArrayList<>();
        for (BlockPos pos : blocks) {
            if (level.isLoaded(pos) && level.getBlockEntity(pos) != null) {
                all.add(level.getBlockEntity(pos));
            }
        }
        Cargo.Content c = Feed.content(level, all);
        List<String> r = new ArrayList<>();
        if (c != null) {
            c.goods()
                    .entrySet()
                    .stream()
                    .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                    .forEach(e -> r.add(e.getKey()));
        }
        return r;
    }

    private static Packet<?> menu(ServerPlayer player, ShelfRec x, BlockPos pos) {
        ServerLevel level = player.serverLevel();
        DispatchData data = DispatchData.get(player.server);
        List<String> places = Service.near(Vec3.atCenterOf(x.dock == null ? pos : x.dock), 1e6);
        places.remove(x.shelf.place);
        places.add(0, x.shelf.place);
        List<Wire.Row> list = new ArrayList<>();
        for (Want want : x.list) {
            long have = 0;
            for (ShelfRec y : data.goods(x)) {
                if (Feed.fits(level, want.item, Stock.icon(y.shelf.good))) have += y.shelf.have;
            }
            list.add(new Wire.Row(want.item, want.target, have));
        }
        List<ItemStack> inside = new ArrayList<>();
        if (x.items()) {
            for (String g : goods(level, x.blocks)) {
                if (g.startsWith("item:") && inside.size() < Wire.ROWS) inside.add(Stock.icon(g));
            }
        }
        List<BlockEntity> all = new ArrayList<>();
        for (BlockPos b : x.blocks) {
            if (level.isLoaded(b) && level.getBlockEntity(b) != null) all.add(level.getBlockEntity(b));
        }
        Cargo.Content c = x.items() ? Feed.content(level, all) : null;
        return new ClientboundCustomPayloadPacket(new Wire.Menu(pos, kind(x), x.shelf.good, x.shelf.target,
                x.shelf.have, x.shelf.have + x.shelf.room, places.size() > 40 ? places.subList(0, 40) : places, list,
                inside, c == null ? Feed.FAR.slots() : c.slots(), note(data, x)));
    }

    private static boolean known(String good) {
        var id = ResourceLocation.tryParse(good.substring(good.indexOf(':') + 1));
        return id != null && good.startsWith("fluid:") && BuiltInRegistries.FLUID.containsKey(id);
    }

    static void change(ServerPlayer player, Wire.Point point) {
        ServerLevel level = player.serverLevel();
        DispatchData data = DispatchData.get(player.server);
        if (!level.isLoaded(point.at()) || player.distanceToSqr(point.at().getCenter()) > 32 * 32 || point.kind() < 0
                || point.kind() > 2) {
            return;
        }
        ShelfRec x = at(data, level, point.at(), point.kind());
        if (x == null || !mine(player, x)) return;
        if (point.action().equals("remove")) {
            data.remove(x);
            Feed.renew(data);
            AllSoundEvents.WRENCH_REMOVE.playOnServer(level, point.at());
            player.displayClientMessage(Component.translatable("kreiat_dispatch.pointer.removed", title(x)), true);
            send(player);
            return;
        }
        long target = Math.clamp(point.target(), 0, 1_000_000_000L);
        if (x.items()) {
            if (!Service.stationExists(point.place()) || point.list().size() > Wire.ROWS) return;
            BlockPos dock = x.dockSet ? x.dock : null;
            boolean moved = !point.place().equals(x.shelf.place);
            x = Stock.move(data, level, x, point.place());
            x.list.clear();
            for (Wire.Row row : point.list()) {
                if (!row.item().isEmpty()) {
                    x.list.add(new Want(row.item(), point.kind() == LOAD ? 0
                            : Math.clamp(row.target(), 1, 1_000_000_000L)));
                }
            }
            if (moved) {
                if (dock == null || Stock.dock(player.server, data, x, level, dock) != null) {
                    x.dock = Dock.find(level, Control.map(), x);
                }
            }
            if (point.kind() != LOAD && target > 0) x.shelf.target = target;
            x.blockedUntil = 0;
            for (ShelfRec y : data.goods(x)) y.blockedUntil = 0;
            Stock.look(player.server, data, x);
            Feed.renew(data);
        } else if (!point.place().equals(x.shelf.place) || !point.good().equals(x.shelf.good)) {
            if (!known(point.good()) || !Service.stationExists(point.place())) return;
            ShelfRec there = data.shelf(point.place(), point.good(), player.getUUID(), point.kind() == FUEL, null);
            if (there != null && there != x && kind(there) != point.kind()) {
                say(player, "both", point.place(), Stock.name(point.good()), kindName(kind(there)));
                return;
            }
            List<BlockPos> blocks = List.copyOf(x.blocks);
            BlockPos dock = x.dockSet ? x.dock : null;
            data.shelves.remove(x);
            ShelfRec n = null;
            for (BlockPos pos : blocks) {
                ShelfRec q = put(player, data, level, pos, point.kind(), point.place(), point.good(), target);
                if (q != null) n = q;
            }
            if (n == null) {
                data.shelves.add(x);
                data.setDirty();
                return;
            }
            x = n;
            if (dock != null) Stock.dock(player.server, data, x, level, dock);
        }
        if (point.kind() != LOAD && target > 0) x.shelf.target = target;
        if (x.dock == null) {
            PICKS.put(player.getUUID(), new Pick(null, x));
        } else {
            PICKS.remove(player.getUUID());
        }
        data.setDirty();
        AllSoundEvents.WRENCH_ROTATE.playOnServer(level, point.at());
        tell(player, x);
        send(player);
    }

    private static Component note(DispatchData data, ShelfRec x) {
        if (x.dock == null) {
            return Component.translatable("kreiat_dispatch.pointer.need_dock").withStyle(ChatFormatting.GOLD);
        }
        ShelfRec bad = x.problem.isEmpty() ? null : x;
        for (ShelfRec y : data.goods(x)) {
            if (bad == null && !y.problem.isEmpty()) bad = y;
        }
        if (bad == null) return Component.empty();
        if (bad.problem.equals("nosource")) {
            return Component.translatable("kreiat_dispatch.pointer.nosource",
                    Stock.name(bad.shelf.good)).withStyle(ChatFormatting.GOLD);
        }
        return Component.translatable("kreiat_dispatch.pointer.problem",
                Commands.trouble(bad)).withStyle(ChatFormatting.GOLD);
    }

    static Component goods(ShelfRec x) {
        if (!x.items() || x.head != null || x.list.isEmpty()) return Stock.name(x.shelf.good);
        MutableComponent text = Component.empty();
        for (int i = 0; i < Math.min(2, x.list.size()); i++) {
            text.append(i == 0 ? "" : ", ").append(x.list.get(i).item.getHoverName());
        }
        return x.list.size() <= 2 ? text : Component.translatable("kreiat_dispatch.good.more", text, x.list.size() - 2);
    }

    static void tick(MinecraftServer server) {
        if (Service.now % 10 == 0) {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (!held(player).isEmpty()) {
                    send(player);
                } else {
                    PICKS.remove(player.getUUID());
                }
            }
        }
    }

    private static void send(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        List<Wire.Spot> r = new ArrayList<>();
        DispatchData data = DispatchData.get(player.server);
        for (ShelfRec x : data.shelves) {
            if (x.head == null && x.dimension.equals(level.dimension().location().toString())
                    && Commands.owns(player, x) && !x.blocks.isEmpty()
                    && x.blocks.get(0).distSqr(player.blockPosition()) < 128 * 128) {
                List<BlockPos> boxes = new ArrayList<>();
                for (BlockPos b : x.blocks) {
                    if (level.isLoaded(b)) {
                        BlockPos[] q = box(level, b);
                        boxes.add(q[0]);
                        boxes.add(q[1]);
                    }
                }
                List<Component> l = new ArrayList<>();
                l.add(kindName(kind(x))
                        .copy()
                        .withStyle(c -> c.withColor(color(kind(x))))
                        .append(Component.literal(" «" + x.shelf.place + "»").withStyle(ChatFormatting.WHITE)));
                if (x.shelf.role == Role.STORE && !x.list.isEmpty()) {
                    for (ShelfRec y : data.goods(x).stream().limit(9).toList()) {
                        l.add(Component.translatable("kreiat_dispatch.pointer.keeps", Stock.name(y.shelf.good),
                                y.shelf.have, y.shelf.target).withStyle(ChatFormatting.GRAY));
                    }
                } else {
                    l.add(Component.translatable(x.shelf.role == Role.SOURCE ? "kreiat_dispatch.pointer.has"
                            : "kreiat_dispatch.pointer.keeps", goods(x), Stock.amount(x.shelf.good, x.shelf.have),
                                Stock.amount(x.shelf.good, x.shelf.target)).withStyle(ChatFormatting.GRAY));
                }

                if (!note(data, x).getString().isEmpty()) l.add(note(data, x));
                r.add(new Wire.Spot(kind(x), boxes, List.copyOf(x.valves), Optional.ofNullable(x.dock), l));
            }
        }

        for (var t : SableTrainRegistry.all()) {
            if (t.isGhost() || t.car() == null || t.level() != level) continue;
            var a = t.car().carriage().leadingPos();
            if (a != null && a.distanceToSqr(player.position()) < 128 * 128) {
                for (BlockPos m : Dock.marks(t)) {
                    r.add(new Wire.Spot(0, List.of(), List.of(), Optional.of(m),
                            List.of(Component.translatable("kreiat_dispatch.pointer.contact"))));
                }
            }
        }
        player.connection.send(new ClientboundCustomPayloadPacket(new Wire.Spots(r,
                Optional.ofNullable(PICKS.get(player.getUUID())).map(k -> k.dock != null ? k.dock.pos()
                    : k.point.dock != null ? k.point.dock : k.point.blocks.isEmpty() ? null : k.point.blocks.get(0)))));
    }

    static void broken(MinecraftServer server, DispatchData data) {
        if (Service.now % 20 != 0) return;
        for (ShelfRec x : List.copyOf(data.shelves)) {
            if (x.head == null) {
                ServerLevel level =
                        server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(x.dimension)));
                if (level == null) continue;
                for (BlockPos pos : List.copyOf(x.blocks)) {
                    if (!level.isLoaded(pos)) continue;
                    BlockEntity be = level.getBlockEntity(pos);
                    if (be != null && holds(level, be, UNLOAD)) {
                        x.lost.remove(pos);
                        if (be instanceof IMultiBlockEntityContainer m && Math.max(m.getWidth(), m.getHeight()) > 1
                                || be instanceof IMultiBlockEntityContainer q && !q.isController()) {
                            x.big.add(pos);
                        } else {
                            x.big.remove(pos);
                        }
                        continue;
                    }
                    if (x.big.contains(pos)) {
                        for (Direction side : Direction.values()) {
                            BlockPos at = pos.relative(side);
                            if (!level.isLoaded(at) || !(level.getBlockEntity(at) instanceof IMultiBlockEntityContainer)
                                    || !holds(level, level.getBlockEntity(at), UNLOAD)) {
                                continue;
                            }
                            x.blocks.set(x.blocks.indexOf(pos), at);
                            x.big.add(at);
                            data.setDirty();
                            break;
                        }
                    }
                    if (!x.blocks.contains(pos) || x.lost.merge(pos, 1, Integer::sum) < 3) continue;
                    x.blocks.remove(pos);
                    x.lost.remove(pos);
                    data.setDirty();
                }
                if (x.valves.removeIf(v -> level.isLoaded(v) && Feed.tap(level, v, true) == null)) {
                    Feed.renew(data);
                    data.setDirty();
                }
                if (!x.blocks.isEmpty()) continue;
                data.remove(x);
                Feed.renew(data);
                Service.LOG.info("Point '{}' {}: its storage was broken, removed", x.shelf.place, x.shelf.good);
                ServerPlayer player = server.getPlayerList().getPlayer(UUID.fromString(x.shelf.owner));
                if (player != null) {
                    player.displayClientMessage(Component.translatable("kreiat_dispatch.pointer.broken", title(x)),
                            true);
                }
            }
        }
    }
}
