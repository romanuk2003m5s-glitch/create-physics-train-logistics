package com.roma.kreiatdispatch;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The dispatcher's workplace: a desk or a railway ticker.
 */
public final class Post {

    public record Owner(UUID id, String name) {}

    public record Link(GlobalPos at, String name) {
        public static final Codec<Link> CODEC = RecordCodecBuilder.create(i -> i.group(GlobalPos.CODEC.fieldOf("at")
                .forGetter(Link::at), Codec.STRING.optionalFieldOf("name", "")
                .forGetter(Link::name)).apply(i, Link::new));
        public static final StreamCodec<RegistryFriendlyByteBuf, Link> STREAM =
                StreamCodec.composite(GlobalPos.STREAM_CODEC, Link::at, ByteBufCodecs.STRING_UTF8, Link::name,
                    Link::new);
    }

    static boolean mine(ServerPlayer player, ServerLevel level, BlockPos pos) {
        Owner owner = claim(player, level, pos);
        if (owner.id.equals(player.getUUID())) return true;
        player.displayClientMessage(Component.translatable("kreiat_dispatch.desk.alien", owner.name), true);
        return false;
    }

    static boolean is(BlockState state) {
        return state.getBlock() instanceof Console || state.getBlock() instanceof Ticker;
    }

    private static GlobalPos key(Level level, BlockPos pos) {
        return GlobalPos.of(level.dimension(), pos.immutable());
    }

    private static List<BlockPos> all(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof Console)) return List.of(pos);
        Side.Area a = Side.area(level, pos, state);
        List<BlockPos> r = new ArrayList<>(List.of(pos));
        for (int x = 0; x < a.w(); x++) {
            if (!a.at(x, 0).equals(pos)) r.add(a.at(x, 0));
        }
        return r;
    }

    private static Owner known(DispatchData data, Level level, BlockPos pos) {
        for (BlockPos q : all(level, pos)) {
            Owner owner = data.posts.get(key(level, q));
            if (owner != null) return owner;
        }
        return null;
    }

    static void placed(Level level, BlockPos pos, LivingEntity who) {
        if (level instanceof ServerLevel s && who instanceof ServerPlayer player) claim(player, s, pos);
    }

    static void gone(Level level, BlockPos pos) {
        if (level instanceof ServerLevel s) {
            DispatchData data = DispatchData.get(s.getServer());
            if (data.posts.remove(key(level, pos)) != null) data.setDirty();
        }
    }

    private static Owner claim(ServerPlayer player, ServerLevel level, BlockPos pos) {
        DispatchData data = DispatchData.get(level.getServer());
        Owner owner = known(data, level, pos);
        if (owner == null) owner = new Owner(player.getUUID(), player.getScoreboardName());
        for (BlockPos q : all(level, pos)) {
            if (!owner.equals(data.posts.put(key(level, q), owner))) data.setDirty();
        }
        return owner;
    }

    static UUID owner(DispatchData data, GlobalPos link) {
        Owner o = link == null ? null : data.posts.get(link);
        return o == null ? null : o.id;
    }

    private Post() {}
}
