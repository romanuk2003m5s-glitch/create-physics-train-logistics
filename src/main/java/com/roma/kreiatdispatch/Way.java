package com.roma.kreiatdispatch;

import com.roma.kreiatdispatch.DispatchData.*;
import java.util.*;
import kreiat.dispatch.core.Forecast;
import kreiat.dispatch.core.Supply.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.world.item.ItemStack;

public final class Way {

    public record Halt(String place, Component what, long at, boolean done, int load, ItemStack icon) {

        static void write(RegistryFriendlyByteBuf buf, Halt halt) {
            buf.writeUtf(halt.place);
            ComponentSerialization.STREAM_CODEC.encode(buf, halt.what);
            buf.writeVarLong(halt.at + 1);
            buf.writeBoolean(halt.done);
            buf.writeByte(halt.load);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, halt.icon);
        }

        static Halt read(RegistryFriendlyByteBuf buf) {
            return new Halt(buf.readUtf(), ComponentSerialization.STREAM_CODEC.decode(buf), buf.readVarLong() - 1,
                    buf.readBoolean(), buf.readByte(), ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
        }
    }

    private static final String K = "kreiat_dispatch.halt.";
    private static final int MOST = 24;

    static List<Halt> of(DispatchData data, TrainRec train) {
        List<Halt> r = new ArrayList<>();
        for (Run q = train.run; q != null && r.size() < MOST; q = q.back) {
            if (q.act && q.back != null) {
                r.add(halt(q, 0, now(data, train, q, 0), false));
                continue;
            }

            if (Sort.pending(q) && !r.isEmpty()) continue;
            boolean eaten = q != train.run && !r.isEmpty() && train.run.act;
            for (int i = 0; i < q.stops.size() && r.size() < MOST; i++) {
                if (eaten && i == q.stop) continue;
                boolean done = i < q.stop;
                if (q == train.run && i == q.stop && Board.flip(data, train) instanceof Forecast.Arrival arrival) {
                    r.add(new Halt(arrival.place(), Component.translatable(K + "flip"), arrival.at(), false, 0,
                            ItemStack.EMPTY));
                }
                r.add(halt(q, i, done ? -1 : now(data, train, q, i), done));
            }
            if (q.then == 1) {
                r.add(new Halt("", Component.translatable(K + "depot"), -1, false, 0, ItemStack.EMPTY));
            }
        }

        List<Halt> l = new ArrayList<>(r.stream().filter(Halt::done).toList());
        for (Halt h : r) {
            if (!h.done) l.add(h);
        }
        return l;
    }

    private static Halt halt(Run run, int i, long at, boolean done) {
        String act = i < run.acts.size() ? run.acts.get(i) : "", good = run.haul != null ? run.haul.good()
                : Build.good(act);
        int load = run.haul != null ? run.haul.from() != null && i == 0 ? 1 : -1 : act.startsWith("in:") ? 1
                : act.startsWith("out:") ? -1 : 0;
        return new Halt(run.stops.get(i), what(run, i), at, done, load, load == 0 || good.isEmpty() ? ItemStack.EMPTY
                : Stock.icon(good));
    }

    private static long now(DispatchData data, TrainRec train, Run q, int i) {
        if (q == train.run && i == q.stop && q.arrivedAt >= 0 && q.flip.isEmpty()) return q.arrivedAt;
        return Board.at(data, train, q, i);
    }

    private static Component haul(Run run, int i) {
        Haul h = run.haul;
        return Component.translatable(K + (h.from() != null && i == 0 ? "load" : "unload"), Stock.name(h));
    }

    private static Component what(Run run, int i) {
        if (!run.fuel.isEmpty()) return Component.translatable(K + "fuel");
        if (run.haul != null) return haul(run, i);
        if (run.sort) return Component.translatable(K + "sort");
        if (run.help != null) return Component.translatable(K + "help");
        if (run.home || run.then == 2 && run.ops.isEmpty()) return Component.translatable(K + "rest");
        String op = i < run.ops.size() ? run.ops.get(i) : "", act = i < run.acts.size() ? run.acts.get(i) : "";
        if (op.startsWith("+")) return Component.translatable(K + "take", op.split("\\|")[0].substring(1));
        var r = Component.empty();
        if (!act.isEmpty()) {
            String good = Build.good(act), key = K + (act.startsWith("in:") ? "load" : "unload");
            r.append(good.isEmpty() ? Component.translatable(key + ".any")
                    : Component.translatable(key, Stock.name(good)));
        }
        if (op.startsWith("-")) {
            r.append(act.isEmpty() ? "" : ", ").append(Component.translatable(K + "leave"));
        }
        return r.getSiblings().isEmpty() ? Component.translatable(K + "stop") : r;
    }

    static Component word(DispatchData data, ShelfRec x) {
        String p = x.problem.split(":")[0];
        if (x.shelf.role == Role.SOURCE) {
            return p.isEmpty() ? Component.empty() : Component.translatable("kreiat_dispatch.shelf.word.bad");
        }
        if (x.shelf.have >= x.shelf.target) return Component.empty();
        if (!x.fuel) {
            for (TrainRec train : data.trains.values()) {
                for (Run r = train.run; r != null; r = r.back) {
                    if (r.haul != null && train.owner.toString().equals(x.shelf.owner)
                            && r.haul.goods().containsKey(x.shelf.good) && r.stops.contains(x.shelf.place)) {
                        return Component.translatable("kreiat_dispatch.shelf.word.coming");
                    }
                }
            }
        }
        if (p.equals("nosource")) return Component.translatable("kreiat_dispatch.shelf.word.nosource");
        if (p.equals("purpose")) return Component.translatable("kreiat_dispatch.shelf.word.purpose");
        if (!p.isEmpty()) return Component.translatable("kreiat_dispatch.shelf.word.bad");
        if (x.shelf.have * 4 < x.shelf.target) {
            return Component.translatable("kreiat_dispatch.shelf.word.low");
        }
        return Component.empty();
    }

    static int tank(TrainRec t) {
        double r = 2;
        for (Fuel.Tank x : Fuel.tanks(t.train)) {
            if (x.room() > 0 && !Rescue.helper(x.car().id())) r = Math.min(r, x.now() / (double) x.room());
        }
        return r > 1.5 ? -1 : (int) Math.round(100 * r);
    }

    private Way() {}
}
