package dev.mcmoddownloader.client;

import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.install.Swap;
import dev.mcmoddownloader.protocol.StatusQuery;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;

/** Only runs in a marked disposable PortableMC game directory. */
public final class AcceptanceLab {
    private static String mode;

    private AcceptanceLab() {}

    public static String mode(Minecraft client) {
        if (mode != null) return mode;
        if (!(client.screen instanceof TitleScreen) || client.getOverlay() != null) return "";
        Path game = client.gameDirectory.toPath().toAbsolutePath().normalize();
        if (game.endsWith(Path.of("build", "f66", "client"))) return mode = "legacy";
        if (game.getParent() == null || !game.getParent().endsWith(AcceptanceTarget.LAB)) return mode = "";
        try {
            var marker = game.resolve("acceptance-mode");
            if (!Files.isRegularFile(marker) || !marker.toRealPath().equals(marker)) return mode = "";
            String requested = Files.readString(marker).strip();
            String directory = switch (requested) {
                case "install", "upgrade" -> "client";
                case "ui-pt_br", "ui-en_us", "login-pt_br", "login-en_us" -> requested;
                default -> throw new AssertionError("Unknown Fabric acceptance mode");
            };
            if (!game.getFileName().toString().equals(directory) || !BuildPlatform.TARGET.matches(LoadedMods.snapshot())
                    || !BuildPlatform.TARGET.loader().id().equals(AcceptanceTarget.LOADER)) {
                throw new AssertionError("Wrong Fabric acceptance directory or platform");
            }
            return mode = requested;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    public static void tick(Minecraft client, String scenario) {
        if (scenario.startsWith("ui-")) ScreenAcceptance.tick(client, scenario.substring(3));
        else if (scenario.equals("install")) DownloadAcceptance.tick(client, AcceptanceTarget.PREVIOUS.version());
        else if (scenario.equals("upgrade")) DownloadAcceptance.tick(client, AcceptanceTarget.LATEST.version());
    }

    public static void verifyLogin(Minecraft client, String scenario) {
        var language = net.minecraft.locale.Language.getInstance();
        if (!language.has("mcmoddownloader.manager.open") || !language.has("mcmoddownloader.manager.installed")) {
            throw new AssertionError("Missing bundled translations");
        }
        if (Files.isRegularFile(LoadedMods.gameDirectory().resolve("expect-partial-pack"))
                && !"Fabric lab".equals(language.getOrDefault("mcmoddownloader.lab.partial"))) {
            throw new AssertionError("Partial language pack was not loaded");
        }
        if (!client.getLanguageManager().getSelected().equals(scenario.substring(6))
                || !LoadedMods.snapshot().versionOf(AcceptanceTarget.MOD).orElseThrow().equals(AcceptanceTarget.LATEST.installedVersion())) {
            throw new AssertionError("Wrong Fabric login locale or installed mod");
        }
        try (var query = new StatusQuery()) {
            var manifest = query.query(new InetSocketAddress("127.0.0.1", 25589), "127.0.0.1", 25589, 767)
                    .orElseThrow(() -> new AssertionError("Missing Fabric status extension"));
            var expected = AcceptanceTarget.LATEST;
            if (!manifest.platform().equals(BuildPlatform.TARGET) || manifest.requirements().size() != 1
                    || !manifest.requirements().getFirst().id().equals(AcceptanceTarget.MOD)
                    || !manifest.requirements().getFirst().version().equals(expected.installedVersion())
                    || !expected.hash().equals(query.hashes().get(AcceptanceTarget.MOD))
                    || !expected.hash().equals(Swap.sha512(LoadedMods.files().get(AcceptanceTarget.MOD)))) {
                throw new AssertionError("Fabric login requirement or SHA-512 mismatch");
            }
            com.mojang.logging.LogUtils.getLogger().info("F6.6 login requirement and SHA-512 OK: {}", manifest.encode());
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
