package dev.mcmoddownloader.smoke;

import static dev.mcmoddownloader.smoke.DiagnosticSmoke.press;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.core.BuildPlatform;
import com.google.gson.JsonParser;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.ServerProfile;
import dev.mcmoddownloader.install.CurseForge;
import dev.mcmoddownloader.install.ServerProfiles;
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
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Local development fixture for two endpoints and consented changes to the exact Create JAR below. */
final class ProfilesSmoke {
    private static final String PATCH = BuildPlatform.TARGET.loaderVersion();
    private static final String OTHER_PATCH = PATCH.equals("21.1.269") ? "21.1.268" : "21.1.269";
    private static final Path GAME = Path.of(".").toAbsolutePath().normalize();
    private static final String FIRST = "127.0.0.1:25565";
    private static final String SECOND = "127.0.0.1:25566";
    private static final boolean CREATE = "create".equals(System.getProperty("mcmoddownloader.profilesSmoke"));
    private static final String MODE = System.getProperty("mcmoddownloader.profilesSmoke");
    private static final boolean MIGRATION = MODE.equals("migration");
    private static final Map<String, String> MODS = Map.of("create", "6.0.10");
    private static final Map<String, String> FILES = Map.of("create-1.21.1-6.0.10.jar",
            "11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b");
    private static int ticks;
    private static int step;
    private static String lastMessage;
    private static Map<String, String> beforeActive;
    private static Map<String, String> beforeDisabled;
    private static String beforeStatus;
    private static Path beforeTransaction;
    private static String exported;

    static void tick(Minecraft client) {
        if (!client.isRunning() || client.getOverlay() != null || client.screen == null) return;
        if (++ticks > 1800) throw new AssertionError("Profile smoke stalled at " + step + ": "
                + client.screen.getNarrationMessage().getString());
        if (ticks % 6 != 0) return;
        try {
            if (MODE.equals("transfer") || MIGRATION) runTransfer(client);
            else if (Set.of("disable", "enable", "check").contains(MODE)) runSwitch(client);
            else run(client);
        }
        catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    private static Button find(Minecraft client, Component label) {
        return buttons(client).stream().filter(button -> button.getMessage().equals(label) && button.active)
                .findFirst().orElse(null);
    }

    private static void runTransfer(Minecraft client) throws IOException {
        String message = client.screen.getNarrationMessage().getString();
        var previous = Map.of("create", "6.0.9", "visual", "1");
        if (!message.equals(lastMessage)) {
            lastMessage = message;
            return;
        }
        switch (step) {
            case 0 -> {
                if (!(client.screen instanceof TitleScreen)) return;
                checkInstance();
                if (!LoadedMods.snapshot().versionOf("create").orElseThrow().equals("6.0.10")) {
                    throw new AssertionError("Unexpected loaded Create version");
                }
                beforeActive = Swap.snapshot(GAME);
                beforeDisabled = Swap.disabled(GAME);
                beforeStatus = Swap.status(GAME);
                beforeTransaction = Swap.current(GAME);
                ServerProfiles.save(GAME, FIRST, null, new ServerProfile("1.21.1", PATCH, MODS));
                ServerProfiles.save(GAME, SECOND, null, new ServerProfile("1.21.1", PATCH, previous));
                prepareServers(client);
                client.options.hideServerAddress = true;
                press(client, text("open"));
                client.screen.resize(client, 320, 240);
                press(client, text("servers"));
            }
            case 1 -> open(client, 0);
            case 2 -> {
                var export = find(client, text("profile_export"));
                if (export == null) return;
                client.screen.resize(client, 320, 240);
                press(client, text("profile_export"));
            }
            case 3 -> {
                Path folder = GAME.resolve(".mcmoddownloader/profile-exchange");
                if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) return;
                try (var files = Files.list(folder)) {
                    var json = files.filter(path -> path.getFileName().toString().endsWith(".json")).toList();
                    if (json.isEmpty()) return;
                    if (json.size() != 1) throw new AssertionError("Unexpected exported files");
                    exported = json.getFirst().getFileName().toString();
                    if (!message.contains(text("profile_exported", exported).getString())) return;
                    String contents = Files.readString(json.getFirst());
                    Files.writeString(folder.resolve("incompatible.json"), contents.replace(PATCH, OTHER_PATCH),
                            java.nio.file.StandardOpenOption.CREATE_NEW);
                    var portable = JsonParser.parseString(contents).getAsJsonObject();
                    if (portable.get("schema").getAsInt() != 2
                            || !portable.getAsJsonObject("platform").get("loader").getAsString().equals("neoforge")
                            || contents.contains("127.0.0.1") || contents.contains("endpointHash")) {
                        throw new AssertionError("Export disclosed endpoint");
                    }
                    if (MIGRATION) {
                        exported = "legacy.json";
                        portable.remove("platform");
                        portable.addProperty("schema", 1);
                        portable.addProperty("minecraft", "1.21.1");
                        portable.addProperty("neoForge", PATCH);
                        Files.writeString(folder.resolve(exported), portable.toString(), java.nio.file.StandardOpenOption.CREATE_NEW);
                    }
                }
                unchangedSwitch();
                checkProfile(FIRST, MODS);
                checkProfile(SECOND, previous);
                DiagnosticSmoke.capture(client, "transfer-export.png");
                press(client, CommonComponents.GUI_BACK);
            }
            case 4 -> {
                if (find(client, text("profile_import")) != null) {
                    press(client, CommonComponents.GUI_BACK);
                    return;
                }
                if (buttons(client).stream().filter(b -> b.getMessage().equals(text("profile"))).count() != 2) return;
                open(client, 1);
            }
            case 5 -> {
                var control = find(client, text("profile_import"));
                if (control == null) return;
                control.onPress();
            }
            case 6 -> {
                var wrong = find(client, Component.literal("incompatible.json"));
                if (wrong == null) return;
                wrong.onPress();
            }
            case 7 -> {
                if (!message.contains(text("profile_incompatible", "1.21.1", "NeoForge " + OTHER_PATCH, "1.21.1", "NeoForge " + PATCH).getString())) return;
                if (find(client, text("profile_import_confirm")) != null) throw new AssertionError("Incompatible import");
                checkProfile(SECOND, previous);
                unchangedSwitch();
                DiagnosticSmoke.capture(client, "transfer-incompatible.png");
                press(client, CommonComponents.GUI_BACK);
                press(client, text("profile_import"));
            }
            case 8, 11 -> {
                var file = buttons(client).stream().filter(button -> button.active
                        && button.getMessage().getString().contains(exported)).findFirst().orElse(null);
                if (file == null) return;
                file.onPress();
            }
            case 9 -> {
                var confirm = find(client, text("profile_import_confirm"));
                if (confirm == null) return;
                unchangedSwitch();
                checkProfile(SECOND, previous);
                if (!message.contains("6.0.9 → 6.0.10") || !message.contains(text("profile_exclude", "visual", "1").getString())) {
                    throw new AssertionError("Missing import differences");
                }
                DiagnosticSmoke.capture(client, "transfer-review.png");
                press(client, CommonComponents.GUI_CANCEL);
            }
            case 10 -> {
                unchangedSwitch();
                checkProfile(FIRST, MODS);
                checkProfile(SECOND, previous);
            }
            case 12 -> {
                var confirm = find(client, text("profile_import_confirm"));
                if (confirm == null) return;
                unchangedSwitch();
                checkProfile(SECOND, previous);
                confirm.onPress();
            }
            case 13 -> {
                if (!message.contains(text("profile_saved").getString())) return;
                unchangedSwitch();
                checkProfile(FIRST, MODS);
                checkProfile(SECOND, MODS);
                if (MIGRATION) {
                    try (var profiles = Files.list(GAME.resolve(".mcmoddownloader/profiles"))) {
                        for (var file : profiles.toList()) {
                            var profile = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                            if (profile.get("schema").getAsInt() != 2 || !profile.has("platform")) {
                                throw new AssertionError("Missing migrated profile");
                            }
                        }
                    }
                    LogUtils.getLogger().info("F6 migration smoke: legacy import and schema 2 persistence OK");
                }
                DiagnosticSmoke.capture(client, "transfer-imported.png");
                LogUtils.getLogger().info("F6 transfer smoke: OK, export, review, cancel, import, endpoint isolation, JAR and journal verified");
                client.stop();
            }
            default -> throw new AssertionError(step);
        }
        step++;
    }

    private static void runSwitch(Minecraft client) throws IOException {
        String message = client.screen.getNarrationMessage().getString();
        if (!message.equals(lastMessage)) {
            lastMessage = message;
            return;
        }
        switch (step) {
            case 0 -> {
                if (!(client.screen instanceof TitleScreen)) return;
                beforeActive = Swap.snapshot(GAME);
                beforeDisabled = Swap.disabled(GAME);
                beforeStatus = Swap.status(GAME);
                beforeTransaction = Swap.current(GAME);
                boolean disabled = MODE.equals("enable");
                if (!beforeActive.equals(disabled ? Map.of() : FILES)
                        || !beforeDisabled.equals(disabled ? FILES : Map.of())
                        || !beforeStatus.equals(MODE.equals("disable") ? "NONE" : "APPLIED")
                        || LoadedMods.snapshot().versionOf("create").isPresent() == disabled) {
                    throw new AssertionError("Unexpected switch fixture " + MODE);
                }
                if (!disabled && !LoadedMods.snapshot().versionOf("create").orElseThrow().equals("6.0.10")) {
                    throw new AssertionError("Unexpected loaded Create version");
                }
                if (!MODE.equals("disable")) verifySwitchBackup();
                if (MODE.equals("check")) {
                    checkProfile(FIRST, MODS);
                    checkProfile(SECOND, Map.of());
                    if (Swap.history(GAME).size() != 2 || Swap.history(GAME).stream()
                            .anyMatch(item -> !item.status().equals("APPLIED"))) throw new AssertionError("History");
                    LogUtils.getLogger().info("F6 switch smoke: check OK, Create 6.0.10 loaded, hashes, backups and two applied batches verified");
                    client.stop();
                    return;
                }
                if (MODE.equals("disable")) {
                    ServerProfiles.save(GAME, FIRST, null, new ServerProfile("1.21.1", PATCH, MODS));
                    ServerProfiles.save(GAME, SECOND, null, new ServerProfile("1.21.1", PATCH, Map.of()));
                }
                checkProfile(FIRST, MODS);
                checkProfile(SECOND, Map.of());
                prepareServers(client);
                client.options.hideServerAddress = true;
                press(client, text("open"));
                client.screen.resize(client, 320, 240);
                press(client, text("servers"));
            }
            case 1 -> open(client, MODE.equals("disable") ? 1 : 0);
            case 2 -> {
                var apply = find(client, text("profile_apply"));
                if (apply == null) return;
                client.screen.resize(client, 320, 240);
                apply = find(client, text("profile_apply"));
                unchangedSwitch();
                apply.onPress();
            }
            case 3 -> {
                if (MODE.equals("disable")) {
                    var extra = buttons(client).stream().filter(button -> button.active
                            && button.getMessage().getString().contains("create-1.21.1-6.0.10.jar")).findFirst().orElse(null);
                    if (extra == null) return;
                    extra.onPress();
                    DiagnosticSmoke.capture(client, "switch-disable-selection.png");
                    press(client, text("profile_review_button"));
                } else {
                    if (find(client, text("confirm")) == null) return;
                    step = 5;
                    return;
                }
            }
            case 4 -> {
                if (find(client, text("confirm")) == null) return;
                unchangedSwitch();
                DiagnosticSmoke.capture(client, "switch-disable-review.png");
                press(client, CommonComponents.GUI_CANCEL);
                unchangedSwitch();
                press(client, text("profile_review_button"));
            }
            case 5 -> {
                if (find(client, text("confirm")) == null) return;
                unchangedSwitch();
                DiagnosticSmoke.capture(client, "switch-" + MODE + "-review.png");
                press(client, text("confirm"));
            }
            case 6 -> {
                var quit = find(client, Component.translatable("mcmoddownloader.quit"));
                if (quit == null) return;
                if (!message.contains(text("local_restart").getString()) || !Swap.status(GAME).equals("WAITING")
                        || !beforeActive.equals(Swap.snapshot(GAME)) || !beforeDisabled.equals(Swap.disabled(GAME))) {
                    throw new AssertionError("Changes applied before JVM exit");
                }
                checkProfile(FIRST, MODS);
                checkProfile(SECOND, Map.of());
                DiagnosticSmoke.capture(client, "switch-" + MODE + "-ready.png");
                LogUtils.getLogger().info("F6 switch smoke: {} OK, exact snapshots unchanged while WAITING, profiles isolated", MODE);
                quit.onPress();
            }
            default -> throw new AssertionError(step);
        }
        step++;
    }

    private static void unchangedSwitch() throws IOException {
        if (!beforeActive.equals(Swap.snapshot(GAME)) || !beforeDisabled.equals(Swap.disabled(GAME))
                || !beforeStatus.equals(Swap.status(GAME)) || !java.util.Objects.equals(beforeTransaction, Swap.current(GAME))) {
            throw new AssertionError("Review or cancellation changed the instance");
        }
    }

    private static void verifySwitchBackup() throws IOException {
        if (beforeTransaction == null) throw new AssertionError("Missing backup transaction");
        for (var item : FILES.entrySet()) {
            var backup = beforeTransaction.resolve("backup").resolve(item.getKey());
            if (!Swap.sha512(backup).equals(item.getValue())) throw new AssertionError("Invalid Create backup");
        }
    }

    private static void run(Minecraft client) throws IOException {
        var message = client.screen.getNarrationMessage().getString();
        if (!message.equals(lastMessage)) {
            lastMessage = message;
            return;
        }
        if (message.contains(text("profile_loading").getString()) || message.contains(text("profile_writing").getString())) return;
        if (message.contains("127.0.0.1")) throw new AssertionError("Address exposed");
        switch (step) {
            case 0 -> {
                if (!(client.screen instanceof TitleScreen)) return;
                checkInstance();
                prepareServers(client);
                client.options.hideServerAddress = true;
                press(client, text("open"));
                client.screen.resize(client, 320, 240);
                if (!CurseForge.configured() || buttons(client).stream().anyMatch(button ->
                        button.getMessage().equals(text("source", "Modrinth")) || button.getMessage().getString().contains("CurseForge"))) {
                    throw new AssertionError("Unexpected provider state");
                }
                press(client, text("servers"));
            }
            case 1 -> {
                DiagnosticSmoke.capture(client, "servers.png");
                open(client, 0);
            }
            case 2 -> {
                client.screen.resize(client, 320, 240);
                if (CREATE) {
                    expect(message, "profile_none", 1);
                    press(client, text("profile_create"));
                    press(client, text("profile_review_button"));
                    press(client, CommonComponents.GUI_CANCEL);
                    press(client, CommonComponents.GUI_CANCEL);
                    if (ServerProfiles.load(GAME, FIRST) != null) throw new AssertionError("Cancel saved a profile");
                    press(client, text("profile_create"));
                } else {
                    expect(message, "profile_match", "create", "6.0.10");
                    press(client, text("profile_edit"));
                    toggle(client);
                }
                press(client, text("profile_review_button"));
                press(client, text("profile_save"));
            }
            case 3 -> {
                expect(message, "profile_saved");
                checkProfile(FIRST, CREATE ? MODS : Map.of());
                press(client, CommonComponents.GUI_BACK);
                open(client, 1);
            }
            case 4 -> {
                if (CREATE) {
                    expect(message, "profile_none", 1);
                    press(client, text("profile_create"));
                    toggle(client);
                } else {
                    expect(message, "profile_extra", "create", "6.0.10");
                    press(client, text("profile_edit"));
                    press(client, text("profile_active"));
                }
                press(client, text("profile_review_button"));
                press(client, text("profile_save"));
            }
            case 5 -> {
                expect(message, "profile_saved");
                checkProfile(SECOND, CREATE ? Map.of() : MODS);
                checkProfile(FIRST, CREATE ? MODS : Map.of());
                DiagnosticSmoke.capture(client, "profile.png");
                press(client, text("profile_delete"));
                press(client, CommonComponents.GUI_CANCEL);
                checkProfile(SECOND, CREATE ? Map.of() : MODS);
                if (CREATE) {
                    finish(client);
                    return;
                }
                press(client, text("profile_delete"));
                press(client, text("profile_delete"));
            }
            case 6 -> {
                expect(message, "profile_deleted");
                if (ServerProfiles.load(GAME, SECOND) != null) throw new AssertionError("Profile still present");
                checkProfile(FIRST, Map.of());
                press(client, CommonComponents.GUI_BACK);
                open(client, 0);
            }
            case 7 -> {
                expect(message, "profile_extra", "create", "6.0.10");
                press(client, text("profile_delete"));
                press(client, text("profile_delete"));
            }
            case 8 -> {
                expect(message, "profile_deleted");
                if (ServerProfiles.load(GAME, FIRST) != null) throw new AssertionError("Profile still present");
                finish(client);
            }
            default -> throw new AssertionError(step);
        }
        step++;
    }

    private static void finish(Minecraft client) throws IOException {
        checkInstance();
        LogUtils.getLogger().info("F6 profiles smoke: {} OK, two endpoints, active JAR and journal unchanged",
                CREATE ? "create" : "verify");
        client.stop();
    }

    private static void checkInstance() throws IOException {
        if (!Swap.snapshot(GAME).equals(FILES) || !Swap.status(GAME).equals("NONE")) throw new AssertionError("Unexpected lab");
    }

    private static void prepareServers(Minecraft client) throws IOException {
        var file = GAME.resolve("servers.dat");
        var servers = new ServerList(client);
        if ((CREATE || MODE.equals("disable") || MODE.equals("transfer") || MIGRATION) && Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            servers.add(new ServerData("F6 Lab", "127.0.0.1", ServerData.Type.OTHER), false);
            servers.add(new ServerData("F6 Lab", SECOND, ServerData.Type.OTHER), false);
            servers.save();
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file)) throw new AssertionError("List");
        servers.load();
        if (servers.size() != 2 || !servers.get(0).ip.equals("127.0.0.1") || !servers.get(1).ip.equals(SECOND)
                || !servers.get(0).name.equals("F6 Lab") || !servers.get(1).name.equals("F6 Lab")) throw new AssertionError("Endpoints");
    }

    private static void checkProfile(String endpoint, Map<String, String> expected) throws IOException {
        if (!ServerProfiles.load(GAME, endpoint).mods().equals(expected)) throw new AssertionError("Profile changed");
    }

    private static void expect(String message, String key, Object... args) {
        if (!message.contains(text(key, args).getString())) throw new AssertionError(step + ": " + message);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("mcmoddownloader.manager." + key, args);
    }

    private static List<Button> buttons(Minecraft client) {
        return client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
    }

    private static void open(Minecraft client, int index) {
        buttons(client).stream().filter(b -> b.getMessage().equals(text("profile"))).toList().get(index).onPress();
    }

    private static void toggle(Minecraft client) {
        buttons(client).stream().filter(b -> b.getMessage().getString().contains("create  ·  6.0.10"))
                .findFirst().orElseThrow().onPress();
    }
}
