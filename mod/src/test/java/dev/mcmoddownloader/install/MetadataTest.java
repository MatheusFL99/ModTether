package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;
import static dev.mcmoddownloader.core.BuildPlatform.TARGET;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MetadataTest {
    private static final Map<String, String> PLATFORM = Map.of("minecraft", TARGET.minecraft(), "neoforge", TARGET.loaderVersion(), "mcmoddownloader", "0.1.0-dev");
    @TempDir Path temporary;
    int sequence;

    @Test void wildcardLanguageRangeIsSupportedAndAutomaticSelectionIsModern() throws Exception {
        String body = "license='MIT'\n[[mods]]\nmodId='example'\nversion='1'\n";
        for (var header : List.of("", "modLoader='javafml'\n", "modLoader='javafml'\nloaderVersion='*'\n",
                "modLoader='lowcodefml'\nloaderVersion='[3]'\n")) {
            var files = Map.of(jar(header + body), Map.of("example", "1"));
            if (TARGET.minecraft().equals("26.1.2") || header.contains("loaderVersion='*'")) {
                assertEquals("1", Metadata.verify(files, List.of(), PLATFORM).get("example"));
            } else {
                assertThrows(IOException.class, () -> Metadata.verify(files, List.of(), PLATFORM));
            }
        }
        Path wrongVersion = jar("modLoader='javafml'\nloaderVersion='[3]'\n" + body);
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(wrongVersion, Map.of()), List.of(), PLATFORM));
        Path missingLoader = jar("loaderVersion='[0,)'\n" + body);
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(missingLoader, Map.of()), List.of(), PLATFORM));
    }

    @Test void exactIdentityComesFromToml() throws Exception {
        Path root = jar(mod("create", "6.0.10"));
        assertEquals("6.0.10", Metadata.verify(Map.of(root, Map.of("create", "6.0.10")), List.of(), PLATFORM).get("create"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(root, Map.of("other", "6.0.10")), List.of(), PLATFORM));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(root, Map.of("create", "6.0.9")), List.of(), PLATFORM));
    }

    @Test void exactNeoForgeDependencyUsesTheActivePatch() throws Exception {
        Path root = jar(mod("rootmod", "1") + dep("rootmod", "neoforge", "required",
                "[" + TARGET.loaderVersion() + "]", "BOTH", "NONE"));
        assertDoesNotThrow(() -> Metadata.verify(Map.of(root, Map.of()), List.of(), PLATFORM));
        var other = new java.util.HashMap<>(PLATFORM);
        other.put("neoforge", TARGET.loaderVersion().equals("21.1.268") ? "21.1.269" : "21.1.268");
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(root, Map.of()), List.of(), other));
    }

    @Test void requiredDependenciesAndMavenUnionRanges() throws Exception {
        Path root = jar(mod("rootmod", "1.0") + dep("rootmod", "api", "required", "(,1.0],[2.0,)", "BOTH", "NONE"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(root, Map.of()), List.of(), PLATFORM));
        Path api = jar(mod("api", "2.1"));
        assertEquals("2.1", Metadata.verify(Map.of(root, Map.of()), List.of(api), PLATFORM).get("api"));
        Path bad = jar(mod("api", "1.5"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(root, Map.of()), List.of(bad), PLATFORM));
    }

    @Test void clientOptionalJeiChecksActualProviderVersion() throws Exception {
        Path root = jar(mod("rootmod", "1.0") + dep("rootmod", "jei", "optional", "[19.32.0.359,)", "CLIENT", "NONE"));
        assertDoesNotThrow(() -> Metadata.verify(Map.of(root, Map.of()), List.of(), PLATFORM));
        Path bad = jar(mod("jei", "19.27.0.343"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(root, Map.of()), List.of(bad), PLATFORM));
        assertDoesNotThrow(() -> Metadata.verify(Map.of(root, Map.of()), List.of(bad), PLATFORM, "SERVER"));
        Path good = jar(mod("jei", "19.32.0.359"));
        assertDoesNotThrow(() -> Metadata.verify(Map.of(root, Map.of()), List.of(good), PLATFORM));
    }

    @Test void preservedModDependenciesAreRevalidated() throws Exception {
        Path retained = jar(mod("visual", "1.0") + dep("visual", "api", "required", "[1,2)", "CLIENT", "NONE"));
        Path api = jar(mod("api", "2.0"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(api, Map.of()), List.of(retained), PLATFORM));
    }

    @Test void incompatibleVersionsAndSides() throws Exception {
        Path root = jar(mod("rootmod", "1") + dep("rootmod", "badmod", "incompatible", "[1,2)", "CLIENT", "NONE"));
        Path bad = jar(mod("badmod", "1.5"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(root, Map.of()), List.of(bad), PLATFORM));
        assertDoesNotThrow(() -> Metadata.verify(Map.of(root, Map.of()), List.of(bad), PLATFORM, "SERVER"));
        Path good = jar(mod("badmod", "2.0"));
        assertDoesNotThrow(() -> Metadata.verify(Map.of(root, Map.of()), List.of(good), PLATFORM));
    }

    @Test void dependencyCycleTerminatesAndOrderingCycleFails() throws Exception {
        Path a = jar(mod("moda", "1") + dep("moda", "modb", "required", "[1]", "BOTH", "NONE"));
        Path b = jar(mod("modb", "1") + dep("modb", "moda", "required", "[1]", "BOTH", "NONE"));
        assertDoesNotThrow(() -> Metadata.verify(Map.of(a, Map.of(), b, Map.of()), List.of(), PLATFORM));
        Path orderedA = jar(mod("moda", "1") + dep("moda", "modb", "required", "[1]", "BOTH", "AFTER"));
        Path orderedB = jar(mod("modb", "1") + dep("modb", "moda", "required", "[1]", "BOTH", "AFTER"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(orderedA, Map.of(), orderedB, Map.of()), List.of(), PLATFORM));
    }

    @Test void duplicateAndPlatformIdsFail() throws Exception {
        Path a = jar(mod("same", "1"));
        Path b = jar(mod("same", "1"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(a, Map.of()), List.of(b), PLATFORM));
        Path platform = jar(mod("minecraft", TARGET.minecraft()));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(platform, Map.of()), List.of(), PLATFORM));
    }

    @Test void jarVersionSubstitutionAndLoaderCompatibility() throws Exception {
        var manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_VERSION, "2.3");
        var bytes = new ByteArrayOutputStream();
        manifest.write(bytes);
        Path jar = jar(Map.of("META-INF/neoforge.mods.toml", utf8(mod("rootmod", "${file.jarVersion}")), "META-INF/MANIFEST.MF", bytes.toByteArray()));
        assertEquals("2.3", Metadata.verify(Map.of(jar, Map.of("rootmod", "2.3")), List.of(), PLATFORM).get("rootmod"));
        Path bad = jar(mod("rootmod", "${other.version}"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(bad, Map.of()), List.of(), PLATFORM));
        Path wrongLoader = jar(mod("rootmod", "1").replace("javafml", "fabric"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(wrongLoader, Map.of()), List.of(), PLATFORM));
    }

    @Test void nestedModsAndLibrarySatisfyDependencies() throws Exception {
        byte[] inner = zip(Map.of("META-INF/neoforge.mods.toml", utf8(mod("embedded", "2"))));
        Path outer = embedded(mod("rootmod", "1") + dep("rootmod", "embedded", "required", "[2]", "BOTH", "NONE"), "2", inner);
        var result = Metadata.verify(Map.of(outer, Map.of("rootmod", "1", "embedded", "2")), List.of(), PLATFORM);
        assertEquals("2", result.get("embedded"));
        byte[] library = zip(Map.of("META-INF/MANIFEST.MF", utf8("Manifest-Version: 1.0\r\nFMLModType: GAMELIBRARY\r\n\r\n")));
        Path withLibrary = embedded(mod("othermod", "1"), "2", library);
        assertDoesNotThrow(() -> Metadata.verify(Map.of(withLibrary, Map.of()), List.of(), PLATFORM));
    }

    @Test void catalogCannotReplaceDirectModWithNestedCopy() throws Exception {
        byte[] inner = zip(Map.of("META-INF/neoforge.mods.toml", utf8(mod("original", "2"))));
        Path outer = embedded(mod("different", "1"), "2", inner);
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(outer, Map.of()), List.of(), PLATFORM,
                Map.of(outer, java.util.Set.of("original"))));
    }

    @Test void embeddedLibrariesDeduplicateAndSelectOnlyCompatibleCandidate() throws Exception {
        byte[] inner = zip(Map.of("META-INF/neoforge.mods.toml", utf8(mod("embedded", "2"))));
        Path first = embedded(mod("first", "1"), "2", inner);
        Path second = embedded(mod("second", "1"), "2", inner);
        assertDoesNotThrow(() -> Metadata.verify(Map.of(first, Map.of(), second, Map.of()), List.of(), PLATFORM));
        Path different = embedded(mod("othermod", "1"), "3", zip(Map.of("META-INF/neoforge.mods.toml", utf8(mod("embedded", "3")))));
        if (TARGET.minecraft().equals("26.1.2")) {
            assertThrows(IOException.class, () -> Metadata.verify(Map.of(first, Map.of(), different, Map.of()), List.of(), PLATFORM));
            return;
        }
        assertEquals("3", Metadata.verify(Map.of(first, Map.of(), different, Map.of()), List.of(), PLATFORM).get("embedded"));
        // Distinct bytes with the same eligible version remain ambiguous.
        Path competing = embedded(mod("competing", "1"), "3", zip(Map.of("META-INF/neoforge.mods.toml",
                utf8(mod("embedded", "3") + "# different bytes"))));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(different, Map.of(), competing, Map.of()), List.of(), PLATFORM));
    }

    @Test void standardJarInJarPathAndPlainLibraryAreRecognized() throws Exception {
        Assumptions.assumeTrue(!TARGET.minecraft().equals("26.1.2"));
        byte[] library = zip(Map.of("library.txt", utf8("no mod IDs")));
        String path = "META-INF/jars/plain-library.jar";
        Path outer = jar(Map.of("META-INF/neoforge.mods.toml", utf8(mod("rootmod", "1")),
                "META-INF/jarjar/metadata.json", utf8(index(path, "2")), path, library));
        assertEquals("1", Metadata.verify(Map.of(outer, Map.of("rootmod", "1")), List.of(), PLATFORM).get("rootmod"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(outer, Map.of("missing", "1")), List.of(), PLATFORM));
        Path traversal = jar(Map.of("META-INF/neoforge.mods.toml", utf8(mod("rootmod", "1")),
                "META-INF/jarjar/metadata.json", utf8(index("META-INF/jars/../plain.jar", "2"))));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(traversal, Map.of()), List.of(), PLATFORM));
    }

    @Test void legacyDependencyTypeAndWildcardDoNotBypassMissingDependency() throws Exception {
        Assumptions.assumeTrue(!TARGET.minecraft().equals("26.1.2"));
        Path root = jar(mod("rootmod", "1") + dep("rootmod", "api", "REQUIRED", "*", "BOTH", "NONE"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(root, Map.of()), List.of(), PLATFORM));
        Path api = jar(mod("api", "2"));
        assertEquals("2", Metadata.verify(Map.of(root, Map.of(), api, Map.of()), List.of(), PLATFORM).get("api"));
    }

    @Test void directModHasPriorityOverSameEmbeddedIdentityButNotPartialOverlap() throws Exception {
        Assumptions.assumeTrue(!TARGET.minecraft().equals("26.1.2"));
        byte[] inner = zip(Map.of("META-INF/neoforge.mods.toml", utf8(mod("embedded", "2"))));
        Path outer = embedded(mod("rootmod", "1"), "2", inner);
        Path direct = jar(mod("embedded", "3"));
        assertEquals("3", Metadata.verify(Map.of(outer, Map.of()), List.of(direct), PLATFORM).get("embedded"));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(direct, Map.of("embedded", "3")), List.of(outer), PLATFORM));

        // The downloaded outer archive cannot claim the retained mod as its own required version.
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(outer, Map.of("embedded", "3")), List.of(direct), PLATFORM));
        Path partial = jar(mod("embedded", "3") + "[[mods]]\nmodId='other'\nversion='1'\n");
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(outer, Map.of()), List.of(partial), PLATFORM));
    }

    @Test void badNestedPathsAndMalformedMetadataFailWithIOException() throws Exception {
        Path traversal = jar(Map.of("META-INF/neoforge.mods.toml", utf8(mod("rootmod", "1")),
                "META-INF/jarjar/metadata.json", utf8(index("META-INF/jarjar/../../outside.jar", "2"))));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(traversal, Map.of()), List.of(), PLATFORM));
        Path invalidJson = jar(Map.of("META-INF/neoforge.mods.toml", utf8(mod("rootmod", "1")),
                "META-INF/jarjar/metadata.json", utf8("{\"jars\":[{}]}")));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(invalidJson, Map.of()), List.of(), PLATFORM));
        Path malformed = jar("[[mods]]\nmodId = [");
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(malformed, Map.of()), List.of(), PLATFORM));
        Path absent = jar(Map.of("nothing.txt", utf8("nothing")));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(absent, Map.of()), List.of(), PLATFORM));
    }

    @Test void oversizedMetadataFailsBeforeParsing() throws Exception {
        Path huge = jar("#" + "x".repeat(1024 * 1024));
        assertThrows(IOException.class, () -> Metadata.verify(Map.of(huge, Map.of()), List.of(), PLATFORM));
    }

    @Test void realCreateReferenceIncludesPonderAndFlywheel() throws Exception {
        Path create = Path.of("../build/f0/create-1.21.1-6.0.10.jar");
        Assumptions.assumeTrue(Files.isRegularFile(create), "Optional local F0 fixture");
        var referencePlatform = Map.of("minecraft", "1.21.1", "neoforge", "21.1.269", "mcmoddownloader", "0.1.0-dev");
        var result = Metadata.verify(Map.of(create, Map.of("create", "6.0.10")), List.of(), referencePlatform);
        assertEquals("1.0.6", result.get("flywheel"));
        assertEquals("1.0.82+mc1.21.1", result.get("ponder"));
        assertEquals(6, result.size());
    }

    private Path embedded(String outerToml, String version, byte[] inner) throws IOException {
        return jar(Map.of("META-INF/neoforge.mods.toml", utf8(outerToml), "META-INF/jarjar/metadata.json", utf8(index("META-INF/jarjar/inner.jar", version)), "META-INF/jarjar/inner.jar", inner));
    }

    private static String index(String path, String version) {
        return "{\"jars\":[{\"identifier\":{\"group\":\"example\",\"artifact\":\"library\"},\"version\":{\"range\":\"[" + version + ",)\",\"artifactVersion\":\"" + version + "\"},\"path\":\"" + path + "\"}]}";
    }

    private static String mod(String id, String version) {
        return "modLoader='javafml'\nloaderVersion='[0,)'\nlicense='MIT'\n[[mods]]\nmodId='" + id + "'\nversion='" + version + "'\n";
    }

    private static String dep(String owner, String id, String type, String range, String side, String ordering) {
        return "[[dependencies." + owner + "]]\nmodId='" + id + "'\ntype='" + type + "'\nversionRange='" + range + "'\nside='" + side + "'\nordering='" + ordering + "'\n";
    }

    private Path jar(String toml) throws IOException { return jar(Map.of("META-INF/neoforge.mods.toml", utf8(toml))); }
    private Path jar(Map<String, byte[]> entries) throws IOException {
        Path path = temporary.resolve("fixture-" + sequence++ + ".jar");
        Files.write(path, zip(entries));
        return path;
    }

    private static byte[] zip(Map<String, byte[]> entries) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var entry : new LinkedHashMap<>(entries).entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static byte[] utf8(String text) { return text.getBytes(StandardCharsets.UTF_8); }
}
