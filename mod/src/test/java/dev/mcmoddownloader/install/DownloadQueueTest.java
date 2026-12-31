package dev.mcmoddownloader.install;

import static org.junit.jupiter.api.Assertions.*;

import dev.mcmoddownloader.install.DownloadQueue.Choice;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class DownloadQueueTest {
    private final DownloadQueue queue = new DownloadQueue();

    @Test void replacingOneProjectPreservesOrderAndDoesNotChangeAnEarlierReview() {
        var first = choice("alpha", "1");
        var second = choice("beta", "1");
        var update = choice("alpha", "2");
        queue.put(first);
        queue.put(second);
        var review = queue.choices();
        assertEquals(first, queue.previous(update));
        queue.put(update);
        queue.remove(first);
        assertEquals(List.of(first, second), review);
        assertEquals(List.of(update, second), queue.choices());
        assertEquals(new Installation.Selection(update.release().artifact(), "alpha"), update.selection());
        queue.remove(update);
        assertEquals(List.of(second), queue.choices());
    }

    @Test void cancelledAndFailedAttemptsRetainTheOriginalSelectionAndOnlyTheLastFiftyAttempts() {
        var first = choice("alpha", "1");
        queue.put(first);
        for (int i = 0; i < 50; i++) queue.record(queue.choices(), true, null);
        queue.record(queue.choices(), false, first.release().artifact());
        queue.remove(first);
        assertEquals(50, queue.attempts().size());
        var last = queue.attempts().getFirst();
        assertEquals(List.of(first), last.choices());
        assertFalse(last.cancelled());
        assertEquals("alpha.jar", last.filename());
        assertTrue(queue.attempts().getLast().cancelled());
        assertThrows(UnsupportedOperationException.class, () -> last.choices().clear());
    }

    @Test void fullQueueAllowsReplacementOnly() {
        for (int i = 0; i < 128; i++) queue.put(choice("mod" + i, "1"));
        queue.put(choice("mod0", "2"));
        assertThrows(IllegalStateException.class, () -> queue.put(choice("more", "1")));
        assertEquals(128, queue.choices().size());
    }

    private static Choice choice(String project, String version) {
        String file = project + ".jar";
        var url = URI.create("https://cdn.modrinth.com/data/" + project + "/versions/" + version + "/" + file);
        var artifact = new Modrinth.Artifact(project, version, file, 10, "%0128x".formatted(project.hashCode()), url);
        return new Choice(new Modrinth.Release(version, "release", Instant.EPOCH, artifact), project);
    }
}
