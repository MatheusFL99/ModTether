package dev.mcmoddownloader.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Untrusted reference inventory. Presence in this list never makes a mod required. */
public final class ServerInventory {
    public static final int MAX_ENTRIES = 512;
    private static final int MAX_BYTES = 32768;
    private static final int MAX_BASE64 = 4 * ((MAX_BYTES + 2) / 3);

    private ServerInventory() {}

    public record Entry(String id, String name, String version, String sha512) {
        public Entry {
            new Manifest.Requirement(id, name, version);
            if (sha512 == null || !sha512.isEmpty() && !sha512.matches("[0-9a-f]{128}")) {
                throw new IllegalArgumentException("Invalid inventory hash");
            }
        }
    }

    /** Rules can hide a reference without making any remaining entry an install requirement. */
    public static Map<String, Entry> entries(ModInventory inventory, Map<String, String> names,
            Map<String, String> hashes, Properties rules) {
        var result = new HashMap<String, Entry>();
        for (var id : hashes.keySet()) {
            if (PlatformInfo.PROTECTED.contains(id) || !inventory.versions().containsKey(id)
                    || Set.of("exclude", "optional", "client_only", "server_only").contains(rules.getProperty(id, "unknown"))) continue;
            try {
                var entry = new Entry(id, names.getOrDefault(id, id), inventory.versions().get(id), hashes.get(id));
                result.put(id, entry);
            } catch (IllegalArgumentException invalidMetadata) {
                // Unrepresentable optional metadata cannot invalidate the declared diagnosis.
            }
        }
        return Map.copyOf(result);
    }

    public static String encode(Collection<Entry> entries) {
        return encode(entries, true);
    }

    /** Binary UTF fields and a shared raw SHA-512 table keep a full pack within status limits. */
    public static String encode(Collection<Entry> entries, boolean includeNames) {
        if (entries == null || entries.size() > MAX_ENTRIES) throw new IllegalArgumentException("Inventory exceeds entry limit");
        var ordered = entries.stream().sorted(java.util.Comparator.comparing(Entry::id)).toList();
        var ids = new HashSet<String>();
        var hashes = new LinkedHashMap<String, Integer>();
        for (var entry : ordered) {
            if (!ids.add(entry.id())) throw new IllegalArgumentException("Duplicate inventory ID");
            if (!entry.sha512().isEmpty()) hashes.computeIfAbsent(entry.sha512(), ignored -> hashes.size());
        }
        try {
            var bytes = new ByteArrayOutputStream();
            try (var out = new DataOutputStream(bytes)) {
                out.writeBoolean(includeNames);
                out.writeShort(hashes.size());
                for (var hash : hashes.keySet()) out.write(HexFormat.of().parseHex(hash));
                out.writeShort(ordered.size());
                for (var entry : ordered) {
                    out.writeUTF(entry.id());
                    if (includeNames) out.writeUTF(entry.name());
                    out.writeUTF(entry.version());
                    out.writeShort(entry.sha512().isEmpty() ? 65535 : hashes.get(entry.sha512()));
                }
            }
            if (bytes.size() > MAX_BYTES) throw new IllegalArgumentException("Inventory exceeds binary limit");
            var json = new JsonObject();
            json.addProperty("schema", 1);
            json.addProperty("data", Base64.getEncoder().encodeToString(bytes.toByteArray()));
            return json.toString();
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static Map<String, Entry> decode(JsonElement supplied) throws IOException {
        if (supplied == null || !supplied.isJsonObject()) throw new IOException("Invalid inventory extension");
        var json = supplied.getAsJsonObject();
        if (!json.keySet().equals(Set.of("schema", "data")) || !json.get("schema").toString().equals("1")
                || !json.get("data").isJsonPrimitive() || !json.get("data").getAsJsonPrimitive().isString()) {
            throw new IOException("Invalid inventory fields");
        }
        String text = json.get("data").getAsString();
        if (text.length() > MAX_BASE64) throw new IOException("Inventory exceeds encoded limit");
        try {
            byte[] bytes = Base64.getDecoder().decode(text);
            if (bytes.length > MAX_BYTES) throw new IOException("Inventory exceeds binary limit");
            try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
                int names = in.readUnsignedByte();
                if (names > 1) throw new IOException("Invalid inventory flags");
                int hashCount = in.readUnsignedShort();
                if (hashCount > MAX_ENTRIES) throw new IOException("Inventory exceeds hash limit");
                var hashes = new ArrayList<String>();
                var distinct = new HashSet<String>();
                for (int i = 0; i < hashCount; i++) {
                    byte[] hash = new byte[64];
                    in.readFully(hash);
                    String value = HexFormat.of().formatHex(hash);
                    if (!distinct.add(value)) throw new IOException("Duplicate inventory hash");
                    hashes.add(value);
                }
                int count = in.readUnsignedShort();
                if (count > MAX_ENTRIES || hashCount > count) throw new IOException("Invalid inventory count");
                var result = new HashMap<String, Entry>();
                var used = new HashSet<Integer>();
                for (int i = 0; i < count; i++) {
                    String id = in.readUTF();
                    String name = names == 1 ? in.readUTF() : id;
                    String version = in.readUTF();
                    int index = in.readUnsignedShort();
                    if (index != 65535 && index >= hashes.size()) throw new IOException("Invalid inventory hash reference");
                    String hash = index == 65535 ? "" : hashes.get(index);
                    if (index != 65535) used.add(index);
                    var entry = new Entry(id, name, version, hash);
                    if (result.putIfAbsent(id, entry) != null) throw new IOException("Duplicate inventory ID");
                }
                if (in.available() != 0 || used.size() != hashes.size()) throw new IOException("Trailing or unused inventory data");
                return Map.copyOf(result);
            }
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid inventory data", ex);
        }
    }
}
