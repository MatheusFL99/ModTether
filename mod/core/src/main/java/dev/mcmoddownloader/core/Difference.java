package dev.mcmoddownloader.core;

/** An exact-version difference, without assuming the loader would reject a login. */
public record Difference(Manifest.Requirement requirement, String localVersion, Kind kind) {
    public enum Kind { MISSING, UPGRADE, DOWNGRADE, CHANGE }
}
