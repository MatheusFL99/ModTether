package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class UpdatesTest {
    private final Map<String, JsonElement> responses = new HashMap<>();
    private final Map<String, Integer> errors = new HashMap<>();
    private final List<URI> requests = new ArrayList<>();

    private Modrinth provider() {
        return new Modrinth(uri -> {
            requests.add(uri);
            var body = responses.get(uri.getPath());
            int code = errors.getOrDefault(uri.getPath(), body == null ? 404 : 200);
            return response(code, body);
        });
    }

    private static Modrinth.Response response(int status, JsonElement value) {
        byte[] bytes = value == null ? new byte[0] : value.toString().getBytes(StandardCharsets.UTF_8);
        return new Modrinth.Response(status, bytes.length, new ByteArrayInputStream(bytes));
    }

    private static LocalMods.Entry entry(String id, char hash, boolean active, boolean pin) {
        return new LocalMods.Entry(id + ".jar", String.valueOf(hash).repeat(128), Map.of(id, "1"), active, pin);
    }

    private static JsonArray array(String... values) {
        var array = new JsonArray();
        for (var value : values) array.add(value);
        return array;
    }

    private JsonObject version(String project, String id, char hash, String date, String type) {
        var version = new JsonObject();
        version.addProperty("id", id);
        version.addProperty("project_id", project);
        version.addProperty("version_number", id);
        version.addProperty("version_type", type);
        version.addProperty("status", "listed");
        version.addProperty("date_published", date + "T00:00:00Z");
        version.addProperty("environment", "client_and_server");
        version.add("game_versions", array(TARGET.minecraft()));
        version.add("loaders", array("neoforge"));
        version.add("dependencies", new JsonArray());
        var file = new JsonObject();
        file.addProperty("filename", id + ".jar");
        file.addProperty("size", 100);
        file.addProperty("primary", true);
        file.addProperty("url", "https://cdn.modrinth.com/data/" + project + "/versions/" + id + "/" + id + ".jar");
        var hashes = new JsonObject();
        hashes.addProperty("sha512", String.valueOf(hash).repeat(128));
        file.add("hashes", hashes);
        var files = new JsonArray(); files.add(file); version.add("files", files);
        responses.put("/v2/version_file/" + String.valueOf(hash).repeat(128), version);
        return version;
    }

    private void releases(String project, JsonObject... versions) {
        var array = new JsonArray();
        for (var version : versions) array.add(version);
        responses.put("/v2/project/" + project + "/version", array);
    }

    @Test void stableCandidateUsesPublicationDateWithoutSemanticOrdering() throws Exception {
        var old = version("Project", "NinetyNine", 'a', "2025-01-01", "release");
        old.addProperty("version_number", "99.0");
        var latest = version("Project", "ZeroOne", 'b', "2026-01-01", "release");
        latest.addProperty("version_number", "0.1");
        var middle = version("Project", "Middle", 'c', "2025-06-01", "release");
        var beta = version("Project", "Beta", 'd', "2026-12-01", "beta");
        var alpha = version("Project", "Alpha", 'e', "2026-12-02", "alpha");
        releases("Project", beta, latest, old, middle, alpha);
        var results = Updates.check(List.of(entry("example", 'a', true, false)), provider());
        var result = results.getFirst();
        assertEquals(Updates.Status.AVAILABLE, result.status());
        assertEquals("99.0", result.current().number());
        assertEquals("0.1", result.candidate().number());
        assertEquals(2, requests.size());
        assertTrue(requests.stream().allMatch(uri -> uri.getHost().equals("api.modrinth.com")));
        assertThrows(UnsupportedOperationException.class, () -> results.clear());
    }

    @Test void pinnedAndDisabledModsNeverContactProvider() throws Exception {
        var entries = List.of(entry("pinned", 'a', true, true), entry("disabled", 'b', false, false),
                entry("disabledpinned", 'c', false, true));
        var results = Updates.check(entries, provider());
        assertEquals(List.of(Updates.Status.PINNED, Updates.Status.DISABLED, Updates.Status.DISABLED),
                results.stream().map(Updates.Result::status).toList());
        assertEquals(entries, results.stream().map(Updates.Result::entry).toList());
        assertTrue(results.stream().allMatch(result -> result.current() == null && result.candidate() == null));
        assertTrue(requests.isEmpty());
    }

    @Test void absentHashAndIndividualFailureKeepOtherResults() throws Exception {
        errors.put("/v2/version_file/" + "a".repeat(128), 500);
        var current = version("Project", "Current", 'b', "2025-01-01", "release");
        var next = version("Project", "Next", 'c', "2026-01-01", "release");
        releases("Project", current, next);
        var results = Updates.check(List.of(entry("failed", 'a', true, false), entry("known", 'b', true, false),
                entry("unknown", 'f', true, false)), provider());
        assertEquals(List.of(Updates.Status.FAILED, Updates.Status.AVAILABLE, Updates.Status.UNKNOWN),
                results.stream().map(Updates.Result::status).toList());
        assertEquals(4, requests.size());
    }

    @Test void failedVersionListRetainsVerifiedCurrentIdentity() throws Exception {
        version("Project", "Current", 'a', "2025-01-01", "release");
        errors.put("/v2/project/Project/version", 429);
        var result = Updates.check(List.of(entry("example", 'a', true, false)), provider()).getFirst();
        assertEquals(Updates.Status.FAILED, result.status());
        assertEquals("Current", result.current().number());
        assertNull(result.candidate());
    }

    @Test void rateLimitStopsSendingHashesAndPreservesAllRows() throws Exception {
        version("Project", "Current", 'a', "2025-01-01", "release");
        errors.put("/v2/project/Project/version", 429);
        var results = Updates.check(List.of(entry("limited", 'a', true, false), entry("later", 'b', true, false),
                entry("pinned", 'c', true, true), entry("disabled", 'd', false, false)), provider());
        assertEquals(List.of(Updates.Status.FAILED, Updates.Status.FAILED, Updates.Status.PINNED, Updates.Status.DISABLED),
                results.stream().map(Updates.Result::status).toList());
        assertNotNull(results.getFirst().current());
        assertNull(results.get(1).current());
        assertEquals(List.of("/v2/version_file/" + "a".repeat(128), "/v2/project/Project/version"),
                requests.stream().map(URI::getPath).toList());
    }

    @Test void unavailableOrIncompatibleReleasesAreNotSuggested() throws Exception {
        var current = version("Project", "Current", 'a', "2026-01-01", "release");
        var archived = version("Project", "Archived", 'b', "2026-02-01", "release"); archived.addProperty("status", "archived");
        var server = version("Project", "Server", 'c', "2026-02-01", "release"); server.addProperty("environment", "server_only");
        var fabric = version("Project", "Fabric", 'd', "2026-02-01", "release"); fabric.add("loaders", array("fabric"));
        var game = version("Project", "Game", 'e', "2026-02-01", "release"); game.add("game_versions", array("1.21.2"));
        var older = version("Project", "Older", 'f', "2025-01-01", "release");
        releases("Project", archived, server, fabric, game, older, current);
        var result = Updates.check(List.of(entry("example", 'a', true, false)), provider()).getFirst();
        assertEquals(Updates.Status.CURRENT, result.status());
        assertNull(result.candidate());
    }

    @Test void identicalBytesAndSameVersionAreNotUpdates() throws Exception {
        var current = version("Project", "Current", 'a', "2025-01-01", "release");
        var sameBytes = version("Project", "Copy", 'a', "2026-01-01", "release");
        responses.put("/v2/version_file/" + "a".repeat(128), current);
        var sameId = version("Project", "Current", 'b', "2026-02-01", "release");
        releases("Project", sameBytes, sameId);
        assertEquals(Updates.Status.CURRENT, Updates.check(List.of(entry("example", 'a', true, false)), provider()).getFirst().status());
    }

    @Test void queryBudgetStopsNetworkAndMarksRemainingEligibleRows() throws Exception {
        version("Project", "Current", 'a', "2025-01-01", "release");
        var results = Updates.check(List.of(entry("first", 'a', true, false), entry("second", 'b', true, false),
                entry("pinned", 'c', true, true)), provider(), Duration.ofSeconds(1), 1);
        assertEquals(List.of(Updates.Status.FAILED, Updates.Status.FAILED, Updates.Status.PINNED),
                results.stream().map(Updates.Result::status).toList());
        assertNotNull(results.getFirst().current());
        assertEquals(1, requests.size());
    }

    @Test void aggregateDeadlineCancelsBlockedProviderAndReturnsFailures() throws Exception {
        var interrupted = new CountDownLatch(1);
        var provider = new Modrinth(uri -> {
            try { Thread.sleep(10_000); }
            catch (InterruptedException ex) {
                interrupted.countDown();
                throw new InterruptedIOException("Canceled socket fixture");
            }
            throw new AssertionError("Deadline did not cancel request");
        });
        var results = Updates.check(List.of(entry("first", 'a', true, false), entry("second", 'b', true, false)),
                provider, Duration.ofMillis(250), 10);
        assertEquals(List.of(Updates.Status.FAILED, Updates.Status.FAILED), results.stream().map(Updates.Result::status).toList());
        assertTrue(interrupted.await(2, TimeUnit.SECONDS));
    }

    @Test void cancellationBeforeLookupDoesNotReachProvider() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedIOException.class, () -> Updates.check(List.of(entry("example", 'a', true, false)), provider()));
            assertTrue(Thread.currentThread().isInterrupted());
            assertTrue(requests.isEmpty());
        } finally { Thread.interrupted(); }
    }

    @Test void cancellationWhileWaitingInterruptsProvider() throws Exception {
        var started = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        var failure = new AtomicReference<Throwable>();
        var provider = new Modrinth(uri -> {
            started.countDown();
            try { Thread.sleep(10_000); }
            catch (InterruptedException ex) {
                stopped.countDown();
                throw new InterruptedIOException("Canceled socket fixture");
            }
            throw new AssertionError("Request was not interrupted");
        });
        var caller = Thread.ofPlatform().start(() -> {
            try { Updates.check(List.of(entry("example", 'a', true, false)), provider); }
            catch (Throwable ex) { failure.set(ex); }
        });
        try {
            assertTrue(started.await(2, TimeUnit.SECONDS));
            caller.interrupt();
            caller.join(2000);
            assertFalse(caller.isAlive());
            assertInstanceOf(InterruptedIOException.class, failure.get());
            assertTrue(stopped.await(2, TimeUnit.SECONDS));
        } finally { caller.interrupt(); }
    }

    @Test void socketTimeoutIsAnIndividualFailure() throws Exception {
        var provider = new Modrinth(uri -> { throw new SocketTimeoutException("fixture timeout"); });
        assertEquals(Updates.Status.FAILED, Updates.check(List.of(entry("example", 'a', true, false)), provider).getFirst().status());
    }

    @Test void rejectsInvalidScanBeforeStartingProvider() {
        assertThrows(IOException.class, () -> Updates.check(null, provider()));
        assertThrows(IOException.class, () -> Updates.check(List.of(), null));
        assertThrows(IOException.class, () -> Updates.check(java.util.Collections.nCopies(513, entry("example", 'a', true, false)), provider()));
        assertThrows(IOException.class, () -> Updates.check(java.util.Arrays.asList((LocalMods.Entry) null), provider()));
        assertTrue(requests.isEmpty());
    }
}
