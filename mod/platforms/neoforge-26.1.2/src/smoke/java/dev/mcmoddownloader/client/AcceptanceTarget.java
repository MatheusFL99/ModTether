package dev.mcmoddownloader.client;

import java.nio.file.Path;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

final class AcceptanceTarget {
    static final String PHASE = "F6.5";
    static final String GAME = "26.1.2";
    static final String LOADER = "neoforge";
    static final String PATCH = "26.1.2.130";
    static final Path LAB = Path.of("build", "neoforge-26.1.2", "accept");
    static final String ADDRESS = "127.0.0.1:25587";
    static final String MOD = "jade";
    static final String TITLE = "Jade";
    record Fixture(String version, String number, String file, long size, String hash) {
        String installedVersion() { return number; }
    }
    static final String PROJECT = "nvQzSEkH";
    static final Fixture LATEST = new Fixture("Pr1h4azo", "26.1.12+neoforge",
            "Jade-mc26.1-NeoForge-26.1.12.jar", 1028720,
            "f4573527b106aa5beedbe6c0945181f01c04a01b8711d815ba6b20c1f136bd22a32bea67169e24be895d380d7360b8ad8a2a9531de11c0150224a31be4f3b173");
    static final Fixture PREVIOUS = new Fixture("5jKeKXwB", "26.1.11+neoforge",
            "Jade-mc26.1-NeoForge-26.1.11.jar", 1030012,
            "99edc3c7a5c741790b0b621076c4e213f4d5d0db51cf0cde4b078831e7cf6aeeb121b5e4babd4039ceec38fb2e0fa6a9e64f05ddc4b7644794f1276321369c56");

    private AcceptanceTarget() {}

    static void click(Button button) {
        button.onPress(new KeyEvent(GLFW.GLFW_KEY_ENTER, 0, 0));
    }

    static void capture(Minecraft client, String filename, Consumer<Component> callback) {
        Screenshot.grab(client.gameDirectory, filename, client.getMainRenderTarget(), 1, callback);
    }
}
