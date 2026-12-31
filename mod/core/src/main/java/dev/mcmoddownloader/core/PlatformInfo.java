package dev.mcmoddownloader.core;

import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** A platform identity is data, not permission to install a different runtime. */
public record PlatformInfo(String minecraft, ModLoader loader, String loaderVersion) {
    public static final Set<String> PROTECTED = Set.of("minecraft", "mcmoddownloader", ModLoader.NEOFORGE.inventoryId(),
            ModLoader.FABRIC.inventoryId(), "java");
    private static final Set<String> FIELDS = Set.of("minecraft", "loader", "loaderVersion");

    public PlatformInfo {
        Manifest.validateVersion(minecraft);
        if (loader == null) throw new IllegalArgumentException("Missing loader");
        Manifest.validateVersion(loaderVersion);
    }

    public static PlatformInfo neoForge(String minecraft, String version) {
        return new PlatformInfo(minecraft, ModLoader.NEOFORGE, version);
    }

    public static PlatformInfo from(ModInventory inventory) {
        var versions = inventory.versions();
        return new PlatformInfo(versions.get("minecraft"), BuildPlatform.TARGET.loader(),
                versions.get(BuildPlatform.TARGET.loader().inventoryId()));
    }

    public boolean matches(ModInventory inventory) {
        return inventory != null && matches(inventory.versions());
    }

    public boolean matches(Map<String, String> versions) {
        return loader == BuildPlatform.TARGET.loader() && minecraft.equals(versions.get("minecraft"))
                && loaderVersion.equals(versions.get(loader.inventoryId()));
    }

    public String loaderLabel() { return loader.displayName() + " " + loaderVersion; }

    public JsonObject json() {
        var object = new JsonObject();
        object.addProperty("minecraft", minecraft);
        object.addProperty("loader", loader.id());
        object.addProperty("loaderVersion", loaderVersion);
        return object;
    }

    public static PlatformInfo read(JsonReader reader) throws IOException {
        var values = new HashMap<String, String>();
        reader.beginObject();
        while (reader.hasNext()) {
            var field = reader.nextName();
            if (!FIELDS.contains(field) || values.containsKey(field) || reader.peek() != JsonToken.STRING) {
                throw new IOException("Invalid platform field");
            }
            values.put(field, reader.nextString());
        }
        reader.endObject();
        if (!values.keySet().equals(FIELDS)) throw new IOException("Incomplete platform");
        return new PlatformInfo(values.get("minecraft"), ModLoader.parse(values.get("loader")), values.get("loaderVersion"));
    }
}
