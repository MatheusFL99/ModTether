package dev.mcmoddownloader.server;

import com.mojang.logging.LogUtils;
import com.google.gson.JsonObject;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.install.Swap;
import dev.mcmoddownloader.core.ServerPolicy;
import dev.mcmoddownloader.core.ServerInventory;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Properties;
import java.util.HashMap;
import java.util.Collection;
import java.nio.file.Path;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;

@Mod(value = LoadedMods.MOD_ID, dist = Dist.DEDICATED_SERVER)
public final class DownloaderServer {
    private static final Logger LOG = LogUtils.getLogger();
    private record Publication(String manifest, String hashes, String modern, String inventory, String compactInventory) {}
    private static volatile Publication publication = new Publication(StatusExtension.UNAVAILABLE, "{}", null, null, null);

    public DownloaderServer() {
        NeoForge.EVENT_BUS.addListener(DownloaderServer::started);
    }

    private static void started(ServerStartedEvent event) {
        var inventory = LoadedMods.snapshot();
        LOG.info("ModTether {} dedicated server started, {} loaded mods",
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
            var fileHashes = new HashMap<Path, String>();
            var referenceHashes = new HashMap<String, String>();
            for (var entry : files.entrySet()) {
                var file = entry.getValue();
                if (!fileHashes.containsKey(file)) {
                    try { fileHashes.put(file, Swap.sha512(file)); }
                    catch (IOException ex) {
                        fileHashes.put(file, "");
                        LOG.warn("No automatic file identity for {}", entry.getKey(), ex);
                    }
                }
                referenceHashes.put(entry.getKey(), fileHashes.get(file));
            }
            var hashes = new JsonObject();
            for (var mod : result.requirements()) {
                var hash = referenceHashes.getOrDefault(mod.id(), "");
                if (!hash.isEmpty()) hashes.addProperty(mod.id(), hash);
            }
            var reference = ServerInventory.entries(inventory, names, referenceHashes, rules);
            publication = new Publication(result.encodeLegacy(), hashes.toString(), result.modernEncoding().orElse(null),
                    encodeInventory(reference.values(), true), encodeInventory(reference.values(), false));
            LOG.info("Publishing {} confirmed multiplayer requirements", result.requirements().size());
            LOG.info("Publishing {} reference inventory entries", reference.size());
        } catch (IOException | IllegalArgumentException ex) {
            publication = new Publication(StatusExtension.UNAVAILABLE, "{}", null, null, null);
            LOG.warn("Cannot publish multiplayer requirements. Check mcmoddownloader.properties", ex);
        }
    }

    public static String extendStatus(String status) {
        var current = publication;
        return StatusExtension.append(status, current.manifest(), current.hashes(), current.modern(), current.inventory(), current.compactInventory());
    }

    private static String encodeInventory(Collection<ServerInventory.Entry> entries, boolean names) {
        try { return ServerInventory.encode(entries, names); }
        catch (IllegalArgumentException ex) {
            LOG.warn("Reference inventory exceeds advertisement limits (names={})", names);
            return null;
        }
    }
}
