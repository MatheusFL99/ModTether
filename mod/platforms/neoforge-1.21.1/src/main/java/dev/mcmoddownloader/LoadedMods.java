package dev.mcmoddownloader;

import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.ModInventory;
import dev.mcmoddownloader.install.NeoForgeBaseline;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Locale;
import net.neoforged.fml.ModList;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

public final class LoadedMods {
    public static final String MOD_ID = "mcmoddownloader";
    private static final PlatformAdapter ADAPTER = switch (BuildPlatform.TARGET.loader()) {
        case NEOFORGE -> new NeoForgeAdapter();
        default -> throw new IllegalStateException("Expected NeoForge build");
    };

    private static volatile NeoForgeBaseline baseline;

    private LoadedMods() {}

    public static NeoForgeBaseline baseline() { return baseline; }

    /** Read only the active loader graph, never the metadata of a downloaded file. */
    public static void captureBaseline() throws IOException {
        if (!BuildPlatform.FML_VERSION.equals("4")) return;
        var edges = new ArrayList<NeoForgeBaseline.Edge>();
        for (var mod : ModList.get().getMods()) for (var dep : mod.getDependencies()) {
            edges.add(new NeoForgeBaseline.Edge(mod.getModId(), dep.getModId(), dep.getType().name().toLowerCase(Locale.ROOT),
                    dep.getVersionRange().toString(), dep.getSide().name(), dep.getOrdering().name()));
        }
        baseline = NeoForgeBaseline.capture(gameDirectory(), snapshot(), edges);
    }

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
