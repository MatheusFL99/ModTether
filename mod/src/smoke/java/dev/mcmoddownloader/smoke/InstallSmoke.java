package dev.mcmoddownloader.smoke;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.client.DiagnosticScreen;
import dev.mcmoddownloader.install.Swap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Exclusive to -PinstallSmoke. Limit automatic consent to the exact F0 fixture in the lab. */
final class InstallSmoke {
    private static final String ADDRESS = "127.0.0.1:25585";
    private static final String CREATE = "11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b";
    private static boolean cancelled;
    private static boolean joining;
    private static Map<String, String> before;
    private static int ticks;

    static void tick(Minecraft client) {
        if (!client.isRunning() || client.getOverlay() != null) return;
        if (++ticks > 3200) throw new AssertionError("F3 timed out");
        if (joining && client.player != null && client.level != null && client.player.tickCount > 20) {
            LogUtils.getLogger().info("F3 smoke: Create 6.0.10 loaded, entered world at {} after restart", ADDRESS);
            client.stop();
            return;
        }
        if (client.screen == null) return;
        var message = client.screen.getNarrationMessage().getString();
        if (client.screen instanceof DisconnectedScreen || message.contains(text("blocked", "").getString().strip())) {
            throw new AssertionError(message);
        }
        if (client.screen instanceof TitleScreen title && !joining) {
            if (LoadedMods.snapshot().versionOf("create").filter("6.0.10"::equals).isPresent()) return;
            before = snapshot();
            if (!before.isEmpty() && !before.equals(Map.of("create-1.21.1-6.0.9.jar",
                    "8b3b3d9b6874f31a538add81390dff26b5f9475da6349dc52fc20dbde802edfc32ead511e12291198591574d42605f916f1acbadc2437056eea615d8586bf7cf"))) {
                throw new AssertionError("Unexpected mods in lab");
            }
            client.setScreen(new DiagnosticScreen(title, new ServerData("F3", ADDRESS, ServerData.Type.OTHER)));
        } else if (client.screen instanceof DiagnosticScreen && message.contains("6.0.10")) {
            DiagnosticSmoke.press(client, text("resolve"));
        } else if (message.contains(CREATE) && message.contains("LNytGWDc / UjX6dr61")
                && message.contains(text("warning", 1).getString())) {
            if (!cancelled) {
                if (!before.isEmpty() && (!message.contains("6.0.9 → 6.0.10")
                        || !message.contains(text("backup", "create-1.21.1-6.0.9.jar").getString()))) {
                    throw new AssertionError(message);
                }
                DiagnosticSmoke.press(client, CommonComponents.GUI_CANCEL);
                if (!before.equals(snapshot())) throw new AssertionError("Active mods changed on cancel");
                if (Files.exists(Path.of(".mcmoddownloader", "pending"))) throw new AssertionError("Scheduled on cancel");
                cancelled = true;
                LogUtils.getLogger().info("F3 smoke: cancelled verified review before download");
            } else {
                DiagnosticSmoke.press(client, text("install"));
            }
        } else if (message.contains(text("restart").getString())) {
            if (!before.equals(snapshot())) throw new AssertionError("Active mods changed before closing");
            LogUtils.getLogger().info("F3 smoke: verified and scheduled Create 6.0.10, closing JVM");
            DiagnosticSmoke.press(client, text("quit"));
        } else if (client.screen instanceof ConfirmScreen && message.contains(ADDRESS)) {
            if (!LoadedMods.snapshot().versionOf("create").orElseThrow().equals("6.0.10")) throw new AssertionError(message);
            joining = true;
            DiagnosticSmoke.press(client, text("rejoin"));
        }
    }

    private static Map<String, String> snapshot() {
        try { return Swap.snapshot(Path.of(".")); }
        catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("mcmoddownloader." + key, args);
    }
}
