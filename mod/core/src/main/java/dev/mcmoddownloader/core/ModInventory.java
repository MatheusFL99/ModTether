package dev.mcmoddownloader.core;

import java.util.Map;
import java.util.Optional;

/** Local loader versions only. Presence does not imply a multiplayer requirement. */
public record ModInventory(Map<String, String> versions, Map<String, String> aliases) {
    public ModInventory(Map<String, String> versions) { this(versions, Map.of()); }

    public ModInventory {
        versions = Map.copyOf(versions);
        aliases = Map.copyOf(aliases);
        for (var alias : aliases.entrySet()) {
            if (alias.getKey().isBlank() || !versions.containsKey(alias.getValue())) {
                throw new IllegalArgumentException("Invalid dependency alias");
            }
        }
        versions.forEach((id, version) -> {
            if (id.isBlank() || version.isBlank()) {
                throw new IllegalArgumentException("Mod ID and version must be non-blank");
            }
        });
    }

    /** Aliases satisfy dependencies without becoming independent install or profile targets. */
    public Optional<String> dependencyVersion(String id) {
        return versionOf(aliases.getOrDefault(id, id));
    }

    public Optional<String> versionOf(String modId) {
        return Optional.ofNullable(versions.get(modId));
    }
}
