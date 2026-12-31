package dev.mcmoddownloader.core;

import java.util.ArrayList;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;

/** Explicit administrator decisions, bound to the exact loaded version. */
public final class ServerPolicy {
    private static final Set<String> EXCLUSIONS = Set.of("exclude", "optional", "client_only", "server_only", "unknown");

    private ServerPolicy() {}

    public static Manifest build(ModInventory inventory, Map<String, String> names, Properties rules, Consumer<String> log) {
        if (inventory == null || names == null || rules == null || log == null) {
            throw new IllegalArgumentException("Policy inputs are required");
        }
        for (String id : rules.stringPropertyNames()) {
            Manifest.validateId(id);
            String rule = rules.getProperty(id);
            if (!EXCLUSIONS.contains(rule) && !rule.startsWith("required_both@")) {
                throw new IllegalArgumentException("Unknown policy rule for " + id);
            }
            if (rule.startsWith("required_both@")) {
                Manifest.validateVersion(rule.substring("required_both@".length()));
            }
            if (!inventory.versions().containsKey(id)) {
                log.accept(id + " excluded: not loaded");
            }
        }
        var requirements = new ArrayList<Manifest.Requirement>();
        for (var entry : inventory.versions().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            String id = entry.getKey();
            if (PlatformInfo.PROTECTED.contains(id)) {
                continue;
            }
            String rule = rules.getProperty(id, "unknown");
            if (EXCLUSIONS.contains(rule)) {
                log.accept(id + " excluded: " + rule);
            } else if (rule.equals("required_both@" + entry.getValue())) {
                requirements.add(new Manifest.Requirement(id, names.getOrDefault(id, id), entry.getValue()));
                log.accept(id + " required: administrator confirmed exact loaded version");
            } else {
                log.accept(id + " excluded: administrator confirmation is for another version");
            }
        }
        return new Manifest(PlatformInfo.from(inventory), requirements);
    }
}
