package dev.mcmoddownloader.install;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.mcmoddownloader.install.Metadata.Contents;
import dev.mcmoddownloader.install.Metadata.Dependency;
import dev.mcmoddownloader.install.Metadata.DependencyConflict;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;

/** Bounded Fabric schema 1 inspection without loading downloaded classes. */
final class FabricMetadata implements Metadata.Reader {
    private static final String METADATA = "fabric.mod.json";
    private static final int MAX_METADATA = 1024 * 1024;
    private static final int MAX_NESTED_JAR = 64 * 1024 * 1024;
    private static final long MAX_READ = 512L * 1024 * 1024;

    @Override public Contents inspect(Path file) throws IOException {
        var context = new Context(null);
        try {
            var direct = context.file(file, Map.of(), true);
            return new Contents(Map.copyOf(context.mods), Set.copyOf(direct), List.copyOf(context.dependencies));
        } catch (RuntimeException exception) {
            throw new IOException("Metadados Fabric inválidos ou não suportados", exception);
        }
    }

    @Override public boolean matches(String spec, String version) throws IOException {
        var actual = version(version);
        for (var predicate : predicates(spec)) if (predicate.test(actual)) return true;
        return false;
    }

    @Override public Map<String, String> verify(Map<Path, Map<String, String>> downloads,
            List<Path> retained, Map<String, String> platform, String side, Map<Path, Set<String>> identities) throws IOException {
        if (downloads == null || retained == null || platform == null || identities == null
                || !Set.of("CLIENT", "SERVER").contains(side) || downloads.size() + retained.size() > 512) {
            throw failure("Lote de metadados Fabric inválido");
        }
        var context = new Context(side);
        try {
            for (var entry : platform.entrySet()) context.add(entry.getKey(), entry.getValue());
            for (var path : retained) context.file(path, Map.of(), false);
            for (var entry : downloads.entrySet()) {
                var direct = context.file(entry.getKey(), entry.getValue(), true);
                if (identities.containsKey(entry.getKey()) && !direct.containsAll(identities.get(entry.getKey()))) {
                    throw failure("O arquivo selecionado não preserva os IDs dos mods substituídos");
                }
            }
            context.check();
            // provides participates in dependency resolution, never in the predicted physical inventory.
            context.aliases.forEach(context.mods::remove);
            return Map.copyOf(context.mods);
        } catch (RuntimeException exception) {
            throw new IOException("Metadados Fabric inválidos ou não suportados", exception);
        }
    }

    private static final class Context {
        final String side;
        final Map<String, String> mods = new LinkedHashMap<>();
        final List<Dependency> dependencies = new ArrayList<>();
        final Set<Path> files = new HashSet<>();
        final Set<String> embedded = new HashSet<>();
        final Set<String> aliases = new HashSet<>();
        long read;
        int jars;

        Context(String side) { this.side = side; }

        void add(String id, String value) throws IOException {
            if (id == null || !id.matches("[a-z][a-z0-9_-]{1,63}")) throw failure("ID Fabric inválido");
            version(value);
            if (mods.putIfAbsent(id, value) != null) throw failure("Mod Fabric duplicado no lote: " + id);
            if (mods.size() > 2048) throw failure("IDs demais no lote");
        }

        Set<String> file(Path path, Map<String, String> expected, boolean requireActive) throws IOException {
            if (path == null || expected == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                    || !files.add(path.toRealPath())) throw failure("Arquivo de mod inválido ou repetido");
            var previous = new HashSet<>(mods.keySet());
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
                    if (entry == null || entry.isDirectory()) return null;
                    try (var stream = zip.getInputStream(entry)) {
                        return bounded(stream, name.endsWith(".jar") ? MAX_NESTED_JAR : MAX_METADATA);
                    }
                }, 0);
            }
            if (requireActive && direct.isEmpty()) throw failure("Arquivo Fabric incompatível com o ambiente");
            for (var entry : expected.entrySet()) {
                if (previous.contains(entry.getKey()) || aliases.contains(entry.getKey())
                        || !entry.getValue().equals(mods.get(entry.getKey()))) {
                    throw failure("Arquivo não fornece a versão exigida de " + entry.getKey());
                }
            }
            return direct;
        }

        Set<String> parse(Archive archive, int depth) throws IOException {
            if (depth > 4 || ++jars > 256) throw failure("Excesso de arquivos Fabric embutidos");
            byte[] metadata = archive.get(METADATA);
            if (metadata == null) throw failure("Arquivo sem fabric.mod.json");
            JsonElement document = json(metadata);
            if (!document.isJsonObject()) throw failure("Metadados Fabric devem ser um objeto");
            var root = document.getAsJsonObject();
            var schema = root.get("schemaVersion");
            if (schema == null || !schema.isJsonPrimitive() || !schema.getAsJsonPrimitive().isNumber()
                    || !schema.getAsString().equals("1")) throw failure("Schema Fabric não suportado");
            String id = string(root.get("id"));
            if (!id.matches("[a-z][a-z0-9_-]{1,63}")) throw failure("ID Fabric inválido");
            String value = string(root.get("version"));
            version(value);
            String environment = root.has("environment") ? string(root.get("environment")) : "*";
            if (!Set.of("*", "client", "server").contains(environment)) throw failure("Ambiente Fabric inválido");
            boolean active = side == null || environment.equals("*") || environment.equals(side.toLowerCase(java.util.Locale.ROOT));
            if (!active) return Set.of();
            add(id, value);
            if (root.has("provides")) {
                for (var alias : array(root.get("provides"), 128)) {
                    String provided = string(alias);
                    add(provided, value);
                    aliases.add(provided);
                }
            }
            for (String table : List.of("depends", "recommends", "suggests", "breaks", "conflicts")) {
                if (!root.has(table)) continue;
                if (!root.get(table).isJsonObject() || root.getAsJsonObject(table).size() > 512) throw failure("Dependências Fabric inválidas");
                for (var entry : root.getAsJsonObject(table).entrySet()) {
                    if (!entry.getKey().matches("[a-z][a-z0-9_-]{1,63}")) throw failure("ID de dependência Fabric inválido");
                    String range = range(entry.getValue());
                    predicates(range);
                    String type = switch (table) {
                        case "depends" -> "required";
                        case "breaks" -> "incompatible";
                        case "conflicts" -> "discouraged";
                        default -> "optional";
                    };
                    dependencies.add(new Dependency(id, entry.getKey(), type, range, "BOTH", "NONE"));
                    if (dependencies.size() > 8192) throw failure("Dependências demais no lote");
                }
            }
            if (root.has("jars")) {
                var paths = new HashSet<String>();
                for (var child : array(root.get("jars"), 128)) {
                    if (!child.isJsonObject()) throw failure("Declaração de JAR embutido inválida");
                    String path = string(child.getAsJsonObject().get("file"));
                    if (!path.matches("[A-Za-z0-9_+.-]+(?:/[A-Za-z0-9_+.-]+)*\\.jar") || path.contains("..")
                            || List.of(path.split("/")).contains(".")
                            || !paths.add(path)) throw failure("Caminho de JAR Fabric embutido inválido");
                    byte[] bytes = archive.get(path);
                    if (bytes == null) throw failure("JAR Fabric embutido ausente");
                    if (embedded.add(hash(bytes))) {
                        var data = nested(bytes);
                        parse(data::get, depth + 1);
                    }
                }
            }
            return Set.of(id);
        }

        Map<String, byte[]> nested(byte[] bytes) throws IOException {
            var names = new HashSet<String>();
            var data = new HashMap<String, byte[]>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    String name = entry.getName();
                    if (!names.add(name) || names.size() > 30000) throw failure("ZIP Fabric embutido inválido");
                    if (name.equals(METADATA) || name.endsWith(".jar")) {
                        data.put(name, bounded(zip, name.endsWith(".jar") ? MAX_NESTED_JAR : MAX_METADATA));
                    } else discard(zip);
                }
            }
            return data;
        }

        byte[] bounded(InputStream stream, int limit) throws IOException {
            var result = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) != -1;) {
                read += count;
                if (result.size() + count > limit || read > MAX_READ) throw failure("Metadados Fabric excedem o limite de leitura");
                if (Thread.currentThread().isInterrupted()) throw failure("Verificação cancelada");
                result.write(buffer, 0, count);
            }
            return result.toByteArray();
        }

        void discard(InputStream stream) throws IOException {
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) != -1;) {
                read += count;
                if (read > MAX_READ) throw failure("JAR Fabric embutido excede o limite de leitura");
                if (Thread.currentThread().isInterrupted()) throw failure("Verificação cancelada");
            }
        }

        void check() throws IOException {
            var reader = new FabricMetadata();
            for (var dependency : dependencies) {
                String present = mods.get(dependency.id());
                boolean inside = present != null && reader.matches(dependency.range(), present);
                if (dependency.type().equals("required") && !inside) {
                    throw new DependencyConflict(dependency, dependency.owner() + " exige " + dependency.id() + " " + dependency.range());
                }
                if (dependency.type().equals("incompatible") && inside) {
                    throw new DependencyConflict(dependency, dependency.owner() + " é incompatível com " + dependency.id() + " " + present);
                }
            }
        }
    }

    private static String range(JsonElement element) throws IOException {
        if (element != null && element.isJsonPrimitive()) return string(element);
        var ranges = array(element, 128);
        if (ranges.isEmpty()) throw failure("Lista de versões Fabric vazia");
        for (var item : ranges) string(item);
        return ranges.toString();
    }

    private static List<VersionPredicate> predicates(String spec) throws IOException {
        if (spec == null || spec.length() > 65536) throw failure("Predicado Fabric inválido");
        var texts = new ArrayList<String>();
        if (spec.startsWith("[")) {
            for (var item : array(json(spec.getBytes(StandardCharsets.UTF_8)), 128)) texts.add(string(item));
        } else texts.add(spec);
        if (texts.isEmpty()) throw failure("Predicado Fabric vazio");
        try {
            var result = new ArrayList<VersionPredicate>();
            for (String text : texts) {
                if (text.isBlank() || text.length() > 512) throw failure("Predicado Fabric inválido");
                result.add(VersionPredicate.parse(text));
            }
            return result;
        } catch (VersionParsingException exception) {
            throw new IOException("Predicado Fabric inválido", exception);
        }
    }

    private static Version version(String value) throws IOException {
        if (value == null || value.isBlank() || value.length() > 128 || value.codePoints().anyMatch(Character::isISOControl)) {
            throw failure("Versão Fabric inválida");
        }
        try { return Version.parse(value); }
        catch (VersionParsingException exception) { throw new IOException("Versão Fabric inválida", exception); }
    }

    private static JsonArray array(JsonElement element, int limit) throws IOException {
        if (element == null || !element.isJsonArray() || element.getAsJsonArray().size() > limit) throw failure("Lista Fabric inválida");
        return element.getAsJsonArray();
    }

    private static String string(JsonElement element) throws IOException {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()
                || element.getAsString().length() > 512) throw failure("Campo Fabric inválido");
        return element.getAsString();
    }

    private static JsonElement json(byte[] bytes) throws IOException {
        var decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        try (var reader = new JsonReader(new InputStreamReader(new ByteArrayInputStream(bytes), decoder))) {
            reader.setLenient(false);
            var result = value(reader, 0, new int[]{0});
            if (reader.peek() != JsonToken.END_DOCUMENT) throw failure("Conteúdo extra após JSON Fabric");
            return result;
        }
    }

    private static JsonElement value(JsonReader reader, int depth, int[] count) throws IOException {
        if (depth > 64 || ++count[0] > 16384) throw failure("JSON Fabric excede os limites");
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                var result = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (result.has(name)) throw failure("Chave JSON Fabric duplicada");
                    result.add(name, value(reader, depth + 1, count));
                }
                reader.endObject();
                yield result;
            }
            case BEGIN_ARRAY -> {
                var result = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) result.add(value(reader, depth + 1, count));
                reader.endArray();
                yield result;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new java.math.BigDecimal(reader.nextString()));
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> { reader.nextNull(); yield JsonNull.INSTANCE; }
            default -> throw failure("JSON Fabric inválido");
        };
    }

    private static String hash(byte[] bytes) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(bytes)); }
        catch (NoSuchAlgorithmException exception) { throw new AssertionError(exception); }
    }

    @FunctionalInterface private interface Archive { byte[] get(String name) throws IOException; }
    private static IOException failure(String message) { return new IOException(message); }
}
