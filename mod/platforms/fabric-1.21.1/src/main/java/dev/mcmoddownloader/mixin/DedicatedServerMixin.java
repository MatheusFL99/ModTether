package dev.mcmoddownloader.mixin;

import dev.mcmoddownloader.server.DownloaderServer;
import net.minecraft.server.dedicated.DedicatedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(DedicatedServer.class)
abstract class DedicatedServerMixin {
    @Inject(method = "initServer", at = @At("RETURN"))
    private void mcmoddownloader$publish(CallbackInfoReturnable<Boolean> callback) {
        if (callback.getReturnValueZ()) DownloaderServer.started();
    }
}
