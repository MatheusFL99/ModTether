package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import dev.mcmoddownloader.core.ServerProfile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ServerProfilesTest {
    @TempDir Path game;
    private static final String SERVER = "example.test:25565";
    private final ServerProfile first = new ServerProfile(TARGET.minecraft(), TARGET.loaderVersion(), Map.of("create", "6.0.10"));
    private final ServerProfile second = new ServerProfile(TARGET.minecraft(), TARGET.loaderVersion(), Map.of("visual", "1"));

    private Path directory() { return game.resolve(".mcmoddownloader/profiles"); }

    private String otherNeoForge() {
        return first.neoForge().equals("21.1.268") ? "21.1.269" : "21.1.268";
    }

    private Path exchange() { return game.resolve(".mcmoddownloader/profile-exchange"); }

    private Path exportFirst() throws IOException {
        ServerProfiles.save(game, SERVER, null, first);
        return exchange().resolve(ServerProfiles.exportProfile(game, SERVER, first));
    }

    @Test void profileFromAnotherMinecraftVersionIsRejectedWithoutChangingFiles() throws Exception {
        var path = exportFirst();
        byte[] before = Files.readAllBytes(path);
        String otherGame = TARGET.minecraft().equals("26.1.2") ? "1.21.1" : "26.1.2";
        var other = new ServerProfile(otherGame, TARGET.loaderVersion(), first.mods());
        assertThrows(ServerProfiles.Incompatible.class,
                () -> ServerProfiles.preview(game, path.getFileName().toString(), other));
        assertArrayEquals(before, Files.readAllBytes(path));
        assertEquals(first, ServerProfiles.load(game, SERVER));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void portableCopyIsPrivateAndOnlyConfirmationChangesSelectedEndpoint() throws Exception {
        var jar = Files.writeString(Files.createDirectory(game.resolve("mods")).resolve("personal.jar"), "keep");
        var path = exportFirst();
        String name = path.getFileName().toString();
        String json = Files.readString(path);
        assertEquals("{\"schema\":2,\"format\":\"mcmoddownloader-profile\",\"platform\":{\"minecraft\":\"" + TARGET.minecraft() + "\","
                + "\"loader\":\"neoforge\",\"loaderVersion\":\"" + first.neoForge() + "\"},\"mods\":{\"create\":\"6.0.10\"}}", json);
        assertEquals(List.of(name), ServerProfiles.imports(game));
        var another = ServerProfiles.exportProfile(game, SERVER, first);
        assertNotEquals(name, another);
        assertEquals(json, Files.readString(path));
        String other = "example.test:25566";
        var reviewed = ServerProfiles.preview(game, name, second);
        assertEquals(first, reviewed);
        assertNull(ServerProfiles.load(game, other));
        ServerProfiles.importProfile(game, other, null, name, reviewed, second);
        assertEquals(first, ServerProfiles.load(game, other));
        var empty = new ServerProfile(TARGET.minecraft(), TARGET.loaderVersion(), Map.of());
        ServerProfiles.save(game, SERVER, first, empty);
        var clear = ServerProfiles.exportProfile(game, SERVER, empty);
        ServerProfiles.importProfile(game, other, first, clear, ServerProfiles.preview(game, clear, first), first);
        assertEquals(empty, ServerProfiles.load(game, other));
        assertEquals(empty, ServerProfiles.load(game, SERVER));
        assertEquals("keep", Files.readString(jar));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void changedSourceOrDestinationCannotReplaceReviewedSelection() throws Exception {
        var path = exportFirst();
        var name = path.getFileName().toString();
        var reviewed = ServerProfiles.preview(game, name, first);
        var original = Files.readString(path);
        Files.writeString(path, original.replace("6.0.10", "6.0.9"));
        String other = "other.test:25565";
        assertThrows(IOException.class, () -> ServerProfiles.importProfile(game, other, null, name, reviewed, first));
        assertNull(ServerProfiles.load(game, other));
        Files.writeString(path, original);
        ServerProfiles.save(game, other, null, second);
        assertThrows(IOException.class, () -> ServerProfiles.importProfile(game, other, null, name, reviewed, first));
        assertThrows(IOException.class, () -> ServerProfiles.exportProfile(game, other, first));
        assertEquals(second, ServerProfiles.load(game, other));
        assertEquals(List.of(name), ServerProfiles.imports(game));
    }

    @Test void rejectsDifferentGameAndLoaderBeforeReviewAndAtConfirmation() throws Exception {
        var name = exportFirst().getFileName().toString();
        for (var platform : List.of(new ServerProfile("1.21.2", first.neoForge(), Map.of()),
                new ServerProfile(first.minecraft(), otherNeoForge(), Map.of()))) {
            assertThrows(ServerProfiles.Incompatible.class, () -> ServerProfiles.preview(game, name, platform));
            assertThrows(ServerProfiles.Incompatible.class,
                    () -> ServerProfiles.importProfile(game, SERVER, first, name, first, platform));
        }
        assertEquals(first, ServerProfiles.load(game, SERVER));
    }

    @Test void rejectsNonPortableMalformedAndUnboundedProfiles() throws Exception {
        var path = exportFirst();
        var name = path.getFileName().toString();
        var json = Files.readString(path);
        for (var invalid : List.of(Files.readString(file(SERVER)), json.replace("profile", "other"),
                json.replace("\"schema\":2", "\"schema\":1"), json + "{}", json.replace("create", "minecraft"),
                json.replace("create", "../escape"), json.replace("6.0.10", "https://example.test"),
                json.replace("\"mods\":", "\"mods\":{},\"mods\":"), json.replace("\"create\":", "\"create\":\"2\",\"create\":"),
                json.replace("\"mods\":", "\"url\":\"external\",\"mods\":"), " ".repeat(128 * 1024) + json)) {
            Files.writeString(path, invalid);
            assertThrows(IOException.class, () -> ServerProfiles.preview(game, name, first));
        }
        Files.write(path, new byte[]{(byte) 0xc3, 0x28});
        assertThrows(IOException.class, () -> ServerProfiles.preview(game, name, first));
        assertEquals(first, ServerProfiles.load(game, SERVER));
    }

    @Test void importOnlyAcceptsSimpleJsonNamesInExchange() throws Exception {
        var path = exportFirst();
        Files.copy(path, game.resolve(".mcmoddownloader/outside.json"));
        Files.createDirectory(exchange().resolve("folder.json"));
        Files.writeString(exchange().resolve("notes.txt"), "ignored");
        for (var invalid : List.of("../outside.json", "..\\outside.json", "C:\\file.json", "CON.json",
                "notes.txt", "folder.json", "file.json:stream", path.toString())) {
            assertThrows(IOException.class, () -> ServerProfiles.preview(game, invalid, first));
        }
        assertEquals(List.of(path.getFileName().toString()), ServerProfiles.imports(game));
    }

    private Path file(String endpoint) throws Exception {
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(endpoint.getBytes(StandardCharsets.UTF_8)));
        return directory().resolve(hash + ".json");
    }

    @Test void missingProfileDoesNotCreateDirectories() throws Exception {
        assertNull(ServerProfiles.load(game, SERVER));
        assertFalse(Files.exists(game.resolve(".mcmoddownloader")));
        assertNull(ServerProfiles.load(game.resolve("missing"), SERVER));
        assertFalse(Files.exists(game.resolve("missing")));
    }

    @Test void createsAndLoadsAProfileWithoutPersistingTheAddress() throws Exception {
        ServerProfiles.save(game, SERVER, null, first);
        assertEquals(first, ServerProfiles.load(game, SERVER));
        String json = Files.readString(file(SERVER));
        assertTrue(json.contains("\"schema\":2"));
        assertTrue(json.contains("\"endpointHash\""));
        assertFalse(json.contains("example"));
        assertFalse(json.contains("25565"));
        try (var paths = Files.list(directory())) {
            assertEquals(List.of(file(SERVER)), paths.toList());
        }
    }

    @Test void portsHostsAndIpv6HaveIndependentProfiles() throws Exception {
        String otherPort = "example.test:25566", otherHost = "other.test:25565", ipv6 = "[::1]:25565";
        ServerProfiles.save(game, SERVER, null, first);
        ServerProfiles.save(game, otherPort, null, second);
        ServerProfiles.save(game, ipv6, null, first);
        assertEquals(first, ServerProfiles.load(game, SERVER));
        assertEquals(second, ServerProfiles.load(game, otherPort));
        assertEquals(first, ServerProfiles.load(game, ipv6));
        assertNull(ServerProfiles.load(game, otherHost));
    }

    @Test void updatesAndDeletesOnlyThePreviouslyReviewedProfile() throws Exception {
        Path mods = Files.createDirectory(game.resolve("mods"));
        Path jar = Files.writeString(mods.resolve("personal.jar"), "untouched");
        ServerProfiles.save(game, SERVER, null, first);
        ServerProfiles.save(game, SERVER, first, second);
        assertEquals(second, ServerProfiles.load(game, SERVER));
        ServerProfiles.save(game, SERVER, second, null);
        assertNull(ServerProfiles.load(game, SERVER));
        assertEquals("untouched", Files.readString(jar));
        assertEquals("NONE", Swap.status(game));
        assertFalse(Files.exists(game.resolve(".mcmoddownloader/transactions")));
        try (var paths = Files.list(directory())) { assertTrue(paths.toList().isEmpty()); }
    }

    @Test void staleCreateUpdateAndDeleteCannotOverwriteAProfile() throws Exception {
        ServerProfiles.save(game, SERVER, null, first);
        byte[] before = Files.readAllBytes(file(SERVER));
        assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, null, second));
        assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, second, second));
        assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, second, null));
        assertArrayEquals(before, Files.readAllBytes(file(SERVER)));
    }

    @Test void localLegacyProfileIsUpgradedOnlyWhenExplicitlySaved() throws Exception {
        Files.createDirectories(directory());
        var path = file(SERVER);
        String hash = path.getFileName().toString().replace(".json", "");
        String legacy = """
                {"endpointHash":"%s","minecraft":"1.21.1","neoForge":"%s","mods":{"create":"6.0.10"},"schema":1}
                """.formatted(hash, first.neoForge()).replace("1.21.1", TARGET.minecraft());
        Files.writeString(path, legacy);
        assertEquals(first, ServerProfiles.load(game, SERVER));
        var name = ServerProfiles.exportProfile(game, SERVER, first);
        assertTrue(Files.readString(exchange().resolve(name)).contains("\"schema\":2"));
        assertEquals(first, ServerProfiles.preview(game, name, first));
        assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, second, first));
        assertEquals(legacy, Files.readString(path));
        ServerProfiles.save(game, SERVER, first, first);
        String migrated = Files.readString(path);
        assertTrue(migrated.contains("\"schema\":2"));
        assertTrue(migrated.contains("\"platform\":"));
        assertFalse(migrated.contains("\"neoForge\""));
        assertEquals(first, ServerProfiles.load(game, SERVER));
    }

    @Test void portableLegacyProfileRemainsIntactAndImportsAsV2AfterConfirmation() throws Exception {
        Files.createDirectories(exchange());
        String legacy = """
                {"schema":1,"format":"mcmoddownloader-profile","minecraft":"1.21.1","neoForge":"%s","mods":{"create":"6.0.10"}}
                """.formatted(first.neoForge()).replace("1.21.1", TARGET.minecraft());
        var path = Files.writeString(exchange().resolve("legacy.json"), legacy);
        var reviewed = ServerProfiles.preview(game, "legacy.json", second);
        assertEquals(first, reviewed);
        assertNull(ServerProfiles.load(game, SERVER));
        assertThrows(ServerProfiles.Incompatible.class, () -> ServerProfiles.preview(game, "legacy.json",
                new ServerProfile(TARGET.minecraft(), otherNeoForge(), Map.of())));
        ServerProfiles.importProfile(game, SERVER, null, "legacy.json", reviewed, second);
        assertEquals(legacy, Files.readString(path));
        assertTrue(Files.readString(file(SERVER)).contains("\"schema\":2"));
        assertEquals(first, ServerProfiles.load(game, SERVER));
        for (var invalid : List.of(legacy.replace("\"schema\":1", "\"schema\":2"),
                legacy.replace("\"schema\":1", "\"schema\":1,\"platform\":" + first.platform().json()),
                legacy.replace("\"neoForge\":", "\"neoForge\":\"21.1.269\",\"neoForge\":"))) {
            Files.writeString(path, invalid);
            assertThrows(IOException.class, () -> ServerProfiles.preview(game, "legacy.json", first));
        }
    }

    @Test void repeatedSaveIsIdempotentAndSupportsAnEmptyProfile() throws Exception {
        var empty = new ServerProfile(TARGET.minecraft(), TARGET.loaderVersion(), Map.of());
        ServerProfiles.save(game, SERVER, null, empty);
        byte[] before = Files.readAllBytes(file(SERVER));
        var time = Files.getLastModifiedTime(file(SERVER));
        ServerProfiles.save(game, SERVER, empty, empty);
        assertEquals(empty, ServerProfiles.load(game, SERVER));
        assertArrayEquals(before, Files.readAllBytes(file(SERVER)));
        assertEquals(time, Files.getLastModifiedTime(file(SERVER)));
    }

    @Test void concurrentCreationHasOneWinnerAndNoTemporaryFiles() throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var tasks = List.of(first, second).stream().map(profile -> executor.submit(() -> {
                try {
                    ServerProfiles.save(game, SERVER, null, profile);
                    return true;
                } catch (IOException expected) { return false; }
            })).toList();
            int successful = 0;
            for (var task : tasks) if (task.get()) successful++;
            assertEquals(1, successful);
            assertTrue(List.of(first, second).contains(ServerProfiles.load(game, SERVER)));
        }
        try (var paths = Files.list(directory())) { assertEquals(1, paths.count()); }
    }

    @Test void lockContentionRefusesSaveWithoutAProfile() throws Exception {
        Path root = Swap.directory(game.resolve(".mcmoddownloader"));
        try (var channel = Swap.lockChannel(root); var lock = channel.lock()) {
            assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, null, first));
            assertNull(ServerProfiles.load(game, SERVER));
        }
    }

    @Test void corruptOrUnsupportedProfilesAreNeverTreatedAsMissing() throws Exception {
        ServerProfiles.save(game, SERVER, null, first);
        String valid = Files.readString(file(SERVER));
        var invalid = List.of("", "{}", valid + "{}", valid.replace("\"schema\":2", "\"schema\":3"),
                valid.replace("\"schema\":2", "\"schema\":2,\"schema\":2"),
                valid.replace("\"schema\":2", "\"schema\":2.0"),
                valid.replace("\"schema\":2", "\"schema\":\"2\""),
                valid.replace("\"schema\":2", "\"schema\":2,\"neoForge\":\"21.1.269\""),
                valid.replace("\"platform\":", "\"platform\":" + first.platform().json() + ",\"platform\":"),
                valid.replace("\"neoforge\"", "\"quilt\""),
                valid.replace("\"loader\":", "\"loader\":\"neoforge\",\"loader\":"),
                valid.replace("\"loader\":\"neoforge\",", ""),
                valid.replace("\"mods\":{", "\"unknown\":true,\"mods\":{"),
                valid.replace("\"create\":\"6.0.10\"", "\"create\":\"6.0.10\",\"create\":\"6.0.10\""),
                valid.replace("\"create\"", "\"../escape\""),
                valid.replace("\"minecraft\":\"" + TARGET.minecraft() + "\"", "\"minecraft\":null"));
        for (String text : invalid) {
            Files.writeString(file(SERVER), text);
            assertThrows(IOException.class, () -> ServerProfiles.load(game, SERVER), text);
            assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, null, second), text);
            assertEquals(text, Files.readString(file(SERVER)));
        }
    }

    @Test void aProfileCopiedToAnotherEndpointIsRejected() throws Exception {
        ServerProfiles.save(game, SERVER, null, first);
        String other = "other.test:25565";
        Files.copy(file(SERVER), file(other));
        assertThrows(IOException.class, () -> ServerProfiles.load(game, other));
        assertThrows(IOException.class, () -> ServerProfiles.save(game, other, null, second));
        assertEquals(first, ServerProfiles.load(game, SERVER));
    }

    @Test void maximumSizeProfileRoundTripsAndOversizedInputIsRefused() throws Exception {
        var mods = new TreeMap<String, String>();
        for (int i = 0; i < 512; i++) mods.put("mod" + i, "v".repeat(128));
        var maximum = new ServerProfile(TARGET.minecraft(), TARGET.loaderVersion(), mods);
        ServerProfiles.save(game, SERVER, null, maximum);
        assertEquals(maximum, ServerProfiles.load(game, SERVER));
        Files.writeString(file(SERVER), " ".repeat(128 * 1024 + 1));
        assertThrows(IOException.class, () -> ServerProfiles.load(game, SERVER));
        assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, maximum, first));
    }

    @Test void rejectsMoreThan512EntriesAndInvalidUtf8() throws Exception {
        ServerProfiles.save(game, SERVER, null, first);
        String valid = Files.readString(file(SERVER));
        var entries = new StringBuilder();
        for (int i = 0; i < 513; i++) {
            if (i != 0) entries.append(',');
            entries.append('"').append("mod").append(i).append("\":\"1\"");
        }
        Files.writeString(file(SERVER), valid.replace("\"create\":\"6.0.10\"", entries));
        assertThrows(IOException.class, () -> ServerProfiles.load(game, SERVER));
        Files.write(file(SERVER), new byte[] {(byte) 0xc3, 0x28});
        assertThrows(IOException.class, () -> ServerProfiles.load(game, SERVER));
    }

    @Test void refusesUnsafeOrNonCanonicalEndpointsBeforeWriting() throws Exception {
        for (String endpoint : List.of("", "../server:25565", "server/path:25565", "server:0", "server:65536",
                "server:025565", "server", "Server:25565", "server:25565\n", "https://server:25565")) {
            assertThrows(IOException.class, () -> ServerProfiles.load(game, endpoint), endpoint);
            assertThrows(IOException.class, () -> ServerProfiles.save(game, endpoint, null, first), endpoint);
        }
        assertFalse(Files.exists(game.resolve(".mcmoddownloader")));
    }

    @Test void directoriesAndAncestorFilesCannotBeReplaced() throws Exception {
        Path root = Files.createDirectories(game.resolve(".mcmoddownloader"));
        Path profiles = Files.writeString(root.resolve("profiles"), "keep");
        assertThrows(IOException.class, () -> ServerProfiles.load(game, SERVER));
        assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, null, first));
        assertEquals("keep", Files.readString(profiles));
        Files.delete(profiles);
        Files.createDirectory(profiles);
        Files.createDirectory(file(SERVER));
        assertThrows(IOException.class, () -> ServerProfiles.load(game, SERVER));
        assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, null, first));
        assertTrue(Files.isDirectory(file(SERVER)));
    }

    @Test void refusesSymbolicLinksWithoutChangingTheirTargets() throws Exception {
        ServerProfiles.save(game, SERVER, null, first);
        Path external = game.resolve("external.json");
        Files.move(file(SERVER), external);
        byte[] original = Files.readAllBytes(external);
        try { Files.createSymbolicLink(file(SERVER), external); }
        catch (IOException | UnsupportedOperationException exception) { Assumptions.abort("Symbolic links unavailable"); }
        assertThrows(IOException.class, () -> ServerProfiles.load(game, SERVER));
        assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, first, second));
        assertArrayEquals(original, Files.readAllBytes(external));
    }

    @Test void refusesWindowsJunctionsWithoutWritingIntoTheirTargets() throws Exception {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win"));
        Path root = Files.createDirectories(game.resolve(".mcmoddownloader"));
        Path external = Files.createDirectory(game.resolve("external-profiles"));
        junction(root.resolve("profiles"), external);
        assertThrows(IOException.class, () -> ServerProfiles.load(game, SERVER));
        assertThrows(IOException.class, () -> ServerProfiles.save(game, SERVER, null, first));
        try (var files = Files.list(external)) { assertEquals(0, files.count()); }
    }

    @Test void refusesExchangeJunctionForListingPreviewAndExport() throws Exception {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win"));
        ServerProfiles.save(game, SERVER, null, first);
        Path external = Files.createDirectory(game.resolve("external-exchange"));
        junction(exchange(), external);
        assertThrows(IOException.class, () -> ServerProfiles.imports(game));
        assertThrows(IOException.class, () -> ServerProfiles.preview(game, "copy.json", first));
        assertThrows(IOException.class, () -> ServerProfiles.exportProfile(game, SERVER, first));
        try (var files = Files.list(external)) { assertEquals(0, files.count()); }
    }

    private void junction(Path junction, Path external) throws Exception {
        Path command = Path.of(System.getenv("SystemRoot"), "System32", "cmd.exe");
        Path log = game.resolve("junction.log");
        Process process = new ProcessBuilder(command.toString(), "/d", "/u", "/c", "mklink", "/J", junction.toString(), external.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        assertTrue(process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(0, process.exitValue(), Files.readString(log, StandardCharsets.UTF_16LE));
    }
}
