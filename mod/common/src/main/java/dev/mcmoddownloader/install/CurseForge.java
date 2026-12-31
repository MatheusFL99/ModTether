package dev.mcmoddownloader.install;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.PlatformInfo;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** CurseForge v1 catalog. Distribution permission is checked again before use. */
public final class CurseForge {
    private static final URI API = URI.create("https://api.curseforge.com/v1/");
    private static final int MAX_JSON = 4 * 1024 * 1024;
    private static final int MAX_FILES = 2048;
    private static final long MAX_FILE = 256L * 1024 * 1024;
    private static final Set<String> CDN = Set.of("edge.forgecdn.net", "mediafilez.forgecdn.net");
    private final Modrinth.Transport transport;
    private final PlatformInfo target;
    private final boolean authenticated;
    private long deadline;
    private int requests;

    public record File(String project, String id, String name, String type, Instant published,
            long size, String sha1, URI url, String slug) {
        public File {
            if (!validId(project) || !validId(id) || !validName(name) || !validSlug(slug)
                    || type == null || !Set.of("release", "beta", "alpha").contains(type)
                    || published == null || size < 1 || size > MAX_FILE
                    || sha1 != null && !sha1.matches("[a-fA-F0-9]{40}")
                    || url != null && (sha1 == null || !safeCdn(url, id, name))) {
                throw new IllegalArgumentException("Arquivo CurseForge inválido");
            }
            if (sha1 != null) sha1 = sha1.toLowerCase(Locale.ROOT);
        }

        public boolean automatic() { return url != null && sha1 != null; }
        public String page() { return "https://www.curseforge.com/minecraft/mc-mods/" + slug + "/files/" + id; }
    }

    public static final class Unauthorized extends IOException {
        private Unauthorized() { super("Configure uma chave autorizada do CurseForge em CURSEFORGE_API_KEY e reinicie o jogo."); }
    }

    public static final class RateLimited extends IOException {
        private RateLimited() { super("Limite de consultas do CurseForge. Aguarde e tente novamente."); }
    }

    public static final class Restricted extends IOException {
        private Restricted(String message) { super(message); }
    }

    public CurseForge() { this(System.getenv("CURSEFORGE_API_KEY")); }

    private CurseForge(String key) {
        target = BuildPlatform.TARGET;
        authenticated = validKey(key);
        transport = uri -> openHttp(uri, key);
    }

    CurseForge(Modrinth.Transport transport) { this(transport, BuildPlatform.TARGET); }

    CurseForge(Modrinth.Transport transport, PlatformInfo target) {
        this.target = target;
        this.transport = java.util.Objects.requireNonNull(transport);
        authenticated = true;
    }

    public static boolean configured() { return validKey(System.getenv("CURSEFORGE_API_KEY")); }

    public synchronized Modrinth.SearchPage search(String query, int offset) throws IOException {
        if (query == null || query.length() > 80 || query.chars().anyMatch(Character::isISOControl)
                || offset < 0 || offset > 9990) throw new IOException("Busca ou página inválida.");
        begin(1, 30);
        try {
            var result = get("mods/search?gameId=432&classId=6&" + filters() + "&pageSize=10&index="
                    + offset + "&searchFilter=" + URLEncoder.encode(query.strip(), StandardCharsets.UTF_8));
            var data = array(result, "data");
            boolean more = more(result, offset, 10, data.size());
            var projects = new ArrayList<Modrinth.Project>();
            var seen = new HashSet<String>();
            for (var value : data) {
                var project = value.getAsJsonObject();
                if (!isMod(project) || !yes(project, "isAvailable")) continue;
                String id = id(project, "id");
                if (!seen.add(id)) throw new IOException("Projeto duplicado na página do CurseForge.");
                var authors = array(project, "authors");
                if (authors.isEmpty() || authors.size() > 128) throw new IOException("Autoria do projeto indisponível.");
                projects.add(new Modrinth.Project(id, string(project, "name"), string(project, "summary"),
                        string(authors.get(0).getAsJsonObject(), "name")));
            }
            return new Modrinth.SearchPage(List.copyOf(projects), more);
        } catch (RuntimeException exception) {
            throw invalid(exception);
        }
    }

    public synchronized List<File> files(String project) throws IOException {
        if (!validId(project)) throw new IOException("Identidade de projeto inválida.");
        begin(43, 120);
        try {
            var info = project(project);
            var files = new ArrayList<File>();
            var seen = new HashSet<String>();
            for (int offset = 0; ; offset += 50) {
                var result = get("mods/" + project + "/files?" + filters() + "&pageSize=50&index=" + offset);
                var data = array(result, "data");
                boolean more = more(result, offset, 50, data.size());
                if (offset + data.size() > MAX_FILES || more && offset + 50 >= MAX_FILES) {
                    throw new IOException("Há versões demais no catálogo do projeto.");
                }
                for (var value : data) {
                    var file = value.getAsJsonObject();
                    if (!project.equals(id(file, "modId")) || number(file, "gameId") != 432) {
                        throw new IOException("Projeto do arquivo CurseForge divergente.");
                    }
                    if (!seen.add(id(file, "id"))) throw new IOException("Arquivo duplicado no catálogo CurseForge.");
                    if (!compatible(file) || !validName(string(file, "fileName"))) continue;
                    files.add(file(info, file));
                }
                if (!more) break;
            }
            files.sort(Comparator.comparing(File::published).reversed().thenComparing(File::id));
            return List.copyOf(files);
        } catch (RuntimeException exception) {
            throw invalid(exception);
        }
    }

    public synchronized void verify(File selected) throws IOException {
        if (selected == null || !selected.automatic()) throw new Restricted("Distribuição automática indisponível. Obtenha o arquivo na página oficial.");
        begin(2, 30);
        try {
            var info = project(selected.project());
            var response = get("mods/" + selected.project() + "/files/" + selected.id()).getAsJsonObject("data");
            if (!selected.project().equals(id(response, "modId")) || number(response, "gameId") != 432
                    || !selected.id().equals(id(response, "id")) || !compatible(response)) {
                throw new Restricted("A identidade ou compatibilidade do arquivo CurseForge mudou.");
            }
            var actual = file(info, response);
            if (!actual.automatic() || !selected.equals(actual)) {
                throw new Restricted("O arquivo ou sua permissão de distribuição mudou. Consulte novamente o projeto.");
            }
        } catch (RuntimeException exception) {
            throw invalid(exception);
        }
    }

    private JsonObject project(String id) throws IOException {
        var value = get("mods/" + id).getAsJsonObject("data");
        if (!id.equals(id(value, "id")) || !isMod(value) || !validSlug(string(value, "slug"))) {
            throw new IOException("Identidade do projeto CurseForge divergente.");
        }
        return value;
    }

    private static File file(JsonObject project, JsonObject value) {
        String id = id(value, "id"), name = string(value, "fileName");
        String hash = null;
        var hashes = !value.has("hashes") || value.get("hashes").isJsonNull() ? new JsonArray() : array(value, "hashes");
        if (hashes.size() > 16) throw new IllegalArgumentException("Hashes demais");
        for (var item : hashes) {
            var entry = item.getAsJsonObject();
            if (number(entry, "algo") != 1) continue;
            String next = string(entry, "value");
            if (hash != null || !next.matches("[a-fA-F0-9]{40}")) throw new IllegalArgumentException("SHA-1 inválido ou ambíguo");
            hash = next;
        }
        URI url = null;
        if (yes(project, "allowModDistribution") && yes(project, "isAvailable") && yes(value, "isAvailable")
                && Set.of(4L, 10L).contains(number(value, "fileStatus")) && hash != null
                && !flag(value, "isServerPack") && !flag(value, "isEarlyAccessContent")
                && !flag(value, "exposeAsAlternative") && !positive(value, "parentProjectFileId")) {
            String raw = nullableString(value, "downloadUrl");
            if (raw != null) {
                try {
                    var candidate = URI.create(raw);
                    if (safeCdn(candidate, id, name)) url = candidate;
                } catch (IllegalArgumentException ignored) { /* Manual acquisition remains available. */ }
            }
        }
        String type = switch (Math.toIntExact(number(value, "releaseType"))) {
            case 1 -> "release";
            case 2 -> "beta";
            case 3 -> "alpha";
            default -> throw new IllegalArgumentException("Canal desconhecido");
        };
        return new File(id(project, "id"), id, name, type, Instant.parse(string(value, "fileDate")),
                number(value, "fileLength"), hash, url, string(project, "slug"));
    }

    private void begin(int limit, int seconds) throws IOException {
        interrupted();
        if (!authenticated) throw new Unauthorized();
        requests = limit;
        deadline = System.nanoTime() + Duration.ofSeconds(seconds).toNanos();
    }

    private JsonObject get(String path) throws IOException {
        interrupted();
        if (--requests < 0 || System.nanoTime() > deadline) throw new IOException("Consulta CurseForge excedeu o limite de tempo ou requisições.");
        try (var response = transport.open(API.resolve(path))) {
            if (response.status() == 401 || response.status() == 403) throw new Unauthorized();
            if (response.status() == 429) throw new RateLimited();
            if (response.status() != 200) throw new IOException("Consulta CurseForge indisponível (HTTP " + response.status() + ").");
            if (response.length() > MAX_JSON) throw new IOException("Resposta CurseForge excedeu o limite.");
            var bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = response.body().read(buffer)) != -1) {
                interrupted();
                if (System.nanoTime() > deadline || bytes.size() + count > MAX_JSON) throw new IOException("Resposta CurseForge excedeu o limite de tamanho ou tempo.");
                bytes.write(buffer, 0, count);
            }
            return JsonParser.parseString(bytes.toString(StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException exception) {
            throw invalid(exception);
        }
    }

    private static Modrinth.Response openHttp(URI uri, String key) throws IOException {
        interrupted();
        var connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(10_000);
        connection.setRequestProperty("User-Agent", "MC-Mod-Downloader/0.1.0 (Minecraft client)");
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("x-api-key", key);
        try {
            int status = connection.getResponseCode();
            InputStream input = status == 200 ? connection.getInputStream() : InputStream.nullInputStream();
            return new Modrinth.Response(status, connection.getContentLengthLong(), new java.io.FilterInputStream(input) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { connection.disconnect(); }
                }
            });
        } catch (IOException exception) {
            connection.disconnect();
            throw new IOException("Não foi possível consultar o CurseForge. Tente novamente.");
        }
    }

    private static boolean more(JsonObject result, int offset, int size, int count) {
        var page = result.getAsJsonObject("pagination");
        long total = number(page, "totalCount");
        if (count > size || number(page, "index") != offset || number(page, "pageSize") != size
                || number(page, "resultCount") != count || total < offset + count || total < 0) {
            throw new IllegalArgumentException("Paginação divergente");
        }
        return count > 0 && offset + size < 10_000 && total > offset + count;
    }

    private String filters() {
        return "gameVersion=" + URLEncoder.encode(target.minecraft(), StandardCharsets.UTF_8)
                + "&modLoaderType=" + target.loader().curseForgeType();
    }

    private boolean compatible(JsonObject file) {
        var versions = array(file, "gameVersions");
        if (versions.size() > 512) throw new IllegalArgumentException("Versões demais");
        boolean game = false, loader = false;
        for (var item : versions) {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Versão inválida");
            game |= item.getAsString().equals(target.minecraft());
            loader |= item.getAsString().equals(target.loader().displayName());
        }
        return game && loader;
    }

    private static boolean isMod(JsonObject value) { return number(value, "gameId") == 432 && number(value, "classId") == 6; }
    private static boolean validKey(String key) { return key != null && !key.isBlank() && key.length() <= 4096 && key.chars().noneMatch(Character::isISOControl); }
    private static boolean validId(String id) { return id != null && id.matches("[1-9][0-9]{0,9}") && Long.parseLong(id) <= 4_294_967_295L; }
    private static boolean validSlug(String slug) { return slug != null && slug.matches("[a-z0-9][a-z0-9-]{0,159}"); }
    private static boolean validName(String name) { return name != null && name.matches("[A-Za-z0-9][A-Za-z0-9._+~-]{0,179}\\.jar") && !name.contains(".."); }

    private static boolean safeCdn(URI url, String id, String name) {
        long number = Long.parseLong(id);
        return "https".equals(url.getScheme()) && url.getHost() != null && CDN.contains(url.getHost()) && url.getUserInfo() == null
                && url.getPort() == -1 && url.getQuery() == null && url.getFragment() == null
                && ("/files/" + number / 1000 + "/" + number % 1000 + "/" + name).equals(url.getPath());
    }

    private static String id(JsonObject object, String field) {
        String value = Long.toString(number(object, field));
        if (!validId(value)) throw new IllegalArgumentException("Identidade inválida");
        return value;
    }

    private static long number(JsonObject object, String field) {
        var value = object.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Número ausente");
        return value.getAsBigDecimal().longValueExact();
    }

    private static boolean yes(JsonObject object, String field) {
        var value = object.get(field);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
    }

    private static boolean flag(JsonObject object, String field) {
        var value = object.get(field);
        if (value == null || value.isJsonNull()) return false;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException("Indicador inválido");
        return value.getAsBoolean();
    }

    private static boolean positive(JsonObject object, String field) { return object.has(field) && !object.get(field).isJsonNull() && number(object, field) != 0; }
    private static JsonArray array(JsonObject object, String field) { return object.getAsJsonArray(field); }
    private static String nullableString(JsonObject object, String field) { return !object.has(field) || object.get(field).isJsonNull() ? null : string(object, field); }
    private static String string(JsonObject object, String field) {
        JsonElement value = object.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Texto ausente");
        return value.getAsString();
    }

    private static IOException invalid(RuntimeException cause) { return new IOException("O CurseForge retornou metadados inválidos.", cause); }
    private static void interrupted() throws InterruptedIOException { if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Operação cancelada."); }
}
