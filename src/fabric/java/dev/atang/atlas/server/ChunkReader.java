package dev.atang.atlas.server;

import net.minecraft.nbt.*;
import java.io.*;
import java.util.*;

final class ChunkReader {
    private static final long[] NONE = new long[0];

    static Surface.Section[] read(DataInputStream in, int x, int z) throws IOException {
        CompoundTag chunk = NbtIo.read(in, NbtAccounter.create(32L << 20));
        String status = chunk.getStringOr("Status", "");
        if (chunk.getIntOr("xPos", Integer.MIN_VALUE) != x || chunk.getIntOr("zPos", Integer.MIN_VALUE) != z)
            throw new IOException("Region changed while being scanned");
        if (!status.equals("minecraft:full") && !status.equals("full")) return null;
        ListTag sections = chunk.getListOrEmpty("sections");
        List<Surface.Section> result = new ArrayList<>();
        for (int i=0; i<sections.size(); i++) {
            CompoundTag section = sections.getCompoundOrEmpty(i);
            int y = section.getByteOr("Y", (byte)0);
            CompoundTag states = section.getCompoundOrEmpty("block_states");
            ListTag blocks = states.getListOrEmpty("palette");
            if (blocks.isEmpty()) continue;
            String[] names = new String[blocks.size()];
            for (int j=0; j<names.length; j++) {
                // Default states can be bare strings. Non-default states use id/properties in 26.3.
                names[j] = blocks.getStringOr(j, "");
                if (names[j].isEmpty()) {
                    CompoundTag state = blocks.getCompoundOrEmpty(j);
                    names[j] = state.getStringOr("id", state.getStringOr("Name", state.getStringOr("", "")));
                }
                if (names[j].isEmpty()) throw new IOException("Unknown block palette format");
            }
            CompoundTag biomes = section.getCompoundOrEmpty("biomes");
            ListTag ids = biomes.getListOrEmpty("palette");
            String[] labels = new String[ids.size()];
            for (int j=0; j<labels.length; j++) labels[j] = ids.getStringOr(j, "");
            result.add(new Surface.Section(y,names,states.getLongArray("data").orElse(NONE),
                    labels,biomes.getLongArray("data").orElse(NONE)));
        }
        return result.toArray(Surface.Section[]::new);
    }
}
