package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;

import dev.mcmoddownloader.core.ModInventory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FabricMetadataTest {
    private static final Map<String, String> PLATFORM = Map.of("minecraft", "1.21.1", "fabricloader", "0.20.1", "java", "21");
    private final FabricMetadata reader = new FabricMetadata();
    @TempDir Path temporary;
    private int sequence;

    @Test void readsExactFabricIdentityAndSelectsTheFabricReader() throws Exception {
        Path root = jar(mod("example-mod", "1.2.3+build.4", ""));
        assertEquals(Map.of("example-mod", "1.2.3+build.4"), reader.inspect(root).mods());
        assertEquals(Set.of("example-mod"), reader.inspect(root).direct());
        assertEquals("1.2.3+build.4", verify(root).get("example-mod"));
        assertEquals("1.2.3+build.4", Metadata.verify(Map.of(root, Map.of()), List.of(), PLATFORM).get("example-mod"));
        assertThrows(IOException.class, () -> reader.verify(Map.of(root, Map.of("other", "1.2.3+build.4")), List.of(), PLATFORM, "CLIENT", Map.of()));
        assertThrows(IOException.class, () -> reader.verify(Map.of(root, Map.of("example-mod", "1.2.3")), List.of(), PLATFORM, "CLIENT", Map.of()));
    }

    @Test void fabricPredicatesUseAndOrCaretTildeAndWildcard() throws Exception {
        assertTrue(reader.matches(">=1.2.0 <2.0.0", "1.5.0"));
        assertFalse(reader.matches(">=1.2.0 <2.0.0", "2.0.0"));
        assertTrue(reader.matches("^1.2.0", "1.9.0"));
        assertFalse(reader.matches("^1.2.0", "2.0.0"));
        assertTrue(reader.matches("~1.2.0", "1.2.9"));
        assertFalse(reader.matches("~1.2.0", "1.3.0"));
        assertTrue(reader.matches("1.21.x", "1.21.1"));
        assertTrue(reader.matches("[\"1.20.x\",\"1.21.x\"]", "1.21.1"));
        assertFalse(reader.matches("[\"1.20.x\",\"1.21.x\"]", "1.22.0"));
        assertTrue(reader.matches("snapshot", "snapshot"));
        assertFalse(reader.matches("snapshot", "different"));
        assertThrows(IOException.class, () -> reader.matches("[]", "1"));
        assertThrows(IOException.class, () -> reader.matches("", "1"));
        assertThrows(IOException.class, () -> reader.matches(">=", "1"));
    }

    @Test void platformDependenciesUseTheExactActiveLoader() throws Exception {
        Path root = jar(mod("example", "1", ",\"depends\":{\"minecraft\":[\"1.20.x\",\"1.21.x\"],\"fabricloader\":\"0.20.1\",\"java\":\">=21\"}"));
        assertEquals("1", verify(root).get("example"));
        var wrong = new java.util.HashMap<>(PLATFORM);
        wrong.put("fabricloader", "0.19.5");
        assertThrows(Metadata.DependencyConflict.class, () -> reader.verify(Map.of(root, Map.of()), List.of(), wrong, "CLIENT", Map.of()));
        Path wrongMinecraft = jar(mod("wronggame", "1", ",\"depends\":{\"minecraft\":\"1.22.x\"}"));
        assertThrows(Metadata.DependencyConflict.class, () -> verify(wrongMinecraft));
    }

    @Test void hardDependenciesAndRetainedModsAreRechecked() throws Exception {
        Path root = jar(mod("rootmod", "1", ",\"depends\":{\"library\":\">=2 <3\"}"));
        var missing = assertThrows(Metadata.DependencyConflict.class, () -> verify(root));
        assertEquals("rootmod", missing.owner());
        assertEquals("library", missing.dependency());
        Path good = jar(mod("library", "2.3", ""));
        assertEquals("2.3", reader.verify(Map.of(good, Map.of()), List.of(root), PLATFORM, "CLIENT", Map.of()).get("library"));
        Path bad = jar(mod("library", "3.0", ""));
        assertThrows(Metadata.DependencyConflict.class, () -> reader.verify(Map.of(bad, Map.of()), List.of(root), PLATFORM, "CLIENT", Map.of()));
    }

    @Test void recommendsSuggestsAndConflictsAreAdvisoryButBreaksAreHard() throws Exception {
        Path root = jar(mod("rootmod", "1", ",\"recommends\":{\"recommended\":\">=2\"},\"suggests\":{\"absent\":\"*\"},\"conflicts\":{\"recommended\":\"*\"}"));
        assertEquals(List.of("optional", "optional", "discouraged"),
                reader.inspect(root).dependencies().stream().map(Metadata.Dependency::type).toList());
        Path lower = jar(mod("recommended", "1", ""));
        assertDoesNotThrow(() -> reader.verify(Map.of(root, Map.of()), List.of(lower), PLATFORM, "CLIENT", Map.of()));
        assertDoesNotThrow(() -> verify(root));
        Path breaks = jar(mod("broken", "1", ",\"breaks\":{\"recommended\":\">=1 <2\"}"));
        assertThrows(Metadata.DependencyConflict.class, () -> reader.verify(Map.of(breaks, Map.of()), List.of(lower), PLATFORM, "CLIENT", Map.of()));
        assertDoesNotThrow(() -> verify(breaks));
    }

    @Test void environmentFiltersRetainedModsAndRejectsWrongSideDownloads() throws Exception {
        Path root = jar(mod("servermod", "1", ",\"environment\":\"server\",\"depends\":{\"missing\":\"*\"}"));
        assertEquals("1", reader.inspect(root).mods().get("servermod"));
        assertThrows(IOException.class, () -> verify(root));
        var client = reader.verify(Map.of(), List.of(root), PLATFORM, "CLIENT", Map.of());
        assertFalse(client.containsKey("servermod"));
        assertThrows(Metadata.DependencyConflict.class, () -> reader.verify(Map.of(root, Map.of()), List.of(), PLATFORM, "SERVER", Map.of()));
        Path clientOnly = jar(mod("clientmod", "1", ",\"environment\":\"client\""));
        assertDoesNotThrow(() -> verify(clientOnly));
        assertThrows(IOException.class, () -> reader.verify(Map.of(clientOnly, Map.of()), List.of(), PLATFORM, "SERVER", Map.of()));
    }

    @Test void providedAliasesUseTheProvidersVersionWithoutBecomingDirectMods() throws Exception {
        Path provider = jar(mod("implementation", "2.5", ",\"provides\":[\"virtual-api\"]"));
        Path user = jar(mod("consumer", "1", ",\"depends\":{\"virtual-api\":\">=2.0\"}"));
        var mods = reader.verify(Map.of(user, Map.of()), List.of(provider), PLATFORM, "CLIENT", Map.of());
        assertFalse(mods.containsKey("virtual-api"));
        assertEquals("2.5", mods.get("implementation"));
        assertThrows(IOException.class, () -> reader.verify(Map.of(provider, Map.of("virtual-api", "2.5")),
                List.of(), PLATFORM, "CLIENT", Map.of()));
        assertEquals(Set.of("implementation"), reader.inspect(provider).direct());
        assertThrows(IOException.class, () -> reader.verify(Map.of(provider, Map.of()), List.of(), PLATFORM, "CLIENT", Map.of(provider, Set.of("virtual-api"))));
    }

    @Test void duplicateIdsAliasesPlatformAndRepeatedFilesAreRejected() throws Exception {
        Path a = jar(mod("same", "1", ""));
        Path b = jar(mod("same", "2", ""));
        assertThrows(IOException.class, () -> reader.verify(Map.of(a, Map.of()), List.of(b), PLATFORM, "CLIENT", Map.of()));
        assertThrows(IOException.class, () -> reader.verify(Map.of(a, Map.of()), List.of(a), PLATFORM, "CLIENT", Map.of()));
        assertThrows(IOException.class, () -> verify(jar(mod("example", "1", ",\"provides\":[\"minecraft\"]"))));
        assertThrows(IOException.class, () -> verify(jar(mod("example", "1", ",\"provides\":[\"alias\",\"alias\"]"))));
        assertThrows(IOException.class, () -> verify(jar(mod("minecraft", "1.21.1", ""))));
    }

    @Test void replacementIdentityMustComeFromTheSameDirectJar() throws Exception {
        Path direct = jar(mod("directmod", "1", ""));
        assertDoesNotThrow(() -> reader.verify(Map.of(direct, Map.of()), List.of(), PLATFORM, "CLIENT", Map.of(direct, Set.of("directmod"))));
        assertThrows(IOException.class, () -> reader.verify(Map.of(direct, Map.of()), List.of(), PLATFORM, "CLIENT", Map.of(direct, Set.of("othermod"))));
    }

    @Test void embeddedModsSatisfyDependenciesAndRemainSeparateFromDirectIdentity() throws Exception {
        byte[] library = zip(Map.of("fabric.mod.json", utf8(mod("library", "2", ""))));
        Path root = jar(Map.of("fabric.mod.json", utf8(mod("rootmod", "1", ",\"depends\":{\"library\":\">=2\"},\"jars\":[{\"file\":\"META-INF/jars/library.jar\"}]")), "META-INF/jars/library.jar", library));
        assertEquals("2", verify(root).get("library"));
        assertEquals(Set.of("rootmod"), reader.inspect(root).direct());
        assertThrows(IOException.class, () -> reader.verify(Map.of(root, Map.of()), List.of(), PLATFORM, "CLIENT", Map.of(root, Set.of("library"))));
    }

    @Test void identicalEmbeddedBytesAreSharedButCompetingVersionsAreRejected() throws Exception {
        byte[] common = zip(Map.of("fabric.mod.json", utf8(mod("library", "2", ""))));
        Path a = nested("moda", common);
        Path b = nested("modb", common);
        assertDoesNotThrow(() -> reader.verify(Map.of(a, Map.of(), b, Map.of()), List.of(), PLATFORM, "CLIENT", Map.of()));
        Path other = nested("modc", zip(Map.of("fabric.mod.json", utf8(mod("library", "3", "")))));
        assertThrows(IOException.class, () -> reader.verify(Map.of(a, Map.of(), other, Map.of()), List.of(), PLATFORM, "CLIENT", Map.of()));
    }

    @Test void embeddedEnvironmentAndRequiredDependencyCyclesAreHandled() throws Exception {
        byte[] server = zip(Map.of("fabric.mod.json", utf8(mod("serverchild", "1", ",\"environment\":\"server\",\"depends\":{\"missing\":\"*\"}"))));
        assertFalse(verify(nested("rootmod", server)).containsKey("serverchild"));
        Path a = jar(mod("moda", "1", ",\"depends\":{\"modb\":\"*\"}"));
        Path b = jar(mod("modb", "1", ",\"depends\":{\"moda\":\"*\"}"));
        assertDoesNotThrow(() -> reader.verify(Map.of(a, Map.of(), b, Map.of()), List.of(), PLATFORM, "CLIENT", Map.of()));
    }

    @Test void missingUnsafeRepeatedAndUninspectableNestedJarsAreRejected() throws Exception {
        for (String path : List.of("../escape.jar", "/absolute.jar", "C:/outside.jar", "META-INF//bad.jar", "META-INF/./bad.jar", "META-INF/../../bad.jar")) {
            Path root = jar(mod("example", "1", ",\"jars\":[{\"file\":\"" + path + "\"}]"));
            assertThrows(IOException.class, () -> verify(root), path);
        }
        assertThrows(IOException.class, () -> verify(jar(mod("example", "1", ",\"jars\":[{\"file\":\"missing.jar\"}]"))));
        Path repeated = jar(Map.of("fabric.mod.json", utf8(mod("example", "1", ",\"jars\":[{\"file\":\"lib.jar\"},{\"file\":\"lib.jar\"}]")), "lib.jar", zip(Map.of("fabric.mod.json", utf8(mod("library", "1", ""))))));
        assertThrows(IOException.class, () -> verify(repeated));
        assertThrows(IOException.class, () -> verify(nested("example", zip(Map.of("plain.txt", utf8("library"))))));
    }

    @Test void wrongLoaderSchemasMalformedFieldsAndPredicatesAreRejected() throws Exception {
        assertThrows(IOException.class, () -> verify(jar(Map.of("META-INF/neoforge.mods.toml", utf8("[[mods]]\nmodId='example'\nversion='1'")))));
        for (String metadata : List.of("{}", "[]", "{", mod("example", "1", "").replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
                mod("example", "1", "").replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""),
                mod("INVALID", "1", ""), mod("example", "", ""), mod("example", "1", ",\"environment\":\"both\""),
                mod("example", "1", ",\"provides\":[1]"), mod("example", "1", ",\"depends\":[]"),
                mod("example", "1", ",\"depends\":{\"api\":[]}"), mod("example", "1", ",\"depends\":{\"api\":\">=\"}"),
                mod("example", "1", ",\"depends\":{\"api\":[true]}"), mod("example", "1", ",\"id\":\"other\""),
                mod("example", "1", ",\"custom\":{\"x\":1,\"x\":2}"), mod("example", "1", "") + "{}")) {
            assertThrows(IOException.class, () -> reader.inspect(jar(metadata)), metadata);
        }
    }

    @Test void metadataAndJsonNestingLimitsAreEnforcedWithoutWritingIntoJars() throws Exception {
        Path huge = jar(mod("example", "1", ",\"description\":\"" + "x".repeat(1024 * 1024) + "\""));
        byte[] before = Files.readAllBytes(huge);
        assertThrows(IOException.class, () -> reader.inspect(huge));
        assertArrayEquals(before, Files.readAllBytes(huge));
        String deep = ",\"custom\":" + "[".repeat(70) + "0" + "]".repeat(70);
        assertThrows(IOException.class, () -> reader.inspect(jar(mod("example", "1", deep))));
        assertThrows(IOException.class, () -> reader.inspect(jar(Map.of("fabric.mod.json", new byte[]{(byte) 0xc3, (byte) 0x28}))));
    }

    @Test void nestedDepthLimitIsEnforced() throws Exception {
        byte[] child = zip(Map.of("fabric.mod.json", utf8(mod("leafmod", "1", ""))));
        for (int depth = 0; depth < 6; depth++) {
            child = zip(Map.of("fabric.mod.json", utf8(mod("level" + depth, "1", ",\"jars\":[{\"file\":\"child.jar\"}]")), "child.jar", child));
        }
        Path root = jarBytes(child);
        assertThrows(IOException.class, () -> verify(root));
    }

    @Test void repeatedZipEntriesAreRejected() throws Exception {
        byte[] bytes = zip(Map.of("fabric.mod.json", utf8(mod("example", "1", "")),
                "fabric.mod.jsox", utf8(mod("othermod", "1", ""))));
        byte[] name = utf8("fabric.mod.jsox");
        for (int start = 0; start <= bytes.length - name.length; start++) {
            boolean equal = true;
            for (int index = 0; index < name.length; index++) if (bytes[start + index] != name[index]) equal = false;
            if (equal) bytes[start + name.length - 1] = 'n';
        }
        Path duplicate = jarBytes(bytes);
        assertThrows(IOException.class, () -> reader.inspect(duplicate));
    }

    @Test void aliasesSatisfyDetailsButAreNotManagedAsSeparateMods() throws Exception {
        Path mods = Files.createDirectory(temporary.resolve("mods"));
        Path user = Files.copy(jar(mod("consumer", "1", ",\"depends\":{\"virtual-api\":\">=2.0\"}")), mods.resolve("consumer.jar"));
        var versions = new java.util.HashMap<>(PLATFORM);
        versions.put("consumer", "1");
        versions.put("provider", "2.5");
        var inventory = new ModInventory(versions, Map.of("virtual-api", "provider"));
        assertTrue(inventory.versionOf("virtual-api").isEmpty());
        var local = LocalMods.scan(temporary, inventory, Map.of("consumer", user), Set.of("consumer"));
        var detail = local.dependencies(local.entries().getFirst()).getFirst();
        assertEquals("2.5", detail.loadedVersion());
        assertTrue(detail.matches());
    }

    @Test void localModsShowsLoadedNestedModWithoutAnExplicitDependency() throws Exception {
        byte[] library = zip(Map.of("fabric.mod.json", utf8(mod("nested-library", "2.3.4", ""))));
        Path game = Files.createDirectory(temporary.resolve("game"));
        Path mods = Files.createDirectory(game.resolve("mods"));
        Path root = Files.copy(nested("rootmod", library), mods.resolve("root.jar"));
        var inventory = new java.util.HashMap<>(PLATFORM);
        inventory.put("rootmod", "1");
        inventory.put("nested-library", "2.3.4");
        var before = Swap.snapshot(game);
        var view = LocalMods.scan(game, new ModInventory(inventory), Map.of("rootmod", root, "nested-library", root), Set.of("rootmod"));
        assertEquals(1, view.entries().size());
        var entry = view.entries().getFirst();
        assertEquals(Map.of("rootmod", "1"), entry.versions());
        var details = view.dependencies(entry);
        assertEquals(1, details.size());
        var nested = details.getFirst();
        assertEquals("nested-library", nested.id());
        assertEquals("embedded", nested.type());
        assertEquals("=2.3.4", nested.range());
        assertEquals("2.3.4", nested.loadedVersion());
        assertTrue(nested.embedded());
        assertTrue(nested.matches());
        assertEquals(before, Swap.snapshot(game));
    }

    private Map<String, String> verify(Path file) throws IOException {
        return reader.verify(Map.of(file, Map.of()), List.of(), PLATFORM, "CLIENT", Map.of());
    }

    private Path nested(String id, byte[] bytes) throws IOException {
        return jar(Map.of("fabric.mod.json", utf8(mod(id, "1", ",\"jars\":[{\"file\":\"META-INF/jars/lib.jar\"}]")), "META-INF/jars/lib.jar", bytes));
    }

    private Path jar(String metadata) throws IOException { return jar(Map.of("fabric.mod.json", utf8(metadata))); }
    private Path jar(Map<String, byte[]> contents) throws IOException { return jarBytes(zip(contents)); }
    private Path jarBytes(byte[] bytes) throws IOException { return Files.write(temporary.resolve("fabric-" + sequence++ + ".jar"), bytes); }
    private static String mod(String id, String version, String extra) {
        return "{\"schemaVersion\":1,\"id\":\"" + id + "\",\"version\":\"" + version + "\"" + extra + "}";
    }
    private static byte[] utf8(String text) { return text.getBytes(StandardCharsets.UTF_8); }
    private static byte[] zip(Map<String, byte[]> contents) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var entry : contents.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
