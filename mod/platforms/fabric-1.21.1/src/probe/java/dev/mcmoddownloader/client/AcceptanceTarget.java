package dev.mcmoddownloader.client;

import java.nio.file.Path;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class AcceptanceTarget {
    static final String PHASE = "F6.6";
    static final String GAME = "1.21.1";
    static final String LOADER = "fabric";
    static final String PATCH = "0.20.1";
    static final Path LAB = Path.of("build", "f66accept");
    static final String ADDRESS = "127.0.0.1:25589";
    static final String MOD = "lithium";
    static final String TITLE = "Lithium";
    record Fixture(String version, String number, String installedVersion, String file, long size, String hash) {}
    static final String PROJECT = "gvQqBUqZ";
    static final Fixture LATEST = new Fixture("N08Z8wog", "mc1.21.1-0.15.4-fabric", "0.15.4+mc1.21.1",
            "lithium-fabric-0.15.4+mc1.21.1.jar", 797454,
            "182064b00e6315e2255b857eaab8eb759e6b042ebd4cc8b855ff0d93f875a5a7188fac49f878d7b29d4ef7e6b6341190ad7f6f6f39f4a6d2c62003468b08e4c6");
    static final Fixture PREVIOUS = new Fixture("XQJtuOTA", "mc1.21.1-0.15.3-fabric", "0.15.3+mc1.21.1",
            "lithium-fabric-0.15.3+mc1.21.1.jar", 797398,
            "8c576d519121b0c2521101d2209eccd85d560b097fcb847aa54c51cd0d3f3947676f01c8d99913f514487c8e0972a1cf5f3da0c9ef0ec9bacdf2baeb4eb7d1a7");

    private AcceptanceTarget() {}

    static void click(Button button) {
        button.onPress();
    }

    static void capture(Minecraft client, String filename, Consumer<Component> callback) {
        Screenshot.grab(client.gameDirectory, filename, client.getMainRenderTarget(), callback);
    }
}
