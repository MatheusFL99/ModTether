package dev.mcmoddownloader;

import dev.mcmoddownloader.core.ModInventory;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/** Loader boundary for the running instance. Child IDs map to the outermost physical JAR. */
interface PlatformAdapter {
    ModInventory snapshot();
    Map<String, Path> files();
    Set<String> directIds();
    Map<String, String> names();
    Path gameDirectory();
    Path modsDirectory();
    Path configDirectory();
}
