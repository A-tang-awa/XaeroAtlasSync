package dev.atang.atlas;

/** Inclusive block coordinates, rounded outward to the tile grid. */
public record Scope(int mode, String dimension, int x0, int z0, int x1, int z1) {
    public static final int RECT = 0, DIMENSION = 1, ALL = 2;
    public static final int LIMIT = 30_000_000;
    public Scope {
        if (mode < RECT || mode > ALL || x0 > x1 || z0 > z1 ||
                x0 < -LIMIT || z0 < -LIMIT || x1 > LIMIT || z1 > LIMIT)
            throw new IllegalArgumentException("Invalid bounds");
        new Tile(dimension, 0, 0);
    }
    public boolean includes(Tile tile) {
        if (mode == ALL) return true;
        if (!dimension.equals(tile.dimension())) return false;
        return mode == DIMENSION || (tile.x() >= (x0 >> Tile.SHIFT) && tile.x() <= (x1 >> Tile.SHIFT)
                && tile.z() >= (z0 >> Tile.SHIFT) && tile.z() <= (z1 >> Tile.SHIFT));
    }
    public long tileCount() {
        return ((x1 >> Tile.SHIFT) - (x0 >> Tile.SHIFT) + 1L)
             * ((z1 >> Tile.SHIFT) - (z0 >> Tile.SHIFT) + 1L);
    }
}
