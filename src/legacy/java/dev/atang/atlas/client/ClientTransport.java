package dev.atang.atlas.client;

import dev.atang.atlas.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;

final class ClientTransport {
    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(Transport.CHANNEL, (mc,handler,buf,response) -> {
            byte[] bytes = buf.readByteArray(Wire.MAX_PACKET);
            mc.execute(() -> { if (mc.getConnection() == handler) AtlasClient.receive(bytes); });
        });
    }
    static boolean available() { return ClientPlayNetworking.canSend(Transport.CHANNEL); }
    static void send(byte[] bytes) {
        ClientPlayNetworking.send(Transport.CHANNEL,PacketByteBufs.create().writeByteArray(bytes));
    }
}
