package dev.mcmoddownloader.client;

import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.client.ConnectionFailures.Hint;
import dev.mcmoddownloader.mixin.MismatchAccessor;
import java.util.Comparator;
import java.util.HashMap;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.gui.ModMismatchDisconnectedScreen;

@EventBusSubscriber(modid = LoadedMods.MOD_ID, value = Dist.CLIENT)
public final class MissingChannels {
    private MissingChannels() {}

    @SubscribeEvent
    public static void onOpen(ScreenEvent.Opening event) {
        if (event.getNewScreen() instanceof TitleScreen || event.getNewScreen() instanceof JoinMultiplayerScreen) {
            ConnectionFailures.SESSION.cancel();
        }
        if (!(event.getNewScreen() instanceof ModMismatchDisconnectedScreen original)
                || event.getCurrentScreen() instanceof MissingModsScreen) return;
        var channels = ((MismatchAccessor) original).mcmoddownloader$channels();
        var loaded = LoadedMods.snapshot();
        var hints = new HashMap<String, Hint>();
        for (var entry : channels.entrySet()) {
            String id = entry.getKey().getNamespace();
            if (!id.matches("[a-z][a-z0-9_-]{1,63}") || loaded.versionOf(id).isPresent()) continue;
            var reason = entry.getValue().getContents();
            String name = id.replace('_', ' ');
            if (reason instanceof TranslatableContents wrapper
                    && wrapper.getKey().equals("neoforge.network.negotiation.failure.mod")
                    && wrapper.getArgs().length == 2 && wrapper.getArgs()[1] instanceof Component nested) {
                if (wrapper.getArgs()[0] instanceof String label && label.matches("[\\p{L}\\p{N} _.:+'()\\[\\]-]{1,80}")
                        && !label.isBlank()) name = label.strip();
                reason = nested.getContents();
            }
            if (reason instanceof TranslatableContents failure
                    && failure.getKey().equals("neoforge.network.negotiation.failure.missing.server.client")) {
                hints.putIfAbsent(id, new Hint(id, name));
                if (hints.size() > 64) {
                    ConnectionFailures.SESSION.cancel();
                    return;
                }
            }
        }
        var sorted = hints.values().stream().sorted(Comparator.comparing(Hint::name).thenComparing(Hint::id)).toList();
        var recovery = ConnectionFailures.SESSION.rejected(sorted);
        if (!sorted.isEmpty()) event.setNewScreen(new MissingModsScreen(original, sorted, recovery));
    }

    @SubscribeEvent
    public static void onJoined(ClientPlayerNetworkEvent.LoggingIn event) {
        ConnectionFailures.SESSION.joined();
    }
}
