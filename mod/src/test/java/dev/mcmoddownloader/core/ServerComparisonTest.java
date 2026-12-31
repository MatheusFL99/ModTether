package dev.mcmoddownloader.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ServerComparisonTest {
    private static final String HASH = "a".repeat(128);
    private final ModInventory client = new ModInventory(Map.of("minecraft", "1.21.1", "neoforge", "21.1.269",
            "create", "6.0.9", "client_only", "1", "other", "2", "same", "5", "custom", "1-beta"));
    private final Manifest.Requirement same = new Manifest.Requirement("same", "Same", "5");
    private final Manifest.Requirement create = new Manifest.Requirement("create", "Create", "6.0.10");
    private final Manifest.Requirement missing = new Manifest.Requirement("missing", "Missing", "3");

    private static Manifest manifest(Manifest.Requirement... mods) {
        return new Manifest("1.21.1", "21.1.269", List.of(mods));
    }

    @Test void includesAllAndOnlyDeclaredRequirementsAndKeepsEveryDirection() {
        var manifest = manifest(same, create, missing, new Manifest.Requirement("other", "Other", "1"),
                new Manifest.Requirement("custom", "Custom", "2-beta"));
        var report = new ServerComparison(manifest, Map.of(), client);
        assertEquals(List.of(same), report.matching());
        assertEquals(List.of(Difference.Kind.UPGRADE, Difference.Kind.MISSING, Difference.Kind.DOWNGRADE, Difference.Kind.CHANGE),
                report.changes().stream().map(Difference::kind).toList());
        assertEquals("6.0.9", report.changes().getFirst().localVersion());
        assertNull(report.changes().get(1).localVersion());
        assertFalse(report.canResolve());
    }

    @Test void onlyChangedIdsNeedHashesAndTheSnapshotIsImmutable() {
        var hashes = new HashMap<>(Map.of("create", HASH, "missing", HASH));
        var report = new ServerComparison(manifest(same, create, missing), hashes, client);
        hashes.clear();
        assertTrue(report.canResolve());
        assertEquals(HASH, report.hashes().get("create"));
        assertThrows(UnsupportedOperationException.class, () -> report.hashes().clear());
        assertThrows(UnsupportedOperationException.class, () -> report.matching().clear());
        assertThrows(UnsupportedOperationException.class, () -> report.changes().clear());
    }

    @Test void partialOrInvalidHashesNeverOfferPartialSynchronization() {
        var mods = manifest(create, missing);
        assertFalse(new ServerComparison(mods, Map.of("create", HASH), client).canResolve());
        assertFalse(new ServerComparison(mods, Map.of("create", HASH, "missing", "invalid"), client).canResolve());
    }

    @Test void emptyAndMatchingResultsHaveNoInstallationAction() {
        var matching = new ServerComparison(manifest(same), Map.of("same", HASH), client);
        assertEquals(List.of(same), matching.matching());
        assertFalse(matching.canResolve());
        var empty = new ServerComparison(manifest(), Map.of(), client);
        assertTrue(empty.matching().isEmpty());
        assertFalse(empty.canResolve());
    }

    @Test void otherPlatformsAreNeverReportedAsMatching() {
        for (var other : List.of(new Manifest("1.21.2", "21.1.269", List.of(same)),
                new Manifest("1.21.1", "21.1.270", List.of(same)))) {
            assertFalse(other.matchesPlatform(client));
            assertThrows(IllegalArgumentException.class, () -> new ServerComparison(other, Map.of(), client));
        }
    }
}
