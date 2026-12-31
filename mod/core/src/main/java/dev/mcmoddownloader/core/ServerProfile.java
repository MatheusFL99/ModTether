package dev.mcmoddownloader.core;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** A player's local preferences. This is never a server requirement or an installation plan. */
public record ServerProfile(PlatformInfo platform, Map<String, String> mods) {
    public static final int MAX_MODS = 512;

    public ServerProfile(String minecraft, String neoForge, Map<String, String> mods) {
        this(PlatformInfo.neoForge(minecraft, neoForge), mods);
    }

    public String minecraft() { return platform.minecraft(); }
    public String neoForge() { return platform.loaderVersion(); }

    public ServerProfile {
        if (platform == null) throw new IllegalArgumentException("Missing profile platform");
        if (mods == null || mods.size() > MAX_MODS) throw new IllegalArgumentException("Invalid profile size");
        var copy = new TreeMap<String, String>();
        mods.forEach((id, version) -> {
            Manifest.validateId(id);
            if (platform.loader() == ModLoader.NEOFORGE && id.contains("-")
                    || PlatformInfo.PROTECTED.contains(id) || version == null || !version.matches("[A-Za-z0-9][A-Za-z0-9._+~-]{0,127}")) {
                throw new IllegalArgumentException("Invalid profile entry");
            }
            copy.put(id, version);
        });
        mods = Collections.unmodifiableMap(copy);
    }

    public static ServerProfile capture(ModInventory inventory, Map<String, Path> files, Set<String> direct) {
        var mods = new TreeMap<String, String>();
        files.forEach((id, path) -> {
            if (direct.contains(id) && PlatformInfo.PROTECTED.stream().noneMatch(key -> path.equals(files.get(key)))) {
                mods.put(id, inventory.versionOf(id).orElseThrow());
            }
        });
        return new ServerProfile(PlatformInfo.from(inventory), mods);
    }

    public boolean samePlatform(ServerProfile active) {
        return platform.equals(active.platform);
    }

    public enum Status { MISSING, DIFFERENT, EXTRA, MATCH }
    public record Entry(String id, String saved, String active) {
        public Status status() {
            if (active == null) return Status.MISSING;
            if (saved == null) return Status.EXTRA;
            return saved.equals(active) ? Status.MATCH : Status.DIFFERENT;
        }
    }

    public List<Entry> compare(ServerProfile active) {
        if (!samePlatform(active)) throw new IllegalArgumentException("Different platform");
        var ids = new TreeSet<>(mods.keySet());
        ids.addAll(active.mods.keySet());
        var entries = new ArrayList<Entry>();
        for (var id : ids) entries.add(new Entry(id, mods.get(id), active.mods.get(id)));
        entries.sort(Comparator.comparing(Entry::status));
        return List.copyOf(entries);
    }
}
