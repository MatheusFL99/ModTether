package dev.mcmoddownloader.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Public, untrusted diagnostic data. It never authorizes installation. */
public record Manifest(PlatformInfo platform, List<Manifest.Requirement> requirements) {
    public static final int MAX_CHARACTERS = 16 * 1024;
    public static final int MAX_REQUIREMENTS = 128;
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();

    public Manifest {
        if (platform == null) throw new IllegalArgumentException("Platform is required");
        if (requirements == null || requirements.size() > MAX_REQUIREMENTS || requirements.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("Invalid requirement list");
        }
        requirements = List.copyOf(requirements);
        var ids = new HashSet<String>();
        for (var requirement : requirements) {
            if (platform.loader() == ModLoader.NEOFORGE && requirement.id().contains("-")) {
                throw new IllegalArgumentException("Invalid NeoForge mod ID");
            }
            if (!ids.add(requirement.id())) {
                throw new IllegalArgumentException("Duplicate mod ID");
            }
        }
        if (encodeFields(platform, requirements, platform.loader() == ModLoader.NEOFORGE).length() > MAX_CHARACTERS) {
            throw new IllegalArgumentException("Manifest exceeds size limit");
        }
    }

    public Manifest(String minecraft, String neoForge, List<Requirement> requirements) {
        this(PlatformInfo.neoForge(minecraft, neoForge), requirements);
    }

    public String minecraft() { return platform.minecraft(); }
    public String neoForge() { return platform.loaderVersion(); }

    public record Requirement(String id, String name, String version) {
        public Requirement {
            validateId(id);
            if (PlatformInfo.PROTECTED.contains(id)) {
                throw new IllegalArgumentException("Platform and diagnostic mod IDs are not install requirements");
            }
            if (name == null || name.isBlank() || name.length() > 128 || !name.equals(name.strip()) ||
                    name.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT ||
                            Character.getType(c) == Character.LINE_SEPARATOR || Character.getType(c) == Character.PARAGRAPH_SEPARATOR ||
                            c == '\u00a7' || c == '/' || c == '\\' || (c >= 0xd800 && c <= 0xdfff))) {
                throw new IllegalArgumentException("Invalid mod name");
            }
            validateVersion(version);
        }
    }

    static void validateId(String id) {
        if (id == null || !id.matches("[a-z][a-z0-9_-]{1,63}")) {
            throw new IllegalArgumentException("Invalid mod ID");
        }
    }

    static void validateVersion(String version) {
        if (version == null || !version.matches("[A-Za-z0-9][A-Za-z0-9._+~-]{0,95}") ||
                Set.of("unknown", "unspecified", "none").contains(version.toLowerCase(java.util.Locale.ROOT))) {
            throw new IllegalArgumentException("Invalid or unknown version");
        }
    }

    public String encode() {
        return modernEncoding().orElseGet(this::encodeLegacy);
    }

    /** A valid legacy manifest at the size limit may not fit with the additional loader fields. */
    public java.util.Optional<String> modernEncoding() {
        var modern = encodeFields(platform, requirements, false);
        return modern.length() <= MAX_CHARACTERS ? java.util.Optional.of(modern) : java.util.Optional.empty();
    }

    /** Schema 1 remains available for older clients on the currently supported loader. */
    public String encodeLegacy() {
        if (platform.loader() != ModLoader.NEOFORGE) throw new IllegalArgumentException("Legacy platform is NeoForge");
        return encodeFields(platform, requirements, true);
    }

    private static String encodeFields(PlatformInfo platform, List<Requirement> requirements, boolean legacy) {
        var root = new JsonObject();
        root.addProperty("schema", legacy ? 1 : 2);
        if (legacy) {
            root.addProperty("minecraft", platform.minecraft());
            root.addProperty("neoForge", platform.loaderVersion());
        } else root.add("platform", platform.json());
        var entries = new JsonArray();
        for (var requirement : requirements) {
            var entry = new JsonObject();
            entry.addProperty("id", requirement.id());
            entry.addProperty("name", requirement.name());
            entry.addProperty("version", requirement.version());
            entries.add(entry);
        }
        root.add("requirements", entries);
        return JSON.toJson(root);
    }

    public static Manifest decode(String json) {
        if (json == null || json.length() > MAX_CHARACTERS) {
            throw new IllegalArgumentException("Manifest exceeds size limit or is absent");
        }
        try (var reader = new JsonReader(new StringReader(json))) {
            reader.setLenient(false);
            var fields = new HashSet<String>();
            String minecraft = null;
            String neoForge = null;
            String schema = null;
            PlatformInfo platform = null;
            List<Requirement> requirements = null;
            reader.beginObject();
            while (reader.hasNext()) {
                String field = uniqueName(reader, fields);
                switch (field) {
                    case "schema" -> {
                        if (reader.peek() != JsonToken.NUMBER) {
                            throw new IllegalArgumentException("Unsupported manifest schema");
                        }
                        schema = reader.nextString();
                        if (!Set.of("1", "2").contains(schema)) throw new IllegalArgumentException("Unsupported manifest schema");
                    }
                    case "platform" -> platform = PlatformInfo.read(reader);
                    case "minecraft" -> minecraft = readString(reader);
                    case "neoForge" -> neoForge = readString(reader);
                    case "requirements" -> {
                        requirements = new ArrayList<>();
                        reader.beginArray();
                        while (reader.hasNext()) {
                            if (requirements.size() == MAX_REQUIREMENTS) {
                                throw new IllegalArgumentException("Too many requirements");
                            }
                            requirements.add(readRequirement(reader));
                        }
                        reader.endArray();
                    }
                    default -> throw new IllegalArgumentException("Unexpected manifest field");
                }
            }
            reader.endObject();
            var expected = "1".equals(schema) ? Set.of("schema", "minecraft", "neoForge", "requirements")
                    : Set.of("schema", "platform", "requirements");
            if (!fields.equals(expected) ||
                    reader.peek() != JsonToken.END_DOCUMENT) {
                throw new IllegalArgumentException("Incomplete manifest or trailing content");
            }
            return "1".equals(schema) ? new Manifest(minecraft, neoForge, requirements) : new Manifest(platform, requirements);
        } catch (IOException | IllegalStateException exception) {
            throw new IllegalArgumentException("Invalid manifest JSON", exception);
        }
    }

    private static Requirement readRequirement(JsonReader reader) throws IOException {
        var fields = new HashSet<String>();
        String id = null;
        String name = null;
        String version = null;
        reader.beginObject();
        while (reader.hasNext()) {
            switch (uniqueName(reader, fields)) {
                case "id" -> id = readString(reader);
                case "name" -> name = readString(reader);
                case "version" -> version = readString(reader);
                default -> throw new IllegalArgumentException("Unexpected requirement field");
            }
        }
        reader.endObject();
        return new Requirement(id, name, version);
    }

    private static String uniqueName(JsonReader reader, Set<String> fields) throws IOException {
        String field = reader.nextName();
        if (!fields.add(field)) {
            throw new IllegalArgumentException("Duplicate JSON field");
        }
        return field;
    }

    private static String readString(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.STRING) {
            throw new IllegalArgumentException("Expected a JSON string");
        }
        return reader.nextString();
    }

    public boolean matchesPlatform(ModInventory local) {
        return platform.matches(local);
    }

    public List<Difference> compare(ModInventory local) {
        if (!matchesPlatform(local)) {
            throw new IllegalArgumentException("Platform differs or is unknown");
        }
        var differences = new ArrayList<Difference>();
        for (var requirement : requirements) {
            String installed = local.versionOf(requirement.id()).orElse(null);
            if (!requirement.version().equals(installed)) {
                differences.add(new Difference(requirement, installed, direction(installed, requirement.version())));
            }
        }
        return List.copyOf(differences);
    }

    private static Difference.Kind direction(String installed, String required) {
        if (installed == null) {
            return Difference.Kind.MISSING;
        }
        if (installed.length() <= 96 && installed.matches("[0-9]+(?:\\.[0-9]+)*") &&
                required.matches("[0-9]+(?:\\.[0-9]+)*")) {
            String[] localParts = installed.split("\\.");
            String[] requiredParts = required.split("\\.");
            for (int index = 0; index < Math.max(localParts.length, requiredParts.length); index++) {
                var left = new BigInteger(index < localParts.length ? localParts[index] : "0");
                var right = new BigInteger(index < requiredParts.length ? requiredParts[index] : "0");
                int comparison = left.compareTo(right);
                if (comparison != 0) {
                    return comparison < 0 ? Difference.Kind.UPGRADE : Difference.Kind.DOWNGRADE;
                }
            }
        }
        return Difference.Kind.CHANGE;
    }
}
