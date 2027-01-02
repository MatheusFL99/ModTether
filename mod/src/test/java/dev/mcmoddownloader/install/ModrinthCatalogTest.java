package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.PlatformInfo;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModrinthCatalogTest {
    @Test void missingTitleAllowsSubtitleSeparatorsButPreservesPlusAndRejectsAmbiguity() throws Exception {
        var tracks = project("Plain");
        tracks.addProperty("title", "Create: Tracks");
        var plus = project("Plus");
        plus.addProperty("title", "Create: Tracks+");
        searchHits(tracks, plus);
        assertEquals("Plus", provider().findMissingProject("Create Tracks+").orElseThrow().id());
        searchHits(tracks);
        assertTrue(provider().findMissingProject("Create Tracks+").isEmpty());
        var other = project("Other");
        other.addProperty("title", "Create Tracks+ [Beta]");
        searchHits(plus, other);
        assertTrue(provider().findMissingProject("Create Tracks+").isEmpty());
    }

    @TempDir Path temp;
    private final Map<String, JsonElement> responses = new HashMap<>();
    private final List<URI> requests = new ArrayList<>();

    private Modrinth provider() {
        return provider(BuildPlatform.TARGET);
    }

    private Modrinth provider(PlatformInfo target) {
        return new Modrinth(uri -> {
            requests.add(uri);
            var result = responses.get(uri.getPath());
            var bytes = result == null ? new byte[0] : result.toString().getBytes(StandardCharsets.UTF_8);
            return new Modrinth.Response(result == null ? 404 : 200, bytes.length, new ByteArrayInputStream(bytes));
        }, target);
    }

    @Test void filtersSearchAndReleasesWithTheSameBuildIdentity() throws Exception {
        var provider = provider(PlatformInfo.neoForge("1.21.2", "21.2.1"));
        var other = project("Other");
        other.add("versions", array("1.21.2"));
        searchHits(project("Project"), other);
        assertEquals("Other", provider.search("", 0).projects().getFirst().id());
        assertTrue(requests.getFirst().getQuery().contains("versions:1.21.2"));
        var release = version("Other", "2026-01-01");
        release.add("game_versions", array("1.21.2"));
        releases(version("Old", "2025-01-01"), release);
        assertEquals(1, provider.releases("Project").size());
        assertTrue(requests.getLast().getQuery().contains("game_versions=[\"1.21.2\"]"));
    }

    private static JsonArray array(String... values) {
        var result = new JsonArray();
        for (var value : values) result.add(value);
        return result;
    }

    private static JsonObject project(String id) {
        var result = new JsonObject();
        result.addProperty("project_id", id);
        result.addProperty("project_type", "mod");
        result.addProperty("title", "Mod " + id);
        result.addProperty("description", "Descrição do mod");
        result.addProperty("author", "Author");
        result.addProperty("client_side", "required");
        result.add("environment", array("client_and_server"));
        result.add("versions", array(TARGET.minecraft()));
        result.add("categories", array("neoforge", "technology"));
        return result;
    }

    private static JsonObject version(String id, String date) {
        var result = new JsonObject();
        result.addProperty("id", id);
        result.addProperty("project_id", "Project");
        result.addProperty("version_number", "1.0-" + id);
        result.addProperty("version_type", "release");
        result.addProperty("status", "listed");
        result.addProperty("environment", "client_and_server");
        result.addProperty("date_published", date + "T00:00:00Z");
        result.add("game_versions", array(TARGET.minecraft()));
        result.add("loaders", array("neoforge"));
        var file = new JsonObject();
        file.addProperty("filename", id + ".jar");
        file.addProperty("primary", true);
        file.addProperty("size", 123);
        file.addProperty("url", "https://cdn.modrinth.com/data/Project/versions/" + id + "/" + id + ".jar");
        var hashes = new JsonObject();
        hashes.addProperty("sha512", "a".repeat(128));
        file.add("hashes", hashes);
        var files = new JsonArray();
        files.add(file);
        result.add("files", files);
        result.add("dependencies", new JsonArray());
        return result;
    }

    private void searchHits(JsonObject... projects) {
        var hits = new JsonArray();
        for (var project : projects) hits.add(project);
        var response = new JsonObject();
        response.add("hits", hits);
        responses.put("/v2/search", response);
    }

    private void releases(JsonObject... versions) {
        var response = new JsonArray();
        for (var version : versions) response.add(version);
        responses.put("/v2/project/Project/version", response);
    }

    @Test void searchEncodesUserTextAndPinsCompatibilityFacets() throws Exception {
        searchHits(project("Project"));
        var projects = provider().search("  criação & + teste  ", 20).projects();
        assertEquals(List.of(new Modrinth.Project("Project", "Mod Project", "Descrição do mod", "Author")), projects);
        var uri = requests.getFirst();
        assertEquals("https", uri.getScheme());
        assertEquals("api.modrinth.com", uri.getHost());
        assertEquals("/v2/search", uri.getPath());
        String query = URLDecoder.decode(uri.getRawQuery(), StandardCharsets.UTF_8);
        assertTrue(query.contains("query=criação & + teste&offset=20&limit=10"));
        assertTrue(query.contains("[\"project_type:mod\"]"));
        assertTrue(query.contains("[\"versions:" + TARGET.minecraft() + "\"]"));
        assertTrue(query.contains("[\"categories:neoforge\"]"));
        assertTrue(query.contains("\"environment:client_only\""));
        assertTrue(query.contains("\"environment:singleplayer_only\""));
        assertThrows(UnsupportedOperationException.class, () -> projects.add(projects.getFirst()));
    }

    @Test void searchChecksReturnedCompatibilityAndProjectType() throws Exception {
        var otherGame = project("OtherGame"); otherGame.add("versions", array("1.21.2"));
        var otherLoader = project("OtherLoader"); otherLoader.add("categories", array("fabric"));
        var pack = project("Pack"); pack.addProperty("project_type", "modpack");
        var server = project("Server"); server.remove("environment"); server.addProperty("client_side", "unsupported");
        var environment = project("Environment"); environment.add("environment", array("server_only", "dedicated_server_only"));
        var valid = project("Valid"); valid.add("environment", array("server_only", "client_only"));
        var legacy = project("Legacy"); legacy.remove("environment");
        searchHits(otherGame, otherLoader, pack, server, environment, valid, legacy);
        assertEquals(List.of("Valid", "Legacy"), provider().search("", 0).projects().stream().map(Modrinth.Project::id).toList());
    }

    @Test void paginationUsesUnfilteredHitCount() throws Exception {
        var hits = java.util.stream.IntStream.range(0, 10).mapToObj(i -> project("Mod" + i)).toArray(JsonObject[]::new);
        hits[0].add("versions", array("1.20"));
        searchHits(hits);
        responses.get("/v2/search").getAsJsonObject().addProperty("total_hits", 20);
        var page = provider().search("", 0);
        assertEquals(9, page.projects().size());
        assertTrue(page.hasMore());
        assertFalse(provider().search("", 10).hasMore());
    }

    @Test void multilineDescriptionsKeepOtherHitsVisibleAndRejectControlCodes() throws Exception {
        var other = project("Other");
        other.addProperty("description", "First\nSecond\rThird");
        searchHits(project("Project"), other);
        var hits = provider().search("Lithium", 0).projects();
        assertEquals(2, hits.size());
        assertEquals("First Second Third", hits.getLast().description());
        other.addProperty("description", "Unsafe\u0000description");
        searchHits(other);
        assertThrows(IOException.class, () -> provider().search("Lithium", 0));
    }

    @Test void searchRejectsInvalidInputBeforeNetwork() {
        var provider = provider();
        assertThrows(IOException.class, () -> provider.search(null, 0));
        assertThrows(IOException.class, () -> provider.search("x".repeat(81), 0));
        assertThrows(IOException.class, () -> provider.search("line\nother", 0));
        assertThrows(IOException.class, () -> provider.search("ok", -1));
        assertThrows(IOException.class, () -> provider.search("ok", 10001));
        assertTrue(requests.isEmpty());
    }

    @Test void searchRejectsOversizedDuplicateAndMalformedResults() {
        var provider = provider();
        searchHits(project("Project"), project("Project"));
        assertThrows(IOException.class, () -> provider.search("", 0));
        var tooMany = new JsonObject[11];
        for (int index = 0; index < tooMany.length; index++) tooMany[index] = project("P" + index);
        searchHits(tooMany);
        assertThrows(IOException.class, () -> provider.search("", 0));
        var invalid = project("Project"); invalid.addProperty("title", "Injected\u00a7k");
        searchHits(invalid);
        assertThrows(IOException.class, () -> provider.search("", 0));
        invalid.addProperty("title", "Safe"); invalid.addProperty("project_id", "../outside");
        assertThrows(IOException.class, () -> provider.search("", 0));
    }

    @Test void releasesFilterCompatibilityAndSortByPublication() throws Exception {
        var older = version("Older", "2025-01-01");
        var newer = version("Newer", "2026-01-01"); newer.addProperty("version_type", "beta");
        var otherLoader = version("Fabric", "2026-02-01"); otherLoader.add("loaders", array("fabric"));
        var otherGame = version("OtherGame", "2026-02-01"); otherGame.add("game_versions", array("1.21.2"));
        var server = version("Server", "2026-02-01"); server.addProperty("environment", "server_only");
        var archived = version("Archived", "2026-02-01"); archived.addProperty("status", "archived");
        releases(older, otherLoader, server, archived, otherGame, newer);
        var provider = provider();
        var releases = provider.releases("Project");
        assertEquals(List.of("Newer", "Older"), releases.stream().map(release -> release.artifact().version()).toList());
        assertEquals("beta", releases.getFirst().type());
        String query = URLDecoder.decode(requests.getFirst().getRawQuery(), StandardCharsets.UTF_8);
        assertTrue(query.contains("loaders=[\"neoforge\"]"));
        assertTrue(query.contains("game_versions=[\"" + TARGET.minecraft() + "\"]"));
        assertThrows(IOException.class, () -> provider.download(releases.getFirst().artifact(), temp.resolve("mod.jar")));
        assertEquals(1, requests.size());
    }

    @Test void releasesConsultProjectForLegacyEnvironment() throws Exception {
        var version = version("Legacy", "2026-01-01"); version.remove("environment");
        releases(version);
        var info = new JsonObject();
        info.addProperty("id", "Project");
        info.addProperty("project_type", "mod");
        info.addProperty("client_side", "unsupported");
        responses.put("/v2/project/Project", info);
        assertTrue(provider().releases("Project").isEmpty());
        assertEquals(2, requests.size());
        info.addProperty("client_side", "optional");
        assertEquals(1, provider().releases("Project").size());
    }

    @Test void oldFilenameWithSpacesDoesNotBlockOtherVersionsOrAuthorizeDownloads() throws Exception {
        var old = version("Old", "2025-01-01");
        var file = old.getAsJsonArray("files").get(0).getAsJsonObject();
        file.addProperty("filename", "Old release.jar");
        file.addProperty("url", "https://cdn.modrinth.com/data/Project/versions/Old/Old%20release.jar");
        releases(old, version("Current", "2026-01-01"));
        var results = provider().releases("Project");
        assertEquals(1, results.size());
        assertEquals("Current.jar", results.getFirst().artifact().filename());
        assertThrows(IllegalArgumentException.class, () -> new Modrinth.Artifact("Project", "Old",
                "Old release.jar", 123, "a".repeat(128), URI.create(file.get("url").getAsString())));
    }

    @Test void releasesRejectOtherIdentityDuplicatePrimaryAndUntrustedUrl() {
        var provider = provider();
        var version = version("Version", "2026-01-01"); version.addProperty("project_id", "Other");
        releases(version);
        assertThrows(IOException.class, () -> provider.releases("Project"));
        version = version("Version", "2026-01-01");
        version.getAsJsonArray("files").add(version.getAsJsonArray("files").get(0).deepCopy());
        releases(version);
        assertThrows(IOException.class, () -> provider.releases("Project"));
        version = version("Version", "2026-01-01");
        version.getAsJsonArray("files").get(0).getAsJsonObject().addProperty("url", "https://elsewhere.example/mod.jar");
        releases(version);
        assertThrows(IOException.class, () -> provider.releases("Project"));
    }

    @Test void releasesRejectInvalidProjectAndMalformedVersionMetadata() {
        var provider = provider();
        assertThrows(IOException.class, () -> provider.releases("../escape"));
        assertTrue(requests.isEmpty());
        var version = version("Version", "2026-01-01"); version.addProperty("date_published", "tomorrow");
        releases(version);
        assertThrows(IOException.class, () -> provider.releases("Project"));
        version.addProperty("date_published", "2026-01-01T00:00:00Z"); version.addProperty("version_type", "unknown");
        assertThrows(IOException.class, () -> provider.releases("Project"));
    }

    @Test void identifyUsesExactHashAndHandlesAbsentAndArchivedFiles() throws Exception {
        var provider = provider();
        assertNull(provider.identify("a".repeat(128)));
        var version = version("Version", "2026-01-01"); version.addProperty("status", "archived");
        version.getAsJsonArray("files").get(0).getAsJsonObject().addProperty("primary", false);
        responses.put("/v2/version_file/" + "a".repeat(128), version);
        var identified = provider.identify("A".repeat(128));
        assertEquals("Version", identified.artifact().version());
        assertEquals("a".repeat(128), identified.artifact().sha512());
        assertEquals("algorithm=sha512", requests.getLast().getQuery());
        assertThrows(IOException.class, () -> provider.download(identified.artifact(), temp.resolve("installed.jar")));
    }

    @Test void identifyRejectsMismatchingHashAndIncompatibleVersion() {
        var provider = provider();
        assertThrows(IOException.class, () -> provider.identify("not-a-hash"));
        assertTrue(requests.isEmpty());
        var version = version("Version", "2026-01-01");
        responses.put("/v2/version_file/" + "b".repeat(128), version);
        assertThrows(IOException.class, () -> provider.identify("b".repeat(128)));
        version.add("loaders", array("fabric"));
        responses.put("/v2/version_file/" + "a".repeat(128), version);
        assertThrows(IOException.class, () -> provider.identify("a".repeat(128)));
    }

    @Test void catalogReportsHttpLimitsAndOversizedResponses() {
        var limited = new Modrinth(uri -> new Modrinth.Response(429, 0, new ByteArrayInputStream(new byte[0])));
        assertTrue(assertThrows(IOException.class, () -> limited.search("", 0)).getMessage().contains("Limite"));
        assertThrows(IOException.class, () -> limited.releases("Project"));
        assertThrows(IOException.class, () -> limited.identify("a".repeat(128)));
        var oversized = new Modrinth(uri -> new Modrinth.Response(200, 4 * 1024 * 1024 + 1,
                new ByteArrayInputStream(new byte[0])));
        assertThrows(IOException.class, () -> oversized.search("", 0));
        assertThrows(IOException.class, () -> oversized.releases("Project"));
    }

    @Test void canceledCatalogRequestNeverOpensTransport() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedIOException.class, () -> provider().search("", 0));
            assertTrue(requests.isEmpty());
        } finally {
            Thread.interrupted();
        }
    }
}
