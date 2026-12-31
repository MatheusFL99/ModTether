package dev.mcmoddownloader.client;

import static dev.mcmoddownloader.client.ManagerScreen.text;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.install.CurseForge;
import dev.mcmoddownloader.install.Modrinth;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Synthetic CurseForge descriptors and a real public Modrinth lookup. No file transfer. */
public final class SourcesSmoke {
    private static int ticks;
    private static int step;

    public static void tick(Minecraft client) {
        if (!client.isRunning() || client.getOverlay() != null || client.screen == null) return;
        if (++ticks > 1800) throw new AssertionError("Sources timeout at " + step);
        if (ticks % 6 != 0) return;
        var screen = client.screen;
        var message = screen.getNarrationMessage().getString();
        switch (step) {
            case 0 -> {
                if (!(screen instanceof TitleScreen)) return;
                press(client, text("open"));
                if (active(client, text("source", "Modrinth")) != null) throw new AssertionError("Provider should be hidden");
                client.setScreen(new ManagerScreen(screen, new dev.mcmoddownloader.install.DownloadQueue(), true));
                client.screen.resize(client, 320, 240);
                field(client).setValue("Create");
                press(client, text("source", "Modrinth"));
            }
            case 1 -> {
                if (!CurseForge.configured() && (!message.contains(text("cf_key").getString())
                        || active(client, text("search")) != null)) throw new AssertionError(message);
                press(client, text("source", "CurseForge"));
                if (!field(client).getValue().equals("Create") || active(client, text("search")) == null) {
                    throw new AssertionError("Lost query or default provider");
                }
                press(client, text("source", "Modrinth"));
                var restricted = fixture(null);
                var available = fixture(URI.create("https://mediafilez.forgecdn.net/files/6000/123/create-1.21.1-6.0.10.jar"));
                client.setScreen(new CurseFilesScreen((ManagerScreen) screen,
                        new Modrinth.Project("123", "Create", "Fixture", "Lab"), List.of(restricted, available)));
            }
            case 2 -> {
                if (!message.contains(text("cf_manual").getString()) || active(client, text("cf_match")) != null
                        || active(client, text("copy_page")) == null) throw new AssertionError(message);
                press(client, Component.translatable("mcmoddownloader.next"));
            }
            case 3 -> {
                if (!message.contains(text("cf_consent").getString())) throw new AssertionError(message);
                press(client, text("cf_match"));
            }
            case 4 -> {
                if (message.contains(text("loading").getString())) return;
                if (!message.contains("LNytGWDc / UjX6dr61") || !message.contains("CurseForge  123 / 6000123")) {
                    throw new AssertionError(message);
                }
                press(client, CommonComponents.GUI_BACK);
            }
            case 5 -> {
                if (!message.contains(text("cf_consent").getString())) throw new AssertionError(message);
                LogUtils.getLogger().info("F5 smoke: provider switch, manual restriction, Create match and back OK");
                client.stop();
            }
            default -> throw new AssertionError(step);
        }
        step++;
    }

    private static CurseForge.File fixture(URI url) {
        return new CurseForge.File("123", "6000123", "create-1.21.1-6.0.10.jar", "release", Instant.EPOCH,
                19123767, "0e97e49837bed766e6f28a4c95b04885d6acc353", url, "create");
    }

    private static EditBox field(Minecraft client) {
        return client.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                .findFirst().orElseThrow();
    }

    private static Button active(Minecraft client, Component label) {
        return client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.active && b.getMessage().getString().equals(label.getString())).findFirst().orElse(null);
    }

    private static void press(Minecraft client, Component label) {
        var button = active(client, label);
        if (button == null) throw new AssertionError(label.getString());
        button.onPress();
    }
}
