package dev.mcmoddownloader;

import dev.mcmoddownloader.core.ModInventory;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.metadata.ModOrigin;

/** Relates nested Fabric mods to the outermost installed JAR. */
final class FabricAdapter implements PlatformAdapter {
    @Override public Path gameDirectory() { return FabricLoader.getInstance().getGameDir(); }
    @Override public Path configDirectory() { return FabricLoader.getInstance().getConfigDir(); }
    @Override public Path modsDirectory() { return gameDirectory().resolve("mods").toAbsolutePath().normalize(); }

    @Override public ModInventory snapshot() {
        var versions = new HashMap<String, String>();
        var aliases = new HashMap<String, String>();
        for (var mod : FabricLoader.getInstance().getAllMods()) {
            var metadata = mod.getMetadata();
            versions.put(metadata.getId(), metadata.getVersion().getFriendlyString());
            for (var alias : metadata.getProvides()) aliases.put(alias, metadata.getId());
        }
        return new ModInventory(versions, aliases);
    }

    @Override public Map<String, String> names() {
        return FabricLoader.getInstance().getAllMods().stream().collect(Collectors.toUnmodifiableMap(
                mod -> mod.getMetadata().getId(), mod -> mod.getMetadata().getName()));
    }

    @Override public Map<String, Path> files() {
        var result = new HashMap<String, Path>();
        Path mods = modsDirectory();
        for (var mod : FabricLoader.getInstance().getAllMods()) {
            var owner = mod;
            var seen = new java.util.HashSet<String>();
            while (owner.getContainingMod().isPresent()) {
                if (!seen.add(owner.getMetadata().getId())) throw new IllegalStateException("Cyclic nested mod ownership");
                owner = owner.getContainingMod().orElseThrow();
            }
            var origin = owner.getOrigin();
            if (origin.getKind() != ModOrigin.Kind.PATH || origin.getPaths().size() != 1) continue;
            Path path = origin.getPaths().getFirst().toAbsolutePath().normalize();
            if (mods.equals(path.getParent()) && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                result.put(mod.getMetadata().getId(), path);
            }
        }
        return Map.copyOf(result);
    }

    @Override public Set<String> directIds() {
        return FabricLoader.getInstance().getAllMods().stream().filter(mod -> mod.getContainingMod().isEmpty())
                .map(mod -> mod.getMetadata().getId()).collect(Collectors.toUnmodifiableSet());
    }
}
