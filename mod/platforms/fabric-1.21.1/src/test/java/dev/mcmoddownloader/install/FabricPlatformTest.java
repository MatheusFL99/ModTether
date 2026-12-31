package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.core.ModInventory;
import dev.mcmoddownloader.core.ModLoader;
import dev.mcmoddownloader.core.PlatformInfo;
import dev.mcmoddownloader.core.ServerPolicy;
import dev.mcmoddownloader.core.ServerProfile;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FabricPlatformTest {
    private static final PlatformInfo TARGET = new PlatformInfo("1.21.1", ModLoader.FABRIC, "0.20.1");
    private static final ModInventory LOCAL = new ModInventory(Map.of("minecraft", "1.21.1",
            "fabricloader", "0.20.1", "java", "21", "example-mod", "1.0.0"));

    @Test void standaloneJarMatchesRuntimeAndExcludesNeoForge() throws Exception {
        assertEquals(TARGET, BuildPlatform.TARGET);
        assertEquals(21, Runtime.version().feature());
        assertEquals("jar", BuildPlatform.class.getResource("BuildPlatform.class").getProtocol());
        assertEquals(TARGET, PlatformInfo.from(LOCAL));
        assertTrue(TARGET.matches(LOCAL));
        assertFalse(TARGET.matches(Map.of("minecraft", "1.21.1", "fabricloader", "0.20.0")));
        assertFalse(TARGET.matches(Map.of("minecraft", "1.21.1", "neoforge", "0.20.1")));
        assertNull(getClass().getResource("/META-INF/neoforge.mods.toml"));
        assertNull(getClass().getResource("NeoForgeMetadata.class"));
        try (var in = getClass().getResourceAsStream("/fabric.mod.json")) {
            var descriptor = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            var depends = descriptor.getAsJsonObject("depends");
            assertEquals("=" + TARGET.minecraft(), depends.get("minecraft").getAsString());
            assertEquals("=" + TARGET.loaderVersion(), depends.get("fabricloader").getAsString());
            assertEquals(">=21", depends.get("java").getAsString());
            assertFalse(depends.has("fabric-api"));
        }
    }

    @Test void publishesOnlyConfirmedIdsAndUsesSchemaTwo() throws Exception {
        var rules = new Properties();
        rules.setProperty("example-mod", "required_both@1.0.0");
        rules.setProperty("java", "required_both@21");
        var manifest = ServerPolicy.build(LOCAL, Map.of(), rules, ignored -> {});
        assertEquals(TARGET, manifest.platform());
        assertEquals(List.of(new Manifest.Requirement("example-mod", "example-mod", "1.0.0")), manifest.requirements());
        assertEquals(manifest, Manifest.decode(manifest.encode()));
        assertTrue(manifest.compare(LOCAL).isEmpty());
        assertThrows(IllegalArgumentException.class, manifest::encodeLegacy);
        assertThrows(IllegalArgumentException.class, () -> new Manifest.Requirement("fabricloader", "Loader", "1"));
        assertThrows(IllegalArgumentException.class, () -> new Manifest("1.21.1", "21.1.269", manifest.requirements()));
    }

    @Test void fabricProfilesRoundTripButCannotBeImportedOnNeoForge(@TempDir Path game) throws Exception {
        String server = "example.test:25565";
        var profile = new ServerProfile(TARGET, Map.of("example-mod", "1.0.0"));
        ServerProfiles.save(game, server, null, profile);
        assertEquals(profile, ServerProfiles.load(game, server));
        String exported = ServerProfiles.exportProfile(game, server, profile);
        assertEquals(profile, ServerProfiles.preview(game, exported, profile));
        var other = new ServerProfile("1.21.1", "21.1.269", Map.of());
        assertThrows(IOException.class, () -> ServerProfiles.preview(game, exported, other));
        assertThrows(IllegalArgumentException.class, () -> new ServerProfile(TARGET, Map.of("fabricloader", "1")));
    }

    @Test void modrinthRequestsFabricAndRejectsForeignRelease() throws Exception {
        var catalog = new Modrinth(uri -> {
            assertTrue(uri.getQuery().contains("loaders=[\"fabric\"]"));
            assertTrue(uri.getQuery().contains("game_versions=[\"1.21.1\"]"));
            var bytes = """
                    [{"project_id":"abc","status":"listed","game_versions":["1.21.1"],"loaders":["neoforge"]}]
                    """.getBytes(StandardCharsets.UTF_8);
            return new Modrinth.Response(200, bytes.length, new ByteArrayInputStream(bytes));
        });
        assertTrue(catalog.releases("abc").isEmpty());
        assertEquals(4, TARGET.loader().curseForgeType());
    }
}
