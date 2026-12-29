package dev.atang.atlas;

import dev.atang.atlas.server.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.*;
import java.nio.file.Path;
import java.util.*;

public final class AtlasMod implements ModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("AtlasSync");
    private static Index index;
    private static TransferServer transfers;
    private static Settings config;
    private static MinecraftServer active;

    @Override public void onInitialize() {
        Transport.register();
        ServerLifecycleEvents.SERVER_STARTED.register(AtlasMod::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (active != server) return;
            active = null;
            if (transfers != null) transfers.close();
            if (index != null) index.close();
            transfers = null;
            index = null;
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (active == server && transfers != null) transfers.tick(System.nanoTime());
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (active == server && transfers != null) transfers.disconnect(handler.player.getUUID());
        });
    }

    private static void start(MinecraftServer server) {
        try {
            config = Settings.load(FabricLoader.getInstance().getConfigDir().resolve("xaero-atlas-sync.properties"));
            Path world = server.getWorldPath(LevelResource.ROOT).normalize();
            List<Index.Dimension> dims = new ArrayList<>();
            for (var level : server.getAllLevels()) {
                String id = level.dimension().identifier().toString();
                if (!config.allows(id)) continue;
                Path regions = DimensionType.getStorageFolder(level.dimension(),world).resolve("region");
                dims.add(new Index.Dimension(id,regions,level.dimensionType().hasCeiling()));
            }
            // Resolve registry data on the server thread. The worker only sees immutable RGB integers.
            Map<String,Integer> colors = new HashMap<>();
            for (var block : BuiltInRegistries.BLOCK) {
                try {
                    int rgb = block.defaultBlockState().getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col;
                    colors.put(BuiltInRegistries.BLOCK.getKey(block).toString(), rgb);
                } catch (RuntimeException ignored) { /* some mods need an actual level */ }
            }
            index = new Index(world.resolve("xaero-atlas-sync/v2"),dims,colors,config);
            transfers = new TransferServer(config,index,(id,bytes) -> {
                ServerPlayer player = server.getPlayerList().getPlayer(id);
                if (player != null && Transport.available(player)) Transport.send(player,bytes);
            },System.nanoTime());
            active = server;
            LOG.info("Atlas upload capped at {} KiB/s total, {} KiB/s per player. Operators only: {}",
                    config.globalKiB(),config.playerKiB(),config.opsOnly());
        } catch (Exception e) {
            LOG.error("Atlas disabled. Check config and world directory.",e);
        }
    }

    public static void receive(MinecraftServer server, ServerPlayer player, byte[] bytes) {
        if (server != active || transfers == null || !Transport.available(player)) return;
        boolean allowed = !config.opsOnly() || server.getPlayerList().isOp(player.nameAndId());
        transfers.receive(player.getUUID(),allowed,bytes,System.nanoTime());
    }
}
