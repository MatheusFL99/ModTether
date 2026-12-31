package dev.mcmoddownloader;

import dev.mcmoddownloader.core.ModInventory;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;

final class NeoForgeAdapter implements PlatformAdapter {
    @Override public Path gameDirectory() { return FMLPaths.GAMEDIR.get(); }
    @Override public Path modsDirectory() { return FMLPaths.MODSDIR.get().toAbsolutePath().normalize(); }
    @Override public Path configDirectory() { return FMLPaths.CONFIGDIR.get(); }

    @Override public Map<String, String> names() {
        return ModList.get().getMods().stream()
                .collect(Collectors.toUnmodifiableMap(mod -> mod.getModId(), mod -> mod.getDisplayName()));
    }

    @Override public ModInventory snapshot() {
        return new ModInventory(ModList.get().getMods().stream()
                .collect(Collectors.toMap(mod -> mod.getModId(), mod -> mod.getVersion().toString())));
    }

    /** Associate each loaded ID (including Jar-in-Jar children) with its physical owner. */
    @Override public Map<String, Path> files() {
        Path mods = modsDirectory();
        var result = new HashMap<String, Path>();
        for (var mod : ModList.get().getMods()) {
            var file = mod.getOwningFile().getFile();
            while (file.getDiscoveryAttributes().parent() != null) {
                file = file.getDiscoveryAttributes().parent();
            }
            Path path = file.getFilePath().toAbsolutePath().normalize();
            if (mods.equals(path.getParent()) && path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".jar")) {
                result.put(mod.getModId(), path);
            }
        }
        return Map.copyOf(result);
    }

    @Override public Set<String> directIds() {
        return ModList.get().getMods().stream()
                .filter(mod -> mod.getOwningFile().getFile().getDiscoveryAttributes().parent() == null)
                .map(mod -> mod.getModId()).collect(Collectors.toUnmodifiableSet());
    }
}
