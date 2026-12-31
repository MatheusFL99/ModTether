package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import dev.mcmoddownloader.core.ModInventory;
import dev.mcmoddownloader.core.BuildPlatform;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NeoForgeBaselineTest {
    @TempDir Path game;
    Path mods;
    ModInventory inventory;
    Path wrapper, normal;

    @BeforeEach void setup() throws Exception {
        Assumptions.assumeTrue("4".equals(BuildPlatform.FML_VERSION));
        mods = Files.createDirectory(game.resolve("mods"));
        // An already-loaded wrapper with no direct NeoForge metadata. The old
        // checkedSnapshot/verify path cannot account for this physical archive.
        wrapper = zip(mods.resolve("wrapper.jar"), Map.of("fabric.mod.json", "{}"));
        normal = zip(mods.resolve("normal.jar"), Map.of("META-INF/neoforge.mods.toml", mod("normal", "1")));
        inventory = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(),
                "normal", "1", "wrapped", "2", "mcmoddownloader", "0.1.0-beta.1"));
    }

    @Test void unchangedLoadedWrappersArePreservedWhileNewDirectIdIsVerified() throws Exception {
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        var before = baseline.checked(game, inventory, Map.of("normal", normal));
        assertEquals(Set.of("normal.jar", "wrapper.jar"), before.keySet());
        Path jar = zip(game.resolve("new.jar"), Map.of("META-INF/neoforge.mods.toml",
                mod("newmod", "3") + dep("newmod", "wrapped", "required", "[2]", "AFTER")));
        assertEquals("3", baseline.verify(Map.of(jar, Map.of("newmod", "3")), Map.of()).get("newmod"));
        assertEquals(before, Swap.snapshot(game));
        assertThrows(IOException.class, () -> baseline.verify(Map.of(jar, Map.of("newmod", "4")), Map.of()));
        assertThrows(IOException.class, () -> baseline.verify(Map.of(jar, Map.of("wrapped", "2")), Map.of()));
    }

    @Test void neoforgeDescriptorTakesPriorityOverParallelForgeDescriptor() throws Exception {
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        Path jar = zip(game.resolve("dual-loader.jar"), Map.of("META-INF/neoforge.mods.toml", mod("newmod", "3"),
                "META-INF/mods.toml", "a Forge descriptor not used by FML 4"));
        assertEquals("3", baseline.verify(Map.of(jar, Map.of("newmod", "3")), Map.of()).get("newmod"));
    }

    @Test void blocksChangedOrUnloadedFilesAfterCapture() throws Exception {
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        zip(mods.resolve("newlyAdded.jar"), Map.of("other.txt", "unloaded"));
        assertThrows(IOException.class, () -> baseline.checked(game, inventory, Map.of()));
        Path jar = zip(game.resolve("new.jar"), Map.of("META-INF/neoforge.mods.toml", mod("newmod", "3")));
        assertThrows(IOException.class, () -> baseline.verify(Map.of(jar, Map.of("newmod", "3")), Map.of()));
    }

    @Test void checksLoadedOptionalAndIncompatibleEdgesAgainstAdditions() throws Exception {
        Path jar = zip(game.resolve("new.jar"), Map.of("META-INF/neoforge.mods.toml", mod("newmod", "3")));
        for (var edge : List.of(
                new NeoForgeBaseline.Edge("wrapped", "newmod", "optional", "[4,)", "CLIENT", "NONE"),
                new NeoForgeBaseline.Edge("wrapped", "newmod", "incompatible", "[3]", "BOTH", "NONE"),
                new NeoForgeBaseline.Edge("wrapped", "newmod", "optional", "[3]", "BOTH", "AFTER"))) {
            var baseline = NeoForgeBaseline.capture(game, inventory, List.of(edge));
            assertThrows(IOException.class, () -> baseline.verify(Map.of(jar, Map.of("newmod", "3")), Map.of()));
        }
    }

    @Test void blocksReplacementNestedFabricServicesAndReorderingInCompatibilityMode() throws Exception {
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        Path duplicate = zip(game.resolve("duplicate.jar"), Map.of("META-INF/neoforge.mods.toml", mod("normal", "2")));
        assertThrows(IOException.class, () -> baseline.verify(Map.of(duplicate, Map.of("normal", "2")), Map.of()));
        Path ordinary = zip(game.resolve("ordinary.jar"), Map.of("META-INF/neoforge.mods.toml", mod("newmod", "3")));
        assertThrows(IOException.class, () -> baseline.verify(Map.of(ordinary, Map.of()), Map.of(ordinary, Set.of("normal"))));
        for (String extra : List.of("META-INF/jarjar/metadata.json", "META-INF/services/example.Provider",
                "META-INF/jarjar/inner.jar", "fabric.mod.json", "META-INF/coremods.json")) {
            Path jar = zip(game.resolve("extra.jar"), Map.of("META-INF/neoforge.mods.toml", mod("newmod", "3"), extra, "{}"));
            assertThrows(IOException.class, () -> baseline.verify(Map.of(jar, Map.of("newmod", "3")), Map.of()));
        }
        Path reorder = zip(game.resolve("reorder.jar"), Map.of("META-INF/neoforge.mods.toml",
                mod("newmod", "3") + dep("newmod", "normal", "required", "[1]", "BEFORE")));
        assertThrows(IOException.class, () -> baseline.verify(Map.of(reorder, Map.of("newmod", "3")), Map.of()));
    }

    private static String mod(String id, String version) {
        return "modLoader='javafml'\nloaderVersion='[4,)'\nlicense='MIT'\n[[mods]]\nmodId='" + id + "'\nversion='" + version + "'\n";
    }
    private static String dep(String owner, String id, String type, String range, String order) {
        return "[[dependencies." + owner + "]]\nmodId='" + id + "'\ntype='" + type + "'\nversionRange='" + range + "'\nside='BOTH'\nordering='" + order + "'\n";
    }
    private static Path zip(Path path, Map<String, String> files) throws IOException {
        try (var output = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var entry : files.entrySet()) {
                output.putNextEntry(new ZipEntry(entry.getKey()));
                output.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                output.closeEntry();
            }
        }
        return path;
    }
}
