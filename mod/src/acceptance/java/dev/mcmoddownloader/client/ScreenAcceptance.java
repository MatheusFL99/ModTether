package dev.mcmoddownloader.client;

import static dev.mcmoddownloader.client.AcceptanceTarget.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.core.ServerComparison;
import dev.mcmoddownloader.core.ServerProfile;
import dev.mcmoddownloader.install.CurseForge;
import dev.mcmoddownloader.install.DownloadQueue;
import dev.mcmoddownloader.install.LocalMods;
import dev.mcmoddownloader.install.Modrinth;
import dev.mcmoddownloader.install.ServerProfiles;
import dev.mcmoddownloader.install.Swap;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Exercises only the disposable acceptance instance. No fixture authorizes an installation. */
public final class ScreenAcceptance {
    private record Phase(String name, Runnable enter, BooleanSupplier ready, Class<? extends Screen> screen) {}
    private static final List<Phase> phases = new ArrayList<>();
    private static final Set<String> visited = new HashSet<>();
    private static Minecraft minecraft;
    private static ManagerScreen manager;
    private static TitleScreen title;
    private static LocalMods local;
    private static LocalMods.Entry installed;
    private static ServerData server;
    private static Map<String, String> before;
    private static String beforeState;
    private static ServerProfile profileFixture;
    private static boolean createdProfileFixture;
    private static String language;
    private static int phase;
    private static int age;
    private static int totalTicks;
    private static final AtomicInteger screenshots = new AtomicInteger();
    private static volatile Throwable screenshotFailure;

    private ScreenAcceptance() {}

    public static void tick(Minecraft client, String requestedLanguage) {
        if (!Set.of("pt_br", "en_us").contains(requestedLanguage)) throw new AssertionError("Unsupported acceptance language");
        if (!client.isRunning() || client.getOverlay() != null) return;
        if (screenshotFailure != null) throw new AssertionError("Screenshot failed", screenshotFailure);
        if (++totalTicks > 4800) throw new AssertionError("Screen acceptance timed out at " + phase);
        try {
            if (minecraft == null) {
                if (!(client.screen instanceof TitleScreen screen)) return;
                minecraft = client;
                title = screen;
                language = requestedLanguage;
                initialize();
            }
            if (phase == phases.size()) {
                if (screenshots.get() != phase) return;
                require(before.equals(Swap.snapshot(LoadedMods.gameDirectory())), "UI changed active mods");
                require(beforeState.equals(Swap.status(LoadedMods.gameDirectory())), "UI changed installation journal");
                require(profileFixture.equals(ServerProfiles.load(LoadedMods.gameDirectory(), server.ip)), "Cancelled UI changed the saved profile");
                if (createdProfileFixture) ServerProfiles.save(LoadedMods.gameDirectory(), server.ip, profileFixture, null);
                require(visited.size() == 10, "Expected ten screen types, got " + visited);
                LogUtils.getLogger().info(PHASE + " screens acceptance: {} OK, {} phases, {} screen types, {} screenshots",
                        language, phases.size(), visited.size(), screenshots.get());
                client.stop();
                return;
            }
            var current = phases.get(phase);
            if (age++ == 0) current.enter.run();
            if (age > 600) throw new AssertionError("Phase timed out: " + current.name + " / " + client.screen.getNarrationMessage().getString());
            if (age < 14 || !current.ready.getAsBoolean()) return;
            require(current.screen.isInstance(client.screen), "Unexpected screen for " + current.name);
            validateLayout(client.screen);
            validateTranslation(client.screen.getNarrationMessage());
            visited.add(current.screen.getSimpleName());
            String filename = "accept-" + language + "-" + String.format("%02d", phase) + "-" + current.name + ".png";
            capture(client, filename, result -> {
                if (result.getContents() instanceof TranslatableContents contents && contents.getKey().equals("screenshot.failure")) {
                    screenshotFailure = new AssertionError(result.getString());
                }
                screenshots.incrementAndGet();
            });
            LogUtils.getLogger().info(PHASE + " screen acceptance: {} {} {} {}x{} OK",
                    language, current.name, client.screen.getClass().getSimpleName(), client.screen.width, client.screen.height);
            phase++;
            age = 0;
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void initialize() throws IOException {
        require(minecraft.getLanguageManager().getSelected().equals(language), "Wrong client language");
        require(BuildPlatform.TARGET.minecraft().equals(GAME) && BuildPlatform.TARGET.loader().id().equals(LOADER)
                && BuildPlatform.TARGET.loaderVersion().equals(PATCH), "Wrong acceptance platform");
        var game = LoadedMods.gameDirectory().toAbsolutePath().normalize();
        require(game.endsWith(LAB.resolve("ui-" + language))
                && game.toRealPath().equals(game), "Unexpected acceptance directory");
        before = Swap.snapshot(LoadedMods.gameDirectory());
        beforeState = Swap.status(LoadedMods.gameDirectory());
        local = LocalMods.scan(LoadedMods.gameDirectory(), LoadedMods.snapshot(), LoadedMods.files(), LoadedMods.directIds());
        installed = local.entries().stream().filter(entry -> entry.active() && entry.id().equals(MOD) && entry.version().equals(LATEST.installedVersion())).findFirst()
                .orElseThrow(() -> new AssertionError("Acceptance requires one installed external mod"));
        server = new ServerData(PHASE + " local", ADDRESS, ServerData.Type.OTHER);
        profileFixture = new ServerProfile(BuildPlatform.TARGET, Map.of());
        var previousProfile = ServerProfiles.load(LoadedMods.gameDirectory(), server.ip);
        require(previousProfile == null || previousProfile.equals(profileFixture), "Unexpected existing acceptance profile");
        createdProfileFixture = previousProfile == null;
        if (createdProfileFixture) ServerProfiles.save(LoadedMods.gameDirectory(), server.ip, null, profileFixture);
        verifyLanguageResource();
        var oldRelease = release("UIOld001", "1.0", "a");
        var newRelease = release("UINew001", "1.1", "b");
        var choice = new DownloadQueue.Choice(newRelease, null);

        add("manager-explore", () -> {
            press(title, ManagerScreen.text("open"));
            require(minecraft.screen instanceof ManagerScreen, "Title button did not open manager");
            manager = (ManagerScreen) minecraft.screen;
            manager.downloads.put(choice);
            manager.downloads.record(List.of(choice), true, null);
        }, ManagerScreen.class);
        add("manager-installed", () -> press(minecraft.screen, ManagerScreen.text("installed")),
                () -> minecraft.screen instanceof ManagerScreen && state(minecraft.screen, "pending") == null, ManagerScreen.class);
        add("manager-downloads", () -> press(minecraft.screen, ManagerScreen.text("downloads")), ManagerScreen.class);
        add("manager-history", () -> press(minecraft.screen, ManagerScreen.text("history")),
                () -> minecraft.screen instanceof ManagerScreen && state(minecraft.screen, "pending") == null, ManagerScreen.class);
        add("manager-servers", () -> {
            minecraft.screen.onClose();
            press(minecraft.screen, ManagerScreen.text("servers"));
        }, ManagerScreen.class);

        add("versions", () -> minecraft.setScreen(new VersionsScreen(manager, manager,
                Component.literal("UI fixture for " + BuildPlatform.TARGET.minecraft()), List.of(oldRelease, newRelease), null, null)), VersionsScreen.class);
        add("versions-next", () -> press(minecraft.screen, Component.translatable("mcmoddownloader.next")), VersionsScreen.class);
        add("versions-previous", () -> press(minecraft.screen, Component.translatable("mcmoddownloader.prev")), VersionsScreen.class);
        add("download-details", () -> minecraft.setScreen(new DownloadDetailsScreen(manager, ManagerScreen.text("queue"), List.of(choice), true)), DownloadDetailsScreen.class);
        add("download-dequeue", () -> {
            require(manager.downloads.choices().equals(List.of(choice)), "Expected one queued fixture");
            press(minecraft.screen, ManagerScreen.text("dequeue"));
            require(manager.downloads.choices().isEmpty(), "Fixture was not removed from the queue");
            require(minecraft.screen == manager, "Dequeue did not return to manager");
        }, ManagerScreen.class);

        var project = new Modrinth.Project("UIFixture", "UI fixture", "Manual file screen fixture", "Acceptance");
        var files = List.of(new CurseForge.File("123456", "1234567", "ui-first.jar", "release", Instant.EPOCH, 1, null, null, "ui-fixture"),
                new CurseForge.File("123456", "1234568", "ui-second.jar", "beta", Instant.EPOCH, 1, null, null, "ui-fixture"));
        add("manual-source-fixture", () -> minecraft.setScreen(new CurseFilesScreen(manager, project, files)), CurseFilesScreen.class);
        add("manual-source-next", () -> press(minecraft.screen, Component.translatable("mcmoddownloader.next")), CurseFilesScreen.class);

        add("local-details", () -> minecraft.setScreen(new LocalModScreen(manager, local, installed)), LocalModScreen.class);
        add("local-dependencies", () -> press(minecraft.screen, ManagerScreen.text("dependencies")),
                () -> minecraft.screen instanceof LocalModScreen && state(minecraft.screen, "state").toString().equals("DEPENDENCIES"), LocalModScreen.class);
        add("local-disable-review", () -> {
            minecraft.screen.onClose();
            press(minecraft.screen, ManagerScreen.text("disable"));
        }, () -> minecraft.screen instanceof LocalModScreen && state(minecraft.screen, "state").toString().equals("REVIEW"), LocalModScreen.class);
        add("local-cancel", () -> {
            press(minecraft.screen, CommonComponents.GUI_CANCEL);
            require(state(minecraft.screen, "state").toString().equals("DETAILS"), "Cancel did not restore local details");
        }, LocalModScreen.class);

        add("profile-view", () -> minecraft.setScreen(new ServerProfileScreen(manager, server)),
                () -> minecraft.screen instanceof ServerProfileScreen && state(minecraft.screen, "mode").toString().equals("VIEW"), ServerProfileScreen.class);
        add("profile-selection", () -> {
            if (find(minecraft.screen, ManagerScreen.text("profile_create")) != null) press(minecraft.screen, ManagerScreen.text("profile_create"));
            else press(minecraft.screen, ManagerScreen.text("profile_edit"));
        }, ServerProfileScreen.class);
        add("profile-selected", () -> press(minecraft.screen, ManagerScreen.text("profile_active")),
                () -> buttons(minecraft.screen).stream().anyMatch(b -> b.active && b.getMessage().getString().startsWith("[+]")),
                ServerProfileScreen.class);
        add("profile-review", () -> press(minecraft.screen, ManagerScreen.text("profile_review_button")),
                () -> state(minecraft.screen, "mode").toString().equals("SAVE"), ServerProfileScreen.class);
        add("profile-cancel", () -> {
            press(minecraft.screen, CommonComponents.GUI_CANCEL);
            require(state(minecraft.screen, "mode").toString().equals("EDIT"), "Cancel did not restore profile selection");
        }, ServerProfileScreen.class);
        add("profile-back", () -> press(minecraft.screen, CommonComponents.GUI_CANCEL),
                () -> state(minecraft.screen, "mode").toString().equals("VIEW"), ServerProfileScreen.class);
        add("profile-import-picker", () -> press(minecraft.screen, ManagerScreen.text("profile_import")),
                () -> minecraft.screen instanceof ServerProfileScreen && state(minecraft.screen, "mode").toString().equals("FILES"), ServerProfileScreen.class);

        add("profile-switch-extras", () -> minecraft.setScreen(new ProfileSwitchScreen(manager, server.ip, profileFixture)),
                () -> minecraft.screen instanceof ProfileSwitchScreen && state(minecraft.screen, "state").toString().equals("CHOOSE"), ProfileSwitchScreen.class);
        add("profile-switch-selection", () -> {
            click(buttons(minecraft.screen).stream().filter(button -> button.active && button.getMessage().getString().contains(installed.filename()))
                    .findFirst().orElseThrow());
        }, ProfileSwitchScreen.class);
        add("profile-switch-review", () -> {
            press(minecraft.screen, ManagerScreen.text("profile_review_button"));
        }, () -> minecraft.screen instanceof ProfileSwitchScreen && state(minecraft.screen, "state").toString().equals("REVIEW"), ProfileSwitchScreen.class);
        add("profile-switch-cancel", () -> {
            minecraft.screen.onClose();
            require(state(minecraft.screen, "state").toString().equals("CHOOSE"), "Switch cancel did not restore extras");
            try {
                require(before.equals(Swap.snapshot(LoadedMods.gameDirectory())), "Switch cancellation changed active mods");
                require(profileFixture.equals(ServerProfiles.load(LoadedMods.gameDirectory(), server.ip)), "Switch cancellation changed profile");
            } catch (IOException exception) { throw new UncheckedIOException(exception); }
        }, ProfileSwitchScreen.class);

        var manifest = new Manifest(BuildPlatform.TARGET, List.of(
                new Manifest.Requirement(installed.id(), "Installed fixture", installed.version()),
                new Manifest.Requirement("ui_missing", "Missing fixture", "1.0")));
        var comparison = new ServerComparison(manifest, Map.of("ui_missing", "a".repeat(128)), LoadedMods.snapshot());
        add("requirements-all", () -> minecraft.setScreen(new ServerRequirementsScreen(manager, server, comparison, null)), ServerRequirementsScreen.class);
        add("requirements-changes", () -> press(minecraft.screen, ManagerScreen.text("server_changes")), ServerRequirementsScreen.class);
        add("requirements-matching", () -> press(minecraft.screen, ManagerScreen.text("server_all")), ServerRequirementsScreen.class);

        add("diagnostic-waiting", () -> minecraft.setScreen(new DiagnosticScreen(manager, stalledEndpoint())), DiagnosticScreen.class);
        add("diagnostic-inspect", () -> {
            minecraft.screen.onClose();
            minecraft.setScreen(DiagnosticScreen.inspect(manager, server));
        }, () -> minecraft.screen instanceof ServerRequirementsScreen
                && state(minecraft.screen, "comparison") instanceof ServerComparison result
                && result.changes().isEmpty() && result.matching().size() == 1
                && result.matching().getFirst().id().equals(MOD)
                && result.matching().getFirst().version().equals(LATEST.installedVersion()), ServerRequirementsScreen.class);

        add("install-empty-error", () -> minecraft.setScreen(new InstallScreen(manager, manager.downloads, List.of())),
                () -> minecraft.screen instanceof InstallScreen && state(minecraft.screen, "step").toString().equals("ERROR"), InstallScreen.class);
        add("install-cancel", () -> {
            press(minecraft.screen, CommonComponents.GUI_CANCEL);
            require(minecraft.screen == manager, "Installation cancel did not return to manager");
        }, ManagerScreen.class);
    }

    private static Modrinth.Release release(String version, String number, String hash) {
        String filename = "ui-fixture-" + number + ".jar";
        return new Modrinth.Release(number, "release", Instant.EPOCH,
                new Modrinth.Artifact("UIFixture", version, filename, 1, hash.repeat(128),
                        URI.create("https://cdn.modrinth.com/data/UIFixture/versions/" + version + "/" + filename)));
    }

    private static ServerData stalledEndpoint() {
        try {
            var listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            Thread.ofPlatform().daemon().name("acceptance-status-wait").start(() -> {
                try (listener; var connection = listener.accept()) {
                    Thread.sleep(4000);
                } catch (IOException ignored) {
                    // A cancelled diagnostic may close the connection while the fixture is waiting.
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            return new ServerData("Waiting fixture", "127.0.0.1:" + listener.getLocalPort(), ServerData.Type.OTHER);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void add(String name, Runnable enter, Class<? extends Screen> screen) {
        add(name, enter, () -> true, screen);
    }

    private static void add(String name, Runnable enter, BooleanSupplier ready, Class<? extends Screen> screen) {
        phases.add(new Phase(name, enter, ready, screen));
    }

    private static Object state(Screen screen, String name) {
        try {
            Field field = screen.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(screen);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Cannot inspect acceptance state", exception);
        }
    }

    private static List<Button> buttons(Screen screen) {
        return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast).toList();
    }

    private static Button find(Screen screen, Component label) {
        return buttons(screen).stream().filter(button -> button.getMessage().getString().equals(label.getString())).findFirst().orElse(null);
    }

    private static void press(Screen screen, Component label) {
        Button button = find(screen, label);
        require(button != null && button.active, "Missing or disabled button " + label.getString() + " on " + screen.getClass().getSimpleName());
        click(button);
    }

    private static void validateLayout(Screen screen) {
        var widgets = screen.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                .filter(widget -> widget.visible).toList();
        for (var widget : widgets) {
            require(widget.getWidth() > 0 && widget.getHeight() > 0, "Nonpositive widget size");
            require(widget.getX() >= 0 && widget.getY() >= 0 && widget.getX() + widget.getWidth() <= screen.width
                    && widget.getY() + widget.getHeight() <= screen.height, "Widget outside screen: " + widget.getMessage().getString());
            validateTranslation(widget.getMessage());
        }
        var controls = buttons(screen).stream().filter(button -> button.visible).toList();
        for (int first = 0; first < controls.size(); first++) {
            for (int second = first + 1; second < controls.size(); second++) {
                var a = controls.get(first);
                var b = controls.get(second);
                require(a.getX() + a.getWidth() <= b.getX() || b.getX() + b.getWidth() <= a.getX()
                        || a.getY() + a.getHeight() <= b.getY() || b.getY() + b.getHeight() <= a.getY(),
                        "Overlapping buttons: " + a.getMessage().getString() + " / " + b.getMessage().getString());
            }
        }
    }

    private static JsonObject translations(String language) throws IOException {
        String path = "/assets/mcmoddownloader/lang/" + language + ".json";
        try (var input = ScreenAcceptance.class.getResourceAsStream(path)) {
            require(input != null, "Missing translation resource " + path);
            return JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static void verifyLanguageResource() throws IOException {
        var entries = translations(language);
        var other = translations(language.equals("pt_br") ? "en_us" : "pt_br");
        require(entries.keySet().equals(other.keySet()), "Translation key sets differ");
        var placeholder = java.util.regex.Pattern.compile("%(?:[0-9]+[$])?[A-Za-z%]");
        for (var key : entries.keySet()) {
            var expected = placeholder.matcher(entries.get(key).getAsString()).results().map(java.util.regex.MatchResult::group).toList();
            var actual = placeholder.matcher(other.get(key).getAsString()).results().map(java.util.regex.MatchResult::group).toList();
            require(expected.equals(actual), "Translation parameters differ for " + key);
            require(Language.getInstance().has(key), "Missing loaded translation " + key);
            require(Language.getInstance().getOrDefault(key).equals(entries.get(key).getAsString()), "Wrong loaded translation " + key);
        }
        LogUtils.getLogger().info(PHASE + " language acceptance: {} {} keys loaded", language, entries.size());
    }

    private static void validateTranslation(Component component) {
        if (component.getContents() instanceof TranslatableContents contents) {
            require(Language.getInstance().has(contents.getKey()), "Untranslated key " + contents.getKey());
            for (var argument : contents.getArgs()) if (argument instanceof Component nested) validateTranslation(nested);
        }
        component.getSiblings().forEach(ScreenAcceptance::validateTranslation);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
