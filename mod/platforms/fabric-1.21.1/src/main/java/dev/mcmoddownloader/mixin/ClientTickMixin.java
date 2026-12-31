package dev.mcmoddownloader.mixin;

import dev.mcmoddownloader.client.DownloaderClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class ClientTickMixin {
    @Inject(method = "tick", at = @At("RETURN"))
    private void mcmoddownloader$offerReturn(CallbackInfo callback) {
        DownloaderClient.tick();
    }
}
