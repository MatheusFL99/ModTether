package dev.mcmoddownloader.client;

import dev.mcmoddownloader.install.Modrinth;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** A channel name is a search hint, never a server-approved version or download URL. */
final class MissingModsScreen extends PlatformScreen {
    private record Result(Modrinth.Project project, List<Modrinth.Release> versions) {}

    private final Screen original;
    private final List<ConnectionFailures.Hint> hints;
    private final ConnectionFailures.Recovery recovery;
    private int index;
    private int version;
    private FutureTask<Result> pending;
    private Result result;
    private Component error;
    private Component message;

    MissingModsScreen(Screen original, List<ConnectionFailures.Hint> hints, ConnectionFailures.Recovery recovery) {
        super(text("title"));
        this.original = original;
        this.hints = hints;
        this.recovery = recovery;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("mcmoddownloader.recovery." + key, args);
    }

    private void search() {
        var hint = hints.get(index);
        error = null;
        pending = new FutureTask<>(() -> {
            var provider = new Modrinth();
            var project = provider.findMissingProject(hint.name()).orElse(null);
            if (project == null) return null;
            return new Result(project, provider.releases(project.id()));
        });
        ioExecutor().execute(pending);
        rebuildWidgets();
    }

    @Override public void tick() {
        if (pending == null || !pending.isDone() || minecraft.screen != this) return;
        try {
            result = pending.get();
            if (result == null || result.versions().isEmpty()) {
                result = null;
                error = text("no_match");
            }
        } catch (ExecutionException | InterruptedException ex) {
            error = text("failed");
        }
        pending = null;
        rebuildWidgets();
    }

    @Override public void removed() {
        if (pending != null) pending.cancel(true);
        pending = null;
    }

    @Override public void onClose() {
        if (result != null) {
            result = null;
            version = 0;
            rebuildWidgets();
        } else minecraft.setScreen(original);
    }

    private void button(Component label, int x, int y, int span, Runnable action) {
        addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, span, 20).build());
    }

    @Override protected void init() {
        var hint = hints.get(index);
        int left = width / 2 - 150;
        int bottom = height - 30;
        var body = Component.literal(hint.name()).withColor(0xffdd77)
                .append(Component.literal(" (" + hint.id() + ")").withColor(0xaaaaaa));
        if (pending != null) {
            body.append("\n\n").append(text("searching"));
        } else if (result == null) {
            var entry = recovery.entries().get(hint.id());
            var plan = recovery.plan(List.of(hint));
            if (entry == null) {
                body.append("\n\n").append(text("explain").copy().withColor(0xffffff));
                button(text("find"), left, bottom, 148, this::search);
            } else {
                body.append("\n\n").append(text("exact", entry.version()).copy().withColor(0xffffff));
                if (plan != null) {
                    body.append("\nSHA-512  " + entry.sha512()).append("\n\n")
                            .append(Component.translatable("mcmoddownloader.privacy").withColor(0xaaddff));
                    button(text("review"), left, bottom, 148, () -> minecraft.setScreen(
                            new InstallScreen(this, recovery.address(), plan.manifest(), plan.hashes())));
                } else {
                    body.append("\n").append(ManagerScreen.text("no_hash").copy().withColor(0xffcc88));
                    button(text("find"), left, bottom, 148, this::search);
                }
            }
            if (hints.size() > 1) {
                body.append("\n\n").append(text("related", String.join(", ", hints.stream()
                        .filter(h -> !h.equals(hint)).map(ConnectionFailures.Hint::name).toList())).copy().withColor(0xaaddff));
                button(text("other", index + 1, hints.size()), left, bottom - 24, 300, () -> {
                    index = (index + 1) % hints.size();
                    error = null;
                    rebuildWidgets();
                });
            }
            if (error != null) body.append("\n\n").append(error.copy().withColor(0xff9999));
        } else {
            var release = result.versions().get(version);
            var project = result.project();
            body.append("\n\n").append(Component.literal(project.title() + " · " + project.author()
                    + "\n" + release.number() + " · " + release.artifact().filename()).withColor(0xffffff))
                    .append("\n\n").append(text("choose").copy().withColor(0xaaddff));
            if (version > 0) button(text("newer"), left, bottom - 24, 148, () -> { version--; rebuildWidgets(); });
            if (version + 1 < result.versions().size()) {
                button(text("older"), left + 152, bottom - 24, 148, () -> { version++; rebuildWidgets(); });
            }
            button(text("review"), left, bottom, 148, () ->
                    minecraft.setScreen(new InstallScreen(this, hint.id(), release)));
        }
        button(pending != null || result != null ? CommonComponents.GUI_BACK : text("details"),
                left + 152, bottom, 148, this::onClose);
        message = body;
        addRenderableWidget(new FittingMultiLineTextWidget(14, 36, width - 28, bottom - 64, message, font));
    }

    @Override public Component getNarrationMessage() { return title.copy().append(" ").append(message); }

    @Override protected void renderContents(ScreenGraphics graphics, int x, int y, float tick) {
        graphics.drawCenteredString(font, title, width / 2, 15, 0xffdd77);
    }
}
