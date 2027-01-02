package dev.mcmoddownloader.client;

import static org.junit.jupiter.api.Assertions.*;

import dev.mcmoddownloader.core.ServerInventory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConnectionFailuresTest {
    private final ConnectionFailures failures = new ConnectionFailures();
    private final ConnectionFailures.Hint tracks = new ConnectionFailures.Hint("tracks", "Create Tracks+");
    private final ServerInventory.Entry exact = new ServerInventory.Entry("tracks", "Create Tracks+", "1.0.6b7", "a".repeat(128));

    @Test void onlyMissingChannelIdsFromThisAttemptCanBeReviewed() {
        var unrelated = new ServerInventory.Entry("extra", "Server extra", "2", "b".repeat(128));
        failures.begin("play.example", 25565, "play.example:25565", Map.of("tracks", exact, "extra", unrelated));
        var recovery = failures.rejected(List.of(tracks));
        assertEquals("play.example:25565", recovery.address());
        assertEquals(Map.of("tracks", exact), recovery.entries());
        var plan = recovery.plan(List.of(tracks));
        assertEquals(1, plan.manifest().requirements().size());
        assertEquals("1.0.6b7", plan.manifest().requirements().getFirst().version());
        assertEquals(Map.of("tracks", exact.sha512()), plan.hashes());
        assertNull(recovery.plan(List.of(tracks, new ConnectionFailures.Hint("extra", "Server extra"))));
        assertNull(failures.rejected(List.of(tracks)).plan(List.of(tracks)));
    }

    @Test void cancelledOrDifferentServerCannotSupplyAHashToLegacyRecovery() {
        failures.begin("a", 25565, "a", Map.of("tracks", exact));
        failures.cancel();
        assertTrue(failures.rejected(List.of(tracks)).entries().isEmpty());
        failures.begin("a", 25565, "a", Map.of("tracks", exact));
        failures.begin("a", 25566);
        assertTrue(failures.rejected(List.of(tracks)).entries().isEmpty());
    }

    @Test void refreshUsesCurrentInventoryAndDoesNotInventAnExactFile() {
        failures.begin("a", 25565, "a", Map.of("tracks", exact));
        failures.rejected(List.of(tracks));
        var hints = failures.hints("a", 25565);
        var changed = new ServerInventory.Entry("tracks", "Create Tracks+", "1.0.6b8", "");
        var refreshed = ConnectionFailures.Recovery.match("a", hints, Map.of("tracks", changed));
        assertEquals(changed, refreshed.entries().get("tracks"));
        assertNull(refreshed.plan(hints));
        assertNull(ConnectionFailures.Recovery.match("a", hints, Map.of()).plan(hints));
        assertTrue(ConnectionFailures.Recovery.match("a", List.of(), Map.of("tracks", exact)).entries().isEmpty());
    }

    @Test void rejectedConnectionIsScopedToHostAndPortAndCopied() {
        var hints = new ArrayList<>(List.of(tracks));
        failures.begin("SERVER.EXAMPLE", 25565);
        failures.rejected(hints);
        hints.clear();
        assertEquals(List.of(tracks), failures.hints("server.example", 25565));
        assertTrue(failures.hints("server.example", 25566).isEmpty());
        assertTrue(failures.hints("other.example", 25565).isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> failures.hints("server.example", 25565).clear());
    }

    @Test void latestRejectedAttemptReplacesObservationsOnlyForItsEndpoint() {
        failures.begin("server.example", 25565);
        failures.rejected(List.of(tracks));
        failures.begin("other.example", 25565);
        var other = new ConnectionFailures.Hint("other", "Other");
        failures.rejected(List.of(other));
        failures.begin("server.example", 25565);
        failures.rejected(List.of(other));
        assertEquals(List.of(other), failures.hints("server.example", 25565));
        failures.begin("server.example", 25565);
        failures.rejected(List.of());
        assertTrue(failures.hints("server.example", 25565).isEmpty());
        assertEquals(List.of(other), failures.hints("other.example", 25565));
    }

    @Test void cancellationAndUnassociatedRejectionsCannotChangeAnotherServersHistory() {
        failures.begin("server.example", 25565);
        failures.cancel();
        failures.rejected(List.of(tracks));
        assertTrue(failures.hints("server.example", 25565).isEmpty());
        failures.begin("server.example", 25565);
        failures.rejected(List.of(tracks));
        failures.begin("other.example", 25565);
        failures.joined();
        assertEquals(List.of(tracks), failures.hints("server.example", 25565));
    }

    @Test void successfulJoinClearsThePreviousRejectionAndNewSessionsHaveNoHistory() {
        failures.begin("server.example", 25565);
        failures.rejected(List.of(tracks));
        failures.begin("server.example", 25565);
        failures.joined();
        assertTrue(failures.hints("server.example", 25565).isEmpty());
        assertTrue(new ConnectionFailures().hints("server.example", 25565).isEmpty());
    }

    @Test void startingAnotherAttemptChangesTheAssociationWithoutClearingPreviousObservations() {
        failures.begin("server.example", 25565);
        failures.begin("other.example", 25565);
        failures.rejected(List.of(tracks));
        assertTrue(failures.hints("server.example", 25565).isEmpty());
        assertEquals(List.of(tracks), failures.hints("other.example", 25565));
        failures.rejected(List.of(new ConnectionFailures.Hint("other", "Other")));
        assertEquals(List.of(tracks), failures.hints("other.example", 25565));
    }

    @Test void limitsTheNumberOfRetainedServerObservations() {
        for (int i = 0; i < 129; i++) {
            failures.begin("server" + i + ".example", 25565);
            failures.rejected(List.of(tracks));
        }
        assertTrue(failures.hints("server0.example", 25565).isEmpty());
        assertEquals(List.of(tracks), failures.hints("server128.example", 25565));
    }
}
