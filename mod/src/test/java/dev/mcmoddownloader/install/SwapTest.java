package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SwapTest {
    @TempDir Path temporary;

    // State is committed before the helper exits its guarded transaction. Do not
    // race the helper with a subsequent rollback or another test operation.
    static boolean helperFinished(Path game, String expected) throws IOException {
        Path root = game.resolve(".mcmoddownloader");
        if (!Swap.status(game).equals(expected) || Files.exists(root.resolve("pending"))) return false;
        try (var channel = java.nio.channels.FileChannel.open(root.resolve("client.lock"),
                java.nio.file.StandardOpenOption.WRITE);
             var lock = channel.tryLock()) {
            return lock != null && Swap.status(game).equals(expected) && Files.notExists(root.resolve("pending"))
                    && helperOutputClosed(Swap.current(game).resolve("helper.log"));
        } catch (java.nio.channels.OverlappingFileLockException busy) {
            return false;
        }
    }


    // On Windows the helper may release client.lock just before the JVM closes
    // its inherited stdout handle. Wait for helper.log to be openable
    // without sharing writes before the JUnit TempDir extension attempts cleanup.
    private static boolean helperOutputClosed(Path log) throws IOException {
        if (!System.getProperty("os.name").startsWith("Windows")) return true;
        try (var ignored = java.nio.channels.FileChannel.open(log,
                java.nio.file.StandardOpenOption.READ, com.sun.nio.file.ExtendedOpenOption.NOSHARE_WRITE)) {
            return true;
        } catch (java.nio.file.FileSystemException busy) {
            return false;
        }
    }

    @Test
    void windowsHelperOutputMustCloseBeforeCleanup() throws IOException {
        Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"));
        Path log = Files.writeString(temporary.resolve("helper.log"), "done");
        try (var writer = java.nio.channels.FileChannel.open(log, java.nio.file.StandardOpenOption.WRITE)) {
            assertFalse(helperOutputClosed(log));
        }
        assertTrue(helperOutputClosed(log));
    }

    @Test
    void temporaryFixtureUsesCanonicalDirectory() throws IOException {
        var root = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath().normalize();
        assertEquals(root.toRealPath(), root, "The test JVM must use a canonical temporary root");
        assertEquals(temporary.toRealPath(), temporary.toAbsolutePath().normalize());
        assertTrue(temporary.toRealPath().startsWith(root));
    }

    @Test
    void stagingAloneDoesNotChangeActiveFiles() throws Exception {
        Path game = instance();
        Path stage = Swap.stage(game);
        Files.writeString(stage.resolve("new-a.jar"), "new-a");
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        assertEquals("NONE", Swap.status(game));
        assertFalse(stage.startsWith(game.resolve("mods")));
    }

    @Test
    void historyIgnoresUnscheduledWorkAndIsolatesCorruptJournals() throws Exception {
        Path game = instance();
        assertTrue(Swap.history(game).isEmpty());
        assertFalse(Files.exists(game.resolve(".mcmoddownloader")));
        Swap.stage(game);
        var tx = interrupted(game, "APPLIED");
        Files.setLastModifiedTime(tx.resolve("state"), java.nio.file.attribute.FileTime.from(Instant.EPOCH));
        var invalid = Swap.stage(game).getParent();
        Files.writeString(invalid.resolve("state"), "APPLIED");
        Files.writeString(invalid.resolve("plan"), "bad journal");
        var history = Swap.history(game);
        assertEquals(List.of("UNREADABLE", "APPLIED"), history.stream().map(Swap.History::status).toList());
        assertEquals(3, history.getLast().items().size());
        assertEquals("old-a.jar", history.getLast().items().getFirst().oldFilename());
        assertEquals(tx, Swap.current(game));
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
    }

    @Test
    void historyLimitsRecordsAndTreatsIntermediateStatesAsRecoveryRequired() throws Exception {
        Path game = instance();
        var tx = interrupted(game, "APPLYING");
        for (int i = 1; i <= 51; i++) {
            var copy = Swap.stage(game).getParent();
            Files.copy(tx.resolve("plan"), copy.resolve("plan"));
            Files.writeString(copy.resolve("state"), "WAITING");
            Files.setLastModifiedTime(copy.resolve("state"), java.nio.file.attribute.FileTime.from(Instant.ofEpochSecond(i)));
        }
        var history = Swap.history(game);
        assertEquals(50, history.size());
        assertEquals("RECOVERY_REQUIRED", history.getFirst().status());
        assertEquals(Instant.ofEpochSecond(3), history.getLast().time());
    }

    @Test
    void helperWaitsForRealJvmExitThenAppliesAndRestoresWholeBatch() throws Exception {
        Path game = instance();
        Process owner = owner(game, runtimeClasses());
        try {
            waitFor(() -> Files.exists(game.resolve("owner-ready")));
            assertTrue(owner.isAlive());
            assertEquals("WAITING", Swap.status(game));
            assertEquals("WAITING", Swap.history(game).getFirst().status());
            assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
            assertEquals("old-b", Files.readString(game.resolve("mods/same.jar")));
            assertFalse(Files.exists(game.resolve("mods/new-a.jar")));
            assertThrows(IOException.class, () -> Swap.recover(game));
            assertThrows(IOException.class, () -> Swap.rollback(game));
            Path duplicate = Swap.stage(game);
            Files.writeString(duplicate.resolve("duplicate.jar"), "duplicate");
            assertThrows(IOException.class, () -> Swap.schedule(game, duplicate,
                    List.of(new Swap.Item("duplicate.jar", Swap.sha512(duplicate.resolve("duplicate.jar")), null, null))));
        } finally {
            Files.writeString(game.resolve("owner-stop"), "stop");
            if (!owner.waitFor(15, TimeUnit.SECONDS)) owner.destroyForcibly();
        }
        waitFor(() -> SwapTest.helperFinished(game, "APPLIED"));
        assertFalse(Files.exists(game.resolve("mods/old-a.jar")));
        assertEquals("new-a", Files.readString(game.resolve("mods/new-a.jar")));
        assertEquals("new-b", Files.readString(game.resolve("mods/same.jar")));
        assertEquals("addition", Files.readString(game.resolve("mods/addition.jar")));
        assertEquals("personal", Files.readString(game.resolve("mods/personal.jar")));
        Path tx = Swap.current(game);
        assertEquals("old-a", Files.readString(tx.resolve("backup/old-a.jar")));
        assertEquals("old-b", Files.readString(tx.resolve("backup/same.jar")));
        Swap.rollback(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals("ROLLED_BACK", Swap.history(game).getFirst().status());
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        assertEquals("old-b", Files.readString(game.resolve("mods/same.jar")));
        assertFalse(Files.exists(game.resolve("mods/new-a.jar")));
        assertFalse(Files.exists(game.resolve("mods/addition.jar")));
        assertEquals("old-a", Files.readString(tx.resolve("backup/old-a.jar")));
        Swap.rollback(game);
    }

    @Test
    void extractsHelperWhenLoadedFromJar() throws Exception {
        Path jar = temporary.resolve("standalone.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) { addClass(output, Swap.class); }
        String testClasses = Path.of(SwapTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        Path game = instance();
        Process owner = owner(game, jar + java.io.File.pathSeparator + testClasses);
        try {
            waitFor(() -> Files.exists(game.resolve("owner-ready")));
        } finally {
            Files.writeString(game.resolve("owner-stop"), "stop");
            if (!owner.waitFor(15, TimeUnit.SECONDS)) owner.destroyForcibly();
        }
        waitFor(() -> SwapTest.helperFinished(game, "APPLIED"));
        assertEquals("new-a", Files.readString(game.resolve("mods/new-a.jar")));
    }

    @Test
    void destinationCollisionAndBadHashLeaveOriginalsUntouched() throws Exception {
        Path game = instance();
        Path stage = Swap.stage(game);
        Files.writeString(stage.resolve("new-a.jar"), "new-a");
        Swap.Item item = replacement(game, stage);
        Files.writeString(game.resolve("mods/new-a.jar"), "other");
        assertThrows(IOException.class, () -> Swap.schedule(game, stage, List.of(item)));
        assertEquals("other", Files.readString(game.resolve("mods/new-a.jar")));
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        Files.delete(game.resolve("mods/new-a.jar"));
        Files.writeString(stage.resolve("new-a.jar"), "corrupt");
        assertThrows(IOException.class, () -> Swap.schedule(game, stage, List.of(item)));
        assertEquals("NONE", Swap.status(game));
    }

    @Test
    void changedOriginalAfterConsentAbortsBatch() throws Exception {
        Path game = instance();
        Process owner = owner(game, runtimeClasses());
        try {
            waitFor(() -> Files.exists(game.resolve("owner-ready")));
            Files.writeString(game.resolve("mods/old-a.jar"), "user-change");
        } finally {
            Files.writeString(game.resolve("owner-stop"), "stop");
            if (!owner.waitFor(15, TimeUnit.SECONDS)) owner.destroyForcibly();
        }
        waitFor(() -> SwapTest.helperFinished(game, "ROLLED_BACK"));
        assertEquals("user-change", Files.readString(game.resolve("mods/old-a.jar")));
        assertEquals("old-b", Files.readString(game.resolve("mods/same.jar")));
        assertFalse(Files.exists(game.resolve("mods/new-a.jar")));
        assertFalse(Files.exists(game.resolve("mods/addition.jar")));
    }

    @Test
    void recoversCrashAfterFirstMoveOfMultiFileBatch() throws Exception {
        Path game = instance();
        Path tx = interrupted(game, "APPLYING");
        Files.move(game.resolve("mods/old-a.jar"), tx.resolve("removed/old-a.jar"));
        Files.move(tx.resolve("ready/new-a.jar"), game.resolve("mods/new-a.jar"));
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        assertEquals("old-b", Files.readString(game.resolve("mods/same.jar")));
        assertEquals("personal", Files.readString(game.resolve("mods/personal.jar")));
        assertFalse(Files.exists(game.resolve("mods/new-a.jar")));
        assertEquals("old-a", Files.readString(tx.resolve("backup/old-a.jar")));
        Swap.recover(game);
    }

    @Test
    void recoversCrashWhileRestoringSameFilename() throws Exception {
        Path game = instance();
        Path tx = interrupted(game, "ROLLING_BACK");
        Files.move(game.resolve("mods/same.jar"), tx.resolve("removed/same.jar"));
        Files.move(tx.resolve("ready/same.jar"), tx.resolve("retired/same.jar"));
        Files.copy(tx.resolve("backup/same.jar"), game.resolve("mods/same.jar"));
        Files.writeString(tx.resolve("undo-same.jar"), "done");
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals("old-b", Files.readString(game.resolve("mods/same.jar")));
    }

    @Test
    void interruptedBackupCopyDuringRollbackCanBeRetriedWithoutLosingOriginal() throws Exception {
        Path game = instance();
        Path tx = interrupted(game, "ROLLING_BACK");
        Files.move(game.resolve("mods/old-a.jar"), tx.resolve("removed/old-a.jar"));
        Files.writeString(tx.resolve("restore-old-a.jar"), "partial");
        Files.writeString(tx.resolve("undo-new-a.jar"), "done");
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        assertEquals("old-a", Files.readString(tx.resolve("backup/old-a.jar")));
        try (var files = Files.list(tx.resolve("discard"))) {
            List<Path> discarded = files.toList();
            assertEquals(1, discarded.size());
            assertEquals("partial", Files.readString(discarded.getFirst()));
        }
    }

    @Test
    void recoveryStopsIfInstalledFileWasModifiedByUser() throws Exception {
        Path game = instance();
        Path tx = interrupted(game, "APPLYING");
        Files.move(game.resolve("mods/old-a.jar"), tx.resolve("removed/old-a.jar"));
        Files.move(tx.resolve("ready/new-a.jar"), game.resolve("mods/new-a.jar"));
        Files.writeString(game.resolve("mods/new-a.jar"), "user-change");
        assertThrows(IOException.class, () -> Swap.recover(game));
        assertEquals("RECOVERY_REQUIRED", Swap.status(game));
        assertEquals("user-change", Files.readString(game.resolve("mods/new-a.jar")));
        assertEquals("old-a", Files.readString(tx.resolve("backup/old-a.jar")));
        assertEquals("old-b", Files.readString(game.resolve("mods/same.jar")));
    }

    @Test
    void interruptedPreparationNeedsNoBackupToPreserveActiveSet() throws Exception {
        Path game = instance();
        Path tx = interrupted(game, "PREPARING");
        Files.delete(tx.resolve("backup/old-a.jar"));
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        assertFalse(Files.exists(game.resolve("mods/new-a.jar")));
    }

    @Test
    void rejectsUnsafeFilenamesAndDuplicateOrOverlappingBatches() throws Exception {
        String hash = "a".repeat(128);
        for (String name : List.of("../bad.jar", "bad\\file.jar", "C:bad.jar", "CON.jar", "con.test.jar", "file.jar.exe", "/bad.jar", "a\n.jar")) {
            assertThrows(IllegalArgumentException.class, () -> new Swap.Item(name, hash, null, null), name);
        }
        assertThrows(IllegalArgumentException.class, () -> new Swap.Item("a.jar", "bad", null, null));
        assertThrows(IllegalArgumentException.class, () -> new Swap.Item("a.jar", hash, "b.jar", null));
        Path game = instance();
        Path stage = Swap.stage(game);
        Swap.Item one = new Swap.Item("a.jar", hash, null, null);
        assertThrows(IOException.class, () -> Swap.schedule(game, stage, List.of(one, one)));
        assertThrows(IOException.class, () -> Swap.schedule(game, stage, List.of(one, new Swap.Item("A.jar", hash, null, null))));
        assertThrows(IOException.class, () -> Swap.schedule(game, stage,
                List.of(one, new Swap.Item("b.jar", hash, "a.jar", hash))));
        assertEquals("NONE", Swap.status(game));
    }

    @Test
    void rejectsStagingFromAnotherInstanceAndOversizedJournal() throws Exception {
        Path game = instance();
        Path stage = Swap.stage(instance());
        assertThrows(IOException.class, () -> Swap.schedule(game, stage, List.of(new Swap.Item("new.jar", "a".repeat(128), null, null))));
        Path tx = interrupted(game, "APPLYING");
        Files.write(tx.resolve("plan"), new byte[1024 * 1024 + 1]);
        assertThrows(IOException.class, () -> Swap.recover(game));
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
    }

    @Test
    void refusesSymbolicLinkDirectoriesAndFiles() throws Exception {
        Path game = instance();
        Path target = temporary.resolve("external");
        Files.createDirectory(target);
        Path link = game.resolve("linked");
        try { Files.createSymbolicLink(link, target); }
        catch (IOException | UnsupportedOperationException exception) { Assumptions.abort("Symbolic links unavailable: " + exception); }
        assertThrows(IOException.class, () -> Swap.stage(link));
        Path file = target.resolve("external.jar");
        Files.writeString(file, "external");
        Path linkedFile = game.resolve("mods/linked.jar");
        Files.createSymbolicLink(linkedFile, file);
        assertThrows(IOException.class, () -> Swap.sha512(linkedFile));
        assertEquals("external", Files.readString(file));
    }

    @Test
    void refusesWindowsJunctionWithoutRequiringSymlinkPrivilege() throws Exception {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win"));
        Path game = instance();
        Path external = Files.createDirectory(temporary.resolve("junction-target"));
        Path junction = game.resolve("junction");
        Path command = Path.of(System.getenv("SystemRoot"), "System32", "cmd.exe");
        Process process = new ProcessBuilder(command.toString(), "/d", "/c", "mklink", "/J", junction.toString(), external.toString())
                .redirectErrorStream(true).redirectOutput(game.resolve("junction.log").toFile()).start();
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(0, process.exitValue(), new String(Files.readAllBytes(game.resolve("junction.log")), java.nio.charset.StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> Swap.stage(junction));
        try (var files = Files.list(external)) { assertEquals(0, files.count()); }
    }

    @Test
    void originalHelperResumesAfterSecondClientExits() throws Exception {
        Path game = instance();
        // Simulate the window between releasing client.lock and the original process exiting.
        Process first = owner(game, runtimeClasses(), "handoff");
        Process second = null;
        try {
            waitFor(() -> Files.exists(game.resolve("handoff-ready")));
            second = owner(game, runtimeClasses(), "protect");
            waitFor(() -> Files.exists(game.resolve("owner-ready")));
            Files.writeString(game.resolve("handoff-stop"), "stop");
            assertTrue(first.waitFor(15, TimeUnit.SECONDS));
            assertEquals(0, first.exitValue());
            assertThrows(IOException.class, () -> Swap.recover(game));
            assertThrows(IOException.class, () -> Swap.rollback(game));
            assertTrue(second.isAlive());
            assertEquals("WAITING", Swap.status(game));
            assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        } finally {
            Files.writeString(game.resolve("handoff-stop"), "stop");
            Files.writeString(game.resolve("owner-stop"), "stop");
            if (!first.waitFor(15, TimeUnit.SECONDS)) first.destroyForcibly();
            if (second != null && !second.waitFor(15, TimeUnit.SECONDS)) second.destroyForcibly();
        }
        Path log = Swap.current(game).resolve("helper.log");
        try {
            waitFor(() -> SwapTest.helperFinished(game, "APPLIED"));
        } catch (AssertionError timeout) {
            fail("Helper state " + Swap.status(game) + " / " + (Files.exists(log) ? Files.readString(log) : "missing helper.log"), timeout);
        }
        assertEquals("new-a", Files.readString(game.resolve("mods/new-a.jar")));
        assertEquals("old-a", Files.readString(Swap.current(game).resolve("backup/old-a.jar")));
    }

    @Test
    void secondClientJvmPreventsRecoveryAndRollbackUntilItExits() throws Exception {
        Path game = instance();
        Path tx = interrupted(game, "APPLIED");
        Files.move(game.resolve("mods/old-a.jar"), tx.resolve("removed/old-a.jar"));
        Files.move(game.resolve("mods/same.jar"), tx.resolve("removed/same.jar"));
        for (String name : List.of("new-a.jar", "same.jar", "addition.jar")) Files.move(tx.resolve("ready").resolve(name), game.resolve("mods").resolve(name));
        Process client = owner(game, runtimeClasses(), "protect");
        try {
            waitFor(() -> Files.exists(game.resolve("owner-ready")));
            assertThrows(IOException.class, () -> Swap.recover(game));
            assertThrows(IOException.class, () -> Swap.rollback(game));
            assertEquals("new-a", Files.readString(game.resolve("mods/new-a.jar")));
            assertEquals("new-b", Files.readString(game.resolve("mods/same.jar")));
            assertEquals("APPLIED", Swap.status(game));
        } finally {
            Files.writeString(game.resolve("owner-stop"), "stop");
            if (!client.waitFor(15, TimeUnit.SECONDS)) client.destroyForcibly();
        }
        Swap.rollback(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
    }

    @Test
    void clientInitializationRefusesIntermediateState() throws Exception {
        Path game = instance();
        interrupted(game, "APPLYING");
        Process client = owner(game, runtimeClasses(), "protect");
        assertTrue(client.waitFor(15, TimeUnit.SECONDS));
        assertNotEquals(0, client.exitValue());
        assertFalse(Files.exists(game.resolve("owner-ready")));
        assertTrue(Files.readString(game.resolve("owner.log")).contains("Recover the interrupted installation"));
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
    }

    @Test
    void clientInitializationRefusesStateChangedAfterJvmStarted() throws Exception {
        Path game = instance();
        Path tx = interrupted(game, "ROLLED_BACK");
        Process client = owner(game, runtimeClasses(), "delayed-protect");
        try {
            waitFor(() -> Files.exists(game.resolve("before-protect")));
            Files.setLastModifiedTime(tx.resolve("state"), java.nio.file.attribute.FileTime.from(Instant.now().plusSeconds(1)));
            Files.writeString(game.resolve("allow-protect"), "continue");
            assertTrue(client.waitFor(15, TimeUnit.SECONDS));
            assertNotEquals(0, client.exitValue());
            assertFalse(Files.exists(game.resolve("owner-ready")));
            assertTrue(Files.readString(game.resolve("owner.log")).contains("Installation state changed after this JVM started"));
        } finally {
            if (client.isAlive()) client.destroyForcibly();
        }
        // A rejected client releases its instance lock.
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
    }

    @Test
    void snapshotDetectsChangesToPreservedModsDuringReview() throws Exception {
        Path game = instance();
        Path stage = Swap.stage(game);
        List<Swap.Item> batch = batch(game, stage);
        var reviewed = Swap.snapshot(game);
        Files.writeString(game.resolve("mods/personal.jar"), "changed-personal");
        assertThrows(IOException.class, () -> Swap.schedule(game, stage, batch, reviewed));
        assertEquals("NONE", Swap.status(game));
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        assertEquals("changed-personal", Files.readString(game.resolve("mods/personal.jar")));
    }

    @Test
    void snapshotDetectsNewJarAfterSchedulingBeforeHelperApplies() throws Exception {
        Path game = instance();
        Process owner = owner(game, runtimeClasses());
        try {
            waitFor(() -> Files.exists(game.resolve("owner-ready")));
            Files.writeString(game.resolve("mods/unreviewed.jar"), "unreviewed");
        } finally {
            Files.writeString(game.resolve("owner-stop"), "stop");
            if (!owner.waitFor(15, TimeUnit.SECONDS)) owner.destroyForcibly();
        }
        waitFor(() -> SwapTest.helperFinished(game, "ROLLED_BACK"));
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        assertEquals("unreviewed", Files.readString(game.resolve("mods/unreviewed.jar")));
        assertFalse(Files.exists(game.resolve("mods/new-a.jar")));
    }

    @Test
    void pinAddedAfterSchedulingPreventsTraditionalReplacement() throws Exception {
        Path game = instance();
        Process owner = owner(game, runtimeClasses());
        try {
            waitFor(() -> Files.exists(game.resolve("owner-ready")));
            Path pins = Files.createDirectories(game.resolve(".mcmoddownloader/pins"));
            Files.writeString(pins.resolve(Swap.sha512(game.resolve("mods/old-a.jar"))), "pinned");
        } finally {
            Files.writeString(game.resolve("owner-stop"), "stop");
            if (!owner.waitFor(15, TimeUnit.SECONDS)) owner.destroyForcibly();
        }
        waitFor(() -> SwapTest.helperFinished(game, "ROLLED_BACK"));
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        assertEquals("old-b", Files.readString(game.resolve("mods/same.jar")));
        assertFalse(Files.exists(game.resolve("mods/new-a.jar")));
    }

    @Test
    void explicitRollbackRespectsPinsWhileInterruptedRecoveryRestoresConsistency() throws Exception {
        Path game = instance();
        Path tx = interrupted(game, "APPLIED");
        Files.move(game.resolve("mods/old-a.jar"), tx.resolve("removed/old-a.jar"));
        Files.move(game.resolve("mods/same.jar"), tx.resolve("removed/same.jar"));
        for (String name : List.of("new-a.jar", "same.jar", "addition.jar")) {
            Files.move(tx.resolve("ready").resolve(name), game.resolve("mods").resolve(name));
        }
        Path pins = Files.createDirectories(game.resolve(".mcmoddownloader/pins"));
        Files.writeString(pins.resolve(Swap.sha512(game.resolve("mods/new-a.jar"))), "pinned");
        assertThrows(IOException.class, () -> Swap.rollback(game));
        assertEquals("APPLIED", Swap.status(game));
        assertEquals("new-a", Files.readString(game.resolve("mods/new-a.jar")));
        Files.writeString(tx.resolve("state"), "APPLYING");
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        assertFalse(Files.exists(game.resolve("mods/new-a.jar")));
    }

    @Test
    void lockedOriginalOnWindowsLeavesEntireBatchUnchanged() throws Exception {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win"));
        Path game = instance();
        Process owner = owner(game, runtimeClasses());
        Process locker = null;
        try {
            waitFor(() -> Files.exists(game.resolve("owner-ready")));
            Path script = game.resolve("lock.ps1");
            Files.writeString(script, "param($source, $ready, $stop)\n$ErrorActionPreference = 'Stop'\n" +
                    "$held = [IO.File]::Open($source, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::None)\n" +
                    "try { [IO.File]::WriteAllText($ready, 'ready'); while (-not [IO.File]::Exists($stop)) { Start-Sleep -Milliseconds 50 } } finally { $held.Dispose() }\n");
            Path powershell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
            locker = new ProcessBuilder(powershell.toString(), "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.toString(),
                    game.resolve("mods/old-a.jar").toString(), game.resolve("lock-ready").toString(), game.resolve("lock-stop").toString())
                    .redirectErrorStream(true).redirectOutput(game.resolve("lock.log").toFile()).start();
            waitFor(() -> Files.exists(game.resolve("lock-ready")));
            Files.writeString(game.resolve("owner-stop"), "stop");
            assertTrue(owner.waitFor(15, TimeUnit.SECONDS));
            waitFor(() -> SwapTest.helperFinished(game, "ROLLED_BACK"));
        } finally {
            Files.writeString(game.resolve("owner-stop"), "stop");
            if (!owner.waitFor(15, TimeUnit.SECONDS)) owner.destroyForcibly();
            Files.writeString(game.resolve("lock-stop"), "stop");
            if (locker != null && !locker.waitFor(15, TimeUnit.SECONDS)) locker.destroyForcibly();
        }
        assertEquals("old-a", Files.readString(game.resolve("mods/old-a.jar")));
        assertEquals("old-b", Files.readString(game.resolve("mods/same.jar")));
        assertFalse(Files.exists(game.resolve("mods/new-a.jar")));
    }

    private Path instance() throws IOException {
        Path game = Files.createDirectory(temporary.resolve(UUID.randomUUID().toString()));
        Files.createDirectory(game.resolve("mods"));
        Files.writeString(game.resolve("mods/old-a.jar"), "old-a");
        Files.writeString(game.resolve("mods/same.jar"), "old-b");
        Files.writeString(game.resolve("mods/personal.jar"), "personal");
        return game;
    }

    private static Swap.Item replacement(Path game, Path stage) throws IOException {
        return new Swap.Item("new-a.jar", Swap.sha512(stage.resolve("new-a.jar")), "old-a.jar", Swap.sha512(game.resolve("mods/old-a.jar")));
    }

    private static List<Swap.Item> batch(Path game, Path stage) throws IOException {
        Files.writeString(stage.resolve("new-a.jar"), "new-a");
        Files.writeString(stage.resolve("same.jar"), "new-b");
        Files.writeString(stage.resolve("addition.jar"), "addition");
        return List.of(replacement(game, stage), new Swap.Item("same.jar", Swap.sha512(stage.resolve("same.jar")),
                "same.jar", Swap.sha512(game.resolve("mods/same.jar"))), new Swap.Item("addition.jar", Swap.sha512(stage.resolve("addition.jar")), null, null));
    }

    private static Path interrupted(Path game, String state) throws Exception {
        Path stage = Swap.stage(game);
        Path tx = stage.getParent();
        List<Swap.Item> batch = batch(game, stage);
        Files.createDirectory(tx.resolve("backup"));
        Files.createDirectory(tx.resolve("ready"));
        Files.createDirectory(tx.resolve("removed"));
        Files.createDirectory(tx.resolve("retired"));
        for (Swap.Item item : batch) {
            Files.copy(stage.resolve(item.filename()), tx.resolve("ready").resolve(item.filename()));
            if (item.oldFilename() != null) Files.copy(game.resolve("mods").resolve(item.oldFilename()), tx.resolve("backup").resolve(item.oldFilename()));
        }
        try (DataOutputStream output = new DataOutputStream(Files.newOutputStream(tx.resolve("plan")))) {
            output.writeInt(0x4d434433); output.writeLong(Long.MAX_VALUE); output.writeUTF(Instant.EPOCH.toString()); output.writeInt(batch.size());
            for (Swap.Item item : batch) {
                output.writeUTF(item.filename()); output.writeUTF(item.sha512()); output.writeBoolean(item.oldFilename() != null);
                if (item.oldFilename() != null) { output.writeUTF(item.oldFilename()); output.writeUTF(item.oldSha512()); }
            }
            var snapshot = Swap.snapshot(game);
            output.writeInt(snapshot.size());
            for (var entry : snapshot.entrySet()) { output.writeUTF(entry.getKey()); output.writeUTF(entry.getValue()); }
        }
        Files.writeString(tx.resolve("state"), state);
        Files.writeString(game.resolve(".mcmoddownloader/pending"), tx.getFileName().toString());
        return tx;
    }

    private static Process owner(Path game, String classpath) throws IOException {
        return owner(game, classpath, "schedule");
    }

    private static Process owner(Path game, String classpath, String mode) throws IOException {
        String executable = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win") ? "java.exe" : "java";
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", executable).toString(), "-cp", classpath,
                Owner.class.getName(), game.toString(), mode).redirectErrorStream(true)
                .redirectOutput(game.resolve(mode.equals("handoff") ? "handoff.log" : "owner.log").toFile()).start();
    }

    private static String runtimeClasses() throws Exception {
        return Path.of(Swap.class.getProtectionDomain().getCodeSource().getLocation().toURI()) + java.io.File.pathSeparator +
                Path.of(SwapTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private interface Condition { boolean test() throws Exception; }

    private static void waitFor(Condition condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.test()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for helper. Inspect owner.log and helper.log in the test instance");
            Thread.sleep(50);
        }
    }

    private static void addClass(JarOutputStream output, Class<?> type) throws Exception {
        String resource = type.getName().replace('.', '/') + ".class";
        output.putNextEntry(new JarEntry(resource));
        try (var input = type.getResourceAsStream("/" + resource)) { assertNotNull(input); input.transferTo(output); }
        output.closeEntry();
        for (Class<?> nested : type.getDeclaredClasses()) addClass(output, nested);
    }

    public static final class Owner {
        public static void main(String[] args) throws Exception {
            Path game = Path.of(args[0]);
            if (args[1].equals("delayed-protect")) {
                Files.writeString(game.resolve("before-protect"), "ready");
                while (Files.notExists(game.resolve("allow-protect"))) Thread.sleep(50);
            }
            boolean handoff = args[1].equals("handoff");
            if (!handoff) Swap.protect(game);
            if (!args[1].equals("protect")) {
                Path stage = Swap.stage(game);
                Swap.schedule(game, stage, batch(game, stage));
            }
            String prefix = handoff ? "handoff-" : "owner-";
            Files.writeString(game.resolve(prefix + "ready"), "ready");
            while (Files.notExists(game.resolve(prefix + "stop"))) Thread.sleep(50);
        }
    }
}
