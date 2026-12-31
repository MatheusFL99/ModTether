package dev.mcmoddownloader.install;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Read-only suggestions by publication date. Each selected update still requires a fresh installation review. */
public final class Updates {
    public enum Status { AVAILABLE, CURRENT, PINNED, DISABLED, UNKNOWN, FAILED }
    public record Result(LocalMods.Entry entry, Status status, Modrinth.Release current, Modrinth.Release candidate) {}

    private Updates() {}

    public static List<Result> check(List<LocalMods.Entry> entries, Modrinth provider) throws IOException {
        return check(entries, provider, Duration.ofMinutes(2), 256);
    }

    static List<Result> check(List<LocalMods.Entry> entries, Modrinth provider, Duration duration, int queries) throws IOException {
        if (entries == null || provider == null || entries.size() > 512 || duration == null
                || duration.isNegative() || duration.isZero() || duration.compareTo(Duration.ofMinutes(2)) > 0
                || queries < 1 || queries > 256) throw new IOException("Consulta de atualizações inválida.");
        final List<LocalMods.Entry> snapshot;
        try { snapshot = List.copyOf(entries); }
        catch (NullPointerException ex) { throw new IOException("Lista de mods inválida.", ex); }
        var results = new ArrayList<Result>();
        var budget = new Budget(duration, queries);
        try {
            for (var entry : snapshot) {
                interrupted();
                if (!entry.active()) {
                    results.add(new Result(entry, Status.DISABLED, null, null));
                    continue;
                }
                if (entry.pinned()) {
                    results.add(new Result(entry, Status.PINNED, null, null));
                    continue;
                }
                Modrinth.Release current = null;
                try {
                    current = budget.get(() -> provider.identify(entry.sha512()));
                    if (current == null) {
                        results.add(new Result(entry, Status.UNKNOWN, null, null));
                        continue;
                    }
                    var identified = current;
                    var releases = budget.get(() -> provider.releases(identified.artifact().project()));
                    var candidate = releases.stream()
                            .filter(release -> release.type().equals("release"))
                            .filter(release -> release.published().isAfter(identified.published()))
                            .filter(release -> !release.artifact().version().equals(identified.artifact().version()))
                            .filter(release -> !release.artifact().sha512().equals(identified.artifact().sha512()))
                            .max(Comparator.comparing(Modrinth.Release::published)
                                    .thenComparing(release -> release.artifact().version())).orElse(null);
                    results.add(new Result(entry, candidate == null ? Status.CURRENT : Status.AVAILABLE, current, candidate));
                } catch (Modrinth.RateLimited ex) {
                    budget.expired = true;
                    results.add(new Result(entry, Status.FAILED, current, null));
                } catch (InterruptedIOException ex) {
                    if (!(ex instanceof SocketTimeoutException)) throw ex;
                    results.add(new Result(entry, Status.FAILED, current, null));
                } catch (IOException ex) {
                    interrupted();
                    results.add(new Result(entry, Status.FAILED, current, null));
                }
            }
            interrupted();
            return List.copyOf(results);
        } finally {
            budget.worker.shutdownNow();
        }
    }

    private static void interrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Consulta de atualizações cancelada.");
    }

    /** A provider request can block in a socket. Waiting separately bounds the whole scan and cancellation. */
    private static final class Budget {
        private final ExecutorService worker = Executors.newSingleThreadExecutor(
                Thread.ofPlatform().daemon().name("mcmoddownloader-updates-provider").factory());
        private final long deadline;
        private int remaining;
        private boolean expired;

        Budget(Duration duration, int queries) {
            deadline = System.nanoTime() + duration.toNanos();
            remaining = queries;
        }

        <T> T get(Callable<T> operation) throws IOException {
            interrupted();
            long wait = deadline - System.nanoTime();
            if (expired || wait <= 0 || remaining-- == 0) {
                expired = true;
                throw new IOException("Limite da consulta de atualizações atingido.");
            }
            var task = worker.submit(operation);
            try {
                return task.get(wait, TimeUnit.NANOSECONDS);
            } catch (TimeoutException ex) {
                expired = true;
                task.cancel(true);
                throw new IOException("Prazo da consulta de atualizações atingido.", ex);
            } catch (InterruptedException ex) {
                task.cancel(true);
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Consulta de atualizações cancelada.");
            } catch (ExecutionException ex) {
                if (ex.getCause() instanceof IOException io) throw io;
                if (ex.getCause() instanceof Error error) throw error;
                throw new IOException("Resposta de atualização inválida.", ex.getCause());
            }
        }
    }
}
