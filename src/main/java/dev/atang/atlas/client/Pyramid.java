package dev.atang.atlas.client;

import dev.atang.atlas.Tile;
import java.io.*;
import java.nio.file.*;
import java.util.Arrays;

/** Each zoom level groups 4 x 4 child tiles. Keep disk and texture loads bounded when zoomed out. */
public final class Pyramid {
    public static final int MAX_LEVEL = 4;
    public record Key(Tile tile, int level) {
        public Key parent() { return new Key(new Tile(tile.dimension(),tile.x() >> 2,tile.z() >> 2),level+1); }
    }
    private final Path directory;

    public Pyramid(Path directory) { this.directory = directory; }
    private Path root(int level) { return directory.resolve("zoom-" + level); }

    public boolean current(Tile.Info info) {
        try {
            return info.matches(info.tile().read(root(0)).info());
        } catch (IOException e) { return false; }
    }
    public byte[] load(Key key) throws IOException {
        return Tile.unpack(key.tile.read(root(key.level)).bytes());
    }
    public void store(Tile.Info info, byte[] bytes) throws IOException {
        if (Tile.crc(bytes) != info.crc()) throw new IOException("Tile CRC mismatch");
        byte[] rgb = Tile.unpack(bytes);
        Key child = new Key(info.tile(),0);
        // Commit the fine level last. An interrupted write will be retried on the next sync.
        for (int level = 1; level <= MAX_LEVEL; level++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            Key parent = child.parent();
            byte[] coarse;
            try { coarse = load(parent); }
            catch (IOException e) { coarse = new byte[Tile.RAW]; }
            downsample(rgb,coarse,child.tile.x() & 3,child.tile.z() & 3);
            byte[] packed = Tile.pack(coarse);
            Tile.store(root(level),new Tile.Info(parent.tile,0,packed.length,Tile.crc(packed)),packed);
            child = parent;
            rgb = coarse;
        }
        Tile.store(root(0),info,bytes);
    }
    private static void downsample(byte[] src, byte[] dst, int col, int row) {
        int length = Tile.SIDE / 4;
        for (int z=0; z<length; z++) for (int x=0; x<length; x++) {
            int r=0,g=0,b=0,n=0;
            for (int dz=0; dz<4; dz++) {
                int p = ((z * 4 + dz) * Tile.SIDE + x * 4) * 3;
                for (int dx=0; dx<4; dx++, p+=3) {
                    if ((src[p] | src[p+1] | src[p+2]) == 0) continue;
                    r += src[p] & 255; g += src[p+1] & 255; b += src[p+2] & 255; n++;
                }
            }
            int d = ((row * length + z) * Tile.SIDE + col * length + x) * 3;
            if (n == 0) Arrays.fill(dst,d,d+3,(byte)0);
            else { dst[d] = (byte)(r/n); dst[d+1] = (byte)(g/n); dst[d+2] = (byte)(b/n); }
        }
    }
}
