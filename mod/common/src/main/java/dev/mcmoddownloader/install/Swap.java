package dev.mcmoddownloader.install;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import java.util.PriorityQueue;
import java.util.TreeMap;
import java.util.UUID;

/** Local installation journal and dependency-free helper. Downloaded JARs are never executed here. */
public final class Swap {
    private static final String ROOT = ".mcmoddownloader";
    private static final int MAGIC = 0x4d434433;
    private static final int LOCAL_MAGIC = 0x4d434434;
    private static final int PROFILE_MAGIC = 0x4d434435;
    private static final int MAX_ITEMS = 128;
    private static final int MAX_SNAPSHOT = 1024;
    private static final Map<Path, Guard> CLIENT_GUARDS = new HashMap<>();

    private Swap() {}

    public record Item(String filename, String sha512, String oldFilename, String oldSha512) {
        public Item {
            filename = Swap.filename(filename);
            sha512 = hash(sha512);
            if ((oldFilename == null) != (oldSha512 == null)) {
                throw new IllegalArgumentException("Incomplete original file identity");
            }
            if (oldFilename != null) {
                oldFilename = Swap.filename(oldFilename);
                oldSha512 = hash(oldSha512);
                if (filename.equalsIgnoreCase(oldFilename) && sha512.equals(oldSha512)) {
                    throw new IllegalArgumentException("No file change");
                }
            }
        }
    }

    public enum LocalAction { ENABLE, DISABLE, REMOVE_ACTIVE, REMOVE_DISABLED }

    private record LocalChange(LocalAction action, String filename, String sha512, Map<String, String> disabled) {}
    private record ProfileChange(Map<String, String> enable, Map<String, String> disable, Map<String, String> disabled) {}
    private record Plan(long pid, Instant started, List<Item> items, Map<String, String> snapshot,
            LocalChange local, ProfileChange profile) {}

    record PrismProcess(long pid, Instant started, Path executable) {}
    record PrismLauncherSnapshot(PrismProcess process, String executableHash) {}
    record PrismTarget(Path executable, Path launcherRoot, String instance) {
        List<String> command() {
            return List.of(executable.toString(), "--dir", launcherRoot.toString(), "--launch", instance);
        }
    }

    @FunctionalInterface interface ProfileCheck { void check() throws IOException; }

    private record Guard(FileChannel channel, FileLock lock) implements AutoCloseable {
        @Override public void close() throws IOException {
            try { lock.release(); } finally { channel.close(); }
        }
    }

    /** Holds the instance lock for this JVM's lifetime. Call during client initialization. */
    public static synchronized void protect(Path game) throws IOException {
        Path root = root(game);
        if (CLIENT_GUARDS.containsKey(root)) return;
        Guard held = guard(root);
        try {
            Path tx = current(game);
            if (tx != null) {
                Path stateFile = tx.resolve("state");
                String state = readText(stateFile);
                if (!List.of("WAITING", "APPLIED", "ROLLED_BACK").contains(state)) throw new IOException("Recover the interrupted installation before starting this instance");
                Instant started = ProcessHandle.current().info().startInstant().orElseThrow(() -> new IOException("JVM start time unavailable"));
                if (Files.getLastModifiedTime(stateFile, LinkOption.NOFOLLOW_LINKS).toInstant().isAfter(started)) {
                    throw new IOException("Installation state changed after this JVM started. Close and restart the instance");
                }
            }
            CLIENT_GUARDS.put(root, held);
        } catch (IOException | RuntimeException exception) {
            held.close();
            throw exception;
        }
    }

    /** Hashes every direct JAR in the selected instance, including files preserved by the batch. */
    public static Map<String, String> snapshot(Path game) throws IOException {
        Path mods = directory(game.toAbsolutePath().normalize().resolve("mods"));
        var result = new TreeMap<String, String>();
        try (var paths = Files.list(mods)) {
            for (Path path : paths.toList()) {
                String name = path.getFileName().toString();
                if (name.toLowerCase(Locale.ROOT).endsWith(".jar")) {
                    if (result.size() == MAX_SNAPSHOT) throw new IOException("Too many local JARs");
                    result.put(name, sha512(path));
                }
            }
        }
        return Map.copyOf(result);
    }

    /** Creates a private transaction directory under the selected instance, outside mods. */
    public static Path stage(Path game) throws IOException {
        Path root = root(game);
        Path transactions = directory(root.resolve("transactions"));
        Path transaction = Files.createDirectory(transactions.resolve(UUID.randomUUID().toString()));
        return Files.createDirectory(transaction.resolve("staging"));
    }

    /** Validates the reviewed batch, writes its journal, and starts a helper waiting for this JVM. */
    public static void schedule(Path game, Path stage, List<Item> items) throws IOException {
        schedule(game, stage, items, snapshot(game));
    }

    /** Rejects any JAR added, removed or modified since the review snapshot. */
    public static void schedule(Path game, Path stage, List<Item> items, Map<String, String> expectedSnapshot) throws IOException {
        Path root = root(game);
        Path tx = transaction(root, stage.toAbsolutePath().normalize().getParent());
        if (!stage.toAbsolutePath().normalize().equals(tx.resolve("staging"))) throw new IOException("Invalid staging directory");
        directory(stage);
        List<Item> batch = validated(items);
        try (FileChannel channel = lockChannel(root); FileLock ignored = channel.lock()) {
            if (Files.exists(root.resolve("pending"), LinkOption.NOFOLLOW_LINKS)) throw new IOException("An installation is already pending");
            if (Files.exists(tx.resolve("plan"), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Transaction already scheduled");
            Path mods = directory(root.getParent().resolve("mods"));
            preflight(tx, mods, batch);
            for (Item item : batch) if (item.oldSha512() != null) requireUnpinned(root, item.oldSha512());
            Map<String, String> reviewed = validatedSnapshot(expectedSnapshot);
            if (!snapshot(game).equals(reviewed)) throw new IOException("Local JARs changed since review");
            Plan plan = new Plan(ProcessHandle.current().pid(), ProcessHandle.current().info().startInstant()
                    .orElseThrow(() -> new IOException("JVM start time unavailable")), batch, reviewed, null, null);
            launch(root, tx, plan);
        }
    }

    public static void scheduleLocal(Path game, LocalAction action, String filename, String sha512,
            Map<String, String> expectedSnapshot) throws IOException {
        if (action == null) throw new IOException("Missing local action");
        try {
            filename = localFilename(filename);
            sha512 = hash(sha512);
        } catch (IllegalArgumentException exception) { throw new IOException("Invalid local file identity", exception); }
        Path root = root(game);
        try (FileChannel channel = lockChannel(root); FileLock ignored = channel.lock()) {
            if (Files.exists(root.resolve("pending"), LinkOption.NOFOLLOW_LINKS)) throw new IOException("An installation is already pending");
            Map<String, String> reviewed = validatedSnapshot(expectedSnapshot);
            if (!snapshot(game).equals(reviewed)) throw new IOException("Local JARs changed since review");
            var change = new LocalChange(action, filename, sha512, disabled(game));
            Path tx = stage(game).getParent();
            var plan = new Plan(ProcessHandle.current().pid(), ProcessHandle.current().info().startInstant()
                    .orElseThrow(() -> new IOException("JVM start time unavailable")), List.of(), reviewed, change, null);
            preflightLocal(root, tx, plan);
            launch(root, tx, plan);
        }
    }

    /** Confirms both inventories and the reviewed profile while holding the instance write lock. */
    static void scheduleProfile(Path game, Map<String, String> enable, Map<String, String> disable,
            Map<String, String> active, Map<String, String> inactive, ProfileCheck check) throws IOException {
        var change = validatedProfile(enable, disable, inactive);
        var reviewed = validatedSnapshot(active);
        if (check == null) throw new IOException("Missing profile validation");
        Path root = root(game);
        try (FileChannel channel = lockChannel(root); FileLock ignored = channel.lock()) {
            if (Files.exists(root.resolve("pending"), LinkOption.NOFOLLOW_LINKS)) throw new IOException("An installation is already pending");
            check.check();
            Path tx = stage(game).getParent();
            var plan = new Plan(ProcessHandle.current().pid(), ProcessHandle.current().info().startInstant()
                    .orElseThrow(() -> new IOException("JVM start time unavailable")), List.of(), reviewed, null, change);
            preflightProfile(root, tx, plan);
            launch(root, tx, plan);
        }
    }

    private static Map<String, String> localSnapshot(Map<String, String> values) throws IOException {
        var result = validatedSnapshot(values);
        try { for (var name : result.keySet()) localFilename(name); }
        catch (IllegalArgumentException invalid) { throw new IOException("Invalid local filename", invalid); }
        return result;
    }

    private static ProfileChange validatedProfile(Map<String, String> enable, Map<String, String> disable,
            Map<String, String> inactive) throws IOException {
        enable = localSnapshot(enable);
        disable = localSnapshot(disable);
        inactive = localSnapshot(inactive);
        if (enable.size() + disable.size() < 1 || enable.size() + disable.size() > MAX_ITEMS) {
            throw new IOException("Invalid profile batch size");
        }
        var names = new HashSet<String>();
        for (var group : List.of(enable, disable)) for (String name : group.keySet()) {
            if (!names.add(name.toLowerCase(Locale.ROOT))) throw new IOException("Overlapping profile filenames");
        }
        return new ProfileChange(enable, disable, inactive);
    }

    /** Disabled files retain their original names and are identified by their actual content. */
    public static Map<String, String> disabled(Path game) throws IOException {
        return disabled(game, MAX_SNAPSHOT);
    }

    private static Map<String, String> disabled(Path game, int limit) throws IOException {
        Path folder = directory(root(game).resolve("disabled"));
        var result = new TreeMap<String, String>();
        var names = new HashSet<String>();
        try (var buckets = Files.list(folder)) {
            for (Path bucket : buckets.toList()) {
                String expected = bucket.getFileName().toString();
                if (!expected.matches("[0-9a-f]{128}")) throw new IOException("Invalid disabled directory");
                directory(bucket);
                try (var files = Files.list(bucket)) {
                    for (Path file : files.toList()) {
                        String name;
                        try { name = localFilename(file.getFileName().toString()); }
                        catch (IllegalArgumentException exception) { throw new IOException("Invalid disabled filename", exception); }
                        if (result.size() == limit || !names.add(name.toLowerCase(Locale.ROOT))) {
                            throw new IOException("Ambiguous disabled filename");
                        }
                        verify(file, expected);
                        result.put(name, expected);
                    }
                }
            }
        }
        return Map.copyOf(result);
    }

    private static void launch(Path root, Path tx, Plan plan) throws IOException {
        writePlan(tx.resolve("plan"), plan);
        Path helper = directory(tx.resolve("helper"));
        extract(Swap.class, helper);
        writeText(tx.resolve("state"), "WAITING");
        createText(root.resolve("pending"), tx.getFileName().toString());
        try {
            String executable = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "javaw.exe" : "java";
            Path java = Path.of(System.getProperty("java.home"), "bin", executable);
            var command = new ArrayList<>(List.of(java.toString(), "-cp", helper.toString(), Swap.class.getName(),
                    "await", root.getParent().toString(), tx.getFileName().toString()));
            try {
                PrismProcess parent = prismParent();
                prismTarget(root.getParent(), parent);
                command.add(Long.toString(parent.pid()));
                command.add(parent.started().toString());
            } catch (IOException | RuntimeException unavailable) {
                // Normal installation remains available without a supported launcher.
            }
            new ProcessBuilder(command)
                    .directory(root.getParent().toFile()).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(tx.resolve("helper.log").toFile())).start();
        } catch (IOException | RuntimeException exception) {
            writeText(tx.resolve("state"), "ROLLED_BACK");
            clearPending(root, tx);
            throw exception;
        }
    }

    /** Returns the pending or latest transaction, or null if this instance has no journal. */
    public static Path current(Path game) throws IOException {
        Path root = existingRoot(game);
        if (root == null) return null;
        String id;
        try { id = readPending(root.resolve("pending")); }
        catch (NoSuchFileException missingPending) {
            try { id = readText(root.resolve("latest")); }
            catch (NoSuchFileException missingLatest) { return null; }
        }
        return transaction(root, root.resolve("transactions").resolve(id));
    }

    // Windows may briefly deny reads while the helper removes the pending marker.
    // Only a confirmed NoSuchFileException allows current() to fall back to latest.
    private static String readPending(Path path) throws IOException {
        for (int attempt = 0; ; attempt++) {
            try {
                return readText(path);
            } catch (AccessDeniedException denied) {
                if (attempt >= 10 || !System.getProperty("os.name").startsWith("Windows")) throw denied;
                pauseForJournal(denied);
            }
        }
    }

    private static void pauseForJournal(AccessDeniedException denied) throws AccessDeniedException {
        try {
            Thread.sleep(25);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            denied.addSuppressed(interrupted);
            throw denied;
        }
    }

    public static String status(Path game) throws IOException {
        Path tx = current(game);
        if (tx == null) return "NONE";
        return transactionStatus(tx);
    }

    /** Called by the scheduling worker, never the render thread. Wait for the helper to confirm the live parent. */
    public static boolean awaitPrismReady(Path game) {
        try {
            Path tx = requireCurrentRestartTransaction(game);
            var parent = prismParent();
            prismTarget(game, parent);
            for (int attempt = 0; attempt < 100; attempt++) {
                if (prismReady(tx, parent)) return true;
                Thread.sleep(50);
            }
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    static boolean prismReady(Path tx, PrismProcess parent) throws IOException {
        Path ready = tx.resolve("prism-ready");
        return Files.exists(ready, LinkOption.NOFOLLOW_LINKS)
                && readText(ready).equals(parent.pid() + "\n" + parent.started());
    }

    /** Called only after the player explicitly chooses to close and restart. */
    public static void requestPrismRestart(Path game) throws IOException {
        try {
            Path root = existingRoot(game);
            if (root == null) throw new IOException("No installation to restart");
            try (FileChannel channel = lockChannel(root); FileLock ignored = channel.lock()) {
                Path tx = requireCurrentRestartTransaction(game);
                PrismProcess parent = prismParent();
                prismTarget(game, parent);
                if (!prismReady(tx, parent)) throw new IOException("Restart helper unavailable");
                createText(tx.resolve("restart-prism"), parent.pid() + "\n" + parent.started());
            }
        } catch (RuntimeException unavailable) {
            throw new IOException("Prism restart is unavailable. Start the instance manually.", unavailable);
        }
    }

    private static Path requireCurrentRestartTransaction(Path game) throws IOException {
        Path tx = current(game);
        if (tx == null || !transactionStatus(tx).equals("WAITING")) throw new IOException("No waiting installation");
        Plan plan = readPlan(tx.resolve("plan"));
        var owner = ProcessHandle.current();
        if (plan.pid() != owner.pid() || !owner.info().startInstant().filter(plan.started()::equals).isPresent()
                || !Files.exists(tx.getParent().getParent().resolve("pending"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The installation belongs to another game process");
        }
        return tx;
    }

    private static PrismProcess prismParent() throws IOException {
        var parent = ProcessHandle.current().parent().orElseThrow(() -> new IOException("Launcher process unavailable"));
        return prismProcess(parent.pid());
    }

    private static PrismProcess prismProcess(long pid) throws IOException {
        var process = ProcessHandle.of(pid).filter(ProcessHandle::isAlive)
                .orElseThrow(() -> new IOException("Launcher process has exited"));
        var info = process.info();
        return new PrismProcess(pid, info.startInstant().orElseThrow(() -> new IOException("Launcher identity unavailable")),
                Path.of(info.command().orElseThrow(() -> new IOException("Launcher executable unavailable"))));
    }

    static PrismTarget prismTarget(Path game, PrismProcess process) throws IOException {
        if (process == null || process.pid() <= 0 || process.started() == null) throw new IOException("Invalid launcher process");
        Path executable = process.executable().toAbsolutePath().normalize();
        String name = executable.getFileName().toString();
        if (!name.equalsIgnoreCase("prismlauncher.exe") && !name.equals("PrismLauncher") && !name.equals("prismlauncher")) {
            throw new IOException("Unsupported launcher");
        }
        prismDirectory(executable.getParent());
        regular(executable);
        Path minecraft = game.toAbsolutePath().normalize();
        prismDirectory(minecraft);
        String folder = minecraft.getFileName().toString();
        if (!folder.equals(".minecraft") && !folder.equals("minecraft")) throw new IOException("Unsupported Prism instance layout");
        Path instance = minecraft.getParent();
        Path instances = instance == null ? null : instance.getParent();
        if (instances == null || !instances.getFileName().toString().equals("instances")) throw new IOException("Missing Prism instances directory");
        Path launcher = instances.getParent();
        prismDirectory(instance);
        prismDirectory(instances);
        prismDirectory(launcher);
        String id = instance.getFileName().toString();
        if (id.isBlank() || id.length() > 255 || id.startsWith("-") || id.chars().anyMatch(Character::isISOControl)) {
            throw new IOException("Invalid Prism instance ID");
        }
        regular(instance.resolve("instance.cfg"));
        regular(launcher.resolve("prismlauncher.cfg"));
        return new PrismTarget(executable, launcher, id);
    }

    private static void prismDirectory(Path path) throws IOException {
        if (path == null || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                || !path.toRealPath().equals(path.toAbsolutePath().normalize())) throw new IOException("Noncanonical Prism directory");
    }

    static List<String> prismRestartCommand(Path game, Path tx, PrismProcess process) throws IOException {
        Path root = existingRoot(game);
        if (root == null || !transaction(root, tx).equals(current(game)) || !transactionStatus(tx).equals("APPLIED")
                || Files.exists(root.resolve("pending"), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Installation is not complete");
        requireOwnerExited(readPlan(tx.resolve("plan")));
        String[] request = readText(tx.resolve("restart-prism")).split("\n", -1);
        if (request.length != 2 || !request[0].equals(Long.toString(process.pid()))
                || !request[1].equals(process.started().toString())) throw new IOException("Launcher identity changed");
        return prismTarget(game, process).command();
    }

    /** The original launcher may close after the game. Only the helper may retain its verified executable identity. */
    static List<String> validatedPrismRestartCommand(Path game, Path tx, PrismLauncherSnapshot verified,
            PrismProcess stillRunning) throws IOException {
        if (stillRunning != null && !stillRunning.equals(verified.process())) throw new IOException("Launcher process changed");
        var target = prismTarget(game, verified.process());
        if (!sha512(target.executable()).equals(verified.executableHash())) throw new IOException("Launcher executable changed");
        return prismRestartCommand(game, tx, verified.process());
    }

    private static void restartPrismAfterApply(Path game, Path tx, PrismLauncherSnapshot expectedParent) {
        if (expectedParent == null || !Files.exists(tx.resolve("restart-prism"), LinkOption.NOFOLLOW_LINKS)) return;
        try {
            // Let Prism observe the original JVM's exit before asking it to launch again.
            Thread.sleep(2000);
            Path root = existingRoot(game);
            List<String> command;
            try (Guard client = guard(root); FileChannel channel = lockChannel(root); FileLock ignored = channel.lock()) {
                var pid = expectedParent.process().pid();
                // CLI-launched Prism can exit immediately after Minecraft does. If its PID is
                // still live, demand the same identity; if it exited, verify the captured binary.
                PrismProcess currentParent = ProcessHandle.of(pid).filter(ProcessHandle::isAlive).isPresent()
                        ? prismProcess(pid) : null;
                command = validatedPrismRestartCommand(game, tx, expectedParent, currentParent);
                Files.move(tx.resolve("restart-prism"), tx.resolve("restart-prism-used"), StandardCopyOption.ATOMIC_MOVE);
            }
            new ProcessBuilder(command).directory(game.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException | RuntimeException unavailable) {
            System.err.println("Prism restart unavailable. Start the instance manually.");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static String transactionStatus(Path tx) throws IOException {
        String state = readText(tx.resolve("state"));
        return switch (state) {
            case "WAITING", "APPLIED", "ROLLED_BACK" -> state;
            default -> "RECOVERY_REQUIRED";
        };
    }

    public record History(Instant time, String status, List<Item> items, LocalAction action, String localFile) {}

    /** Read only the last 50 journals. Neither receipts nor server addresses are needed here. */
    public static List<History> history(Path game) throws IOException {
        Path root = existingRoot(game);
        if (root == null) return List.of();
        Path transactions = root.resolve("transactions");
        if (Files.notExists(transactions, LinkOption.NOFOLLOW_LINKS)) return List.of();
        var recent = new PriorityQueue<Map.Entry<Path, Instant>>(Map.Entry.comparingByValue());
        try (var paths = Files.newDirectoryStream(directory(transactions))) {
            for (var path : paths) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
                try {
                    Path state = transaction(root, path).resolve("state");
                    regular(state);
                    recent.add(Map.entry(path, Files.getLastModifiedTime(state, LinkOption.NOFOLLOW_LINKS).toInstant()));
                    if (recent.size() > 50) recent.remove();
                } catch (IOException invalid) {
                    // Unscheduled staging directories have no state. Never follow unsafe paths.
                }
            }
        }
        var result = new ArrayList<History>();
        for (var entry : recent) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            try {
                Path tx = transaction(root, entry.getKey());
                var plan = readPlan(tx.resolve("plan"));
                var change = plan.local();
                result.add(new History(entry.getValue(), transactionStatus(tx), plan.items(),
                        change == null ? null : change.action(), plan.profile() != null ? "("
                        + (plan.profile().enable().size() + plan.profile().disable().size()) + ") "
                        + profileMoves(plan.profile()).getFirst().filename()
                        : change == null ? null : change.filename()));
            } catch (IOException | java.time.DateTimeException invalid) {
                result.add(new History(entry.getValue(), "UNREADABLE", List.of(), null, null));
            }
        }
        result.sort(Comparator.comparing(History::time).reversed());
        return List.copyOf(result);
    }

    /** Applies a waiting batch after its owner exits, or restores an interrupted batch. */
    public static void recover(Path game) throws IOException {
        recover(game, null);
    }

    private static boolean recover(Path game, Path expectedTransaction) throws IOException {
        Path root = root(game);
        // The helper can outlive a second client. Interactive recovery must still fail fast.
        try (Guard client = guard(root, expectedTransaction != null);
                FileChannel channel = lockChannel(root); FileLock ignored = channel.lock()) {
            if (Files.notExists(root.resolve("pending"), LinkOption.NOFOLLOW_LINKS)) return false;
            Path tx = current(game);
            if (expectedTransaction != null && !expectedTransaction.equals(tx)) return false;
            Plan plan = readPlan(tx.resolve("plan"));
            requireOwnerExited(plan);
            String state = readText(tx.resolve("state"));
            if (state.equals("WAITING")) apply(root, tx, plan);
            else if (state.equals("APPLIED") || state.equals("ROLLED_BACK")) finish(root, tx, state);
            else if (state.equals("PREPARING")) finish(root, tx, "ROLLED_BACK");
            else restore(root, tx, plan);
            return state.equals("WAITING") && transactionStatus(tx).equals("APPLIED");
        }
    }

    /** Explicitly restores the last batch. Run only after closing the game. Backups are retained. */
    public static void rollback(Path game) throws IOException {
        Path root = root(game);
        try (Guard client = guard(root); FileChannel channel = lockChannel(root); FileLock ignored = channel.lock()) {
            Path tx = current(game);
            if (tx == null) throw new IOException("No transaction to restore");
            Plan plan = readPlan(tx.resolve("plan"));
            requireOwnerExited(plan);
            String state = readText(tx.resolve("state"));
            if (state.equals("ROLLED_BACK")) return;
            if (plan.local() == null && plan.profile() == null && !state.equals("WAITING") && !state.equals("PREPARING")) {
                Path mods = directory(game.toAbsolutePath().normalize().resolve("mods"));
                for (Item item : plan.items()) {
                    Path target = mods.resolve(item.filename());
                    if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) && !undone(tx, item)
                            && sha512(target).equals(item.sha512())) requireUnpinned(root, item.sha512());
                }
            }
            if (Files.notExists(root.resolve("pending"), LinkOption.NOFOLLOW_LINKS)) createText(root.resolve("pending"), tx.getFileName().toString());
            if (state.equals("WAITING") || state.equals("PREPARING")) finish(root, tx, "ROLLED_BACK");
            else restore(root, tx, plan);
        }
    }

    public static String sha512(Path path) throws IOException {
        regular(path);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-512");
            try (InputStream input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                byte[] buffer = new byte[64 * 1024];
                for (int size; (size = input.read(buffer)) >= 0;) if (size > 0) digest.update(buffer, 0, size);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void apply(Path root, Path tx, Plan plan) throws IOException {
        if (plan.profile() != null) { applyProfile(root, tx, plan); return; }
        if (plan.local() != null) { applyLocal(root, tx, plan); return; }
        Path mods = directory(root.getParent().resolve("mods"));
        try {
            if (!snapshot(root.getParent()).equals(plan.snapshot())) throw new IOException("Local JARs changed before installation");
            preflight(tx, mods, plan.items());
            for (Item item : plan.items()) if (item.oldSha512() != null) requireUnpinned(root, item.oldSha512());
            writeText(tx.resolve("state"), "PREPARING");
            Path backup = directory(tx.resolve("backup"));
            Path ready = directory(tx.resolve("ready"));
            directory(tx.resolve("removed"));
            directory(tx.resolve("retired"));
            for (Item item : plan.items()) {
                copyVerified(tx.resolve("staging").resolve(item.filename()), ready.resolve(item.filename()), item.sha512());
                if (item.oldFilename() != null) copyVerified(mods.resolve(item.oldFilename()), backup.resolve(item.oldFilename()), item.oldSha512());
            }
            // Every original and incoming file is durably copied before the first active move.
            if (!snapshot(root.getParent()).equals(plan.snapshot())) throw new IOException("Local JARs changed while preparing installation");
            writeText(tx.resolve("state"), "APPLYING");
            for (Item item : plan.items()) {
                if (item.oldFilename() != null) {
                    verify(mods.resolve(item.oldFilename()), item.oldSha512());
                    move(mods.resolve(item.oldFilename()), tx.resolve("removed").resolve(item.oldFilename()));
                }
                move(ready.resolve(item.filename()), mods.resolve(item.filename()));
                verify(mods.resolve(item.filename()), item.sha512());
            }
            finish(root, tx, "APPLIED");
        } catch (IOException exception) {
            String state = readText(tx.resolve("state"));
            try {
                if (state.equals("WAITING") || state.equals("PREPARING")) finish(root, tx, "ROLLED_BACK");
                else restore(root, tx, plan);
            } catch (IOException recovery) {
                exception.addSuppressed(recovery);
            }
            throw exception;
        }
    }

    private static void restore(Path root, Path tx, Plan plan) throws IOException {
        if (plan.profile() != null) { restoreProfile(root, tx, plan); return; }
        if (plan.local() != null) { restoreLocal(root, tx, plan); return; }
        Path mods = directory(root.getParent().resolve("mods"));
        Path ready = directory(tx.resolve("ready"));
        Path backup = directory(tx.resolve("backup"));
        Path retired = directory(tx.resolve("retired"));
        // Preflight the complete rollback. User changes are never deleted or overwritten.
        for (Item item : plan.items()) {
            boolean consumed = Files.notExists(ready.resolve(item.filename()), LinkOption.NOFOLLOW_LINKS);
            Path target = mods.resolve(item.filename());
            boolean original = item.oldFilename() != null && item.filename().equalsIgnoreCase(item.oldFilename());
            boolean undone = undone(tx, item);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                if (consumed && !undone) verify(target, item.sha512());
                else if (original) verify(target, item.oldSha512());
                else throw new IOException("Rollback destination changed: " + item.filename());
            }
            if (item.oldFilename() != null) {
                verify(backup.resolve(item.oldFilename()), item.oldSha512());
                Path old = mods.resolve(item.oldFilename());
                if (Files.exists(old, LinkOption.NOFOLLOW_LINKS) && !(consumed && original && !undone)) {
                    verify(old, item.oldSha512());
                }
            }
        }
        writeText(tx.resolve("state"), "ROLLING_BACK");
        for (Item item : plan.items()) {
            Path target = mods.resolve(item.filename());
            boolean consumed = Files.notExists(ready.resolve(item.filename()), LinkOption.NOFOLLOW_LINKS);
            if (consumed && !undone(tx, item) && Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                verify(target, item.sha512());
                move(target, retired.resolve(item.filename()));
            }
            writeText(tx.resolve("undo-" + item.filename()), "done");
            if (item.oldFilename() != null) {
                Path old = mods.resolve(item.oldFilename());
                if (Files.notExists(old, LinkOption.NOFOLLOW_LINKS)) {
                    Path restored = tx.resolve("restore-" + item.oldFilename());
                    if (Files.exists(restored, LinkOption.NOFOLLOW_LINKS) && !sha512(restored).equals(item.oldSha512())) {
                        Path discard = directory(tx.resolve("discard"));
                        move(restored, discard.resolve(UUID.randomUUID() + ".jar"));
                    }
                    if (Files.notExists(restored, LinkOption.NOFOLLOW_LINKS)) copyVerified(backup.resolve(item.oldFilename()), restored, item.oldSha512());
                    verify(restored, item.oldSha512());
                    move(restored, old);
                }
                verify(old, item.oldSha512());
            }
        }
        finish(root, tx, "ROLLED_BACK");
    }

    private static boolean undone(Path tx, Item item) throws IOException {
        Path marker = tx.resolve("undo-" + item.filename());
        if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS) && !readText(marker).equals("done")) throw new IOException("Invalid rollback marker");
        Path retired = tx.resolve("retired").resolve(item.filename());
        if (Files.exists(retired, LinkOption.NOFOLLOW_LINKS)) verify(retired, item.sha512());
        return Files.exists(marker, LinkOption.NOFOLLOW_LINKS) || Files.exists(retired, LinkOption.NOFOLLOW_LINKS);
    }

    private static Path localSource(Path root, LocalChange change) throws IOException {
        if (change.action() == LocalAction.ENABLE || change.action() == LocalAction.REMOVE_DISABLED) {
            return directory(directory(root.resolve("disabled")).resolve(change.sha512())).resolve(change.filename());
        }
        return directory(root.getParent().resolve("mods")).resolve(change.filename());
    }

    private static Path localDestination(Path root, Path tx, LocalChange change) throws IOException {
        if (change.action() == LocalAction.ENABLE) return directory(root.getParent().resolve("mods")).resolve(change.filename());
        if (change.action() == LocalAction.DISABLE) {
            return directory(directory(root.resolve("disabled")).resolve(change.sha512())).resolve(change.filename());
        }
        return directory(tx.resolve("removed")).resolve(change.filename());
    }

    private static void requireAbsent(Path destination) throws IOException {
        directory(destination.getParent());
        try (var entries = Files.list(destination.getParent())) {
            if (entries.anyMatch(path -> path.getFileName().toString().equalsIgnoreCase(destination.getFileName().toString()))) {
                throw new IOException("Existing destination: " + destination.getFileName());
            }
        }
    }

    private static void preflightLocal(Path root, Path tx, Plan plan) throws IOException {
        LocalChange change = plan.local();
        if (!snapshot(root.getParent()).equals(plan.snapshot()) || !disabled(root.getParent()).equals(change.disabled())) {
            throw new IOException("Local files changed since review");
        }
        preflightLocalFiles(root, tx, plan.snapshot(), change);
    }

    private static void preflightLocalFiles(Path root, Path tx, Map<String, String> active, LocalChange change) throws IOException {
        boolean inactive = change.action() == LocalAction.ENABLE || change.action() == LocalAction.REMOVE_DISABLED;
        var sourceSnapshot = inactive ? change.disabled() : active;
        if (!change.sha512().equals(sourceSnapshot.get(change.filename())) || sourceSnapshot.keySet().stream()
                .filter(name -> name.equalsIgnoreCase(change.filename())).count() != 1) throw new IOException("Local source does not match review");
        if (change.action() == LocalAction.DISABLE && change.disabled().keySet().stream()
                .anyMatch(name -> name.equalsIgnoreCase(change.filename()))) throw new IOException("Disabled filename already exists");
        if (change.action() == LocalAction.REMOVE_ACTIVE || change.action() == LocalAction.REMOVE_DISABLED) {
            requireUnpinned(root, change.sha512());
        }
        verify(localSource(root, change), change.sha512());
        requireAbsent(localDestination(root, tx, change));
    }

    private static void applyLocal(Path root, Path tx, Plan plan) throws IOException {
        LocalChange change = plan.local();
        try {
            preflightLocal(root, tx, plan);
            writeText(tx.resolve("state"), "PREPARING");
            Path backup = directory(tx.resolve("backup")).resolve(change.filename());
            copyVerified(localSource(root, change), backup, change.sha512());
            directory(tx.resolve("retired"));
            preflightLocal(root, tx, plan);
            writeText(tx.resolve("state"), "APPLYING");
            move(localSource(root, change), localDestination(root, tx, change));
            verify(localDestination(root, tx, change), change.sha512());
            finish(root, tx, "APPLIED");
        } catch (IOException exception) {
            String state = readText(tx.resolve("state"));
            try {
                if (state.equals("WAITING") || state.equals("PREPARING")) finish(root, tx, "ROLLED_BACK");
                else restoreLocal(root, tx, plan);
            } catch (IOException recovery) { exception.addSuppressed(recovery); }
            throw exception;
        }
    }

    private static void restoreLocal(Path root, Path tx, Plan plan) throws IOException {
        LocalChange change = plan.local();
        Path source = localSource(root, change);
        Path destination = localDestination(root, tx, change);
        Path backup = directory(tx.resolve("backup")).resolve(change.filename());
        Path retired = directory(tx.resolve("retired")).resolve(change.filename());
        verify(backup, change.sha512());
        boolean sourceExists = Files.exists(source, LinkOption.NOFOLLOW_LINKS);
        boolean destinationExists = Files.exists(destination, LinkOption.NOFOLLOW_LINKS);
        boolean retiredExists = Files.exists(retired, LinkOption.NOFOLLOW_LINKS);
        if (change.action() == LocalAction.ENABLE || change.action() == LocalAction.REMOVE_DISABLED) {
            var inactive = disabled(root.getParent());
            if (!sourceExists && inactive.keySet().stream().anyMatch(name -> name.equalsIgnoreCase(change.filename()))) {
                throw new IOException("Disabled rollback filename already exists");
            }
        }
        if (sourceExists) verify(source, change.sha512());
        else requireAbsent(source);
        if (destinationExists) verify(destination, change.sha512());
        if (retiredExists) verify(retired, change.sha512());
        if (destinationExists && (sourceExists || retiredExists)) throw new IOException("Local rollback destination changed");
        writeText(tx.resolve("state"), "ROLLING_BACK");
        if (destinationExists) move(destination, retired);
        if (!sourceExists) {
            Path restored = tx.resolve("restore-local.jar");
            if (Files.exists(restored, LinkOption.NOFOLLOW_LINKS) && !sha512(restored).equals(change.sha512())) {
                move(restored, directory(tx.resolve("discard")).resolve(UUID.randomUUID() + ".jar"));
            }
            if (Files.notExists(restored, LinkOption.NOFOLLOW_LINKS)) copyVerified(backup, restored, change.sha512());
            verify(restored, change.sha512());
            move(restored, source);
        }
        verify(source, change.sha512());
        finish(root, tx, "ROLLED_BACK");
    }

    private static List<LocalChange> profileMoves(ProfileChange profile) {
        var changes = new ArrayList<LocalChange>();
        new TreeMap<>(profile.disable()).forEach((name, hash) ->
                changes.add(new LocalChange(LocalAction.DISABLE, name, hash, profile.disabled())));
        new TreeMap<>(profile.enable()).forEach((name, hash) ->
                changes.add(new LocalChange(LocalAction.ENABLE, name, hash, profile.disabled())));
        return changes;
    }

    private static void preflightProfile(Path root, Path tx, Plan plan) throws IOException {
        var profile = plan.profile();
        if (!snapshot(root.getParent()).equals(plan.snapshot()) || !disabled(root.getParent()).equals(profile.disabled())) {
            throw new IOException("Local files changed since review");
        }
        if (plan.snapshot().size() - profile.disable().size() + profile.enable().size() > MAX_SNAPSHOT
                || profile.disabled().size() - profile.enable().size() + profile.disable().size() > MAX_SNAPSHOT) {
            throw new IOException("Too many JARs after profile switch");
        }
        for (var change : profileMoves(profile)) {
            preflightLocalFiles(root, tx, plan.snapshot(), change);
            requireUnpinned(root, change.sha512());
        }
    }

    private static void applyProfile(Path root, Path tx, Plan plan) throws IOException {
        try {
            preflightProfile(root, tx, plan);
            writeText(tx.resolve("state"), "PREPARING");
            Path backup = directory(tx.resolve("backup"));
            directory(tx.resolve("retired"));
            for (var change : profileMoves(plan.profile())) {
                copyVerified(localSource(root, change), backup.resolve(change.filename()), change.sha512());
            }
            // All sources are recoverable before any active or disabled file is moved.
            preflightProfile(root, tx, plan);
            writeText(tx.resolve("state"), "APPLYING");
            for (var change : profileMoves(plan.profile())) {
                requireUnpinned(root, change.sha512());
                verify(localSource(root, change), change.sha512());
                move(localSource(root, change), localDestination(root, tx, change));
                verify(localDestination(root, tx, change), change.sha512());
            }
            finish(root, tx, "APPLIED");
        } catch (IOException exception) {
            String state = readText(tx.resolve("state"));
            try {
                if (state.equals("WAITING") || state.equals("PREPARING")) finish(root, tx, "ROLLED_BACK");
                else restoreProfile(root, tx, plan);
            } catch (IOException recovery) { exception.addSuppressed(recovery); }
            throw exception;
        }
    }

    private static void restoreProfile(Path root, Path tx, Plan plan) throws IOException {
        var changes = profileMoves(plan.profile());
        Path backup = directory(tx.resolve("backup"));
        Path retired = directory(tx.resolve("retired"));
        // An interrupted batch can temporarily have outgoing files alongside all original disabled files.
        var inactive = disabled(root.getParent(), MAX_SNAPSHOT + MAX_ITEMS);
        // Check the entire batch before restoring any source. Keep externally changed files intact.
        for (var change : changes) {
            Path source = localSource(root, change), target = localDestination(root, tx, change);
            Path saved = retired.resolve(change.filename());
            verify(backup.resolve(change.filename()), change.sha512());
            boolean sourceExists = Files.exists(source, LinkOption.NOFOLLOW_LINKS);
            boolean targetExists = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
            boolean retiredExists = Files.exists(saved, LinkOption.NOFOLLOW_LINKS);
            if (sourceExists) verify(source, change.sha512());
            else {
                requireAbsent(source);
                if (change.action() == LocalAction.ENABLE && inactive.keySet().stream()
                        .anyMatch(name -> name.equalsIgnoreCase(change.filename()))) {
                    throw new IOException("Disabled rollback filename already exists");
                }
            }
            if (targetExists) verify(target, change.sha512());
            if (retiredExists) verify(saved, change.sha512());
            if (targetExists && (sourceExists || retiredExists)) throw new IOException("Profile rollback destination changed");
        }
        writeText(tx.resolve("state"), "ROLLING_BACK");
        for (var change : changes) {
            Path source = localSource(root, change), target = localDestination(root, tx, change);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) move(target, retired.resolve(change.filename()));
            if (Files.notExists(source, LinkOption.NOFOLLOW_LINKS)) {
                Path restored = directory(tx.resolve("restore")).resolve(change.filename());
                if (Files.exists(restored, LinkOption.NOFOLLOW_LINKS) && !sha512(restored).equals(change.sha512())) {
                    move(restored, directory(tx.resolve("discard")).resolve(UUID.randomUUID() + ".jar"));
                }
                if (Files.notExists(restored, LinkOption.NOFOLLOW_LINKS)) {
                    copyVerified(backup.resolve(change.filename()), restored, change.sha512());
                }
                verify(restored, change.sha512());
                move(restored, source);
            }
            verify(source, change.sha512());
        }
        finish(root, tx, "ROLLED_BACK");
    }

    private static void requireUnpinned(Path root, String sha512) throws IOException {
        Path pins = root.resolve("pins");
        if (Files.notExists(pins, LinkOption.NOFOLLOW_LINKS)) return;
        directory(pins);
        Path pin = pins.resolve(hash(sha512));
        if (Files.exists(pin, LinkOption.NOFOLLOW_LINKS)) {
            regular(pin);
            throw new IOException("The selected version is pinned");
        }
    }

    private static void preflight(Path tx, Path mods, List<Item> items) throws IOException {
        directory(tx.resolve("staging"));
        for (Item item : items) {
            verify(tx.resolve("staging").resolve(item.filename()), item.sha512());
            if (item.oldFilename() != null) verify(mods.resolve(item.oldFilename()), item.oldSha512());
            if ((item.oldFilename() == null || !item.filename().equalsIgnoreCase(item.oldFilename())) &&
                    Files.exists(mods.resolve(item.filename()), LinkOption.NOFOLLOW_LINKS)) throw new IOException("Existing destination: " + item.filename());
        }
    }

    private static List<Item> validated(List<Item> items) throws IOException {
        if (items == null || items.isEmpty() || items.size() > MAX_ITEMS || items.stream().anyMatch(java.util.Objects::isNull)) throw new IOException("Invalid batch size");
        var incoming = new HashSet<String>();
        var originals = new HashSet<String>();
        for (Item item : items) {
            if (!incoming.add(item.filename().toLowerCase(Locale.ROOT)) || (item.oldFilename() != null && !originals.add(item.oldFilename().toLowerCase(Locale.ROOT)))) throw new IOException("Duplicate batch filename");
        }
        for (Item item : items) if (originals.contains(item.filename().toLowerCase(Locale.ROOT)) &&
                (item.oldFilename() == null || !item.filename().equalsIgnoreCase(item.oldFilename()))) throw new IOException("Overlapping batch filenames");
        return List.copyOf(items);
    }

    private static Map<String, String> validatedSnapshot(Map<String, String> snapshot) throws IOException {
        if (snapshot == null || snapshot.size() > MAX_SNAPSHOT) throw new IOException("Invalid JAR snapshot");
        for (var entry : snapshot.entrySet()) {
            String name = entry.getKey();
            if (name == null || name.length() > 255 || name.isBlank() || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 ||
                    name.indexOf(':') >= 0 || !name.toLowerCase(Locale.ROOT).endsWith(".jar") ||
                    name.codePoints().anyMatch(Character::isISOControl)) throw new IOException("Invalid snapshot filename");
            try { hash(entry.getValue()); } catch (IllegalArgumentException exception) { throw new IOException("Invalid snapshot hash", exception); }
        }
        return Map.copyOf(snapshot);
    }

    private static String filename(String name) {
        if (name == null || !name.matches("[A-Za-z0-9][A-Za-z0-9._+~-]{0,180}\\.jar") ||
                name.split("\\.", 2)[0].matches("(?i:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])")) throw new IllegalArgumentException("Unsafe JAR filename");
        return name;
    }

    private static String localFilename(String name) {
        if (name == null || name.isBlank() || name.length() > 255 || !name.toLowerCase(Locale.ROOT).endsWith(".jar")
                || name.chars().anyMatch(character -> Character.isISOControl(character) || "<>:\"/\\|?*".indexOf(character) >= 0)
                || name.endsWith(" ") || name.endsWith(".") || name.split("\\.", 2)[0].stripTrailing()
                        .matches("(?i:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])")) throw new IllegalArgumentException("Unsafe local JAR filename");
        return name;
    }

    private static String hash(String value) {
        if (value == null || !value.matches("[0-9a-fA-F]{128}")) throw new IllegalArgumentException("Invalid SHA-512");
        return value.toLowerCase(Locale.ROOT);
    }

    private static Path root(Path game) throws IOException {
        return directory(directory(game.toAbsolutePath().normalize()).resolve(ROOT));
    }

    private static Path existingRoot(Path game) throws IOException {
        Path path = game.toAbsolutePath().normalize().resolve(ROOT);
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null;
        return directory(path);
    }

    private static Path transaction(Path root, Path tx) throws IOException {
        Path value = tx.toAbsolutePath().normalize();
        if (!value.getParent().equals(root.resolve("transactions")) || !value.getFileName().toString().matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")) throw new IOException("Invalid transaction path");
        if (!Files.isDirectory(value, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing transaction directory");
        return directory(value);
    }

    static Path directory(Path path) throws IOException {
        Path absolute = path.toAbsolutePath().normalize();
        Path cursor = absolute.getRoot();
        for (Path part : absolute) {
            cursor = cursor.resolve(part);
            if (Files.notExists(cursor, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(cursor);
            BasicFileAttributes attributes = Files.readAttributes(cursor, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory() || attributes.isSymbolicLink() || attributes.isOther() || !cursor.toRealPath().equals(cursor)) throw new IOException("Unsafe directory: " + cursor);
        }
        return absolute;
    }

    private static void regular(Path path) throws IOException {
        directory(path.toAbsolutePath().normalize().getParent());
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!attributes.isRegularFile() || attributes.isSymbolicLink() || attributes.isOther() || !path.toAbsolutePath().normalize().toRealPath().equals(path.toAbsolutePath().normalize())) throw new IOException("Unsafe file: " + path);
    }

    private static void verify(Path path, String expected) throws IOException {
        if (!sha512(path).equals(expected)) throw new IOException("SHA-512 mismatch: " + path.getFileName());
    }

    private static void copyVerified(Path source, Path target, String expected) throws IOException {
        verify(source, expected);
        directory(target.getParent());
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Existing copy destination: " + target.getFileName());
        Files.copy(source, target, LinkOption.NOFOLLOW_LINKS);
        try (FileChannel channel = FileChannel.open(target, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) { channel.force(true); }
        verify(target, expected);
    }

    private static void move(Path source, Path target) throws IOException {
        regular(source);
        directory(target.getParent());
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Existing move destination: " + target.getFileName());
        // Same-volume moves preserve CREATE_NEW semantics. ATOMIC_MOVE can replace existing targets on some providers.
        Files.move(source, target);
    }

    static FileChannel lockChannel(Path root) throws IOException {
        Path lock = root.resolve("swap.lock");
        if (Files.exists(lock, LinkOption.NOFOLLOW_LINKS)) regular(lock);
        return FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
    }

    private static Guard guard(Path root) throws IOException {
        return guard(root, false);
    }

    private static Guard guard(Path root, boolean wait) throws IOException {
        Path lock = root.resolve("client.lock");
        if (Files.exists(lock, LinkOption.NOFOLLOW_LINKS)) regular(lock);
        FileChannel channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try {
            FileLock held = wait ? channel.lock() : channel.tryLock();
            if (held == null) throw new IOException("A client is using this instance. Close it before applying or restoring changes");
            return new Guard(channel, held);
        } catch (IOException | OverlappingFileLockException exception) {
            channel.close();
            throw new IOException("A client is using this instance. Close it before applying or restoring changes", exception);
        }
    }

    private static void writePlan(Path path, Plan plan) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            DataOutputStream output = new DataOutputStream(Channels.newOutputStream(channel));
            output.writeInt(plan.profile() != null ? PROFILE_MAGIC : plan.local() == null ? MAGIC : LOCAL_MAGIC);
            output.writeLong(plan.pid());
            output.writeUTF(plan.started().toString());
            if (plan.profile() != null) {
                writeSnapshot(output, plan.profile().enable());
                writeSnapshot(output, plan.profile().disable());
                writeSnapshot(output, plan.snapshot());
                writeSnapshot(output, plan.profile().disabled());
                output.flush(); channel.force(true);
                return;
            }
            if (plan.local() != null) {
                output.writeUTF(plan.local().action().name());
                output.writeUTF(plan.local().filename());
                output.writeUTF(plan.local().sha512());
                writeSnapshot(output, plan.snapshot());
                writeSnapshot(output, plan.local().disabled());
                output.flush(); channel.force(true);
                return;
            }
            output.writeInt(plan.items().size());
            for (Item item : plan.items()) {
                output.writeUTF(item.filename()); output.writeUTF(item.sha512());
                output.writeBoolean(item.oldFilename() != null);
                if (item.oldFilename() != null) { output.writeUTF(item.oldFilename()); output.writeUTF(item.oldSha512()); }
            }
            writeSnapshot(output, plan.snapshot());
            output.flush(); channel.force(true);
        }
    }

    private static Plan readPlan(Path path) throws IOException {
        regular(path);
        try (DataInputStream input = new DataInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS))) {
            int magic = input.readInt();
            if (magic != MAGIC && magic != LOCAL_MAGIC && magic != PROFILE_MAGIC) throw new IOException("Unknown installation journal");
            // Local moves record both active and disabled inventories.
            int limit = magic != MAGIC ? 2 * 1024 * 1024 : 1024 * 1024;
            if (Files.size(path) > limit) throw new IOException("Oversized installation journal");
            long pid = input.readLong();
            Instant started = Instant.parse(input.readUTF());
            if (magic == PROFILE_MAGIC) {
                if (pid <= 0) throw new IOException("Invalid profile owner");
                var enable = readSnapshot(input);
                var disable = readSnapshot(input);
                var active = validatedSnapshot(readSnapshot(input));
                var profile = validatedProfile(enable, disable, readSnapshot(input));
                if (input.read() != -1) throw new IOException("Trailing profile journal content");
                return new Plan(pid, started, List.of(), active, null, profile);
            }
            if (magic == LOCAL_MAGIC) {
                if (pid <= 0) throw new IOException("Invalid local owner");
                LocalAction action = LocalAction.valueOf(input.readUTF());
                String name = localFilename(input.readUTF()), sha512 = hash(input.readUTF());
                var active = validatedSnapshot(readSnapshot(input));
                var inactive = readSnapshot(input);
                for (var entry : inactive.entrySet()) { localFilename(entry.getKey()); hash(entry.getValue()); }
                if (input.read() != -1) throw new IOException("Trailing local journal content");
                return new Plan(pid, started, List.of(), active, new LocalChange(action, name, sha512, inactive), null);
            }
            int size = input.readInt();
            if (pid <= 0 || size < 1 || size > MAX_ITEMS) throw new IOException("Invalid installation journal");
            var items = new ArrayList<Item>();
            for (int index = 0; index < size; index++) {
                String filename = input.readUTF(); String hash = input.readUTF();
                items.add(input.readBoolean() ? new Item(filename, hash, input.readUTF(), input.readUTF()) : new Item(filename, hash, null, null));
            }
            var snapshot = readSnapshot(input);
            if (input.read() != -1) throw new IOException("Trailing installation journal content");
            return new Plan(pid, started, validated(items), validatedSnapshot(snapshot), null, null);
        } catch (IllegalArgumentException exception) {
            throw new IOException("Invalid installation journal", exception);
        }
    }

    private static void writeSnapshot(DataOutputStream output, Map<String, String> values) throws IOException {
        output.writeInt(values.size());
        for (var entry : new TreeMap<>(values).entrySet()) { output.writeUTF(entry.getKey()); output.writeUTF(entry.getValue()); }
    }

    private static Map<String, String> readSnapshot(DataInputStream input) throws IOException {
        int size = input.readInt();
        if (size < 0 || size > MAX_SNAPSHOT) throw new IOException("Invalid local snapshot size");
        var result = new HashMap<String, String>();
        for (int i = 0; i < size; i++) {
            String name = input.readUTF(), sha512 = input.readUTF();
            if (result.put(name, sha512) != null) throw new IOException("Duplicate local snapshot filename");
        }
        return Map.copyOf(result);
    }

    private static String readText(Path path) throws IOException {
        regular(path);
        if (Files.size(path) > 128) throw new IOException("Oversized installation state");
        return Files.readString(path).strip();
    }

    private static void createText(Path path, String value) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            var buffer = java.nio.ByteBuffer.wrap(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
    }

    private static void writeText(Path path, String value) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) regular(path);
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp-" + UUID.randomUUID());
        createText(temporary, value);
        try {
            // On Windows a concurrent status reader may briefly deny the atomic rename.
            for (int attempt = 0; ; attempt++) {
                try {
                    Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    return;
                } catch (AccessDeniedException denied) {
                    if (attempt >= 10 || !System.getProperty("os.name").startsWith("Windows")) throw denied;
                    pauseForJournal(denied);
                    if (!value.equals(readText(temporary))) throw new IOException("Temporary journal changed", denied);
                    if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) regular(path);
                }
            }
        } catch (IOException failure) {
            try { Files.deleteIfExists(temporary); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private static void finish(Path root, Path tx, String state) throws IOException {
        writeText(tx.resolve("state"), state);
        writeText(root.resolve("latest"), tx.getFileName().toString());
        clearPending(root, tx);
    }

    private static void clearPending(Path root, Path tx) throws IOException {
        Path pending = root.resolve("pending");
        if (Files.exists(pending, LinkOption.NOFOLLOW_LINKS)) {
            if (!readText(pending).equals(tx.getFileName().toString())) throw new IOException("Pending transaction changed");
            Files.delete(pending);
        }
    }

    private static boolean ownerAlive(Plan plan) throws IOException {
        var owner = ProcessHandle.of(plan.pid());
        if (owner.isEmpty() || !owner.get().isAlive()) return false;
        Instant started = owner.get().info().startInstant().orElseThrow(() -> new IOException("Cannot verify owner process identity"));
        return started.equals(plan.started());
    }

    private static void requireOwnerExited(Plan plan) throws IOException {
        if (ownerAlive(plan)) throw new IOException("Close the game before applying or restoring this transaction");
    }

    private static void extract(Class<?> type, Path helper) throws IOException {
        String resource = type.getName().replace('.', '/') + ".class";
        Path target = helper.resolve(resource);
        directory(target.getParent());
        try (InputStream input = type.getResourceAsStream("/" + resource)) {
            if (input == null) throw new IOException("Missing installation helper resource");
            Files.copy(input, target);
        }
        for (Class<?> nested : type.getDeclaredClasses()) extract(nested, helper);
    }

    /** java -cp <helper-or-mod.jar> dev.mcmoddownloader.install.Swap status|recover|rollback <game> */
    public static void main(String[] args) throws Exception {
        if (args.length != 2 && args.length != 3 && args.length != 5) throw new IllegalArgumentException("Usage: Swap status|recover|rollback <game>");
        Path game = Path.of(args[1]);
        switch (args[0]) {
            case "status" -> System.out.println(status(game));
            case "recover" -> recover(game);
            case "rollback" -> rollback(game);
            case "await" -> {
                if (args.length != 3 && args.length != 5) throw new IllegalArgumentException("Missing transaction ID");
                Path root = root(game);
                Path tx = transaction(root, root.resolve("transactions").resolve(args[2]));
                Plan plan = readPlan(tx.resolve("plan"));
                PrismLauncherSnapshot restartParent = null;
                if (args.length == 5) {
                    try {
                        var parent = prismProcess(Long.parseLong(args[3]));
                        if (!parent.started().equals(Instant.parse(args[4]))) throw new IOException("Launcher identity changed");
                        var owner = ProcessHandle.of(plan.pid()).filter(ProcessHandle::isAlive)
                                .orElseThrow(() -> new IOException("Game process already exited"));
                        if (!owner.info().startInstant().filter(plan.started()::equals).isPresent()
                                || owner.parent().filter(value -> value.pid() == parent.pid()).isEmpty()) {
                            throw new IOException("Launcher is not the game's direct parent");
                        }
                        var target = prismTarget(game, parent);
                        // Capture the executable identity while the verified parent is still live.
                        // Keep it in helper memory, not in the request file.
                        var captured = new PrismLauncherSnapshot(parent, sha512(target.executable()));
                        writeText(tx.resolve("prism-ready"), parent.pid() + "\n" + parent.started());
                        restartParent = captured;
                    } catch (IOException | RuntimeException unavailable) {
                        System.err.println("Prism restart unavailable. Start the instance manually.");
                    }
                }
                while (ownerAlive(plan)) Thread.sleep(250);
                if (recover(game, tx)) restartPrismAfterApply(game, tx, restartParent);
            }
            default -> throw new IllegalArgumentException("Unknown installation command");
        }
    }
}
