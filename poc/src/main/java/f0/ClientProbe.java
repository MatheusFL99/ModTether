package f0;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.gui.ModMismatchDisconnectedScreen;
import net.neoforged.neoforge.common.NeoForge;

final class ClientProbe {
    static void register(IEventBus bus) {
        // Observe status before Quick Play, then let the real login run to collect the rejection.
        bus.addListener((FMLClientSetupEvent event) -> {
            var local = Probe.createVersion();
            Probe.LOG.info("F0 local={} preflight={}", local.orElse("absent"), Preflight.query(local));
        });
        NeoForge.EVENT_BUS.addListener((ScreenEvent.Opening event) -> {
            var screen = event.getNewScreen();
            if (screen instanceof ModMismatchDisconnectedScreen || screen instanceof DisconnectedScreen) {
                Probe.LOG.info("F0 end={}", screen.getClass().getSimpleName());
                Minecraft.getInstance().stop();
            }
        });
    }
}
