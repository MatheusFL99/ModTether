package dev.mcmoddownloader;

import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.ModInventory;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

public final class LoadedMods {
    public static final String MOD_ID = "mcmoddownloader";
    private static final PlatformAdapter ADAPTER = switch (BuildPlatform.TARGET.loader()) {
        case NEOFORGE -> new NeoForgeAdapter();
        default -> throw new IllegalStateException("Expected NeoForge build");
    };

    private LoadedMods() {}

    public static ModInventory snapshot() {
        var inventory = ADAPTER.snapshot();
        if (!BuildPlatform.TARGET.matches(inventory)) throw new IllegalStateException("Runtime does not match build platform");
        return inventory;
    }

    public static Path gameDirectory() { return ADAPTER.gameDirectory(); }
    public static Path configDirectory() { return ADAPTER.configDirectory(); }
    public static Map<String, String> names() { return ADAPTER.names(); }
    public static Map<String, Path> files() { return ADAPTER.files(); }
    public static Set<String> directIds() { return ADAPTER.directIds(); }
}
