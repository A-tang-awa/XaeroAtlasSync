package dev.atang.atlas.server;

import dev.atang.atlas.Tile;

import java.util.Arrays;
import java.util.Map;

/** Interprets saved section palettes. No world or chunk objects on this thread. */
public final class Surface {
    public record Section(int y, String[] blocks, long[] states, String[] biomes, long[] biomeData) {}
    private final Map<String, Integer> palette;
    private final boolean roof;
    private final int[] base = new int[Tile.SIDE * Tile.SIDE];
    private final short[] heights = new short[base.length];
    private static final int SNOW = 0xfbfefe;
    private static final String AIR = "minecraft:air";
    private static final int[] GRASS = {0x85b958,0x68ab50,0xb9bb61,0x7ca389,0x68bb45,0x718738,0x93be55};
    private static final int[] LEAVES = {0x609d36,0x4e9233,0x91a142,0x589061,0x36a31b,0x547a32,0x72a84b};

    public Surface(Map<String,Integer> palette, boolean roof) {
        this.palette = palette;
        this.roof = roof;
    }

    // Modern Anvil entries do not straddle a 64-bit word.
    static int index(int count, long[] data, int position, int minBits) {
        if (count <= 1) return 0;
        int bits = Math.max(minBits, 32 - Integer.numberOfLeadingZeros(count - 1));
        int perWord = 64 / bits;
        if (position / perWord >= data.length) throw new IllegalArgumentException("Truncated palette");
        int idx = (int)(data[position / perWord] >>> (position % perWord * bits)) & ((1 << bits) - 1);
        if (idx >= count) throw new IllegalArgumentException("Invalid palette");
        return idx;
    }

    public void chunk(int chunkX, int chunkZ, Section[] sections) {
        // Walk from the sky down. Nether columns start below the bedrock cap
        // and must open into a cavity before the first visible floor.
        Arrays.sort(sections, (a,b) -> Integer.compare(b.y, a.y));
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            boolean open = !roof;
            int gap = 0, previous = Integer.MAX_VALUE;
            int pixel = ((chunkZ << 4) + z) * Tile.SIDE + (chunkX << 4) + x;
            int water = 0;
            boolean ice = false;
            for (Section s : sections) {
                int bottom = s.y << 4;
                if (roof && bottom > 120) continue;
                if (previous != Integer.MAX_VALUE && previous - s.y > 1) open = true;
                previous = s.y;
                if (s.blocks.length == 0 || (s.blocks.length == 1 && invisible(s.blocks[0]))) {
                    open = true;
                    continue;
                }
                for (int y = roof ? Math.min(15, 120 - bottom) : 15; y >= 0; y--) {
                    int i = (y << 8) | (z << 4) | x;
                    String block = s.blocks[index(s.blocks.length, s.states, i, 4)];
                    if (invisible(block)) {
                        if (++gap >= 3) open = true;
                        if (water > 0) break;
                        continue;
                    }
                    gap = 0;
                    if (!open) continue;
                    boolean frozen = block.equals("minecraft:ice") || block.equals("minecraft:frosted_ice");
                    boolean wet = frozen || block.equals("minecraft:water") || block.equals("minecraft:kelp") ||
                        block.equals("minecraft:kelp_plant") || block.equals("minecraft:seagrass") ||
                        block.equals("minecraft:tall_seagrass") || block.equals("minecraft:bubble_column");
                    if (water > 0 && (!wet || water >= 14)) break;
                    String biome = s.biomes.length == 0 ? "" :
                        s.biomes[index(s.biomes.length, s.biomeData, (y >> 2) * 16 + (z >> 2) * 4 + (x >> 2), 1)];
                    if (wet) {
                        if (water == 0) {
                            heights[pixel] = (short)(bottom + y);
                            ice = frozen;
                        }
                        water++;
                        base[pixel] = ice ? shade(0x7997da, Math.max(95,128 - water * 3))
                                          : shade(waterColor(biome), 112 - water * 3);
                    } else {
                        int color = color(block, biome);
                        if (color == 0) continue;
                        heights[pixel] = (short)(bottom + y);
                        base[pixel] = color;
                        break;
                    }
                }
                if (base[pixel] != 0 && (water == 0 || water >= 14 || (heights[pixel] - water + 1) > bottom)) break;
            }
        }
    }

    private static boolean invisible(String id) {
        return id.equals(AIR) || id.equals("minecraft:cave_air") || id.equals("minecraft:void_air")
            || id.equals("minecraft:light") || id.equals("minecraft:barrier") || id.equals("minecraft:structure_void");
    }

    private static int tint(String biome) {
        if (biome.contains("swamp")) return 5;
        if (biome.contains("savanna") || biome.contains("desert") || biome.contains("badlands")) return 2;
        if (biome.contains("jungle") || biome.contains("lush")) return 4;
        if (biome.contains("snow") || biome.contains("taiga") || biome.contains("frozen") || biome.contains("grove")) return 3;
        if (biome.contains("forest")) return 1;
        return biome.contains("meadow") ? 6 : 0;
    }

    private static int waterColor(String biome) {
        if (biome.contains("swamp")) return 0x567a6f;
        if (biome.contains("lukewarm")) return 0x3292c8;
        if (biome.contains("warm_ocean")) return 0x37b3cb;
        if (biome.contains("cold") || biome.contains("frozen")) return 0x365aa4;
        return 0x3e79c9;
    }

    private int color(String name, String biome) {
        return switch (name) {
            case "minecraft:grass_block", "minecraft:short_grass", "minecraft:grass",
                 "minecraft:tall_grass", "minecraft:fern", "minecraft:large_fern" -> GRASS[tint(biome)];
            case "minecraft:cherry_leaves" -> 0xeaa9c9;
            case "minecraft:birch_leaves" -> 0x82a347;
            case "minecraft:spruce_leaves" -> 0x416b4b;
            case "minecraft:pale_oak_leaves" -> 0xa5a99f;
            case "minecraft:sand", "minecraft:sandstone" -> 0xded3a2;
            case "minecraft:stone" -> 0x838380;
            case "minecraft:snow", "minecraft:snow_block", "minecraft:powder_snow" -> SNOW;
            case "minecraft:packed_ice" -> 0x92c2f9;
            case "minecraft:blue_ice" -> 0x669de6;
            case "minecraft:spruce_log", "minecraft:spruce_wood" -> 0x554233;
            case "minecraft:moss_block" -> 0x637f40;
            case "minecraft:podzol" -> 0x7c5939;
            case "minecraft:gravel" -> 0x888181;
            case "minecraft:deepslate" -> 0x535357;
            case "minecraft:magma_block" -> 0x8d4126;
            case "minecraft:clay" -> 0x9fa5b1;
            case "minecraft:lava" -> 0xf77716;
            case "minecraft:netherrack" -> 0x733739;
            case "minecraft:end_stone" -> 0xdddba4;
            case "minecraft:glass", "minecraft:glass_pane" -> 0xc7e0e2;
            default -> name.endsWith("_leaves") ? LEAVES[tint(biome)] : palette.getOrDefault(name, 0x92867d);
        };
    }

    private static int shade(int rgb, int percent) {
        int r = Math.min(255, (rgb >> 16 & 255) * percent / 100);
        int g = Math.min(255, (rgb >> 8 & 255) * percent / 100);
        int b = Math.min(255, (rgb & 255) * percent / 100);
        return Math.max(1, r << 16 | g << 8 | b);
    }

    private int slope(int i, int neighbor) {
        return base[neighbor] == 0 ? 0 : Math.max(-4, Math.min(4, heights[i] - heights[neighbor]));
    }

    public byte[] pixels() {
        byte[] pixels = new byte[Tile.RAW];
        for (int i = 0; i < base.length; i++) {
            if (base[i] == 0) continue;
            int dz = i < Tile.SIDE ? 0 : slope(i, i - Tile.SIDE);
            int dx = i % Tile.SIDE == 0 ? 0 : slope(i, i - 1);
            int light = 97 + Math.max(-34, Math.min(24, dz * 10 + dx * 5));
            int rgb = shade(base[i], light);
            if (base[i] == SNOW) {
                // Keep snow ridges distinct even where bright faces would clip to white.
                int drop = Math.min(4,Math.abs(dz) + Math.abs(dx));
                rgb = drop == 0 ? SNOW : shade(0xd0e2fc, 103 - drop*7 + Math.min(0, light-97)/3);
            }
            pixels[i * 3] = (byte)(rgb >> 16);
            pixels[i * 3 + 1] = (byte)(rgb >> 8);
            pixels[i * 3 + 2] = (byte)rgb;
        }
        return pixels;
    }
}
