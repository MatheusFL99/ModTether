package dev.mcmoddownloader.core;

/** Only loaders with a working adapter can appear in accepted manifests or profiles. */
public enum ModLoader {
    NEOFORGE("neoforge", "NeoForge", 6),
    FABRIC("fabric", "Fabric", 4);

    private final String id;
    private final String displayName;
    private final int curseForgeType;

    ModLoader(String id, String displayName, int curseForgeType) {
        this.id = id;
        this.displayName = displayName;
        this.curseForgeType = curseForgeType;
    }

    public String id() { return id; }
    public String inventoryId() { return this == FABRIC ? "fabricloader" : id; }
    public String displayName() { return displayName; }
    public int curseForgeType() { return curseForgeType; }

    public static ModLoader parse(String id) {
        for (var loader : values()) if (loader.id.equals(id)) return loader;
        throw new IllegalArgumentException("Unsupported loader");
    }
}
