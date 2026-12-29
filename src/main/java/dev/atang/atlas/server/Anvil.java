package dev.atang.atlas.server;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/** Read-only snapshot. No Minecraft chunk tickets, file creation or save locks. */
public final class Anvil implements Closeable {
    private final FileChannel file;
    private final Path folder;
    private final ByteBuffer header = ByteBuffer.allocate(8192);
    public Anvil(Path path) throws IOException {
        folder = path.getParent();
        file = FileChannel.open(path, StandardOpenOption.READ);
        try { read(header, 0); }
        catch (IOException ex) { file.close(); throw ex; }
    }
    public void refresh() throws IOException {
        header.clear();
        read(header,0);
    }
    private void read(ByteBuffer target, long offset) throws IOException {
        while (target.hasRemaining()) {
            int n = file.read(target, offset + target.position());
            if (n <= 0) throw new EOFException("Short region read");
        }
        target.flip();
    }
    public int entry(int x, int z) { return header.getInt(((z & 31) * 32 + (x & 31)) * 4); }
    public long stamp(int firstX, int firstZ) {
        long hash = 0xcbf29ce484222325L;
        boolean any = false;
        for (int z = firstZ; z < firstZ + 16; z++) for (int x = firstX; x < firstX + 16; x++) {
            int slot = ((z & 31) * 32 + (x & 31)) * 4;
            int value = header.getInt(slot);
            if (value != 0) any = true;
            hash = (hash ^ value) * 0x100000001b3L;
            hash = (hash ^ header.getInt(4096 + slot)) * 0x100000001b3L;
        }
        return !any ? 0 : hash == 0 ? 1 : hash;
    }

    public DataInputStream chunk(int x, int z) throws IOException {
        int entry = entry(x,z);
        int sector = entry >>> 8, sectors = entry & 255;
        if (sector < 2 || sectors == 0) throw new IOException("Invalid sector");
        // The final sector of an open region is not necessarily padded to 4096 bytes.
        ByteBuffer prefix = ByteBuffer.allocate(5);
        read(prefix, 4096L * sector);
        int len = prefix.getInt() - 1;
        int flags = prefix.get() & 255;
        if (len < 0 || len > sectors * 4096 - 5) throw new IOException("Invalid chunk length");
        InputStream raw;
        if ((flags & 128) == 0) {
            ByteBuffer content = ByteBuffer.allocate(len);
            read(content,4096L * sector + 5);
            raw = new ByteArrayInputStream(content.array());
        }
        else {
            Path ext = folder.resolve("c." + x + "." + z + ".mcc");
            if (Files.size(ext) > 32L << 20) throw new IOException("Oversized external chunk");
            raw = Files.newInputStream(ext);
        }
        try {
            InputStream decoded = switch (flags & 127) {
                case 1 -> new GZIPInputStream(raw);
                case 2 -> new InflaterInputStream(raw);
                case 3 -> raw;
                case 4 -> (InputStream)Class.forName("net.jpountz.lz4.LZ4BlockInputStream")
                    .getConstructor(InputStream.class).newInstance(raw);
                default -> throw new IOException("Unsupported chunk compression");
            };
            return new DataInputStream(new BufferedInputStream(decoded));
        } catch (ReflectiveOperationException | IOException ex) {
            raw.close();
            throw new IOException(ex);
        }
    }
    public void close() throws IOException { file.close(); }
}
