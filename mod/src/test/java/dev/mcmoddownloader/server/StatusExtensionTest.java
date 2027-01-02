package dev.mcmoddownloader.server;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.core.ServerInventory;
import java.util.List;
import org.junit.jupiter.api.Test;

class StatusExtensionTest {
    @Test void addsOptionalInventoryAndFallsBackToIdsBeforeOmittingIt() throws Exception {
        var entry = new ServerInventory.Entry("tracks", "Create Tracks+", "1.0.6b7", "a".repeat(128));
        String full = ServerInventory.encode(List.of(entry));
        String compact = ServerInventory.encode(List.of(entry), false);
        String manifest = new Manifest("1.21.1", "21.1.269", List.of()).encode();
        String status = "{\"description\":\"same\"}";
        var result = JsonParser.parseString(StatusExtension.append(status, manifest, "{}", null, full, compact)).getAsJsonObject();
        assertEquals(entry, ServerInventory.decode(result.get("mcmoddownloader_inventory")).get("tracks"));
        int padding = 32767 - (StatusExtension.append(status, manifest, "{}", null, compact, compact).length());
        String tight = status.replace("same", "same" + "x".repeat(padding));
        String appended = StatusExtension.append(tight, manifest, "{}", null, full, compact);
        assertEquals(32767, appended.length());
        var decoded = ServerInventory.decode(JsonParser.parseString(appended).getAsJsonObject().get("mcmoddownloader_inventory"));
        assertEquals("tracks", decoded.get("tracks").name());
        String oversized = tight.replace("same", "same" + "x".repeat(compact.length()));
        String limited = StatusExtension.append(oversized, manifest, "{}", null, full, compact);
        assertTrue(limited.length() <= 32767);
        assertFalse(JsonParser.parseString(limited).getAsJsonObject().has("mcmoddownloader_inventory"));
    }
    @Test
    void preservesFormattedMotdAndOtherStatusFields() {
        String status = """
                {"description":{"text":"Servidor","color":"red"},"isModded":true,"players":{"online":2,"max":8}}""";
        var manifest = new Manifest("1.21.1", "21.1.269",
                List.of(new Manifest.Requirement("create", "Create", "6.0.10")));
        String extended = StatusExtension.append(status, manifest.encode());
        var result = JsonParser.parseString(extended).getAsJsonObject();
        assertEquals(manifest, Manifest.decode(result.remove("mcmoddownloader").toString()));
        assertEquals(JsonParser.parseString(status), result);
        assertEquals(extended, StatusExtension.append(extended, manifest.encode()));
    }

    @Test void publishesBothSchemasAndPreservesHashesWhenModernExtensionDoesNotFit() {
        var manifest = new Manifest("1.21.1", "21.1.269",
                List.of(new Manifest.Requirement("create", "Create", "6.0.10")));
        String hashes = "{\"create\":\"" + "a".repeat(128) + "\"}";
        String status = "{\"description\":\"same\"}";
        var full = JsonParser.parseString(StatusExtension.append(status, manifest.encodeLegacy(), hashes, manifest.encode()))
                .getAsJsonObject();
        assertEquals(1, full.getAsJsonObject("mcmoddownloader").get("schema").getAsInt());
        assertEquals(2, full.getAsJsonObject("mcmoddownloader_v2").get("schema").getAsInt());
        assertEquals(manifest, Manifest.decode(full.get("mcmoddownloader_v2").toString()));
        assertEquals(JsonParser.parseString(hashes), full.get("mcmoddownloader_sha512"));
        String tightStatus = "{\"description\":\"" + "a".repeat(32300) + "\"}";
        String limited = StatusExtension.append(tightStatus, manifest.encodeLegacy(), hashes, manifest.encode());
        var partial = JsonParser.parseString(limited).getAsJsonObject();
        assertEquals(JsonParser.parseString(hashes), partial.get("mcmoddownloader_sha512"));
        assertFalse(partial.has("mcmoddownloader_v2"));
        assertTrue(limited.length() <= 32767);
    }

    @Test
    void neverTruncatesARequirementOrBreaksTheVanillaStatusLimit() {
        String status = "{\"description\":\"" + "a".repeat(32660) + "\"}";
        String extended = StatusExtension.append(status, "x".repeat(200));
        assertTrue(extended.contains(StatusExtension.UNAVAILABLE));
        assertTrue(extended.length() <= 32767);
        String full = "{\"description\":\"" + "b".repeat(32740) + "\"}";
        assertEquals(full, StatusExtension.append(full, StatusExtension.UNAVAILABLE));
    }
}
