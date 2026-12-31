package dev.mcmoddownloader.smoke;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.LoadedMods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = LoadedMods.MOD_ID, value = Dist.CLIENT)
public final class ClientSmoke {
    private static int managerTicks;

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (System.getProperty("mcmoddownloader.profilesSmoke") != null) {
            ProfilesSmoke.tick(client);
            return;
        }
        if (Boolean.getBoolean("mcmoddownloader.sourcesSmoke")) {
            dev.mcmoddownloader.client.SourcesSmoke.tick(client);
            return;
        }
        if (System.getProperty("mcmoddownloader.serversSmoke") != null) {
            ServersSmoke.tick(client);
            return;
        }
        if (Boolean.getBoolean("mcmoddownloader.batchSmoke")) {
            BatchSmoke.tick(client);
            return;
        }
        if (System.getProperty("mcmoddownloader.localModsSmoke") != null) {
            LocalModsSmoke.tick(client);
            return;
        }
        if (Boolean.getBoolean("mcmoddownloader.managerSmoke")) {
            ManagerSmoke.tick(client);
            return;
        }
        if (Boolean.getBoolean("mcmoddownloader.installSmoke")) {
            InstallSmoke.tick(client);
            return;
        }
        if (Boolean.getBoolean("mcmoddownloader.controls")) {
            DiagnosticControls.tick(client);
            return;
        }
        if (Boolean.getBoolean("mcmoddownloader.diagnosticSmoke")) {
            DiagnosticSmoke.tick(client);
            return;
        }
        if (!client.isRunning() || client.getOverlay() != null) return;
        if (managerTicks == 0 && client.screen instanceof TitleScreen title) {
            if (!BuildPlatform.TARGET.matches(LoadedMods.snapshot())) throw new AssertionError("Unexpected client platform");
            LogUtils.getLogger().info("F6 client smoke: NeoForge {}", BuildPlatform.TARGET.loaderVersion());
            LogUtils.getLogger().info("F1 smoke: title screen ready");
            var open = Component.translatable("mcmoddownloader.manager.open");
            title.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(button -> button.getMessage().equals(open)).findFirst()
                    .orElseThrow(() -> new AssertionError("Manager button missing")).onPress();
            managerTicks++;
        } else if (managerTicks > 0 && ++managerTicks == 20) {
            if (client.screen == null || !client.screen.getTitle().equals(Component.translatable("mcmoddownloader.manager.title"))) {
                throw new AssertionError("Manager did not open");
            }
            client.screen.onClose();
            if (!(client.screen instanceof TitleScreen)) throw new AssertionError("Manager did not return to title");
            LogUtils.getLogger().info("F6.5 manager smoke: opened and closed");
            client.stop();
        }
    }
}
