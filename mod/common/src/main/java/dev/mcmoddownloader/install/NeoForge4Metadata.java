package dev.mcmoddownloader.install;

import com.electronwill.nightconfig.core.UnmodifiableConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.install.Metadata.Contents;
import dev.mcmoddownloader.install.Metadata.Dependency;
import dev.mcmoddownloader.install.Metadata.DependencyConflict;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.Manifest;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;

/** Bounded static validation for NeoForge 1.21.1 / FML 4. No classes are loaded from a mod. */
final class NeoForge4Metadata implements Metadata.Reader {
    private static final int MAX_METADATA = 1024 * 1024;
    private static final int MAX_NESTED_JAR = 64 * 1024 * 1024;
    private static final long MAX_READ = 512L * 1024 * 1024;
    private static final String TOML = "META-INF/neoforge.mods.toml";
    private static final String JARJAR = "META-INF/jarjar/metadata.json";
    private static final String MANIFEST = "META-INF/MANIFEST.MF";

    /** Read declarations without requiring their dependencies to be satisfied. */
    @Override public Contents inspect(Path file) throws IOException {
        var context = new Context("CLIENT");
        try {
            var direct = context.file(file, Map.of());
            context.resolve();
            if (direct.isEmpty()) throw failure("Arquivo sem mods diretos");
            return new Contents(Map.copyOf(context.mods), Set.copyOf(direct), List.copyOf(context.dependencies));
        } catch (RuntimeException ex) {
            throw new IOException("Metadados do mod inválidos ou não suportados", ex);
        }
    }

    @Override public Map<String, String> verify(Map<Path, Map<String, String>> downloads,
            List<Path> retained, Map<String, String> platform, String side, Map<Path, Set<String>> identities) throws IOException {
        if (downloads == null || retained == null || platform == null || !Set.of("CLIENT", "SERVER").contains(side)
                || downloads.size() + retained.size() > 512) throw failure("Lote de metadados inválido");
        var context = new Context(side);
        try {
            for (var entry : platform.entrySet()) context.add(entry.getKey(), entry.getValue(), "plataforma");
            for (var path : retained) context.file(path, Map.of());
            context.downloaded.addAll(downloads.keySet());
            for (var entry : downloads.entrySet()) {
                var provided = context.file(entry.getKey(), entry.getValue());
                if (identities.containsKey(entry.getKey())) {
                    if (provided.isEmpty() || !provided.containsAll(identities.get(entry.getKey()))) {
                        throw failure("O arquivo selecionado não preserva os IDs dos mods substituídos");
                    }
                }
            }
            context.resolve();
            context.check();
            return Map.copyOf(context.mods);
        } catch (RuntimeException exception) {
            throw new IOException("Metadados do mod inválidos ou não suportados", exception);
        }
    }

    private record Parsed(Path root, String source, Map<String, String> mods, List<Dependency> dependencies) {}
    private record Embedded(String hash, String version, String constraint, Parsed content) {}
    private record Requirement(Path file, Map<String, String> expected) {}

    record Addition(Map<String, String> mods, List<Dependency> dependencies) {}

    /** Resolve new JarJar candidates while keeping every already selected archive intact. */
    static Addition verifyAdditions(Map<Path, Map<String, String>> downloads, List<Path> retained,
            Map<String, String> inventory) throws IOException {
        var original = new Context("CLIENT");
        var direct = new ArrayList<Set<String>>();
        try {
            var context = new Context("CLIENT");
            context.additive = true;
            for (var entry : inventory.entrySet()) context.add(entry.getKey(), entry.getValue(), "inventário carregado");
            context.downloaded.addAll(downloads.keySet());
            for (var entry : downloads.entrySet()) {
                if (context.file(entry.getKey(), entry.getValue()).isEmpty()) {
                    throw failure("A adição não fornece mods NeoForge diretos.");
                }
            }
            original.requestedCoordinates = Set.copyOf(context.embedded.keySet());
            for (Path path : context.embedded.isEmpty() ? List.<Path>of() : retained) {
                ZipFile archive;
                try {
                    archive = new ZipFile(path.toFile());
                } catch (java.util.zip.ZipException opaqueLoadedFile) {
                    // A non-ZIP wrapper cannot contribute a JarJar index.
                    continue;
                }
                try (var zip = archive) {
                    original.parseEmbedded(name -> {
                        var entry = zip.getEntry(name);
                        if (entry == null) return null;
                        try (var input = zip.getInputStream(entry)) {
                            return original.bounded(input, name.endsWith(".jar") ? MAX_NESTED_JAR : MAX_METADATA);
                        }
                    }, path, path.getFileName().toString(), 0);
                }
                // A transformed root may be unreadable, while its unchanged JarJar index
                // still participates in candidate selection. Only proven direct roots
                // can take precedence over a new embedded copy.
                var root = new Context("CLIENT");
                try {
                    root.file(path, Map.of());
                    var declared = root.roots.getFirst().mods();
                    if (!declared.isEmpty() && declared.entrySet().stream()
                            .allMatch(entry -> entry.getValue().equals(inventory.get(entry.getKey())))) {
                        direct.add(Set.copyOf(declared.keySet()));
                    }
                } catch (IOException | RuntimeException unsupportedRoot) {
                    // Its loaded IDs remain protected by the immutable inventory.
                }
            }
            context.preserved = original.selectEmbedded();
            context.preservedDirect = List.copyOf(direct);
            original.embedded.forEach((coordinate, candidates) -> context.embedded
                    .computeIfAbsent(coordinate, ignored -> new ArrayList<>()).addAll(candidates));
            context.resolve();
            context.check();
            return new Addition(Map.copyOf(context.mods), List.copyOf(context.dependencies));
        } catch (RuntimeException invalid) {
            throw new IOException("Metadados da adição inválidos ou não suportados", invalid);
        }
    }

    private static final class Context {
        final String side;
        final Map<String, String> mods = new LinkedHashMap<>();
        final List<Dependency> dependencies = new ArrayList<>();
        final Map<String, List<Embedded>> embedded = new LinkedHashMap<>();
        final Map<String, Parsed> nestedByHash = new HashMap<>();
        final Set<String> traversedIndices = new HashSet<>();
        final List<Parsed> roots = new ArrayList<>();
        final List<Requirement> expectedFiles = new ArrayList<>();
        final Set<Path> files = new HashSet<>();
        final Set<Path> downloaded = new HashSet<>();
        int jars;
        long read;
        boolean additive;
        Map<String, Embedded> preserved = Map.of();
        List<Set<String>> preservedDirect = List.of();
        Set<String> requestedCoordinates;

        Context(String side) { this.side = side; }

        void add(String id, String version, String source) throws IOException {
            validateIdentity(id, version);
            if (mods.putIfAbsent(id, version) != null) throw failure("Mod duplicado no lote: " + id);
            if (mods.size() > 2048) throw failure("IDs demais no lote");
        }

        private static void validateIdentity(String id, String version) throws IOException {
            if (id == null || !id.matches("[a-z][a-z0-9_]{1,63}") || version == null
                    || !version.matches("[A-Za-z0-9][A-Za-z0-9._+~-]{0,127}")) {
                throw failure("ID ou versão interna inválida");
            }
        }

        Set<String> file(Path path, Map<String, String> expected) throws IOException {
            if (path == null || expected == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    || !files.add(path.toRealPath())) throw failure("Arquivo de mod inválido ou repetido");
            Parsed root;
            try (var zip = new ZipFile(path.toFile())) {
                if (zip.size() > 30000) throw failure("Arquivo contém entradas demais");
                var names = new HashSet<String>();
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    if (!names.add(entries.nextElement().getName())) throw failure("Entradas ZIP duplicadas");
                }
                if (additive) checkAddition(names, name -> {
                    var entry = zip.getEntry(name);
                    if (entry == null) return null;
                    try (var stream = zip.getInputStream(entry)) { return bounded(stream, MAX_METADATA); }
                });
                root = parse(name -> {
                    var entry = zip.getEntry(name);
                    if (entry == null) return null;
                    try (var stream = zip.getInputStream(entry)) {
                        return bounded(stream, name.endsWith(".jar") ? MAX_NESTED_JAR : MAX_METADATA);
                    }
                }, path, path.getFileName().toString(), 0);
            }
            roots.add(root);
            expectedFiles.add(new Requirement(path, Map.copyOf(expected)));
            return root.mods().keySet();
        }

        Parsed parse(Archive archive, Path rootPath, String source, int depth) throws IOException {
            if (depth > 4 || ++jars > 1024) throw failure("Excesso de arquivos embutidos");
            byte[] manifestBytes = archive.get(MANIFEST);
            var attributes = manifestBytes == null ? new Manifest().getMainAttributes()
                    : new Manifest(new ByteArrayInputStream(manifestBytes)).getMainAttributes();
            byte[] toml = archive.get(TOML);
            var ownIds = new LinkedHashMap<String, String>();
            var ownDependencies = new ArrayList<Dependency>();
            String fileType = attributes.getValue("FMLModType");
            if (toml == null) {
                String type = attributes.getValue("FMLModType");
                if (!Set.of("GAMELIBRARY", "LIBRARY").contains(type == null ? "" : type)
                        && !(depth > 0 && type == null && archive.get("fabric.mod.json") == null
                                && archive.get("quilt.mod.json") == null && archive.get("META-INF/mods.toml") == null)) {
                    throw failure("Arquivo sem metadados NeoForge reconhecidos: " + source);
                }
            } else {
                var config = new TomlParser().parse(new StringReader(new String(toml, StandardCharsets.UTF_8)));
                String loader = string(config, "modLoader", null);
                String loaderRange = string(config, "loaderVersion", null);
                if (loader == null || !Set.of("javafml", "lowcodefml").contains(loader)) {
                    throw failure("Loader do arquivo não suportado: " + source);
                }
                if (!inRange(loaderRange, BuildPlatform.FML_VERSION)) {
                    throw failure("Versão do loader de linguagem incompatível: " + source);
                }
                var modEntries = configs(config, "mods");
                if (modEntries.isEmpty()) throw failure("Arquivo sem IDs de mod: " + source);
                for (var mod : modEntries) {
                    String id = string(mod, "modId", null);
                    String version = string(mod, "version", null);
                    if ("${file.jarVersion}".equals(version)) version = attributes.getValue("Implementation-Version");
                    validateIdentity(id, version);
                    if (ownIds.putIfAbsent(id, version) != null) throw failure("ID duplicado no arquivo: " + id);
                    var features = config.getOptional(List.of("features", id));
                    if (features.isPresent()) {
                        if (!(features.get() instanceof UnmodifiableConfig values)) throw failure("Features inválidas");
                        for (String feature : values.valueMap().keySet()) {
                            if (!feature.equals("javaVersion") || !inRange(string(values, feature, null), BuildPlatform.JAVA_VERSION)) {
                                throw failure("Recurso do loader não verificável: " + feature);
                            }
                        }
                    }
                }
                Object dependencyTable = config.get("dependencies");
                if (dependencyTable != null) {
                    if (!(dependencyTable instanceof UnmodifiableConfig table)) throw failure("Dependências inválidas");
                    for (String owner : table.valueMap().keySet()) {
                        // FML reads dependency lists via each declared mod ID; unrelated TOML
                        // tables are not applied to that physical mod (e.g. compatibility stubs).
                        if (!ownIds.containsKey(owner)) continue;
                        for (var dependency : configs(table, owner)) {
                            String id = string(dependency, "modId", null);
                            String type = string(dependency, "type", "required").toLowerCase(Locale.ROOT);
                            String dependencySide = string(dependency, "side", "BOTH");
                            String ordering = string(dependency, "ordering", "NONE");
                            if (id == null || !id.matches("[a-z][a-z0-9_-]{1,63}")
                                    || !Set.of("required", "optional", "incompatible", "discouraged").contains(type)
                                    || !Set.of("CLIENT", "SERVER", "BOTH").contains(dependencySide)
                                    || !Set.of("NONE", "BEFORE", "AFTER").contains(ordering)) {
                                throw failure("Declaração de dependência não suportada");
                            }
                            String range = string(dependency, "versionRange", "[0,)");
                            range(range);
                            ownDependencies.add(new Dependency(owner, id, type, range, dependencySide, ordering));
                            if (ownDependencies.size() > 8192) throw failure("Dependências demais no lote");
                        }
                    }
                }
            }
            // A LIBRARY container may include a TOML stub for a mod discovered in its
            // embedded JAR. The stub is not an active mod in the game layer.
            if ("LIBRARY".equals(fileType) || "GAMELIBRARY".equals(fileType)) {
                ownIds.clear();
                ownDependencies.clear();
            } else if (fileType != null && !"MOD".equals(fileType)) {
                throw failure("Tipo de arquivo NeoForge desconhecido: " + fileType);
            }
            var parsed = new Parsed(rootPath, source, java.util.Collections.unmodifiableMap(new LinkedHashMap<>(ownIds)), List.copyOf(ownDependencies));
            parseEmbedded(archive, rootPath, source, depth);
            return parsed;
        }

        void parseEmbedded(Archive archive, Path rootPath, String source, int depth) throws IOException {
            byte[] jarjar = archive.get(JARJAR);
            if (jarjar == null) return;
            var root = JsonParser.parseString(new String(jarjar, StandardCharsets.UTF_8)).getAsJsonObject();
            var children = root.getAsJsonArray("jars");
            if (children == null || children.size() > 128) throw failure("Índice de arquivos embutidos inválido");
            var childDeclarations = new HashSet<String>();
            for (var element : children) {
                JsonObject child = element.getAsJsonObject();
                String path = child.get("path").getAsString();
                if (!safeEmbeddedPath(path)) throw failure("Caminho embutido inválido");
                var identifier = child.getAsJsonObject("identifier");
                String group = identifier.get("group").getAsString();
                String artifact = identifier.get("artifact").getAsString();
                String coordinate = group + ":" + artifact;
                if (!group.matches("[A-Za-z0-9._+-]{0,128}") || !artifact.matches("[A-Za-z0-9._+-]{1,128}")
                        || coordinate.length() > 256 || !childDeclarations.add(coordinate + "\0" + path))
                    throw failure("Identificador embutido repetido ou longo demais");
                byte[] bytes = archive.get(path);
                if (bytes == null) throw failure("Dependência embutida ausente: " + path);
                String hash = hash(bytes);
                String cacheKey = rootPath.toString() + ":" + hash;
                if (requestedCoordinates != null && !requestedCoordinates.contains(coordinate)) {
                    // An unaffected container can still hold an affected descendant.
                    // Traverse its index without interpreting the container's metadata.
                    if (depth + 1 > 4 || ++jars > 1024) throw failure("Excesso de arquivos embutidos");
                    if (traversedIndices.add(cacheKey)) {
                        var nested = nested(bytes);
                        parseEmbedded(nested::get, rootPath, source + "!/" + path, depth + 1);
                    }
                    continue;
                }
                var version = child.getAsJsonObject("version");
                String actual = version.get("artifactVersion").getAsString();
                String constraint = version.get("range").getAsString();
                if (!inRange(constraint, actual)) throw failure("Versão embutida fora da faixa");
                // Inspect each distinct nested archive once, but retain every requesting range.
                // Repeated hashes from other roots must still record the correct physical provenance.
                Parsed content = nestedByHash.get(cacheKey);
                if (content == null) {
                    var nested = nested(bytes);
                    content = parse(nested::get, rootPath, source + "!/" + path, depth + 1);
                    nestedByHash.put(cacheKey, content);
                }
                embedded.computeIfAbsent(coordinate, ignored -> new ArrayList<>())
                        .add(new Embedded(hash, actual, constraint, content));
            }
        }

        Map<String, Embedded> selectEmbedded() throws IOException {
            var result = new LinkedHashMap<String, Embedded>();
            for (var entry : embedded.entrySet()) {
                var eligible = new LinkedHashMap<String, Embedded>();
                for (var candidate : entry.getValue()) {
                    boolean fits = true;
                    for (var request : entry.getValue()) {
                        if (!inRange(request.constraint(), candidate.version())) { fits = false; break; }
                    }
                    if (fits) eligible.putIfAbsent(candidate.hash() + ":" + candidate.version(), candidate);
                }
                if (eligible.size() != 1) throw failure("Versões embutidas concorrentes exigem revisão manual: " + entry.getKey());
                result.put(entry.getKey(), eligible.values().iterator().next());
            }
            return result;
        }

        void resolve() throws IOException {
            var origins = new HashMap<String, Set<Path>>();
            var direct = new HashMap<List<String>, Parsed>();
            // Independent top-level duplicate IDs remain an error.
            for (var root : roots) {
                include(root, origins);
                if (!root.mods().isEmpty()) direct.put(List.copyOf(root.mods().keySet()), root);
            }
            var selected = new HashMap<List<String>, Embedded>();
            for (var entry : selectEmbedded().entrySet()) {
                var candidates = embedded.get(entry.getKey());
                // FML 4 JarJar chooses a candidate satisfying every requested range. Do not
                // guess its choice if multiple different byte sequences are eligible.
                var choice = entry.getValue();
                var parsed = choice.content();
                if (additive) {
                    var old = preserved.get(entry.getKey());
                    if (old != null && (!old.hash().equals(choice.hash()) || !old.version().equals(choice.version()))) {
                        throw failure("A adição substituiria uma biblioteca embutida carregada: " + entry.getKey());
                    }
                    if (!parsed.mods().isEmpty() && preservedDirect.contains(parsed.mods().keySet())) continue;
                    if (old != null) {
                        if (!parsed.mods().entrySet().stream().allMatch(mod -> mod.getValue().equals(mods.get(mod.getKey())))) {
                            throw failure("A seleção embutida original não corresponde ao inventário carregado");
                        }
                        continue;
                    }
                }
                if (parsed.mods().isEmpty()) continue;
                // JarJar gives the direct source priority when its complete mod identity
                // matches the selected embedded source. A partial overlap still fails.
                var directCopy = direct.get(List.copyOf(parsed.mods().keySet()));
                if (directCopy != null) {
                    if (downloaded.contains(directCopy.root()) && candidates.stream().anyMatch(candidate ->
                            !downloaded.contains(candidate.content().root()))) {
                        throw failure("O download substituiria um mod embutido preservado");
                    }
                    continue;
                }
                var prior = selected.putIfAbsent(List.copyOf(parsed.mods().keySet()), choice);
                if (prior != null) {
                    if (!prior.hash().equals(choice.hash())) throw failure("Mods embutidos concorrentes: " + parsed.mods().keySet());
                } else include(parsed, origins);
                // The same selected bytes can be present in multiple physical owners.
                for (var candidate : candidates) if (candidate.hash().equals(choice.hash()) && candidate.version().equals(choice.version())) {
                    for (String id : parsed.mods().keySet()) origins.get(id).add(candidate.content().root());
                }
            }
            for (var file : expectedFiles) for (var requirement : file.expected().entrySet()) {
                if (!requirement.getValue().equals(mods.get(requirement.getKey()))
                        || !origins.getOrDefault(requirement.getKey(), Set.of()).equals(Set.of(file.file()))) {
                    throw failure("Arquivo não fornece a versão exigida de " + requirement.getKey());
                }
            }
        }

        void include(Parsed parsed, Map<String, Set<Path>> origins) throws IOException {
            for (var entry : parsed.mods().entrySet()) {
                add(entry.getKey(), entry.getValue(), parsed.source());
                origins.computeIfAbsent(entry.getKey(), ignored -> new HashSet<>()).add(parsed.root());
            }
            dependencies.addAll(parsed.dependencies());
            if (dependencies.size() > 8192) throw failure("Dependências demais no lote");
        }

        Map<String, byte[]> nested(byte[] bytes) throws IOException {
            var data = new HashMap<String, byte[]>();
            var names = new HashSet<String>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    String name = entry.getName();
                    if (!names.add(name) || names.size() > 30000) throw failure("ZIP embutido inválido");
                    boolean keep = name.equals(TOML) || name.equals(JARJAR) || name.equals(MANIFEST)
                            || name.equals("fabric.mod.json") || name.equals("quilt.mod.json")
                            || name.equals("META-INF/mods.toml") || name.equals("META-INF/coremods.json")
                            || additive && name.startsWith("META-INF/services/") && !entry.isDirectory()
                            || name.endsWith(".jar");
                    if (keep) data.put(name, bounded(zip, name.endsWith(".jar") ? MAX_NESTED_JAR : MAX_METADATA));
                    else discard(zip);
                }
            }
            if (names.isEmpty()) throw failure("ZIP embutido vazio ou inválido");
            if (additive) checkAddition(names, data::get);
            return data;
        }

        void checkAddition(Set<String> names, Archive archive) throws IOException {
            if (!names.contains(TOML) || names.contains("fabric.mod.json") || names.contains("quilt.mod.json")
                    || names.contains("META-INF/coremods.json")) {
                throw failure("Uma adição altera a descoberta de mods; revisão manual necessária.");
            }
            var indexed = new HashSet<String>();
            byte[] index = archive.get(JARJAR);
            if (index != null) {
                var children = JsonParser.parseString(new String(index, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("jars");
                if (children == null || children.size() > 128) throw failure("Índice embutido inválido");
                for (var child : children) indexed.add(child.getAsJsonObject().get("path").getAsString());
            }
            for (String name : names) {
                if (name.toLowerCase(Locale.ROOT).endsWith(".jar") && !indexed.contains(name)) {
                    throw failure("Arquivo embutido não declarado: " + name);
                }
                if (!name.startsWith("META-INF/services/") || name.endsWith("/")) continue;
                String service = name.substring("META-INF/services/".length());
                // A self-contained mod SPI does not participate in FML discovery.
                // Loader, language-provider and transformer services remain external
                // to the archive, or use one of these reserved namespaces.
                if (!className(service) || reservedService(service) || !names.contains(service.replace('.', '/') + ".class")) {
                    throw failure("Serviço de descoberta não suportado: " + service);
                }
                byte[] providers = archive.get(name);
                if (providers == null) throw failure("Declaração de serviço ausente");
                boolean found = false;
                for (String line : new String(providers, StandardCharsets.UTF_8).split("\\R")) {
                    String provider = line.split("#", 2)[0].strip();
                    if (provider.isEmpty()) continue;
                    if (!className(provider) || reservedService(provider) || !names.contains(provider.replace('.', '/') + ".class")) {
                        throw failure("Provedor de serviço externo ou inválido");
                    }
                    found = true;
                }
                if (!found) throw failure("Serviço sem provedor");
            }
        }

        byte[] bounded(InputStream stream, int limit) throws IOException {
            var result = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) != -1;) {
                read += count;
                if (result.size() + count > limit || read > MAX_READ) throw failure("Metadados excedem o limite de leitura");
                if (Thread.currentThread().isInterrupted()) throw failure("Verificação cancelada");
                result.write(buffer, 0, count);
            }
            return result.toByteArray();
        }

        void discard(InputStream stream) throws IOException {
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) != -1;) {
                read += count;
                if (read > MAX_READ) throw failure("Arquivo embutido excede o limite de leitura");
                if (Thread.currentThread().isInterrupted()) throw failure("Verificação cancelada");
            }
        }

        void check() throws IOException {
            var order = new HashMap<String, Set<String>>();
            for (var dependency : dependencies) {
                if (!dependency.side().equals("BOTH") && !dependency.side().equals(side)) continue;
                String present = mods.get(dependency.id());
                boolean inside = present != null && inRange(dependency.range(), present);
                if (dependency.type().equals("required") && !inside || dependency.type().equals("optional") && present != null && !inside) {
                    throw new DependencyConflict(dependency, dependency.owner() + " exige " + dependency.id() + " " + dependency.range());
                }
                if (dependency.type().equals("incompatible") && inside) {
                    throw new DependencyConflict(dependency, dependency.owner() + " é incompatível com " + dependency.id() + " " + present);
                }
                if (inside && !dependency.type().equals("incompatible") && !dependency.type().equals("discouraged")
                        && !dependency.ordering().equals("NONE")) {
                    String from = dependency.ordering().equals("BEFORE") ? dependency.owner() : dependency.id();
                    String to = dependency.ordering().equals("BEFORE") ? dependency.id() : dependency.owner();
                    order.computeIfAbsent(from, ignored -> new HashSet<>()).add(to);
                }
            }
            var incoming = new HashMap<String, Integer>();
            for (String id : mods.keySet()) incoming.put(id, 0);
            for (var targets : order.values()) for (String id : targets) incoming.merge(id, 1, Integer::sum);
            var ready = new ArrayDeque<String>();
            incoming.forEach((id, count) -> { if (count == 0) ready.add(id); });
            int visited = 0;
            while (!ready.isEmpty()) {
                String id = ready.remove();
                visited++;
                for (String target : order.getOrDefault(id, Set.of())) {
                    if (incoming.compute(target, (ignored, count) -> count - 1) == 0) ready.add(target);
                }
            }
            if (visited != mods.size()) throw failure("Ciclo na ordem de carregamento dos mods");
        }
    }

    private static boolean safeEmbeddedPath(String path) {
        if (path == null || path.length() > 512 || !path.matches("META-INF/(jarjar|jars)/[A-Za-z0-9._+/-]+\\.jar")) return false;
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.endsWith(".")) return false;
        }
        return true;
    }

    private static boolean className(String name) {
        return name.length() <= 512 && name.matches("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+");
    }

    private static boolean reservedService(String name) {
        return List.of("java.", "javax.", "jdk.", "sun.", "cpw.mods.", "net.neoforged.",
                "net.minecraftforge.", "org.spongepowered.", "org.objectweb.asm.", "com.mojang.")
                .stream().anyMatch(name::startsWith);
    }

    private static List<? extends UnmodifiableConfig> configs(UnmodifiableConfig config, String key) throws IOException {
        Object value = config.get(List.of(key));
        if (value == null) return List.of();
        if (!(value instanceof List<?> list) || list.size() > 512) throw failure("Lista TOML inválida");
        var result = new ArrayList<UnmodifiableConfig>();
        for (Object item : list) {
            if (!(item instanceof UnmodifiableConfig entry)) throw failure("Entrada TOML inválida");
            result.add(entry);
        }
        return result;
    }

    private static String string(UnmodifiableConfig config, String key, String fallback) throws IOException {
        Object value = config.get(List.of(key));
        if (value == null) return fallback;
        if (!(value instanceof String text) || text.length() > 512) throw failure("Campo TOML inválido: " + key);
        return text;
    }

    private static VersionRange range(String text) throws IOException {
        if (text == null || text.isBlank() || text.length() > 512) throw failure("Faixa de versões ausente ou inválida");
        try { return VersionRange.createFromVersionSpec(text); }
        catch (InvalidVersionSpecificationException exception) { throw new IOException("Faixa de versões inválida", exception); }
    }

    @Override public boolean matches(String spec, String version) throws IOException {
        return inRange(spec, version);
    }

    private static boolean inRange(String spec, String version) throws IOException {
        if ("*".equals(spec)) return version != null;
        var range = range(spec);
        var actual = new DefaultArtifactVersion(version);
        // FML 4 accepts Maven's unbounded restriction for a bare recommended
        // version, including a generated placeholder. The exact requested mod
        // version is checked separately against the downloaded file.
        return range.containsVersion(actual);
    }

    private static String hash(byte[] bytes) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes)); }
        catch (NoSuchAlgorithmException exception) { throw new AssertionError(exception); }
    }

    @FunctionalInterface private interface Archive { byte[] get(String name) throws IOException; }
    private static IOException failure(String message) { return new IOException(message); }
}
