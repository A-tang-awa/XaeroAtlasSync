package dev.atang.atlas.client;

import dev.atang.atlas.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import xaero.map.gui.GuiMap;

public final class AtlasClient implements ClientModInitializer {
    static TransferClient transfer;
    static TextureCache textures;
    static int layer;
    private static int ticks;
    private static boolean enabled;

    @Override public void onInitializeClient() {
        enabled = FabricLoader.getInstance().isModLoaded("xaeroworldmap");
        ClientTransport.register();
        if (enabled) MapPass.install();
        ClientPlayConnectionEvents.JOIN.register((listener, sender, mc) -> {
            reset();
            if (!enabled) return;
            var server = mc.getCurrentServer();
            textures = new TextureCache();
            transfer = new TransferClient(FabricLoader.getInstance().getGameDir().resolve("xaero-atlas-sync/v2"),
                    server == null ? "integrated" : server.ip, ClientTransport::send, textures::invalidate);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((listener, mc) -> reset());
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (transfer == null || mc.getConnection() == null) return;
            if (transfer.cache() == null && ticks++ % 60 == 0 && ClientTransport.available()) transfer.query();
            transfer.tick();
            textures.trim();
        });
    }
    private static void reset() {
        if (enabled) MapPass.reset();
        if (transfer != null) transfer.close();
        if (textures != null) textures.close();
        transfer = null; textures = null; ticks = 0; layer = 0;
    }
    public static void receive(byte[] data) { if (transfer != null) transfer.receive(data); }

    public static String dimension(GuiMap map) {
        var processor = map.getMapProcessor();
        if (processor != null && processor.getMapWorld() != null && processor.getMapWorld().getCurrentDimension() != null)
            return processor.getMapWorld().getCurrentDimension().getDimId().identifier().toString();
        var world = Minecraft.getInstance().level;
        return world == null ? "minecraft:overworld" : world.dimension().identifier().toString();
    }

    public static void button(GuiMap map, java.util.function.Supplier<Scope> view, java.util.function.Supplier<Scope> selection) {
        Button button = Button.builder(Component.translatable("atlas.button"), b -> {
            if (transfer != null)
                Minecraft.getInstance().gui.setScreen(new SyncScreen(map,transfer,view.get(),selection.get()));
        }).bounds(4,34,56,18).tooltip(Tooltip.create(Component.translatable("atlas.tip"))).build();
        map.addButton(button);
    }
}
