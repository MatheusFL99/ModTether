package dev.mcmoddownloader.core;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlatformInfoTest {
    @Test void packagedMetadataAndCatalogUseTheSameExactTarget() throws Exception {
        var target = BuildPlatform.TARGET;
        assertEquals(System.getProperty("matrix.minecraft"), target.minecraft());
        assertEquals(System.getProperty("matrix.loader"), target.loader().id());
        assertEquals(System.getProperty("matrix.loaderVersion"), target.loaderVersion());
        assertEquals(System.getProperty("matrix.java"), BuildPlatform.JAVA_VERSION);
        assertEquals(Runtime.version().feature(), Integer.parseInt(BuildPlatform.JAVA_VERSION));
        try (var input = getClass().getResourceAsStream("/mcmoddownloader.mixins.json")) {
            assertNotNull(input);
            var mixins = com.google.gson.JsonParser.parseString(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            assertEquals("JAVA_" + BuildPlatform.JAVA_VERSION, mixins.getAsJsonObject().get("compatibilityLevel").getAsString());
        }
        assertEquals(System.getProperty("matrix.fml"), BuildPlatform.FML_VERSION);
        assertEquals("jar", BuildPlatform.class.getResource("BuildPlatform.class").getProtocol());
        try (var input = getClass().getResourceAsStream("/META-INF/neoforge.mods.toml")) {
            assertNotNull(input);
            var toml = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(toml.contains("versionRange=\"[" + target.minecraft() + "]\""));
            assertTrue(toml.contains("modId=\"" + target.loader().id() + "\""));
            assertTrue(toml.contains("versionRange=\"[" + target.loaderVersion() + "]\""));
            assertTrue(toml.contains("loaderVersion=\"[" + BuildPlatform.FML_VERSION + ",)\""));
        }
    }

    @Test void identifiesInventoryWithoutAssumingAnotherPatchOrLoaderIsSupported() {
        var target = BuildPlatform.TARGET;
        var actual = new ModInventory(Map.of("minecraft", target.minecraft(), target.loader().id(), target.loaderVersion()));
        assertEquals(target, PlatformInfo.from(actual));
        assertTrue(target.matches(actual));
        assertFalse(target.matches(Map.of("minecraft", target.minecraft(), target.loader().id(), target.loaderVersion() + ".1")));
        var foreign = new ModInventory(Map.of("minecraft", "1.21.1", "fabricloader", "0.20.1"));
        assertFalse(BuildPlatform.TARGET.matches(foreign));
        assertThrows(IllegalArgumentException.class, () -> PlatformInfo.from(foreign));
        assertEquals(ModLoader.FABRIC, ModLoader.parse("fabric"));
        assertThrows(IllegalArgumentException.class, () -> ModLoader.parse("forge"));
    }

    @Test void enabledNeoForgePatchesStillRequireAnExactInventoryMatch() {
        var target = BuildPlatform.TARGET;
        String other = target.loaderVersion().equals("21.1.268") ? "21.1.269" : "21.1.268";
        var foreign = new ModInventory(Map.of("minecraft", target.minecraft(), "neoforge", other));
        assertFalse(target.matches(foreign));
        assertNotEquals(target, PlatformInfo.from(foreign));
    }

    @Test void anotherMinecraftVersionCannotReuseTheSameLoaderIdentity() {
        var target = BuildPlatform.TARGET;
        String otherGame = target.minecraft().equals("26.1.2") ? "1.21.1" : "26.1.2";
        var foreign = new ModInventory(Map.of("minecraft", otherGame, target.loader().id(), target.loaderVersion()));
        assertFalse(target.matches(foreign));
        assertNotEquals(target, PlatformInfo.from(foreign));
    }
}
