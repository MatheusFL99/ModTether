package dev.mcmoddownloader.client;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.install.DownloadQueue;
import dev.mcmoddownloader.install.Installation;
import dev.mcmoddownloader.install.Swap;
import java.io.IOException;
import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = LoadedMods.MOD_ID, dist = Dist.CLIENT)
public final class DownloaderClient {
    private final DownloadQueue downloads = new DownloadQueue();
    private WeakReference<Button> menuRow = new WeakReference<>(null);
    private WeakReference<Button> managerButton = new WeakReference<>(null);
    private boolean checked;

    public DownloaderClient(IEventBus bus) {
        try {
            Swap.protect(LoadedMods.gameDirectory());
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot lock this instance. Close other clients and wait for installation.", ex);
        }
        bus.addListener(DownloaderClient::setup);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::addManager);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::alignManager);
        NeoForge.EVENT_BUS.addListener(this::offerReturn);
    }

    private void addManager(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof TitleScreen title)) return;
        // Better ModList keeps NeoForge's hidden button at a different Y from its replacement.
        Button row = null;
        for (var widget : event.getListenersList()) {
            if (!(widget instanceof Button button) || !button.visible || button.getWidth() != 200
                    || !(button.getMessage().getContents() instanceof TranslatableContents text)) continue;
            if (text.getKey().equals("fml.menu.mods") || text.getKey().equals("modmenu.title")) {
                row = button;
                break;
            }
            // NeoForge 26 development runs share the Mods row with the test-world button.
            if (text.getKey().equals("menu.online")) row = button;
        }
        if (row == null) return;
        Button manager = Button.builder(ManagerScreen.text("open"),
                ignored -> Minecraft.getInstance().setScreen(new ManagerScreen(title, downloads)))
                .size(98, 20).build();
        splitRow(row, manager);
        menuRow = new WeakReference<>(row);
        managerButton = new WeakReference<>(manager);
        event.addListener(manager);
    }

    // Modpacks can restore the original button bounds after Init.Post.
    private void alignManager(ScreenEvent.Render.Pre event) {
        if (!(event.getScreen() instanceof TitleScreen title)) return;
        Button row = menuRow.get();
        Button manager = managerButton.get();
        if (row == null || manager == null || !title.children().contains(manager) || !title.children().contains(row)) return;
        splitRow(row, manager);
    }

    private static void splitRow(Button row, Button manager) {
        if (row.getWidth() == 200) row.setWidth(98);
        int x = row.getX() + row.getWidth() + 4;
        if (manager.getX() != x || manager.getY() != row.getY()) manager.setPosition(x, row.getY());
    }

    private void offerReturn(ClientTickEvent.Post event) {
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
            LogUtils.getLogger().info("ModTether: loaded versions match the applied requirements");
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

    private static void setup(FMLClientSetupEvent event) {
        var inventory = LoadedMods.snapshot();
        try {
            LoadedMods.captureBaseline();
        } catch (IOException | RuntimeException error) {
            LogUtils.getLogger().warn("ModTether: loaded inventory unavailable for additive synchronization", error);
        }
        LogUtils.getLogger().info("ModTether {} client setup, {} loaded mods",
                inventory.versionOf(LoadedMods.MOD_ID).orElseThrow(), inventory.versions().size());
    }
}
