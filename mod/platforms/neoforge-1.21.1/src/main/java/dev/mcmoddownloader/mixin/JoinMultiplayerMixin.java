package dev.mcmoddownloader.mixin;

import dev.mcmoddownloader.client.DiagnosticScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(JoinMultiplayerScreen.class)
abstract class JoinMultiplayerMixin {
    // Saved servers, double-click, LAN and Direct Connection share this entry point.
    @Inject(method = "join", at = @At("HEAD"), cancellable = true)
    private void mcmoddownloader$beforeLogin(ServerData data, CallbackInfo callback) {
        Minecraft.getInstance().setScreen(new DiagnosticScreen((JoinMultiplayerScreen) (Object) this, data));
        callback.cancel();
    }
}
