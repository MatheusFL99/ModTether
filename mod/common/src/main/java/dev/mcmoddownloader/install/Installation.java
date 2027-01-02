package dev.mcmoddownloader.install;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.mcmoddownloader.core.Difference;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.core.ModInventory;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** One reviewed installation from server requirements or a voluntary catalog selection. */
public final class Installation {
    public record Change(Modrinth.Artifact artifact, List<Difference> differences, Path previous, CurseForge.File source) {}
    public record Selection(Modrinth.Artifact artifact, String replaceId, CurseForge.File source) {
        public Selection(Modrinth.Artifact artifact, String replaceId) { this(artifact, replaceId, null); }
    }
    public static final class SourceUnavailable extends IOException {
        SourceUnavailable() { super("Distribuição ou identidade do arquivo não confirmada."); }
    }
    public record ReturnOffer(String address, boolean matches) {}
    public static final class AlreadyInstalled extends IOException {
        private AlreadyInstalled() { super("O arquivo selecionado já está instalado."); }
    }
    public static final class TransferFailure extends IOException {
        private final Modrinth.Artifact artifact;
        private final Preparation preparation;
        private final int completed;

        private TransferFailure(Modrinth.Artifact artifact, Preparation preparation, int completed, IOException cause) {
            super("Falha ao transferir " + artifact.filename() + ". Tente novamente.", cause);
            this.artifact = artifact;
            this.preparation = preparation;
            this.completed = completed;
        }

        public Modrinth.Artifact artifact() { return artifact; }
        public Path retry(Consumer<Modrinth.Artifact> progress) throws IOException {
            return preparation.resume(progress, completed);
        }
    }

    private final Path game;
    private final Modrinth provider;
    private final CurseForge curseForge;
    private final List<Path> retained;
    private final Map<String, String> snapshot;
    private final Map<String, String> platform;
    private final Manifest manifest;
    private final List<Change> changes;
    private final List<Swap.Item> items;
    private final Set<Modrinth.Artifact> catalogRoots;
    private final Map<String, Set<String>> requiredIds;
    private final NeoForgeBaseline loadedBaseline;
    private final boolean baselineOnly;

    private Installation(Path game, Modrinth provider, List<Path> retained, Map<String, String> snapshot, Map<String, String> platform,
            Manifest manifest, List<Change> changes, List<Swap.Item> items,
            Set<Modrinth.Artifact> catalogRoots, Map<String, Set<String>> requiredIds, CurseForge curseForge, NeoForgeBaseline loadedBaseline, boolean baselineOnly) {
        this.game = game;
        this.provider = provider;
        this.curseForge = curseForge;
        this.retained = List.copyOf(retained);
        this.snapshot = Map.copyOf(snapshot);
        this.platform = Map.copyOf(platform);
        this.manifest = manifest;
        this.changes = List.copyOf(changes);
        this.items = List.copyOf(items);
        this.catalogRoots = Set.copyOf(catalogRoots);
        this.requiredIds = Map.copyOf(requiredIds);
        this.loadedBaseline = loadedBaseline;
        this.baselineOnly = baselineOnly;
    }

    public List<Change> changes() { return changes; }

    static Path checkFolder(Path game) throws IOException {
        if (!Set.of("NONE", "APPLIED", "ROLLED_BACK").contains(Swap.status(game))) {
            throw new IOException("Há uma troca pendente. Confira o estado antes de continuar.");
        }
        var mods = game.toAbsolutePath().normalize().resolve("mods");
        if (!Files.isDirectory(mods, LinkOption.NOFOLLOW_LINKS) || !mods.toRealPath().equals(mods)) {
            throw new IOException("Pasta de mods externa ou inválida.");
        }
        return mods;
    }

    static Map<String, String> checkedSnapshot(Path game, Map<String, Path> owners) throws IOException {
        var snapshot = Swap.snapshot(game);
        var loadedNames = owners.values().stream().map(path -> path.getFileName().toString())
                .collect(java.util.stream.Collectors.toSet());
        if (!loadedNames.equals(snapshot.keySet())) {
            throw new IOException("Os JARs na pasta mods não correspondem ao inventário carregado. Reinicie e revise a pasta.");
        }
        return snapshot;
    }

    private static Swap.Item swapItem(Path mods, Map<String, String> snapshot, Modrinth.Artifact artifact, Path old)
            throws IOException {
        var target = mods.resolve(artifact.filename());
        if (!target.equals(old) && !Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Já existe outro arquivo com o nome " + artifact.filename());
        }
        String previous = old == null ? null : old.getFileName().toString();
        return new Swap.Item(artifact.filename(), artifact.sha512(), previous, previous == null ? null : snapshot.get(previous));
    }

    public static Installation review(Path game, Modrinth provider, Manifest manifest, Map<String, String> hashes,
            ModInventory inventory, Map<String, Path> owners, Set<String> direct) throws IOException {
        return review(game, provider, manifest, hashes, inventory, owners, direct, null);
    }

    public static Installation review(Path game, Modrinth provider, Manifest manifest, Map<String, String> hashes,
            ModInventory inventory, Map<String, Path> owners, Set<String> direct, NeoForgeBaseline baseline) throws IOException {
        var mods = checkFolder(game);
        var roots = new LinkedHashMap<String, List<Difference>>();
        var replaced = new HashMap<Path, String>();
        var previous = new HashMap<String, Path>();
        for (var diff : manifest.compare(inventory)) {
            String id = diff.requirement().id();
            String hash = hashes.get(id);
            if (hash == null) throw new IOException("O servidor não identificou o arquivo de " + id + ".");
            roots.computeIfAbsent(hash, ignored -> new ArrayList<>()).add(diff);
            if (diff.localVersion() == null) continue;
            var file = owners.get(id);
            if (file == null || !mods.equals(file.getParent())
                    || !hash.equals(replaced.computeIfAbsent(file, ignored -> hash))
                    || !file.equals(previous.computeIfAbsent(hash, ignored -> file))) {
                throw new IOException("Não foi possível isolar a versão instalada de " + id + ".");
            }
        }

        // A loaded snapshot never authorizes replacement or removal of any existing JAR.
        NeoForgeBaseline additive = replaced.isEmpty() ? baseline : null;
        var snapshot = additive == null ? checkedSnapshot(game, owners) : additive.checked(game, inventory, owners);
        boolean baselineOnly = additive != null && !owners.values().stream().map(path -> path.getFileName().toString())
                .collect(java.util.stream.Collectors.toSet()).equals(snapshot.keySet());
        for (var file : replaced.keySet()) {
            if (LocalMods.isPinned(game, snapshot.get(file.getFileName().toString()))) throw new LocalMods.Pinned();
        }
        var required = new HashSet<String>();
        roots.values().forEach(list -> list.forEach(diff -> required.add(diff.requirement().id())));
        LocalMods.checkDisabled(game, roots.keySet(), required);
        var platform = new HashMap<>(inventory.versions());
        var retained = new LinkedHashMap<Path, String>();
        if (baselineOnly) {
            // Retain every original physical archive, including nested-mod wrappers,
            // libraries and transformed sources without a direct loaded ID.
            snapshot.forEach((name, hash) -> retained.put(mods.resolve(name), hash));
        } else for (var owner : owners.entrySet()) {
            var file = owner.getValue();
            if (!mods.equals(file.getParent())) throw new IOException("Mod externo à instância.");
            String id = owner.getKey();
            if (replaced.containsKey(file) && direct.contains(id)
                    && roots.get(replaced.get(file)).stream().noneMatch(d -> d.requirement().id().equals(id))) {
                throw new IOException("A troca também removeria o mod " + id + ".");
            }
            if (file.equals(owners.get("mcmoddownloader"))) {
                if (replaced.containsKey(file)) throw new IOException("Não é permitido substituir o instalador.");
                continue;
            }
            platform.remove(id);
            if (!replaced.containsKey(file)) retained.put(file, snapshot.get(file.getFileName().toString()));
        }

        var changes = new ArrayList<Change>();
        var items = new ArrayList<Swap.Item>();
        var artifacts = provider.resolve(List.copyOf(roots.keySet()), List.copyOf(retained.values()));
        if (artifacts.size() > 128) throw new IOException("O lote ultrapassa 128 arquivos.");
        for (var artifact : artifacts) {
            var old = previous.get(artifact.sha512());
            items.add(swapItem(mods, snapshot, artifact, old));
            var differences = roots.remove(artifact.sha512());
            changes.add(new Change(artifact, differences == null ? List.of() : List.copyOf(differences), old, null));
        }
        if (!roots.isEmpty()) throw new IOException("O catálogo não confirmou todos os arquivos solicitados.");
        return new Installation(game, provider, List.copyOf(retained.keySet()), snapshot, platform, manifest, changes, items, Set.of(), Map.of(), null, additive, baselineOnly);
    }

    /** A voluntary catalog choice grants no authority to remove unrelated local files. */
    public static Installation reviewCatalog(Path game, Modrinth provider, Modrinth.Artifact selected, String replaceId,
            ModInventory inventory, Map<String, Path> owners, Set<String> direct) throws IOException {
        if (selected == null) throw new IOException("Selecione uma versão do catálogo.");
        return reviewCatalog(game, provider, List.of(new Selection(selected, replaceId)), inventory, owners, direct);
    }

    public static Installation reviewCatalog(Path game, Modrinth provider, List<Selection> selected,
            ModInventory inventory, Map<String, Path> owners, Set<String> direct) throws IOException {
        return reviewCatalog(game, provider, selected, inventory, owners, direct, null);
    }

    public static Installation reviewCatalog(Path game, Modrinth provider, List<Selection> selected,
            ModInventory inventory, Map<String, Path> owners, Set<String> direct, NeoForgeBaseline baseline) throws IOException {
        boolean external = selected != null && selected.stream().anyMatch(item -> item != null && item.source() != null);
        boolean additive = selected != null && selected.stream().allMatch(item -> item != null && item.replaceId() == null);
        return reviewCatalog(game, provider, external ? new CurseForge() : null, selected, inventory, owners, direct,
                additive ? baseline : null, Map.of());
    }

    /** A rejected channel identifies an absent ID, but supplies no trusted internal version. */
    public static Installation reviewMissing(Path game, Modrinth provider, Modrinth.Artifact selected, String missingId,
            ModInventory inventory, Map<String, Path> owners, Set<String> direct, NeoForgeBaseline baseline) throws IOException {
        if (selected == null) throw new IOException("Selecione uma versão do catálogo.");
        if (missingId == null || !missingId.matches("[a-z][a-z0-9_-]{1,63}")) {
            throw new IOException("O mod ausente não tem um ID válido.");
        }
        if (inventory.versionOf(missingId).isPresent()) throw new IOException("O mod indicado já está carregado.");
        return reviewCatalog(game, provider, null, List.of(new Selection(selected, null)), inventory, owners, direct,
                baseline, Map.of(selected.filename(), Set.of(missingId)));
    }

    static Installation reviewCatalog(Path game, Modrinth provider, CurseForge curseForge, List<Selection> selected,
            ModInventory inventory, Map<String, Path> owners, Set<String> direct) throws IOException {
        return reviewCatalog(game, provider, curseForge, selected, inventory, owners, direct, null, Map.of());
    }

    private static Installation reviewCatalog(Path game, Modrinth provider, CurseForge curseForge, List<Selection> selected,
            ModInventory inventory, Map<String, Path> owners, Set<String> direct, NeoForgeBaseline baseline,
            Map<String, Set<String>> requestedIds) throws IOException {
        if (selected == null || selected.isEmpty() || selected.size() > 128) throw new IOException("Seleção do catálogo vazia ou grande demais.");
        var roots = new LinkedHashMap<String, Modrinth.Artifact>();
        var projects = new HashSet<String>();
        var curseProjects = new HashSet<String>();
        var sources = new HashMap<Modrinth.Artifact, CurseForge.File>();
        for (var selection : selected) {
            if (selection == null || selection.artifact() == null) throw new IOException("Selecione uma versão do catálogo.");
            var artifact = selection.artifact();
            if (!projects.add(artifact.project()) || roots.putIfAbsent(artifact.sha512(), artifact) != null) {
                throw new IOException("Seleções duplicadas ou versões conflitantes do mesmo projeto.");
            }
            var source = selection.source();
            if (source != null) {
                if (!source.automatic() || !curseProjects.add(source.project())) throw new SourceUnavailable();
                sources.put(artifact, source);
            }
        }
        var mods = checkFolder(game);
        var snapshot = baseline == null ? checkedSnapshot(game, owners) : baseline.checked(game, inventory, owners);
        boolean baselineOnly = baseline != null && !owners.values().stream().map(path -> path.getFileName().toString())
                .collect(java.util.stream.Collectors.toSet()).equals(snapshot.keySet());
        if (roots.keySet().stream().anyMatch(snapshot::containsValue)) throw new AlreadyInstalled();
        var required = new HashSet<String>();
        requestedIds.values().forEach(required::addAll);
        LocalMods.checkDisabled(game, roots.keySet(), required);
        for (var entry : sources.entrySet()) {
            curseForge.verify(entry.getValue());
            var match = provider.match(entry.getValue());
            if (match == null || !match.artifact().equals(entry.getKey())) throw new SourceUnavailable();
        }
        var previous = new HashMap<String, Path>();
        var replacements = new HashMap<Path, String>();
        for (var selection : selected) {
            String replaceId = selection.replaceId();
            if (replaceId == null) continue;
            Path file = owners.get(replaceId);
            if (!direct.contains(replaceId) || inventory.versionOf(replaceId).isEmpty()
                    || file == null || !mods.equals(file.getParent())) {
                throw new IOException("Selecione um mod instalado diretamente nesta instância.");
            }
            if (file.equals(owners.get("mcmoddownloader")) || replaceId.equals("mcmoddownloader")) {
                throw new IOException("Não é permitido substituir o instalador.");
            }
            if (replacements.putIfAbsent(file, selection.artifact().sha512()) != null) {
                throw new IOException("Duas seleções tentam substituir o mesmo arquivo instalado.");
            }
            String previousHash = snapshot.get(file.getFileName().toString());
            if (LocalMods.isPinned(game, previousHash)) throw new LocalMods.Pinned();
            var installed = provider.identify(previousHash);
            if (installed == null || !selection.artifact().project().equals(installed.artifact().project())) {
                throw new IOException("O arquivo instalado não pertence ao projeto selecionado no Modrinth.");
            }
            previous.put(selection.artifact().sha512(), file);
        }
        var preservedIds = new HashMap<String, Set<String>>();
        for (var artifact : roots.values()) {
            preservedIds.put(artifact.filename(), new HashSet<>(requestedIds.getOrDefault(artifact.filename(), Set.of())));
        }
        var platform = new HashMap<>(inventory.versions());
        var retained = new LinkedHashMap<Path, String>();
        if (baselineOnly) {
            snapshot.forEach((name, hash) -> retained.put(mods.resolve(name), hash));
        } else for (var owner : owners.entrySet()) {
            var file = owner.getValue();
            if (!mods.equals(file.getParent())) throw new IOException("Mod externo à instância.");
            if (file.equals(owners.get("mcmoddownloader"))) continue;
            platform.remove(owner.getKey());
            if (replacements.containsKey(file)) {
                if (direct.contains(owner.getKey())) {
                    preservedIds.get(roots.get(replacements.get(file)).filename()).add(owner.getKey());
                }
            } else retained.put(file, snapshot.get(file.getFileName().toString()));
        }
        var artifacts = requestedIds.isEmpty()
                ? provider.resolveCatalog(List.copyOf(roots.keySet()), List.copyOf(retained.values()))
                : provider.resolve(List.copyOf(roots.keySet()), List.copyOf(retained.values()));
        if (artifacts.isEmpty() || artifacts.size() > 128 || !artifacts.containsAll(roots.values())) {
            throw new IOException("O catálogo não confirmou a identidade completa de todas as versões selecionadas.");
        }
        var changes = new ArrayList<Change>();
        var items = new ArrayList<Swap.Item>();
        for (var artifact : artifacts) {
            var old = previous.get(artifact.sha512());
            items.add(swapItem(mods, snapshot, artifact, old));
            changes.add(new Change(artifact, List.of(), old, sources.get(artifact)));
        }
        preservedIds.replaceAll((filename, ids) -> Set.copyOf(ids));
        return new Installation(game, provider, List.copyOf(retained.keySet()), snapshot, platform, null, changes, items,
                Set.copyOf(roots.values()), preservedIds, curseForge, baseline, baselineOnly);
    }

    /** Called only after approval. This step never starts the helper or touches active files. */
    public Path prepare(String address) throws IOException {
        return prepare(address, ignored -> {});
    }

    public Path prepare(String address, Consumer<Modrinth.Artifact> progress) throws IOException {
        java.util.Objects.requireNonNull(progress, "progress");
        checkUnchanged();
        return new Preparation(address, Swap.stage(game)).transfer(progress);
    }

    private void checkUnchanged() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Operação cancelada.");
        checkFolder(game);
        if (!snapshot.equals(Swap.snapshot(game))) throw new IOException("Os mods locais mudaram desde a revisão.");
        for (var item : items) {
            if (item.oldSha512() != null && LocalMods.isPinned(game, item.oldSha512())) throw new LocalMods.Pinned();
        }
        LocalMods.checkDisabled(game, items.stream().map(Swap.Item::sha512).collect(java.util.stream.Collectors.toSet()), Set.of());
    }

    private final class Preparation {
        private final String address;
        private final Path stage;
        private int completed;
        private boolean finished;

        private Preparation(String address, Path stage) {
            this.address = address;
            this.stage = stage;
        }

        private void checkStaging() throws IOException {
            if (!Files.isDirectory(stage, LinkOption.NOFOLLOW_LINKS) || !stage.toRealPath().equals(stage)) {
                throw new IOException("Pasta de preparação alterada.");
            }
            var expected = new HashMap<String, Modrinth.Artifact>();
            for (int i = 0; i < completed; i++) {
                var artifact = changes.get(i).artifact();
                expected.put(artifact.filename(), artifact);
            }
            try (var paths = Files.newDirectoryStream(stage)) {
                for (var path : paths) {
                    var artifact = expected.remove(path.getFileName().toString());
                    if (artifact == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                            || Files.size(path) != artifact.size() || !Swap.sha512(path).equals(artifact.sha512())) {
                        throw new IOException("Arquivo preparado alterado ou desconhecido.");
                    }
                }
            }
            if (!expected.isEmpty()) throw new IOException("Arquivo preparado ausente.");
        }

        private synchronized Path resume(Consumer<Modrinth.Artifact> progress, int expectedCompleted) throws IOException {
            java.util.Objects.requireNonNull(progress, "progress");
            if (finished || completed != expectedCompleted) throw new IOException("Esta tentativa de transferência já foi utilizada.");
            checkUnchanged();
            checkStaging();
            return transfer(progress);
        }

        private Path transfer(Consumer<Modrinth.Artifact> progress) throws IOException {
            while (completed < changes.size()) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Operação cancelada.");
                var change = changes.get(completed);
                var artifact = change.artifact();
                progress.accept(artifact);
                try { provider.download(artifact, stage.resolve(artifact.filename()), change.source(), curseForge); }
                catch (IOException exception) {
                    boolean canceled = Thread.currentThread().isInterrupted()
                            || exception instanceof InterruptedIOException && !(exception instanceof SocketTimeoutException);
                    if (manifest == null && !canceled) {
                        throw new TransferFailure(artifact, this, completed, exception);
                    }
                    throw exception;
                }
                completed++;
            }
            checkUnchanged();
            checkStaging();
            Path result = finishPreparation(address, stage);
            finished = true;
            return result;
        }
    }

    private Path finishPreparation(String address, Path stage) throws IOException {
        var downloads = new LinkedHashMap<Path, Map<String, String>>();
        var identities = new HashMap<Path, Set<String>>();
        var receipt = new JsonObject();
        var sources = new com.google.gson.JsonArray();
        for (var change : changes) {
            var file = change.artifact();
            var destination = stage.resolve(file.filename());
            var expected = new HashMap<String, String>();
            for (var diff : change.differences()) {
                expected.put(diff.requirement().id(), diff.requirement().version());
            }
            downloads.put(destination, expected);
            if (requiredIds.containsKey(file.filename())) identities.put(destination, requiredIds.get(file.filename()));
            var source = new JsonObject();
            var external = change.source();
            source.addProperty("provider", external == null ? "modrinth" : "curseforge");
            source.addProperty("project", external == null ? file.project() : external.project());
            source.addProperty("version", external == null ? file.version() : external.id());
            if (external != null) {
                source.addProperty("sha1", external.sha1());
                source.addProperty("modrinthProject", file.project());
                source.addProperty("modrinthVersion", file.version());
            }
            source.addProperty("file", file.filename());
            source.addProperty("sha512", file.sha512());
            source.addProperty("role", catalogRoots.contains(file) ? "selected" : expected.isEmpty() ? "dependency" : "required_both");
            sources.add(source);
        }
        Map<String, String> predicted;
        if (baselineOnly) {
            predicted = verifyLoadedBaseline(downloads, identities);
        } else {
            try {
                predicted = Metadata.verify(downloads, retained, platform, identities);
            } catch (IOException original) {
                if (loadedBaseline == null) throw original;
                // The fallback checks additions against the loaded graph and
                // preserves existing archives, including affected JarJar selections.
                try {
                    predicted = verifyLoadedBaseline(downloads, identities);
                } catch (IOException blocked) {
                    blocked.addSuppressed(original);
                    throw blocked;
                }
            }
        }
        LocalMods.checkDisabled(game, Set.of(), predicted.keySet());
        if (manifest != null && !manifest.compare(new ModInventory(predicted)).isEmpty()) {
            throw new IOException("O lote não atende a todos os requisitos do servidor.");
        }
        long externalCount = changes.stream().filter(change -> change.source() != null).count();
        receipt.addProperty("provider", externalCount == 0 ? "modrinth" : externalCount == changes.size() ? "curseforge" : "mixed");
        receipt.addProperty("side", "client");
        if (manifest != null) {
            receipt.addProperty("address", address);
            receipt.add("manifest", JsonParser.parseString(manifest.encode()));
        } else {
            receipt.addProperty("origin", "catalog");
            receipt.addProperty("minecraft", BuildPlatform.TARGET.minecraft());
            receipt.addProperty("loader", BuildPlatform.TARGET.loader().id());
            receipt.addProperty("loaderVersion", BuildPlatform.TARGET.loaderVersion());
        }
        receipt.add("files", sources);
        Files.writeString(stage.getParent().resolve(manifest == null ? "catalog.json" : "return.json"), receipt.toString(), StandardOpenOption.CREATE_NEW);
        return stage;
    }

    private Map<String, String> verifyLoadedBaseline(Map<Path, Map<String, String>> downloads,
            Map<Path, Set<String>> identities) throws IOException {
        // Missing-channel recovery requires the chosen root itself to supply the ID.
        // Keep version checks in downloads and all additive graph checks in the baseline.
        for (var entry : identities.entrySet()) {
            if (!Metadata.inspect(entry.getKey()).direct().containsAll(entry.getValue())) {
                throw new IOException("O arquivo selecionado não contém os mods ausentes esperados.");
            }
        }
        return loadedBaseline.verify(downloads, Map.of());
    }

    public void schedule(Path stage) throws IOException {
        Swap.schedule(game, stage, items, snapshot);
    }

    /** Offer a fresh preflight only after the launcher has loaded the new inventory. */
    public static ReturnOffer returnOffer(Path game, ModInventory loaded) throws IOException {
        if (!"APPLIED".equals(Swap.status(game))) return null;
        var transaction = Swap.current(game);
        var file = transaction.resolve("return.json");
        if (Files.exists(transaction.resolve("seen"), LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 512 * 1024) return null;
        var receipt = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        var manifest = Manifest.decode(receipt.get("manifest").toString());
        var address = receipt.get("address").getAsString();
        if (address.isBlank() || address.length() > 255 || address.chars().anyMatch(Character::isISOControl)) {
            throw new IOException("Endereço de retorno inválido.");
        }
        boolean matches = manifest.compare(loaded).isEmpty();
        Files.createFile(transaction.resolve("seen"));
        return new ReturnOffer(address, matches);
    }
}
