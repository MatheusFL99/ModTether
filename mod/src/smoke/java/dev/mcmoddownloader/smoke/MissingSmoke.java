package dev.mcmoddownloader.smoke;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Map;
import java.io.IOException;
import java.io.UncheckedIOException;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.install.Swap;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.gui.ModMismatchDisconnectedScreen;

/** Real mismatch screen; synthetic channel data, live catalog queries and opt-in lab installation. */
final class MissingSmoke {
    private static int stage;
    private static int ticks;
    private static ModMismatchDisconnectedScreen original;
    private static Map<String, String> before;
    private static int resizedAt;
    private static final String mode = System.getProperty("mcmoddownloader.missingRecoveryMode", "cancel");

    static void tick(Minecraft client) {
        if (stage >= 4 || client.getOverlay() != null || client.screen == null) return;
        if (++ticks > (mode.equals("install") ? 6000 : 1800)) throw new AssertionError(client.screen.getNarrationMessage().getString());
        if (mode.equals("verify")) {
            if (!(client.screen instanceof TitleScreen)) return;
            var loaded = LoadedMods.snapshot();
            if (!loaded.versionOf("create_submarine").orElse("").equals("3.4.8")
                    || !loaded.versionOf("create_high_seas").orElse("").equals("0.1.2")
                    || !loaded.versionOf("fusion").orElse("").equals("1.3.18.1")) {
                throw new AssertionError("Expected Deep Seas and retained Fusion not loaded");
            }
            try {
                if (!Swap.status(LoadedMods.gameDirectory()).equals("APPLIED")) throw new AssertionError("Swap not applied");
            } catch (IOException ex) { throw new UncheckedIOException(ex); }
            LogUtils.getLogger().info("Create+ recovery: installed Deep Seas 3.4.8 loaded after restart");
            client.stop();
            return;
        }
        if (stage == 0) {
            if (!(client.screen instanceof TitleScreen title)) return;
            if (mode.equals("install")) {
                if (ticks < 5 || resizedAt > 0 && ticks < resizedAt + 5) return;
                try { before = Swap.snapshot(LoadedMods.gameDirectory()); }
                catch (IOException ex) { throw new UncheckedIOException(ex); }
                if (LoadedMods.snapshot().versionOf("create_submarine").isPresent()) throw new AssertionError("Deep Seas must be absent");
                var mods = title.children().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
                var manager = mods.stream().filter(b -> b.getMessage().equals(Component.translatable("mcmoddownloader.manager.open")))
                        .findFirst().orElseThrow(() -> new AssertionError("Manager button missing"));
                var row = mods.stream().filter(b -> b.getY() == manager.getY() && b.getX() + b.getWidth() + 4 == manager.getX())
                        .findFirst().orElseThrow(() -> new AssertionError("Manager overlaps Mods"));
                if (row.getWidth() != manager.getWidth()) throw new AssertionError("Menu row is not balanced");
                if (resizedAt == 0) {
                    resizedAt = ticks;
                    title.resize(client, 480, 270);
                    return;
                }
                LogUtils.getLogger().info("Create+ recovery: actual title row aligned after resize with {} active JARs", before.size());
            }
            var data = new HashMap<ResourceLocation, Component>();
            data.put(ResourceLocation.parse("example:wrong"), Component.translatable(
                    "neoforge.network.negotiation.failure.missing.client.server"));
            var reason = Component.translatable("disconnect.lost");
            var unrelated = new ModMismatchDisconnectedScreen(title, reason, data);
            client.setScreen(unrelated);
            if (client.screen != unrelated) throw new AssertionError("Unrelated rejection intercepted");
            var missing = Component.translatable("neoforge.network.negotiation.failure.missing.server.client");
            var mod = "neoforge.network.negotiation.failure.mod";
            data = new HashMap<>();
            if (mode.equals("tracks")) {
                data.put(ResourceLocation.parse("tracks:sync"), Component.translatable(mod, "Create Tracks+", missing));
                original = new ModMismatchDisconnectedScreen(title, reason, data);
                client.setScreen(original);
                DiagnosticSmoke.press(client, text("find"));
                stage++;
                return;
            }
            data.put(ResourceLocation.parse("create_high_seas:engine_state"), Component.translatable(mod, "Create High Seas", missing));
            data.put(ResourceLocation.parse("create_submarine:alarm_configure"), Component.translatable(mod, "Create Deep Seas", missing));
            data.put(ResourceLocation.parse("create_submarine:second"), Component.translatable(mod, "Create Deep Seas", missing));
            original = new ModMismatchDisconnectedScreen(title, reason, data);
            client.setScreen(original);
            client.screen.resize(client, 320, 240);
            var body = client.screen.getNarrationMessage().getString();
            if (!body.contains("Create Deep Seas (create_submarine)") || !body.contains("Create High Seas")
                    || body.indexOf("Create Deep Seas") != body.lastIndexOf("Create Deep Seas")) throw new AssertionError(body);
            DiagnosticSmoke.press(client, text("find"));
            stage++;
            return;
        }
        var message = client.screen.getNarrationMessage().getString();
        if (stage == 1) {
            if (message.contains(text("searching").getString())) return;
            if (mode.equals("tracks")) {
                if (!message.contains("Create: Tracks+") || !message.contains("tracks_plus-")) throw new AssertionError(message);
                client.screen.onClose();
                DiagnosticSmoke.press(client, text("details"));
                if (client.screen != original) throw new AssertionError("Original mismatch not restored");
                LogUtils.getLogger().info("Tracks smoke: found Create: Tracks+ and restored original without downloading");
                stage = 4;
                client.stop();
                return;
            }
            if (!message.contains("Create Deep Seas [BETA]") || !message.contains("create_submarine-")) throw new AssertionError(message);
            if (mode.equals("install") && !message.contains("create_submarine-3.4.8.jar")) {
                DiagnosticSmoke.press(client, text("older"));
                return;
            }
            DiagnosticSmoke.press(client, text("review"));
            stage++;
            return;
        }
        if (message.contains(Component.translatable("mcmoddownloader.resolving").getString())) return;
        if (stage == 2 && (!message.contains("mva5q4qZ") || !message.contains("create_submarine-"))) throw new AssertionError(message);
        if (mode.equals("install")) {
            if (stage == 2) {
                if (!message.contains("create_submarine-3.4.8.jar")) throw new AssertionError(message);
                DiagnosticSmoke.press(client, Component.translatable("mcmoddownloader.install"));
                stage = 3;
                return;
            }
            if (stage == 3) {
                var quit = Component.translatable("mcmoddownloader.quit");
                if (client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                        .noneMatch(b -> b.active && b.getMessage().getString().equals(quit.getString()))) return;
                try {
                    if (!Swap.status(LoadedMods.gameDirectory()).equals("WAITING")
                            || !Swap.snapshot(LoadedMods.gameDirectory()).equals(before)) throw new AssertionError("Files changed before exit");
                } catch (IOException ex) { throw new UncheckedIOException(ex); }
                LogUtils.getLogger().info("Create+ recovery: exact Deep Seas verified, no changes until game exits");
                DiagnosticSmoke.press(client, quit);
                stage = 4;
                return;
            }
        }
        client.screen.onClose();
        client.screen.onClose();
        DiagnosticSmoke.press(client, text("details"));
        if (client.screen != original) throw new AssertionError("Original mismatch not restored");
        LogUtils.getLogger().info("Missing smoke: grouped channels, reached Deep Seas review, cancelled and restored original");
        client.stop();
    }

    private static Component text(String key) {
        return Component.translatable("mcmoddownloader.recovery." + key);
    }
}
