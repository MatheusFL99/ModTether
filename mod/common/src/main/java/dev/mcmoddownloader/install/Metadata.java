package dev.mcmoddownloader.install;

import dev.mcmoddownloader.core.BuildPlatform;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Select metadata rules from the local build, never from a downloaded JAR. */
public final class Metadata {
    interface Reader {
        Contents inspect(Path file) throws IOException;
        boolean matches(String spec, String version) throws IOException;
        Map<String, String> verify(Map<Path, Map<String, String>> downloads, List<Path> retained,
                Map<String, String> platform, String side, Map<Path, Set<String>> identities) throws IOException;
    }

    private static final Reader READER = switch (BuildPlatform.TARGET.loader()) {
        case NEOFORGE -> BuildPlatform.FML_VERSION.equals("4") ? new NeoForge4Metadata() : new NeoForgeMetadata();
        case FABRIC -> new FabricMetadata();
    };

    private Metadata() {}

    record Contents(Map<String, String> mods, Set<String> direct, List<Dependency> dependencies) {}

    record Dependency(String owner, String id, String type, String range, String side, String ordering) {}

    static Contents inspect(Path file) throws IOException { return READER.inspect(file); }

    static boolean matches(String spec, String version) throws IOException { return READER.matches(spec, version); }

    /** Read a single JAR without requiring its dependencies to be installed or enabled. */
    static Map<String, String> directMods(Path file) throws IOException {
        var contents = inspect(file);
        var direct = new HashMap<>(contents.mods());
        direct.keySet().retainAll(contents.direct());
        return Map.copyOf(direct);
    }

    public static final class DependencyConflict extends IOException {
        private final String owner;
        private final String dependency;

        DependencyConflict(Dependency edge, String message) {
            super(message);
            owner = edge.owner;
            dependency = edge.id;
        }

        public String owner() { return owner; }
        public String dependency() { return dependency; }
    }

    public static Map<String, String> verify(Map<Path, Map<String, String>> downloads,
            List<Path> retained, Map<String, String> platform) throws IOException {
        return verify(downloads, retained, platform, "CLIENT");
    }

    public static Map<String, String> verify(Map<Path, Map<String, String>> downloads,
            List<Path> retained, Map<String, String> platform, String side) throws IOException {
        return READER.verify(downloads, retained, platform, side, Map.of());
    }

    static Map<String, String> verify(Map<Path, Map<String, String>> downloads,
            List<Path> retained, Map<String, String> platform, Map<Path, Set<String>> identities) throws IOException {
        return READER.verify(downloads, retained, platform, "CLIENT", identities);
    }
}
