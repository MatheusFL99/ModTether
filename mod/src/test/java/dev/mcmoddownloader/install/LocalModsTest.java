package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import dev.mcmoddownloader.core.ModInventory;
import dev.mcmoddownloader.core.ServerProfile;
import dev.mcmoddownloader.install.Swap.LocalAction;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalModsTest {
    @TempDir Path game;
    private Path mods;
    private final Map<String, Path> owners = new HashMap<>();
    private final Map<String, String> inventory = new HashMap<>();

    @BeforeEach void setup() throws Exception {
        mods = Files.createDirectory(game.resolve("mods"));
        inventory.put("minecraft", TARGET.minecraft());
        inventory.put("neoforge", TARGET.loaderVersion());
        install("mcmoddownloader", "");
    }

    private Path install(String id, String extra) throws IOException {
        Path file = mods.resolve(id + ".jar");
        try (var zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("META-INF/neoforge.mods.toml"));
            zip.write(("""
                    modLoader="javafml"
                    loaderVersion="[4,)"
                    license="MIT"
                    [[mods]]
                    modId="%s"
                    version="1"
                    """.formatted(id) + extra).getBytes(StandardCharsets.UTF_8));
        }
        inventory.put(id, "1");
        owners.put(id, file);
        return file;
    }

    private LocalMods scan() throws IOException {
        return LocalMods.scan(game, new ModInventory(inventory), owners, Set.copyOf(owners.keySet()));
    }

    private static final String ENDPOINT = "localhost:25565";

    private ServerProfile saveProfile(Map<String, String> ids) throws IOException {
        var profile = new ServerProfile(TARGET.minecraft(), TARGET.loaderVersion(), ids);
        ServerProfiles.save(game, ENDPOINT, ServerProfiles.load(game, ENDPOINT), profile);
        return profile;
    }

    private void inactive(String name, String declarations) throws IOException {
        var file = mods.resolve(name);
        Files.write(file, zip(Map.of("META-INF/neoforge.mods.toml",
                ("modLoader='javafml'\nloaderVersion='[4,)'\nlicense='MIT'\n" + declarations)
                        .getBytes(StandardCharsets.UTF_8))));
        var bucket = Files.createDirectories(game.resolve(".mcmoddownloader/disabled").resolve(Swap.sha512(file)));
        Files.move(file, bucket.resolve(name));
    }

    @Test void profileKeepsPersonalFilesAndChecksDependenciesOfRetainedMods() throws Exception {
        install("api", "");
        install("personal", "[[dependencies.personal]]\nmodId='api'\ntype='required'\nversionRange='[1,2)'\n");
        var profile = saveProfile(Map.of());
        var before = Swap.snapshot(game);
        var view = scan();
        assertTrue(view.reviewProfile(ENDPOINT, profile, Set.of()).changes().isEmpty());
        var api = view.extras(profile).getFirst();
        assertThrows(Metadata.DependencyConflict.class, () -> view.reviewProfile(ENDPOINT, profile, Set.of(api)));
        assertEquals(2, view.reviewProfile(ENDPOINT, profile, Set.copyOf(view.extras(profile))).changes().size());
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void profileChecksFinalBatchAndRejectsStaleConfirmation() throws Exception {
        install("personal", "");
        install("previous", "");
        inactive("api.jar", "[[mods]]\nmodId='api'\nversion='1'\n");
        inactive("new.jar", "[[mods]]\nmodId='consumer'\nversion='1'\n"
                + "[[dependencies.consumer]]\nmodId='api'\ntype='required'\n");
        var view = scan();
        var missing = saveProfile(Map.of("consumer", "1"));
        assertThrows(Metadata.DependencyConflict.class, () -> view.reviewProfile(ENDPOINT, missing, Set.of()));
        var target = saveProfile(Map.of("consumer", "1", "api", "1"));
        var previous = view.extras(target).getLast();
        var plan = view.reviewProfile(ENDPOINT, target, Set.of(previous));
        assertEquals(List.of("previous", "api", "consumer"), plan.changes().stream().map(LocalMods.Entry::id).toList());
        saveProfile(Map.of());
        assertThrows(IOException.class, plan::schedule);
        saveProfile(target.mods());
        view.setPinned(previous, true);
        assertThrows(IOException.class, plan::schedule);
        assertThrows(LocalMods.Pinned.class, () -> view.reviewProfile(ENDPOINT, target, Set.of(view.extras(target).getLast())));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void profileSwitchesWholeBundleOnlyWithConsentAndKeepsMatchingSharedFiles() throws Exception {
        var file = install("alpha", "[[mods]]\nmodId='beta'\nversion='1'\n");
        owners.put("beta", file);
        inventory.put("beta", "1");
        inactive("new.jar", "[[mods]]\nmodId='alpha'\nversion='2'\n[[mods]]\nmodId='beta'\nversion='1'\n");
        var view = scan();
        assertTrue(view.extras(saveProfile(Map.of("beta", "1"))).isEmpty());
        var target = saveProfile(Map.of("alpha", "2", "beta", "1"));
        assertThrows(LocalMods.Unavailable.class, () -> view.reviewProfile(ENDPOINT, target, Set.of()));
        var plan = view.reviewProfile(ENDPOINT, target, Set.of(view.extras(target).getFirst()));
        assertEquals(2, plan.changes().size());
        assertEquals("NONE", Swap.status(game));
    }

    @Test void profileRejectsMissingAmbiguousOrPinnedVersionsAndForeignPlatform() throws Exception {
        var target = saveProfile(Map.of("alpha", "1"));
        assertThrows(LocalMods.Unavailable.class, () -> scan().reviewProfile(ENDPOINT, target, Set.of()));
        String declaration = "[[mods]]\nmodId='alpha'\nversion='1'\n";
        inactive("alpha.jar", declaration);
        var view = scan();
        view.setPinned(view.entries().getFirst(), true);
        assertThrows(LocalMods.Pinned.class, () -> view.reviewProfile(ENDPOINT, target, Set.of()));
        inactive("other.jar", declaration + "# different bytes");
        assertThrows(LocalMods.Unavailable.class, () -> scan().reviewProfile(ENDPOINT, target, Set.of()));
        var foreign = new ServerProfile("1.21.2", TARGET.loaderVersion(), Map.of());
        ServerProfiles.save(game, ENDPOINT, target, foreign);
        assertThrows(IOException.class, () -> scan().reviewProfile(ENDPOINT, foreign, Set.of()));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void profileForAnotherEnabledNeoForgePatchCannotBeApplied() throws Exception {
        String other = TARGET.loaderVersion().equals("21.1.268") ? "21.1.269" : "21.1.268";
        var target = new ServerProfile(TARGET.minecraft(), other, Map.of());
        ServerProfiles.save(game, ENDPOINT, null, target);
        var before = Swap.snapshot(game);
        assertThrows(IOException.class, () -> scan().reviewProfile(ENDPOINT, target, Set.of()));
        assertEquals(target, ServerProfiles.load(game, ENDPOINT));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void groupsSharedOwnersAndExcludesManagerAndEmbeddedIds() throws Exception {
        var bundle = install("coremod", "[[mods]]\nmodId='other'\nversion='2'\n");
        owners.put("other", bundle);
        owners.put("nested", bundle);
        inventory.put("other", "2");
        inventory.put("nested", "3");
        var view = LocalMods.scan(game, new ModInventory(inventory), owners, Set.of("coremod", "other", "mcmoddownloader"));
        assertEquals(1, view.entries().size());
        var entry = view.entries().getFirst();
        assertEquals(Map.of("coremod", "1", "other", "2"), entry.versions());
        assertDoesNotThrow(() -> view.review(entry, LocalAction.DISABLE));
        var forged = new LocalMods.Entry("mcmoddownloader.jar", entry.sha512(), entry.versions(), true, false);
        assertThrows(IOException.class, () -> view.review(forged, LocalAction.REMOVE_ACTIVE));
        assertThrows(IOException.class, () -> view.setPinned(forged, true));
    }

    @Test void activeDependentsBlockDisableAndRemovalWithoutChangingFiles() throws Exception {
        install("api", "");
        install("consumer", "[[dependencies.consumer]]\nmodId='api'\ntype='required'\nversionRange='[1,2)'\n");
        var view = scan();
        var before = Swap.snapshot(game);
        for (var action : new LocalAction[]{LocalAction.DISABLE, LocalAction.REMOVE_ACTIVE}) {
            var error = assertThrows(Metadata.DependencyConflict.class, () -> view.review(view.entries().getFirst(), action));
            assertEquals("consumer", error.owner());
            assertEquals("api", error.dependency());
            assertDoesNotThrow(() -> view.review(view.entries().getLast(), action));
        }
        assertEquals("NONE", Swap.status(game));
        assertEquals(before, Swap.snapshot(game));
    }

    @Test void disabledJarCanBeRemovedWithoutItsMissingDependencyButNotEnabled() throws Exception {
        Path file = install("consumer", "[[dependencies.consumer]]\nmodId='missing'\ntype='required'\n");
        var bucket = Files.createDirectories(game.resolve(".mcmoddownloader/disabled").resolve(Swap.sha512(file)));
        Files.move(file, bucket.resolve(file.getFileName()));
        owners.remove("consumer");
        inventory.remove("consumer");
        var view = scan();
        var entry = view.entries().getFirst();
        assertFalse(entry.active());
        assertThrows(Metadata.DependencyConflict.class, () -> view.review(entry, LocalAction.ENABLE));
        assertDoesNotThrow(() -> view.review(entry, LocalAction.REMOVE_DISABLED));
        var pinned = view.setPinned(entry, true);
        assertThrows(LocalMods.Pinned.class, () -> view.review(pinned, LocalAction.REMOVE_DISABLED));
        assertTrue(scan().entries().getFirst().pinned());
    }

    @Test void pinPersistsForSameFileAfterRenameAndInvalidatesRemovalReview() throws Exception {
        Path file = install("example", "");
        var view = scan();
        var entry = view.entries().getFirst();
        var removal = view.review(entry, LocalAction.REMOVE_ACTIVE);
        var pinned = view.setPinned(entry, true);
        assertThrows(IOException.class, removal::schedule);
        assertThrows(LocalMods.Pinned.class, () -> view.review(pinned, LocalAction.REMOVE_ACTIVE));
        assertDoesNotThrow(() -> view.review(pinned, LocalAction.DISABLE));
        owners.put("example", Files.move(file, mods.resolve("renamed.jar")));
        var reopened = scan();
        assertTrue(reopened.entries().getFirst().pinned());
        reopened.setPinned(reopened.entries().getFirst(), false);
        assertFalse(scan().entries().getFirst().pinned());
        assertEquals("NONE", Swap.status(game));
    }

    @Test void rejectsUnexpectedMarkerWithoutDeletingIt() throws Exception {
        var file = install("example", "");
        var view = scan();
        var entry = view.setPinned(view.entries().getFirst(), true);
        var marker = game.resolve(".mcmoddownloader/pins").resolve(Swap.sha512(file));
        Files.writeString(marker, "unrelated");
        assertThrows(IOException.class, () -> view.setPinned(entry, false));
        assertEquals("unrelated", Files.readString(marker));
    }

    @Test void localChangesBetweenReviewAndConfirmationRequireNewReview() throws Exception {
        var file = install("example", "");
        var view = scan();
        var entry = view.entries().getFirst();
        var review = view.review(entry, LocalAction.DISABLE);
        Files.writeString(file, "changed externally");
        assertThrows(IOException.class, review::schedule);
        assertThrows(IOException.class, () -> view.setPinned(entry, true));
        assertThrows(IOException.class, () -> view.dependencies(entry));
        assertEquals("NONE", Swap.status(game));
        assertEquals("changed externally", Files.readString(file));
    }

    @Test void dependencyDetailsUseLoadedVersionsAndKeepAllTypesAndSides() throws Exception {
        install("api", "");
        install("consumer", """
                [[dependencies.consumer]]
                modId='api'
                type='required'
                versionRange='[2,3)'
                side='SERVER'
                [[dependencies.consumer]]
                modId='api'
                type='incompatible'
                versionRange='[1,2)'
                side='CLIENT'
                [[dependencies.consumer]]
                modId='missing'
                type='optional'
                versionRange='[1,)'
                """);
        var view = scan();
        var entry = view.entries().stream().filter(mod -> mod.id().equals("consumer")).findFirst().orElseThrow();
        var before = Swap.snapshot(game);
        var details = view.dependencies(entry);
        assertEquals(List.of(
                new LocalMods.Detail("consumer", "api", "incompatible", "[1,2)", "CLIENT", "1", true, false),
                new LocalMods.Detail("consumer", "api", "required", "[2,3)", "SERVER", "1", false, false),
                new LocalMods.Detail("consumer", "missing", "optional", "[1,)", "BOTH", null, false, false)), details);
        assertThrows(UnsupportedOperationException.class, () -> details.clear());
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void dependencyDetailsIncludeEmbeddedDeclarationsAndDisabledInventory() throws Exception {
        Path outer = install("consumer", "");
        install("api", "");
        byte[] inner = zip(Map.of("META-INF/neoforge.mods.toml", """
                modLoader='javafml'
                loaderVersion='[4,)'
                [[mods]]
                modId='inner'
                version='2'
                [[mods]]
                modId='extra'
                version='3'
                [[dependencies.inner]]
                modId='api'
                type='optional'
                versionRange='[1,2)'
                side='CLIENT'
                """.getBytes(StandardCharsets.UTF_8)));
        String outerToml = """
                modLoader='javafml'
                loaderVersion='[4,)'
                [[mods]]
                modId='consumer'
                version='1'
                [[dependencies.consumer]]
                modId='inner'
                versionRange='[2]'
                """;
        String index = """
                {"jars":[{"identifier":{"group":"test","artifact":"inner"},
                "version":{"range":"[2,)","artifactVersion":"2"},"path":"META-INF/jarjar/inner.jar"}]}
                """;
        Files.write(outer, zip(Map.of("META-INF/neoforge.mods.toml", outerToml.getBytes(StandardCharsets.UTF_8),
                "META-INF/jarjar/metadata.json", index.getBytes(StandardCharsets.UTF_8), "META-INF/jarjar/inner.jar", inner)));
        owners.put("inner", outer); owners.put("extra", outer);
        inventory.put("inner", "2"); inventory.put("extra", "3");
        var view = LocalMods.scan(game, new ModInventory(inventory), owners, Set.of("consumer", "api", "mcmoddownloader"));
        var entry = view.entries().stream().filter(mod -> mod.id().equals("consumer")).findFirst().orElseThrow();
        assertEquals(List.of(
                new LocalMods.Detail("consumer", "extra", "embedded", "[3]", "BOTH", "3", true, true),
                new LocalMods.Detail("consumer", "inner", "required", "[2]", "BOTH", "2", true, true),
                new LocalMods.Detail("inner", "api", "optional", "[1,2)", "CLIENT", "1", true, false)), view.dependencies(entry));
        var bucket = Files.createDirectories(game.resolve(".mcmoddownloader/disabled").resolve(Swap.sha512(outer)));
        Files.move(outer, bucket.resolve(outer.getFileName()));
        for (String id : List.of("consumer", "inner", "extra")) { owners.remove(id); inventory.remove(id); }
        var disabled = scan();
        var disabledEntry = disabled.entries().stream().filter(mod -> mod.id().equals("consumer")).findFirst().orElseThrow();
        assertFalse(disabledEntry.active());
        var details = disabled.dependencies(disabledEntry);
        assertNull(details.get(0).loadedVersion());
        assertFalse(details.get(0).matches());
        assertNull(details.get(1).loadedVersion());
        assertFalse(details.get(1).matches());
        assertEquals("1", details.get(2).loadedVersion());
        assertTrue(details.get(2).matches());
        assertEquals("NONE", Swap.status(game));
    }

    private static byte[] zip(Map<String, byte[]> entries) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
