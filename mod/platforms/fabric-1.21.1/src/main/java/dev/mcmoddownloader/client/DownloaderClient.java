package dev.mcmoddownloader.client;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.install.DownloadQueue;
import dev.mcmoddownloader.install.Installation;
import dev.mcmoddownloader.install.Swap;
import java.io.IOException;
import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

public final class DownloaderClient implements ClientModInitializer {
    private static DownloaderClient instance;
    private final DownloadQueue downloads = new DownloadQueue();
    private boolean checked;

    @Override public void onInitializeClient() {
        try {
            Swap.protect(LoadedMods.gameDirectory());
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot lock this instance. Close other clients and wait for installation.", ex);
        }
        instance = this;
        var inventory = LoadedMods.snapshot();
        LogUtils.getLogger().info("MC Mod Downloader {} client setup, {} loaded mods",
                inventory.versionOf(LoadedMods.MOD_ID).orElseThrow(), inventory.versions().size());
    }

    public static Button managerButton(TitleScreen title, Button row) {
        if (instance == null) throw new IllegalStateException("Fabric client entrypoint did not initialize");
        return Button.builder(ManagerScreen.text("open"),
                ignored -> Minecraft.getInstance().setScreen(new ManagerScreen(title, instance.downloads)))
                .bounds(row.getX() + 102, row.getY(), 98, 20).build();
    }

    /** Called after the vanilla client tick by a client-only mixin. */
    public static void tick() {
        if (instance != null) instance.offerReturn();
    }

    private void offerReturn() {
        if (checked) return;
        var client = Minecraft.getInstance();
        if (!(client.screen instanceof TitleScreen title) || client.getOverlay() != null) return;
        checked = true;
        try {
            var game = LoadedMods.gameDirectory();
            String status = Swap.status(game);
            if (status.equals("NONE")) return;
            var offer = Installation.returnOffer(game, LoadedMods.snapshot());
            if (offer == null && (status.equals("APPLIED") || status.equals("ROLLED_BACK"))) return;
            if (offer == null || !offer.matches()) {
                client.setScreen(new ConfirmScreen(quit -> {
                    if (quit) client.stop();
                    else client.setScreen(title);
                }, Component.translatable("mcmoddownloader.batch"), Component.translatable("mcmoddownloader.recover"),
                        Component.translatable("mcmoddownloader.quit"), CommonComponents.GUI_BACK));
                return;
            }
            LogUtils.getLogger().info("MC Mod Downloader: loaded versions match the applied requirements");
            client.setScreen(new ConfirmScreen(join -> {
                if (join) client.setScreen(new DiagnosticScreen(title,
                        new ServerData(offer.address(), offer.address(), ServerData.Type.OTHER)));
                else client.setScreen(title);
            }, Component.translatable("mcmoddownloader.return"), Component.translatable("mcmoddownloader.loaded", offer.address()),
                    Component.translatable("mcmoddownloader.rejoin"), CommonComponents.GUI_CANCEL));
        } catch (IOException | RuntimeException ex) {
            LogUtils.getLogger().warn("Cannot verify installation receipt", ex);
        }
    }
}
