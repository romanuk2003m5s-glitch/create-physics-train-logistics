package com.roma.kreiatdispatch;

import java.util.*;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

public final class Purpose {
    private static final String[] LOCO = {"auto", "heavy", "normal", "shunt"},
            TANK = {"all", "oil", "petrol", "diesel", "lava", "water", "fluid"},
            BOX = {"all", "ore", "stone", "coal", "metal", "wood", "sand", "food", "build", "parts", "item"}, NONE = {};

    public static String[] of(int role) {
        return role == Fleet.LOCO ? LOCO : role == Fleet.TANK ? TANK : role == Fleet.BOX ? BOX : NONE;
    }

    static String fit(int role, String p) {
        return Arrays.asList(of(role)).contains(p) ? p : "";
    }

    public static boolean plain(String p) {
        return p.isEmpty() || p.equals("all") || p.equals("auto");
    }

    private static final Map<String, String> KNOWN = new HashMap<>();

    static void forget() {
        KNOWN.clear();
    }

    public static boolean takes(String p, String good) {
        return plain(p) || fluid(p) != good.startsWith("fluid:") || good.equals(Cargo.ALL) || kind(good).equals(p);
    }

    static boolean meant(String p, String good) {
        return !plain(p) && !good.equals(Cargo.ALL) && fluid(p) == good.startsWith("fluid:") && kind(good).equals(p);
    }

    private static boolean fluid(String p) {
        return Arrays.asList(TANK).contains(p);
    }

    static String kind(String good) {
        return KNOWN.computeIfAbsent(good, Purpose::guess);
    }

    private static String guess(String good) {
        ResourceLocation id = ResourceLocation.parse(good.substring(good.indexOf(':') + 1));
        String p = id.getPath();
        if (good.startsWith("fluid:")) {
            Set<String> t = tags(BuiltInRegistries.FLUID.wrapAsHolder(BuiltInRegistries.FLUID.get(id)));
            if (p.contains("diesel") || t.contains("c:diesel")) return "diesel";
            if (p.contains("gasoline") || p.contains("petrol") && !p.contains("petroleum")
                    || t.contains("c:gasoline")) {
                return "petrol";
            }
            if (p.contains("crude") || p.contains("petroleum") || p.equals("oil") || t.contains("c:crude_oil")) {
                return "oil";
            }
            return p.equals("lava") ? "lava" : p.equals("water") ? "water" : "fluid";
        }
        var item = BuiltInRegistries.ITEM.get(id);
        Set<String> t = tags(BuiltInRegistries.ITEM.wrapAsHolder(item));
        if (any(t, "c:ores", "c:raw_materials", "c:storage_blocks/raw", "create:crushed_raw") || p.endsWith("_ore")
                || p.startsWith("raw_") || p.startsWith("crushed_raw")) {
            return "ore";
        }
        if (any(t, "minecraft:coals", "c:storage_blocks/coal", "c:storage_blocks/charcoal", "c:coal")
                || p.contains("coal_coke")) {
            return "coal";
        }
        if (any(t, "c:ingots", "c:nuggets", "c:plates", "c:wires")
                || METAL.stream().anyMatch(m -> t.contains("c:storage_blocks/" + m))) {
            return "metal";
        }
        if (any(t, "c:sands", "c:gravels", "minecraft:sand")) return "sand";
        if (any(t, "c:stones", "c:cobblestones", "c:sandstone", "minecraft:base_stone",
                "minecraft:stone_crafting_materials", "create:stone_types")) {
            return "stone";
        }
        if (any(t, "minecraft:logs", "minecraft:planks", "minecraft:wooden", "c:stripped", "c:rods/wooden")) {
            return "wood";
        }
        if (any(t, "c:foods", "c:crops", "c:seeds") || item.components().has(DataComponents.FOOD)) {
            return "food";
        }
        if (any(t, "c:glass", "c:concrete", "c:glazed_terracotta", "c:bricks", "minecraft:wool", "minecraft:terracotta",
                "minecraft:stairs", "minecraft:slabs",
                "minecraft:walls") || p.endsWith("_bricks") || p.endsWith("_concrete")) {
            return "build";
        }
        return id.getNamespace().startsWith("create") ? "parts" : "item";
    }

    private static final List<String> METAL = List.of("iron", "gold", "copper", "netherite", "zinc", "brass",
            "andesite_alloy", "steel", "bronze", "tin", "lead", "silver", "nickel", "aluminum", "cast_iron",
            "industrial_iron", "electrum");

    private static Set<String> tags(Holder<?> h) {
        Set<String> r = new HashSet<>();
        h.tags().forEach(k -> r.add(k.location().toString()));
        return r;
    }

    private static boolean any(Set<String> tags, String... starts) {
        for (String t : tags) {
            for (String s : starts) {
                if (t.startsWith(s)) return true;
            }
        }
        return false;
    }

    private Purpose() {}
}
