package com.roma.kreiatdispatch;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

/**
 * One line or text on the board, in screen pixels.
 */
public record Ink(int kind, int color, int x, int y, int a, int b, List<String> words) {
    public static final int LINE = 0, THICK = 1, BOX = 2, TEXT = 3, NAME = 4, SMALL = 5;
    public static final String CLOCK = "@clock";

    static Ink line(int kind, int c, int x, int y, int a, int b) {
        return new Ink(kind, c, x, y, a, b, List.of());
    }

    static Ink text(int c, int x, int y, int align, int most, String... w) {
        return new Ink(TEXT, c, x, y, align, most, List.of(w));
    }

    static Ink small(int c, int x, int y, int align, int most, String... w) {
        return new Ink(SMALL, c, x, y, align, most, List.of(w));
    }

    static CompoundTag save(List<Ink> l) {
        CompoundTag tag = new CompoundTag();
        int[] n = new int[l.size() * 7];
        ListTag listTag = new ListTag();
        int i = 0;
        for (Ink ink : l) {
            for (int v : new int[] {ink.kind, ink.color, ink.x, ink.y, ink.a, ink.b, ink.words.size()}) {
                n[i++] = v;
            }
            for (String w : ink.words) listTag.add(StringTag.valueOf(w));
        }
        tag.putIntArray("N", n);
        tag.put("S", listTag);
        return tag;
    }

    static List<Ink> load(CompoundTag tag) {
        int[] n = tag.getIntArray("N");
        ListTag listTag = tag.getList("S", Tag.TAG_STRING);
        List<Ink> l = new ArrayList<>();
        for (int i = 0, k = 0; i + 6 < n.length; i += 7) {
            List<String> w = new ArrayList<>();
            for (int j = 0; j < n[i + 6]; j++) w.add(listTag.getString(k++));
            l.add(new Ink(n[i], n[i + 1], n[i + 2], n[i + 3], n[i + 4], n[i + 5], w));
        }
        return l;
    }
}
