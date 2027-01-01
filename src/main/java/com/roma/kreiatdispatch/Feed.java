package com.roma.kreiatdispatch;

import com.roma.kreiatdispatch.DispatchData.*;
import com.simibubi.create.Create;
import com.simibubi.create.content.logistics.BigItemStack;
import com.simibubi.create.content.logistics.chute.AbstractChuteBlock;
import com.simibubi.create.content.logistics.filter.FilterItem;
import com.simibubi.create.content.logistics.filter.FilterItemStack;
import com.simibubi.create.content.logistics.funnel.AbstractFunnelBlock;
import com.simibubi.create.content.logistics.packager.PackagerBlock;
import com.simibubi.create.content.logistics.packagerLink.LogisticallyLinkedBehaviour;
import com.simibubi.create.content.logistics.packagerLink.PackagerLinkBlockEntity;
import com.simibubi.create.content.logistics.stockTicker.PackageOrderWithCrafts;
import com.simibubi.create.content.logistics.stockTicker.StockCheckingBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import com.simibubi.create.foundation.blockEntity.behaviour.inventory.VersionedInventoryTrackerBehaviour;
import com.simibubi.create.foundation.item.ItemHelper.ExtractionCountMode;
import java.util.*;
import java.util.function.Predicate;
import kreiat.dispatch.core.Supply.Role;
import kreiat.dispatch.core.Supply.Shelf;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Items near a station: what may be taken, how many there are and when to let them out of the storage.
 */
public final class Feed {

    private Feed() {}

    static String key(ItemStack stack) {
        return "item:" + BuiltInRegistries.ITEM.getKey(stack.getItem());
    }

    static boolean filter(ItemStack stack) {
        return stack.getItem() instanceof FilterItem;
    }

    static boolean fits(Level level, ItemStack row, ItemStack stack) {
        return filter(row) ? FilterItemStack.of(row).test(level, stack) : row.is(stack.getItem());
    }

    static boolean takes(Level level, ShelfRec shelf, ItemStack stack) {
        if (shelf.list.isEmpty()) return true;
        for (Want want : shelf.list) {
            if (fits(level, want.item, stack)) return true;
        }
        return false;
    }

    private static boolean takes(Level level, ShelfRec shelf, String good) {
        return shelf.list.isEmpty() || takes(level, shelf, Stock.icon(good));
    }

    static boolean offered(DispatchData data, ShelfRec x) {
        Level level = Service.level(x.dimension);
        for (ShelfRec y : data.shelves) {
            if (level == null || y.head == null && y.items() && y.shelf.role == Role.SOURCE
                    && y.shelf.owner.equals(x.shelf.owner) && !y.shelf.place.equals(x.shelf.place)
                    && takes(level, y, x.shelf.good)) {
                return true;
            }
        }
        return false;
    }

    static long offers(Level level, ShelfRec shelf, Cargo.Content content) {
        long n = 0;
        for (var e : content.goods().entrySet()) {
            if (e.getKey().startsWith("item:") && takes(level, shelf, e.getKey())) n += e.getValue();
        }
        return n;
    }

    private static final int MANY = 40;

    static void split(DispatchData data, ServerLevel level, ShelfRec x, Cargo.Content content, long now) {
        Map<String, Long> want = new LinkedHashMap<>();
        if (x.shelf.role == Role.SOURCE) {
            content.goods()
                    .entrySet()
                    .stream()
                    .filter(e -> e.getKey().startsWith("item:") && takes(level, x, e.getKey()))
                    .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                    .limit(MANY)
                    .forEach(e -> want.put(e.getKey(), 0L));
        } else {
            for (Want w : x.list) {
                if (!filter(w.item)) want.put(key(w.item), w.target);
            }

            Set<String> known = new TreeSet<>();
            for (String g : content.goods().keySet()) {
                if (g.startsWith("item:")) known.add(g);
            }
            for (ShelfRec y : data.shelves) {
                if (y.head != null && y.shelf.role == Role.SOURCE && y.shelf.owner.equals(x.shelf.owner)
                        && !y.shelf.place.equals(x.shelf.place)) {
                    known.add(y.shelf.good);
                }
            }
            for (Want w : x.list) {
                if (filter(w.item)) {
                    for (String g : known) {
                        if (want.size() < MANY && !want.containsKey(g) && fits(level, w.item, Stock.icon(g))) {
                            want.put(g, w.target);
                        }
                    }
                }
            }
        }
        for (ShelfRec y : data.goods(x)) {
            boolean keep = want.containsKey(y.shelf.good) || x.shelf.role == Role.SOURCE
                    && takes(level, x, y.shelf.good)
                    && (used(data, y)
                        || x.list.stream().anyMatch(w -> !filter(w.item) && key(w.item).equals(y.shelf.good)));
            if (keep) {
                want.putIfAbsent(y.shelf.good, 0L);
            } else {
                data.shelves.remove(y);
            }
        }
        for (var e : want.entrySet()) {
            ShelfRec y = null;
            for (ShelfRec q : data.shelves) {
                if (q.head == x && q.shelf.good.equals(e.getKey())) y = q;
            }
            if (y == null) {
                data.shelves.add(y =
                        new ShelfRec(new Shelf(x.shelf.place, e.getKey(), x.shelf.owner, x.shelf.role, e.getValue()),
                            x));
            }
            y.same();
            y.shelf.target = e.getValue();
            y.shelf.see(y.due(content.count(e.getKey()), now), (long) content.freeSlots() * Stock.stack(e.getKey()),
                    Stock.serving(data, y), now);
        }
    }

    private static boolean used(DispatchData data, ShelfRec y) {
        for (TrainRec train : data.trains.values()) {
            if (train.run != null && train.run.haul != null && train.run.stop == 0
                    && y.shelf.place.equals(train.run.haul.from())
                    && train.run.haul.goods().containsKey(y.shelf.good)) {
                return true;
            }
        }
        return false;
    }

    private static final int SPACE = 160;
    static final Cargo.Content FAR = new Cargo.Content(Map.of(), 0, SPACE, SPACE, -1, 0, false, 0);

    static StockCheckingBlockEntity net(BlockEntity be) {
        return be instanceof StockCheckingBlockEntity q && q.behaviour != null ? q : null;
    }

    static Cargo.Content content(Level level, Collection<BlockEntity> all) {
        StockCheckingBlockEntity q = null;
        for (BlockEntity be : all) {
            if (q == null) q = net(be);
        }
        Cargo.Content c = own(level, all);
        if (q == null) return c;
        if (Create.LOGISTICS.getUnloadedLinkCount(q.behaviour.freqId) > 0) return null;

        Map<String, Long> goods = new TreeMap<>(c.goods());
        for (BigItemStack bigItemStack : q.getAccurateSummary().getStacks()) {
            goods.merge(key(bigItemStack.stack), (long) bigItemStack.count, Long::sum);
        }

        Cargo.Content m = Cargo.scan(level,
                covered(level, q).stream().map(level::getBlockEntity).filter(Objects::nonNull).toList());
        boolean seen = m.slots() > 0;
        return new Cargo.Content(goods, 0, (seen ? m.slots() : SPACE) + c.slots(),
                (seen ? m.freeSlots() : SPACE) + c.freeSlots(), -1, 0, false, c.way());
    }

    private static Set<BlockPos> covered(Level level, StockCheckingBlockEntity q) {
        Set<BlockPos> r = new HashSet<>();
        for (BlockPos pos : links(q, level.dimension().location().toString())) {
            if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof PackagerLinkBlockEntity k
                    && k.getPackager() != null) {
                r.add(Pointer.root(level, k.getPackager()
                        .getBlockPos()
                        .relative(k.getPackager().getBlockState().getValue(PackagerBlock.FACING).getOpposite())));
            }
        }
        return r;
    }

    private static Cargo.Content own(Level level, Collection<BlockEntity> all) {
        StockCheckingBlockEntity q = null;
        for (BlockEntity be : all) {
            if (q == null) q = net(be);
        }
        Set<BlockPos> covered = q == null ? Set.of() : covered(level, q);
        return Cargo.scan(level, all.stream()
                .filter(e -> net(e) == null && !covered.contains(Pointer.root(level, e.getBlockPos())))
                .toList());
    }

    static List<BlockPos> links(BlockEntity be, String dimension) {
        StockCheckingBlockEntity q = net(be);
        var n = q == null ? null : Create.LOGISTICS.logisticsNetworks.get(q.behaviour.freqId);
        if (n == null) return List.of();
        List<BlockPos> r = new ArrayList<>();
        for (GlobalPos globalPos : n.totalLinks) {
            if (r.size() < 64 && globalPos.dimension().location().toString().equals(dimension)) {
                r.add(globalPos.pos());
            }
        }
        return r;
    }

    static boolean order(DispatchData data, TrainRec train, ShelfRec x, Map<String, Long> need) {
        ServerLevel level = Service.level(x.dimension);
        if (level == null || !x.items()) return true;
        for (BlockPos pos : x.blocks) {
            if (level.isLoaded(pos) && net(level.getBlockEntity(pos)) != null) {
                StockCheckingBlockEntity q = net(level.getBlockEntity(pos));
                List<BigItemStack> l = new ArrayList<>();
                Map<String, Long> asked = new LinkedHashMap<>();
                Cargo.Content own = own(level,
                        x.blocks.stream().map(level::getBlockEntity).filter(Objects::nonNull).toList());
                for (var e : need.entrySet()) {
                    long left = e.getValue() - own.count(e.getKey()), want = left;
                    for (BigItemStack bigItemStack : q.getAccurateSummary().getStacks()) {
                        if (left > 0 && right(level, x, e.getKey(), bigItemStack.stack)) {
                            int n = (int) Math.min(left, bigItemStack.count);
                            l.add(new BigItemStack(bigItemStack.stack.copyWithCount(1), n));
                            left -= n;
                        }
                    }
                    if (left < want) asked.put(e.getKey(), want - left);
                }
                if (l.isEmpty()) return true;
                boolean sent = q.broadcastPackageRequest(LogisticallyLinkedBehaviour.RequestType.PLAYER,
                        PackageOrderWithCrafts.simple(l), null, x.shelf.place);
                if (sent) {
                    asked.forEach((g, n) -> Stock.fed(train, g, n));
                    Service.LOG.info("Train {}: ordered packages to address '{}': {}", train.name, x.shelf.place, asked);
                }
                return sent;
            }
        }
        return true;
    }

    private static boolean right(Level level, ShelfRec shelf, String good, ItemStack stack) {
        return good.equals(Cargo.ALL) ? takes(level, shelf, stack) : key(stack).equals(good);
    }

    static boolean slow(ShelfRec shelf) {
        if (!shelf.valves.isEmpty()) return true;
        ServerLevel level = Service.level(shelf.dimension);
        for (BlockPos pos : shelf.blocks) {
            if (level != null && level.isLoaded(pos) && net(level.getBlockEntity(pos)) != null) return true;
        }
        return false;
    }

    record Tap(BlockPos valve, BlockPos store) {}

    static Tap tap(Level level, BlockPos pos, boolean load) {
        var s = level.getBlockState(pos);
        if (s.getBlock() instanceof AbstractFunnelBlock) {
            Direction side = AbstractFunnelBlock.getFunnelFacing(s);
            return side == null ? null : new Tap(pos, pos.relative(side.getOpposite()));
        }
        if (s.getBlock() instanceof AbstractChuteBlock) {
            BlockPos end = pos;
            for (int i = 0; i < 64
                    && level.getBlockState(load ? end.above()
                        : end.below()).getBlock() instanceof AbstractChuteBlock; i++) {
                end = load ? end.above() : end.below();
            }
            return new Tap(end, load ? end.above() : end.below());
        }
        if (s.getBlock() instanceof HopperBlock) {
            return new Tap(pos, load ? pos.above() : pos.relative(s.getValue(HopperBlock.FACING)));
        }
        return null;
    }

    private static Map<GlobalPos, ShelfRec> valves;

    static void forget() {
        valves = null;
    }

    static void renew(DispatchData data) {
        Map<GlobalPos, ShelfRec> m = new HashMap<>();
        for (ShelfRec shelf : data.shelves) {
            if (shelf.head == null && !shelf.valves.isEmpty()) {
                for (BlockPos pos : shelf.valves) {
                    m.put(GlobalPos.of(ResourceKey.create(Registries.DIMENSION,
                            ResourceLocation.parse(shelf.dimension)), pos), shelf);
                }
            }
        }
        valves = m;
    }

    static void tick(MinecraftServer server, DispatchData data) {
        if (valves == null || Service.now % 10 == 0) renew(data);
        if (Service.now % 10 != 0) return;

        // Create does not look into a storage until something changes in it: a funnel that has just opened must look
        // again
        for (var e : valves.entrySet()) {
            if (train(e.getValue()) != null) {
                ServerLevel level = server.getLevel(e.getKey().dimension());
                if (level == null || !level.isLoaded(e.getKey().pos())) continue;
                var q = BlockEntityBehaviour.get(level.getBlockEntity(e.getKey().pos()),
                        VersionedInventoryTrackerBehaviour.TYPE);
                if (q != null) q.reset();
            }
        }
    }

    private static ShelfRec valve(Level level, BlockPos pos) {
        if (level == null || level.isClientSide || valves != null && valves.isEmpty()) return null;
        if (valves == null) {
            if (level.getServer() == null) return null;
            renew(DispatchData.get(level.getServer()));
        }
        return valves.get(GlobalPos.of(level.dimension(), pos));
    }

    private static TrainRec train(ShelfRec x) {
        MinecraftServer s = Service.server();
        if (s == null) return null;
        DispatchData data = DispatchData.get(s);
        for (TrainRec t : data.trains.values()) {
            if (t.run != null && t.run.haul != null && t.run.arrivedAt >= 0) {
                ShelfRec y = Dock.shelf(data, t);
                if (y != null && y.point() == x && Stock.feeding(t, true) != null) return t;
            }
        }
        return null;
    }

    public interface Pull {

        ItemStack take(Predicate<ItemStack> test, ExtractionCountMode mode, int amount);
    }

    public static ItemStack pull(Level level, BlockPos pos, Predicate<ItemStack> test, ExtractionCountMode mode,
            int amount, boolean simulate, Pull old) {
        ShelfRec shelf = valve(level, pos);
        if (shelf == null) return old.take(test, mode, amount);
        TrainRec t = train(shelf);
        if (t == null) return ItemStack.EMPTY;
        for (var e : Stock.feeding(t, true).entrySet()) {
            int all = amount <= 0 ? 64 : amount, n = (int) Math.min(all, e.getValue());
            ItemStack stack = old.take(s -> test.test(s) && right(level, shelf, e.getKey(), s),
                    n < all ? ExtractionCountMode.UPTO : mode, n);
            if (stack.isEmpty()) continue;
            if (!simulate) Stock.fed(t, e.getKey(), stack.getCount());
            return stack;
        }
        return ItemStack.EMPTY;
    }

    public static Boolean suck(Level level, HopperBlockEntity h) {
        ShelfRec shelf = valve(level, h.getBlockPos());
        if (shelf == null) return null;
        TrainRec t = train(shelf);
        IItemHandler from = t == null ? null
                : level.getCapability(Capabilities.ItemHandler.BLOCK, h.getBlockPos().above(), Direction.DOWN);
        if (from == null) return false;
        for (var e : Stock.feeding(t, true).entrySet()) {
            for (int i = 0; i < from.getSlots(); i++) {
                ItemStack stack = from.extractItem(i, 1, true);
                if (stack.isEmpty() || !right(level, shelf, e.getKey(), stack)) continue;
                for (int k = 0; k < h.getContainerSize(); k++) {
                    ItemStack has = h.getItem(k);
                    if (!has.isEmpty()
                            && (!ItemStack.isSameItemSameComponents(has, stack)
                                || has.getCount() >= has.getMaxStackSize())) {
                        continue;
                    }
                    ItemStack one = from.extractItem(i, 1, false);
                    if (one.isEmpty()) return false;
                    if (has.isEmpty()) {
                        h.setItem(k, one);
                    } else {
                        has.grow(1);
                        h.setChanged();
                    }
                    Stock.fed(t, e.getKey(), 1);
                    return true;
                }
                return false;
            }
        }
        return false;
    }
}
