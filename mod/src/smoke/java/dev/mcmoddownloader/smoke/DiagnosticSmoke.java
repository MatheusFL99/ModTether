package dev.mcmoddownloader.smoke;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.client.DiagnosticScreen;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

final class DiagnosticSmoke {
    private static int ticks;
    private static int reviewTicks;
    private static boolean started;

    static void tick(Minecraft client) {
        if (!client.isRunning() || client.getOverlay() != null) return;
        if (!started && client.screen instanceof TitleScreen title) {
            started = true;
            client.setScreen(new JoinMultiplayerScreen(title));
            press(client, Component.translatable("selectServer.direct"));
            if (!(client.screen instanceof DirectJoinServerScreen direct)) throw new AssertionError("Direct join");
            direct.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                    .findFirst().orElseThrow().setValue("127.0.0.1:25586");
            press(client, Component.translatable("selectServer.select"));
        }
        if (!started) return;
        if (!(client.screen instanceof DiagnosticScreen review)) throw new AssertionError("Expected pre-login review");
        if (++ticks > 400) throw new AssertionError("Missing Create diagnosis");
        if (!review.getNarrationMessage().getString().contains("6.0.10") || ++reviewTicks < 25) return;
        String info = review.getNarrationMessage().getString();
        if (!info.contains("Create") || !info.contains(Component.translatable("mcmoddownloader.absent").getString())) {
            throw new AssertionError(info);
        }
        if (reviewTicks == 25) {
            capture(client, "review.png");
            press(client, Component.translatable("mcmoddownloader.manual"));
        }
        if (reviewTicks < 35) return;
        capture(client, "manual.png");
        if (!review.getNarrationMessage().getString().contains(Component.translatable("mcmoddownloader.instructions").getString())) {
            throw new AssertionError("Missing manual installation instructions");
        }
        press(client, CommonComponents.GUI_CANCEL);
        if (!(client.screen instanceof JoinMultiplayerScreen)) throw new AssertionError("Cancel did not return to servers");
        LogUtils.getLogger().info("F2 smoke: Create 6.0.10 missing, manual instructions, cancelled before login");
        client.stop();
    }

    static void press(Minecraft client, Component label) {
        client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> button.active && button.getMessage().getString().equals(label.getString()))
                .findFirst().orElseThrow(() -> new AssertionError(label.getString())).onPress();
    }

    static void capture(Minecraft client, String file) {
        try (var screenshot = Screenshot.takeScreenshot(client.getMainRenderTarget())) {
            screenshot.writeToFile(Path.of(file));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
