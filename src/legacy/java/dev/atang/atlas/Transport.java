package dev.atang.atlas;

import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

public final class Transport {
    public static final ResourceLocation CHANNEL = new ResourceLocation("xaero_atlas_sync","tiles_v1");
    public static void register() {
        ServerPlayNetworking.registerGlobalReceiver(CHANNEL, (server,player,handler,buf,response) -> {
            byte[] bytes = buf.readByteArray(Wire.MAX_REQUEST);
            server.execute(() -> {
                if (player.connection == handler) AtlasMod.receive(server,player,bytes);
            });
        });
    }
    public static boolean available(ServerPlayer player) { return ServerPlayNetworking.canSend(player,CHANNEL); }
    public static void send(ServerPlayer player, byte[] bytes) {
        ServerPlayNetworking.send(player,CHANNEL,PacketByteBufs.create().writeByteArray(bytes));
    }
}
