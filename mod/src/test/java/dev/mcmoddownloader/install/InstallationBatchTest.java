package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.mcmoddownloader.core.ModInventory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InstallationBatchTest {
    @TempDir Path game;
    private final Fixture fixture = new Fixture();
    private final Map<String, String> versions = new HashMap<>(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion()));
    private final Map<String, Path> owners = new HashMap<>();
    private final Set<String> direct = new HashSet<>();

    @BeforeEach void setup() throws Exception {
        Files.createDirectory(game.resolve("mods"));
        Path personal = Files.write(game.resolve("mods/personal.jar"), jar(Map.of("visual", "1")));
        versions.put("visual", "1");
        owners.put("visual", personal);
        direct.add("visual");
    }

    @Test void multipleRootsShareOneDependencyAndAllAppearAsSelectedInReceipt() throws Exception {
        var roots = rootsWithSharedDependency();
        var before = Swap.snapshot(game);
        var plan = review(roots);
        assertEquals(3, plan.changes().size());
        assertTrue(fixture.transfers.isEmpty());
        for (var root : roots) assertEquals(1, fixture.queries.get("/v2/version_file/" + root.artifact().sha512()));
        assertEquals("NONE", Swap.status(game));
        var progress = new ArrayList<Modrinth.Artifact>();
        Path stage = plan.prepare(null, progress::add);
        assertEquals(List.of("alpha.jar", "beta.jar", "shared.jar"), fixture.transfers);
        assertEquals(plan.changes().stream().map(Installation.Change::artifact).toList(), progress);
        JsonArray files = JsonParser.parseString(Files.readString(stage.getParent().resolve("catalog.json")))
                .getAsJsonObject().getAsJsonArray("files");
        assertEquals(List.of("selected", "selected", "dependency"), files.asList().stream()
                .map(item -> item.getAsJsonObject().get("role").getAsString()).toList());
        assertFalse(Files.exists(stage.getParent().resolve("return.json")));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void simultaneousReplacementsKeepEachPreviousJarAndPreservePersonalMods() throws Exception {
        var oldAlpha = fixture.add("Alpha", "AlphaOld", "old-alpha.jar", Map.of("alpha", "1"));
        var oldBeta = fixture.add("Beta", "BetaOld", "old-beta.jar", Map.of("beta", "1"));
        install(oldAlpha, Map.of("alpha", "1"));
        install(oldBeta, Map.of("beta", "1"));
        var alpha = fixture.add("Alpha", "AlphaNew", "alpha.jar", Map.of("alpha", "2"));
        var beta = fixture.add("Beta", "BetaNew", "beta.jar", Map.of("beta", "2"));
        var before = Swap.snapshot(game);
        var plan = review(List.of(new Installation.Selection(alpha, "alpha"), new Installation.Selection(beta, "beta")));
        assertEquals(List.of(game.resolve("mods/old-alpha.jar"), game.resolve("mods/old-beta.jar")),
                plan.changes().stream().map(Installation.Change::previous).toList());
        Path stage = plan.prepare(null);
        assertEquals(alpha.sha512(), Swap.sha512(stage.resolve("alpha.jar")));
        assertEquals(beta.sha512(), Swap.sha512(stage.resolve("beta.jar")));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
        assertEquals(1, fixture.queries.get("/v2/version_file/" + oldAlpha.sha512()));
        assertEquals(1, fixture.queries.get("/v2/version_file/" + oldBeta.sha512()));
    }

    @Test void conflictingRootsOrDependenciesStopTheWholeReviewBeforeTransfer() throws Exception {
        var alpha = fixture.add("Alpha", "AlphaV1", "alpha.jar", Map.of("alpha", "1"));
        var otherAlpha = fixture.add("Alpha", "AlphaV2", "alpha-v2.jar", Map.of("alpha", "2"));
        assertThrows(IOException.class, () -> review(List.of(selection(alpha), selection(otherAlpha))));
        assertThrows(IOException.class, () -> review(List.of(selection(alpha), selection(alpha))));
        var sharedV1 = fixture.add("Shared", "SharedV1", "shared.jar", Map.of("shared", "1"));
        var sharedV2 = fixture.add("Shared", "SharedV2", "shared-v2.jar", Map.of("shared", "2"));
        fixture.requires(alpha, sharedV1);
        var beta = fixture.add("Beta", "BetaV1", "beta.jar", Map.of("beta", "1"));
        fixture.requires(beta, sharedV2);
        assertThrows(IOException.class, () -> review(List.of(selection(alpha), selection(beta))));
        assertThrows(IOException.class, () -> review(List.of(selection(alpha), selection(sharedV2))));
        assertTrue(fixture.transfers.isEmpty());
        assertEquals("NONE", Swap.status(game));
    }

    @Test void filenameConflictAndChangedSelectionAreRejectedAsOneBatch() throws Exception {
        var alpha = fixture.add("Alpha", "AlphaV1", "same.jar", Map.of("alpha", "1"));
        var beta = fixture.add("Beta", "BetaV1", "same.jar", Map.of("beta", "1"));
        assertThrows(IOException.class, () -> review(List.of(selection(alpha), selection(beta))));
        var target = fixture.add("Target", "TargetV1", "target.jar", Map.of("target", "1"));
        var changed = new Modrinth.Artifact(target.project(), target.version(), target.filename(), target.size() + 1,
                target.sha512(), target.url());
        assertThrows(IOException.class, () -> review(List.of(selection(alpha), selection(changed))));
        assertTrue(fixture.transfers.isEmpty());
    }

    @Test void directIdsMustRemainInTheirOwnReplacementJar() throws Exception {
        var oldAlpha = fixture.add("Alpha", "AlphaOld", "old-alpha.jar", Map.of("alpha", "1", "companion", "1"));
        var oldBeta = fixture.add("Beta", "BetaOld", "old-beta.jar", Map.of("beta", "1"));
        install(oldAlpha, Map.of("alpha", "1", "companion", "1"));
        install(oldBeta, Map.of("beta", "1"));
        var alpha = fixture.add("Alpha", "AlphaV2", "alpha.jar", Map.of("alpha", "2"));
        var beta = fixture.add("Beta", "BetaV2", "beta.jar", Map.of("beta", "2", "companion", "1"));
        var before = Swap.snapshot(game);
        var plan = review(List.of(new Installation.Selection(alpha, "alpha"), new Installation.Selection(beta, "beta")));
        assertThrows(IOException.class, () -> plan.prepare(null));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void aPinnedReplacementOrDisabledRootStopsTheWholeBatch() throws Exception {
        var oldAlpha = fixture.add("Alpha", "AlphaOld", "old-alpha.jar", Map.of("alpha", "1"));
        install(oldAlpha, Map.of("alpha", "1"));
        var alpha = fixture.add("Alpha", "AlphaNew", "alpha.jar", Map.of("alpha", "2"));
        var beta = fixture.add("Beta", "BetaV1", "beta.jar", Map.of("beta", "1"));
        pin(oldAlpha.sha512());
        assertThrows(LocalMods.Pinned.class, () -> review(List.of(new Installation.Selection(alpha, "alpha"), selection(beta))));
        Path bucket = Files.createDirectories(game.resolve(".mcmoddownloader/disabled").resolve(beta.sha512()));
        Files.write(bucket.resolve(beta.filename()), fixture.bytes.get(beta.url().getPath()));
        assertThrows(LocalMods.Disabled.class, () -> review(List.of(selection(alpha), selection(beta))));
        assertTrue(fixture.transfers.isEmpty());
        assertEquals("NONE", Swap.status(game));
    }

    @Test void cancelingAtALaterFileDoesNotScheduleThePartiallyPreparedBatch() throws Exception {
        var plan = review(rootsWithSharedDependency());
        var before = Swap.snapshot(game);
        try {
            assertThrows(InterruptedIOException.class, () -> plan.prepare(null, artifact -> {
                if (artifact.filename().equals("beta.jar")) Thread.currentThread().interrupt();
            }));
        } finally { Thread.interrupted(); }
        assertEquals(List.of("alpha.jar"), fixture.transfers);
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void retryOfSecondRootReusesVerifiedFilesAndLeavesSchedulingToTheCaller() throws Exception {
        var plan = review(rootsWithSharedDependency());
        fixture.failOnce = "beta.jar";
        var before = Swap.snapshot(game);
        var failure = assertThrows(Installation.TransferFailure.class, () -> plan.prepare(null));
        assertEquals("beta.jar", failure.artifact().filename());
        assertEquals(List.of("alpha.jar", "beta.jar"), fixture.transfers);
        assertEquals("NONE", Swap.status(game));
        var progress = new ArrayList<Modrinth.Artifact>();
        Path stage = failure.retry(progress::add);
        assertEquals(List.of("alpha.jar", "beta.jar", "beta.jar", "shared.jar"), fixture.transfers);
        assertEquals(List.of("beta.jar", "shared.jar"), progress.stream().map(Modrinth.Artifact::filename).toList());
        try (var paths = Files.list(stage)) { assertEquals(3, paths.count()); }
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
        assertThrows(IOException.class, () -> failure.retry(ignored -> {}));
    }

    @Test void failedDependencyCanBeRetriedWithoutRedownloadingEitherRoot() throws Exception {
        var plan = review(rootsWithSharedDependency());
        fixture.failOnce = "shared.jar";
        var failure = assertThrows(Installation.TransferFailure.class, () -> plan.prepare(null));
        assertEquals("Shared", failure.artifact().project());
        Path stage = failure.retry(ignored -> {});
        assertEquals(List.of("alpha.jar", "beta.jar", "shared.jar", "shared.jar"), fixture.transfers);
        assertTrue(Files.isRegularFile(stage.resolve("shared.jar")));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void socketTimeoutIsRetryableAndDoesNotBehaveLikeCancellation() throws Exception {
        var plan = review(rootsWithSharedDependency());
        fixture.timeoutOnce = "beta.jar";
        var failure = assertThrows(Installation.TransferFailure.class, () -> plan.prepare(null));
        assertInstanceOf(java.net.SocketTimeoutException.class, failure.getCause());
        assertFalse(Thread.currentThread().isInterrupted());
        failure.retry(ignored -> {});
        assertEquals(List.of("alpha.jar", "beta.jar", "beta.jar", "shared.jar"), fixture.transfers);
        assertEquals("NONE", Swap.status(game));
    }

    @Test void maximumJournalSizeIncludesEveryRootAndDependency() throws Exception {
        var roots = new ArrayList<Installation.Selection>();
        for (int i = 0; i < 128; i++) {
            roots.add(selection(fixture.add("Project" + i, "Release" + i, "file" + i + ".jar", Map.of("mod" + i, "1"))));
        }
        assertEquals(128, review(roots).changes().size());
        var extra = fixture.add("Extra", "ExtraV1", "extra.jar", Map.of("extra", "1"));
        fixture.requires(roots.getFirst().artifact(), extra);
        assertThrows(IOException.class, () -> review(roots));
        assertTrue(fixture.transfers.isEmpty());
        assertEquals("NONE", Swap.status(game));
    }

    @Test void editingStagingBlocksRetryBeforeAnotherRequest() throws Exception {
        var plan = review(rootsWithSharedDependency());
        fixture.failOnce = "beta.jar";
        var failure = assertThrows(Installation.TransferFailure.class, () -> plan.prepare(null));
        Path stage;
        try (var paths = Files.list(game.resolve(".mcmoddownloader/transactions"))) {
            stage = paths.findFirst().orElseThrow().resolve("staging");
        }
        byte[] edited = Files.readAllBytes(stage.resolve("alpha.jar"));
        edited[0] ^= 1;
        Files.write(stage.resolve("alpha.jar"), edited);
        assertThrows(IOException.class, () -> failure.retry(ignored -> {}));
        assertEquals(List.of("alpha.jar", "beta.jar"), fixture.transfers);
        assertEquals("NONE", Swap.status(game));
    }

    @Test void changingInventoryOrPinningBeforeRetryStopsFurtherTransfer() throws Exception {
        var oldAlpha = fixture.add("Alpha", "AlphaOld", "old-alpha.jar", Map.of("alpha", "1"));
        install(oldAlpha, Map.of("alpha", "1"));
        var alpha = fixture.add("Alpha", "AlphaNew", "alpha.jar", Map.of("alpha", "2"));
        var beta = fixture.add("Beta", "BetaV1", "beta.jar", Map.of("beta", "1"));
        var plan = review(List.of(new Installation.Selection(alpha, "alpha"), selection(beta)));
        fixture.failOnce = "beta.jar";
        var failure = assertThrows(Installation.TransferFailure.class, () -> plan.prepare(null));
        pin(oldAlpha.sha512());
        assertThrows(LocalMods.Pinned.class, () -> failure.retry(ignored -> {}));
        Files.delete(game.resolve(".mcmoddownloader/pins").resolve(oldAlpha.sha512()));
        Files.writeString(game.resolve("mods/personal.jar"), "edited");
        assertThrows(IOException.class, () -> failure.retry(ignored -> {}));
        assertEquals(List.of("alpha.jar", "beta.jar"), fixture.transfers);
        assertEquals("NONE", Swap.status(game));
    }

    private List<Installation.Selection> rootsWithSharedDependency() throws Exception {
        var alpha = fixture.add("Alpha", "AlphaV1", "alpha.jar", Map.of("alpha", "1"));
        var beta = fixture.add("Beta", "BetaV1", "beta.jar", Map.of("beta", "1"));
        var shared = fixture.add("Shared", "SharedV1", "shared.jar", Map.of("shared", "1"));
        fixture.requires(alpha, shared);
        fixture.requires(beta, shared);
        return List.of(selection(alpha), selection(beta));
    }

    private static Installation.Selection selection(Modrinth.Artifact artifact) { return new Installation.Selection(artifact, null); }

    private Installation review(List<Installation.Selection> selected) throws IOException {
        return Installation.reviewCatalog(game, fixture.provider, selected, new ModInventory(versions), owners, direct);
    }

    private void install(Modrinth.Artifact artifact, Map<String, String> ids) throws IOException {
        Path path = Files.write(game.resolve("mods").resolve(artifact.filename()), fixture.bytes.get(artifact.url().getPath()));
        for (var id : ids.entrySet()) {
            versions.put(id.getKey(), id.getValue());
            owners.put(id.getKey(), path);
            direct.add(id.getKey());
        }
    }

    private void pin(String hash) throws IOException {
        Files.writeString(Files.createDirectories(game.resolve(".mcmoddownloader/pins")).resolve(hash), hash);
    }

    private static byte[] jar(Map<String, String> ids) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("META-INF/neoforge.mods.toml"));
            var toml = new StringBuilder("modLoader=\"javafml\"\nloaderVersion=\"[4,)\"\nlicense=\"MIT\"\n");
            for (var id : new java.util.TreeMap<>(ids).entrySet()) {
                toml.append("[[mods]]\nmodId=\"").append(id.getKey()).append("\"\nversion=\"").append(id.getValue()).append("\"\n");
            }
            zip.write(toml.toString().getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    private static final class Fixture {
        final Map<String, JsonObject> versions = new HashMap<>();
        final Map<String, byte[]> bytes = new HashMap<>();
        final Map<String, Integer> queries = new HashMap<>();
        final List<String> transfers = new ArrayList<>();
        final Modrinth provider = new Modrinth(this::open);
        String failOnce;
        String timeoutOnce;

        Modrinth.Artifact add(String project, String version, String filename, Map<String, String> ids) throws Exception {
            byte[] body = jar(ids);
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(body));
            URI uri = URI.create("https://cdn.modrinth.com/data/" + project + "/versions/" + version + "/" + filename);
            var artifact = new Modrinth.Artifact(project, version, filename, body.length, hash, uri);
            var json = new JsonObject();
            for (var item : Map.of("project_id", project, "id", version, "version_number", version, "version_type", "release",
                    "date_published", "2026-01-01T00:00:00Z", "environment", "client_and_server", "status", "listed").entrySet()) {
                json.addProperty(item.getKey(), item.getValue());
            }
            JsonArray games = new JsonArray(); games.add(TARGET.minecraft()); json.add("game_versions", games);
            JsonArray loaders = new JsonArray(); loaders.add("neoforge"); json.add("loaders", loaders);
            json.add("dependencies", new JsonArray());
            var file = new JsonObject();
            file.addProperty("filename", filename); file.addProperty("size", body.length); file.addProperty("primary", true);
            file.addProperty("url", uri.toString());
            var hashes = new JsonObject(); hashes.addProperty("sha512", hash); file.add("hashes", hashes);
            var files = new JsonArray(); files.add(file); json.add("files", files);
            versions.put("/v2/version_file/" + hash, json);
            versions.put("/v2/version/" + version, json);
            bytes.put(uri.getPath(), body);
            return artifact;
        }

        void requires(Modrinth.Artifact from, Modrinth.Artifact target) {
            var dependency = new JsonObject();
            dependency.addProperty("dependency_type", "required");
            dependency.addProperty("project_id", target.project()); dependency.addProperty("version_id", target.version());
            versions.get("/v2/version/" + from.version()).getAsJsonArray("dependencies").add(dependency);
        }

        Modrinth.Response open(URI uri) throws IOException {
            queries.merge(uri.getPath(), 1, Integer::sum);
            if (uri.getHost().equals("cdn.modrinth.com")) {
                String name = uri.getPath().substring(uri.getPath().lastIndexOf('/') + 1);
                transfers.add(name);
                if (name.equals(timeoutOnce)) {
                    timeoutOnce = null;
                    throw new java.net.SocketTimeoutException("Test download timeout");
                }
                if (name.equals(failOnce)) {
                    failOnce = null;
                    return new Modrinth.Response(503, 0, new ByteArrayInputStream(new byte[0]));
                }
                byte[] body = bytes.get(uri.getPath());
                return new Modrinth.Response(200, body.length, new ByteArrayInputStream(body));
            }
            JsonObject version = versions.get(uri.getPath());
            byte[] body = version == null ? new byte[0] : version.toString().getBytes(StandardCharsets.UTF_8);
            return new Modrinth.Response(version == null ? 404 : 200, body.length, new ByteArrayInputStream(body));
        }
    }
}
