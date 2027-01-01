package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PrismRestartTest {
    @TempDir Path temporary;
    private Path launcherRoot, game, executable, tx;
    private Swap.PrismProcess launcher;

    @BeforeEach void setup() throws IOException {
        launcherRoot = Files.createDirectories(temporary.resolve("Prism data"));
        game = Files.createDirectories(launcherRoot.resolve("instances/Create+ Beta 2/.minecraft"));
        Files.createDirectories(game.resolve("mods"));
        Files.writeString(game.getParent().resolve("instance.cfg"), "InstanceType=OneSix");
        Files.writeString(launcherRoot.resolve("prismlauncher.cfg"), "");
        executable = Files.writeString(temporary.resolve("PrismLauncher"), "synthetic executable, never launched");
        launcher = new Swap.PrismProcess(12345, Instant.EPOCH, executable);
        tx = Files.createDirectories(game.resolve(".mcmoddownloader/transactions").resolve(UUID.randomUUID().toString()));
        writePlan(Long.MAX_VALUE, Instant.EPOCH);
        Files.writeString(tx.resolve("state"), "APPLIED");
        Files.writeString(game.resolve(".mcmoddownloader/latest"), tx.getFileName().toString());
        Files.writeString(tx.resolve("restart-prism"), launcher.pid() + "\n" + launcher.started());
    }

    @Test void canonicalPrismInstanceProducesArgumentsWithoutReadingLauncherArguments() throws IOException {
        assertEquals(List.of(executable.toString(), "--dir", launcherRoot.toString(), "--launch", "Create+ Beta 2"),
                Swap.prismRestartCommand(game, tx, launcher));
        Files.move(game, game.resolveSibling("minecraft"));
        var target = Swap.prismTarget(game.resolveSibling("minecraft"), launcher);
        assertEquals("Create+ Beta 2", target.instance());
    }

    @Test void exitedLauncherUsesCapturedExecutableOnlyWhileUnchanged() throws IOException {
        var captured = new Swap.PrismLauncherSnapshot(launcher, Swap.sha512(executable));
        var expected = List.of(executable.toString(), "--dir", launcherRoot.toString(), "--launch", "Create+ Beta 2");
        assertEquals(expected, Swap.validatedPrismRestartCommand(game, tx, captured, null));
        assertEquals(expected, Swap.validatedPrismRestartCommand(game, tx, captured, launcher));
        var reused = new Swap.PrismProcess(launcher.pid(), launcher.started().plusSeconds(1), executable);
        assertThrows(IOException.class, () -> Swap.validatedPrismRestartCommand(game, tx, captured, reused));
        Files.writeString(executable, "changed launcher binary");
        assertThrows(IOException.class, () -> Swap.validatedPrismRestartCommand(game, tx, captured, null));
    }

    @Test void exitedLauncherStillRequiresAppliedTransactionAndExplicitRequest() throws IOException {
        var captured = new Swap.PrismLauncherSnapshot(launcher, Swap.sha512(executable));
        Files.delete(tx.resolve("restart-prism"));
        assertThrows(IOException.class, () -> Swap.validatedPrismRestartCommand(game, tx, captured, null));
        Files.writeString(tx.resolve("restart-prism"), launcher.pid() + "\n" + launcher.started());
        Files.writeString(tx.resolve("state"), "WAITING");
        assertThrows(IOException.class, () -> Swap.validatedPrismRestartCommand(game, tx, captured, null));
    }

    @Test void missingPrismConfigurationAndUnsupportedLayoutAreRejected() throws IOException {
        Files.delete(launcherRoot.resolve("prismlauncher.cfg"));
        assertThrows(IOException.class, () -> Swap.prismTarget(game, launcher));
        Files.writeString(launcherRoot.resolve("prismlauncher.cfg"), "");
        Files.delete(game.getParent().resolve("instance.cfg"));
        assertThrows(IOException.class, () -> Swap.prismTarget(game, launcher));
        Path other = Files.createDirectories(temporary.resolve("other/.minecraft"));
        assertThrows(IOException.class, () -> Swap.prismTarget(other, launcher));
    }

    @Test void unsupportedExecutableAndChangedProcessIdentityAreRejected() throws IOException {
        var java = new Swap.PrismProcess(launcher.pid(), launcher.started(), Files.writeString(temporary.resolve("java.exe"), ""));
        assertThrows(IOException.class, () -> Swap.prismTarget(game, java));
        assertThrows(IOException.class, () -> Swap.prismRestartCommand(game, tx,
                new Swap.PrismProcess(launcher.pid() + 1, launcher.started(), executable)));
        assertThrows(IOException.class, () -> Swap.prismRestartCommand(game, tx,
                new Swap.PrismProcess(launcher.pid(), launcher.started().plusSeconds(1), executable)));
        var linux = new Swap.PrismProcess(launcher.pid(), launcher.started(), Files.writeString(temporary.resolve("prismlauncher"), ""));
        assertEquals(linux.executable(), Swap.prismTarget(game, linux).executable());
    }

    @Test void explicitRequestAppliedStateAndNoPendingOperationAreAllRequired() throws IOException {
        Files.delete(tx.resolve("restart-prism"));
        assertThrows(IOException.class, () -> Swap.prismRestartCommand(game, tx, launcher));
        Files.writeString(tx.resolve("restart-prism"), launcher.pid() + "\n" + launcher.started());
        for (String state : List.of("WAITING", "ROLLED_BACK", "PREPARING")) {
            Files.writeString(tx.resolve("state"), state);
            assertThrows(IOException.class, () -> Swap.prismRestartCommand(game, tx, launcher));
        }
        Files.writeString(tx.resolve("state"), "APPLIED");
        Files.writeString(game.resolve(".mcmoddownloader/pending"), tx.getFileName().toString());
        assertThrows(IOException.class, () -> Swap.prismRestartCommand(game, tx, launcher));
    }

    @Test void originalGameMustHaveExitedAndRequestMustBelongToCurrentTransaction() throws IOException {
        var owner = ProcessHandle.current();
        writePlan(owner.pid(), owner.info().startInstant().orElseThrow());
        assertThrows(IOException.class, () -> Swap.prismRestartCommand(game, tx, launcher));
        assertFalse(Swap.awaitPrismReady(game));
        assertThrows(IOException.class, () -> Swap.requestPrismRestart(game));
        assertEquals("APPLIED", Swap.status(game));
        assertTrue(Swap.snapshot(game).isEmpty());
    }

    @Test void helperMustConfirmTheSameLiveLauncherBeforeTheButtonIsOffered() throws IOException {
        assertFalse(Swap.prismReady(tx, launcher));
        Files.writeString(tx.resolve("prism-ready"), launcher.pid() + "\n" + launcher.started().plusSeconds(1));
        assertFalse(Swap.prismReady(tx, launcher));
        Files.writeString(tx.resolve("prism-ready"), launcher.pid() + "\n" + launcher.started());
        assertTrue(Swap.prismReady(tx, launcher));
    }

    @Test void obsoleteTransactionAndAdditionalRequestArgumentsAreRejected() throws IOException {
        Files.writeString(tx.resolve("restart-prism"), launcher.pid() + "\n" + launcher.started() + "\n--launch other");
        assertThrows(IOException.class, () -> Swap.prismRestartCommand(game, tx, launcher));
        Files.writeString(tx.resolve("restart-prism"), launcher.pid() + "\n" + launcher.started());
        Path other = Files.createDirectory(tx.resolveSibling(UUID.randomUUID().toString()));
        Files.writeString(game.resolve(".mcmoddownloader/latest"), other.getFileName().toString());
        assertThrows(IOException.class, () -> Swap.prismRestartCommand(game, tx, launcher));
    }

    @Test void argumentLikeInstanceNameIsRejected() throws IOException {
        Path unsafe = Files.createDirectories(launcherRoot.resolve("instances/--launch/.minecraft"));
        Files.writeString(unsafe.getParent().resolve("instance.cfg"), "");
        assertThrows(IOException.class, () -> Swap.prismTarget(unsafe, launcher));
    }

    private void writePlan(long pid, Instant started) throws IOException {
        try (var output = new DataOutputStream(Files.newOutputStream(tx.resolve("plan")))) {
            output.writeInt(0x4d434433);
            output.writeLong(pid);
            output.writeUTF(started.toString());
            output.writeInt(1);
            output.writeUTF("new.jar");
            output.writeUTF("0".repeat(128));
            output.writeBoolean(false);
            output.writeInt(0);
        }
    }
}
