package dev.mcmoddownloaderlab;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

/** Separate test mod. Only drives a disposable launcher instance against the loopback lab. */
@Mod(value = "downloaderlab", dist = Dist.CLIENT)
public final class LauncherProbe {
    private static final String ADDRESS = "127.0.0.1:25587";
    private int ticks;
    private int stage;
    private int worldTicks;

    public LauncherProbe() {
        NeoForge.EVENT_BUS.addListener(this::tick);
    }

    private void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        if (!client.isRunning() || client.getOverlay() != null) return;
        Path game = client.gameDirectory.toPath().toAbsolutePath().normalize();
        if (!game.endsWith(Path.of("build", "f65accept", "game")) || !Files.isRegularFile(game.resolve("enable-probe"))) return;
        if (++ticks > 1800) throw new AssertionError("Timeout in launcher stage " + stage + " " + client.screen);
        if (stage == 0 && client.screen instanceof TitleScreen title) {
            check("minecraft", "26.1.2");
            check("neoforge", "26.1.2.130");
            check("mcmoddownloader", ModList.get().getModContainerById("downloaderlab").orElseThrow().getModInfo().getVersion().toString());
            check("jade", "26.1.12+neoforge");
            var button = title.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(b -> b.getMessage().equals(Component.translatable("mcmoddownloader.manager.open")))
                    .findFirst().orElseThrow(() -> new AssertionError("Manager button missing"));
            button.onPress(new KeyEvent(GLFW.GLFW_KEY_ENTER, 0, 0));
            stage = 1;
        } else if (stage == 1 && client.screen != null && client.screen.getClass().getSimpleName().equals("ManagerScreen")) {
            client.screen.onClose();
            var join = new JoinMultiplayerScreen(client.screen);
            join.join(new ServerData("F65", ADDRESS, ServerData.Type.OTHER));
            if (client.screen == null || !client.screen.getClass().getSimpleName().equals("DiagnosticScreen")) {
                throw new AssertionError("Join bypassed the mod diagnostic");
            }
            LogUtils.getLogger().info("F6.5 launcher: packaged manager opened and diagnostic intercepted join");
            stage = 2;
        } else if (stage == 2 && client.level != null && client.player != null && client.screen == null) {
            var listener = client.getConnection();
            if (client.isLocalServer() || listener == null || !listener.isAcceptingMessages()
                    || listener.getServerData() == null || !ADDRESS.equals(listener.getServerData().ip)) {
                throw new AssertionError("Wrong multiplayer connection");
            }
            if (++worldTicks == 80) {
                LogUtils.getLogger().info("F6.5 launcher: multiplayer login complete, 80 playable ticks, {}", ADDRESS);
                stage = 3;
                client.stop();
            }
        }
    }

    private static void check(String id, String expected) {
        var actual = ModList.get().getModContainerById(id).orElseThrow().getModInfo().getVersion().toString();
        if (!expected.equals(actual)) throw new AssertionError(id + " reported " + actual);
        LogUtils.getLogger().info("F6.5 launcher: {} {}", id, actual);
    }
}
