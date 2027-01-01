package com.roma.kreiatdispatch;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

final class Tongue {

    private Tongue() {}

    private static final Map<String, Map<String, String>> ALL = new ConcurrentHashMap<>();

    static void met(ServerPlayer player) {
        DispatchData data = DispatchData.get(player.server);
        String l = player.clientInformation().language();
        if (!l.equals(data.tongues.put(player.getUUID(), l))) data.setDirty();
    }

    static String of(UUID who, String key) {
        DispatchData d = Service.data();
        String l = who == null || d == null ? null : d.tongues.get(who), s = l == null || l.equals("en_us") ? null
                : words(l).get(key);
        return s == null ? Component.translatable(key).getString() : s;
    }

    static String cars(Collection<UUID> cars, String key) {
        DispatchData d = Service.data();
        return of(d == null || cars.isEmpty() ? null : Fleet.owner(d, cars.iterator().next()), key);
    }

    private static Map<String, String> words(String l) {
        return ALL.computeIfAbsent(l, k -> {
            Map<String, String> r = new HashMap<>();
            if (k.matches("[a-z0-9_]{2,16}")) {
                try (var in = Tongue.class.getResourceAsStream("/assets/kreiat_dispatch/lang/" + k + ".json")) {
                    if (in != null) Language.loadFromJson(in, r::put);
                } catch (Exception error) {
                    Service.LOG.warn("Could not read language {}: {}", k, error.toString());
                }
            }
            return r;
        });
    }
}
