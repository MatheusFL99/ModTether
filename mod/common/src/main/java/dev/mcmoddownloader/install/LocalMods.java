package dev.mcmoddownloader.install;

import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.ModInventory;
import dev.mcmoddownloader.core.ModLoader;
import dev.mcmoddownloader.core.PlatformInfo;
import dev.mcmoddownloader.core.ServerProfile;
import dev.mcmoddownloader.install.Swap.LocalAction;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** One local view of the instance. The unit of management is a physical JAR, including all its direct IDs. */
public final class LocalMods {

    public record Entry(String filename, String sha512, Map<String, String> versions, boolean active, boolean pinned) {
        public Entry { versions = java.util.Collections.unmodifiableMap(new TreeMap<>(versions)); }
        public String id() { return versions.keySet().iterator().next(); }
        public String version() { return versions.get(id()); }
    }

    public record Detail(String owner, String id, String type, String range, String side,
            String loadedVersion, boolean matches, boolean embedded) {}

    public static final class Pinned extends IOException {
        Pinned() { super("Desafixe a versão em Instalados antes de substituí-la ou removê-la."); }
    }

    public static final class Disabled extends IOException {
        Disabled() { super("O mod já está desativado. Ative-o em Instalados antes de trocar a versão."); }
    }

    private final Path game;
    private final Map<String, String> active;
    private final Map<String, String> disabled;
    private final Map<String, String> platform;
    private final ModInventory loaded;
    private final List<Entry> entries = new ArrayList<>();

    private LocalMods(Path game, ModInventory inventory, Map<String, Path> owners, Set<String> direct) throws IOException {
        this.game = game.toAbsolutePath().normalize();
        loaded = inventory;
        var mods = Installation.checkFolder(this.game);
        active = Installation.checkedSnapshot(this.game, owners);
        disabled = Swap.disabled(this.game);
        var base = new HashMap<>(inventory.versions());
        var byFile = new TreeMap<String, Map<String, String>>();
        for (var owner : owners.entrySet()) {
            Path file = owner.getValue();
            if (!mods.equals(file.getParent())) throw new IOException("Mod externo à instância.");
            if (PlatformInfo.PROTECTED.stream().anyMatch(id -> file.equals(owners.get(id)))) continue;
            String id = owner.getKey();
            String version = base.remove(id);
            if (version == null) throw new IOException("Mod fora do inventário carregado.");
            String name = file.getFileName().toString();
            var ids = byFile.computeIfAbsent(name, ignored -> new TreeMap<>());
            if (direct.contains(id)) ids.put(id, version);
        }
        platform = Map.copyOf(base);
        for (var item : byFile.entrySet()) {
            var hash = active.get(item.getKey());
            if (item.getValue().isEmpty()) throw new IOException("JAR sem ID direto carregado.");
            entries.add(new Entry(item.getKey(), hash, item.getValue(), true, isPinned(this.game, hash)));
        }
        for (var item : disabled.entrySet()) {
            String hash = item.getValue();
            var ids = Metadata.directMods(disabledFile(this.game, item.getKey(), hash));
            if (!java.util.Collections.disjoint(PlatformInfo.PROTECTED, ids.keySet())) throw new IOException("Mod protegido.");
            entries.add(new Entry(item.getKey(), hash, ids, false, isPinned(this.game, hash)));
        }
        entries.sort(Comparator.comparing(Entry::id).thenComparing(Entry::filename));
    }

    public static LocalMods scan(Path game, ModInventory inventory, Map<String, Path> owners, Set<String> direct)
            throws IOException {
        return new LocalMods(game, inventory, owners, direct);
    }

    public List<Entry> entries() { return List.copyOf(entries); }

    /** Local declarations and the inventory actually loaded by this client, including disabled files. */
    public List<Detail> dependencies(Entry entry) throws IOException {
        check(entry);
        Path file = entry.active() ? game.resolve("mods").resolve(entry.filename())
                : disabledFile(game, entry.filename(), entry.sha512());
        var contents = Metadata.inspect(file);
        var details = new ArrayList<Detail>();
        var described = new java.util.HashSet<String>();
        for (var dependency : contents.dependencies()) {
            String version = loaded.dependencyVersion(dependency.id()).orElse(null);
            boolean embedded = contents.mods().containsKey(dependency.id()) && !contents.direct().contains(dependency.id());
            details.add(new Detail(dependency.owner(), dependency.id(), dependency.type(), dependency.range(),
                    dependency.side(), version, version != null && Metadata.matches(dependency.range(), version), embedded));
            described.add(dependency.id());
        }
        for (var provided : new TreeMap<>(contents.mods()).entrySet()) {
            if (contents.direct().contains(provided.getKey()) || described.contains(provided.getKey())) continue;
            String version = loaded.dependencyVersion(provided.getKey()).orElse(null);
            String range = BuildPlatform.TARGET.loader() == ModLoader.FABRIC
                    ? "=" + provided.getValue() : "[" + provided.getValue() + "]";
            details.add(new Detail(entry.id(), provided.getKey(), "embedded", range, "BOTH", version,
                    version != null && Metadata.matches(range, version), true));
        }
        if (!entry.sha512().equals(Swap.sha512(file))) throw new IOException("O arquivo mudou durante a leitura de dependências.");
        details.sort(Comparator.comparing(Detail::owner).thenComparing(Detail::id).thenComparing(Detail::type)
                .thenComparing(Detail::range).thenComparing(Detail::side));
        return List.copyOf(details);
    }

    private static Path disabledFile(Path game, String name, String hash) {
        return game.resolve(".mcmoddownloader").resolve("disabled").resolve(hash).resolve(name);
    }

    private static Path pinFile(Path game, String hash) throws IOException {
        if (!hash.matches("[a-f0-9]{128}")) throw new IOException("SHA-512 inválido.");
        return Swap.directory(game.resolve(".mcmoddownloader").resolve("pins")).resolve(hash);
    }

    static boolean isPinned(Path game, String hash) throws IOException {
        var file = pinFile(game, hash);
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return false;
        // Only remove markers created by this format. Never follow a user-supplied link.
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().equals(file)) {
            throw new IOException("Registro de versão fixada inválido.");
        }
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            if (!java.util.Arrays.equals(input.readNBytes(129), hash.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) {
                throw new IOException("Registro de versão fixada inválido.");
            }
        }
        return true;
    }

    private void check(Entry entry) throws IOException {
        Installation.checkFolder(game);
        if (!entries.contains(entry) || !active.equals(Swap.snapshot(game)) || !disabled.equals(Swap.disabled(game))
                || isPinned(game, entry.sha512()) != entry.pinned()) {
            throw new IOException("A instância mudou. Reabra a lista de mods.");
        }
        if (entry.active() && !Metadata.directMods(game.resolve("mods").resolve(entry.filename())).equals(entry.versions())) {
            throw new IOException("Os IDs ou versões no arquivo diferem dos carregados.");
        }
    }

    /** Pins follow the exact bytes across renames and enable/disable cycles. */
    public Entry setPinned(Entry entry, boolean pin) throws IOException {
        var root = Swap.directory(game.resolve(".mcmoddownloader"));
        try (var channel = Swap.lockChannel(root); var ignored = channel.lock()) {
            check(entry);
            if (pin == entry.pinned()) return entry;
            var marker = pinFile(game, entry.sha512());
            if (pin) {
                var temporary = Files.createTempFile(marker.getParent(), "pending-", ".tmp");
                try {
                    Files.writeString(temporary, entry.sha512(), StandardOpenOption.WRITE, StandardOpenOption.SYNC,
                            LinkOption.NOFOLLOW_LINKS);
                    Files.move(temporary, marker);
                } finally {
                    Files.deleteIfExists(temporary);
                }
            } else Files.delete(marker);
            var updated = new Entry(entry.filename(), entry.sha512(), entry.versions(), entry.active(), pin);
            entries.set(entries.indexOf(entry), updated);
            return updated;
        }
    }

    public final class Review {
        private final Entry entry;
        private final LocalAction action;

        private Review(Entry entry, LocalAction action) {
            this.entry = entry;
            this.action = action;
        }

        public void schedule() throws IOException {
            check(entry);
            Swap.scheduleLocal(game, action, entry.filename(), entry.sha512(), active);
        }
    }

    /** Simulate the next loader inventory before showing the confirmation screen. */
    public Review review(Entry entry, LocalAction action) throws IOException {
        check(entry);
        boolean fromActive = action == LocalAction.DISABLE || action == LocalAction.REMOVE_ACTIVE;
        if (entry.active() != fromActive) throw new IOException("Estado inválido para a ação.");
        if (entry.pinned() && (action == LocalAction.REMOVE_ACTIVE || action == LocalAction.REMOVE_DISABLED)) {
            throw new Pinned();
        }
        if (action != LocalAction.REMOVE_DISABLED) {
            var retained = entries.stream().filter(other -> other.active() && !other.equals(entry))
                    .map(other -> game.resolve("mods").resolve(other.filename())).toList();
            if (action == LocalAction.ENABLE) {
                if (active.keySet().stream().anyMatch(entry.filename()::equalsIgnoreCase)) {
                    throw new IOException("Nome de arquivo já ativo.");
                }
                Path source = disabledFile(game, entry.filename(), entry.sha512());
                Metadata.verify(Map.of(source, entry.versions()), retained, platform);
            } else {
                if (action == LocalAction.DISABLE && disabled.keySet().stream().anyMatch(entry.filename()::equalsIgnoreCase)) {
                    throw new IOException("Nome de arquivo já desativado.");
                }
                Metadata.verify(Map.of(), retained, platform);
            }
        }
        return new Review(entry, action);
    }

    /** A shared JAR can be set aside only if unrelated or if a requested ID needs a different version. */
    public List<Entry> extras(ServerProfile target) {
        return entries.stream().filter(Entry::active).filter(entry -> {
            boolean requested = false;
            for (var mod : entry.versions().entrySet()) {
                var version = target.mods().get(mod.getKey());
                if (version == null) continue;
                if (!version.equals(mod.getValue())) return true;
                requested = true;
            }
            return !requested;
        }).toList();
    }

    public static final class Unavailable extends IOException {
        private final String id;
        private final String version;

        private Unavailable(String id, String version) {
            super("No unique local match for " + id + " " + version);
            this.id = id;
            this.version = version;
        }

        public String id() { return id; }
        public String version() { return version; }
    }

    public final class ProfileReview {
        private final String endpoint;
        private final ServerProfile target;
        private final List<Entry> changes;

        private ProfileReview(String endpoint, ServerProfile target, List<Entry> changes) {
            this.endpoint = endpoint;
            this.target = target;
            this.changes = List.copyOf(changes);
        }

        public List<Entry> changes() { return changes; }

        public void schedule() throws IOException {
            if (changes.isEmpty()) throw new IOException("Empty profile change");
            var enable = new TreeMap<String, String>();
            var disable = new TreeMap<String, String>();
            for (var entry : changes) {
                (entry.active() ? disable : enable).put(entry.filename(), entry.sha512());
            }
            Swap.scheduleProfile(game, enable, disable, active, disabled, () -> checkProfile(endpoint, target));
        }
    }

    private void checkProfile(String endpoint, ServerProfile target) throws IOException {
        Installation.checkFolder(game);
        if (!target.platform().matches(loaded)
                || !target.equals(ServerProfiles.load(game, endpoint))) {
            throw new IOException("Profile or platform changed");
        }
    }

    /** Only the explicitly opted-in extras may leave mods. Validate the complete next inventory together. */
    public ProfileReview reviewProfile(String endpoint, ServerProfile target, Set<Entry> deactivate) throws IOException {
        checkProfile(endpoint, target);
        deactivate = Set.copyOf(deactivate);
        if (!extras(target).containsAll(deactivate) || !active.equals(Swap.snapshot(game))
                || !disabled.equals(Swap.disabled(game))) throw new IOException("Stale profile selection");
        var retained = new ArrayList<Path>();
        var additions = new HashMap<Path, Map<String, String>>();
        var changes = new ArrayList<Entry>();
        var kept = new HashMap<String, String>();
        for (var entry : entries) {
            if (!entry.active()) continue;
            var file = game.resolve("mods").resolve(entry.filename());
            if (!Metadata.directMods(file).equals(entry.versions())) throw new IOException("Loaded identity changed");
            if (deactivate.contains(entry)) {
                changes.add(entry);
            } else {
                retained.add(file);
                kept.putAll(entry.versions());
            }
        }
        for (var wanted : target.mods().entrySet()) {
            String id = wanted.getKey(), version = wanted.getValue();
            if (version.equals(kept.get(id))) continue;
            var matches = entries.stream().filter(e -> !e.active() && version.equals(e.versions().get(id))).toList();
            if (matches.size() != 1) throw new Unavailable(id, version);
            var entry = matches.getFirst();
            if (kept.containsKey(id)) throw new Unavailable(id, version);
            if (changes.contains(entry)) continue;
            changes.add(entry);
            additions.put(disabledFile(game, entry.filename(), entry.sha512()), entry.versions());
        }
        for (var entry : changes) {
            if (entry.pinned() || isPinned(game, entry.sha512())) throw new Pinned();
            var destination = entry.active() ? disabled : active;
            if (destination.keySet().stream().anyMatch(entry.filename()::equalsIgnoreCase)) {
                throw new IOException("Profile filename collision");
            }
        }
        Metadata.verify(additions, retained, platform);
        return new ProfileReview(endpoint, target, changes);
    }

    /** A new download must not silently reinstall a disabled mod under another filename or version. */
    static void checkDisabled(Path game, Set<String> hashes, Set<String> ids) throws IOException {
        for (var file : Swap.disabled(game).entrySet()) {
            if (hashes.contains(file.getValue())) throw new Disabled();
            if (!ids.isEmpty()) {
                var direct = Metadata.directMods(disabledFile(game, file.getKey(), file.getValue()));
                if (!java.util.Collections.disjoint(ids, direct.keySet())) throw new Disabled();
            }
        }
    }
}
