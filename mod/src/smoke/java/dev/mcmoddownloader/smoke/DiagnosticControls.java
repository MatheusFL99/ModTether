package dev.mcmoddownloader.smoke;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.client.DiagnosticScreen;
import dev.mcmoddownloader.core.Manifest;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Real client with local status fixtures. Never accepts a login beyond the handshake. */
final class DiagnosticControls {
    private enum Scenario {
        INTERRUPTED, LONG_NAMES, UNSUPPORTED, MATCH, INSPECT_MATCH, INSPECT_UNSUPPORTED, INSPECT_INTERRUPTED,
        INSPECT_PLATFORM, INSPECT_INCOMPLETE, INSPECT_MIXED;

        boolean inspection() { return name().startsWith("INSPECT_"); }
    }
    private static int index;
    private static int ticks;
    private static CompletableFuture<Void> fixture;

    static void tick(Minecraft client) {
        if (!client.isRunning() || client.getOverlay() != null) return;
        if (fixture == null && !(client.screen instanceof TitleScreen)) return;
        if (++ticks > 600) throw new AssertionError("Diagnostic control stalled");
        var scenario = Scenario.values()[index];
        if (fixture == null) {
            try {
                var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
                socket.setSoTimeout(12000);
                var server = new ServerData("F2", "127.0.0.1:" + socket.getLocalPort(), ServerData.Type.OTHER);
                fixture = CompletableFuture.runAsync(() -> serve(socket, scenario));
                client.setScreen(scenario.inspection()
                        ? DiagnosticScreen.inspect(client.screen, server) : new DiagnosticScreen(client.screen, server));
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
            return;
        }
        if (!fixture.isDone()) return;
        fixture.join();
        if (scenario.inspection()) {
            if (client.screen instanceof DiagnosticScreen) return;
            var screen = client.screen;
            if (screen == null || !screen.getTitle().equals(Component.translatable("mcmoddownloader.title"))) {
                throw new AssertionError("Inspection left the comparison screen");
            }
            screen.resize(client, 320, 240);
            String message = screen.getNarrationMessage().getString();
            var expected = switch (scenario) {
                case INSPECT_MATCH -> manager("server_empty");
                case INSPECT_UNSUPPORTED -> manager("unsupported");
                case INSPECT_INTERRUPTED -> manager("unverified");
                case INSPECT_PLATFORM -> manager("server_platform_mismatch", "1.21.2", "NeoForge " + BuildPlatform.TARGET.loaderVersion(), "1.21.1", "NeoForge " + BuildPlatform.TARGET.loaderVersion());
                case INSPECT_INCOMPLETE -> manager("no_hash");
                case INSPECT_MIXED -> manager("server_summary", 2, 1);
                default -> throw new AssertionError(scenario);
            };
            if (!message.contains(expected.getString())) throw new AssertionError(message);
            for (var widget : screen.children()) {
                if (widget instanceof Button button && (button.getMessage().equals(Component.translatable("mcmoddownloader.resolve"))
                        || button.getMessage().equals(Component.translatable("mcmoddownloader.continue")))) {
                    throw new AssertionError("Unexpected login or review");
                }
            }
            if (scenario == Scenario.INSPECT_MIXED) {
                if (!message.contains("Create (create)") || !message.contains("Second (second)")) throw new AssertionError(message);
                DiagnosticSmoke.press(client, manager("server_changes"));
                var changes = screen.getNarrationMessage().getString();
                if (changes.contains("Create (create)") || !changes.contains("Second (second)")) throw new AssertionError(changes);
                DiagnosticSmoke.press(client, manager("server_all"));
                if (!message.equals(screen.getNarrationMessage().getString())) throw new AssertionError("Filter lost rows");
            }
            DiagnosticSmoke.press(client, CommonComponents.GUI_BACK);
            if (!(client.screen instanceof TitleScreen)) throw new AssertionError("Unexpected parent");
        } else if (scenario == Scenario.INTERRUPTED || scenario == Scenario.LONG_NAMES) {
            if (!(client.screen instanceof DiagnosticScreen screen)) throw new AssertionError("Unexpected login");
            String message = screen.getNarrationMessage().getString();
            if (message.contains(Component.translatable("mcmoddownloader.checking").getString())) return;
            if (scenario == Scenario.INTERRUPTED) {
                if (!message.contains(Component.translatable("mcmoddownloader.failed").getString())) {
                    throw new AssertionError("Expected unverified status");
                }
            } else {
                screen.resize(client, 320, 240);
                DiagnosticSmoke.press(client, Component.translatable("mcmoddownloader.manual"));
                if (screen.children().stream().noneMatch(widget -> widget instanceof FittingMultiLineTextWidget area
                        && area.showingScrollBar())) throw new AssertionError("Long text is not scrollable");
                DiagnosticSmoke.press(client, Component.translatable("mcmoddownloader.next"));
                if (!screen.getNarrationMessage().getString().contains("Second")) throw new AssertionError("Next page");
            }
            DiagnosticSmoke.press(client, CommonComponents.GUI_CANCEL);
        } else {
            if (!(client.screen instanceof DisconnectedScreen)) return;
            client.setScreen(new TitleScreen());
        }
        LogUtils.getLogger().info("F2 control passed: {}", scenario);
        if (++index == Scenario.values().length ||
                scenario == Scenario.INSPECT_INCOMPLETE && !Boolean.getBoolean("mcmoddownloader.serverControls")) client.stop();
        fixture = null;
    }

    private static Component manager(String key, Object... args) {
        return Component.translatable("mcmoddownloader.manager." + key, args);
    }

    private static void serve(ServerSocket listener, Scenario scenario) {
        try (listener) {
            try (var peer = listener.accept()) {
                peer.setSoTimeout(5000);
                var input = new DataInputStream(peer.getInputStream());
                handshake(input, 1);
                if (input.readUnsignedShort() != 0x0100) throw new AssertionError("Expected status request");
                if (scenario == Scenario.INTERRUPTED || scenario == Scenario.INSPECT_INTERRUPTED) return;
                var second = new Manifest.Requirement("second", "Second", "1");
                List<Manifest.Requirement> mods = switch (scenario) {
                    case LONG_NAMES -> List.of(new Manifest.Requirement("m".repeat(64), "W".repeat(128), "9".repeat(96)), second);
                    case INSPECT_INCOMPLETE -> List.of(new Manifest.Requirement("first", "First", "1"), second);
                    case INSPECT_MIXED -> List.of(new Manifest.Requirement("create", "Create", "6.0.9"), second);
                    default -> List.of();
                };
                String minecraft = scenario == Scenario.INSPECT_PLATFORM ? "1.21.2" : "1.21.1";
                String extension = scenario == Scenario.UNSUPPORTED || scenario == Scenario.INSPECT_UNSUPPORTED ? ""
                        : ",\"mcmoddownloader\":" + new Manifest(minecraft, BuildPlatform.TARGET.loaderVersion(), mods).encode();
                if (scenario == Scenario.INSPECT_INCOMPLETE) {
                    extension += ",\"mcmoddownloader_sha512\":{\"first\":\"" + "a".repeat(128) + "\"}";
                }
                byte[] json = ("{\"description\":\"Control\"" + extension + "}").getBytes(StandardCharsets.UTF_8);
                var output = peer.getOutputStream();
                varInt(output, json.length + (json.length < 128 ? 2 : 3));
                output.write(0);
                varInt(output, json.length);
                output.write(json);
            }
            if (scenario == Scenario.MATCH || scenario == Scenario.UNSUPPORTED) {
                try (var login = listener.accept()) {
                    login.setSoTimeout(5000);
                    handshake(new DataInputStream(login.getInputStream()), 2);
                }
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    // Both loopback handshakes in this fixture fit a one-byte frame length.
    private static void handshake(DataInputStream input, int intent) throws IOException {
        int length = input.readUnsignedByte();
        byte[] bytes = new byte[length];
        input.readFully(bytes);
        if (length < 7 || bytes[0] != 0 || bytes[length - 1] != intent) throw new AssertionError("Wrong intention");
    }

    private static void varInt(OutputStream output, int value) throws IOException {
        if (value >= 128) {
            output.write(value | 128);
            value >>= 7;
        }
        output.write(value);
    }
}
