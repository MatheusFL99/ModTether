package dev.mcmoddownloader.client;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.BuildPlatform;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.ModLoader;
import net.neoforged.fml.i18n.FMLTranslations;
import net.neoforged.neoforge.client.gui.LoadingErrorScreen;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = LoadedMods.MOD_ID, value = Dist.CLIENT)
public final class ClientSmoke {
    private static int ticks;

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        String scenario = System.getProperty("mcmoddownloader.acceptance");
        if (scenario != null) {
            if (client.screen instanceof LoadingErrorScreen warning && client.getOverlay() == null) {
                if (!ModLoader.getLoadingErrors().isEmpty()) throw new AssertionError(ModLoader.getLoadingErrors());
                LogUtils.getLogger().warn("F6.5 lab warnings: {}", ModLoader.getLoadingWarnings());
                String proceed = FMLTranslations.parseMessage("fml.button.continue.launch");
                warning.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .filter(b -> b.active && b.getMessage().getString().equals(proceed)).findFirst().orElseThrow()
                        .onPress(new KeyEvent(GLFW.GLFW_KEY_ENTER, 0, 0));
                return;
            }
            if (client.screen != null && client.getOverlay() == null && ++ticks % 100 == 0) {
                LogUtils.getLogger().info("F6.5 lab: {} {} {}", scenario, client.screen.getClass().getSimpleName(),
                        client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                                .map(b -> b.getMessage().getString()).toList());
            }
            if (scenario.startsWith("ui-")) ScreenAcceptance.tick(client, scenario.substring(3));
            else if (scenario.equals("install") || scenario.equals("upgrade")) DownloadAcceptance.tick(client, System.getProperty("mcmoddownloader.downloadVersion"));
            else throw new AssertionError("Unexpected client scenario");
            return;
        }
        if (client.getOverlay() != null || !client.isRunning()) return;
        if (ticks == 0 && client.screen instanceof TitleScreen title) {
            LoadedMods.snapshot();
            LogUtils.getLogger().info("F6 client smoke: NeoForge {}", BuildPlatform.TARGET.loaderVersion());
            LogUtils.getLogger().info("F1 smoke: title screen ready");
            var button = title.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(b -> b.getMessage().equals(ManagerScreen.text("open"))).findFirst()
                    .orElseThrow(() -> new AssertionError("Manager button missing"));
            button.onPress(new KeyEvent(GLFW.GLFW_KEY_ENTER, 0, 0));
            ticks++;
        } else if (ticks > 0 && ++ticks == 20) {
            if (!(client.screen instanceof ManagerScreen manager)) throw new AssertionError("Manager did not open");
            manager.onClose();
            if (!(client.screen instanceof TitleScreen)) throw new AssertionError("Manager did not return to title");
            LogUtils.getLogger().info("F6.5 manager smoke: opened and closed");
            client.stop();
        }
    }
}
