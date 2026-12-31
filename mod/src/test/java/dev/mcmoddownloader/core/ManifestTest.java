package dev.mcmoddownloader.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ManifestTest {
    private static final String JSON = "{\"schema\":1,\"minecraft\":\"1.21.1\",\"neoForge\":\"21.1.269\",\"requirements\":[{\"id\":\"create\",\"name\":\"Create\",\"version\":\"6.0.10\"}]}";
    private static final String MODERN = "{\"schema\":2,\"platform\":{\"minecraft\":\"1.21.1\",\"loader\":\"neoforge\",\"loaderVersion\":\"21.1.269\"},\"requirements\":[{\"id\":\"create\",\"name\":\"Create\",\"version\":\"6.0.10\"}]}";

    static Manifest createManifest() {
        return new Manifest("1.21.1", "21.1.269", List.of(new Manifest.Requirement("create", "Create", "6.0.10")));
    }

    static ModInventory local(String createVersion) {
        var mods = new HashMap<>(Map.of("minecraft", "1.21.1", "neoforge", "21.1.269"));
        if (createVersion != null) {
            mods.put("create", createVersion);
        }
        return new ModInventory(mods);
    }

    @Test
    void missingModRetainsIdentityAndRequiredVersion() {
        var difference = createManifest().compare(local(null)).getFirst();
        assertEquals("create", difference.requirement().id());
        assertEquals("Create", difference.requirement().name());
        assertEquals("6.0.10", difference.requirement().version());
        assertNull(difference.localVersion());
        assertEquals(Difference.Kind.MISSING, difference.kind());
    }

    @Test
    void reportsUpgradeAndDowngradeUsingNumericSegments() {
        var upgrade = createManifest().compare(local("6.0.9")).getFirst();
        assertEquals("6.0.9", upgrade.localVersion());
        assertEquals(Difference.Kind.UPGRADE, upgrade.kind());
        assertEquals(Difference.Kind.DOWNGRADE, createManifest().compare(local("6.0.11")).getFirst().kind());
        assertEquals(Difference.Kind.DOWNGRADE, createManifest().compare(local("6.0.10000000000000000000000")).getFirst().kind());
    }

    @Test
    void uncertainVersionOrderingRemainsAnExactVersionChange() {
        assertEquals(Difference.Kind.CHANGE, createManifest().compare(local("6.0.10-beta")).getFirst().kind());
        assertEquals(Difference.Kind.CHANGE, createManifest().compare(local("6.0.10.0")).getFirst().kind());
    }

    @Test
    void matchingVersionsPreservePersonalMods() {
        var mods = new HashMap<>(local("6.0.10").versions());
        mods.put("visual", "1.0");
        var inventory = new ModInventory(mods);
        assertTrue(createManifest().compare(inventory).isEmpty());
        assertEquals("1.0", inventory.versions().get("visual"));
    }

    @Test
    void incompatibleOrUnknownPlatformNeverProducesSuccess() {
        assertThrows(IllegalArgumentException.class, () -> createManifest().compare(new ModInventory(Map.of())));
        assertThrows(IllegalArgumentException.class, () -> createManifest().compare(new ModInventory(Map.of(
                "minecraft", "1.21", "neoforge", "21.1.269"))));
        assertThrows(IllegalArgumentException.class, () -> createManifest().compare(new ModInventory(Map.of(
                "minecraft", "1.21.1", "neoforge", "21.1.268"))));
    }

    @Test
    void roundTripsVersionedSchemaAndMakesDefensiveCopies() {
        assertEquals(JSON, createManifest().encodeLegacy());
        assertEquals(MODERN, createManifest().encode());
        assertEquals(createManifest(), Manifest.decode(JSON));
        assertEquals(createManifest(), Manifest.decode(MODERN));
        assertEquals(PlatformInfo.neoForge("1.21.1", "21.1.269"), Manifest.decode(JSON).platform());
        var entries = new ArrayList<>(createManifest().requirements());
        var manifest = new Manifest("1.21.1", "21.1.269", entries);
        entries.clear();
        assertEquals(1, manifest.requirements().size());
        assertThrows(UnsupportedOperationException.class, manifest.requirements()::clear);
        assertThrows(UnsupportedOperationException.class, () -> manifest.compare(local(null)).clear());
        var escapedName = new Manifest("1.21.1", "21.1.269", List.of(new Manifest.Requirement("create", "Create \"Quoted\"", "6.0.10")));
        assertEquals(escapedName, Manifest.decode(escapedName.encode()));
    }

    @Test void refusesUnsupportedLoadersMixedSchemasAndMalformedPlatformFields() {
        for (String invalid : List.of(
                MODERN.replace("\"schema\":2", "\"schema\":1"),
                MODERN.replace("\"schema\":2", "\"schema\":3"),
                MODERN.replace("\"platform\":", "\"neoForge\":\"21.1.269\",\"platform\":"),
                MODERN.replace("\"minecraft\":\"1.21.1\"", "\"minecraft\":\"1.21.1\",\"minecraft\":\"1.21.1\""),
                MODERN.replace("\"loader\":\"neoforge\"", "\"loader\":\"quilt\""),
                MODERN.replace("\"loader\":\"neoforge\"", "\"loader\":\"unknown\""),
                MODERN.replace("\"loaderVersion\":\"21.1.269\"", "\"loaderVersion\":123"),
                MODERN.replace("\"loaderVersion\":\"21.1.269\"", "\"loaderVersion\":\"21.1.269\",\"path\":\"../mods\""),
                MODERN.replace("\"loaderVersion\":\"21.1.269\"", "\"loaderVersion\":\"21.1.269\",\"loaderVersion\":\"21.1.269\""))) {
            assertThrows(IllegalArgumentException.class, () -> Manifest.decode(invalid), invalid);
        }
    }

    @Test
    void rejectsUnknownMissingAndDuplicateFields() {
        var invalid = List.of(
                JSON.replace("\"schema\":1", "\"schema\":2"),
                JSON.replace("\"schema\":1", "\"schema\":\"1\""),
                JSON.replace("\"schema\":1", "\"schema\":1.0"),
                JSON.replace("\"schema\":1,", ""),
                JSON.replace("\"schema\":1", "\"schema\":1,\"schema\":1"),
                JSON.replace("\"name\":\"Create\"", "\"name\":\"Create\",\"name\":\"Other\""),
                JSON.replace("\"id\":\"create\",", ""),
                JSON.replace("\"name\":\"Create\"", "\"name\":null"),
                JSON.replace("\"name\":\"Create\"", "\"name\":123"),
                JSON.replace("\"schema\":1", "\"schema\":1,\"url\":\"https://example.test/a.jar\""),
                JSON.replace("\"id\":\"create\"", "\"id\":\"create\",\"path\":\"../a.jar\""),
                JSON + " {}", "null", "[]", "{}", "");
        for (String json : invalid) {
            assertThrows(IllegalArgumentException.class, () -> Manifest.decode(json), json);
        }
    }

    @Test
    void rejectsNonJsonSyntax() {
        assertThrows(IllegalArgumentException.class, () -> Manifest.decode(JSON.replace("\"schema\"", "'schema'")));
        assertThrows(IllegalArgumentException.class, () -> Manifest.decode("/*comment*/" + JSON));
        assertThrows(IllegalArgumentException.class, () -> Manifest.decode(JSON.substring(0, JSON.length() - 1)));
    }

    @Test
    void rejectsUnsafeAndUnknownValues() {
        for (String id : List.of("../create", "create.jar", "Create", "create\\other", "https://example.test", "minecraft", "neoforge", "mcmoddownloader")) {
            assertThrows(IllegalArgumentException.class, () -> new Manifest.Requirement(id, "Create", "6.0.10"));
        }
        for (String name : List.of("Create\nOther", "\u00a7cCreate", "../Create", "Create\u202e", "Create\u2028Other", " Create ")) {
            assertThrows(IllegalArgumentException.class, () -> new Manifest.Requirement("create", name, "6.0.10"));
        }
        for (String version : List.of("", "unknown", "NONE", "6.0.10\n", "https://example.test", "../create.jar", "6.0 10")) {
            assertThrows(IllegalArgumentException.class, () -> new Manifest.Requirement("create", "Create", version));
        }
    }

    @Test
    void preservesLegacyManifestAtExactLimitWithoutPublishingOversizedV2() {
        var entries = IntStream.range(0, 128)
                .mapToObj(index -> new Manifest.Requirement("mod_" + index, "X", "1")).toList();
        int padding = Manifest.MAX_CHARACTERS - new Manifest("1.21.1", "21.1.269", entries).encodeLegacy().length();
        var full = IntStream.range(0, 128).mapToObj(i -> new Manifest.Requirement("mod_" + i,
                "X".repeat(1 + padding / 128 + (i < padding % 128 ? 1 : 0)), "1")).toList();
        var legacy = new Manifest("1.21.1", "21.1.269", full).encodeLegacy();
        assertEquals(Manifest.MAX_CHARACTERS, legacy.length());
        var decoded = Manifest.decode(legacy);
        assertTrue(decoded.modernEncoding().isEmpty());
        assertEquals(legacy, decoded.encode());
    }

    @Test
    void rejectsDuplicatesAndResourceLimits() {
        var entry = new Manifest.Requirement("create", "Create", "6.0.10");
        assertThrows(IllegalArgumentException.class, () -> new Manifest("1.21.1", "21.1.269", List.of(entry, entry)));
        assertThrows(IllegalArgumentException.class, () -> Manifest.decode(" ".repeat(Manifest.MAX_CHARACTERS + 1)));
        var tooMany = IntStream.range(0, 129)
                .mapToObj(index -> new Manifest.Requirement("mod_" + index, "Mod", "1")).toList();
        assertThrows(IllegalArgumentException.class, () -> new Manifest("1.21.1", "21.1.269", tooMany));
        String oversizedList = JSON.substring(0, JSON.indexOf('[') + 1) + String.join(",", IntStream.range(0, 129)
                .mapToObj(index -> "{\"id\":\"mod_" + index + "\",\"name\":\"Mod\",\"version\":\"1\"}").toList()) + "]}";
        assertThrows(IllegalArgumentException.class, () -> Manifest.decode(oversizedList));
        var tooLong = IntStream.range(0, 128)
                .mapToObj(index -> new Manifest.Requirement("mod_" + index, "M".repeat(128), "1")).toList();
        assertThrows(IllegalArgumentException.class, () -> new Manifest("1.21.1", "21.1.269", tooLong));
    }
}
