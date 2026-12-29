package dev.atang.atlas.client;

import dev.atang.atlas.*;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.DynamicTexture;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static dev.atang.atlas.client.Pyramid.Key;

final class TextureCache implements AutoCloseable {
    private static final int MAX_TEXTURES = 160;
    private static final class Slot {
        DynamicTexture texture;
        CompletableFuture<byte[]> decoded;
        void dispose() { if (texture != null) texture.close(); }
    }
    private final LinkedHashMap<Key,Slot> slots = new LinkedHashMap<>(64,0.75f,true);
    private final AtomicInteger jobs = new AtomicInteger();
    private int uploads;
    private final ExecutorService loader = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r,"Atlas texture reader"); t.setDaemon(true); return t;
    });

    DynamicTexture texture(Pyramid cache,Key key) {
        Slot slot = slots.get(key);
        if (slot == null) {
            if (jobs.get() >= 16) return null;
            slot = new Slot();
            slots.put(key,slot);
            jobs.incrementAndGet();
            slot.decoded = CompletableFuture.supplyAsync(() -> {
                try { return cache.load(key); }
                catch (IOException | RuntimeException e) { return null; }
                finally { jobs.decrementAndGet(); }
            },loader);
        }
        if (slot.decoded != null && slot.decoded.isDone() && uploads < 6) {
            byte[] rgb = slot.decoded.join();
            slot.decoded = null;
            if (rgb != null) {
                uploads++;
                NativeImage image = new NativeImage(Tile.SIDE,Tile.SIDE,false);
                int k=0;
                for (int z=0; z<Tile.SIDE; z++) for (int x=0; x<Tile.SIDE; x++) {
                    // Xaero's terrain shader uses alpha for block light. Transparent black means no data.
                    int pixel = (rgb[k++] & 255) | (rgb[k++] & 255) << 8 | (rgb[k++] & 255) << 16;
                    image.setPixelABGR(x,z,pixel);
                }
                slot.texture = new DynamicTexture(() -> "Atlas terrain",image);
            }
        }
        return slot.texture;
    }

    void invalidate(Tile tile) {
        Key key = new Key(tile,0);
        for (int i=0; i<=Pyramid.MAX_LEVEL; i++,key=key.parent()) {
            Slot old = slots.remove(key);
            if (old != null) old.dispose();
        }
    }
    void trim() {
        uploads = 0;
        Iterator<Slot> i = slots.values().iterator();
        while (slots.size() > MAX_TEXTURES && i.hasNext()) {
            i.next().dispose(); i.remove();
        }
    }
    @Override public void close() {
        loader.shutdownNow();
        slots.values().forEach(Slot::dispose);
        slots.clear();
    }
}
