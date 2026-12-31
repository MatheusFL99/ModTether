package dev.mcmoddownloader.mixin;

import com.google.gson.Gson;
import com.mojang.serialization.JsonOps;
import dev.mcmoddownloader.server.DownloaderServer;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.server.network.ServerStatusPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(ServerStatusPacketListenerImpl.class)
abstract class StatusResponseMixin {
    @Unique private static final Gson mcmoddownloader$gson = new Gson();

    // NeoForge 26 serializes via a stream codec. Extend only the outgoing packet's cached JSON.
    @ModifyArg(method = "handleStatusRequest", index = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/status/ClientboundStatusResponsePacket;<init>(Lnet/minecraft/network/protocol/status/ServerStatus;Ljava/lang/String;)V"))
    private String mcmoddownloader$extend(ServerStatus status, String cached) {
        if (cached == null) {
            var ops = RegistryAccess.EMPTY.createSerializationContext(JsonOps.INSTANCE);
            cached = mcmoddownloader$gson.toJson(ServerStatus.CODEC.encodeStart(ops, status).result().orElseThrow());
        }
        return DownloaderServer.extendStatus(cached);
    }
}
