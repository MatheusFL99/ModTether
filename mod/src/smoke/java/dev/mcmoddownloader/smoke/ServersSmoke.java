package dev.mcmoddownloader.smoke;

import static dev.mcmoddownloader.smoke.DiagnosticSmoke.press;

import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.install.Swap;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Three isolated launches per language. Automatic consent is restricted to the exact Create fixture. */
final class ServersSmoke {
    private enum Phase { INSTALL, RETURN, INSPECT }

    private static final String NAME = "F4 Servers lab";
    private static final String ADDRESS = "127.0.0.1:25585";
    private static final String OLD_FILE = "create-1.21.1-6.0.9.jar";
    private static final String NEW_FILE = "create-1.21.1-6.0.10.jar";
    private static final String NEW_HASH = "11cc8fc049d2f67f6548c7abfada6b82a3adb5c7ca410a742de04bbca76e03862c518721b88d806f6e6d768a4d68531fdb903a85859b25d1484d550cc7bafd4b";
    private static final Path GAME = Path.of(".").toAbsolutePath().normalize();
    private static final Path ENTERED = GAME.resolve("servers-smoke-entered");
    private static Phase phase;
    private static String language;
    private static boolean upgrade;
    private static Map<String, String> before;
    private static List<Swap.History> history;
    private static Path transaction;
    private static int step;
    private static int ticks;
    private static int stableTicks;
    private static String lastMessage;

    static void tick(Minecraft client) {
        if (!client.isRunning() || client.getOverlay() != null) return;
        String message = client.screen == null ? "" : client.screen.getNarrationMessage().getString();
        if (++ticks > 3600) throw new AssertionError("F4 servers timed out " + phase + " / " + step + " / " + message);
        try {
            if (phase == null) {
                if (!(client.screen instanceof TitleScreen) && !(client.screen instanceof ConfirmScreen)) return;
                initialize(client);
            }
            if (phase == Phase.RETURN && step == 1 && client.player != null && client.level != null) {
                if (client.player.tickCount <= 20) return;
                if (client.getCurrentServer() == null || !ADDRESS.equals(client.getCurrentServer().ip)) {
                    throw new AssertionError("Entered an unexpected server");
                }
                verifyApplied();
                Files.writeString(ENTERED, entryMarker(), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                LogUtils.getLogger().info("F4 servers smoke [{}]: Create 6.0.10 loaded, entered world at {} after restart for more than 20 ticks", language, ADDRESS);
                client.stop();
                return;
            }
            if (client.screen == null) return;
            if (client.screen instanceof DisconnectedScreen || message.contains(mc("blocked", "").getString().strip())
                    || message.contains(text("scan_failed").getString())) throw new AssertionError(message);
            if (!message.equals(lastMessage)) {
                lastMessage = message;
                stableTicks = 0;
                return;
            }
            if (++stableTicks < 6) return;
            switch (phase) {
                case INSTALL -> install(client, message);
                case RETURN -> rejoin(client, message);
                case INSPECT -> inspect(client, message);
            }
        } catch (IOException error) { throw new UncheckedIOException(error); }
    }

    private static void initialize(Minecraft client) throws IOException {
        language = System.getProperty("mcmoddownloader.serversSmoke");
        if (!List.of("pt_br", "en_us").contains(language)
                || !GAME.equals(Path.of(System.getProperty("mcmoddownloader.serversLab")).resolve(language).normalize())
                || !GAME.toRealPath().equals(GAME)
                || !client.getLanguageManager().getSelected().equals(language)) throw new AssertionError("Unexpected server smoke language or directory");
        upgrade = language.equals("pt_br");
        verifyServerFixture();
        before = Swap.snapshot(GAME);
        history = Swap.history(GAME);
        String state = Swap.status(GAME);
        if (state.equals("NONE")) {
            if (!(client.screen instanceof TitleScreen) || Files.exists(ENTERED, LinkOption.NOFOLLOW_LINKS)
                    || !before.equals(initialFiles()) || !history.isEmpty()) throw new AssertionError("Unexpected initial server lab state");
            String loaded = LoadedMods.snapshot().versionOf("create").orElse(null);
            if (upgrade ? !"6.0.9".equals(loaded) : loaded != null) throw new AssertionError("Unexpected loaded Create before synchronization");
            phase = Phase.INSTALL;
        } else if (state.equals("APPLIED")) {
            verifyApplied();
            transaction = Swap.current(GAME);
            if (Files.exists(ENTERED, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(ENTERED, LinkOption.NOFOLLOW_LINKS) || !ENTERED.toRealPath().equals(ENTERED)
                        || !Files.readString(ENTERED, StandardCharsets.UTF_8).equals(entryMarker())
                        || !Files.isRegularFile(transaction.resolve("seen"), LinkOption.NOFOLLOW_LINKS)) {
                    throw new AssertionError("Unexpected completion marker or unconsumed return offer");
                }
                if (!(client.screen instanceof TitleScreen)) throw new AssertionError("Return offer repeated after successful entry");
                phase = Phase.INSPECT;
            } else phase = Phase.RETURN;
        } else throw new AssertionError("Unexpected transaction state " + state);
        savedServer(client, phase == Phase.INSTALL);
        LogUtils.getLogger().info("F4 servers smoke [{}]: starting {} through saved server {} at {}", language, phase, NAME, ADDRESS);
    }

    private static Map<String, String> initialFiles() {
        return upgrade ? Map.of(OLD_FILE, ManagerSmoke.OLD) : Map.of();
    }

    private static void savedServer(Minecraft client, boolean allowCreate) throws IOException {
        Path data = GAME.resolve("servers.dat");
        boolean exists = Files.exists(data, LinkOption.NOFOLLOW_LINKS);
        if (exists && (!Files.isRegularFile(data, LinkOption.NOFOLLOW_LINKS) || !data.toRealPath().equals(data))) {
            throw new AssertionError("Unsafe saved server file");
        }
        var servers = new ServerList(client);
        servers.load();
        if (!exists) {
            if (!allowCreate || servers.size() != 0 || Files.exists(GAME.resolve("servers.dat_old"), LinkOption.NOFOLLOW_LINKS)) {
                throw new AssertionError("Missing or unexpected saved server list");
            }
            servers.add(new ServerData(NAME, ADDRESS, ServerData.Type.OTHER), false);
            servers.save();
            servers.load();
        }
        if (!Files.isRegularFile(data, LinkOption.NOFOLLOW_LINKS) || servers.size() != 1
                || !servers.get(0).name.equals(NAME) || !servers.get(0).ip.equals(ADDRESS)
                || servers.get(0).type() != ServerData.Type.OTHER) throw new AssertionError("Unexpected saved server entry");
    }

    private static void verifyServerFixture() throws IOException {
        Path server = GAME.getParent().getParent().resolve("f0/server");
        if (!Swap.snapshot(server).equals(Map.of(NEW_FILE, NEW_HASH))) throw new AssertionError("Unexpected F0 server mods");
        var policy = new Properties();
        try (var input = Files.newBufferedReader(server.resolve("config/mcmoddownloader.properties"), StandardCharsets.UTF_8)) {
            policy.load(input);
        }
        if (!"required_both@6.0.10".equals(policy.getProperty("create"))) throw new AssertionError("Unexpected server requirement policy");
    }

    private static void verifyApplied() throws IOException {
        if (!"APPLIED".equals(Swap.status(GAME)) || !Swap.snapshot(GAME).equals(Map.of(NEW_FILE, NEW_HASH))
                || !LoadedMods.snapshot().versionOf("create").filter("6.0.10"::equals).isPresent()) {
            throw new AssertionError("Applied Create version or hash does not match");
        }
        Path tx = Swap.current(GAME);
        var receipt = JsonParser.parseString(Files.readString(tx.resolve("return.json"))).getAsJsonObject();
        var files = receipt.getAsJsonArray("files");
        if (!ADDRESS.equals(receipt.get("address").getAsString()) || !"modrinth".equals(receipt.get("provider").getAsString())
                || !"client".equals(receipt.get("side").getAsString()) || files.size() != 1) throw new AssertionError("Unexpected return receipt");
        var file = files.get(0).getAsJsonObject();
        if (!NEW_FILE.equals(file.get("file").getAsString()) || !NEW_HASH.equals(file.get("sha512").getAsString())
                || !"LNytGWDc".equals(file.get("project").getAsString()) || !"UjX6dr61".equals(file.get("version").getAsString())
                || !"required_both".equals(file.get("role").getAsString())) throw new AssertionError("Unexpected installed source");
        Manifest manifest = Manifest.decode(receipt.get("manifest").toString());
        if (!BuildPlatform.TARGET.equals(manifest.platform()) || manifest.requirements().size() != 1
                || !manifest.requirements().getFirst().id().equals("create")
                || !manifest.requirements().getFirst().version().equals("6.0.10")) throw new AssertionError("Unexpected applied requirements");
        Path backup = tx.resolve("backup");
        try (var paths = Files.list(backup)) {
            var originals = paths.toList();
            if (upgrade ? originals.size() != 1 || !originals.getFirst().getFileName().toString().equals(OLD_FILE)
                    || !Swap.sha512(originals.getFirst()).equals(ManagerSmoke.OLD) : !originals.isEmpty()) {
                throw new AssertionError("Unexpected backup set or hash");
            }
        }
    }

    private static void install(Minecraft client, String message) throws IOException {
        if (client.player != null || client.level != null) throw new AssertionError("Manual inspection attempted login");
        switch (step) {
            case 0 -> press(client, text("open"));
            case 1 -> press(client, text("servers"));
            case 2 -> row(client).onPress();
            case 3 -> {
                if (!comparison(client, message, false)) return;
                press(client, text("refresh"));
            }
            case 4 -> {
                if (!comparison(client, message, false)) return;
                DiagnosticSmoke.capture(client, "servers-differences-" + language + ".png");
                LogUtils.getLogger().info("F4 servers smoke [{}]: saved server requirements, versions and summary verified after refresh", language);
                press(client, mc("resolve"));
            }
            case 5 -> {
                if (!review(client, message)) return;
                DiagnosticSmoke.capture(client, "servers-review-" + language + ".png");
                press(client, CommonComponents.GUI_CANCEL);
                unchanged();
                LogUtils.getLogger().info("F4 servers smoke [{}]: cancelled verified server review before transfer, files and journal unchanged", language);
            }
            case 6 -> {
                if (!comparison(client, message, false)) return;
                unchanged();
                press(client, CommonComponents.GUI_BACK);
            }
            case 7 -> {
                Button saved = row(client);
                require(saved.getMessage().getString(), text("server_summary", 1, 1).getString());
                DiagnosticSmoke.capture(client, "servers-list-differences-" + language + ".png");
                saved.onPress();
            }
            case 8 -> {
                if (!comparison(client, message, false)) return;
                press(client, mc("resolve"));
            }
            case 9 -> {
                if (!review(client, message)) return;
                unchanged();
                press(client, mc("install"));
            }
            case 10 -> {
                if (!message.contains(mc("restart").getString())) return;
                if (!before.equals(Swap.snapshot(GAME)) || !"WAITING".equals(Swap.status(GAME))) {
                    throw new AssertionError("Server installation changed active files before exiting");
                }
                LogUtils.getLogger().info("F4 servers smoke [{}]: exact Create 6.0.10 fixture scheduled, WAITING with original files intact, closing JVM", language);
                press(client, mc("quit"));
            }
            default -> throw new AssertionError("Unexpected installation step " + step);
        }
        next();
    }

    private static void rejoin(Minecraft client, String message) throws IOException {
        if (step == 1) return;
        if (!(client.screen instanceof ConfirmScreen)) return;
        verifyApplied();
        require(message, mc("loaded", ADDRESS).getString());
        require(message, mc("return").getString());
        if (button(client, mc("rejoin")) == null) throw new AssertionError("Missing confirmed return action");
        DiagnosticSmoke.capture(client, "servers-return-" + language + ".png");
        LogUtils.getLogger().info("F4 servers smoke [{}]: APPLIED, source, backup, loaded version and return address verified", language);
        press(client, mc("rejoin"));
        next();
    }

    private static void inspect(Minecraft client, String message) throws IOException {
        if (client.player != null || client.level != null || client.screen instanceof ConfirmScreen) {
            throw new AssertionError("Matched manual inspection attempted login or repeated return offer");
        }
        switch (step) {
            case 0 -> press(client, text("open"));
            case 1 -> press(client, text("servers"));
            case 2 -> row(client).onPress();
            case 3 -> {
                if (!comparison(client, message, true)) return;
                DiagnosticSmoke.capture(client, "servers-matched-" + language + ".png");
                press(client, CommonComponents.GUI_BACK);
            }
            case 4 -> {
                require(row(client).getMessage().getString(), text("server_summary", 1, 0).getString());
                DiagnosticSmoke.capture(client, "servers-list-matched-" + language + ".png");
                verifyApplied();
                if (!before.equals(Swap.snapshot(GAME)) || !history.equals(Swap.history(GAME))) throw new AssertionError("Inspection changed the instance");
                LogUtils.getLogger().info("F4 servers smoke [{}]: saved server matched Create 6.0.10, cached summary 1/0, no resolve or login action, all checks passed", language);
                client.stop();
            }
            default -> throw new AssertionError("Unexpected inspection step " + step);
        }
        next();
    }

    private static boolean comparison(Minecraft client, String message, boolean matches) {
        if (message.contains(mc("checking").getString())) return false;
        require(message, NAME);
        require(message, "Create (create)");
        require(message, "6.0.10");
        require(message, text("server_summary", 1, matches ? 0 : 1).getString());
        if (button(client, CommonComponents.GUI_BACK) == null || button(client, text("refresh")) == null
                || button(client, mc("continue")) != null || button(client, mc("rejoin")) != null) {
            throw new AssertionError("Unexpected manual inspection actions " + message);
        }
        if (matches) {
            require(message, text("matched", 1).getString());
            if (button(client, mc("resolve")) != null) throw new AssertionError("Matched requirements offered a download");
        } else {
            require(message, upgrade ? "6.0.9" : mc("absent").getString());
            require(message, mc(upgrade ? "upgrade" : "missing").getString());
            if (button(client, mc("resolve")) == null) throw new AssertionError("Missing verified synchronization action");
        }
        return true;
    }

    private static boolean review(Minecraft client, String message) {
        if (message.contains(mc("resolving").getString())) return false;
        require(message, mc("warning", 1).getString());
        require(message, "LNytGWDc / UjX6dr61");
        require(message, NEW_HASH);
        require(message, NEW_FILE);
        require(message, "6.0.10");
        if (upgrade) {
            require(message, "6.0.9 → 6.0.10");
            require(message, mc("backup", OLD_FILE).getString());
        } else if (message.contains(OLD_FILE)) throw new AssertionError("Unexpected previous file in absence fixture");
        if (button(client, mc("install")) == null || button(client, CommonComponents.GUI_CANCEL) == null) {
            throw new AssertionError("Unexpected server installation review actions");
        }
        return true;
    }

    private static void unchanged() throws IOException {
        if (!before.equals(Swap.snapshot(GAME)) || !history.equals(Swap.history(GAME)) || !"NONE".equals(Swap.status(GAME))
                || Files.exists(GAME.resolve(".mcmoddownloader/pending"), LinkOption.NOFOLLOW_LINKS)) {
            throw new AssertionError("Cancellation or inspection changed files or journal");
        }
    }

    private static String entryMarker() { return transaction.getFileName() + "\n" + language + "\n" + NEW_HASH + "\n"; }
    private static void next() { step++; stableTicks = 0; }
    private static void require(String message, String expected) {
        if (!message.contains(expected)) throw new AssertionError("Missing " + expected + " / " + message);
    }
    private static Button row(Minecraft client) {
        return client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> button.active && button.getMessage().getString().startsWith(NAME)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing saved server row " + client.screen.getNarrationMessage().getString()));
    }
    private static Button button(Minecraft client, Component label) {
        return client.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(button -> button.active && button.getMessage().getString().equals(label.getString())).findFirst().orElse(null);
    }
    private static Component text(String key, Object... args) { return mc("manager." + key, args); }
    private static Component mc(String key, Object... args) { return Component.translatable("mcmoddownloader." + key, args); }
}
