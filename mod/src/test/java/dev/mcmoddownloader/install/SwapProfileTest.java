package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SwapProfileTest {
    @TempDir Path temporary;
    private static final String OUT = "outgoing.jar", IN = "incoming.jar";

    @Test void batchWaitsForOwnerThenAppliesAndRollsBackWithPersonalModsPreserved() throws Exception {
        Path game = instance();
        var before = Swap.snapshot(game);
        var inactive = Swap.disabled(game);
        Process owner = owner(game);
        try {
            ready(owner, game);
            assertEquals("WAITING", Swap.status(game));
            assertEquals(before, Swap.snapshot(game));
            assertEquals(inactive, Swap.disabled(game));
            assertThrows(IOException.class, () -> Swap.recover(game));
        } finally { stop(owner, game); }
        waitFor(() -> SwapTest.helperFinished(game, "APPLIED"));
        assertEquals(Map.of(IN, inactive.get(IN), "personal.jar", before.get("personal.jar")), Swap.snapshot(game));
        assertEquals(Map.of(OUT, before.get(OUT)), Swap.disabled(game));
        Path tx = Swap.current(game);
        assertEquals(before.get(OUT), Swap.sha512(tx.resolve("backup").resolve(OUT)));
        assertEquals(inactive.get(IN), Swap.sha512(tx.resolve("backup").resolve(IN)));
        assertEquals("(2) " + OUT, Swap.history(game).getFirst().localFile());
        Swap.rollback(game);
        assertEquals(before, Swap.snapshot(game));
        assertEquals(inactive, Swap.disabled(game));
        assertEquals("personal", Files.readString(game.resolve("mods/personal.jar")));
        Swap.rollback(game);
    }

    @Test void confirmationChecksProfileUnderWriteLockAndPreservesFilesOnFailure() throws Exception {
        Path game = instance();
        var before = Swap.snapshot(game);
        var inactive = Swap.disabled(game);
        boolean[] called = {false};
        assertThrows(IOException.class, () -> schedule(game, () -> {
            called[0] = true;
            try (var channel = Swap.lockChannel(game.resolve(".mcmoddownloader"))) {
                assertThrows(java.nio.channels.OverlappingFileLockException.class, channel::tryLock);
            }
            throw new IOException("Profile changed");
        }));
        assertTrue(called[0]);
        assertEquals("NONE", Swap.status(game));
        assertEquals(before, Swap.snapshot(game));
        assertEquals(inactive, Swap.disabled(game));
    }

    @Test void confirmationRejectsStaleInventoriesUnsafeNamesAndOverlappingChanges() throws Exception {
        Path game = instance();
        var active = Swap.snapshot(game);
        var inactive = Swap.disabled(game);
        String hash = active.get(OUT);
        for (String name : java.util.List.of("../bad.jar", "a/b.jar", "NUL.jar", "a?.jar")) {
            assertThrows(IOException.class, () -> Swap.scheduleProfile(game, Map.of(), Map.of(name, hash), active, inactive, () -> {}));
        }
        assertThrows(IOException.class, () -> Swap.scheduleProfile(game, Map.of(OUT, hash), Map.of(OUT, hash), active, inactive, () -> {}));
        assertThrows(IOException.class, () -> Swap.scheduleProfile(game, Map.of(), Map.of(), active, inactive, () -> {}));
        assertThrows(IOException.class, () -> Swap.scheduleProfile(game, inactive, Map.of(OUT, hash), Map.of(), inactive, () -> {}));
        assertThrows(IOException.class, () -> Swap.scheduleProfile(game, inactive, Map.of(OUT, hash), active, Map.of(), () -> {}));
        assertThrows(IOException.class, () -> Swap.scheduleProfile(game, inactive, Map.of(OUT, hash), active, inactive, null));
        assertEquals(active, Swap.snapshot(game));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void pinnedSourceBlocksBothDirectionsBeforeScheduling() throws Exception {
        for (boolean enable : new boolean[] {false, true}) {
            Path game = instance();
            String hash = enable ? Swap.disabled(game).get(IN) : Swap.snapshot(game).get(OUT);
            pin(game, hash);
            assertThrows(IOException.class, () -> schedule(game, () -> {}));
            assertEquals("NONE", Swap.status(game));
            assertTrue(Files.exists(game.resolve("mods").resolve(OUT)));
            assertFalse(Files.exists(game.resolve("mods").resolve(IN)));
        }
    }

    @Test void confirmationRejectsExceedingEitherInventoryLimit() throws Exception {
        Path game = instance();
        for (int index = 2; index < 1024; index++) Files.writeString(game.resolve("mods/mod-" + index + ".jar"), "file");
        var active = Swap.snapshot(game);
        var inactive = Swap.disabled(game);
        assertThrows(IOException.class, () -> Swap.scheduleProfile(game, inactive, Map.of(), active, inactive, () -> {}));
        assertEquals("NONE", Swap.status(game));
        Path another = instance();
        String hash = Swap.disabled(another).get(IN);
        Path bucket = disabledPath(another, IN, hash).getParent();
        for (int index = 1; index < 1024; index++) Files.writeString(bucket.resolve("mod-" + index + ".jar"), "incoming");
        var anotherActive = Swap.snapshot(another);
        var anotherInactive = Swap.disabled(another);
        assertThrows(IOException.class, () -> Swap.scheduleProfile(another, Map.of(), Map.of(OUT, anotherActive.get(OUT)),
                anotherActive, anotherInactive, () -> {}));
        assertEquals("NONE", Swap.status(another));
    }

    @Test void helperRevalidatesNewPinsAndBothInventoriesWithoutMovingAnyFile() throws Exception {
        for (int change = 0; change < 3; change++) {
            Path game = instance();
            var active = Swap.snapshot(game);
            var inactive = Swap.disabled(game);
            Process owner = owner(game);
            try {
                ready(owner, game);
                if (change == 0) pin(game, inactive.get(IN));
                else if (change == 1) Files.writeString(game.resolve("mods/personal.jar"), "changed");
                else {
                    Path extra = Files.writeString(game.resolve("extra.tmp"), "extra");
                    String hash = Swap.sha512(extra);
                    Files.move(extra, Files.createDirectories(game.resolve(".mcmoddownloader/disabled").resolve(hash)).resolve("extra.jar"));
                }
            } finally { stop(owner, game); }
            waitFor(() -> SwapTest.helperFinished(game, "ROLLED_BACK"));
            assertEquals(active.get(OUT), Swap.sha512(game.resolve("mods").resolve(OUT)));
            assertEquals(inactive.get(IN), Swap.disabled(game).get(IN));
            assertFalse(Files.exists(game.resolve("mods").resolve(IN)));
        }
    }

    @Test void partialApplicationRecoversEntireBatchAndCanBeRepeated() throws Exception {
        Path game = instance();
        var before = Swap.snapshot(game);
        var inactive = Swap.disabled(game);
        Path tx = interrupted(game);
        Files.move(game.resolve("mods").resolve(OUT), disabledPath(game, OUT, before.get(OUT)));
        pin(game, before.get(OUT));
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals(before, Swap.snapshot(game));
        assertEquals(inactive, Swap.disabled(game));
        assertEquals(before.get(OUT), Swap.sha512(tx.resolve("backup").resolve(OUT)));
        Swap.recover(game);
    }

    @Test void interruptedRestorationResumesAndRetainsPartialCopy() throws Exception {
        Path game = instance();
        var before = Swap.snapshot(game);
        var inactive = Swap.disabled(game);
        Path tx = interrupted(game);
        Files.move(game.resolve("mods").resolve(OUT), tx.resolve("retired").resolve(OUT));
        Files.move(disabledPath(game, IN, inactive.get(IN)), game.resolve("mods").resolve(IN));
        Files.writeString(tx.resolve("state"), "ROLLING_BACK");
        Files.writeString(Files.createDirectory(tx.resolve("restore")).resolve(OUT), "partial");
        Swap.recover(game);
        assertEquals(before, Swap.snapshot(game));
        assertEquals(inactive, Swap.disabled(game));
        try (var files = Files.list(tx.resolve("discard"))) {
            assertEquals("partial", Files.readString(files.findFirst().orElseThrow()));
        }
    }

    @Test void recoveryAcceptsTemporaryDisabledOverflowFromInterruptedBatch() throws Exception {
        Path game = instance();
        var active = Swap.snapshot(game);
        String hash = Swap.disabled(game).get(IN);
        Path bucket = disabledPath(game, IN, hash).getParent();
        for (int index = 1; index < 1024; index++) Files.writeString(bucket.resolve("mod-" + index + ".jar"), "incoming");
        var inactive = Swap.disabled(game);
        interrupted(game);
        Files.move(game.resolve("mods").resolve(OUT), disabledPath(game, OUT, active.get(OUT)));
        assertThrows(IOException.class, () -> Swap.disabled(game));
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals(active, Swap.snapshot(game));
        assertEquals(inactive, Swap.disabled(game));
    }

    @Test void rollbackPreflightsWholeBatchAndPreservesExternallyEditedFiles() throws Exception {
        Path game = instance();
        var before = Swap.snapshot(game);
        var inactive = Swap.disabled(game);
        Path tx = interrupted(game);
        Files.move(game.resolve("mods").resolve(OUT), disabledPath(game, OUT, before.get(OUT)));
        Files.move(disabledPath(game, IN, inactive.get(IN)), game.resolve("mods").resolve(IN));
        Files.writeString(game.resolve("mods").resolve(IN), "user changed");
        assertThrows(IOException.class, () -> Swap.recover(game));
        assertEquals("user changed", Files.readString(game.resolve("mods").resolve(IN)));
        assertFalse(Files.exists(game.resolve("mods").resolve(OUT)));
        assertEquals(before.get(OUT), Swap.sha512(tx.resolve("backup").resolve(OUT)));
        assertEquals(inactive.get(IN), Swap.sha512(tx.resolve("backup").resolve(IN)));
        assertEquals("RECOVERY_REQUIRED", Swap.status(game));
    }

    private Path instance() throws IOException {
        Path game = Files.createDirectory(temporary.resolve(UUID.randomUUID().toString()));
        Files.createDirectory(game.resolve("mods"));
        Files.writeString(game.resolve("mods").resolve(OUT), "outgoing");
        Files.writeString(game.resolve("mods/personal.jar"), "personal");
        Path incoming = Files.writeString(game.resolve("incoming.tmp"), "incoming");
        Files.move(incoming, disabledPath(game, IN, Swap.sha512(incoming)));
        return game;
    }

    private static Path disabledPath(Path game, String name, String hash) throws IOException {
        return Files.createDirectories(game.resolve(".mcmoddownloader/disabled").resolve(hash)).resolve(name);
    }

    private static void pin(Path game, String hash) throws IOException {
        Files.writeString(Files.createDirectories(game.resolve(".mcmoddownloader/pins")).resolve(hash), hash);
    }

    private static void schedule(Path game, Swap.ProfileCheck check) throws IOException {
        var active = Swap.snapshot(game);
        var inactive = Swap.disabled(game);
        Swap.scheduleProfile(game, Map.of(IN, inactive.get(IN)), Map.of(OUT, active.get(OUT)), active, inactive, check);
    }

    private static Process owner(Path game) throws Exception {
        String executable = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win") ? "java.exe" : "java";
        String classpath = Path.of(Swap.class.getProtectionDomain().getCodeSource().getLocation().toURI()) + java.io.File.pathSeparator
                + Path.of(SwapProfileTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", executable).toString(), "-cp", classpath,
                Owner.class.getName(), game.toString()).redirectErrorStream(true)
                .redirectOutput(game.resolve("profile-owner.log").toFile()).start();
    }

    private static void ready(Process process, Path game) throws Exception {
        waitFor(() -> Files.exists(game.resolve("profile-ready")) || !process.isAlive());
        assertTrue(process.isAlive(), () -> {
            try { return Files.readString(game.resolve("profile-owner.log")); }
            catch (IOException exception) { return exception.toString(); }
        });
    }

    private static void stop(Process process, Path game) throws Exception {
        Files.writeString(game.resolve("profile-stop"), "stop");
        if (!process.waitFor(15, TimeUnit.SECONDS)) process.destroyForcibly();
    }

    private static Path interrupted(Path game) throws IOException {
        var active = Swap.snapshot(game);
        var inactive = Swap.disabled(game);
        Path tx = Swap.stage(game).getParent();
        Path backup = Files.createDirectory(tx.resolve("backup"));
        Files.createDirectory(tx.resolve("retired"));
        Files.copy(game.resolve("mods").resolve(OUT), backup.resolve(OUT));
        Files.copy(disabledPath(game, IN, inactive.get(IN)), backup.resolve(IN));
        try (var output = new DataOutputStream(Files.newOutputStream(tx.resolve("plan")))) {
            output.writeInt(0x4d434435); output.writeLong(Long.MAX_VALUE); output.writeUTF(Instant.EPOCH.toString());
            writeSnapshot(output, Map.of(IN, inactive.get(IN)));
            writeSnapshot(output, Map.of(OUT, active.get(OUT)));
            writeSnapshot(output, active);
            writeSnapshot(output, inactive);
        }
        Files.writeString(tx.resolve("state"), "APPLYING");
        Files.writeString(game.resolve(".mcmoddownloader/pending"), tx.getFileName().toString());
        return tx;
    }

    private static void writeSnapshot(DataOutputStream output, Map<String, String> snapshot) throws IOException {
        output.writeInt(snapshot.size());
        for (var entry : snapshot.entrySet()) { output.writeUTF(entry.getKey()); output.writeUTF(entry.getValue()); }
    }

    private interface Condition { boolean test() throws Exception; }
    private static void waitFor(Condition condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.test()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for profile helper");
            Thread.sleep(50);
        }
    }

    public static final class Owner {
        public static void main(String[] args) throws Exception {
            Path game = Path.of(args[0]);
            Swap.protect(game);
            schedule(game, () -> {});
            Files.writeString(game.resolve("profile-ready"), "ready");
            while (Files.notExists(game.resolve("profile-stop"))) Thread.sleep(50);
        }
    }
}
