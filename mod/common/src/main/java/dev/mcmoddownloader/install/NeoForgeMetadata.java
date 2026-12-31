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
import java.util.Map;
import java.util.Set;
import java.util.jar.Manifest;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;

/** Bounded static validation for the supported NeoForge client. No classes are loaded from a mod. */
final class NeoForgeMetadata implements Metadata.Reader {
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
            for (var entry : downloads.entrySet()) {
                var provided = context.file(entry.getKey(), entry.getValue());
                if (identities.containsKey(entry.getKey())) {
                    if (provided.isEmpty() || !provided.containsAll(identities.get(entry.getKey()))) {
                        throw failure("O arquivo selecionado não preserva os IDs dos mods substituídos");
                    }
                }
            }
            context.check();
            return Map.copyOf(context.mods);
        } catch (RuntimeException exception) {
            throw new IOException("Metadados do mod inválidos ou não suportados", exception);
        }
    }

    private record Embedded(String hash, String version) {}

    private static final class Context {
        final String side;
        final Map<String, String> mods = new LinkedHashMap<>();
        final List<Dependency> dependencies = new ArrayList<>();
        final Map<String, Embedded> embedded = new HashMap<>();
        final Set<Path> files = new HashSet<>();
        int jars;
        long read;

        Context(String side) { this.side = side; }

        void add(String id, String version, String source) throws IOException {
            if (id == null || !id.matches("[a-z][a-z0-9_]{1,63}") || version == null
                    || !version.matches("[A-Za-z0-9][A-Za-z0-9._+~-]{0,127}")) {
                throw failure("ID ou versão interna inválida");
            }
            if (mods.putIfAbsent(id, version) != null) throw failure("Mod duplicado no lote: " + id);
            if (mods.size() > 2048) throw failure("IDs demais no lote");
        }

        Set<String> file(Path path, Map<String, String> expected) throws IOException {
            if (path == null || expected == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    || !files.add(path.toRealPath())) throw failure("Arquivo de mod inválido ou repetido");
            var before = new HashSet<>(mods.keySet());
            Set<String> direct;
            try (var zip = new ZipFile(path.toFile())) {
                if (zip.size() > 30000) throw failure("Arquivo contém entradas demais");
                var names = new HashSet<String>();
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    if (!names.add(entries.nextElement().getName())) throw failure("Entradas ZIP duplicadas");
                }
                direct = parse(name -> {
                    var entry = zip.getEntry(name);
                    if (entry == null) return null;
                    try (var stream = zip.getInputStream(entry)) {
                        return bounded(stream, name.endsWith(".jar") ? MAX_NESTED_JAR : MAX_METADATA);
                    }
                }, path.getFileName().toString(), 0);
            }
            for (var requirement : expected.entrySet()) {
                if (before.contains(requirement.getKey()) || !requirement.getValue().equals(mods.get(requirement.getKey()))) {
                    throw failure("Arquivo não fornece a versão exigida de " + requirement.getKey());
                }
            }
            return direct;
        }

        Set<String> parse(Archive archive, String source, int depth) throws IOException {
            if (depth > 4 || ++jars > 256) throw failure("Excesso de arquivos embutidos");
            byte[] manifestBytes = archive.get(MANIFEST);
            var attributes = manifestBytes == null ? new Manifest().getMainAttributes()
                    : new Manifest(new ByteArrayInputStream(manifestBytes)).getMainAttributes();
            byte[] toml = archive.get(TOML);
            var ownIds = new HashSet<String>();
            if (toml == null) {
                String type = attributes.getValue("FMLModType");
                if (!Set.of("GAMELIBRARY", "LIBRARY").contains(type == null ? "" : type)) {
                    throw failure("Arquivo sem metadados NeoForge reconhecidos: " + source);
                }
            } else {
                var config = new TomlParser().parse(new StringReader(new String(toml, StandardCharsets.UTF_8)));
                String loader = string(config, "modLoader", null);
                String loaderRange = string(config, "loaderVersion", null);
                boolean modern = BuildPlatform.FML_VERSION.equals("11");
                if (loader == null ? !modern || loaderRange != null : !Set.of("javafml", "lowcodefml").contains(loader)) {
                    throw failure("Loader do arquivo não suportado: " + source);
                }
                // FML 11 treats legacy lowcode as automatic, but still parses any declared range.
                if (modern && "lowcodefml".equals(loader)) {
                    if (loaderRange != null) range(loaderRange);
                } else if (!(modern && (loaderRange == null || "*".equals(loaderRange)))
                        && !inRange(loaderRange, BuildPlatform.FML_VERSION)) {
                    throw failure("Versão do loader de linguagem incompatível: " + source);
                }
                var modEntries = configs(config, "mods");
                if (modEntries.isEmpty()) throw failure("Arquivo sem IDs de mod: " + source);
                for (var mod : modEntries) {
                    String id = string(mod, "modId", null);
                    String version = string(mod, "version", null);
                    if ("${file.jarVersion}".equals(version)) version = attributes.getValue("Implementation-Version");
                    add(id, version, source);
                    ownIds.add(id);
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
                        if (!ownIds.contains(owner)) throw failure("Dependência declarada para ID ausente");
                        for (var dependency : configs(table, owner)) {
                            String id = string(dependency, "modId", null);
                            String type = string(dependency, "type", "required");
                            String dependencySide = string(dependency, "side", "BOTH");
                            String ordering = string(dependency, "ordering", "NONE");
                            if (id == null || !id.matches("[a-z][a-z0-9_]{1,63}")
                                    || !Set.of("required", "optional", "incompatible", "discouraged").contains(type)
                                    || !Set.of("CLIENT", "SERVER", "BOTH").contains(dependencySide)
                                    || !Set.of("NONE", "BEFORE", "AFTER").contains(ordering)) {
                                throw failure("Declaração de dependência não suportada");
                            }
                            String range = string(dependency, "versionRange", "[0,)");
                            range(range);
                            dependencies.add(new Dependency(owner, id, type, range, dependencySide, ordering));
                            if (dependencies.size() > 8192) throw failure("Dependências demais no lote");
                        }
                    }
                }
            }
            byte[] jarjar = archive.get(JARJAR);
            if (jarjar == null) return ownIds;
            var root = JsonParser.parseString(new String(jarjar, StandardCharsets.UTF_8)).getAsJsonObject();
            var children = root.getAsJsonArray("jars");
            if (children == null || children.size() > 128) throw failure("Índice de arquivos embutidos inválido");
            var childPaths = new HashSet<String>();
            for (var element : children) {
                JsonObject child = element.getAsJsonObject();
                String path = child.get("path").getAsString();
                if (!path.matches("META-INF/jarjar/[A-Za-z0-9._+/-]+\\.jar") || path.contains("..")
                        || path.contains("//") || !childPaths.add(path)) throw failure("Caminho embutido inválido");
                var identifier = child.getAsJsonObject("identifier");
                String coordinate = identifier.get("group").getAsString() + ":" + identifier.get("artifact").getAsString();
                if (coordinate.length() > 256) throw failure("Identificador embutido longo demais");
                var version = child.getAsJsonObject("version");
                String actual = version.get("artifactVersion").getAsString();
                if (!inRange(version.get("range").getAsString(), actual)) throw failure("Versão embutida fora da faixa");
                byte[] bytes = archive.get(path);
                if (bytes == null) throw failure("Dependência embutida ausente: " + path);
                String hash = hash(bytes);
                var existing = embedded.putIfAbsent(coordinate, new Embedded(hash, actual));
                if (existing != null) {
                    if (!existing.hash.equals(hash) || !existing.version.equals(actual)) {
                        throw failure("Versões embutidas concorrentes exigem revisão manual: " + coordinate);
                    }
                    continue;
                }
                var nested = nested(bytes);
                parse(nested::get, source + "!/" + path, depth + 1);
            }
            return ownIds;
        }

        Map<String, byte[]> nested(byte[] bytes) throws IOException {
            var data = new HashMap<String, byte[]>();
            var names = new HashSet<String>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    String name = entry.getName();
                    if (!names.add(name) || names.size() > 30000) throw failure("ZIP embutido inválido");
                    boolean keep = name.equals(TOML) || name.equals(JARJAR) || name.equals(MANIFEST) || name.endsWith(".jar");
                    if (keep) data.put(name, bounded(zip, name.endsWith(".jar") ? MAX_NESTED_JAR : MAX_METADATA));
                    else discard(zip);
                }
            }
            return data;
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
        if (text == null || text.length() > 512) throw failure("Faixa de versões ausente ou inválida");
        try { return VersionRange.createFromVersionSpec(text); }
        catch (InvalidVersionSpecificationException exception) { throw new IOException("Faixa de versões inválida", exception); }
    }

    @Override public boolean matches(String spec, String version) throws IOException {
        return inRange(spec, version);
    }

    private static boolean inRange(String spec, String version) throws IOException {
        var range = range(spec);
        var actual = new DefaultArtifactVersion(version);
        return range.hasRestrictions() ? range.containsVersion(actual)
                : range.getRecommendedVersion() != null && range.getRecommendedVersion().compareTo(actual) == 0;
    }

    private static String hash(byte[] bytes) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes)); }
        catch (NoSuchAlgorithmException exception) { throw new AssertionError(exception); }
    }

    @FunctionalInterface private interface Archive { byte[] get(String name) throws IOException; }
    private static IOException failure(String message) { return new IOException(message); }
}
