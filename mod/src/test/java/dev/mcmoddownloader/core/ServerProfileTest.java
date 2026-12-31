package dev.mcmoddownloader.core;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ServerProfileTest {
    private static ServerProfile profile(Map<String, String> mods) {
        return new ServerProfile("1.21.1", "21.1.269", mods);
    }

    @Test void legacyConstructorRepresentsTheExactNeoForgePlatform() {
        var platform = new PlatformInfo("1.21.1", ModLoader.NEOFORGE, "21.1.269");
        var saved = new ServerProfile(platform, Map.of());
        assertEquals(profile(Map.of()), saved);
        assertEquals(platform.minecraft(), saved.minecraft());
        assertEquals(platform.loaderVersion(), saved.neoForge());
        assertThrows(IllegalArgumentException.class, () -> new ServerProfile(null, Map.of()));
    }

    @Test void onlyDirectExternalModsAreSelectable() {
        var inventory = new ModInventory(Map.of("minecraft", "1.21.1", "neoforge", "21.1.269",
                "mcmoddownloader", "1", "internal", "1", "create", "6.0.10", "second", "1",
                "embedded", "4", "builtin", "1"));
        var file = Path.of("create.jar");
        var manager = Path.of("manager.jar");
        var result = ServerProfile.capture(inventory, Map.of("create", file, "second", file, "embedded", file,
                "mcmoddownloader", manager, "internal", manager),
                Set.of("minecraft", "neoforge", "mcmoddownloader", "internal", "create", "second", "builtin"));
        assertEquals(profile(Map.of("create", "6.0.10", "second", "1")), result);
    }

    @Test void reportsMissingChangedExtraAndMatchingPreferencesWithoutChangingEitherSet() {
        var saved = profile(Map.of("create", "6.0.10", "jade", "1", "absent", "1"));
        var active = profile(Map.of("create", "6.0.9", "jade", "1", "personal", "2"));
        var entries = saved.compare(active);
        assertEquals(List.of("absent", "create", "personal", "jade"), entries.stream().map(ServerProfile.Entry::id).toList());
        assertEquals(List.of(ServerProfile.Status.values()), entries.stream().map(ServerProfile.Entry::status).toList());
        assertEquals("6.0.10", entries.get(1).saved());
        assertEquals("6.0.9", entries.get(1).active());
        assertEquals("2", active.mods().get("personal"));
        assertFalse(saved.mods().containsKey("personal"));
        assertTrue(profile(Map.of()).compare(profile(Map.of())).isEmpty());
    }

    @Test void platformDifferencesPreventMisleadingComparisons() {
        var saved = profile(Map.of());
        for (var active : List.of(new ServerProfile("1.21.2", "21.1.269", Map.of()),
                new ServerProfile("1.21.1", "21.1.270", Map.of()))) {
            assertFalse(saved.samePlatform(active));
            assertThrows(IllegalArgumentException.class, () -> saved.compare(active));
        }
    }

    @Test void rejectsMalformedProtectedAndOversizedEntriesAndKeepsAnImmutableSnapshot() {
        for (String id : List.of("minecraft", "neoforge", "mcmoddownloader", "../escape", "ab\n")) {
            assertThrows(IllegalArgumentException.class, () -> profile(Map.of(id, "1")));
        }
        assertThrows(IllegalArgumentException.class, () -> profile(Map.of("create", "a\nb")));
        var mods = new HashMap<String, String>();
        for (int i = 0; i < ServerProfile.MAX_MODS; i++) mods.put("mod" + i, "1");
        var snapshot = profile(mods);
        mods.put("another", "2");
        assertThrows(IllegalArgumentException.class, () -> profile(mods));
        assertEquals(ServerProfile.MAX_MODS, snapshot.mods().size());
        assertThrows(UnsupportedOperationException.class, snapshot.mods()::clear);
    }
}
