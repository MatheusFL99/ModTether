package dev.mcmoddownloader.core;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.junit.jupiter.api.Test;

class ServerPolicyTest {
    @Test
    void onlyExactAdministratorConfirmationCreatesRequirement() {
        var rules = new Properties();
        rules.setProperty("create", "required_both@6.0.10");
        var manifest = ServerPolicy.build(ManifestTest.local("6.0.10"), Map.of("create", "Create"), rules, ignored -> {});
        assertEquals(ManifestTest.createManifest(), manifest);
        rules.setProperty("create", "required_both@6.0.9");
        assertTrue(ServerPolicy.build(ManifestTest.local("6.0.10"), Map.of(), rules, ignored -> {}).requirements().isEmpty());
    }

    @Test
    void excludesOptionalSingleSidedUnknownAndAdministrativeExceptions() {
        var mods = new HashMap<>(ManifestTest.local("6.0.10").versions());
        mods.putAll(Map.of("optional_mod", "1", "client_mod", "1", "server_mod", "1", "uncertain_mod", "1"));
        var rules = new Properties();
        rules.setProperty("optional_mod", "optional");
        rules.setProperty("client_mod", "client_only");
        rules.setProperty("server_mod", "server_only");
        rules.setProperty("create", "exclude");
        var messages = new ArrayList<String>();
        var manifest = ServerPolicy.build(new ModInventory(mods), Map.of(), rules, messages::add);
        assertTrue(manifest.requirements().isEmpty());
        assertTrue(messages.containsAll(List.of("create excluded: exclude", "optional_mod excluded: optional",
                "client_mod excluded: client_only", "server_mod excluded: server_only", "uncertain_mod excluded: unknown")));
        assertFalse(manifest.encode().contains("uncertain_mod"));
    }

    @Test
    void defaultPolicyDoesNotInferCreateOrAnyOtherRequirement() {
        assertTrue(ServerPolicy.build(ManifestTest.local("6.0.10"), Map.of(), new Properties(), ignored -> {})
                .requirements().isEmpty());
    }

    @Test
    void absentAndStaleRulesStayExcludedWithReasons() {
        var rules = new Properties();
        rules.setProperty("create", "required_both@6.0.9");
        rules.setProperty("missing_mod", "required_both@1");
        var messages = new ArrayList<String>();
        assertTrue(ServerPolicy.build(ManifestTest.local("6.0.10"), Map.of(), rules, messages::add).requirements().isEmpty());
        assertTrue(messages.contains("create excluded: administrator confirmation is for another version"));
        assertTrue(messages.contains("missing_mod excluded: not loaded"));
    }

    @Test
    void rejectsMalformedPolicyAndMissingPlatformVersions() {
        var rules = new Properties();
        rules.setProperty("create", "required");
        assertThrows(IllegalArgumentException.class, () -> ServerPolicy.build(ManifestTest.local("6.0.10"), Map.of(), rules, ignored -> {}));
        rules.setProperty("create", "required_both@unknown");
        assertThrows(IllegalArgumentException.class, () -> ServerPolicy.build(ManifestTest.local("6.0.10"), Map.of(), rules, ignored -> {}));
        assertThrows(IllegalArgumentException.class, () -> ServerPolicy.build(new ModInventory(Map.of()), Map.of(), new Properties(), ignored -> {}));
    }
}
