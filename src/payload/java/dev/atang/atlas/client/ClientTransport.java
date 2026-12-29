package dev.atang.atlas.client;

import dev.atang.atlas.Transport;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

final class ClientTransport {
    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(Transport.CHANNEL,
                (packet, ctx) -> AtlasClient.receive(packet.bytes()));
    }
    static boolean available() { return ClientPlayNetworking.canSend(Transport.CHANNEL); }
    static void send(byte[] data) { ClientPlayNetworking.send(new Transport(data)); }
}
