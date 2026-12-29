package dev.atang.atlas;

import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

public record Transport(byte[] bytes) implements CustomPacketPayload {
    public static final Type<Transport> CHANNEL = new Type<>(Identifier.fromNamespaceAndPath("xaero_atlas_sync","tiles_v1"));
    @Override public Type<Transport> type() { return CHANNEL; }

    private static StreamCodec<RegistryFriendlyByteBuf,Transport> codec(int max) {
        return StreamCodec.of((buf, packet) -> buf.writeByteArray(packet.bytes),
                buf -> new Transport(buf.readByteArray(max)));
    }
    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(CHANNEL,codec(Wire.MAX_REQUEST));
        PayloadTypeRegistry.clientboundPlay().register(CHANNEL,codec(Wire.MAX_PACKET));
        ServerPlayNetworking.registerGlobalReceiver(CHANNEL, (packet, ctx) ->
                AtlasMod.receive(ctx.server(),ctx.player(),packet.bytes));
    }
    public static boolean available(ServerPlayer player) { return ServerPlayNetworking.canSend(player,CHANNEL); }
    public static void send(ServerPlayer player, byte[] bytes) { ServerPlayNetworking.send(player,new Transport(bytes)); }
}
