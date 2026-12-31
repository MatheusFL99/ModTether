package dev.mcmoddownloader.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ModInventoryTest {
    @Test
    void preservesExactLoaderVersionsById() {
        var inventory = new ModInventory(Map.of("create", "6.0.10", "ponder", "1.0.82+mc1.21.1"));
        assertEquals(Optional.of("6.0.10"), inventory.versionOf("create"));
        assertEquals(Optional.of("1.0.82+mc1.21.1"), inventory.versionOf("ponder"));
        assertEquals(Optional.empty(), inventory.versionOf("flywheel"));
    }

    @Test
    void snapshotIsIndependentAndReadOnly() {
        var source = new HashMap<>(Map.of("create", "6.0.9"));
        var inventory = new ModInventory(source);
        source.clear();
        assertEquals(Optional.of("6.0.9"), inventory.versionOf("create"));
        assertThrows(UnsupportedOperationException.class, inventory.versions()::clear);
    }

    @Test
    void rejectsBlankIdsAndVersions() {
        assertThrows(IllegalArgumentException.class, () -> new ModInventory(Map.of(" ", "6.0.10")));
        assertThrows(IllegalArgumentException.class, () -> new ModInventory(Map.of("create", "")));
    }
}
