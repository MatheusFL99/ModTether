package dev.mcmoddownloader.install;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.PlatformInfo;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Modrinth v2 catalog. Installation identities are resolved independently by SHA-512. */
public final class Modrinth {
    private static final URI API = URI.create("https://api.modrinth.com/v2/");
    private static final int MAX_JSON = 4 * 1024 * 1024;
    private static final long MAX_FILE = 256L * 1024 * 1024;
    private static final int MAX_NODES = 256;
    private static final Set<String> CLIENT_ENVIRONMENTS = Set.of("client_and_server", "client_only",
            "client_only_server_optional", "singleplayer_only", "server_only_client_optional",
            "client_or_server", "client_or_server_prefers_both");
    private final Transport transport;
    private final PlatformInfo target;
    private final Set<Artifact> authorized = java.util.Collections.synchronizedSet(new HashSet<>());
    private int requestsRemaining;
    private long resolveDeadline;

    public record Project(String id, String title, String description, String author) {
        public Project {
            if (!validId(id) || !validText(title, 256, false) || !validText(description, 4096, true)
                    || !validText(author, 256, false)) throw new IllegalArgumentException("Projeto Modrinth inválido");
        }
    }

    public record Release(String number, String type, Instant published, Artifact artifact) {
        public Release {
            if (!validText(number, 256, false) || !Set.of("release", "beta", "alpha").contains(type)
                    || published == null || artifact == null) throw new IllegalArgumentException("Versão Modrinth inválida");
        }
    }

    public static final class RateLimited extends IOException {
        private RateLimited() { super("Limite de consultas do Modrinth. Aguarde e tente novamente."); }
    }

    public record Artifact(String project, String version, String filename, long size, String sha512, URI url) {
        public Artifact {
            if (!validId(project) || !validId(version) || filename == null ||
                    !filename.matches("[A-Za-z0-9][A-Za-z0-9._+~-]{0,179}\\.jar") ||
                    filename.contains("..") || size < 1 || size > MAX_FILE || !validHash(sha512)
                    || !safeCdn(url, project, version, filename)) {
                throw new IllegalArgumentException("Arquivo Modrinth inválido");
            }
            sha512 = sha512.toLowerCase(Locale.ROOT);
        }
    }

    interface Transport {
        Response open(URI uri) throws IOException;
        default Response openBatch(URI uri, byte[] body) throws IOException { return null; }
    }

    record Response(int status, long length, InputStream body) implements AutoCloseable {
        @Override public void close() throws IOException { body.close(); }
    }

    public Modrinth() { this(new Transport() {
        @Override public Response open(URI uri) throws IOException { return openHttp(uri); }
        @Override public Response openBatch(URI uri, byte[] body) throws IOException { return openHttp(uri, body); }
    }); }
    Modrinth(Transport transport) { this(transport, BuildPlatform.TARGET); }

    Modrinth(Transport transport, PlatformInfo target) {
        this.transport = transport;
        this.target = target;
    }

    private String versionsPath(String project) {
        return "project/" + project + "/version?loaders=" + encode("[\"" + target.loader().id() + "\"]")
                + "&game_versions=" + encode("[\"" + target.minecraft() + "\"]") + "&include_changelog=false";
    }

    /** Search results are suggestions and never authorize a file download. */
    public record SearchPage(List<Project> projects, boolean hasMore) {}

    public java.util.Optional<Project> findMissingProject(String name) throws IOException {
        var page = search(name, 0);
        var expected = recoveryTitle(name);
        var matches = page.projects().stream()
                .filter(project -> recoveryTitle(project.title()).equalsIgnoreCase(expected)).toList();
        return matches.size() == 1 && !expected.isBlank() ? matches.stream().findFirst() : java.util.Optional.empty();
    }

    private static String recoveryTitle(String title) {
        // The catalog may separate a subtitle with a colon. Keep meaningful signs such as Tracks+.
        return title.replaceFirst("(?i)\\s*\\[(alpha|beta)]$", "").replace(':', ' ').strip().replaceAll("\\s+", " ");
    }

    public synchronized SearchPage search(String query, int offset) throws IOException {
        if (query == null || query.length() > 80 || query.chars().anyMatch(Character::isISOControl)
                || offset < 0 || offset > 10_000) throw new IOException("Busca ou página inválida.");
        beginCatalogRequest();
        String facets = "[[\"project_type:mod\"],[\"versions:" + target.minecraft() + "\"],[\"categories:" + target.loader().id() + "\"],"
                + "[\"environment:client_and_server\",\"environment:client_only\",\"environment:client_only_server_optional\","
                + "\"environment:singleplayer_only\",\"environment:server_only_client_optional\","
                + "\"environment:client_or_server\",\"environment:client_or_server_prefers_both\"]]";
        try {
            var result = object(get("search?query=" + encode(query.strip()) + "&offset=" + offset
                    + "&limit=10&facets=" + encode(facets), false));
            var hits = array(result, "hits");
            if (hits.size() > 10) throw new IOException("O catálogo ultrapassou o tamanho da página.");
            var projects = new ArrayList<Project>();
            var ids = new HashSet<String>();
            for (var hit : hits) {
                var project = object(hit);
                if (!"mod".equals(string(project, "project_type"))
                        || !contains(array(project, "versions"), target.minecraft())
                        || !contains(array(project, "categories"), target.loader().id())
                        || !catalogSupportsClient(project)) continue;
                var item = new Project(string(project, "project_id"), string(project, "title"),
                        string(project, "description").replace('\r', ' ').replace('\n', ' '), string(project, "author"));
                if (!ids.add(item.id())) throw new IOException("Projeto duplicado na página do catálogo.");
                projects.add(item);
            }
            boolean more = result.has("total_hits") ? result.get("total_hits").getAsLong() > offset + hits.size()
                    : hits.size() == 10;
            return new SearchPage(List.copyOf(projects), more && offset < 10_000);
        } catch (RuntimeException exception) {
            throw new IOException("O Modrinth retornou um catálogo inválido.", exception);
        }
    }

    /** Only listed client versions for the supported game and loader are offered. */
    public synchronized List<Release> releases(String project) throws IOException {
        if (!validId(project)) throw new IOException("Identidade de projeto inválida.");
        beginCatalogRequest();
        try {
            var result = get(versionsPath(project), false).getAsJsonArray();
            if (result.size() > 2048) throw new IOException("Há versões demais no catálogo do projeto.");
            var releases = new ArrayList<Release>();
            var sides = new HashMap<String, Boolean>();
            var ids = new HashSet<String>();
            for (var item : result) {
                var version = object(item);
                if (!project.equals(string(version, "project_id"))) throw new IOException("Projeto de versão divergente.");
                if (!"listed".equals(string(version, "status")) || !compatible(version)
                        || !supportsClient(version, sides)) continue;
                Release release;
                try {
                    release = release(version, null);
                } catch (UnsupportedFilename ignored) {
                    // Older releases with spaces must not hide other installable versions.
                    continue;
                }
                if (!ids.add(release.artifact().version())) throw new IOException("Versão duplicada no catálogo.");
                releases.add(release);
            }
            releases.sort(Comparator.comparing(Release::published).reversed()
                    .thenComparing(release -> release.artifact().version()));
            return List.copyOf(releases);
        } catch (RuntimeException exception) {
            throw new IOException("O Modrinth retornou versões inválidas.", exception);
        }
    }

    /** Identifies the exact installed file, including archived and unlisted versions. */
    public synchronized Release identify(String sha512) throws IOException {
        beginCatalogRequest();
        try {
            var version = byHash(sha512, true);
            if (version == null) return null;
            validateClient(version, new HashMap<>(), true);
            return release(version, sha512);
        } catch (RuntimeException exception) {
            throw new IOException("O Modrinth retornou uma identidade inválida.", exception);
        }
    }

    /** SHA-1 is a lookup key only. The selected bytes must also match the independent SHA-512. */
    public synchronized Release match(CurseForge.File source) throws IOException {
        if (!source.automatic()) return null;
        beginCatalogRequest();
        try {
            var result = get("version_file/" + source.sha1() + "?algorithm=sha1&multiple=true", true);
            if (result == null) return null;
            if (result.isJsonArray()) {
                if (result.getAsJsonArray().size() != 1) return null;
                result = result.getAsJsonArray().get(0);
            }
            var version = object(result);
            if (!"listed".equals(string(version, "status")) || !compatible(version)
                    || !supportsClient(version, new HashMap<>())) return null;
            String hash = null;
            for (var element : array(version, "files")) {
                var item = object(element);
                var hashes = item.getAsJsonObject("hashes");
                if (!source.sha1().equalsIgnoreCase(string(hashes, "sha1"))) continue;
                if (hash != null || nullableString(item, "file_type") != null
                        || !item.get("primary").getAsBoolean()) return null;
                hash = string(hashes, "sha512");
            }
            if (hash == null) return null;
            var release = release(version, hash);
            var file = release.artifact();
            return file.size() == source.size() && file.filename().equals(source.name()) ? release : null;
        } catch (RuntimeException exception) {
            throw new IOException("O Modrinth retornou uma correspondência inválida.", exception);
        }
    }

    private void beginCatalogRequest() {
        requestsRemaining = 16;
        resolveDeadline = System.nanoTime() + java.time.Duration.ofSeconds(30).toNanos();
    }

    private static Release release(JsonObject version, String hash) throws IOException {
        return new Release(string(version, "version_number"), string(version, "version_type"),
                Instant.parse(string(version, "date_published")), artifact(version, hash));
    }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }

    private static boolean validText(String value, int max, boolean blank) {
        return value != null && value.length() <= max && (blank || !value.isBlank())
                && value.chars().noneMatch(character -> Character.isISOControl(character) || character == '\u00a7');
    }

    private static boolean catalogSupportsClient(JsonObject project) {
        var environments = project.get("environment");
        if (environments == null || environments.isJsonNull()) {
            return Set.of("required", "optional").contains(string(project, "client_side"));
        }
        if (!environments.isJsonArray() || environments.getAsJsonArray().size() > 32) {
            throw new IllegalArgumentException("Ambientes do projeto inválidos");
        }
        boolean supported = false;
        for (var environment : environments.getAsJsonArray()) {
            if (!environment.isJsonPrimitive() || !environment.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("Ambiente do projeto inválido");
            }
            supported |= CLIENT_ENVIRONMENTS.contains(environment.getAsString());
        }
        return supported;
    }

    private static Response openHttp(URI uri) throws IOException {
        return openHttp(uri, null);
    }

    private static Response openHttp(URI uri, byte[] requestBody) throws IOException {
        interrupted();
        var connection = (HttpURLConnection) uri.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(10_000);
        connection.setRequestProperty("User-Agent", "MC-Mod-Downloader/0.1.0 (Minecraft client)");
        connection.setRequestProperty("Accept", "application/json, application/octet-stream");
        try {
            if (requestBody != null) {
                if (!uri.equals(API.resolve("version_files"))) throw new IOException("Destino de consulta em lote inválido.");
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setFixedLengthStreamingMode(requestBody.length);
                try (var output = connection.getOutputStream()) { output.write(requestBody); }
            }
            int status = connection.getResponseCode();
            InputStream stream = status == 200 ? connection.getInputStream() : InputStream.nullInputStream();
            return new Response(status, connection.getContentLengthLong(), new java.io.FilterInputStream(stream) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { connection.disconnect(); }
                }
            });
        } catch (IOException exception) {
            connection.disconnect();
            throw new IOException("Não foi possível consultar o provedor. Tente novamente.", exception);
        }
    }

    private JsonElement get(String path, boolean allowMissing) throws IOException {
        interrupted();
        if (--requestsRemaining < 0 || System.nanoTime() > resolveDeadline) throw new IOException("Consulta excedeu o limite de tempo ou requisições.");
        try (var response = transport.open(API.resolve(path))) {
            if (allowMissing && response.status == 404) return null;
            checkStatus(response.status);
            if (response.length > MAX_JSON) throw new IOException("Resposta do Modrinth excedeu o limite.");
            byte[] bytes = readBounded(response.body, MAX_JSON, resolveDeadline);
            return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
        } catch (RuntimeException exception) {
            throw new IOException("O Modrinth retornou metadados inválidos.", exception);
        }
    }

    private static void checkStatus(int status) throws IOException {
        if (status == 429) throw new RateLimited();
        if (status == 404) throw new IOException("A versão exigida não está disponível no Modrinth.");
        if (status != 200) throw new IOException("O Modrinth não autorizou a transferência (HTTP " + status + ").");
    }

    private JsonObject byHash(String hash, boolean allowMissing) throws IOException {
        if (!validHash(hash)) throw new IOException("SHA-512 ausente ou inválido.");
        var result = get("version_file/" + hash.toLowerCase(Locale.ROOT) + "?algorithm=sha512", allowMissing);
        if (result == null) return null;
        var version = object(result);
        artifact(version, hash);
        return version;
    }

    /** A retained file is never an authorized download or a new filesystem target. */
    private static JsonObject retainedVersion(JsonObject version, String hash) throws IOException {
        if (!validId(string(version, "project_id")) || !validId(string(version, "id")))
            throw new IOException("Identidade Modrinth inválida.");
        int matches = 0;
        for (var entry : array(version, "files")) {
            String actual = string(object(entry).getAsJsonObject("hashes"), "sha512");
            if (hash.equalsIgnoreCase(actual)) matches++;
        }
        if (matches != 1) throw new IOException("SHA-512 do arquivo preservado ausente ou ambíguo.");
        // Do not apply the stricter safe destination filename rule to an
        // already-present file. The rule still applies to every new download.
        return version;
    }

    private List<JsonObject> retainedVersions(List<String> installed) throws IOException {
        var hashes = new java.util.LinkedHashSet<String>();
        for (String hash : installed) {
            if (!validHash(hash)) throw new IOException("SHA-512 ausente ou inválido.");
            hashes.add(hash.toLowerCase(Locale.ROOT));
        }
        var unique = List.copyOf(hashes);
        var result = new ArrayList<JsonObject>();
        for (int start = 0; start < unique.size(); start += 32) {
            interrupted();
            if (--requestsRemaining < 0 || System.nanoTime() > resolveDeadline)
                throw new IOException("Consulta excedeu o limite de tempo ou requisições.");
            var batch = unique.subList(start, Math.min(start + 32, unique.size()));
            var payload = new JsonObject();
            var keys = new JsonArray();
            batch.forEach(keys::add);
            payload.add("hashes", keys);
            payload.addProperty("algorithm", "sha512");
            try (var response = transport.openBatch(API.resolve("version_files"), payload.toString().getBytes(StandardCharsets.UTF_8))) {
                if (response == null) {
                    // Custom fixture transports implement only GET.
                    for (String hash : batch) {
                        var found = get("version_file/" + hash + "?algorithm=sha512", true);
                        if (found != null) result.add(retainedVersion(object(found), hash));
                    }
                    continue;
                }
                checkStatus(response.status);
                if (response.length > MAX_JSON) throw new IOException("Resposta do Modrinth excedeu o limite.");
                var found = object(JsonParser.parseString(new String(readBounded(response.body, MAX_JSON, resolveDeadline), StandardCharsets.UTF_8)));
                for (String hash : found.keySet()) {
                    if (!batch.contains(hash)) throw new IOException("SHA-512 não solicitado na resposta do Modrinth.");
                    result.add(retainedVersion(object(found.get(hash)), hash));
                }
            }
        }
        return List.copyOf(result);
    }

    /** Installed hashes must exclude every file the reviewed transaction will replace. */
    public List<Artifact> resolve(List<String> roots, List<String> installed) throws IOException {
        return resolve(roots, installed, false);
    }

    List<Artifact> resolveCatalog(String selectedHash, List<String> installed) throws IOException {
        return resolveCatalog(List.of(selectedHash), installed);
    }

    List<Artifact> resolveCatalog(List<String> selectedHashes, List<String> installed) throws IOException {
        return resolve(selectedHashes, installed, true);
    }

    private synchronized List<Artifact> resolve(List<String> roots, List<String> installed, boolean catalog) throws IOException {
        if (roots == null || installed == null || roots.isEmpty() || roots.size() > 128 || installed.size() > 512) {
            throw new IOException("Lista de arquivos excedeu o limite ou está vazia.");
        }
        requestsRemaining = 768;
        resolveDeadline = System.nanoTime() + java.time.Duration.ofMinutes(2).toNanos();
        try {
            var selected = new LinkedHashMap<String, JsonObject>();
            var existing = new HashSet<String>();
            var incompatible = new ArrayList<JsonObject>();
            var projectSides = new HashMap<String, Boolean>();
            for (var version : retainedVersions(installed)) {
                putVersion(selected, version);
                existing.add(string(version, "id"));
                for (var element : array(version, "dependencies")) {
                    var dependency = object(element);
                    if (string(dependency, "dependency_type").equals("incompatible")) incompatible.add(dependency);
                }
            }
            var files = new LinkedHashMap<String, Artifact>();
            var queue = new ArrayDeque<JsonObject>();
            for (String hash : roots) {
                var version = byHash(hash, false);
                validateClient(version, projectSides, catalog);
                putVersion(selected, version);
                var file = artifact(version, hash);
                if (!existing.contains(file.version)) files.put(file.project, file);
                queue.add(version);
            }
            var visited = new HashSet<String>();
            while (!queue.isEmpty()) {
                interrupted();
                var version = queue.remove();
                if (!visited.add(string(version, "id"))) continue;
                if (visited.size() > MAX_NODES) throw new IOException("Há dependências demais no lote.");
                for (var element : array(version, "dependencies")) {
                    var dependency = object(element);
                    String type = string(dependency, "dependency_type");
                    if (type.equals("optional") || type.equals("embedded")) continue;
                    if (type.equals("incompatible")) { incompatible.add(dependency); continue; }
                    if (!type.equals("required")) throw new IOException("Tipo de dependência desconhecido.");
                    String project = nullableString(dependency, "project_id");
                    String id = nullableString(dependency, "version_id");
                    if (project == null && id == null) throw new IOException("Dependência externa exige instalação manual.");
                    if (project != null && !validId(project) || id != null && !validId(id)) {
                        throw new IOException("Identidade de dependência inválida.");
                    }
                    JsonObject target;
                    if (id != null) {
                        target = object(get("version/" + id, false));
                        if (!id.equals(string(target, "id")) || project != null && !project.equals(string(target, "project_id"))) {
                            throw new IOException("O Modrinth retornou outra identidade de dependência.");
                        }
                    } else if (selected.containsKey(project)) {
                        target = selected.get(project);
                    } else {
                        target = chooseVersion(project);
                    }
                    if (!supportsClient(target, projectSides)) continue;
                    validateClient(target, projectSides, catalog);
                    putVersion(selected, target);
                    String targetId = string(target, "id"), targetProject = string(target, "project_id");
                    if (!existing.contains(targetId) && !files.containsKey(targetProject)) {
                        files.put(targetProject, artifact(target, null));
                    }
                    queue.add(target);
                }
            }
            for (var dependency : incompatible) {
                String project = nullableString(dependency, "project_id");
                String id = nullableString(dependency, "version_id");
                if (project == null && id == null) throw new IOException("Dependência incompatível sem identidade verificável.");
                for (var version : selected.values()) {
                    if ((project == null || project.equals(string(version, "project_id"))) &&
                            (id == null || id.equals(string(version, "id")))) {
                        throw new IOException("O lote contém projetos incompatíveis. Revise os mods instalados.");
                    }
                }
            }
            var names = new HashSet<String>();
            if (files.size() > 128) throw new IOException("O lote ultrapassa 128 arquivos.");
            long totalSize = 0;
            for (var file : files.values()) {
                if (!names.add(file.filename.toLowerCase(Locale.ROOT))) throw new IOException("Dois arquivos usam o mesmo nome.");
                totalSize += file.size;
                if (totalSize > 1024L * 1024 * 1024) throw new IOException("O lote excedeu o limite de 1 GiB.");
            }
            authorized.addAll(files.values());
            return List.copyOf(files.values());
        } catch (RuntimeException exception) {
            throw new IOException("O Modrinth retornou metadados inválidos.", exception);
        }
    }

    private JsonObject chooseVersion(String project) throws IOException {
        var result = get(versionsPath(project), false);
        var candidates = new ArrayList<JsonObject>();
        for (var item : result.getAsJsonArray()) {
            var candidate = object(item);
            if (!project.equals(string(candidate, "project_id"))) throw new IOException("Projeto de dependência divergente.");
            if (string(candidate, "version_type").equals("release") && compatible(candidate) && !serverOnly(candidate)) {
                candidates.add(candidate);
            }
        }
        candidates.sort(Comparator.<JsonObject, Instant>comparing(candidate -> Instant.parse(string(candidate, "date_published")))
                .reversed().thenComparing(candidate -> string(candidate, "id")));
        if (candidates.isEmpty()) throw new IOException("Nenhuma versão estável compatível para a dependência.");
        return candidates.getFirst();
    }

    private static void putVersion(Map<String, JsonObject> selected, JsonObject version) throws IOException {
        String project = string(version, "project_id");
        String id = string(version, "id");
        if (!validId(project) || !validId(id)) throw new IOException("Identidade Modrinth inválida.");
        var previous = selected.putIfAbsent(project, version);
        if (previous != null && !id.equals(string(previous, "id"))) {
            throw new IOException("Versões conflitantes do projeto " + project + ". Revise o lote.");
        }
    }

    private boolean compatible(JsonObject version) {
        return contains(array(version, "game_versions"), target.minecraft()) && contains(array(version, "loaders"), target.loader().id());
    }

    private static boolean serverOnly(JsonObject version) {
        String environment = nullableString(version, "environment");
        return Set.of("server_only", "dedicated_server_only").contains(environment == null ? "" : environment);
    }

    private boolean supportsClient(JsonObject version, Map<String, Boolean> projectSides) throws IOException {
        if (serverOnly(version)) return false;
        String environment = nullableString(version, "environment");
        if (environment != null && !environment.equals("unknown")) {
            if (!CLIENT_ENVIRONMENTS.contains(environment)) {
                throw new IOException("Ambiente da versão desconhecido.");
            }
            return true;
        }
        String project = string(version, "project_id");
        if (!validId(project)) throw new IOException("Identidade de projeto inválida.");
        if (projectSides.containsKey(project)) return projectSides.get(project);
        var info = object(get("project/" + project, false));
        if (!project.equals(string(info, "id")) || !"mod".equals(string(info, "project_type"))) {
            throw new IOException("Projeto não é um mod verificável.");
        }
        String side = string(info, "client_side");
        if (!Set.of("required", "optional", "unsupported").contains(side)) throw new IOException("Suporte ao cliente desconhecido no projeto.");
        boolean supported = !side.equals("unsupported");
        projectSides.put(project, supported);
        return supported;
    }

    private void validateClient(JsonObject version, Map<String, Boolean> projectSides, boolean catalog) throws IOException {
        if (!catalog && "singleplayer_only".equals(nullableString(version, "environment"))) {
            throw new IOException("Versão exclusiva para jogo individual.");
        }
        if (!compatible(version)) throw new IOException("Versão incompatível com a plataforma da instância.");
        if (!supportsClient(version, projectSides)) throw new IOException("A versão é exclusiva de servidor.");
        String status = string(version, "status");
        if (!Set.of("listed", "archived", "unlisted").contains(status)) throw new IOException("Distribuição da versão indisponível.");
    }

    private static final class UnsupportedFilename extends IOException {
        UnsupportedFilename() { super("Nome de arquivo não suportado."); }
    }

    private static Artifact artifact(JsonObject version, String hash) throws IOException {
        var matches = new ArrayList<JsonObject>();
        var primaries = new ArrayList<JsonObject>();
        for (var item : array(version, "files")) {
            var file = object(item);
            String fileHash = string(file.getAsJsonObject("hashes"), "sha512");
            if (hash != null && fileHash.equalsIgnoreCase(hash)) matches.add(file);
            if (hash == null && file.get("primary").getAsBoolean() && nullableString(file, "file_type") == null) primaries.add(file);
        }
        if (hash == null) matches = primaries;
        if (matches.size() != 1) throw new IOException("Arquivo ausente ou ambíguo na versão Modrinth.");
        var file = matches.getFirst();
        String project = string(version, "project_id"), id = string(version, "id");
        String filename = string(file, "filename");
        URI url = URI.create(string(file, "url"));
        if (filename.contains(" ") && filename.matches("[A-Za-z0-9][A-Za-z0-9 ._+~-]{0,179}\\.jar")
                && !filename.contains("..") && safeCdn(url, project, id, filename)) throw new UnsupportedFilename();
        return new Artifact(project, id, filename,
                file.get("size").getAsLong(), string(file.getAsJsonObject("hashes"), "sha512"), url);
    }

    public void download(Artifact artifact, Path destination) throws IOException {
        download(artifact, destination, null, null);
    }

    void download(Artifact artifact, Path destination, CurseForge.File source, CurseForge curseForge) throws IOException {
        if (!authorized.contains(artifact)) throw new IOException("Arquivo sem resolução autorizada pelo Modrinth.");
        interrupted();
        if (source != null) {
            // Recheck distribution on every attempt. Never forward the API credential to a CDN.
            curseForge.verify(source);
        }
        boolean created = false;
        try (var response = transport.open(source == null ? artifact.url : source.url())) {
            if (source == null) checkStatus(response.status);
            else if (response.status != 200) throw new IOException("Download do CurseForge recusado (HTTP " + response.status + ").");
            if (response.length != -1 && response.length != artifact.size) throw new IOException("Tamanho do download divergente.");
            var digest = digest("SHA-512");
            var secondary = source == null ? null : digest("SHA-1");
            try (var output = Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                created = true;
                byte[] buffer = new byte[32 * 1024];
                long total = 0;
                long deadline = System.nanoTime() + java.time.Duration.ofMinutes(3).toNanos();
                int count;
                while ((count = response.body.read(buffer)) != -1) {
                    interrupted();
                    total += count;
                    if (total > artifact.size || System.nanoTime() > deadline) throw new IOException("Download excedeu o limite de tamanho ou tempo.");
                    output.write(buffer, 0, count);
                    digest.update(buffer, 0, count);
                    if (secondary != null) secondary.update(buffer, 0, count);
                }
                if (total != artifact.size || !HexFormat.of().formatHex(digest.digest()).equals(artifact.sha512)) {
                    throw new IOException("Integridade SHA-512 do download divergente.");
                }
                if (secondary != null && !HexFormat.of().formatHex(secondary.digest()).equalsIgnoreCase(source.sha1())) {
                    throw new IOException("Arquivo divergente do catálogo CurseForge.");
                }
            }
        } catch (IOException | RuntimeException exception) {
            if (created) {
                try { Files.deleteIfExists(destination); }
                catch (IOException cleanup) { exception.addSuppressed(cleanup); }
            }
            if (exception instanceof IOException io) throw io;
            throw new IOException("Falha ao baixar o arquivo do provedor.", exception);
        }
    }

    private static byte[] readBounded(InputStream input, int max, long deadline) throws IOException {
        var output = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            interrupted();
            if (System.nanoTime() > deadline) throw new IOException("Consulta excedeu o prazo.");
            if (output.size() + count > max) throw new IOException("Resposta do Modrinth excedeu o limite.");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static MessageDigest digest(String algorithm) {
        try { return MessageDigest.getInstance(algorithm); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }

    private static void interrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Operação cancelada.");
    }

    private static boolean validHash(String value) { return value != null && value.matches("[0-9a-fA-F]{128}"); }
    private static boolean validId(String value) { return value != null && value.matches("[A-Za-z0-9]{1,32}"); }
    private static boolean safeCdn(URI url, String project, String version, String filename) {
        return url != null && "https".equals(url.getScheme()) && "cdn.modrinth.com".equals(url.getHost()) &&
                url.getUserInfo() == null && url.getPort() == -1 && url.getQuery() == null && url.getFragment() == null &&
                url.getPath().equals("/data/" + project + "/versions/" + version + "/" + filename);
    }

    private static JsonObject object(JsonElement value) { return value.getAsJsonObject(); }
    private static JsonArray array(JsonObject value, String field) { return value.getAsJsonArray(field); }
    private static String string(JsonObject value, String field) {
        var element = value.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Missing string " + field);
        }
        return element.getAsString();
    }
    private static String nullableString(JsonObject value, String field) {
        return !value.has(field) || value.get(field).isJsonNull() ? null : string(value, field);
    }
    private static boolean contains(JsonArray array, String value) {
        for (var item : array) if (item.isJsonPrimitive() && item.getAsString().equals(value)) return true;
        return false;
    }
}
