package dev.atang.atlas.server;

import dev.atang.atlas.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;

import static dev.atang.atlas.Wire.*;

/** All state transitions run on the server thread. Disk reads run on a bounded pool. */
public final class TransferServer implements AutoCloseable {
    public interface Progress {
        int scanned();
        int total();
        int failed();
        List<Tile.Info> snapshot();
        default void release() {}
    }
    public interface Source extends Progress {
        UUID world();
        default Progress select(Scope scope) { return this; }
        Tile.Stored read(Tile tile) throws IOException;
    }
    private enum Phase { IDLE, SCAN, FILTER, READ, LIST, MASK, DATA, CONFIRM, END }
    private static final long SECOND = 1_000_000_000L;
    private final Settings config;
    private final Source source;
    private final Budget global;
    private final Map<UUID, Peer> peers = new LinkedHashMap<>();
    private final ArrayDeque<Peer> ring = new ArrayDeque<>();
    private final BiConsumer<UUID,byte[]> send;
    private final ExecutorService disk = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r,"Atlas transfer reader"); t.setDaemon(true); return t;
    });

    public TransferServer(Settings config, Source source, BiConsumer<UUID, byte[]> send, long now) {
        this.config = config;
        this.source = source;
        this.send = send;
        global = new Budget(config.globalKiB(),now);
    }

    private final class Peer {
        final UUID player;
        final Budget personal;
        long nextRequest, nextQuery, lastActivity, reportAt;
        Phase phase = Phase.IDLE;
        int id, cursor, mask, offset, pageNumber;
        Scope scope;
        Progress progress;
        int readErrors;
        CompletableFuture<List<Tile.Info>> selection;
        CompletableFuture<List<Tile.Stored>> reading;
        List<Tile.Info> selected;
        List<Tile.Stored> page;
        byte[] pending;
        boolean scheduled;

        Peer(UUID player, long now) {
            this.player = player;
            personal = new Budget(config.playerKiB(),now);
            nextRequest = nextQuery = now;
        }
        void schedule() {
            if (!scheduled) { ring.add(this); scheduled = true; }
        }
        void reset() {
            if (selection != null) selection.cancel(false);
            if (reading != null) reading.cancel(false);
            if (progress != null) progress.release();
            progress = null;
            selection = null; reading = null; selected = null; page = null; pending = null;
            cursor = pageNumber = mask = offset = 0;
            phase = Phase.IDLE;
        }
        void error(int request, int code) {
            reset();
            pending = encode(ERROR, request, out -> out.writeByte(code));
            schedule();
        }
        void advance() {
            if (cursor == selected.size()) {
                pending = encode(FINISH,id,out -> { out.writeInt(cursor); out.writeInt(readErrors); });
                phase = Phase.END;
                return;
            }
            int maxPage = Math.min(PAGE, (Math.min(config.globalKiB(), config.playerKiB()) * 128 - 160) / 148);
            // Bound the working set on high-entropy builds, even with many concurrent readers.
            int count = 1, bytes = selected.get(cursor).size();
            while (count < maxPage && cursor+count < selected.size()) {
                bytes += selected.get(cursor+count).size();
                if (bytes > 1024*1024) break;
                count++;
            }
            List<Tile.Info> batch = selected.subList(cursor,cursor+count);
            reading = CompletableFuture.supplyAsync(() -> {
                List<Tile.Stored> data = new ArrayList<>(batch.size());
                for (Tile.Info info : batch) {
                    try {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        data.add(source.read(info.tile()));
                    } catch (IOException ex) { throw new UncheckedIOException(ex); }
                }
                return data;
            },disk);
            phase = Phase.READ;
        }
        void prepare(long now) throws IOException {
            if (pending != null || phase == Phase.IDLE) return;
            if (now-lastActivity > 120*SECOND) { error(id,TIMEOUT); return; }
            if (phase == Phase.SCAN) {
                List<Tile.Info> all = progress.snapshot();
                if (all == null) {
                    if (now-reportAt >= 0) {
                        pending = encode(PREPARE,id,out -> { out.writeInt(progress.scanned()); out.writeInt(progress.total()); });
                        reportAt = now + SECOND;
                    }
                    return;
                }
                readErrors = progress.failed();
                progress.release();
                progress = null;
                Scope filter = scope;
                selection = CompletableFuture.supplyAsync(() ->
                    all.stream().filter(i -> filter.includes(i.tile()) && config.allows(i.tile().dimension())).toList(),disk);
                phase = Phase.FILTER;
            }
            if (phase == Phase.FILTER && selection.isDone()) {
                selected = selection.join(); selection = null;
                advance();
            }
            if (phase == Phase.READ && reading.isDone()) {
                page = reading.join(); reading = null;
                pending = encode(INDEX,id,out -> {
                    out.writeInt(pageNumber); out.writeInt(selected.size()); out.writeInt(cursor);
                    out.writeByte(page.size());
                    for (Tile.Stored item : page) writeInfo(out,item.info());
                });
                phase = Phase.LIST;
            }
        }
        int cost() { return pending == null ? 0 : pending.length + CHANNEL_OVERHEAD; }

        boolean emit(long now, int allowance) {
            if (phase == Phase.DATA && pending == null) {
                int index = Integer.numberOfTrailingZeros(mask);
                byte[] data = page.get(index).bytes();
                int header = 5 + 4 + 1 + 4;
                int amount = Math.min(Math.min(allowance - CHANNEL_OVERHEAD, MAX_PACKET) - header, data.length - offset);
                if (amount <= 0 || (amount < 256 && amount < data.length-offset)) return false;
                pending = encode(PART,id,out -> {
                    out.writeInt(pageNumber); out.writeByte(index); out.writeInt(offset);
                    out.write(data,offset,amount);
                });
                offset += amount;
                if (offset == data.length) { offset = 0; mask &= ~(1 << index); }
            }
            if (pending == null || cost() > allowance) return false;
            global.consume(cost()); personal.consume(cost());
            byte[] packet = pending;
            pending = null;
            lastActivity = now;
            if (phase == Phase.LIST) phase = Phase.MASK;
            else if (phase == Phase.DATA && mask == 0) phase = Phase.CONFIRM;
            else if (phase == Phase.END) reset();
            send.accept(player, packet);
            return true;
        }
    }

    public void receive(UUID sender, boolean permitted, byte[] request, long now) {
        if (request.length < 5 || request.length > MAX_REQUEST) return;
        Peer p = peers.computeIfAbsent(sender, id -> new Peer(id,now));
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(request))) {
            int op = in.readUnsignedByte(), id = in.readInt();
            if (op == QUERY) {
                if (now-p.nextQuery < 0 || p.phase != Phase.IDLE || p.pending != null) return;
                p.nextQuery = now + 2*SECOND;
                p.pending = encode(HELLO,0,out -> {
                    out.writeLong(source.world().getMostSignificantBits());
                    out.writeLong(source.world().getLeastSignificantBits());
                    out.writeInt(config.globalKiB()); out.writeInt(config.playerKiB());
                    out.writeBoolean(permitted);
                });
                p.schedule();
            } else if (op == REQUEST) {
                if (p.phase != Phase.IDLE || p.pending != null || id == 0) return;
                if (now-p.nextRequest < 0) { p.error(id,COOLDOWN); return; }
                p.nextRequest = now + config.cooldownSeconds() * SECOND;
                if (!permitted) { p.error(id,DISABLED); return; }
                if (peers.values().stream().filter(other -> other.phase != Phase.IDLE).count() >= config.maxPlayers()) {
                    p.error(id,BUSY); return;
                }
                p.scope = scope(in); end(in);
                if (p.scope.mode() != Scope.ALL && !config.allows(p.scope.dimension())) { p.error(id,DISABLED); return; }
                p.progress = source.select(p.scope);
                p.id = id; p.phase = Phase.SCAN; p.reportAt = p.lastActivity = now; p.schedule();
            } else if (id == p.id && p.phase != Phase.IDLE) {
                if (op == CANCEL) { p.reset(); return; }
                if (!permitted) { p.error(id,DISABLED); return; }
                if (op == NEED && p.phase == Phase.MASK && in.readInt() == p.pageNumber) {
                    int mask = in.readInt(); end(in);
                    if ((mask & ~mask(p.page.size())) != 0) { p.error(id,INVALID); return; }
                    p.mask = mask;
                    p.phase = mask == 0 ? Phase.CONFIRM : Phase.DATA;
                    p.lastActivity = now;
                } else if (op == ACK && p.phase == Phase.CONFIRM && in.readInt() == p.pageNumber) {
                    end(in);
                    p.cursor += p.page.size(); p.page = null; p.pageNumber++;
                    p.lastActivity = now;
                    p.advance();
                }
            }
        } catch (IOException | IllegalArgumentException ignored) {
            // Never reflect untrusted input or let malformed data mutate the file index.
        }
    }

    public void tick(long now) {
        int idle = 0;
        for (int i = 0; i < 128 && !ring.isEmpty() && idle < ring.size(); i++) {
            int shared = global.available(now);
            if (shared < 128) break;
            Peer p = ring.removeFirst();
            p.scheduled = false;
            try { p.prepare(now); }
            catch (IOException | CompletionException e) { p.error(p.id,IO); }
            int personal = p.personal.available(now);
            // Save up for a waiting control frame instead of starving it with fragments.
            if (p.cost() > shared && p.cost() <= personal) {
                p.scheduled = true; ring.addFirst(p); break;
            }
            boolean sent = p.emit(now, Math.min(personal,shared));
            if (p.phase != Phase.IDLE || p.pending != null) p.schedule();
            if (sent) idle = 0; else idle++;
        }
    }

    public void disconnect(UUID id) {
        Peer p = peers.remove(id);
        if (p != null) { p.reset(); ring.remove(p); }
    }

    @Override public void close() {
        for (Peer p : peers.values()) p.reset();
        peers.clear(); ring.clear(); disk.shutdownNow();
    }
}
