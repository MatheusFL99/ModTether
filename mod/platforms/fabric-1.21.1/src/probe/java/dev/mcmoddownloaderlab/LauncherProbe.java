package dev.mcmoddownloaderlab;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.client.AcceptanceLab;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Separate client-only lab mod, never bundled with the product. */
@Mixin(Minecraft.class)
abstract class LauncherProbe {
    @Unique private int labStage;
    @Unique private int labTicks;
    @Unique private int worldTicks;

    @Inject(method = "tick", at = @At("RETURN"))
    private void labTick(CallbackInfo callback) {
        var client = (Minecraft) (Object) this;
        String mode = AcceptanceLab.mode(client);
        if (mode.isEmpty()) return;
        boolean legacy = mode.equals("legacy");
        if (!legacy && !mode.startsWith("login-")) {
            AcceptanceLab.tick(client, mode);
            return;
        }
        String address = legacy ? "127.0.0.1:25588" : "127.0.0.1:25589";
        if (++labTicks > 2400) throw new AssertionError("Fabric smoke timeout at " + labStage);
        if (client.getOverlay() != null) return;
        if (labStage == 0 && client.screen instanceof TitleScreen title) {
            if (!legacy) AcceptanceLab.verifyLogin(client, mode);
            var open = Component.translatable("mcmoddownloader.manager.open");
            title.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(button -> button.getMessage().equals(open)).findFirst().orElseThrow().onPress();
            labStage++;
        } else if (labStage == 1 && client.screen != null && client.screen.getClass().getSimpleName().equals("ManagerScreen")) {
            client.screen.onClose();
            if (!(client.screen instanceof TitleScreen)) throw new AssertionError("Manager did not return to title");
            LogUtils.getLogger().info("F6.6 manager opened and closed");
            var join = new JoinMultiplayerScreen(client.screen);
            ((JoinInvoker) join).labJoin(new ServerData("Fabric lab", address, ServerData.Type.OTHER));
            if (!client.screen.getClass().getSimpleName().equals("DiagnosticScreen")) throw new AssertionError("Missing diagnostic");
            labStage++;
        } else if (labStage == 2 && client.level != null && client.player != null && client.screen == null
                && !client.isLocalServer() && client.getConnection() != null && client.getConnection().isAcceptingMessages()) {
            if (client.getConnection().getServerData() == null || !address.equals(client.getConnection().getServerData().ip)) {
                throw new AssertionError("Unexpected Fabric server");
            }
            if (++worldTicks < 80) return;
            LogUtils.getLogger().info("F6.6 diagnostic and multiplayer login OK, 80 playable ticks, {} {}", mode, address);
            labStage++;
            client.stop();
        }
    }
}
