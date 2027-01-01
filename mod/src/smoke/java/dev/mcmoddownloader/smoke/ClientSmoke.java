package dev.mcmoddownloader.smoke;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.LoadedMods;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;

@EventBusSubscriber(modid = LoadedMods.MOD_ID, value = Dist.CLIENT)
public final class ClientSmoke {
    private static int managerTicks;
    private static Button restoredRow;
    private static boolean checkLayout;
    private static boolean layoutVerified;
    private static Button replacement;

    @SubscribeEvent
    public static void simulateModList(ScreenEvent.Init.Post event) {
        if (!checkLayout || layoutVerified || !(event.getScreen() instanceof TitleScreen)) return;
        var mods = Component.translatable("fml.menu.mods");
        var row = event.getListenersList().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.visible && b.getWidth() == 200 && b.getMessage().equals(mods))
                .findFirst().orElseThrow(() -> new AssertionError("Missing original Mods row"));
        // Better ModList leaves the invisible NeoForge button between two visible rows.
        replacement = Button.builder(Component.translatable("modmenu.title").append(" (42)"), b -> {})
                .bounds(row.getX(), row.getY(), 200, 20).build();
        row.visible = false;
        row.active = false;
        row.setY(row.getY() - 10);
        event.addListener(replacement);
    }

    @SubscribeEvent
    public static void checkMenu(ScreenEvent.Render.Post event) {
        if (!checkLayout || layoutVerified || !(event.getScreen() instanceof TitleScreen title)
                || Minecraft.getInstance().getOverlay() != null) return;
        var buttons = title.children().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
        var manager = buttons.stream().filter(b -> b.getMessage().equals(Component.translatable("mcmoddownloader.manager.open")))
                .findFirst().orElseThrow(() -> new AssertionError("Manager button missing"));
        if (restoredRow == null) {
            restoredRow = replacement;
            if (restoredRow == null || restoredRow.getWidth() != 98 || restoredRow.getY() != manager.getY())
                throw new AssertionError("Manager did not use the visible Mods replacement");
            // Simulate the late full-width layout seen in Create+.
            restoredRow.setWidth(200);
            restoredRow.setY(restoredRow.getY() - 2);
            return;
        }
        if (restoredRow.getWidth() != 98 || manager.getWidth() != 98 || restoredRow.getY() != manager.getY()
                || restoredRow.getX() + 102 != manager.getX()) throw new AssertionError("Overlapping menu buttons");
        for (var child : title.children()) {
            if (child instanceof AbstractWidget other && other.visible && other != manager
                    && manager.getX() < other.getX() + other.getWidth() && other.getX() < manager.getX() + manager.getWidth()
                    && manager.getY() < other.getY() + other.getHeight() && other.getY() < manager.getY() + manager.getHeight())
                throw new AssertionError("Manager overlaps " + other.getMessage());
        }
        layoutVerified = true;
        LogUtils.getLogger().info("Menu smoke: late full-width row realigned");
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (Boolean.getBoolean("mcmoddownloader.missingSmoke")) {
            MissingSmoke.tick(client);
            return;
        }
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
            if (!layoutVerified) {
                if (!checkLayout) {
                    checkLayout = true;
                    client.setScreen(new TitleScreen());
                }
                return;
            }
            if (!BuildPlatform.TARGET.matches(LoadedMods.snapshot())) throw new AssertionError("Unexpected client platform");
            LogUtils.getLogger().info("F6 client smoke: NeoForge {}", BuildPlatform.TARGET.loaderVersion());
            LogUtils.getLogger().info("F1 smoke: title screen ready");
            var open = Component.translatable("mcmoddownloader.manager.open");
            var manager = title.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(button -> button.getMessage().equals(open)).findFirst()
                    .orElseThrow(() -> new AssertionError("Manager button missing"));
            int x = manager.getX() + manager.getWidth() / 2;
            int y = manager.getY() + manager.getHeight() / 2;
            if (title.getChildAt(x, y).orElse(null) != manager || !title.mouseClicked(x, y, 0))
                throw new AssertionError("Manager not clickable");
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
