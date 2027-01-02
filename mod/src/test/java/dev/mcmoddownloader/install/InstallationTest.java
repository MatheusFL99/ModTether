package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import dev.mcmoddownloader.core.Difference;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.core.ModInventory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InstallationTest {
    @TempDir Path game;
    private Path old;
    private Path visual;
    private String hash;
    private Modrinth provider;
    private int downloads;

    @BeforeEach void setup() throws Exception {
        var mods = Files.createDirectory(game.resolve("mods"));
        old = Files.write(mods.resolve("original.jar"), jar("create", "6.0.11"));
        visual = Files.write(mods.resolve("visual.jar"), jar("visual", "1"));
        byte[] body = jar("create", "6.0.10");
        hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(body));
        String json = """
                {"project_id":"Create","id":"Release","game_versions":["1.21.1"],"loaders":["neoforge"],
                 "environment":"client_and_server","status":"listed","dependencies":[],
                 "files":[{"filename":"server.jar","size":%d,"hashes":{"sha512":"%s"},
                 "url":"https://cdn.modrinth.com/data/Create/versions/Release/server.jar"}]}
                """.formatted(body.length, hash).replace("1.21.1", TARGET.minecraft());
        provider = new Modrinth(uri -> {
            if (uri.getHost().equals("cdn.modrinth.com")) {
                downloads++;
                return new Modrinth.Response(200, body.length, new ByteArrayInputStream(body));
            }
            if (uri.getPath().endsWith(hash)) {
                byte[] data = json.getBytes(StandardCharsets.UTF_8);
                return new Modrinth.Response(200, data.length, new ByteArrayInputStream(data));
            }
            return new Modrinth.Response(404, 0, new ByteArrayInputStream(new byte[0]));
        });
    }

    private Installation review(String version) throws IOException {
        var manifest = new Manifest(TARGET.minecraft(), TARGET.loaderVersion(), List.of(new Manifest.Requirement("create", "Create", version)));
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "create", "6.0.11", "visual", "1"));
        return Installation.review(game, provider, manifest, Map.of("create", hash), local,
                Map.of("create", old, "visual", visual), Set.of("create", "visual"));
    }

    @Test void downgradeRequiresApprovalAndPreservesPersonalFiles() throws Exception {
        var before = Swap.snapshot(game);
        var plan = review("6.0.10");
        assertEquals(0, downloads);
        assertEquals("NONE", Swap.status(game));
        assertEquals(1, plan.changes().size());
        var change = plan.changes().getFirst();
        assertEquals(old, change.previous());
        assertEquals(Difference.Kind.DOWNGRADE, change.differences().getFirst().kind());
        var stage = plan.prepare("localhost");
        assertEquals(1, downloads);
        assertEquals(hash, Swap.sha512(stage.resolve("server.jar")));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
        Files.writeString(visual, "edited");
        assertThrows(IOException.class, () -> plan.schedule(stage));
        assertEquals("edited", Files.readString(visual));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void validProviderHashCannotOverrideTheRequiredInternalVersion() throws Exception {
        var before = Swap.snapshot(game);
        var plan = review("6.0.9");
        assertThrows(IOException.class, () -> plan.prepare("localhost"));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void additiveServerSyncWithLoadedWrapperPreservesAllFiles() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue("4".equals(dev.mcmoddownloader.core.BuildPlatform.FML_VERSION));
        Files.delete(old);
        var wrapper = Files.writeString(game.resolve("mods/library wrapper.jar"), "fixture for a loaded opaque wrapper");
        var inventory = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(),
                "visual", "1", "wrappedlib", "2"));
        var owners = Map.of("visual", visual);
        var direct = Set.of("visual");
        var manifest = new Manifest(TARGET.minecraft(), TARGET.loaderVersion(),
                List.of(new Manifest.Requirement("create", "Create", "6.0.10")));
        var baseline = NeoForgeBaseline.capture(game, inventory, List.of());
        assertThrows(IOException.class, () -> Installation.review(game, provider, manifest, Map.of("create", hash),
                inventory, owners, direct));
        var before = Swap.snapshot(game);
        var plan = Installation.review(game, provider, manifest, Map.of("create", hash), inventory, owners, direct, baseline);
        assertEquals(1, plan.changes().size());
        assertNull(plan.changes().getFirst().previous());
        var stage = plan.prepare("localhost");
        assertEquals(hash, Swap.sha512(stage.resolve("server.jar")));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
        Files.writeString(wrapper, "changed after review");
        assertThrows(IOException.class, () -> plan.schedule(stage));
    }

    @Test void refusesNewUnloadedJarAndChangedInventory() throws Exception {
        var plan = review("6.0.10");
        Files.writeString(game.resolve("mods/extra.jar"), "unknown");
        assertThrows(IOException.class, () -> review("6.0.10"));
        assertThrows(IOException.class, () -> plan.prepare("localhost"));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void pinStopsBothReviewPathsAndPreviouslyApprovedPlansBeforeTransfer() throws Exception {
        var prior = review("6.0.10");
        var catalog = catalogProvider(jar("create", "6.0.10"), "Create", null);
        var target = catalog.identify(hash).artifact();
        var local = LocalMods.scan(game, new ModInventory(Map.of("create", "6.0.11", "visual", "1")),
                Map.of("create", old, "visual", visual), Set.of("create", "visual"));
        var pinned = local.setPinned(local.entries().getFirst(), true);
        assertThrows(LocalMods.Pinned.class, () -> review("6.0.10"));
        assertThrows(LocalMods.Pinned.class, () -> reviewCatalog(catalog, target, "create"));
        assertThrows(LocalMods.Pinned.class, () -> prior.prepare("localhost"));
        assertEquals(0, downloads);
        local.setPinned(pinned, false);
        assertEquals(old, reviewCatalog(catalog, target, "create").changes().getFirst().previous());
    }

    @Test void disabledModCannotBeBypassedWithAnotherDownloadOrServerVersion() throws Exception {
        String oldHash = Swap.sha512(old);
        var bucket = Files.createDirectories(game.resolve(".mcmoddownloader/disabled").resolve(oldHash));
        Files.move(old, bucket.resolve(old.getFileName()));
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "visual", "1"));
        var owners = Map.of("visual", visual);
        var manifest = new Manifest(TARGET.minecraft(), TARGET.loaderVersion(), List.of(new Manifest.Requirement("create", "Create", "6.0.10")));
        assertThrows(LocalMods.Disabled.class, () -> Installation.review(game, provider, manifest, Map.of("create", hash),
                local, owners, Set.of("visual")));
        var catalog = catalogProvider(jar("create", "6.0.10"), "Create", null);
        var plan = Installation.reviewCatalog(game, catalog, catalog.identify(hash).artifact(), null,
                local, owners, Set.of("visual"));
        assertThrows(LocalMods.Disabled.class, () -> plan.prepare(null));
        assertEquals(Map.of("original.jar", oldHash), Swap.disabled(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void catalogInstallReviewsDependenciesWithoutDownloadingAndNeedsNoServer() throws Exception {
        Files.delete(old);
        var catalog = catalogProvider(jar("create", "6.0.10"), "Create", jar("support", "1"));
        var selected = catalog.identify(hash).artifact();
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "visual", "1"));
        var before = Swap.snapshot(game);
        var plan = Installation.reviewCatalog(game, catalog, selected, null, local,
                Map.of("visual", visual), Set.of("visual"));
        assertEquals(2, plan.changes().size());
        assertEquals(0, downloads);
        assertTrue(plan.changes().stream().allMatch(change -> change.previous() == null && change.differences().isEmpty()));
        assertEquals("NONE", Swap.status(game));
        var progress = new ArrayList<Modrinth.Artifact>();
        var stage = plan.prepare(null, progress::add);
        assertEquals(2, downloads);
        assertEquals(plan.changes().stream().map(Installation.Change::artifact).toList(), progress);
        assertEquals(before, Swap.snapshot(game));
        var receipt = com.google.gson.JsonParser.parseString(Files.readString(stage.getParent().resolve("catalog.json"))).getAsJsonObject();
        assertEquals("catalog", receipt.get("origin").getAsString());
        assertEquals(System.getProperty("matrix.minecraft"), receipt.get("minecraft").getAsString());
        assertEquals(System.getProperty("matrix.loader"), receipt.get("loader").getAsString());
        assertEquals(System.getProperty("matrix.loaderVersion"), receipt.get("loaderVersion").getAsString());
        assertEquals("modrinth", receipt.get("provider").getAsString());
        assertEquals("selected", receipt.getAsJsonArray("files").get(0).getAsJsonObject().get("role").getAsString());
        assertEquals("dependency", receipt.getAsJsonArray("files").get(1).getAsJsonObject().get("role").getAsString());
        assertFalse(receipt.has("address"));
        assertFalse(Files.exists(stage.getParent().resolve("return.json")));
        assertNull(Installation.returnOffer(game, local));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void missingChannelRecoveryAddsTheSelectedIdWithoutAssumingItsVersion() throws Exception {
        Files.delete(old);
        var catalog = catalogProvider(jar("create", "6.0.10"), "Create", jar("support", "1"));
        var selected = catalog.identify(hash).artifact();
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "visual", "1"));
        var before = Swap.snapshot(game);
        var plan = Installation.reviewMissing(game, catalog, selected, "create", local,
                Map.of("visual", visual), Set.of("visual"), null);
        assertEquals(0, downloads);
        assertEquals(2, plan.changes().size());
        assertTrue(plan.changes().stream().allMatch(change -> change.previous() == null && change.differences().isEmpty()));
        var stage = plan.prepare(null);
        assertEquals("6.0.10", Metadata.inspect(stage.resolve("server.jar")).mods().get("create"));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void missingChannelIdMustComeFromTheSelectedRootRatherThanItsDependency() throws Exception {
        Files.delete(old);
        var catalog = catalogProvider(jar("unrelated", "1"), "Create", jar("create", "6.0.10"));
        var selected = catalog.identify(hash).artifact();
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "visual", "1"));
        var before = Swap.snapshot(game);
        var plan = Installation.reviewMissing(game, catalog, selected, "create", local,
                Map.of("visual", visual), Set.of("visual"), null);
        assertThrows(IOException.class, () -> plan.prepare(null));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void missingChannelRecoveryRejectsLoadedOrInvalidIdsBeforeDownload() throws Exception {
        var catalog = catalogProvider(jar("create", "6.0.10"), "Create", null);
        var selected = catalog.identify(hash).artifact();
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "create", "6.0.11", "visual", "1"));
        for (String id : new String[] {"create", "../create", "", null}) {
            assertThrows(IOException.class, () -> Installation.reviewMissing(game, catalog, selected, id, local,
                    Map.of("create", old, "visual", visual), Set.of("create", "visual"), null));
        }
        assertEquals(0, downloads);
        assertEquals("NONE", Swap.status(game));
    }

    @Test void catalogOnlyUsesLoadedWrappersForUnchangedAdditiveQueues() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue("4".equals(dev.mcmoddownloader.core.BuildPlatform.FML_VERSION));
        Files.delete(old);
        var wrapper = Files.writeString(game.resolve("mods/library wrapper.jar"), "loaded opaque archive");
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(),
                "visual", "1", "wrapped", "2"));
        var baseline = NeoForgeBaseline.capture(game, local, List.of());
        var catalog = catalogProvider(jar("tracks", "1.0.6b7"), "Tracks", null);
        var selected = catalog.identify(hash).artifact();
        var owners = Map.of("visual", visual);
        var queue = List.of(new Installation.Selection(selected, null));
        var before = Swap.snapshot(game);
        assertThrows(IOException.class, () -> Installation.reviewCatalog(game, catalog, queue, local, owners, owners.keySet()));
        assertThrows(IOException.class, () -> Installation.reviewCatalog(game, catalog,
                List.of(new Installation.Selection(selected, "visual")), local, owners, owners.keySet(), baseline));
        var plan = Installation.reviewCatalog(game, catalog, queue, local, owners, owners.keySet(), baseline);
        assertEquals(hash, Swap.sha512(plan.prepare(null).resolve("server.jar")));
        assertEquals(before, Swap.snapshot(game));
        Files.writeString(wrapper, "changed after startup");
        assertThrows(IOException.class, () -> Installation.reviewCatalog(game, catalog, queue, local, owners, owners.keySet(), baseline));
    }

    @Test void missingChannelRecoveryPreservesLoadedWrappersAndRechecksTheirHashes() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue("4".equals(dev.mcmoddownloader.core.BuildPlatform.FML_VERSION));
        Files.delete(old);
        var wrapper = Files.writeString(game.resolve("mods/library wrapper.jar"), "loaded opaque archive");
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "visual", "1", "wrapped", "2"));
        var baseline = NeoForgeBaseline.capture(game, local, List.of());
        var catalog = catalogProvider(jar("create", "6.0.10"), "Create", null);
        var selected = catalog.identify(hash).artifact();
        var before = Swap.snapshot(game);
        assertThrows(IOException.class, () -> Installation.reviewMissing(game, catalog, selected, "create", local,
                Map.of("visual", visual), Set.of("visual"), null));
        var plan = Installation.reviewMissing(game, catalog, selected, "create", local,
                Map.of("visual", visual), Set.of("visual"), baseline);
        var stage = plan.prepare(null);
        assertEquals(hash, Swap.sha512(stage.resolve("server.jar")));
        assertEquals(before, Swap.snapshot(game));
        Files.writeString(wrapper, "changed since review");
        assertThrows(IOException.class, () -> plan.schedule(stage));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void loadedWrapperRecoveryAlsoRequiresTheSelectedRootToSupplyTheMissingId() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue("4".equals(dev.mcmoddownloader.core.BuildPlatform.FML_VERSION));
        Files.delete(old);
        Files.writeString(game.resolve("mods/library wrapper.jar"), "loaded opaque archive");
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "visual", "1", "wrapped", "2"));
        var baseline = NeoForgeBaseline.capture(game, local, List.of());
        var catalog = catalogProvider(jar("unrelated", "1"), "Create", jar("create", "6.0.10"));
        var selected = catalog.identify(hash).artifact();
        var before = Swap.snapshot(game);
        var plan = Installation.reviewMissing(game, catalog, selected, "create", local,
                Map.of("visual", visual), Set.of("visual"), baseline);
        assertThrows(IOException.class, () -> plan.prepare(null));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void catalogReplacementConfirmsProjectAndPreservesActiveFilesUntilScheduled() throws Exception {
        var catalog = catalogProvider(jar("create", "6.0.10"), "Create", null);
        var before = Swap.snapshot(game);
        var plan = reviewCatalog(catalog, catalog.identify(hash).artifact(), "create");
        assertEquals(old, plan.changes().getFirst().previous());
        assertEquals(0, downloads);
        var stage = plan.prepare(null);
        assertEquals(hash, Swap.sha512(stage.resolve("server.jar")));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void catalogReplacementRefusesUnidentifiedProjectAndInstaller() throws Exception {
        var catalog = catalogProvider(jar("create", "6.0.10"), "Other", null);
        var selected = catalog.identify(hash).artifact();
        assertThrows(IOException.class, () -> reviewCatalog(catalog, selected, "create"));
        assertThrows(IOException.class, () -> reviewCatalog(provider, selected, "create"));
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "create", "6.0.11", "visual", "1", "mcmoddownloader", "1"));
        assertThrows(IOException.class, () -> Installation.reviewCatalog(game, catalog, selected, "create", local,
                Map.of("create", old, "mcmoddownloader", old, "visual", visual), Set.of("create", "visual", "mcmoddownloader")));
        assertThrows(IOException.class, () -> Installation.reviewCatalog(game, catalog, selected, "create", local,
                Map.of("create", old, "visual", visual), Set.of("visual")));
        assertEquals(0, downloads);
    }

    @Test void catalogRejectsAnAlreadyLoadedFileEvenIfRenamed() throws Exception {
        var catalog = catalogProvider(Files.readAllBytes(old), "Create", null);
        var installed = catalog.identify(hash).artifact();
        assertThrows(Installation.AlreadyInstalled.class, () -> reviewCatalog(catalog, installed, null));
        assertThrows(Installation.AlreadyInstalled.class, () -> reviewCatalog(catalog, installed, "create"));
        assertEquals(0, downloads);
        assertEquals("NONE", Swap.status(game));
    }

    @Test void catalogRevalidatesEverySelectedArtifactField() throws Exception {
        var catalog = catalogProvider(jar("create", "6.0.10"), "Create", null);
        var selected = catalog.identify(hash).artifact();
        var changed = new Modrinth.Artifact(selected.project(), selected.version(), selected.filename(),
                selected.size() + 1, selected.sha512(), selected.url());
        assertThrows(IOException.class, () -> reviewCatalog(catalog, changed, "create"));
        assertEquals(0, downloads);
        assertEquals("NONE", Swap.status(game));
    }

    @Test void catalogReplacementCannotDropAnyDirectIdFromTheOriginalJar() throws Exception {
        var catalog = catalogProvider(jar("unrelated", "1"), "Create", null);
        var plan = reviewCatalog(catalog, catalog.identify(hash).artifact(), "create");
        var before = Swap.snapshot(game);
        assertThrows(IOException.class, () -> plan.prepare(null));
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));

        var bundled = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(),
                "create", "6.0.11", "companion", "1", "visual", "1"));
        catalog = catalogProvider(jar("create", "6.0.10"), "Create", null);
        var bundledPlan = Installation.reviewCatalog(game, catalog, catalog.identify(hash).artifact(), "create", bundled,
                Map.of("create", old, "companion", old, "visual", visual), Set.of("create", "companion", "visual"));
        assertThrows(IOException.class, () -> bundledPlan.prepare(null));
        assertEquals(before, Swap.snapshot(game));
    }

    @Test void catalogRefusesChangedInventoryAndUnreviewedFiles() throws Exception {
        var catalog = catalogProvider(jar("create", "6.0.10"), "Create", null);
        var selected = catalog.identify(hash).artifact();
        var plan = reviewCatalog(catalog, selected, "create");
        Files.writeString(visual, "changed");
        assertThrows(IOException.class, () -> plan.prepare(null));
        Files.write(game.resolve("mods/extra.jar"), jar("extra", "1"));
        assertThrows(IOException.class, () -> reviewCatalog(catalog, selected, "create"));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void canceledCatalogPreparationCanBeRetriedWithoutChangingActiveFiles() throws Exception {
        var catalog = catalogProvider(jar("create", "6.0.10"), "Create", null);
        var plan = reviewCatalog(catalog, catalog.identify(hash).artifact(), "create");
        var before = Swap.snapshot(game);
        try {
            assertThrows(java.io.InterruptedIOException.class,
                    () -> plan.prepare(null, ignored -> Thread.currentThread().interrupt()));
        } finally {
            Thread.interrupted();
        }
        assertEquals(0, downloads);
        assertEquals(before, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
        var stage = plan.prepare(null);
        assertEquals(hash, Swap.sha512(stage.resolve("server.jar")));
        assertEquals(1, downloads);
        assertEquals(before, Swap.snapshot(game));
    }

    private Installation reviewCatalog(Modrinth catalog, Modrinth.Artifact selected, String replaceId) throws IOException {
        var local = new ModInventory(Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "create", "6.0.11", "visual", "1"));
        return Installation.reviewCatalog(game, catalog, selected, replaceId, local,
                Map.of("create", old, "visual", visual), Set.of("create", "visual"));
    }

    private Modrinth catalogProvider(byte[] selectedBody, String installedProject, byte[] dependency) throws Exception {
        hash = digest(selectedBody);
        byte[] installedBody = Files.exists(old) ? Files.readAllBytes(old) : null;
        String selectedJson = versionJson("Create", "Release", "server.jar", selectedBody, dependency == null ? "[]"
                : "[{\"dependency_type\":\"required\",\"project_id\":\"Support\",\"version_id\":\"SupportV1\"}]");
        String installedHash = installedBody == null ? null : digest(installedBody);
        return new Modrinth(uri -> {
            if (uri.getHost().equals("cdn.modrinth.com")) {
                downloads++;
                byte[] body = uri.getPath().endsWith("support.jar") ? dependency : selectedBody;
                return new Modrinth.Response(200, body.length, new ByteArrayInputStream(body));
            }
            String json = null;
            if (uri.getPath().endsWith(hash)) json = selectedJson;
            else if (installedHash != null && uri.getPath().endsWith(installedHash) && installedProject != null) {
                json = versionJson(installedProject, "Old", "original.jar", installedBody, "[]");
            } else if (dependency != null && uri.getPath().endsWith("/version/SupportV1")) {
                json = versionJson("Support", "SupportV1", "support.jar", dependency, "[]");
            }
            byte[] bytes = json == null ? new byte[0] : json.getBytes(StandardCharsets.UTF_8);
            return new Modrinth.Response(json == null ? 404 : 200, bytes.length, new ByteArrayInputStream(bytes));
        });
    }

    private static String versionJson(String project, String version, String filename, byte[] body, String dependencies) throws IOException {
        return """
                {"project_id":"%s","id":"%s","version_number":"1","version_type":"release","date_published":"2026-01-01T00:00:00Z",
                 "game_versions":["1.21.1"],"loaders":["neoforge"],"environment":"client_and_server","status":"listed","dependencies":%s,
                 "files":[{"filename":"%s","primary":true,"size":%d,"hashes":{"sha512":"%s"},
                 "url":"https://cdn.modrinth.com/data/%s/versions/%s/%s"}]}
                """.formatted(project, version, dependencies, filename, body.length, digest(body), project, version, filename).replace("1.21.1", TARGET.minecraft());
    }

    @org.junit.jupiter.api.Nested
    class MultipleSources {
        private byte[] content;
        private String lookup;
        private String metadata;
        private boolean allowed = true;
        private final List<String> hosts = new ArrayList<>();
        private CurseForge.File file;
        private CurseForge curse;
        private Modrinth catalog;
        private DownloadQueue.Choice choice;

        @BeforeEach void catalogs() throws Exception {
            Files.delete(old);
            content = jar("create", "6.0.10");
            lookup = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(content));
            var support = jar("support", "1");
            metadata = versionJson("Create", "Release", "server.jar", content,
                    "[{\"dependency_type\":\"required\",\"project_id\":\"Support\",\"version_id\":\"SupportV1\"}]")
                    .replace("\"sha512\"", "\"sha1\":\"" + lookup + "\",\"sha512\"");
            file = new CurseForge.File("123", "6000123", "server.jar", "release",
                    java.time.Instant.EPOCH, content.length, lookup,
                    java.net.URI.create("https://mediafilez.forgecdn.net/files/6000/123/server.jar"), "sample");
            curse = new CurseForge(uri -> {
                assertEquals("api.curseforge.com", uri.getHost());
                String data = switch (uri.getPath()) {
                    case "/v1/mods/123" -> """
                            {"id":123,"gameId":432,"classId":6,"slug":"sample","isAvailable":true,"allowModDistribution":%s}
                            """.formatted(allowed);
                    case "/v1/mods/123/files/6000123" -> """
                            {"id":6000123,"modId":123,"gameId":432,"fileName":"server.jar","fileStatus":4,"isAvailable":true,
                             "gameVersions":["NeoForge","1.21.1"],"fileDate":"1970-01-01T00:00:00Z","releaseType":1,
                             "hashes":[{"algo":1,"value":"%s"}],"fileLength":%d,"downloadUrl":"%s"}
                            """.formatted(lookup, file.size(), file.url()).replace("1.21.1", TARGET.minecraft());
                    default -> throw new AssertionError(uri);
                };
                return response(("{\"data\":" + data + "}").getBytes(StandardCharsets.UTF_8));
            });
            catalog = new Modrinth(uri -> {
                if (!uri.getHost().equals("api.modrinth.com")) {
                    hosts.add(uri.getHost());
                    if (uri.equals(file.url())) return response(content);
                    assertEquals("https://cdn.modrinth.com/data/Support/versions/SupportV1/support.jar", uri.toString());
                    return response(support);
                }
                if (uri.getPath().endsWith("/version/SupportV1")) {
                    return response(versionJson("Support", "SupportV1", "support.jar", support, "[]").getBytes(StandardCharsets.UTF_8));
                }
                if (uri.getPath().endsWith(lookup)) assertEquals("algorithm=sha1&multiple=true", uri.getQuery());
                else if (!uri.getPath().endsWith(digest(content))) return new Modrinth.Response(404, 0, java.io.InputStream.nullInputStream());
                return response(metadata.getBytes(StandardCharsets.UTF_8));
            });
            choice = new DownloadQueue.Choice(catalog.match(file), null, file);
            assertNotNull(choice.release());
        }

        private Modrinth.Response response(byte[] bytes) {
            return new Modrinth.Response(200, bytes.length, new ByteArrayInputStream(bytes));
        }

        private Installation plan(DownloadQueue.Choice... choices) throws IOException {
            return Installation.reviewCatalog(game, catalog, curse,
                    java.util.Arrays.stream(choices).map(DownloadQueue.Choice::selection).toList(),
                    new ModInventory(Map.of("visual", "1")), Map.of("visual", visual), Set.of("visual"));
        }

        @Test void sameProjectAcrossProvidersNeedsOnlyOneSlotAndKeepsItsSource() throws Exception {
            var other = new DownloadQueue.Choice(choice.release(), null);
            var queue = new DownloadQueue();
            queue.put(other);
            assertEquals(other, queue.previous(choice));
            queue.put(choice);
            assertEquals(List.of(choice), queue.choices());
            assertThrows(IOException.class, () -> plan(other, choice));
            assertTrue(hosts.isEmpty());
            var before = Swap.snapshot(game);
            var reviewed = plan(choice);
            assertEquals(file, reviewed.changes().getFirst().source());
            assertTrue(hosts.isEmpty());
            var stage = reviewed.prepare(null);
            assertEquals(List.of("mediafilez.forgecdn.net", "cdn.modrinth.com"), hosts);
            assertEquals(before, Swap.snapshot(game));
            assertEquals(digest(content), Swap.sha512(stage.resolve("server.jar")));
            var receipt = com.google.gson.JsonParser.parseString(Files.readString(stage.getParent().resolve("catalog.json"))).getAsJsonObject();
            assertEquals("mixed", receipt.get("provider").getAsString());
            var files = receipt.getAsJsonArray("files");
            assertEquals("curseforge", files.get(0).getAsJsonObject().get("provider").getAsString());
            assertEquals("123", files.get(0).getAsJsonObject().get("project").getAsString());
            assertEquals("Create", files.get(0).getAsJsonObject().get("modrinthProject").getAsString());
            assertEquals("modrinth", files.get(1).getAsJsonObject().get("provider").getAsString());
            assertFalse(receipt.toString().contains("https://"));
        }

        @Test void revokedDistributionNeverFallsBackToAnotherCdn() throws Exception {
            var reviewed = plan(choice);
            allowed = false;
            assertThrows(CurseForge.Restricted.class, () -> plan(choice));
            var error = assertThrows(Installation.TransferFailure.class, () -> reviewed.prepare(null));
            assertInstanceOf(CurseForge.Restricted.class, error.getCause());
            assertThrows(Installation.TransferFailure.class, () -> error.retry(ignored -> {}));
            assertTrue(hosts.isEmpty());
            assertEquals("NONE", Swap.status(game));
        }

        @Test void rejectsChangedAndAmbiguousIdentitiesBeforeDownloading() throws Exception {
            var original = metadata;
            metadata = "[" + original + "," + original + "]";
            assertNull(catalog.match(file));
            metadata = original.replace(lookup, "0".repeat(40));
            assertNull(catalog.match(file));
            metadata = original.replace("server.jar", "similar.jar");
            assertNull(catalog.match(file));
            metadata = original.replace("neoforge", "forge");
            assertNull(catalog.match(file));
            metadata = original.replace(digest(content), "0".repeat(128));
            assertThrows(Installation.SourceUnavailable.class, () -> plan(choice));
            assertTrue(hosts.isEmpty());
        }

        @Test void corruptDownloadNeverReachesActiveDirectory() throws Exception {
            var before = Swap.snapshot(game);
            var reviewed = plan(choice);
            content[0] ^= 1;
            var error = assertThrows(Installation.TransferFailure.class, () -> reviewed.prepare(null));
            assertTrue(error.getCause().getMessage().contains("SHA-512"));
            assertEquals(List.of("mediafilez.forgecdn.net"), hosts);
            assertEquals(before, Swap.snapshot(game));
            assertEquals("NONE", Swap.status(game));
        }

        @Test void sameBytesUnderAnotherLocalNameBlockBothProviders() throws Exception {
            Files.write(visual, content);
            assertThrows(Installation.AlreadyInstalled.class, () -> plan(choice));
            assertThrows(Installation.AlreadyInstalled.class, () -> plan(new DownloadQueue.Choice(choice.release(), null)));
            assertTrue(hosts.isEmpty());
        }
    }

    private static String digest(byte[] bytes) throws IOException {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException ex) { throw new IOException(ex); }
    }

    private static byte[] jar(String id, String version) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("META-INF/neoforge.mods.toml"));
            zip.write("""
                    modLoader="javafml"
                    loaderVersion="[4,)"
                    license="MIT"
                    [[mods]]
                    modId="%s"
                    version="%s"
                    """.formatted(id, version).getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }
}
