package dev.mcmoddownloader.mixin;

import com.google.gson.Gson;
import com.mojang.serialization.JsonOps;
import dev.mcmoddownloader.server.DownloaderServer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.status.ClientboundStatusResponsePacket;
import net.minecraft.network.protocol.status.ServerStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientboundStatusResponsePacket.class)
abstract class StatusResponseMixin {
    @Unique
    private static final Gson mcmoddownloader$gson = new Gson();

    @Inject(method = "write", at = @At("HEAD"), cancellable = true)
    private void mcmoddownloader$writeStatus(FriendlyByteBuf buffer, CallbackInfo callback) {
        var packet = (ClientboundStatusResponsePacket) (Object) this;
        String status = packet.cachedStatus();
        if (status == null) {
            status = mcmoddownloader$gson.toJson(ServerStatus.CODEC.encodeStart(JsonOps.INSTANCE, packet.status())
                    .result().orElseThrow());
        }
        buffer.writeUtf(DownloaderServer.extendStatus(status));
        callback.cancel();
    }
}
