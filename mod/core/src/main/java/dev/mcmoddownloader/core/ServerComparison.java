package dev.mcmoddownloader.core;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** One successful status response. The local inventory is never sent to the game server. */
public final class ServerComparison {
    private final Manifest manifest;
    private final Map<String, String> hashes;
    private final List<Difference> changes;
    private final List<Manifest.Requirement> matching;

    public ServerComparison(Manifest manifest, Map<String, String> hashes, ModInventory local) {
        this.manifest = manifest;
        this.hashes = Map.copyOf(hashes);
        changes = manifest.compare(local);
        Set<String> changed = changes.stream().map(diff -> diff.requirement().id()).collect(Collectors.toSet());
        matching = manifest.requirements().stream().filter(mod -> !changed.contains(mod.id())).toList();
    }

    public Manifest manifest() { return manifest; }
    public Map<String, String> hashes() { return hashes; }
    public List<Difference> changes() { return changes; }
    public List<Manifest.Requirement> matching() { return matching; }

    public boolean hasHash(String id) { return hashes.getOrDefault(id, "").matches("[0-9a-f]{128}"); }

    public boolean canResolve() {
        return !changes.isEmpty() && changes.stream().allMatch(diff -> hasHash(diff.requirement().id()));
    }
}
