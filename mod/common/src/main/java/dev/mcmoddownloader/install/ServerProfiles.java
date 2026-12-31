package dev.mcmoddownloader.install;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.mcmoddownloader.core.PlatformInfo;
import dev.mcmoddownloader.core.ServerProfile;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Local snapshots keyed by a canonical server endpoint. No server address is written to disk. */
public final class ServerProfiles {
    private static final int MAX_BYTES = 128 * 1024;
    private static final String FORMAT = "mcmoddownloader-profile";
    private static final Pattern FILENAME = Pattern.compile(
            "(?i)(?!(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:[ .]|$))[a-z0-9_-][a-z0-9._ -]{0,119}\\.json");
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();

    private ServerProfiles() {}

    private record Decoded(ServerProfile profile, boolean legacy) {}

    /** Missing profiles are distinct from invalid, inaccessible or unsupported files. */
    public static synchronized ServerProfile load(Path game, String endpoint) throws IOException {
        var stored = local(game, key(endpoint));
        return stored == null ? null : stored.profile();
    }

    private static Decoded local(Path game, String key) throws IOException {
        Path directory = game.toAbsolutePath().normalize().resolve(".mcmoddownloader").resolve("profiles");
        if (!existingDirectory(directory)) return null;
        Path file = directory.resolve(key + ".json");
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        return read(file, key);
    }

    private static Decoded read(Path file, String key) throws IOException {
        var attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile() || attributes.isSymbolicLink() || attributes.isOther()
                || !file.toRealPath().equals(file) || attributes.size() > MAX_BYTES) {
            throw new IOException("Arquivo de perfil inválido.");
        }
        byte[] bytes;
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) throw new IOException("O perfil excedeu o limite de tamanho.");
        var decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        return decode(decoder.decode(ByteBuffer.wrap(bytes)).toString(), key);
    }

    /** The caller confirms a change, then supplies the exact profile previously shown to the player. */
    public static synchronized void save(Path game, String endpoint, ServerProfile expected, ServerProfile next)
            throws IOException {
        String key = key(endpoint);
        Path root = Swap.directory(game.toAbsolutePath().normalize().resolve(".mcmoddownloader"));
        try (var channel = Swap.lockChannel(root); var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Outra operação está usando a instância.");
            var stored = local(game, key);
            var actual = stored == null ? null : stored.profile();
            if (!Objects.equals(expected, actual)) throw new IOException("O perfil mudou. Abra-o novamente antes de confirmar.");
            // An explicit save also upgrades an unchanged legacy selection. Reads never rewrite it.
            if (Objects.equals(actual, next) && (stored == null || !stored.legacy())) return;
            Path directory = Swap.directory(root.resolve("profiles"));
            Path file = directory.resolve(key + ".json");
            if (next == null) {
                Files.delete(file);
                return;
            }
            publish(file, next, key);
        } catch (OverlappingFileLockException exception) {
            throw new IOException("Outra operação está usando a instância.", exception);
        }
    }

    // Portable files deliberately omit the endpoint. Only the selected local server can be updated.
    private static Path exchange(Path game) throws IOException {
        return Swap.directory(game.resolve(".mcmoddownloader/profile-exchange"));
    }

    public static String exportProfile(Path game, String endpoint, ServerProfile expected) throws IOException {
        if (expected == null || !expected.equals(load(game, endpoint))) throw new IOException("Profile changed");
        String name = "profile-" + UUID.randomUUID() + ".json";
        publish(exchange(game).resolve(name), expected, null);
        return name;
    }

    private static void publish(Path file, ServerProfile profile, String key) throws IOException {
        byte[] bytes = encode(profile, key).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("O perfil excedeu o limite de tamanho.");
        Path temporary = Files.createTempFile(file.getParent(), "pending-", ".tmp");
        try {
            Files.write(temporary, bytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.SYNC, LinkOption.NOFOLLOW_LINKS);
            if (key == null) Files.move(temporary, file);
            else Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static List<String> imports(Path game) throws IOException {
        var names = new ArrayList<String>();
        try (var files = Files.newDirectoryStream(exchange(game))) {
            for (var file : files) {
                String name = file.getFileName().toString();
                if (!FILENAME.matcher(name).matches() || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                if (names.size() >= 512) throw new IOException("Too many profiles");
                names.add(name);
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return List.copyOf(names);
    }

    public static final class Incompatible extends IOException {
        public final ServerProfile profile;

        private Incompatible(ServerProfile profile) {
            super("Incompatible Minecraft version or mod loader");
            this.profile = profile;
        }
    }

    public static ServerProfile preview(Path game, String name, ServerProfile active) throws IOException {
        if (name == null || !FILENAME.matcher(name).matches()) throw new IOException("Invalid profile filename");
        var profile = read(exchange(game).resolve(name), null).profile();
        if (!profile.samePlatform(active)) throw new Incompatible(profile);
        return profile;
    }

    public static void importProfile(Path game, String endpoint, ServerProfile expected, String name,
            ServerProfile reviewed, ServerProfile active) throws IOException {
        if (!preview(game, name, active).equals(reviewed) || expected != null && !expected.samePlatform(active)) {
            throw new IOException("Profile changed or incompatible");
        }
        save(game, endpoint, expected, reviewed);
    }

    private static String key(String endpoint) throws IOException {
        if (endpoint == null || endpoint.length() > 320
                || !endpoint.matches("(?:[a-z0-9][a-z0-9._-]{0,252}|\\[[0-9a-f:.]+\\]):[1-9][0-9]{0,4}")) {
            throw new IOException("Endereço canônico de servidor inválido.");
        }
        int port = Integer.parseInt(endpoint.substring(endpoint.lastIndexOf(':') + 1));
        if (port > 65535) throw new IOException("Porta de servidor inválida.");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(endpoint.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static boolean existingDirectory(Path path) throws IOException {
        Path cursor = path.getRoot();
        for (Path part : path) {
            cursor = cursor.resolve(part);
            if (Files.notExists(cursor, LinkOption.NOFOLLOW_LINKS)) return false;
            var attributes = Files.readAttributes(cursor, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory() || attributes.isSymbolicLink() || attributes.isOther()
                    || !cursor.toRealPath().equals(cursor)) throw new IOException("Diretório de perfis inválido.");
        }
        return true;
    }

    private static String encode(ServerProfile profile, String key) {
        var root = new JsonObject();
        root.addProperty("schema", 2);
        if (key == null) root.addProperty("format", FORMAT);
        else root.addProperty("endpointHash", key);
        root.add("platform", profile.platform().json());
        var mods = new JsonObject();
        profile.mods().forEach(mods::addProperty);
        root.add("mods", mods);
        return JSON.toJson(root);
    }

    private static Decoded decode(String json, String key) throws IOException {
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setLenient(false);
            var fields = new HashSet<String>();
            boolean legacy = false;
            String minecraft = null, neoForge = null;
            PlatformInfo platform = null;
            HashMap<String, String> mods = null;
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (!fields.add(name)) throw new IOException("Campo repetido no perfil.");
                switch (name) {
                    case "schema" -> {
                        if (reader.peek() != JsonToken.NUMBER) throw new IOException("Versão de perfil inválida.");
                        legacy = switch (reader.nextString()) {
                            case "1" -> true;
                            case "2" -> false;
                            default -> throw new IOException("Versão de perfil não suportada.");
                        };
                    }
                    case "endpointHash" -> {
                        if (key == null || !key.equals(readString(reader))) throw new IOException("O perfil pertence a outro servidor.");
                    }
                    case "format" -> {
                        if (key != null || !FORMAT.equals(readString(reader))) throw new IOException("Formato inválido.");
                    }
                    case "minecraft" -> minecraft = readString(reader);
                    case "neoForge" -> neoForge = readString(reader);
                    case "platform" -> platform = PlatformInfo.read(reader);
                    case "mods" -> {
                        mods = new HashMap<>();
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String id = reader.nextName();
                            if (mods.size() == ServerProfile.MAX_MODS || mods.putIfAbsent(id, readString(reader)) != null) {
                                throw new IOException("Mods repetidos ou em excesso no perfil.");
                            }
                        }
                        reader.endObject();
                    }
                    default -> throw new IOException("Campo de perfil não reconhecido.");
                }
            }
            reader.endObject();
            String identity = key == null ? "format" : "endpointHash";
            var expected = legacy ? Set.of("schema", identity, "minecraft", "neoForge", "mods")
                    : Set.of("schema", identity, "platform", "mods");
            if (!fields.equals(expected) || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IOException("Perfil incompleto ou conteúdo excedente.");
            }
            if (legacy) platform = PlatformInfo.neoForge(minecraft, neoForge);
            return new Decoded(new ServerProfile(platform, mods), legacy);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            throw new IOException("Perfil inválido.", exception);
        }
    }

    private static String readString(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) throw new IOException("Texto esperado no perfil.");
        return reader.nextString();
    }
}
