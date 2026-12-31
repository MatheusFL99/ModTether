package dev.mcmoddownloader.smoke;

import static dev.mcmoddownloader.smoke.DiagnosticSmoke.press;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.install.Swap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Real catalog and a copy of the lab journal. Never approves a download. */
final class BatchSmoke {
    private static final Path GAME = Path.of(".");
    private static final Map<String, String> FILES = Map.of("create-1.21.1-6.0.9.jar", ManagerSmoke.OLD);
    private static List<Swap.History> before;
    private static int step;
    private static int ticks;
    private static String lastMessage;

    static void tick(Minecraft client) {
        if (!client.isRunning() || client.getOverlay() != null || client.screen == null || ++ticks % 6 != 0) return;
        try { run(client); }
        catch (IOException error) { throw new UncheckedIOException(error); }
    }

    private static void run(Minecraft client) throws IOException {
        var screen = client.screen;
        String message = screen.getNarrationMessage().getString();
        if (ticks > 2400) throw new AssertionError(step + " " + message);
        if (!message.equals(lastMessage)) {
            lastMessage = message;
            return;
        }
        if (message.contains(text("loading").getString()) || message.contains(text("scanning").getString())
                || message.contains(text("checking").getString())
                || message.contains(Component.translatable("mcmoddownloader.resolving").getString())) return;
        switch (step) {
            case 0 -> {
                if (!(screen instanceof TitleScreen)) return;
                before = Swap.history(GAME);
                if (!Swap.snapshot(GAME).equals(FILES) || before.size() != 1
                        || !before.getFirst().items().getFirst().sha512().equals(ManagerSmoke.OLD)) throw new AssertionError("Fixture");
                press(client, text("open"));
                client.screen.resize(client, 320, 240);
            }
            case 1 -> press(client, text("installed"));
            case 2 -> row(client, "create  ·");
            case 3 -> press(client, text("dependencies"));
            case 4 -> {
                if (!message.contains("create →") || !message.contains("neoforge")) throw new AssertionError(message);
                DiagnosticSmoke.capture(client, "dependencies.png");
                press(client, CommonComponents.GUI_BACK);
            }
            case 5 -> press(client, CommonComponents.GUI_BACK);
            case 6 -> press(client, text("updates"));
            case 7 -> press(client, CommonComponents.GUI_CANCEL);
            case 8 -> press(client, text("updates"));
            case 9 -> press(client, text("check_updates"));
            case 10 -> {
                DiagnosticSmoke.capture(client, "updates.png");
                row(client, "create  ·  6.0.9 →");
            }
            case 11 -> {
                if (!message.contains("LNytGWDc / ") || !message.contains(text("newer").getString())) throw new AssertionError(message);
                press(client, text("enqueue"));
            }
            case 12 -> {
                press(client, text("explore"));
                screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                        .findFirst().orElseThrow().setValue("Jade");
                press(client, text("search"));
            }
            case 13 -> row(client, "Jade ");
            case 14 -> {
                if (!message.contains("nvQzSEkH / ")) throw new AssertionError(message);
                press(client, text("enqueue"));
            }
            case 15 -> {
                DiagnosticSmoke.capture(client, "downloads.png");
                press(client, text("review_all", 2));
            }
            case 16, 20 -> press(client, text("review"));
            case 17, 21 -> {
                if (!message.contains("LNytGWDc / ") || !message.contains("nvQzSEkH / ")
                        || !message.contains("create-1.21.1-6.0.9.jar") || !message.contains(text("warning", 2).getString()))
                    throw new AssertionError(message);
                press(client, CommonComponents.GUI_CANCEL);
                press(client, CommonComponents.GUI_BACK);
            }
            case 18 -> press(client, text("history"));
            case 19 -> row(client, text("cancelled").getString());
            case 22 -> {
                DiagnosticSmoke.capture(client, "history.png");
                row(client, text("history_applied").getString());
            }
            case 23 -> {
                if (!message.contains(ManagerSmoke.OLD)) throw new AssertionError(message);
                press(client, CommonComponents.GUI_BACK);
                press(client, text("queue"));
                row(client, "create-");
            }
            case 24 -> {
                press(client, text("dequeue"));
                press(client, text("review_all", 1));
                if (!Swap.snapshot(GAME).equals(FILES) || !before.equals(Swap.history(GAME))
                        || !"NONE".equals(Swap.status(GAME))) throw new AssertionError("Changed instance");
                LogUtils.getLogger().info("F4 batch smoke: dependencies, updates, Create + Jade, cancel, history, review again and dequeue OK");
                client.stop();
            }
        }
        step++;
    }

    private static void row(Minecraft client, String prefix) {
        var buttons = client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
        buttons.stream().filter(button -> button.active && button.getMessage().getString().startsWith(prefix)).findFirst()
                .orElseThrow(() -> new AssertionError(prefix + " / " + client.screen.getNarrationMessage().getString()
                        + buttons.stream().map(button -> button.getMessage().getString()).toList())).onPress();
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("mcmoddownloader.manager." + key, args);
    }
}
