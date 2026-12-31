package dev.mcmoddownloader.server;

import com.mojang.logging.LogUtils;
import com.google.gson.JsonObject;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.install.Swap;
import dev.mcmoddownloader.core.ServerPolicy;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Properties;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;

@Mod(value = LoadedMods.MOD_ID, dist = Dist.DEDICATED_SERVER)
public final class DownloaderServer {
    private static final Logger LOG = LogUtils.getLogger();
    private record Publication(String manifest, String hashes, String modern) {}
    private static volatile Publication publication = new Publication(StatusExtension.UNAVAILABLE, "{}", null);

    public DownloaderServer() {
        NeoForge.EVENT_BUS.addListener(DownloaderServer::started);
    }

    private static void started(ServerStartedEvent event) {
        var inventory = LoadedMods.snapshot();
        LOG.info("MC Mod Downloader {} dedicated server started, {} loaded mods",
                inventory.versionOf(LoadedMods.MOD_ID).orElseThrow(), inventory.versions().size());
        var config = LoadedMods.configDirectory().resolve("mcmoddownloader.properties");
        var rules = new Properties();
        try {
            if (!Files.notExists(config)) {
                try (var reader = Files.newBufferedReader(config)) {
                    rules.load(reader);
                }
            }
            var names = LoadedMods.names();
            var result = ServerPolicy.build(inventory, names, rules, LOG::info);
            var files = LoadedMods.files();
            var hashes = new JsonObject();
            for (var mod : result.requirements()) {
                var file = files.get(mod.id());
                if (file == null) continue;
                try {
                    hashes.addProperty(mod.id(), Swap.sha512(file));
                } catch (IOException ex) {
                    LOG.warn("Manual installation only for {}", mod.id(), ex);
                }
            }
            publication = new Publication(result.encodeLegacy(), hashes.toString(), result.modernEncoding().orElse(null));
            LOG.info("Publishing {} confirmed multiplayer requirements", result.requirements().size());
        } catch (IOException | IllegalArgumentException ex) {
            publication = new Publication(StatusExtension.UNAVAILABLE, "{}", null);
            LOG.warn("Cannot publish multiplayer requirements. Check mcmoddownloader.properties", ex);
        }
    }

    public static String extendStatus(String status) {
        var current = publication;
        return StatusExtension.append(status, current.manifest(), current.hashes(), current.modern());
    }
}
