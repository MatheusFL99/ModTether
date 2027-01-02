package dev.mcmoddownloader.client;

import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.core.ServerInventory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Session-only observations from rejected connections, separate from declared requirements. */
final class ConnectionFailures {
    static final ConnectionFailures SESSION = new ConnectionFailures();
    record Hint(String id, String name) {}
    record Recovery(String address, Map<String, ServerInventory.Entry> entries) {
        static final Recovery EMPTY = new Recovery("", Map.of());

        // Only IDs reported missing by the loader can become installation candidates.
        static Recovery match(String address, List<Hint> hints, Map<String, ServerInventory.Entry> inventory) {
            var matches = new HashMap<String, ServerInventory.Entry>();
            for (var hint : hints) {
                var entry = inventory.get(hint.id());
                if (entry != null && entry.id().equals(hint.id())) matches.put(hint.id(), entry);
            }
            return new Recovery(address, Map.copyOf(matches));
        }

        record Plan(Manifest manifest, Map<String, String> hashes) {}

        Plan plan(List<Hint> hints) {
            if (hints.isEmpty()) return null;
            var required = new ArrayList<Manifest.Requirement>();
            var hashes = new HashMap<String, String>();
            for (var hint : hints) {
                var entry = entries.get(hint.id());
                if (entry == null || entry.sha512().isEmpty()) return null;
                required.add(new Manifest.Requirement(entry.id(), entry.name(), entry.version()));
                hashes.put(entry.id(), entry.sha512());
            }
            try {
                return new Plan(new Manifest(BuildPlatform.TARGET, required), Map.copyOf(hashes));
            } catch (IllegalArgumentException oversized) {
                // A combined receipt may exceed the manifest limit. Individual review remains available.
                return null;
            }
        }
    }
    private final Map<String, List<Hint>> failures = new LinkedHashMap<>();
    private String connecting;
    private String address;
    private Map<String, ServerInventory.Entry> inventory = Map.of();

    private static String endpoint(String host, int port) {
        return host.toLowerCase(Locale.ROOT) + ":" + port;
    }

    void begin(String host, int port) {
        begin(host, port, endpoint(host, port), Map.of());
    }

    void begin(String host, int port, String address, Map<String, ServerInventory.Entry> inventory) {
        connecting = endpoint(host, port);
        this.address = address;
        this.inventory = Map.copyOf(inventory);
    }

    Recovery rejected(List<Hint> hints) {
        if (connecting == null) return Recovery.EMPTY;
        if (hints.isEmpty()) {
            failures.remove(connecting);
        } else {
            if (failures.size() >= 128 && !failures.containsKey(connecting)) {
                failures.remove(failures.keySet().iterator().next());
            }
            failures.put(connecting, List.copyOf(hints));
        }
        var recovery = Recovery.match(address, hints, inventory);
        cancel();
        return recovery;
    }

    void joined() {
        if (connecting != null) failures.remove(connecting);
        cancel();
    }

    void cancel() {
        connecting = null;
        address = null;
        inventory = Map.of();
    }

    List<Hint> hints(String host, int port) {
        return failures.getOrDefault(endpoint(host, port), List.of());
    }
}
