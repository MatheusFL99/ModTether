package dev.mcmoddownloader.smoke;

import com.mojang.logging.LogUtils;
import com.google.gson.JsonParser;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.protocol.StatusQuery;
import dev.mcmoddownloader.server.DownloaderServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.concurrent.CompletableFuture;
import net.minecraft.SharedConstants;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = LoadedMods.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class ServerSmoke {
    private static CompletableFuture<Manifest> status;

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        if ("server".equals(System.getProperty("mcmoddownloader.acceptance"))) {
            int ticks = event.getServer().getTickCount();
            if (ticks == 20) {
                var inventory = LoadedMods.snapshot();
                if (!inventory.versionOf("jade").orElseThrow().equals("26.1.12+neoforge")) throw new AssertionError("Wrong fixture");
                LogUtils.getLogger().info("F6.5 acceptance server ready");
            }
            if (ticks % 20 == 0 && (ticks >= 33000 || java.nio.file.Files.exists(java.nio.file.Path.of("stop-f65")))) {
                event.getServer().halt(false);
            }
            return;
        }
        if (event.getServer().getTickCount() == 20) {
            LogUtils.getLogger().info("F1 smoke: dedicated server ticking");
            var extensions = JsonParser.parseString(DownloaderServer.extendStatus("{}")).getAsJsonObject();
            var legacy = extensions.getAsJsonObject("mcmoddownloader");
            var modern = extensions.getAsJsonObject("mcmoddownloader_v2");
            if (legacy.get("schema").getAsInt() != 1 || modern.get("schema").getAsInt() != 2
                    || !Manifest.decode(legacy.toString()).equals(Manifest.decode(modern.toString()))) {
                throw new AssertionError("Inconsistent status publication");
            }
            status = CompletableFuture.supplyAsync(() -> {
                try (var query = new StatusQuery()) {
                    return query.query(new InetSocketAddress("127.0.0.1", 25586), "127.0.0.1", 25586,
                            SharedConstants.getCurrentVersion().protocolVersion()).orElseThrow();
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            });
        }
        if (status != null && status.isDone()) {
            var manifest = status.join();
            if (!manifest.platform().equals(BuildPlatform.TARGET)) throw new AssertionError("Unexpected server platform");
            LogUtils.getLogger().info("F6 platform smoke: dual publication and loopback query OK, NeoForge {}", manifest.neoForge());
            status = null;
            event.getServer().halt(false);
        }
    }
}
