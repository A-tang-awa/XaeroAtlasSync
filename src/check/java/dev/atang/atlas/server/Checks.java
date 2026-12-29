package dev.atang.atlas.server;

import dev.atang.atlas.*;
import dev.atang.atlas.client.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.zip.DeflaterOutputStream;

/** Offline integration suite with the real codecs, transfer scheduler, cache and Anvil reader. */
public final class Checks {
    private static final String WORLD = "minecraft:overworld", END = "minecraft:the_end";
    private static final Scope ALL = new Scope(Scope.ALL,WORLD,0,0,0,0);
    private static final Scope RECT = new Scope(Scope.RECT,WORLD,-256,-256,-1,-1);
    private static void check(boolean value,String name) {
        if (!value) throw new AssertionError(name);
    }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("atlas-check");
        try {
            check(RECT.includes(new Tile(WORLD,-1,-1)) && !RECT.includes(new Tile(WORLD,0,-1)), "negative coords");
            check(!RECT.includes(new Tile(END,-1,-1)) && RECT.tileCount()==1, "dimensions");
            check(new Scope(0,WORLD,-1,-1,0,0).tileCount()==4,"origin boundary");
            check(Surface.index(17,new long[]{0,16},12,4)==16, "non-straddling entries");
            byte[] rgb=new byte[Tile.RAW]; new Random(42).nextBytes(rgb);
            byte[] packed=Tile.pack(rgb);
            check(Arrays.equals(rgb,Tile.unpack(packed)), "lossless RGB");
            try { Tile.unpack(Arrays.copyOf(packed,packed.length-1)); throw new AssertionError("truncation"); }
            catch (IOException expected) {}
            Budget b=new Budget(64,0);
            check(b.available(1_000_000_000L)==8192,"burst cap");
            b.consume(8192); check(b.available(1_050_000_000L)==3276,"wall time");
            check(Settings.load(root.resolve("config.properties")).globalKiB()==128,"defaults");
            Path cfg=root.resolve("small-server.properties");
            Files.writeString(cfg,"uplinkMbps=2\nmaxUplinkPercent=20\n");
            Settings slow=Settings.load(cfg);
            check(slow.globalKiB()==48 && slow.playerKiB()==48,"uplink fraction and effective personal limit");
            Files.writeString(cfg,"uploadKiBps=12\nuplinkMbps=10\nmaxUplinkPercent=25\n");
            check(Settings.load(cfg).globalKiB()==12,"apply tighter ceiling");
            Files.writeString(cfg,"uplinkMbps=NaN\n");
            try { Settings.load(cfg); throw new AssertionError("invalid uplink"); }
            catch(IOException expected) {}
            anvil(root);
            earlyArea(root);
            restrictions();
            try (Fixture f=new Fixture(root,16,12)) { f.run(); }
            try (Fixture f=new Fixture(root,4,4)) { f.lowRate(); }
            System.out.println("PASS atlas checks");
        } finally {
            try (var stream=Files.walk(root)) {
                for (Path p:stream.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void tag(DataOutputStream out,int type,String name) throws IOException {
        out.writeByte(type);out.writeUTF(name);
    }
    private static byte[] chunk(int x, String status) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try (DataOutputStream out=new DataOutputStream(new DeflaterOutputStream(bytes))) {
            tag(out,10,"");
            tag(out,8,"Status");out.writeUTF(status);
            tag(out,3,"xPos");out.writeInt(x);
            tag(out,3,"zPos");out.writeInt(-1);
            tag(out,9,"sections");out.writeByte(10);out.writeInt(1);
            tag(out,1,"Y");out.writeByte(-1);
            tag(out,10,"block_states");
            tag(out,9,"palette");out.writeByte(10);out.writeInt(1);
            tag(out,8,"Name");out.writeUTF("minecraft:grass_block");
            out.writeByte(0);out.writeByte(0);
            tag(out,10,"biomes");
            tag(out,9,"palette");out.writeByte(8);out.writeInt(1);out.writeUTF("minecraft:plains");
            out.writeByte(0);out.writeByte(0);out.writeByte(0);
        }
        return bytes.toByteArray();
    }
    private static void anvil(Path root) throws Exception {
        Path regions=Files.createDirectories(root.resolve("region"));
        Path source=regions.resolve("r.-1.-1.mca");
        ByteBuffer data=ByteBuffer.allocate(4*4096);
        for(int i=0;i<2;i++) {
            int slot=(1023-i)*4;
            data.putInt(slot,(i+2)*256+1);
            data.putInt(slot+4096,45);
            byte[] payload=chunk(-1-i,i==0?"minecraft:full":"minecraft:noise");
            data.position((i+2)*4096);data.putInt(payload.length+1).put((byte)2).put(payload);
        }
        byte[] shortRegion = Arrays.copyOf(data.array(),data.position());
        Files.write(source,shortRegion);
        Files.createFile(regions.resolve("r.1.1.mca"));
        Settings cfg = new Settings(64,32,4,60,10000,1,false,Set.of());
        try (Index index=new Index(root.resolve("server"),List.of(new Index.Dimension(WORLD,regions,false)),Map.of(),cfg)) {
            for(int i=0;i<500&&index.snapshot()==null;i++) Thread.sleep(10);
            check(index.snapshot()!=null && index.snapshot().size()==1 && index.failed()==0,"Anvil scan");
            byte[] raw=Tile.unpack(index.read(new Tile(WORLD,-1,-1)).bytes());
            check(raw[raw.length-1]!=0 && raw[raw.length-1-16*3]==0,"full chunks only");
            check(Arrays.equals(shortRegion,Files.readAllBytes(source)), "save unchanged");
        }
    }

    private static void earlyArea(Path root) throws Exception {
        Path regions=Files.createDirectories(root.resolve("first-scan"));
        for (int i=0;i<12;i++) {
            ByteBuffer data=ByteBuffer.allocate(3*4096);
            data.putInt(1023*4,2*256+1);
            byte[] payload=chunk(-1-i*32,"minecraft:full");
            data.position(8192);data.putInt(payload.length+1).put((byte)2).put(payload);
            Files.write(regions.resolve("r."+(-1-i)+".-1.mca"),data.array());
        }
        Settings cfg = new Settings(64,32,4,60,8,1,false,Set.of());
        try (Index index=new Index(root.resolve("priority"),List.of(new Index.Dimension(WORLD,regions,false)),Map.of(),cfg)) {
            int x=-1-11*512;
            var early=index.select(new Scope(Scope.RECT,WORLD,x,-1,x,-1));
            for(int i=0;i<500 && early.snapshot()==null;i++) Thread.sleep(10);
            check(early.snapshot()!=null && early.snapshot().size()==1 && early.snapshot().get(0).tile().x()==-23,
                  "priority region");
            check(index.snapshot()==null && early.scanned()==1 && early.total()==1,"area before full scan");
            early.release();
            for(int i=0;i<500 && index.snapshot()==null;i++) Thread.sleep(10);
            check(index.snapshot()!=null && index.snapshot().size()==12 && index.failed()==0,"all regions after priority");
        }
    }

    private static void restrictions() throws Exception {
        UUID id=UUID.randomUUID();
        Queue<byte[]> replies=new ArrayDeque<>();
        var source=new TransferServer.Source() {
            public UUID world(){return id;}
            public int scanned(){return 0;}
            public int total(){return 0;}
            public int failed(){return 0;}
            public List<Tile.Info> snapshot(){return List.of();}
            public Tile.Stored read(Tile tile){throw new AssertionError("unauthorized read");}
        };
        Settings cfg=new Settings(128,64,2,60,1000,3,true,Set.of(WORLD));
        try(var server=new TransferServer(cfg,source,(p,b)->replies.add(b),0)) {
            server.receive(id,false,Wire.request(1,ALL),0);
            server.tick(50_000_000);
            byte[] response=replies.remove();
            check(response[0]==Wire.ERROR && response[5]==Wire.DISABLED,"operator restriction");
            server.receive(id,true,Wire.request(2,ALL),100_000_000);
            server.tick(150_000_000);
            check(replies.remove()[5]==Wire.COOLDOWN,"cooldown");
            server.receive(id,true,Wire.request(3,new Scope(Scope.DIMENSION,END,0,0,0,0)),4_000_000_000L);
            server.tick(4_050_000_000L);
            check(replies.remove()[5]==Wire.DISABLED,"dimension restriction");
        }
    }

    private static final class Fixture implements TransferServer.Source,AutoCloseable {
        final UUID a=UUID.randomUUID(), b=UUID.randomUUID(), world=UUID.randomUUID();
        final Map<Tile,Tile.Stored> files=new LinkedHashMap<>();
        final Map<UUID,TransferClient> clients=new HashMap<>();
        final Map<UUID,Long> sent=new HashMap<>();
        final Map<UUID,Long> first=new HashMap<>();
        final Queue<Runnable> messages=new ArrayDeque<>();
        final int global,personal;
        final TransferServer server;
        final Random random=new Random(10);
        final TransferClient one,two;
        long now;
        Fixture(Path dir,int global,int personal) {
            this.global=global;this.personal=personal;
            server=new TransferServer(new Settings(global,personal,2,60,1000,1,false,Set.of()),this,this::deliver,0);
            one=client(a,dir);two=client(b,dir);
            for(int i=-1;i<35;i++) add(new Tile(i==34?END:WORLD,i,-1),i<2?5000:0);
        }
        void add(Tile key,int noise) {
            byte[] raw=new byte[Tile.RAW]; byte[] bytes=new byte[noise];
            random.nextBytes(bytes);System.arraycopy(bytes,0,raw,0,noise);
            Arrays.fill(raw,noise,raw.length,(byte)73);
            byte[] packed=Tile.pack(raw);
            files.put(key,new Tile.Stored(new Tile.Info(key,0,packed.length,Tile.crc(packed)),packed));
        }
        TransferClient client(UUID player,Path dir) {
            var c=new TransferClient(dir,player.toString(),bytes ->
                messages.add(() -> server.receive(player,true,bytes,now)),tile -> {});
            clients.put(player,c); c.query(); return c;
        }
        void deliver(UUID player,byte[] packet) {
            check(packet.length<=Wire.MAX_PACKET,"packet cap");
            sent.merge(player,(long)packet.length+Wire.CHANNEL_OVERHEAD,Long::sum);
            if (packet[0]==Wire.PART) first.putIfAbsent(player,now);
            messages.add(() -> clients.get(player).receive(packet));
        }
        void step() throws Exception {
            now+=50_000_000L;
            for(Runnable action; (action=messages.poll())!=null;) action.run();
            one.tick(); two.tick();
            server.tick(now);
            long total=sent.values().stream().mapToLong(v->v).sum();
            check(total <= global*1024.0*now/1e9+1,"shared upload");
            for(long bytes:sent.values()) check(bytes <= personal*1024.0*now/1e9+1,"personal upload");
            Thread.sleep(2);
        }
        void await(java.util.function.BooleanSupplier condition) throws Exception {
            for (int i=0;i<4000 && !condition.getAsBoolean();i++) step();
            check(condition.getAsBoolean(),"timeout "+one.state()+"/"+two.state());
        }
        void cooldown() throws Exception { for (int i=0;i<23;i++) step(); }
        void lowRate() throws Exception {
            await(()->one.permitted() && two.permitted());
            one.request(RECT);two.request(RECT);
            await(()->!one.active()&&!two.active());
            check(one.applied()==1&&two.applied()==1,"4 KiB/s transfers");
            check(Math.abs(first.get(a)-first.get(b))<2_000_000_000L,"low-rate fairness");
        }
        void run() throws Exception {
            await(()->one.permitted()&&two.permitted());
            one.request(ALL);two.request(RECT);
            await(()->one.applied()>=1);
            one.cancel();
            await(()->!two.active());
            check(two.state()==TransferClient.State.DONE && two.total()==1 && two.applied()==1,"region");
            check(Math.abs(first.get(a)-first.get(b))<2_000_000_000L,"fairness");
            cooldown();one.request(ALL);
            await(()->!one.active());
            check(one.state()==TransferClient.State.DONE && one.skipped()>=1 && one.total()==36,"resume and page 2");
            cooldown(); one.request(ALL);await(()->!one.active());
            check(one.skipped()==36 && one.bytes()==0,"unchanged");
            Tile key=new Tile(WORLD,-1,-1);
            add(key,11000);
            cooldown();one.request(ALL);await(()->!one.active());
            check(one.applied()==1 && one.skipped()==35,"only changed");
            Pyramid.Key k=new Pyramid.Key(key,0);
            check(Arrays.equals(one.cache().load(k),Tile.unpack(files.get(key).bytes())),"client raster");
            for(int level=1;level<=Pyramid.MAX_LEVEL;level++) {
                k=k.parent();
                check(one.cache().load(k)[Tile.RAW-1]!=0,"negative pyramid index");
            }
            server.disconnect(a);
            server.receive(a,false,Wire.request(99,ALL),now);
            step();
            check(one.state()==TransferClient.State.DONE,"stale response");
            System.out.printf("PASS 2 peers, global %d KiB/s, personal %d KiB/s, resume, 36/36 cached, 1 delta%n",global,personal);
        }
        public UUID world(){return world;}
        public int scanned(){return 1;}
        public int total(){return 1;}
        public int failed(){return 0;}
        public List<Tile.Info> snapshot(){return files.values().stream().map(Tile.Stored::info).toList();}
        public Tile.Stored read(Tile tile){return files.get(tile);}
        public void close(){one.close();two.close();server.close();}
    }
}
