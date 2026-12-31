package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SwapLocalTest {
    @TempDir Path temporary;
    private static final String NAME = "Example Mod [1.21.1] (copy).JAR";

    @Test
    @org.junit.jupiter.api.condition.EnabledOnOs(org.junit.jupiter.api.condition.OS.WINDOWS)
    void recoveryRetriesTransientWindowsStateLockAndFailsClosedOnPersistentLock() throws Exception {
        Path game = instance();
        Path source = game.resolve("mods").resolve(NAME);
        String hash = Swap.sha512(source);
        Path tx = interrupted(game, Swap.LocalAction.DISABLE, NAME, hash);
        Path state = tx.resolve("state");
        try (var reader = java.nio.channels.FileChannel.open(state, java.nio.file.StandardOpenOption.READ,
                com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE)) {
            assertThrows(java.nio.file.AccessDeniedException.class, () -> Swap.recover(game));
            assertEquals("APPLYING", Files.readString(state));
            assertEquals(hash, Swap.sha512(source));
            assertEquals(hash, Swap.sha512(tx.resolve("backup").resolve(NAME)));
            try (var entries = Files.list(tx)) {
                assertFalse(entries.anyMatch(file -> file.getFileName().toString().startsWith("state.tmp-")));
            }
        }
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            java.util.concurrent.Future<?> recovery;
            try (var reader = java.nio.channels.FileChannel.open(state, java.nio.file.StandardOpenOption.READ,
                    com.sun.nio.file.ExtendedOpenOption.NOSHARE_DELETE)) {
                recovery = executor.submit(() -> { Swap.recover(game); return null; });
                waitFor(() -> {
                    try (var entries = Files.list(tx)) {
                        return entries.anyMatch(file -> file.getFileName().toString().startsWith("state.tmp-"));
                    }
                });
                Thread.sleep(50);
                assertFalse(recovery.isDone());
            }
            recovery.get(5, TimeUnit.SECONDS);
        }
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals(hash, Swap.sha512(source));
        assertEquals(hash, Swap.sha512(tx.resolve("backup").resolve(NAME)));
    }

    @Test void disableEnableAndRemoveWaitForExitAndHaveRecoverableBackups() throws Exception {
        Path game = instance();
        String hash = Swap.sha512(game.resolve("mods").resolve(NAME));
        runAction(game, Swap.LocalAction.DISABLE, NAME, hash);
        var record = Swap.history(game).getFirst();
        assertEquals(Swap.LocalAction.DISABLE, record.action());
        assertEquals(NAME, record.localFile());
        assertTrue(record.items().isEmpty());
        assertEquals(Map.of(NAME, hash), Swap.disabled(game));
        assertFalse(Files.exists(game.resolve("mods").resolve(NAME)));
        assertEquals(hash, Swap.sha512(Swap.current(game).resolve("backup").resolve(NAME)));
        Swap.rollback(game);
        assertTrue(Swap.disabled(game).isEmpty());
        assertEquals(hash, Swap.sha512(game.resolve("mods").resolve(NAME)));
        runAction(game, Swap.LocalAction.DISABLE, NAME, hash);
        runAction(game, Swap.LocalAction.ENABLE, NAME, hash);
        assertTrue(Swap.disabled(game).isEmpty());
        Swap.rollback(game);
        assertEquals(Map.of(NAME, hash), Swap.disabled(game));
        runAction(game, Swap.LocalAction.REMOVE_DISABLED, NAME, hash);
        assertTrue(Swap.disabled(game).isEmpty());
        assertEquals(hash, Swap.sha512(Swap.current(game).resolve("removed").resolve(NAME)));
        Swap.rollback(game);
        assertEquals(Map.of(NAME, hash), Swap.disabled(game));
        runAction(game, Swap.LocalAction.ENABLE, NAME, hash);
        runAction(game, Swap.LocalAction.REMOVE_ACTIVE, NAME, hash);
        assertFalse(Files.exists(game.resolve("mods").resolve(NAME)));
        Swap.rollback(game);
        assertEquals(hash, Swap.sha512(game.resolve("mods").resolve(NAME)));
        assertEquals("personal", Files.readString(game.resolve("mods/personal.jar")));
    }

    @Test void disabledInventoryChecksHashesNamesDirectoriesAndEmptyBuckets() throws Exception {
        Path game = instance();
        String hash = Swap.sha512(game.resolve("mods").resolve(NAME));
        Path bucket = Files.createDirectories(game.resolve(".mcmoddownloader/disabled").resolve(hash));
        assertTrue(Swap.disabled(game).isEmpty());
        Files.copy(game.resolve("mods").resolve(NAME), bucket.resolve(NAME));
        assertEquals(Map.of(NAME, hash), Swap.disabled(game));
        Files.writeString(bucket.resolve(NAME), "changed");
        assertThrows(IOException.class, () -> Swap.disabled(game));
        Files.copy(game.resolve("mods").resolve(NAME), bucket.resolve(NAME), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Path second = Files.createDirectories(bucket.resolveSibling("a".repeat(128)));
        Files.copy(bucket.resolve(NAME), second.resolve(NAME));
        assertThrows(IOException.class, () -> Swap.disabled(game));
    }

    @Test void localReviewRejectsUnsafePathsChangedSnapshotsAndDestinationCollisions() throws Exception {
        Path game = instance();
        String hash = Swap.sha512(game.resolve("mods").resolve(NAME));
        var before = Swap.snapshot(game);
        for (String unsafe : List.of("../bad.jar", "a/b.jar", "a\\b.jar", "C:bad.jar", "NUL.jar", "bad?.jar", "bad\n.jar")) {
            assertThrows(IOException.class, () -> Swap.scheduleLocal(game, Swap.LocalAction.DISABLE, unsafe, hash, before));
        }
        Files.writeString(game.resolve("mods/extra.jar"), "extra");
        assertThrows(IOException.class, () -> Swap.scheduleLocal(game, Swap.LocalAction.DISABLE, NAME, hash, before));
        Path bucket = Files.createDirectories(game.resolve(".mcmoddownloader/disabled").resolve(hash));
        Files.copy(game.resolve("mods").resolve(NAME), bucket.resolve(NAME));
        assertThrows(IOException.class, () -> Swap.scheduleLocal(game, Swap.LocalAction.DISABLE, NAME, hash, Swap.snapshot(game)));
        assertThrows(IOException.class, () -> Swap.scheduleLocal(game, Swap.LocalAction.ENABLE, NAME, hash, Swap.snapshot(game)));
        assertEquals("NONE", Swap.status(game));
    }

    @Test void pinsPreventRemovalsAndTraditionalReplacementButAllowDisableAndEnable() throws Exception {
        Path game = instance();
        String hash = Swap.sha512(game.resolve("mods").resolve(NAME));
        pin(game, hash);
        assertThrows(IOException.class, () -> Swap.scheduleLocal(game, Swap.LocalAction.REMOVE_ACTIVE, NAME, hash, Swap.snapshot(game)));
        runAction(game, Swap.LocalAction.DISABLE, NAME, hash);
        assertThrows(IOException.class, () -> Swap.scheduleLocal(game, Swap.LocalAction.REMOVE_DISABLED, NAME, hash, Swap.snapshot(game)));
        runAction(game, Swap.LocalAction.ENABLE, NAME, hash);
        Swap.rollback(game);
        runAction(game, Swap.LocalAction.ENABLE, NAME, hash);
        Path stage = Swap.stage(game);
        Files.writeString(stage.resolve("replacement.jar"), "new");
        // Download names remain governed by the existing stricter policy.
        String old = Swap.sha512(game.resolve("mods/personal.jar"));
        pin(game, old);
        assertThrows(IOException.class, () -> Swap.schedule(game, stage, List.of(new Swap.Item("replacement.jar",
                Swap.sha512(stage.resolve("replacement.jar")), "personal.jar", old))));
        assertEquals("APPLIED", Swap.status(game));
    }

    @Test void newPinBeforeHelperAppliesAbortsWithoutRemovingSource() throws Exception {
        Path game = instance();
        String hash = Swap.sha512(game.resolve("mods").resolve(NAME));
        Process owner = owner(game, Swap.LocalAction.REMOVE_ACTIVE, NAME, hash);
        awaitReady(owner, game);
        pin(game, hash);
        stop(owner, game);
        waitFor(() -> SwapTest.helperFinished(game, "ROLLED_BACK"));
        assertEquals(hash, Swap.sha512(game.resolve("mods").resolve(NAME)));
    }

    @Test void changedSnapshotBeforeLocalHelperAppliesPreservesEveryUserFile() throws Exception {
        Path game = instance();
        String hash = Swap.sha512(game.resolve("mods").resolve(NAME));
        Process owner = owner(game, Swap.LocalAction.DISABLE, NAME, hash);
        try {
            awaitReady(owner, game);
            Files.writeString(game.resolve("mods/personal.jar"), "edited");
        } finally { stop(owner, game); }
        waitFor(() -> SwapTest.helperFinished(game, "ROLLED_BACK"));
        assertEquals(hash, Swap.sha512(game.resolve("mods").resolve(NAME)));
        assertEquals("edited", Files.readString(game.resolve("mods/personal.jar")));
        assertTrue(Swap.disabled(game).isEmpty());
    }

    @Test void interruptedLocalMoveRecoversEvenIfVersionBecamePinned() throws Exception {
        Path game = instance();
        String hash = Swap.sha512(game.resolve("mods").resolve(NAME));
        Path tx = interrupted(game, Swap.LocalAction.DISABLE, NAME, hash);
        Path disabled = Files.createDirectories(game.resolve(".mcmoddownloader/disabled").resolve(hash)).resolve(NAME);
        Files.move(game.resolve("mods").resolve(NAME), disabled);
        pin(game, hash);
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals(hash, Swap.sha512(game.resolve("mods").resolve(NAME)));
        assertTrue(Swap.disabled(game).isEmpty());
        Swap.recover(game);
    }

    @Test void localRollbackPreservesModifiedDestinationsAndBackups() throws Exception {
        Path game = instance();
        String hash = Swap.sha512(game.resolve("mods").resolve(NAME));
        runAction(game, Swap.LocalAction.DISABLE, NAME, hash);
        Path tx = Swap.current(game);
        Path disabled = game.resolve(".mcmoddownloader/disabled").resolve(hash).resolve(NAME);
        Files.writeString(disabled, "user-change");
        assertThrows(IOException.class, () -> Swap.rollback(game));
        assertEquals("user-change", Files.readString(disabled));
        assertEquals(hash, Swap.sha512(tx.resolve("backup").resolve(NAME)));
        assertFalse(Files.exists(game.resolve("mods").resolve(NAME)));
    }

    @Test void interruptedLocalBackupRestorationCanBeRetried() throws Exception {
        Path game = instance();
        String hash = Swap.sha512(game.resolve("mods").resolve(NAME));
        Path tx = interrupted(game, Swap.LocalAction.DISABLE, NAME, hash);
        Files.move(game.resolve("mods").resolve(NAME), tx.resolve("retired").resolve(NAME));
        Files.writeString(tx.resolve("state"), "ROLLING_BACK");
        Files.writeString(tx.resolve("restore-local.jar"), "partial");
        Swap.recover(game);
        assertEquals("ROLLED_BACK", Swap.status(game));
        assertEquals(hash, Swap.sha512(game.resolve("mods").resolve(NAME)));
        assertEquals(hash, Swap.sha512(tx.resolve("backup").resolve(NAME)));
        try (var files = Files.list(tx.resolve("discard"))) {
            assertEquals("partial", Files.readString(files.findFirst().orElseThrow()));
        }
    }

    private Path instance() throws IOException {
        Path game = Files.createDirectory(temporary.resolve(UUID.randomUUID().toString()));
        Files.createDirectory(game.resolve("mods"));
        Files.writeString(game.resolve("mods").resolve(NAME), "example");
        Files.writeString(game.resolve("mods/personal.jar"), "personal");
        return game;
    }

    private static void pin(Path game, String hash) throws IOException {
        Files.writeString(Files.createDirectories(game.resolve(".mcmoddownloader/pins")).resolve(hash), "pinned");
    }

    private static void runAction(Path game, Swap.LocalAction action, String name, String hash) throws Exception {
        Process process = owner(game, action, name, hash);
        try {
            awaitReady(process, game);
            assertEquals("WAITING", Swap.status(game));
            assertTrue(process.isAlive());
            assertThrows(IOException.class, () -> Swap.recover(game));
        } finally { stop(process, game); }
        try {
            waitFor(() -> SwapTest.helperFinished(game, "APPLIED"));
        } catch (AssertionError timeout) {
            Path log = Swap.current(game).resolve("helper.log");
            fail(action + " ended in " + Swap.status(game) + ": "
                    + (Files.exists(log) ? Files.readString(log) : "missing helper.log"), timeout);
        }
    }

    private static Process owner(Path game, Swap.LocalAction action, String name, String hash) throws Exception {
        Files.deleteIfExists(game.resolve("local-ready"));
        Files.deleteIfExists(game.resolve("local-stop"));
        String executable = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win") ? "java.exe" : "java";
        String classpath = Path.of(Swap.class.getProtectionDomain().getCodeSource().getLocation().toURI()) + java.io.File.pathSeparator
                + Path.of(SwapLocalTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", executable).toString(), "-cp", classpath,
                Owner.class.getName(), game.toString(), action.name(), name, hash)
                .redirectErrorStream(true).redirectOutput(game.resolve("local-owner.log").toFile()).start();
    }

    private static void awaitReady(Process process, Path game) throws Exception {
        waitFor(() -> Files.exists(game.resolve("local-ready")) || !process.isAlive());
        assertTrue(process.isAlive(), () -> {
            try { return Files.readString(game.resolve("local-owner.log")); }
            catch (IOException exception) { return exception.toString(); }
        });
    }

    private static void stop(Process process, Path game) throws Exception {
        Files.writeString(game.resolve("local-stop"), "stop");
        if (!process.waitFor(15, TimeUnit.SECONDS)) process.destroyForcibly();
    }

    private static Path interrupted(Path game, Swap.LocalAction action, String name, String hash) throws IOException {
        Path tx = Swap.stage(game).getParent();
        Path backup = Files.createDirectory(tx.resolve("backup"));
        Files.createDirectory(tx.resolve("retired"));
        Files.copy(game.resolve("mods").resolve(name), backup.resolve(name));
        try (var output = new DataOutputStream(Files.newOutputStream(tx.resolve("plan")))) {
            output.writeInt(0x4d434434); output.writeLong(Long.MAX_VALUE); output.writeUTF(Instant.EPOCH.toString());
            output.writeUTF(action.name()); output.writeUTF(name); output.writeUTF(hash);
            Map<String, String> snapshot = Swap.snapshot(game);
            output.writeInt(snapshot.size());
            for (var entry : snapshot.entrySet()) { output.writeUTF(entry.getKey()); output.writeUTF(entry.getValue()); }
            output.writeInt(0);
        }
        Files.writeString(tx.resolve("state"), "APPLYING");
        Files.writeString(game.resolve(".mcmoddownloader/pending"), tx.getFileName().toString());
        return tx;
    }

    private interface Condition { boolean test() throws Exception; }
    private static void waitFor(Condition condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (!condition.test()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for local helper. Inspect local-owner.log and helper.log");
            Thread.sleep(50);
        }
    }

    public static final class Owner {
        public static void main(String[] args) throws Exception {
            Path game = Path.of(args[0]);
            Swap.protect(game);
            Swap.scheduleLocal(game, Swap.LocalAction.valueOf(args[1]), args[2], args[3], Swap.snapshot(game));
            Files.writeString(game.resolve("local-ready"), "ready");
            while (Files.notExists(game.resolve("local-stop"))) Thread.sleep(50);
        }
    }
}
