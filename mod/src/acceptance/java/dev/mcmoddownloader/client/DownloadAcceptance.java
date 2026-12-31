package dev.mcmoddownloader.client;

import static dev.mcmoddownloader.client.AcceptanceTarget.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.install.Swap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Real Modrinth acceptance with two pinned versions in a disposable client. */
public final class DownloadAcceptance {
    private enum Step { TITLE, SEARCH, RESULTS, LOCAL, VERSIONS, REVIEW, CANCELLED, DOWNLOAD, FINISHED }
    private static Step step = Step.TITLE;
    private static Step lastStep;
    private static Fixture wanted;
    private static Fixture installed;
    private static Path game;
    private static Map<String, String> before;
    private static String initialState;
    private static Instant started;
    private static int delay;
    private static int pages;
    private static boolean cancelled;

    private DownloadAcceptance() {}

    public static void tick(Minecraft client, String requestedVersion) {
        if (!client.isRunning() || client.getOverlay() != null || client.screen == null) return;
        if (delay-- > 0) return;
        if (started == null) started = Instant.now();
        if (Duration.between(started, Instant.now()).toSeconds() > 180) {
            throw new AssertionError("Download acceptance timed out in " + step + ": " + client.screen.getNarrationMessage().getString());
        }
        try { run(client, requestedVersion); }
        catch (IOException failure) { throw new UncheckedIOException(failure); }
    }

    private static void run(Minecraft client, String requestedVersion) throws IOException {
        if (lastStep != step) {
            LogUtils.getLogger().info(PHASE + " download: {}", step);
            lastStep = step;
        }
        String message = client.screen.getNarrationMessage().getString();
        if (step != Step.TITLE && message.contains(ManagerScreen.text("blocked", "").getString().lines().findFirst().orElseThrow().strip())) {
            throw new AssertionError("Download blocked in " + step + ": " + message);
        }
        switch (step) {
            case TITLE -> {
                if (!(client.screen instanceof TitleScreen)) return;
                game = LoadedMods.gameDirectory().toAbsolutePath().normalize();
                if (!game.endsWith(LAB.resolve("client"))
                        || !game.toRealPath().equals(game)
                        || !BuildPlatform.TARGET.minecraft().equals(GAME)
                        || !BuildPlatform.TARGET.loader().id().equals(LOADER)
                        || !BuildPlatform.TARGET.loaderVersion().equals(PATCH)) {
                    throw new AssertionError("Unexpected download acceptance platform or lab");
                }
                wanted = LATEST.version().equals(requestedVersion) ? LATEST : PREVIOUS.version().equals(requestedVersion) ? PREVIOUS : null;
                if (wanted == null) throw new AssertionError("Unapproved acceptance version");
                before = Swap.snapshot(game);
                initialState = Swap.status(game);
                if (!initialState.equals("NONE") && !initialState.equals("APPLIED")) throw new AssertionError("Unexpected pending transaction");
                var loaded = LoadedMods.snapshot().versionOf(MOD);
                installed = loaded.isEmpty() ? null : loaded.get().equals(LATEST.installedVersion()) ? LATEST
                        : loaded.get().equals(PREVIOUS.installedVersion()) ? PREVIOUS : null;
                if (wanted == PREVIOUS ? loaded.isPresent() : installed != PREVIOUS) {
                    throw new AssertionError("Unexpected installed mod");
                }
                if (installed != null && !installed.hash().equals(before.get(installed.file()))) throw new AssertionError("Installed mod hash mismatch");
                if (installed == null && before.keySet().stream().anyMatch(name -> name.toLowerCase().startsWith(MOD))) {
                    throw new AssertionError("Unloaded mod in lab");
                }
                press(client, ManagerScreen.text("open"));
                step = Step.SEARCH;
                delay = 6;
            }
            case SEARCH -> {
                if (!(client.screen instanceof ManagerScreen)) throw new AssertionError("Manager missing");
                if (installed != null) {
                    press(client, ManagerScreen.text("installed"));
                    step = Step.LOCAL;
                } else {
                    client.screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast)
                            .findFirst().orElseThrow().setValue(TITLE);
                    press(client, ManagerScreen.text("search"));
                    step = Step.RESULTS;
                }
                delay = 6;
            }
            case RESULTS -> {
                var row = findPrefix(client, TITLE + " 🔍  ·");
                if (row == null) row = findPrefix(client, TITLE + "  ·");
                if (row == null) { rejectCatalogFailure(message); return; }
                press(row);
                step = Step.VERSIONS;
                delay = 6;
            }
            case LOCAL -> {
                if (client.screen instanceof ManagerScreen) {
                    var row = findPrefix(client, MOD + "  ·  " + installed.installedVersion());
                    if (row == null) { rejectCatalogFailure(message); return; }
                    press(row);
                    delay = 6;
                } else if (client.screen instanceof LocalModScreen) {
                    press(client, ManagerScreen.text("versions"));
                    step = Step.VERSIONS;
                    delay = 6;
                } else throw new AssertionError("Unexpected local screen");
            }
            case VERSIONS -> {
                if (!(client.screen instanceof VersionsScreen)) { rejectCatalogFailure(message); return; }
                if (!message.contains(PROJECT + " / " + wanted.version())) {
                    if (++pages > 64) throw new AssertionError("Pinned version absent from compatible catalog");
                    press(client, mc("next"));
                    delay = 3;
                    return;
                }
                if (!message.contains(wanted.file()) || !message.contains(wanted.number())) throw new AssertionError("Version identity mismatch");
                press(client, ManagerScreen.text("review_one"));
                step = Step.REVIEW;
                delay = 6;
            }
            case REVIEW -> {
                if (!(client.screen instanceof InstallScreen)) throw new AssertionError("Install review missing");
                if (find(client, mc("install")) == null) { rejectCatalogFailure(message); return; }
                if (!message.contains(PROJECT + " / " + wanted.version()) || !message.contains(wanted.hash())
                        || !message.contains(wanted.file()) || !message.contains(ManagerScreen.text("warning", 1).getString())
                        || installed != null && !message.contains(mc("backup", installed.file()).getString())) {
                    throw new AssertionError("Review differs from approved one-file identity: " + message);
                }
                unchanged();
                if (!cancelled) {
                    press(client, CommonComponents.GUI_CANCEL);
                    step = Step.CANCELLED;
                    delay = 4;
                } else {
                    press(client, mc("install"));
                    step = Step.DOWNLOAD;
                    delay = 6;
                }
            }
            case CANCELLED -> {
                if (!(client.screen instanceof VersionsScreen)) throw new AssertionError("Cancel did not return to versions");
                unchanged();
                LogUtils.getLogger().info(PHASE + " download acceptance: cancelled review {}, files and journal unchanged", wanted.version());
                cancelled = true;
                press(client, ManagerScreen.text("review_one"));
                step = Step.REVIEW;
                delay = 6;
            }
            case DOWNLOAD -> {
                if (!(client.screen instanceof InstallScreen)) throw new AssertionError("Install progress missing");
                if (!message.contains(ManagerScreen.text("restart").getString())) { rejectCatalogFailure(message); return; }
                if (!before.equals(Swap.snapshot(game)) || !Swap.status(game).equals("WAITING")) throw new AssertionError("Files changed before JVM exit");
                Path tx = Swap.current(game);
                Path staged = tx.resolve("staging").resolve(wanted.file());
                if (!Files.isRegularFile(staged, LinkOption.NOFOLLOW_LINKS) || Files.size(staged) != wanted.size()
                        || !Swap.sha512(staged).equals(wanted.hash())) throw new AssertionError("Downloaded bytes differ from approved artifact");
                try (var entries = Files.list(tx.resolve("staging"))) {
                    if (entries.count() != 1) throw new AssertionError("Unapproved dependency downloaded");
                }
                var receipt = JsonParser.parseString(Files.readString(tx.resolve("catalog.json"))).getAsJsonObject();
                var files = receipt.getAsJsonArray("files");
                if (files.size() != 1 || !receipt.get("minecraft").getAsString().equals(GAME)
                        || !receipt.get("loader").getAsString().equals(LOADER)
                        || !receipt.get("loaderVersion").getAsString().equals(PATCH)) throw new AssertionError("Receipt platform mismatch");
                var file = files.get(0).getAsJsonObject();
                if (!file.get("provider").getAsString().equals("modrinth") || !file.get("project").getAsString().equals(PROJECT)
                        || !file.get("version").getAsString().equals(wanted.version()) || !file.get("sha512").getAsString().equals(wanted.hash())) {
                    throw new AssertionError("Receipt provenance mismatch");
                }
                var evidence = new JsonObject();
                evidence.addProperty("project", PROJECT);
                evidence.addProperty("version", wanted.version());
                evidence.addProperty("file", wanted.file());
                evidence.addProperty("sha512", wanted.hash());
                evidence.addProperty("transaction", tx.getFileName().toString());
                if (installed != null) evidence.addProperty("backupExpected", installed.file());
                Files.writeString(game.resolve("download-acceptance-result.json"), evidence.toString());
                LogUtils.getLogger().info(PHASE + " download acceptance: staged {} from cdn.modrinth.com, SHA-512 {}, waiting for exit", wanted.file(), wanted.hash());
                step = Step.FINISHED;
                press(client, mc("quit"));
            }
            case FINISHED -> { }
        }
    }

    private static void unchanged() throws IOException {
        if (!before.equals(Swap.snapshot(game)) || !initialState.equals(Swap.status(game))) throw new AssertionError("Cancel or review changed active instance");
    }

    private static void rejectCatalogFailure(String message) {
        for (String key : new String[] {"failed", "scan_failed", "local_failed", "empty", "none"}) {
            if (message.contains(ManagerScreen.text(key).getString())) throw new AssertionError("Catalog failure: " + message);
        }
    }

    private static Component mc(String key, Object... args) { return Component.translatable("mcmoddownloader." + key, args); }
    private static Button find(Minecraft client, Component text) {
        return client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> button.active && button.getMessage().getString().equals(text.getString())).findFirst().orElse(null);
    }
    private static Button findPrefix(Minecraft client, String prefix) {
        return client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> button.active && button.getMessage().getString().startsWith(prefix)).findFirst().orElse(null);
    }
    private static void press(Minecraft client, Component text) {
        var button = find(client, text);
        if (button == null) throw new AssertionError("Missing action " + text.getString());
        press(button);
    }
    private static void press(Button button) { click(button); }
}
