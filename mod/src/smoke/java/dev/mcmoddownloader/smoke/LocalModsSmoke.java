package dev.mcmoddownloader.smoke;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.install.Swap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Local development fixture only. Every approval is limited to the exact Create JAR below. */
final class LocalModsSmoke {
    private enum Step { START, INSTALLED, LOCAL, PIN, UNPIN, REVIEW, CANCEL, REPEAT, READY }

    private static final String FILE = "create-1.21.1-6.0.10.jar";
    private static final String HASH = "11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b";
    private static final Map<String, String> FIXTURE = Map.of(FILE, HASH);
    private static final Path GAME = Path.of(".");
    private static final String MODE = System.getProperty("mcmoddownloader.localModsSmoke");
    private static Step step = Step.START;
    private static Map<String, String> active;
    private static Map<String, String> disabled;
    private static String status;
    private static Path transaction;
    private static int ticks;
    private static int delay;

    static void tick(Minecraft client) {
        if (!client.isRunning() || client.getOverlay() != null || client.screen == null) return;
        if (++ticks > 1800) throw new AssertionError("Local mods timed out at " + step + ": " + client.screen.getNarrationMessage().getString());
        if (delay-- > 0) return;
        try {
            run(client);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void run(Minecraft client) throws IOException {
        String message = client.screen.getNarrationMessage().getString();
        if (message.contains(text("scan_failed").getString()) || message.contains(text("local_failed").getString())) {
            throw new AssertionError(message);
        }
        switch (step) {
            case START -> {
                if (!(client.screen instanceof TitleScreen)) return;
                initialize();
                DiagnosticSmoke.press(client, text("open"));
                client.screen.resize(client, 320, 240);
                DiagnosticSmoke.press(client, text("installed"));
                step = Step.INSTALLED;
            }
            case INSTALLED -> {
                if (message.contains(text("loading").getString()) || message.contains(text("scanning").getString())) return;
                var rows = buttons(client).stream().filter(button -> button.getMessage().getString().startsWith("create  ·  6.0.10")).toList();
                if (MODE.equals("verify")) {
                    if (!rows.isEmpty() || !message.contains(text("no_installed").getString())) {
                        throw new AssertionError("Removed mod remains listed: " + message);
                    }
                    unchanged();
                    verifyBackup();
                    DiagnosticSmoke.capture(client, "local-verify.png");
                    LogUtils.getLogger().info("F4 local smoke: verify passed, Create absent from inventory and list, removal backup verified");
                    client.stop();
                    return;
                }
                if (rows.size() != 1 || !rows.getFirst().active) throw new AssertionError("Expected one Create JAR row: " + message);
                rows.getFirst().onPress();
                step = Step.LOCAL;
            }
            case LOCAL -> {
                if (button(client, text("pin")) == null && button(client, text("unpin")) == null) return;
                unchanged();
                if (MODE.equals("disable")) {
                    requireActive(client, text("pin")).onPress();
                    step = Step.PIN;
                } else {
                    pinned(client);
                    if (MODE.equals("remove")) {
                        requireActive(client, text("unpin")).onPress();
                        step = Step.UNPIN;
                    } else {
                        requireActive(client, text("enable")).onPress();
                        step = Step.REVIEW;
                    }
                }
            }
            case PIN -> {
                if (button(client, text("unpin")) == null) return;
                pinned(client);
                unchanged();
                DiagnosticSmoke.capture(client, "local-pinned.png");
                LogUtils.getLogger().info("F4 local smoke: pin persisted, version lookup and removal disabled");
                requireActive(client, text("disable")).onPress();
                step = Step.REVIEW;
            }
            case UNPIN -> {
                if (button(client, text("pin")) == null) return;
                requireActive(client, text("remove"));
                requireActive(client, text("versions"));
                unchanged();
                requireActive(client, text("remove")).onPress();
                step = Step.REVIEW;
            }
            case REVIEW -> {
                if (!reviewReady(client, message)) return;
                unchanged();
                if (MODE.equals("enable")) {
                    approve(client);
                } else {
                    DiagnosticSmoke.capture(client, "local-" + MODE + "-review.png");
                    DiagnosticSmoke.press(client, CommonComponents.GUI_CANCEL);
                    step = Step.CANCEL;
                }
            }
            case CANCEL -> {
                if (button(client, text("pin")) == null && button(client, text("unpin")) == null) return;
                unchanged();
                if (MODE.equals("disable")) pinned(client);
                else requireActive(client, text("pin"));
                LogUtils.getLogger().info("F4 local smoke: cancelled {} review, active and disabled snapshots and journal unchanged", MODE);
                requireActive(client, text(MODE)).onPress();
                step = Step.REPEAT;
            }
            case REPEAT -> {
                if (reviewReady(client, message)) {
                    unchanged();
                    approve(client);
                }
            }
            case READY -> {
                var quit = button(client, mc("quit"));
                if (quit == null || !quit.active) return;
                if (!active.equals(Swap.snapshot(GAME)) || !disabled.equals(Swap.disabled(GAME))
                        || !Swap.status(GAME).equals("WAITING")) throw new AssertionError("Local operation changed active files before exit");
                DiagnosticSmoke.capture(client, "local-" + MODE + "-ready.png");
                LogUtils.getLogger().info("F4 local smoke: {} scheduled after exit, exact Create SHA-512 and WAITING verified", MODE);
                quit.onPress();
            }
        }
        delay = 6;
    }

    private static void initialize() throws IOException {
        if (!Set.of("disable", "enable", "remove", "verify").contains(MODE)) throw new AssertionError("Unknown local smoke mode");
        active = Swap.snapshot(GAME);
        disabled = Swap.disabled(GAME);
        status = Swap.status(GAME);
        transaction = Swap.current(GAME);
        boolean loaded = LoadedMods.snapshot().versionOf("create").isPresent();
        switch (MODE) {
            case "disable", "remove" -> {
                if (!active.equals(FIXTURE) || !disabled.isEmpty() || !loaded
                        || !LoadedMods.snapshot().versionOf("create").orElseThrow().equals("6.0.10")) {
                    throw new AssertionError("Unexpected active fixture for " + MODE);
                }
            }
            case "enable" -> {
                if (!active.isEmpty() || !disabled.equals(FIXTURE) || loaded) throw new AssertionError("Unexpected disabled fixture");
            }
            case "verify" -> {
                if (!active.isEmpty() || !disabled.isEmpty() || loaded) throw new AssertionError("Removed fixture is still present");
            }
            default -> throw new AssertionError(MODE);
        }
        if (!status.equals(MODE.equals("disable") ? "NONE" : "APPLIED")) throw new AssertionError("Unexpected initial journal state " + status);
        if (!MODE.equals("disable")) verifyBackup();
    }

    private static void verifyBackup() throws IOException {
        if (transaction == null) throw new AssertionError("Missing transaction");
        Path backup = transaction.resolve("backup").resolve(FILE);
        if (!Files.isRegularFile(backup, LinkOption.NOFOLLOW_LINKS) || !HASH.equals(Swap.sha512(backup))) {
            throw new AssertionError("Missing or invalid Create backup");
        }
    }

    private static void unchanged() throws IOException {
        if (!active.equals(Swap.snapshot(GAME)) || !disabled.equals(Swap.disabled(GAME))
                || !status.equals(Swap.status(GAME)) || !java.util.Objects.equals(transaction, Swap.current(GAME))) {
            throw new AssertionError("Local files or journal changed before approval");
        }
    }

    private static void pinned(Minecraft client) {
        requireActive(client, text("unpin"));
        for (String action : List.of("versions", "remove")) {
            var control = button(client, text(action));
            if (control == null || control.active) throw new AssertionError("Pinned action was available: " + action);
        }
    }

    private static boolean reviewReady(Minecraft client, String message) {
        var confirm = button(client, text("confirm"));
        if (confirm == null || !confirm.active) return false;
        if (!message.contains(HASH) || !message.contains(FILE)) throw new AssertionError("Unexpected local review: " + message);
        return true;
    }

    private static void approve(Minecraft client) {
        requireActive(client, text("confirm")).onPress();
        step = Step.READY;
    }

    private static List<Button> buttons(Minecraft client) {
        return client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
    }

    private static Button button(Minecraft client, Component label) {
        return buttons(client).stream().filter(button -> button.getMessage().getString().equals(label.getString())).findFirst().orElse(null);
    }

    private static Button requireActive(Minecraft client, Component label) {
        var control = button(client, label);
        if (control == null || !control.active) throw new AssertionError("Missing enabled button " + label.getString());
        return control;
    }

    private static Component mc(String key, Object... args) { return Component.translatable("mcmoddownloader." + key, args); }
    private static Component text(String key, Object... args) { return mc("manager." + key, args); }
}
