package dev.mcmoddownloader.core;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class ServerInventoryTest {
    @Test void preservesExactVersionsAndSharesOneFileIdentityAcrossNestedMods() throws Exception {
        var root = new ServerInventory.Entry("tracks", "Create Tracks+", "1.0.6b7", "a".repeat(128));
        var nested = new ServerInventory.Entry("embedded", "Embedded", "2.3+neo", root.sha512());
        var emptyHash = new ServerInventory.Entry("manual", "Manual", "1", "");
        var entries = List.of(root, nested, emptyHash);
        String encoded = ServerInventory.encode(entries);
        var result = ServerInventory.decode(JsonParser.parseString(encoded));
        assertEquals(Map.of(root.id(), root, nested.id(), nested, emptyHash.id(), emptyHash), result);
        assertThrows(UnsupportedOperationException.class, () -> result.clear());
        byte[] binary = Base64.getDecoder().decode(JsonParser.parseString(encoded).getAsJsonObject().get("data").getAsString());
        assertEquals(1, java.nio.ByteBuffer.wrap(binary, 1, 2).getShort());
        var compact = ServerInventory.decode(JsonParser.parseString(ServerInventory.encode(entries, false)));
        assertEquals("tracks", compact.get("tracks").name());
        assertEquals(root.version(), compact.get("tracks").version());
        assertEquals(root.sha512(), compact.get("tracks").sha512());
    }

    @Test void includesUnknownPhysicalModsAndHonorsAdministrativeExclusions() {
        var local = new ModInventory(Map.of("minecraft", "1.21.1", "tracks", "1.0.6b7", "hidden", "2", "manual", "3"));
        for (String rule : List.of("exclude", "optional", "client_only", "server_only")) {
            var rules = new Properties();
            rules.setProperty("hidden", rule);
            var entries = ServerInventory.entries(local, Map.of("tracks", "Create Tracks+"),
                    Map.of("minecraft", "a".repeat(128), "tracks", "b".repeat(128), "hidden", "c".repeat(128), "manual", ""), rules);
            assertEquals(java.util.Set.of("tracks", "manual"), entries.keySet(), rule);
            assertEquals("1.0.6b7", entries.get("tracks").version());
        }
    }

    @Test void fitsLargePacksWithCompactNamesAndRejectsInvalidOrTruncatedPayloads() throws Exception {
        var entries = new ArrayList<ServerInventory.Entry>();
        for (int i = 0; i < 221; i++) entries.add(new ServerInventory.Entry("pack_" + i,
                "Example pack mod " + i, "1.2.3", "%0128x".formatted(i % 127)));
        String encoded = ServerInventory.encode(entries, false);
        assertTrue(encoded.length() < 22000, encoded.length() + "");
        assertEquals(221, ServerInventory.decode(JsonParser.parseString(encoded)).size());
        var payload = JsonParser.parseString(encoded).getAsJsonObject();
        String data = payload.get("data").getAsString();
        for (String invalid : List.of("", data.substring(0, data.length() - 4), "!!!!", "A".repeat(44000))) {
            payload.addProperty("data", invalid);
            assertThrows(IOException.class, () -> ServerInventory.decode(payload));
        }
        payload.addProperty("data", data);
        payload.addProperty("extra", true);
        assertThrows(IOException.class, () -> ServerInventory.decode(payload));
        assertThrows(IllegalArgumentException.class, () -> new ServerInventory.Entry("tracks", "Create Tracks+", "unknown", ""));
        assertThrows(IllegalArgumentException.class, () -> new ServerInventory.Entry("tracks", "Create Tracks+", "1", "B".repeat(128)));
        assertThrows(IllegalArgumentException.class, () -> ServerInventory.encode(List.of(entries.getFirst(), entries.getFirst())));
    }
}
