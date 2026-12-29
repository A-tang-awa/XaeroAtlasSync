package dev.atang.atlas;

import java.io.*;
import java.nio.file.*;
import java.util.UUID;
import java.util.zip.*;
import static java.nio.file.StandardCopyOption.*;

/** North-up RGB, one pixel per block. Zero is always transparent. */
public record Tile(String dimension, int x, int z) {
    public static final int SHIFT = 8, SIDE = 1 << SHIFT, RAW = SIDE * SIDE * 3;
    public static final int MAX = RAW + 512, HEADER = 20;
    private static final java.util.regex.Pattern DIMENSION = java.util.regex.Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final int MAGIC = 0x58415435;

    public Tile {
        if (Math.abs((long) x) > 117188 || Math.abs((long) z) > 117188 ||
                dimension.length() > 128 || !DIMENSION.matcher(dimension).matches())
            throw new IllegalArgumentException("Invalid tile");
    }

    public static String directory(String dimension) {
        return UUID.nameUUIDFromBytes(dimension.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    public Path file(Path root) {
        return root.resolve(directory(dimension)).resolve((x >> 5) + "_" + (z >> 5)).resolve(x + "_" + z + ".tile");
    }

    public record Info(Tile tile, long stamp, int size, int crc) {
        public Info {
            if (size <= 0 || size > MAX) throw new IllegalArgumentException("Bad tile size");
        }
        public boolean matches(Info other) {
            return other != null && size == other.size && crc == other.crc && tile.equals(other.tile);
        }
    }

    public static int crc(byte[] data) {
        CRC32C crc = new CRC32C();
        crc.update(data, 0, data.length);
        return (int) crc.getValue();
    }

    public static byte[] pack(byte[] pixels) {
        if (pixels.length != RAW) throw new IllegalArgumentException();
        Deflater deflater = new Deflater(4);
        try {
            byte[] out = new byte[MAX];
            deflater.setInput(pixels);
            deflater.finish();
            int n = deflater.deflate(out);
            if (!deflater.finished()) throw new IllegalStateException("Deflate overflow");
            return java.util.Arrays.copyOf(out, n);
        } finally { deflater.end(); }
    }

    public static byte[] unpack(byte[] bytes) throws IOException {
        Inflater inflater = new Inflater();
        try {
            byte[] rgb = new byte[RAW];
            inflater.setInput(bytes);
            if (inflater.inflate(rgb) != RAW || !inflater.finished() || inflater.getRemaining() != 0)
                throw new IOException("Invalid raster length");
            return rgb;
        } catch (DataFormatException e) { throw new IOException(e); }
        finally { inflater.end(); }
    }

    public static void store(Path root, Info info, byte[] bytes) throws IOException {
        if (bytes.length != info.size || crc(bytes) != info.crc) throw new IOException("Tile CRC mismatch");
        Path file = info.tile.file(root);
        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(), "drawing-", ".tmp");
        try {
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                out.writeInt(MAGIC);
                out.writeLong(info.stamp);
                out.writeInt(info.size);
                out.writeInt(info.crc);
                out.write(bytes);
            }
            try { Files.move(tmp, file, ATOMIC_MOVE, REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(tmp, file, REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(tmp); }
    }

    public record Stored(Info info, byte[] bytes) {}
    public Stored read(Path root) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file(root))))) {
            if (in.readInt() != MAGIC) throw new IOException("Unknown tile format");
            long stamp = in.readLong();
            int size = in.readInt(), crc = in.readInt();
            if (size <= 0 || size > MAX) throw new IOException("Bad tile size");
            byte[] bytes = new byte[size];
            in.readFully(bytes);
            if (in.read() != -1 || crc(bytes) != crc) throw new IOException("Damaged tile");
            return new Stored(new Info(this, stamp, size, crc), bytes);
        }
    }
}
