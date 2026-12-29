package dev.atang.atlas.client;

import dev.atang.atlas.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static dev.atang.atlas.Wire.*;

/** Network and UI state stay on the client thread. One writer serializes pyramid updates. */
public final class TransferClient implements AutoCloseable {
    public enum State { OFFLINE, READY, WAIT, RENDER, COMPARE, RECEIVE, SAVING, DONE, CANCELLED, FAILED }
    private final Consumer<byte[]> send;
    private final Consumer<Tile> invalidate;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r,"Atlas cache writer"); t.setDaemon(true); return t;
    });
    private final Queue<Runnable> main = new ConcurrentLinkedQueue<>();
    private final Path root;
    private final String address;
    private Pyramid cache;
    private int id, pageNumber, cursor, needed, offset;
    private long lastPacket, started;
    private Scope scope;
    private Tile.Info[] page;
    private byte[] receiving;
    private State state = State.OFFLINE;
    private boolean permitted;
    private int global, personal, total, applied, skipped, scanned, regions, code, errors;
    private long received;
    private boolean closed;

    public TransferClient(Path root,String address,Consumer<byte[]> send,Consumer<Tile> invalidate) {
        this.root=root; this.address=address; this.send=send; this.invalidate=invalidate;
    }
    public Pyramid cache() { return cache; }
    public Scope scope() { return scope; }
    public State state() { return state; }
    public int global() { return global; }
    public int personal() { return personal; }
    public long bytes() { return received; }
    public int total() { return total; }
    public int applied() { return applied; }
    public int skipped() { return skipped; }
    public int scanned() { return scanned; }
    public int regions() { return regions; }
    public int code() { return code; }
    public int errors() { return errors; }
    public boolean permitted() { return permitted; }
    public boolean active() {
        return switch(state) {
            case WAIT, RENDER, COMPARE, RECEIVE, SAVING -> true;
            default -> false;
        };
    }
    public double rate() { return received * 1.0e9 / Math.max(1.0e9,System.nanoTime()-started) / 1024.0; }
    public double progress() {
        if (state == State.DONE) return 1;
        if (state == State.RENDER) return regions > 0 ? (double)scanned/regions : 0;
        double partial = receiving == null ? 0 : (double)offset / receiving.length;
        return total == 0 ? 0 : Math.min(0.999,(applied+skipped+partial)/total);
    }

    public void query() { if (cache == null && !closed) send.accept(simple(QUERY,0)); }
    public void request(Scope selected) {
        if (active() || !permitted || cache == null || closed) return;
        if (++id == 0) id++;
        pageNumber = cursor = needed = offset = 0;
        total = applied = skipped = scanned = regions = code = errors = 0;
        received = 0;
        state = State.WAIT;
        page = null;
        receiving = null;
        scope = selected;
        started = lastPacket = System.nanoTime();
        send.accept(Wire.request(id,scope));
    }

    public void cancel() {
        if (!active()) return;
        state = State.CANCELLED;
        page = null; receiving = null;
        send.accept(simple(CANCEL,id));
    }
    private void fail(int error) {
        cancel();
        code = error;
        state = State.FAILED;
    }

    public void tick() {
        for (Runnable r; (r = main.poll()) != null;) r.run();
        if (active() && System.nanoTime()-lastPacket > 150_000_000_000L) fail(TIMEOUT);
    }

    public void receive(byte[] data) {
        if (closed || data.length < 5 || data.length > MAX_PACKET) return;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int op = in.readUnsignedByte(), request = in.readInt();
            if (op == HELLO && request == 0 && cache == null) {
                UUID world = new UUID(in.readLong(),in.readLong());
                global = in.readInt(); personal = in.readInt(); permitted = in.readBoolean();
                end(in);
                String name = UUID.nameUUIDFromBytes((address + "/" + world).getBytes(StandardCharsets.UTF_8)).toString();
                cache = new Pyramid(root.resolve(name));
                state = State.READY;
                return;
            }
            if (request != id || !active()) return;
            lastPacket = System.nanoTime();
            switch (op) {
                case PREPARE -> {
                    require(page == null);
                    scanned = in.readInt(); regions = in.readInt();
                    state = State.RENDER;
                }
                case INDEX -> {
                    require(page == null && in.readInt() == pageNumber);
                    int count = in.readInt();
                    require(count > 0 && (pageNumber == 0 || count == total) && cursor == in.readInt());
                    total = count;
                    int n = in.readUnsignedByte();
                    require(n > 0 && n <= PAGE && total - cursor >= n);
                    Tile.Info[] infos = new Tile.Info[n];
                    for (int i=0;i<n;i++) {
                        infos[i] = readInfo(in);
                        require(scope.includes(infos[i].tile()));
                    }
                    page = infos;
                    state = State.COMPARE;
                    worker.execute(() -> compare(request,infos));
                }
                case PART -> {
                    require(page != null && state == State.RECEIVE && needed != 0 && in.readInt() == pageNumber);
                    int ix = in.readUnsignedByte();
                    require(ix == Integer.numberOfTrailingZeros(needed) && offset == in.readInt());
                    Tile.Info info = page[ix];
                    if (receiving == null) receiving = new byte[info.size()];
                    int n = in.available();
                    require(n > 0 && n <= receiving.length - offset);
                    in.readFully(receiving,offset,n);
                    received += n;
                    offset += n;
                    if (offset == receiving.length) {
                        byte[] bytes = receiving;
                        receiving = null;
                        offset = 0;
                        needed &= ~(1 << ix);
                        boolean last = needed == 0;
                        if (last) state = State.SAVING;
                        worker.execute(() -> save(request,info,bytes,last));
                    }
                }
                case FINISH -> {
                    require(page == null && cursor == in.readInt() && total == cursor && applied+skipped == total);
                    errors = in.readInt();
                    state = State.DONE;
                }
                case ERROR -> { code = in.readUnsignedByte(); state = State.FAILED; page = null; receiving = null; }
                default -> throw new IOException("Unknown message");
            }
            end(in);
        } catch (IOException | IllegalArgumentException e) { fail(INVALID); }
    }
    private static void require(boolean ok) throws IOException { if (!ok) throw new IOException("Unexpected packet"); }

    private void compare(int request, Tile.Info[] infos) {
        int bits = 0;
        for (int i=0; i<infos.length; i++) if (!cache.current(infos[i])) bits |= 1 << i;
        final int mask = bits;
        main.add(() -> {
            if (request != id || !active() || page != infos) return;
            skipped += infos.length - Integer.bitCount(mask);
            needed = mask;
            state = State.RECEIVE;
            send.accept(encode(NEED,id,out -> { out.writeInt(pageNumber); out.writeInt(mask); }));
            if (mask == 0) ack();
        });
    }

    private void save(int request, Tile.Info info, byte[] data, boolean last) {
        try {
            cache.store(info,data);
            main.add(() -> {
                invalidate.accept(info.tile());
                if (request != id || !active()) return;
                applied++;
                if (last) ack();
            });
        } catch (IOException | RuntimeException e) {
            main.add(() -> { if (request == id && active()) fail(IO); });
        }
    }
    private void ack() {
        int number = pageNumber++;
        cursor += page.length;
        page = null;
        state = State.WAIT;
        send.accept(encode(ACK,id,out -> out.writeInt(number)));
    }

    @Override public void close() {
        closed = true;
        worker.shutdownNow();
        main.clear();
    }
}
