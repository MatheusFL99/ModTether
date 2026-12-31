package dev.mcmoddownloader.client;

import static dev.mcmoddownloader.client.ManagerScreen.text;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.install.LocalMods;
import dev.mcmoddownloader.install.Metadata;
import dev.mcmoddownloader.install.Modrinth;
import dev.mcmoddownloader.install.Swap.LocalAction;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Local controls remain available without a catalog or network connection. */
final class LocalModScreen extends PlatformScreen {
    private enum State { DETAILS, DEPENDENCIES, LOOKUP, PINNING, CHECKING, REVIEW, SCHEDULING, READY, ERROR }
    private final ManagerScreen parent;
    private final LocalMods local;
    private LocalMods.Entry entry;
    private LocalMods.Review review;
    private FutureTask<Runnable> pending;
    private State state = State.DETAILS;
    private Component message;

    LocalModScreen(ManagerScreen parent, LocalMods local, LocalMods.Entry entry) {
        super(text("manage"));
        this.parent = parent;
        this.local = local;
        this.entry = entry;
        message = details();
    }

    static Component status(LocalMods.Entry entry) {
        var result = text(entry.active() ? "active" : "inactive").copy().withColor(entry.active() ? 0x99ff99 : 0xffcc88);
        if (entry.pinned()) result.append("  ·  ").append(text("pinned").copy().withColor(0xffdd77));
        return result;
    }

    private Component details() {
        var body = status(entry).copy().append("\n").append(identity());
        if (entry.pinned()) body.append("\n\n").append(text("pin_blocked").copy().withColor(0xffdd77));
        else if (entry.active()) body.append("\n\n").append(text("lookup").copy().withColor(0xaaddff));
        else body.append("\n\n").append(text("disabled_blocked").copy().withColor(0xaaddff));
        return body;
    }

    private Component identity() {
        var body = Component.literal(entry.filename()).withColor(0xffffff);
        entry.versions().forEach((id, version) -> body.append("\n" + id + "  ·  " + version));
        return body;
    }

    private void show(State next, Component body) {
        state = next;
        message = body;
        rebuildWidgets();
    }

    private void start(State next, Component body, Callable<Runnable> operation) {
        if (pending != null) return;
        pending = new FutureTask<>(operation);
        Thread.ofPlatform().daemon().name("mcmoddownloader-local").start(pending);
        show(next, body);
    }

    private void versions() {
        start(State.LOOKUP, text("loading"), () -> {
            var provider = new Modrinth();
            var current = provider.identify(entry.sha512());
            var versions = current == null ? List.<Modrinth.Release>of() : provider.releases(current.artifact().project());
            return () -> {
                show(State.DETAILS, details());
                minecraft.setScreen(new VersionsScreen(this, parent, identity(), versions, entry.id(), current));
            };
        });
    }

    private void dependencies() {
        start(State.CHECKING, text("checking"), () -> {
            var results = local.dependencies(entry);
            return () -> {
                var body = text("dependencies").copy().withColor(0xffdd77).append("\n").append(identity());
                if (results.isEmpty()) body.append("\n\n").append(text("no_dependencies"));
                for (var dep : results) {
                    body.append(Component.literal("\n\n" + dep.owner() + " → " + dep.id() + "  " + dep.range())
                            .withColor(0xffffff));
                    body.append("\n").append(text("dep_" + dep.type())).append("  ·  ")
                            .append(text("side_" + dep.side().toLowerCase(java.util.Locale.ROOT)));
                    if (dep.embedded() && !dep.type().equals("embedded")) body.append("  ·  ").append(text("dep_embedded"));
                    Component loaded = dep.loadedVersion() == null ? text("not_loaded")
                            : text(dep.matches() ? "in_range" : "out_of_range", dep.loadedVersion());
                    body.append("\n").append(loaded.copy().withColor(0xaaddff));
                }
                show(State.DEPENDENCIES, body);
            };
        });
    }

    private void togglePin() {
        start(State.PINNING, text("saving"), () -> {
            var updated = local.setPinned(entry, !entry.pinned());
            return () -> {
                entry = updated;
                show(State.DETAILS, details());
            };
        });
    }

    private void check(LocalAction action) {
        start(State.CHECKING, text("checking"), () -> {
            var plan = local.review(entry, action);
            return () -> {
                review = plan;
                String key = switch (action) {
                    case ENABLE -> "enable_review";
                    case DISABLE -> "disable_review";
                    case REMOVE_ACTIVE, REMOVE_DISABLED -> "remove_review";
                };
                var body = text(key).copy().withColor(0xffdd77).append("\n\n").append(identity())
                        .append("\n\n").append(text("local_backup").copy().withColor(0xffffff))
                        .append(Component.literal("\nSHA-512  " + entry.sha512()).withColor(0xaaddff));
                show(State.REVIEW, body);
            };
        });
    }

    private void confirm() {
        if (state != State.REVIEW) return;
        start(State.SCHEDULING, Component.translatable("mcmoddownloader.scheduling"), () -> {
            review.schedule();
            return () -> show(State.READY, text("local_restart"));
        });
    }

    @Override public void tick() {
        if (pending == null || !pending.isDone() || minecraft.screen != this) return;
        var done = pending;
        pending = null;
        try {
            done.get().run();
        } catch (ExecutionException | InterruptedException ex) {
            LogUtils.getLogger().warn("Local mod operation failed during {}", state, ex);
            Component reason = ex.getCause() instanceof Metadata.DependencyConflict conflict
                    ? text("dependency_blocked", conflict.owner(), conflict.dependency())
                    : text(state == State.LOOKUP ? "failed" : "local_failed");
            show(State.ERROR, reason);
        }
    }

    private boolean writing() { return state == State.PINNING || state == State.SCHEDULING; }

    @Override public boolean shouldCloseOnEsc() { return !writing(); }

    @Override public void onClose() {
        if (writing()) return;
        if (state == State.DETAILS || state == State.READY) {
            minecraft.setScreen(parent);
            return;
        }
        cancelPending();
        review = null;
        show(State.DETAILS, details());
    }

    private void cancelPending() {
        if (pending != null) pending.cancel(true);
        pending = null;
    }

    @Override public void removed() {
        if (!writing()) cancelPending();
    }

    private Button button(Component label, int x, int y, int size, Runnable action) {
        return addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, size, 20).build());
    }

    @Override protected void init() {
        int center = width / 2;
        int y = height - 30;
        int span = Math.min(width - 28, 460);
        addRenderableWidget(new FittingMultiLineTextWidget(center - span / 2, 32, span,
                y - (state == State.DETAILS ? 88 : 40), message, font));
        if (writing()) return;
        if (state == State.DETAILS) {
            button(text("versions"), center - 150, y - 48, 148, this::versions).active = entry.active() && !entry.pinned();
            button(text(entry.pinned() ? "unpin" : "pin"), center + 2, y - 48, 148, this::togglePin);
            button(text(entry.active() ? "disable" : "enable"), center - 150, y - 24, 148,
                    () -> check(entry.active() ? LocalAction.DISABLE : LocalAction.ENABLE));
            button(text("remove").copy().withColor(0xffaaaa), center + 2, y - 24, 148,
                    () -> check(entry.active() ? LocalAction.REMOVE_ACTIVE : LocalAction.REMOVE_DISABLED)).active = !entry.pinned();
            button(text("dependencies"), center - 150, y, 148, this::dependencies);
            button(CommonComponents.GUI_BACK, center + 2, y, 148, this::onClose);
        } else if (state == State.REVIEW) {
            button(text("confirm"), center - 150, y, 148, this::confirm);
            button(CommonComponents.GUI_CANCEL, center + 2, y, 148, this::onClose);
        } else if (state == State.READY) {
            button(Component.translatable("mcmoddownloader.quit"), center - 74, y, 148, minecraft::stop);
        } else {
            button(state == State.ERROR || state == State.DEPENDENCIES ? CommonComponents.GUI_BACK : CommonComponents.GUI_CANCEL,
                    center - 74, y, 148, this::onClose);
        }
    }

    @Override public Component getNarrationMessage() { return title.copy().append(" ").append(message); }

    @Override public void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.drawCenteredString(font, title, width / 2, 12, 0xffdd77);
    }
}
