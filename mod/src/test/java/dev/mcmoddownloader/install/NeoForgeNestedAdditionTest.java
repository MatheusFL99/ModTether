package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.ModInventory;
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
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NeoForgeNestedAdditionTest {
    @TempDir Path game;
    Path mods;
    ModInventory inventory;

    @BeforeEach void setup() throws Exception {
        Assumptions.assumeTrue("4".equals(BuildPlatform.FML_VERSION));
        mods = Files.createDirectory(game.resolve("mods"));
        Files.write(mods.resolve("wrapper.jar"), zip(Map.of("fabric.mod.json", bytes("{}"))));
        inventory = inventory(Map.of("wrapped", "2"));
    }

    @Test void addsNestedModsAndSelfContainedServicesWithoutChangingOriginalFiles() throws Exception {
        var child = modEntries("childmod", "1");
        child.put("META-INF/services/example.api.Service", bytes("example.impl.Provider\n"));
        child.put("example/api/Service.class", new byte[] {1});
        child.put("example/impl/Provider.class", new byte[] {2});
        Path addition = write("addition.jar", nested("newmod", zip(child)));
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        var before = Swap.snapshot(game);
        var predicted = baseline.verify(Map.of(addition, Map.of("newmod", "1")), Map.of());
        assertEquals("1", predicted.get("childmod"));
        assertEquals("2", predicted.get("wrapped"));
        assertEquals(before, Swap.snapshot(game));
    }

    @Test void preservesEmbeddedSelectionInAnUnreadableOriginalRoot() throws Exception {
        byte[] child = zip(modEntries("childmod", "1"));
        var original = nested("unused", child);
        original.remove("META-INF/neoforge.mods.toml");
        original.put("fabric.mod.json", bytes("{}"));
        Files.write(mods.resolve("wrapper.jar"), zip(original));
        inventory = inventory(Map.of("wrapped", "2", "childmod", "1"));
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        Path addition = write("addition.jar", nested("newmod", child));
        assertEquals("1", baseline.verify(Map.of(addition, Map.of("newmod", "1")), Map.of()).get("childmod"));
        var changed = modEntries("childmod", "1");
        changed.put("changed.txt", bytes("different byte sequence"));
        Path conflict = write("conflict.jar", nested("othermod", zip(changed)));
        assertThrows(IOException.class, () -> baseline.verify(Map.of(conflict, Map.of()), Map.of()));
    }

    @Test void honorsTheProvenUnchangedDirectSourceInsteadOfItsNestedCopy() throws Exception {
        Files.write(mods.resolve("direct.jar"), zip(modEntries("childmod", "2")));
        inventory = inventory(Map.of("wrapped", "2", "childmod", "2"));
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        Path addition = write("addition.jar", nested("newmod", zip(modEntries("childmod", "1"))));
        assertEquals("2", baseline.verify(Map.of(addition, Map.of("newmod", "1")), Map.of()).get("childmod"));
    }

    @Test void findsIdlessLibrariesThroughUnrequestedContainerIndices() throws Exception {
        var library = modEntries("inactivestub", "1");
        library.put("META-INF/MANIFEST.MF", bytes("Manifest-Version: 1.0\nFMLModType: LIBRARY\n\n"));
        byte[] originalLibrary = zip(library);
        assertTrue(new NeoForge4Metadata().inspect(write("library.jar", nested("probe", originalLibrary)))
                .mods().keySet().stream().noneMatch("inactivestub"::equals));
        var changed = new HashMap<>(library);
        changed.put("changed.txt", bytes("different implementation with the same artifact version"));
        Path addition = write("addition.jar", nested("newmod", originalLibrary));
        Path replacement = write("replacement.jar", nested("othermod", zip(changed)));
        for (int levels : List.of(1, 2)) {
            byte[] container = zip(nested("unused", originalLibrary));
            for (int level = 1; level < levels; level++) {
                var outer = nested("unused", container);
                outer.put("META-INF/jarjar/metadata.json", bytes(new String(outer.get("META-INF/jarjar/metadata.json"),
                        StandardCharsets.UTF_8).replace("\"artifact\":\"child\"", "\"artifact\":\"middle" + level + "\"")));
                container = zip(outer);
            }
            var original = nested("unused", container);
            original.put("META-INF/jarjar/metadata.json", bytes(new String(original.get("META-INF/jarjar/metadata.json"),
                    StandardCharsets.UTF_8).replace("\"artifact\":\"child\"", "\"artifact\":\"outer\"")));
            original.remove("META-INF/neoforge.mods.toml");
            original.put("fabric.mod.json", bytes("{}"));
            Files.write(mods.resolve("wrapper.jar"), zip(original));
            var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
            var before = Swap.snapshot(game);
            assertEquals("1", baseline.verify(Map.of(addition, Map.of("newmod", "1")), Map.of()).get("newmod"));
            assertThrows(IOException.class, () -> baseline.verify(Map.of(replacement, Map.of()), Map.of()),
                    "Changed library hidden behind " + levels + " unaffected container(s)");
            assertEquals(before, Swap.snapshot(game));
        }
    }

    @Test void plainAdditionsPreserveOpaqueOriginalsAndUnrelatedJarJarCandidates() throws Exception {
        Files.writeString(mods.resolve("opaque.jar"), "already loaded wrapper");
        var unrelated = nested("unrelatedmod", zip(modEntries("unrelatedchild", "1")));
        unrelated.put("META-INF/jarjar/metadata.json", bytes(new String(unrelated.get("META-INF/jarjar/metadata.json"),
                StandardCharsets.UTF_8).replace("\"artifact\":\"child\"", "\"artifact\":\"unrelated\"")));
        Files.write(mods.resolve("unrelated.jar"), zip(unrelated));
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        Path plain = write("plain.jar", modEntries("plainmod", "1"));
        assertEquals("1", baseline.verify(Map.of(plain, Map.of()), Map.of()).get("plainmod"));
        Path addition = write("addition.jar", nested("newmod", zip(modEntries("childmod", "1"))));
        assertEquals("1", baseline.verify(Map.of(addition, Map.of()), Map.of()).get("childmod"));
    }

    @Test void rejectsLoaderServicesUnknownEmbeddedFilesAndLoadedGraphChanges() throws Exception {
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        for (String service : List.of("cpw.mods.modlauncher.api.ITransformationService", "example.External")) {
            var child = modEntries("childmod", "1");
            child.put("META-INF/services/" + service, bytes("example.Provider"));
            child.put(service.replace('.', '/') + ".class", new byte[] {1});
            child.put("example/Provider.class", new byte[] {1});
            if (service.equals("example.External")) child.remove("example/External.class");
            Path addition = write("service.jar", nested("newmod", zip(child)));
            assertThrows(IOException.class, () -> baseline.verify(Map.of(addition, Map.of()), Map.of()));
        }
        var unindexed = modEntries("newmod", "1");
        unindexed.put("unknown.jar", zip(modEntries("childmod", "1")));
        Path unknown = write("unknown.jar", unindexed);
        assertThrows(IOException.class, () -> baseline.verify(Map.of(unknown, Map.of()), Map.of()));
        Path addition = write("addition.jar", nested("newmod", zip(modEntries("childmod", "1"))));
        var edge = new NeoForgeBaseline.Edge("wrapped", "childmod", "incompatible", "[1]", "CLIENT", "NONE");
        var guarded = NeoForgeBaseline.capture(game, inventory, List.of(edge));
        assertThrows(IOException.class, () -> guarded.verify(Map.of(addition, Map.of()), Map.of()));
    }

    @Test void inspectsAndValidatesTheOptionalDeepSeasLabArchive() throws Exception {
        Path real = Path.of("../build/create_submarine-3.4.9-lab.jar").toAbsolutePath().normalize();
        Assumptions.assumeTrue(Files.isRegularFile(real), "Optional public archive is not stored in Git");
        var details = Metadata.inspect(real);
        assertEquals(Set.of("create_submarine", "create_high_seas", "create_abyss"), details.direct());
        assertTrue(details.mods().keySet().containsAll(Set.of("fusion", "sablecompanion")));
        inventory = inventory(Map.of("wrapped", "2", "create", "6.0.10", "simulated", "1.3.0",
                "sodium", "0.6.13", "sable", "2.0.3", "ponder", "1.0.91", "aeronautics", "1.3.2"));
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        var before = Swap.snapshot(game);
        var predicted = baseline.verify(Map.of(real, Map.of("create_submarine", "3.4.9")), Map.of());
        assertEquals("0.1.2", predicted.get("create_high_seas"));
        assertEquals("1.6.0", predicted.get("sablecompanion"));
        assertEquals(before, Swap.snapshot(game));
    }

    @Test void validatesTheExactCreatePlusDeepSeasWithRetainedFusionAndSable() throws Exception {
        Path build = Path.of("../build").toAbsolutePath().normalize();
        Path deepSeas = build.resolve("create_submarine-3.4.8-lab.jar");
        Path fixture = build.resolve("deepseas-retained-fixture");
        Path fusion = fixture.resolve("fusion-1.3.18.1-neoforge-mc1.21.1.jar");
        Path sable = fixture.resolve("sable-neoforge-1.21.1-2.0.7.jar");
        Assumptions.assumeTrue(Files.isRegularFile(deepSeas) && Files.isRegularFile(fusion)
                && Files.isRegularFile(sable), "Optional public archives are not stored in Git");
        assertEquals("5e573aee265da263ddf183dc809c5ccb4fdd2b9d66663ba1edde17df8152ee3cae65d7c89f756282bdf4bdce4d87c607df8eeccd20354a069aef95ca3ee2e6c7",
                Swap.sha512(deepSeas));
        Files.copy(fusion, mods.resolve(fusion.getFileName()));
        Files.copy(sable, mods.resolve(sable.getFileName()));
        inventory = inventory(Map.of("create", "6.0.10", "sable", "2.0.7", "sablecompanion", "1.6.0",
                "ponder", "1.0.82+mc1.21.1", "aeronautics", "1.3.3", "simulated", "1.3.3",
                "sodium", "0.8.15+mc1.21.1", "fusion", "1.3.18.1", "wrapped", "2"));
        var before = Swap.snapshot(game);
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        var predicted = baseline.verify(Map.of(deepSeas, Map.of("create_submarine", "3.4.8")), Map.of());
        assertEquals("3.4.8", predicted.get("create_submarine"));
        assertEquals("0.1.2", predicted.get("create_high_seas"));
        assertEquals("1.0.0", predicted.get("create_abyss"));
        inventory.versions().forEach((id, version) -> assertEquals(version, predicted.get(id), id));
        assertEquals(before, Swap.snapshot(game));
    }

    private ModInventory inventory(Map<String, String> mods) {
        var values = new HashMap<>(mods);
        values.put("minecraft", TARGET.minecraft());
        values.put("neoforge", TARGET.loaderVersion());
        values.put("mcmoddownloader", "0.1.0-beta.2");
        return new ModInventory(values);
    }

    private Path write(String name, Map<String, byte[]> entries) throws IOException {
        return Files.write(game.resolve(name), zip(entries));
    }

    private static Map<String, byte[]> nested(String id, byte[] child) {
        var entries = modEntries(id, "1");
        entries.put("META-INF/jarjar/child.jar", child);
        entries.put("META-INF/jarjar/metadata.json", bytes("{\"jars\":[{\"identifier\":{\"group\":\"example\",\"artifact\":\"child\"},"
                + "\"version\":{\"artifactVersion\":\"1\",\"range\":\"[1,2)\"},\"path\":\"META-INF/jarjar/child.jar\"}]}"));
        return entries;
    }

    private static Map<String, byte[]> modEntries(String id, String version) {
        var entries = new HashMap<String, byte[]>();
        entries.put("META-INF/neoforge.mods.toml", bytes("modLoader='javafml'\nloaderVersion='[4,)'\nlicense='MIT'\n"
                + "[[mods]]\nmodId='" + id + "'\nversion='" + version + "'\n"));
        return entries;
    }

    private static byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }

    private static byte[] zip(Map<String, byte[]> entries) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new ZipOutputStream(bytes)) {
            for (var entry : entries.entrySet()) {
                output.putNextEntry(new ZipEntry(entry.getKey()));
                output.write(entry.getValue());
                output.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
}
