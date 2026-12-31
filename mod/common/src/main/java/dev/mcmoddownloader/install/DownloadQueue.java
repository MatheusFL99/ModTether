package dev.mcmoddownloader.install;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Client-thread session state. Only Swap's reviewed transactions survive a restart. */
public final class DownloadQueue {
    public record Choice(Modrinth.Release release, String replaceId, CurseForge.File source) {
        public Choice(Modrinth.Release release, String replaceId) { this(release, replaceId, null); }
        public String project() { return release.artifact().project(); }
        public String provider() { return source == null ? "Modrinth" : "CurseForge"; }
        public String origin() {
            return source == null ? "Modrinth  " + project() + " / " + release.artifact().version()
                    : "CurseForge  " + source.project() + " / " + source.id();
        }
        public Installation.Selection selection() { return new Installation.Selection(release.artifact(), replaceId, source); }
    }

    public record Attempt(Instant time, List<Choice> choices, boolean cancelled, String filename) {
        public Attempt { choices = List.copyOf(choices); }
    }

    private final Map<String, Choice> projects = new LinkedHashMap<>();
    private final ArrayDeque<Attempt> attempts = new ArrayDeque<>();

    public List<Choice> choices() { return List.copyOf(projects.values()); }
    public List<Attempt> attempts() { return List.copyOf(attempts); }
    public Choice previous(Choice choice) { return projects.get(choice.project()); }
    public boolean conflicts(Choice choice) {
        return projects.values().stream().anyMatch(other -> !other.project().equals(choice.project())
                && (other.release().artifact().sha512().equals(choice.release().artifact().sha512())
                || other.source() != null && choice.source() != null && other.source().project().equals(choice.source().project())));
    }

    public boolean accepts(Choice choice) {
        return !conflicts(choice) && (projects.size() < 128 || previous(choice) != null);
    }

    public void put(Choice choice) {
        if (!accepts(choice)) throw new IllegalStateException("Queue full or conflicting projects");
        projects.put(choice.project(), choice);
    }

    public void remove(Choice choice) { projects.remove(choice.project(), choice); }

    public void record(List<Choice> choices, boolean cancelled, Modrinth.Artifact file) {
        if (attempts.size() == 50) attempts.removeLast();
        attempts.addFirst(new Attempt(Instant.now(), choices, cancelled, file == null ? null : file.filename()));
    }
}
