package dev.atang.atlas.server;

import dev.atang.atlas.*;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A single low-priority scanner owns all Anvil I/O. Readers see immutable snapshots. */
public final class Index implements AutoCloseable, TransferServer.Source {
    private static final Logger LOG = LoggerFactory.getLogger("AtlasSync");
    private static final Pattern REGION = Pattern.compile("r\\.(-?\\d{1,5})\\.(-?\\d{1,5})\\.mca");
    public record Dimension(String id, Path regions, boolean roof) {}
    private record Region(Dimension dim, Path path, int x, int z) {}
    private record Address(String dimension, int x, int z) {}
    private record Result(List<Tile.Info> tiles, int failures) {}
    private record Cached(Tile.Info info, FileTime modified) {}
    private final Map<Tile,Cached> known = new HashMap<>();
    private final CopyOnWriteArrayList<Focus> requests = new CopyOnWriteArrayList<>();
    private final List<Dimension> dimensions;
    private final Path directory;
    private final Settings settings;
    private final Map<String,Integer> colors;
    private final ScheduledExecutorService scanner;
    private final Map<Tile, Long> empty = new HashMap<>();
    private volatile List<Tile.Info> snapshot;
    private volatile int total, scanned, failed;
    private volatile boolean closed;
    private long nextChunk;
    private final UUID world;

    public Index(Path directory, List<Dimension> dimensions, Map<String,Integer> colors,
                 Settings settings) throws IOException {
        this.directory = Files.createDirectories(directory);
        this.dimensions = List.copyOf(dimensions);
        this.settings = settings;
        this.colors = Map.copyOf(colors);
        Path id = directory.resolve("world.id");
        if (Files.notExists(id)) Files.writeString(id, UUID.randomUUID().toString(), StandardOpenOption.CREATE_NEW);
        world = UUID.fromString(Files.readString(id).trim());
        scanner = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r,"Atlas surface renderer");
            t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        scanner.scheduleWithFixedDelay(this::scan, 0, settings.scanSeconds(), TimeUnit.SECONDS);
    }
    @Override public UUID world() { return world; }
    @Override public int scanned() { return scanned; }
    @Override public int total() { return total; }
    @Override public int failed() { return failed; }
    @Override public List<Tile.Info> snapshot() { return snapshot; }
    @Override public Tile.Stored read(Tile tile) throws IOException { return tile.read(directory); }

    @Override public TransferServer.Progress select(Scope scope) {
        // A small selection should be usable while the rest of a pre-generated world renders.
        if (snapshot != null || scope.mode() != Scope.RECT || scope.tileCount() > 1024) return this;
        Focus focus = new Focus(scope);
        requests.add(focus);
        return focus;
    }

    /** Server thread registers/removes requests. Only the scanner touches their work lists. */
    private final class Focus implements TransferServer.Progress {
        final Scope scope;
        final ArrayDeque<Region> work = new ArrayDeque<>();
        final List<Tile.Info> tiles = new ArrayList<>();
        volatile int done, count = -1, errors;
        volatile List<Tile.Info> ready;
        Focus(Scope scope) { this.scope=scope; }
        public int scanned() { return done; }
        public int total() { return Math.max(0,count); }
        public int failed() { return ready != null ? errors : Index.this.failed; }
        public List<Tile.Info> snapshot() { return ready != null ? ready : Index.this.snapshot; }
        public void release() { requests.remove(this); }

        Region next(Map<Address,Region> lookup,Map<Region,Result> complete) {
            if (ready != null) return null;
            if (count < 0) {
                for (int z=scope.z0()>>9; z<=scope.z1()>>9; z++) for (int x=scope.x0()>>9; x<=scope.x1()>>9; x++) {
                    Region region = lookup.get(new Address(scope.dimension(),x,z));
                    if (region != null) work.add(region);
                }
                count = work.size();
            }
            while (!work.isEmpty()) {
                Result result = complete.get(work.peek());
                if (result == null) return work.peek();
                work.remove();
                tiles.addAll(result.tiles);
                errors += result.failures;
                done++;
            }
            ready = List.copyOf(tiles);
            return null;
        }
    }

    private void scan() {
        try {
            scanned = total = 0;
            List<Region> regions = new ArrayList<>();
            for (Dimension dim : dimensions) {
                if (!settings.allows(dim.id) || !Files.isDirectory(dim.regions)) continue;
                try (DirectoryStream<Path> stream = Files.newDirectoryStream(dim.regions,"r.*.mca")) {
                    for (Path path : stream) {
                        if (closed) return;
                        Matcher m = REGION.matcher(path.getFileName().toString());
                        if (!m.matches() || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) continue;
                        int x = Integer.parseInt(m.group(1)), z = Integer.parseInt(m.group(2));
                        // Opening an ungenerated region can leave a zero-byte placeholder.
                        if (x >= -58594 && x < 58594 && z >= -58594 && z < 58594) {
                            try {
                                if (Files.size(path) != 0) regions.add(new Region(dim,path,x,z));
                            } catch (NoSuchFileException ignored) { /* removed during enumeration */ }
                        }
                    }
                }
            }
            regions.sort(Comparator.comparingLong(r -> (long)r.x*r.x + (long)r.z*r.z));
            total = regions.size();
            List<Tile.Info> next = new ArrayList<>();
            int errors = 0;
            boolean first = snapshot == null;
            Map<Address,Region> lookup = new HashMap<>();
            Map<Region,Result> complete = new HashMap<>();
            if (first) for (Region r : regions) lookup.put(new Address(r.dim.id,r.x,r.z),r);
            int cursor=0, round=0;
            while (scanned < regions.size()) {
                if (closed) return;
                Region r = null;
                if (first && !requests.isEmpty()) {
                    Focus[] queue = requests.toArray(Focus[]::new);
                    for (int i=0;i<queue.length;i++) {
                        Focus f = queue[(round+i)%queue.length];
                        Region wanted = f.next(lookup,complete);
                        if (wanted != null && r == null && scanned%4 != 3) r=wanted;
                    }
                    round++;
                }
                if (r == null) {
                    do { r = regions.get(cursor++); } while (complete.containsKey(r));
                }
                int from = next.size(), before = errors;
                try (Anvil anvil = new Anvil(r.path)) {
                    for (int dz = 0; dz < 2; dz++) for (int dx = 0; dx < 2; dx++) {
                        if (closed) return;
                        Tile tile = new Tile(r.dim.id, r.x * 2 + dx, r.z * 2 + dz);
                        try {
                            Tile.Info info = render(tile, anvil, r.dim.roof);
                            if (info != null) next.add(info);
                        } catch (IOException | RuntimeException ex) {
                            if (errors++ < 4 && !closed) LOG.warn("Retrying tile {} on next scan: {}", tile, ex.toString());
                            try { next.add(read(tile).info()); } catch (IOException ignored) {}
                        }
                    }
                } catch (IOException | RuntimeException ex) {
                    if (errors++ < 4 && !closed) LOG.warn("Skipping region {}: {}", r.path.getFileName(), ex.toString());
                    for (int i=0;i<4;i++) {
                        try { next.add(read(new Tile(r.dim.id,r.x*2+i%2,r.z*2+i/2)).info()); }
                        catch (IOException ignored) {}
                    }
                }
                if (first) complete.put(r,new Result(List.copyOf(next.subList(from,next.size())), errors-before));
                scanned++;
            }
            if (closed) return;
            failed = errors;
            snapshot = List.copyOf(next);
            LOG.info("Atlas ready: {} tiles in {} regions, {} read errors",next.size(), total,errors);
        } catch (Exception e) {
            if (!closed) {
                LOG.error("Atlas scan failed, retrying next cycle", e);
                failed++;
                if (snapshot == null) snapshot = List.of();
            }
        }
    }

    private Tile.Info render(Tile tile, Anvil anvil, boolean roof) throws IOException {
        int cx = tile.x() << 4, cz = tile.z() << 4;
        anvil.refresh();
        long stamp = anvil.stamp(cx, cz);
        if (stamp == 0 || Objects.equals(empty.get(tile),stamp)) return null;
        Path path = tile.file(directory);
        try {
            BasicFileAttributes attr = Files.readAttributes(path,BasicFileAttributes.class);
            Cached previous = known.get(tile);
            if (previous != null && previous.info.stamp() == stamp && previous.modified.equals(attr.lastModifiedTime())
                    && attr.size() == previous.info.size() + Tile.HEADER) return previous.info;
            Tile.Info cached = read(tile).info();
            if (cached.stamp() == stamp) {
                known.put(tile,new Cached(cached,attr.lastModifiedTime()));
                return cached;
            }
        } catch (IOException ignored) { /* missing or damaged cache */ }
        Surface target = new Surface(colors, roof);
        boolean any = false;
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            if (closed) return null;
            if (anvil.entry(cx+x, cz+z) == 0) continue;
            long wait = nextChunk - System.nanoTime();
            if (wait > 0) LockSupport.parkNanos(wait);
            if (closed) return null;
            nextChunk = System.nanoTime() + 1_000_000_000L / settings.chunksPerSecond();
            Surface.Section[] sections = readColumn(anvil,cx+x,cz+z);
            if (sections != null) { target.chunk(x,z,sections); any = true; }
        }
        if (!any) { empty.put(tile, stamp); return null; }
        empty.remove(tile);
        byte[] packed = Tile.pack(target.pixels());
        Tile.Info info = new Tile.Info(tile, stamp, packed.length, Tile.crc(packed));
        Tile.store(directory, info, packed);
        known.put(tile,new Cached(info,Files.getLastModifiedTime(path)));
        return info;
    }

    // While the server saves, a sector can be moved or reused after we read the header.
    // Refresh its address and retry only that chunk. The initial stamp triggers another
    // pass on the next scan when anything in this tile moved.
    private Surface.Section[] readColumn(Anvil file,int x,int z) throws IOException {
        for (int attempt=0; ; attempt++) {
            if (file.entry(x,z)==0) return null;
            try (DataInputStream input = file.chunk(x,z)) {
                return ChunkReader.read(input,x,z);
            } catch (IOException | RuntimeException ex) {
                if (closed || attempt>=2) throw ex;
                LockSupport.parkNanos(2_000_000);
                file.refresh();
            }
        }
    }

    @Override public void close() {
        closed = true;
        scanner.shutdownNow();
        try { scanner.awaitTermination(2,TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
