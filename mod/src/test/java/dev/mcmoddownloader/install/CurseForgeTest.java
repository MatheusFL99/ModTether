package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.PlatformInfo;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CurseForgeTest {
    private static final String SHA1 = "a".repeat(40);
    private final JsonObject project = project("123");
    private final JsonObject file = file("123", "6000123");
    private final Map<Integer, JsonObject> pages = new HashMap<>();
    private final List<URI> requests = new ArrayList<>();
    private int status = 200;

    private CurseForge provider() {
        return provider(BuildPlatform.TARGET);
    }

    private CurseForge provider(PlatformInfo target) {
        return new CurseForge(uri -> {
            requests.add(uri);
            if (status != 200) return response(status, "{}");
            assertEquals("https", uri.getScheme());
            assertEquals("api.curseforge.com", uri.getHost());
            JsonObject result;
            if (uri.getPath().equals("/v1/mods/123")) result = wrapped(project);
            else if (uri.getPath().equals("/v1/mods/123/files/6000123")) result = wrapped(file);
            else {
                int offset = Integer.parseInt(java.util.Arrays.stream(uri.getQuery().split("&"))
                        .filter(value -> value.startsWith("index=")).findFirst().orElseThrow().substring(6));
                result = pages.get(offset);
                if (result == null) result = page(0, uri.getPath().endsWith("search") ? 10 : 50, 0);
            }
            return response(200, result.toString());
        }, target);
    }

    @Test void usesSelectedBuildForRequestsAndReturnedFileCompatibility() throws Exception {
        var provider = provider(PlatformInfo.neoForge("1.21.2", "21.2.1"));
        pages.put(0, page(0, 50, 1, file));
        assertTrue(provider.files("123").isEmpty());
        file.getAsJsonArray("gameVersions").add("1.21.2");
        assertEquals(1, provider.files("123").size());
        assertTrue(requests.getLast().getQuery().contains("gameVersion=1.21.2&modLoaderType=6"));
    }

    private static Modrinth.Response response(int status, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        return new Modrinth.Response(status, bytes.length, new ByteArrayInputStream(bytes));
    }

    private static JsonObject wrapped(JsonObject value) {
        var result = new JsonObject();
        result.add("data", value);
        return result;
    }

    private static JsonObject project(String id) {
        var result = new JsonObject();
        result.addProperty("id", Long.parseLong(id));
        result.addProperty("gameId", 432);
        result.addProperty("classId", 6);
        result.addProperty("slug", "sample-mod");
        result.addProperty("name", "Sample");
        result.addProperty("summary", "Sample mod description");
        result.addProperty("isAvailable", true);
        result.addProperty("allowModDistribution", true);
        var authors = new JsonArray();
        var author = new JsonObject(); author.addProperty("name", "Author"); authors.add(author);
        result.add("authors", authors);
        return result;
    }

    private static JsonObject file(String project, String id) {
        var result = new JsonObject();
        result.addProperty("id", Long.parseLong(id));
        result.addProperty("modId", Long.parseLong(project));
        result.addProperty("gameId", 432);
        result.addProperty("fileName", "sample-1.0.jar");
        result.addProperty("releaseType", 1);
        result.addProperty("fileStatus", 4);
        result.addProperty("isAvailable", true);
        result.addProperty("fileLength", 30);
        result.addProperty("fileDate", "2026-01-01T00:00:00Z");
        long number = Long.parseLong(id);
        result.addProperty("downloadUrl", "https://edge.forgecdn.net/files/" + number / 1000 + "/" + number % 1000 + "/sample-1.0.jar");
        var hashes = new JsonArray(); var hash = new JsonObject(); hash.addProperty("algo", 1); hash.addProperty("value", SHA1); hashes.add(hash);
        result.add("hashes", hashes);
        var versions = new JsonArray(); versions.add(TARGET.minecraft()); versions.add("NeoForge"); result.add("gameVersions", versions);
        return result;
    }

    private static JsonObject page(int index, int size, int total, JsonObject... items) {
        var result = new JsonObject();
        var values = new JsonArray(); for (var item : items) values.add(item);
        result.add("data", values);
        var pagination = new JsonObject();
        pagination.addProperty("index", index); pagination.addProperty("pageSize", size);
        pagination.addProperty("resultCount", items.length); pagination.addProperty("totalCount", total);
        result.add("pagination", pagination);
        return result;
    }

    private CurseForge.File listed() throws IOException {
        pages.put(0, page(0, 50, 1, file));
        return provider().files("123").getFirst();
    }

    @Test void searchFiltersByGameLoaderAndTypeAndEncodesUserText() throws Exception {
        pages.put(0, page(0, 10, 20, project));
        var result = provider().search(" A&B ", 0);
        assertTrue(result.hasMore());
        assertEquals("123", result.projects().getFirst().id());
        assertEquals("Author", result.projects().getFirst().author());
        var query = requests.getFirst().getRawQuery();
        assertTrue(query.contains("gameId=432&classId=6&gameVersion=" + TARGET.minecraft() + "&modLoaderType=6"));
        assertTrue(query.contains("searchFilter=A%26B"));
        assertEquals(1, requests.size());
    }

    @Test void searchRejectsInvalidQueryAndRespectsTheOfficialLastPage() throws Exception {
        var provider = provider();
        assertThrows(IOException.class, () -> provider.search("a".repeat(81), 0));
        assertThrows(IOException.class, () -> provider.search("a\nb", 0));
        assertThrows(IOException.class, () -> provider.search("", -1));
        assertThrows(IOException.class, () -> provider.search("", 9991));
        assertTrue(requests.isEmpty());
        pages.put(9990, page(9990, 10, 20_000, project));
        assertFalse(provider.search("", 9990).hasMore());
    }

    @Test void searchRejectsDuplicateIdsAndIgnoresOtherGamesOrClasses() throws Exception {
        var otherGame = project("124"); otherGame.addProperty("gameId", 1);
        var otherClass = project("125"); otherClass.addProperty("classId", 4471);
        pages.put(0, page(0, 10, 3, otherGame, project, otherClass));
        assertEquals(List.of("123"), provider().search("", 0).projects().stream().map(Modrinth.Project::id).toList());
        pages.put(0, page(0, 10, 2, project, project));
        assertThrows(IOException.class, () -> provider().search("", 0));
    }

    @Test void searchValidatesPaginationAndProjectText() {
        var malformed = page(0, 10, 1, project);
        malformed.getAsJsonObject("pagination").addProperty("index", 10);
        pages.put(0, malformed);
        assertThrows(IOException.class, () -> provider().search("", 0));
        pages.put(0, page(0, 10, 1, project));
        project.addProperty("name", "bad\nname");
        assertThrows(IOException.class, () -> provider().search("", 0));
    }

    @Test void listsCompatibleFilesAndRevalidatesExactIdentity() throws Exception {
        var selected = listed();
        assertTrue(selected.automatic());
        assertEquals(SHA1, selected.sha1());
        assertEquals("release", selected.type());
        assertEquals("https://www.curseforge.com/minecraft/mc-mods/sample-mod/files/6000123", selected.page());
        provider().verify(selected);
        assertTrue(requests.stream().anyMatch(uri -> uri.getPath().equals("/v1/mods/123/files/6000123")));
    }

    @Test void listsAllPagesAndSortsByPublication() throws Exception {
        var first = new JsonObject[50];
        for (int i = 0; i < first.length; i++) first[i] = file("123", Integer.toString(6_000_123 + i));
        var latest = file("123", "7000123"); latest.addProperty("fileDate", "2026-02-01T00:00:00Z");
        pages.put(0, page(0, 50, 51, first));
        pages.put(50, page(50, 50, 51, latest));
        var results = provider().files("123");
        assertEquals(51, results.size());
        assertEquals("7000123", results.getFirst().id());
        assertEquals(3, requests.size());
    }

    @Test void filtersIncompatibleVersionsAndNonJarFiles() throws Exception {
        var forge = file("123", "6000124"); forge.getAsJsonArray("gameVersions").set(1, new com.google.gson.JsonPrimitive("Forge"));
        var older = file("123", "6000125"); older.getAsJsonArray("gameVersions").set(0, new com.google.gson.JsonPrimitive("1.20.1"));
        var zip = file("123", "6000126"); zip.addProperty("fileName", "sample.zip");
        pages.put(0, page(0, 50, 4, forge, file, older, zip));
        assertEquals(List.of("6000123"), provider().files("123").stream().map(CurseForge.File::id).toList());
    }

    @Test void restrictedOrUncertainDistributionKeepsManualPageAndNoDownloadUrl() throws Exception {
        for (var permission : List.of(JsonNull.INSTANCE, new com.google.gson.JsonPrimitive(false), new com.google.gson.JsonPrimitive("true"))) {
            project.add("allowModDistribution", permission);
            var selected = listed();
            assertFalse(selected.automatic()); assertNull(selected.url());
            assertTrue(selected.page().startsWith("https://www.curseforge.com/"));
            assertThrows(IOException.class, () -> provider().verify(selected));
        }
        project.remove("allowModDistribution");
        assertFalse(listed().automatic());
    }

    @Test void missingHashOrUrlPreventsAutomaticDistribution() throws Exception {
        file.remove("hashes"); assertFalse(listed().automatic());
        file.add("hashes", file("123", "6000123").get("hashes"));
        file.add("downloadUrl", JsonNull.INSTANCE); assertFalse(listed().automatic());
    }

    @Test void unsafeCdnAndPathsKeepManualAcquisitionAvailable() throws Exception {
        for (String value : List.of("http://edge.forgecdn.net/files/6000/123/sample-1.0.jar",
                "https://edge.forgecdn.net.evil.test/files/6000/123/sample-1.0.jar",
                "https://edge.forgecdn.net/files/6000/124/sample-1.0.jar",
                "https://edge.forgecdn.net/files/6000/123/other.jar",
                "https:relative-path",
                "https:///files/6000/123/sample-1.0.jar",
                "https://user@edge.forgecdn.net/files/6000/123/sample-1.0.jar",
                "https://edge.forgecdn.net:443/files/6000/123/sample-1.0.jar",
                "https://edge.forgecdn.net/files/6000/123/sample-1.0.jar?mirror=1",
                "https://edge.forgecdn.net/files/6000/123/sample-1.0.jar#fragment")) {
            file.addProperty("downloadUrl", value);
            assertFalse(listed().automatic(), value);
        }
    }

    @Test void alternativeServerEarlyAccessAndUnavailableFilesRequireManualAcquisition() throws Exception {
        for (String field : List.of("isServerPack", "isEarlyAccessContent", "exposeAsAlternative")) {
            file.addProperty(field, true); assertFalse(listed().automatic(), field); file.remove(field);
        }
        file.addProperty("parentProjectFileId", 42); assertFalse(listed().automatic()); file.remove("parentProjectFileId");
        file.addProperty("isAvailable", false); assertFalse(listed().automatic()); file.addProperty("isAvailable", true);
        file.addProperty("fileStatus", 6); assertFalse(listed().automatic()); file.addProperty("fileStatus", 4);
        project.addProperty("isAvailable", false); assertFalse(listed().automatic());
    }

    @Test void revalidationRejectsPermissionAndMetadataChanges() throws Exception {
        var selected = listed();
        project.addProperty("allowModDistribution", false);
        assertThrows(CurseForge.Restricted.class, () -> provider().verify(selected));
        project.addProperty("allowModDistribution", true);
        file.addProperty("fileLength", 31);
        assertThrows(CurseForge.Restricted.class, () -> provider().verify(selected));
        file.addProperty("fileLength", 30);
        file.addProperty("modId", 124);
        assertThrows(CurseForge.Restricted.class, () -> provider().verify(selected));
    }

    @Test void rejectsDuplicateFilesWrongProjectsAndUnsafeSlugs() throws Exception {
        pages.put(0, page(0, 50, 2, file, file));
        assertThrows(IOException.class, () -> provider().files("123"));
        pages.put(0, page(0, 50, 1, file));
        file.addProperty("modId", 124);
        assertThrows(IOException.class, () -> provider().files("123"));
        file.addProperty("modId", 123); project.addProperty("slug", "../../outside");
        assertThrows(IOException.class, () -> provider().files("123"));
    }

    @Test void distinguishesAuthenticationRateLimitsAndRefusesRedirects() {
        for (int value : List.of(401, 403)) {
            status = value;
            assertThrows(CurseForge.Unauthorized.class, () -> provider().search("", 0));
        }
        status = 429; assertThrows(CurseForge.RateLimited.class, () -> provider().search("", 0));
        for (int value : List.of(302, 404, 500)) {
            status = value; assertThrows(IOException.class, () -> provider().search("", 0));
        }
    }

    @Test void boundsResponseAndHonorsInterruptionBeforeNetworkAccess() {
        var oversized = new CurseForge(uri -> new Modrinth.Response(200, 4L * 1024 * 1024 + 1, InputStream.nullInputStream()));
        assertThrows(IOException.class, () -> oversized.search("", 0));
        Thread.currentThread().interrupt();
        try { assertThrows(InterruptedIOException.class, () -> provider().search("", 0)); }
        finally { Thread.interrupted(); }
        assertTrue(requests.isEmpty());
    }

    @Test void rejectsForgedFileDescriptorsAndNormalizesSha1() {
        var selected = new CurseForge.File("123", "6000123", "sample-1.0.jar", "release", Instant.EPOCH, 30,
                "A".repeat(40), URI.create("https://mediafilez.forgecdn.net/files/6000/123/sample-1.0.jar"), "sample-mod");
        assertEquals(SHA1, selected.sha1());
        assertTrue(selected.automatic());
        assertThrows(IllegalArgumentException.class, () -> new CurseForge.File("123", "6000123", "../sample.jar", "release",
                Instant.EPOCH, 30, SHA1, null, "sample-mod"));
        assertThrows(IllegalArgumentException.class, () -> new CurseForge.File("123", "6000123", "sample.jar", "release",
                Instant.EPOCH, 30, null, URI.create("https://edge.forgecdn.net/files/6000/123/sample.jar"), "sample-mod"));
        assertThrows(IllegalArgumentException.class, () -> new CurseForge.File("123", "6000123", "sample.jar", "release",
                Instant.EPOCH, 30, SHA1, null, "../../outside"));
    }
}
