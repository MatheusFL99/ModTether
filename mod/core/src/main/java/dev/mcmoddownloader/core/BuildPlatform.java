package dev.mcmoddownloader.core;

import java.io.IOException;
import java.util.Properties;

/** The build and the loader metadata share one exact target. Never take catalog filters from a server. */
public final class BuildPlatform {
    private static final Properties VALUES = load();
    public static final PlatformInfo TARGET = new PlatformInfo(VALUES.getProperty("minecraft"),
            ModLoader.parse(VALUES.getProperty("loader")), VALUES.getProperty("loaderVersion"));
    public static final String JAVA_VERSION = VALUES.getProperty("javaVersion");
    public static final String FML_VERSION = VALUES.getProperty("fmlVersion");

    private BuildPlatform() {}

    private static Properties load() {
        try (var input = BuildPlatform.class.getResourceAsStream("/mcmoddownloader-platform.properties")) {
            if (input == null) throw new IllegalStateException("Missing build platform");
            var values = new Properties();
            values.load(input);
            return values;
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }
}
