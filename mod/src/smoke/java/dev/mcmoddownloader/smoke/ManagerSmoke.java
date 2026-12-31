package dev.mcmoddownloader.smoke;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.install.Swap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Development client only. Never consent to anything except the two exact, single-file lab fixtures. */
final class ManagerSmoke {
    static final String OLD = "8b3b3d9b6874f31a538add81390dff26b5f9475da6349dc52fc20dbde802edfc32ead511e12291198591574d42605f916f1acbadc2437056eea615d8586bf7cf";
    private static final String NEW = "11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b";
    private static final Path GAME = Path.of(".");
    private static Map<String, String> before;
    private static String status;
    private static boolean cancelled;
    private static boolean checkingDuplicate;
    private static String lastMessage;
    private static int ticks;
    private static int delay;

    static void tick(Minecraft client) {
        if (!client.isRunning() || client.getOverlay() != null || client.screen == null) return;
        if (++ticks > 2700) throw new AssertionError("Manager timed out " + client.screen.getNarrationMessage().getString());
        if (delay-- > 0) return;
        try {
            run(client);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void run(Minecraft client) throws IOException {
        var screen = client.screen;
        var message = screen.getNarrationMessage().getString();
        if (!message.equals(lastMessage)) {
            lastMessage = message;
            delay = 4;
            return;
        }
        if (before == null) {
            if (!(screen instanceof TitleScreen)) return;
            before = Swap.snapshot(GAME);
            status = Swap.status(GAME);
            if (!before.isEmpty() && !before.equals(Map.of("create-1.21.1-6.0.9.jar", OLD))
                    && !before.equals(Map.of("create-1.21.1-6.0.10.jar", NEW))) throw new AssertionError("Unexpected lab files");
            DiagnosticSmoke.press(client, text("open"));
            client.screen.resize(client, 320, 240);
            if (before.isEmpty()) {
                search(client);
            } else DiagnosticSmoke.press(client, text("installed"));
            delay = 8;
            return;
        }
        boolean upgrade = before.containsValue(OLD);
        String target = before.isEmpty() ? "n7NADxiG" : "UjX6dr61";
        if (message.contains(text("scan_failed").getString()) || message.contains(text("local_failed").getString())) {
            throw new AssertionError(message);
        }
        if (checkingDuplicate && message.contains(text("blocked", text("current")).getString())) {
            if (!before.equals(Swap.snapshot(GAME)) || !status.equals(Swap.status(GAME))) throw new AssertionError("Duplicate changed instance");
            LogUtils.getLogger().info("F4 smoke: duplicate rejected during review, active file unchanged");
            client.stop();
            return;
        }
        if (message.contains(text("loading").getString()) || message.contains(text("scanning").getString())
                || message.contains(mc("resolving").getString())) {
            delay = 4;
            return;
        }
        if (message.contains(text("failed").getString()) || message.contains(text("empty").getString())
                || message.contains(text("blocked", "").getString().split("\n")[0].strip())) throw new AssertionError(message);
        if (upgrade && button(client, text("versions")) != null) {
            DiagnosticSmoke.press(client, text("versions"));
            delay = 8;
        } else if (screen.getTitle().equals(text("title"))) {
            boolean catalog = before.isEmpty() || checkingDuplicate;
            String prefix = catalog ? "Create  ·" : "create  ·";
            Button row = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(button -> button.getMessage().getString().startsWith(prefix)).findFirst()
                    .orElseThrow(() -> new AssertionError("Missing Create row: " + message));
            DiagnosticSmoke.capture(client, catalog ? "catalog.png" : "installed.png");
            if (!catalog) {
                String expected = upgrade ? "6.0.9" : "6.0.10";
                if (!row.getMessage().getString().contains(expected)
                        || !expected.equals(LoadedMods.snapshot().versionOf("create").orElseThrow())) throw new AssertionError(message);
                LogUtils.getLogger().info("F4 smoke: loaded and listed Create {}", expected);
                if (!upgrade) {
                    checkingDuplicate = true;
                    DiagnosticSmoke.press(client, text("explore"));
                    search(client);
                    return;
                }
            }
            row.onPress();
            delay = 8;
        } else if (screen.getTitle().equals(text("versions"))) {
            if (!message.contains("LNytGWDc / " + target)) {
                DiagnosticSmoke.press(client, mc("next"));
                delay = 3;
                return;
            }
            if (upgrade && !message.contains(text("newer").getString())) throw new AssertionError(message);
            DiagnosticSmoke.capture(client, "versions.png");
            DiagnosticSmoke.press(client, text("review_one"));
            delay = 8;
        } else if (message.contains(text("warning", 1).getString())) {
            if (checkingDuplicate) throw new AssertionError("Duplicate offered");
            if (!message.contains("LNytGWDc / " + target) || !message.contains(upgrade ? NEW : OLD)
                    || upgrade && !message.contains(mc("backup", "create-1.21.1-6.0.9.jar").getString())) throw new AssertionError(message);
            if (!cancelled) {
                DiagnosticSmoke.capture(client, "queue.png");
                DiagnosticSmoke.press(client, CommonComponents.GUI_CANCEL);
                if (!before.equals(Swap.snapshot(GAME)) || !status.equals(Swap.status(GAME))) throw new AssertionError("Cancel changed instance");
                cancelled = true;
                LogUtils.getLogger().info("F4 smoke: cancelled review of {} before download", target);
            } else DiagnosticSmoke.press(client, mc("install"));
            delay = 6;
        } else if (message.contains(text("restart").getString())) {
            if (!before.equals(Swap.snapshot(GAME)) || !"WAITING".equals(Swap.status(GAME))) throw new AssertionError("Unexpected state");
            LogUtils.getLogger().info("F4 smoke: scheduled {} after exit", target);
            DiagnosticSmoke.press(client, mc("quit"));
        }
    }

    private static void search(Minecraft client) {
        client.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                .findFirst().orElseThrow().setValue("Create");
        DiagnosticSmoke.press(client, text("search"));
    }

    private static Button button(Minecraft client, Component label) {
        return client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> button.active && button.getMessage().getString().equals(label.getString()))
                .findFirst().orElse(null);
    }

    private static Component mc(String key, Object... args) { return Component.translatable("mcmoddownloader." + key, args); }
    private static Component text(String key, Object... args) { return mc("manager." + key, args); }
}
