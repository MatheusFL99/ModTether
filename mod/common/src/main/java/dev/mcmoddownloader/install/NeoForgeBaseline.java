package dev.mcmoddownloader.install;

import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.ModInventory;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Local, immutable evidence captured from a successfully loading NeoForge 4 client.
 * Used only for additions from server synchronization or the catalog. No server or catalog data can
 * supply the inventory, dependency graph, or hashes.
 */
public final class NeoForgeBaseline {
    public record Edge(String owner, String id, String type, String range, String side, String ordering) {}

    private final Path game;
    private final ModInventory inventory;
    private final Map<String, String> files;
    private final List<Edge> edges;

    private NeoForgeBaseline(Path game, ModInventory inventory, Map<String, String> files, List<Edge> edges) {
        this.game = game;
        this.inventory = inventory;
        this.files = Map.copyOf(files);
        this.edges = List.copyOf(edges);
    }

    /** Invoke at client setup, after the loader has resolved its actual active mod graph. */
    public static NeoForgeBaseline capture(Path game, ModInventory inventory, List<Edge> edges) throws IOException {
        if (!BuildPlatform.FML_VERSION.equals("4") || !BuildPlatform.TARGET.matches(inventory)) {
            throw new IOException("Inventário NeoForge carregado incompatível");
        }
        var normalized = game.toAbsolutePath().normalize();
        Installation.checkFolder(normalized);
        if (edges.size() > 8192 || inventory.versions().size() > 2048) throw new IOException("Inventário carregado excede o limite");
        for (var edge : edges) {
            if (!inventory.versions().containsKey(edge.owner()) || edge.id() == null
                    || !Set.of("required", "optional", "incompatible", "discouraged").contains(edge.type())
                    || !Set.of("CLIENT", "SERVER", "BOTH").contains(edge.side())
                    || !Set.of("NONE", "BEFORE", "AFTER").contains(edge.ordering())) {
                throw new IOException("Dependência carregada não verificável");
            }
        }
        return new NeoForgeBaseline(normalized, inventory, Swap.snapshot(normalized), edges);
    }

    Map<String, String> checked(Path game, ModInventory current, Map<String, Path> owners) throws IOException {
        if (!this.game.equals(game.toAbsolutePath().normalize()) || !inventory.equals(current)
                || !files.equals(Swap.snapshot(game))) {
            throw new IOException("A instância mudou desde a inicialização. Reinicie e revise os mods.");
        }
        var mods = this.game.resolve("mods");
        for (var owner : owners.entrySet()) {
            Path file = owner.getValue();
            if (!mods.equals(file.getParent()) || !inventory.versions().containsKey(owner.getKey())
                    || !files.containsKey(file.getFileName().toString())) {
                throw new IOException("A origem de um mod carregado não corresponde à instância.");
            }
        }
        return files;
    }

    Map<String, String> verify(Map<Path, Map<String, String>> downloads, Map<Path, Set<String>> identities) throws IOException {
        if (!identities.isEmpty() || downloads.isEmpty() || downloads.size() > 128
                || !files.equals(Swap.snapshot(game))) {
            throw new IOException("A validação do inventário carregado só aceita adições com arquivos originais intactos.");
        }
        var additions = NeoForge4Metadata.verifyAdditions(downloads,
                files.keySet().stream().map(name -> game.resolve("mods").resolve(name)).toList(), inventory.versions());
        var declarations = additions.dependencies();
        var predicted = additions.mods();
        var added = new HashSet<>(predicted.keySet());
        added.removeAll(inventory.versions().keySet());
        if (added.isEmpty()) throw new IOException("Nenhum ID novo confirmado.");
        // Since the original graph is unchanged, allow additions that can only
        // extend its order after retained mods, not reorder them. If a loaded
        // mod itself orders against a new ID, defer to full resolution.
        for (var dep : declarations) {
            if (dep.side().equals("SERVER")) continue;
            if (dep.ordering().equals("BEFORE") && inventory.versions().containsKey(dep.id())) {
                throw new IOException("A adição mudaria a ordem dos mods carregados; revisão manual necessária.");
            }
        }
        for (var edge : edges) {
            if (edge.side().equals("SERVER") || !added.contains(edge.id())) continue;
            boolean matches = Metadata.matches(edge.range(), predicted.get(edge.id()));
            if (Set.of("required", "optional").contains(edge.type()) && !matches
                    || edge.type().equals("incompatible") && matches) {
                throw new IOException(edge.owner() + " tem uma restrição incompatível com " + edge.id());
            }
            if (!edge.ordering().equals("NONE")) throw new IOException("Uma dependência carregada altera a ordem do novo mod; revisão manual necessária.");
        }
        return predicted;
    }
}
