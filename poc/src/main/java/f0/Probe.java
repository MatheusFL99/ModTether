package f0;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.event.RegisterConfigurationTasksEvent;
import org.slf4j.Logger;

@Mod("f0probe")
public final class Probe {
    static final Logger LOG = LogUtils.getLogger();

    public Probe(IEventBus bus) {
        // Only the disposable development runs enable instrumentation.
        String mode = System.getProperty("f0.mode", "");
        if (mode.equals("client")) {
            ClientProbe.register(bus);
        } else if (mode.equals("publish") || mode.equals("control")) {
            NeoForge.EVENT_BUS.addListener((ServerStartedEvent event) -> {
                var server = event.getServer();
                String version = createVersion().orElseThrow();
                if (mode.equals("publish")) {
                    server.setMotd(Preflight.marker("create", version, Preflight.Scope.REQUIRED_BOTH)
                            .orElseThrow());
                }
                LOG.info("F0 server={} create={} motd={}", mode, version, server.getMotd());
            });
            bus.addListener((RegisterConfigurationTasksEvent event) -> LOG.info("F0 configuration tasks"));
            NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post event) -> {
                var server = event.getServer();
                if (server.getTickCount() % 20 == 0 && Files.exists(Path.of("stop-f0"))) {
                    server.halt(false);
                }
            });
        }
    }

    static Optional<String> createVersion() {
        return ModList.get().getModContainerById("create")
                .map(mod -> mod.getModInfo().getVersion().toString());
    }
}
