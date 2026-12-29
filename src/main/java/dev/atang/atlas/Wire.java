package dev.atang.atlas;

import java.io.*;
import java.util.*;

public final class Wire {
    private Wire() {}
    public static final int MAX_PACKET = 12288, MAX_REQUEST = 256, PAGE = 32;
    public static final int QUERY=1, REQUEST=2, NEED=3, ACK=4, CANCEL=5;
    public static final int HELLO=11, PREPARE=12, INDEX=13, PART=14, FINISH=15, ERROR=16;
    public static final int DISABLED=1, BUSY=2, COOLDOWN=3, IO=4, TIMEOUT=5, INVALID=6;
    public static final int CHANNEL_OVERHEAD = 96;

    public interface Write { void put(DataOutputStream out) throws IOException; }
    public static byte[] encode(int op, int id, Write write) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(buffer);
            out.writeByte(op);
            out.writeInt(id);
            write.put(out);
            if (buffer.size() > MAX_PACKET) throw new IllegalArgumentException("Packet too large");
            return buffer.toByteArray();
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }
    public static byte[] simple(int op, int id) { return encode(op, id, out -> {}); }
    public static byte[] request(int id, Scope scope) {
        return encode(REQUEST, id, out -> {
            out.writeByte(scope.mode()); out.writeUTF(scope.dimension());
            out.writeInt(scope.x0()); out.writeInt(scope.z0());
            out.writeInt(scope.x1()); out.writeInt(scope.z1());
        });
    }
    public static Scope scope(DataInputStream in) throws IOException {
        return new Scope(in.readUnsignedByte(), in.readUTF(), in.readInt(), in.readInt(), in.readInt(), in.readInt());
    }
    public static void writeInfo(DataOutputStream out, Tile.Info info) throws IOException {
        Tile key = info.tile();
        out.writeUTF(key.dimension()); out.writeInt(key.x()); out.writeInt(key.z());
        out.writeInt(info.size()); out.writeInt(info.crc());
    }
    public static Tile.Info readInfo(DataInputStream in) throws IOException {
        Tile tile = new Tile(in.readUTF(), in.readInt(), in.readInt());
        return new Tile.Info(tile, 0, in.readInt(), in.readInt());
    }
    public static void end(DataInputStream in) throws IOException {
        if (in.read() != -1) throw new IOException("Unexpected trailing data");
    }
    public static int mask(int n) { return n == PAGE ? -1 : (1 << n) - 1; }
}
