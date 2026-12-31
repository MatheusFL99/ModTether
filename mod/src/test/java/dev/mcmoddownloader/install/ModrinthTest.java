package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModrinthTest {
    @TempDir Path temp;
    final Map<String, JsonObject> versions = new HashMap<>();
    final Map<String, JsonObject> hashes = new HashMap<>();
    final Map<String, List<JsonObject>> projects = new HashMap<>();
    final Map<String, byte[]> contents = new HashMap<>();
    final List<URI> requests = new ArrayList<>();
    int httpStatus = 200;

    private Modrinth provider() {
        return new Modrinth(uri -> {
            requests.add(uri);
            if (httpStatus != 200) return response(httpStatus, new byte[0]);
            if (uri.getHost().equals("cdn.modrinth.com")) return response(200, contents.get(uri.getPath()));
            String path = uri.getPath().substring("/v2/".length());
            Object value = null;
            if (path.startsWith("version_file/")) value = hashes.get(path.substring("version_file/".length()));
            else if (path.startsWith("version/")) value = versions.get(path.substring("version/".length()));
            else if (path.startsWith("project/")) {
                String project = path.split("/")[1];
                if (path.endsWith("/version")) {
                    var array = new JsonArray();
                    projects.getOrDefault(project, List.of()).forEach(array::add);
                    value = array;
                } else {
                    var info = new JsonObject();
                    info.addProperty("id", project);
                    info.addProperty("project_type", "mod");
                    info.addProperty("client_side", project.equals("Server") ? "unsupported" : "required");
                    value = info;
                }
            }
            return value == null ? response(404, new byte[0]) : response(200, value.toString().getBytes(StandardCharsets.UTF_8));
        });
    }

    private static Modrinth.Response response(int status, byte[] body) {
        return new Modrinth.Response(status, body.length, new ByteArrayInputStream(body));
    }

    private String add(String project, String id) throws Exception {
        byte[] body = (project + id).getBytes(StandardCharsets.UTF_8);
        String hash = hash(body);
        var version = new JsonObject();
        version.addProperty("id", id);
        version.addProperty("project_id", project);
        version.addProperty("status", "listed");
        version.addProperty("environment", "client_and_server");
        version.addProperty("version_type", "release");
        version.addProperty("date_published", "2026-01-01T00:00:00Z");
        var games = new JsonArray(); games.add(TARGET.minecraft()); version.add("game_versions", games);
        var loaders = new JsonArray(); loaders.add("neoforge"); version.add("loaders", loaders);
        version.add("dependencies", new JsonArray());
        var file = new JsonObject();
        file.addProperty("filename", project + "-" + id + ".jar");
        file.addProperty("size", body.length);
        file.addProperty("primary", true);
        String path = "/data/" + project + "/versions/" + id + "/" + project + "-" + id + ".jar";
        file.addProperty("url", "https://cdn.modrinth.com" + path);
        var fileHashes = new JsonObject(); fileHashes.addProperty("sha512", hash); file.add("hashes", fileHashes);
        var files = new JsonArray(); files.add(file); version.add("files", files);
        versions.put(id, version);
        hashes.put(hash, version);
        projects.computeIfAbsent(project, ignored -> new ArrayList<>()).add(version);
        contents.put(path, body);
        return hash;
    }

    private void dependency(String from, String project, String id, String type) {
        var dep = new JsonObject();
        dep.addProperty("project_id", project);
        dep.addProperty("version_id", id);
        dep.addProperty("dependency_type", type);
        versions.get(from).getAsJsonArray("dependencies").add(dep);
    }

    private static String hash(byte[] body) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(body));
    }

    @Test void resolvesExactHashAndRequiredDependencyOnceThroughCycles() throws Exception {
        String root = add("Root", "A1"); add("Library", "B1");
        dependency("A1", "Library", "B1", "required");
        dependency("B1", "Root", "A1", "required");
        assertEquals(List.of("A1", "B1"), provider().resolve(List.of(root, root), List.of()).stream().map(Modrinth.Artifact::version).toList());
    }

    @Test void singlePlayerSelectionIsLimitedToVoluntaryCatalogInstalls() throws Exception {
        String root = add("Solo", "Single");
        versions.get("Single").addProperty("environment", "singleplayer_only");
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
        assertEquals(root, provider().resolveCatalog(root, List.of()).getFirst().sha512());
        String multiplayer = add("Shared", "Both");
        dependency("Both", "Solo", "Single", "required");
        assertThrows(IOException.class, () -> provider().resolve(List.of(multiplayer), List.of()));
    }

    @Test void doesNotInstallOptionalEmbeddedOrServerOnlyDependencies() throws Exception {
        String root = add("Root", "A1"); add("Server", "B1");
        versions.get("B1").addProperty("environment", "dedicated_server_only");
        dependency("A1", "Optional", null, "optional");
        dependency("A1", "Embedded", null, "embedded");
        dependency("A1", "Server", "B1", "required");
        assertEquals(1, provider().resolve(List.of(root), List.of()).size());
    }

    @Test void preservesExistingDependencyAndUnknownPersonalMod() throws Exception {
        String root = add("Root", "A1"), library = add("Library", "B1");
        dependency("A1", "Library", "B1", "required");
        assertEquals(List.of("A1"), provider().resolve(List.of(root), List.of(library, "a".repeat(128))).stream().map(Modrinth.Artifact::version).toList());
    }

    @Test void installedArchiveNameCanContainSpacesWithoutAuthorizingUnsafeDownload() throws Exception {
        String root = add("Root", "A1"), lib = add("Library", "B1");
        dependency("A1", "Library", "B1", "required");
        var file = versions.get("B1").getAsJsonArray("files").get(0).getAsJsonObject();
        file.addProperty("filename", "Library (existing).jar");
        file.addProperty("url", "https://cdn.modrinth.com/data/Library/versions/B1/Library%20(existing).jar");
        assertEquals(List.of("A1"), provider().resolve(List.of(root), List.of(lib)).stream().map(Modrinth.Artifact::version).toList());
        assertThrows(IOException.class, () -> provider().resolve(List.of(lib), List.of()));
    }

    @Test void batchesRetainedHashesAndRejectsUnrequestedOrWrongHashResponses() throws Exception {
        String root = add("Root", "A1"), lib = add("Library", "B1");
        var retained = new ArrayList<String>();
        retained.add(lib);
        for (int i = 0; i < 70; i++) retained.add(String.format("%0128x", i));
        var sizes = new ArrayList<Integer>();
        var wrong = new java.util.concurrent.atomic.AtomicInteger();
        var catalog = new Modrinth(new Modrinth.Transport() {
            @Override public Modrinth.Response open(URI uri) {
                if (uri.getPath().equals("/v2/version_file/" + root))
                    return response(200, versions.get("A1").toString().getBytes(StandardCharsets.UTF_8));
                return response(404, new byte[0]);
            }
            @Override public Modrinth.Response openBatch(URI uri, byte[] body) {
                assertEquals("/v2/version_files", uri.getPath());
                var req = com.google.gson.JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
                assertEquals("sha512", req.get("algorithm").getAsString());
                var batch = req.getAsJsonArray("hashes");
                sizes.add(batch.size());
                var out = new JsonObject();
                if (wrong.get() == 1) out.add("f".repeat(128), versions.get("B1"));
                else if (wrong.get() == 2) out.add(batch.get(0).getAsString(), versions.get("A1"));
                else for (var key : batch) if (key.getAsString().equals(lib)) out.add(lib, versions.get("B1"));
                return response(200, out.toString().getBytes(StandardCharsets.UTF_8));
            }
        });
        assertEquals(1, catalog.resolve(List.of(root), retained).size());
        assertEquals(List.of(32, 32, 7), sizes);
        wrong.set(1);
        assertThrows(IOException.class, () -> catalog.resolve(List.of(root), retained));
        wrong.set(2);
        assertThrows(IOException.class, () -> catalog.resolve(List.of(root), retained));
    }

    @Test void fallsBackToProjectClientSideForLegacyApiVersions() throws Exception {
        String root = add("Root", "A1"); add("Server", "B1");
        versions.get("A1").remove("environment"); versions.get("B1").remove("environment");
        dependency("A1", "Server", "B1", "required");
        assertEquals(1, provider().resolve(List.of(root), List.of()).size());
        assertTrue(requests.stream().anyMatch(uri -> uri.getPath().equals("/v2/project/Root")));
    }

    @Test void cyclePreservesExactRootFileWithoutPrimaryFlag() throws Exception {
        String root = add("Root", "A1"); add("Library", "B1");
        versions.get("A1").getAsJsonArray("files").get(0).getAsJsonObject().addProperty("primary", false);
        dependency("A1", "Library", "B1", "required"); dependency("B1", "Root", "A1", "required");
        assertEquals(2, provider().resolve(List.of(root), List.of()).size());
    }

    @Test void doesNotInstallUnrelatedPersonalModDependencies() throws Exception {
        String root = add("Root", "A1"), personal = add("Personal", "P1");
        dependency("P1", "Outside", "Z9", "required");
        assertEquals(1, provider().resolve(List.of(root), List.of(personal)).size());
    }

    @Test void rejectsTwoVersionsOfOneProject() throws Exception {
        String root = add("Root", "A1"), local = add("Library", "B0"); add("Library", "B1");
        dependency("A1", "Library", "B1", "required");
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of(local)));
    }

    @Test void rejectsIncompatibilityDeclaredByExistingMod() throws Exception {
        String root = add("Root", "A1"), local = add("Visual", "V1");
        dependency("V1", "Root", "A1", "incompatible");
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of(local)));
    }

    @Test void picksLatestStableCompatibleDependencyDeterministically() throws Exception {
        String root = add("Root", "A1"); add("Library", "B1"); add("Library", "B2"); add("Library", "B3");
        versions.get("B2").addProperty("date_published", "2026-02-01T00:00:00Z");
        versions.get("B3").addProperty("version_type", "beta");
        versions.get("B3").addProperty("date_published", "2026-03-01T00:00:00Z");
        dependency("A1", "Library", null, "required");
        assertEquals(List.of("A1", "B2"), provider().resolve(List.of(root), List.of()).stream().map(Modrinth.Artifact::version).toList());
    }

    @Test void rejectsMissingOrExternalDependency() throws Exception {
        String root = add("Root", "A1");
        dependency("A1", null, null, "required");
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
    }

    @Test void rejectsDifferentVersionIdentityAndUnknownHash() throws Exception {
        String root = add("Root", "A1"); add("Library", "B1");
        dependency("A1", "Other", "B1", "required");
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
        assertThrows(IOException.class, () -> provider().resolve(List.of("a".repeat(128)), List.of()));
    }

    @Test void rejectsIncompatibleLoaderAndUnavailableDistribution() throws Exception {
        String root = add("Root", "A1");
        versions.get("A1").getAsJsonArray("loaders").set(0, new com.google.gson.JsonPrimitive("fabric"));
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
        versions.get("A1").getAsJsonArray("loaders").set(0, new com.google.gson.JsonPrimitive("neoforge"));
        versions.get("A1").addProperty("status", "draft");
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
    }

    @Test void rejectsDifferentHashAndAmbiguousFiles() throws Exception {
        String root = add("Root", "A1");
        hashes.put("a".repeat(128), versions.get("A1"));
        assertThrows(IOException.class, () -> provider().resolve(List.of("a".repeat(128)), List.of()));
        versions.get("A1").getAsJsonArray("files").add(versions.get("A1").getAsJsonArray("files").get(0).deepCopy());
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
    }

    @Test void rejectsArbitraryUrlAndTraversalFilename() throws Exception {
        String root = add("Root", "A1");
        var file = versions.get("A1").getAsJsonArray("files").get(0).getAsJsonObject();
        file.addProperty("url", "http://localhost/private.jar");
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
        file.addProperty("url", "https://cdn.modrinth.com/data/Root/versions/A1/Root-A1.jar");
        file.addProperty("filename", "../escape.jar");
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
    }

    @Test void downloadsAndChecksSha512WithoutOverwriting() throws Exception {
        String root = add("Root", "A1");
        var provider = provider(); var file = provider.resolve(List.of(root), List.of()).getFirst();
        Path destination = temp.resolve(file.filename());
        provider.download(file, destination);
        assertEquals(root, hash(Files.readAllBytes(destination)));
        assertThrows(IOException.class, () -> provider.download(file, destination));
        assertEquals(root, hash(Files.readAllBytes(destination)));
    }

    @Test void removesHashMismatchPartialFile() throws Exception {
        String root = add("Root", "A1");
        var provider = provider(); var file = provider.resolve(List.of(root), List.of()).getFirst();
        contents.put(file.url().getPath(), "xxxxxx".getBytes(StandardCharsets.UTF_8));
        Path destination = temp.resolve(file.filename());
        assertThrows(IOException.class, () -> provider.download(file, destination));
        assertFalse(Files.exists(destination));
    }

    @Test void removesTruncatedPartialAndRefusesRedirect() throws Exception {
        String root = add("Root", "A1");
        var normal = provider();
        var artifact = normal.resolve(List.of(root), List.of()).getFirst();
        var provider = new Modrinth(uri -> uri.getHost().equals("cdn.modrinth.com")
                ? new Modrinth.Response(200, -1, new ByteArrayInputStream(new byte[]{1})) : response(200, versions.get("A1").toString().getBytes(StandardCharsets.UTF_8)));
        provider.resolve(List.of(root), List.of());
        Path destination = temp.resolve("truncated.jar");
        assertThrows(IOException.class, () -> provider.download(artifact, destination));
        assertFalse(Files.exists(destination));
        httpStatus = 302;
        assertThrows(IOException.class, () -> normal.download(artifact, destination));
        assertFalse(Files.exists(destination));
    }

    @Test void refusesArtifactWithoutPriorResolution() throws Exception {
        String root = add("Root", "A1");
        var artifact = provider().resolve(List.of(root), List.of()).getFirst();
        assertThrows(IOException.class, () -> provider().download(artifact, temp.resolve("untrusted.jar")));
    }

    @Test void reportsRateLimitAndHonorsInterruption() throws Exception {
        String root = add("Root", "A1");
        httpStatus = 429;
        assertEquals("Limite de consultas do Modrinth. Aguarde e tente novamente.",
                assertThrows(Modrinth.RateLimited.class, () -> provider().resolve(List.of(root), List.of())).getMessage());
        assertThrows(Modrinth.RateLimited.class, () -> provider().search("Root", 0));
        assertThrows(Modrinth.RateLimited.class, () -> provider().releases("Root"));
        assertThrows(Modrinth.RateLimited.class, () -> provider().identify(root));
        Thread.currentThread().interrupt();
        try { assertThrows(InterruptedIOException.class, () -> provider().resolve(List.of(root), List.of())); }
        finally { Thread.interrupted(); }
    }

    @Test void rejectsSeveralPrimaryDependencyFilesAndNoStableVersion() throws Exception {
        String root = add("Root", "A1"); add("Library", "B1");
        dependency("A1", "Library", null, "required");
        var files = versions.get("B1").getAsJsonArray("files");
        files.add(files.get(0).deepCopy());
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
        versions.get("B1").addProperty("version_type", "beta");
        assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
    }

    @Test void refusesOversizedApiResponseWithoutReadingIt() throws Exception {
        var provider = new Modrinth(uri -> new Modrinth.Response(200, Long.MAX_VALUE, new InputStream() {
            @Override public int read() { throw new AssertionError("Oversized body must not be read"); }
        }));
        assertThrows(IOException.class, () -> provider.resolve(List.of("a".repeat(128)), List.of()));
    }

    @Test void interruptionDuringStreamingRemovesPartialFile() throws Exception {
        String root = add("Root", "A1");
        var provider = new Modrinth(uri -> {
            if (uri.getHost().equals("api.modrinth.com")) return response(200, versions.get("A1").toString().getBytes(StandardCharsets.UTF_8));
            return new Modrinth.Response(200, -1, new InputStream() {
                @Override public int read() { Thread.currentThread().interrupt(); return 1; }
                @Override public int read(byte[] buffer, int offset, int length) { Thread.currentThread().interrupt(); buffer[offset] = 1; return 1; }
            });
        });
        var artifact = provider.resolve(List.of(root), List.of()).getFirst();
        Path destination = temp.resolve("cancelled.jar");
        try { assertThrows(InterruptedIOException.class, () -> provider.download(artifact, destination)); }
        finally { Thread.interrupted(); }
        assertFalse(Files.exists(destination));
    }

    @Test void forbidsOtherCdnProjectAndEncodedTraversal() throws Exception {
        String root = add("Root", "A1");
        var file = versions.get("A1").getAsJsonArray("files").get(0).getAsJsonObject();
        for (String url : List.of("https://cdn.modrinth.com/data/Other/versions/A1/a.jar",
                "https://cdn.modrinth.com/data/Root/versions/A1/different.jar",
                "https://cdn.modrinth.com/data/Root/versions/A1/%2e%2e.jar",
                "https://cdn.modrinth.com.evil.example/data/Root/versions/A1/a.jar")) {
            file.addProperty("url", url);
            assertThrows(IOException.class, () -> provider().resolve(List.of(root), List.of()));
        }
    }

    @Test void streamingFailureRemovesOnlyNewFile() throws Exception {
        String root = add("Root", "A1");
        var provider = new Modrinth(uri -> {
            if (uri.getHost().equals("api.modrinth.com")) return response(200, versions.get("A1").toString().getBytes(StandardCharsets.UTF_8));
            return new Modrinth.Response(200, -1, new InputStream() {
                int count;
                @Override public int read() throws IOException { if (count++ > 2) throw new IOException("Fixture"); return 1; }
            });
        });
        var artifact = provider.resolve(List.of(root), List.of()).getFirst();
        Path destination = temp.resolve("failed.jar");
        assertThrows(IOException.class, () -> provider.download(artifact, destination));
        assertFalse(Files.exists(destination));
    }
}
