package dev.mcmoddownloader.server;

final class StatusExtension {
    static final String UNAVAILABLE = "{\"error\":\"unavailable\"}";
    private static final String KEY = "\"mcmoddownloader\":";
    private static final int MAX_STATUS_LENGTH = 32767;

    private StatusExtension() {}

    // Keep vanilla fields byte-for-byte intact, including formatted descriptions and icons.
    static String append(String status, String manifest) {
        return append(status, manifest, "{}");
    }

    static String append(String status, String manifest, String hashes) {
        return append(status, manifest, hashes, null);
    }

    static String append(String status, String manifest, String hashes, String modern) {
        return append(status, manifest, hashes, modern, null, null);
    }

    static String append(String status, String manifest, String hashes, String modern, String inventory, String compactInventory) {
        String modernKey = "\"mcmoddownloader_v2\":";
        String inventoryKey = "\"mcmoddownloader_inventory\":";
        if (!status.startsWith("{") || !status.endsWith("}") || status.contains(KEY) || status.contains(modernKey)
                || status.contains(inventoryKey)) {
            return status;
        }
        String prefix = status.substring(0, status.length() - 1) + (status.length() == 2 ? "" : ",") + KEY;
        if (prefix.length() + manifest.length() + 1 > MAX_STATUS_LENGTH) {
            manifest = UNAVAILABLE;
        }
        if (prefix.length() + manifest.length() + 1 > MAX_STATUS_LENGTH) return status;
        String result = prefix + manifest;
        // F2 clients ignore the separate field. Prefer the diagnosis if space is tight.
        String key = "\"mcmoddownloader_sha512\":";
        if (!manifest.equals(UNAVAILABLE) && !hashes.equals("{}") && !status.contains(key)
                && result.length() + key.length() + hashes.length() + 2 <= MAX_STATUS_LENGTH) {
            result += "," + key + hashes;
        }
        if (!manifest.equals(UNAVAILABLE) && modern != null
                && result.length() + modernKey.length() + modern.length() + 2 <= MAX_STATUS_LENGTH) {
            result += "," + modernKey + modern;
        }
        if (!manifest.equals(UNAVAILABLE)) {
            for (String candidate : new String[] {inventory, compactInventory}) {
                if (candidate != null && result.length() + inventoryKey.length() + candidate.length() + 2 <= MAX_STATUS_LENGTH) {
                    result += "," + inventoryKey + candidate;
                    break;
                }
            }
        }
        return result + "}";
    }
}
