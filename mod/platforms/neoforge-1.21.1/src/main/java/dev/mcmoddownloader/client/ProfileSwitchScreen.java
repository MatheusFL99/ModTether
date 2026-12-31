package dev.mcmoddownloader.client;

import static dev.mcmoddownloader.client.ManagerScreen.text;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.ServerProfile;
import dev.mcmoddownloader.install.LocalMods;
import dev.mcmoddownloader.install.Metadata;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

final class ProfileSwitchScreen extends PlatformScreen {
    private enum State { CHECKING, CHOOSE, REVIEW, SCHEDULING, READY, INFO }
    private static final int PAGE = 4;
    private final Screen parent;
    private final String endpoint;
    private final ServerProfile target;
    private final Set<LocalMods.Entry> disable = new HashSet<>();
    private List<LocalMods.Entry> extras = List.of();
    private LocalMods local;
    private LocalMods.ProfileReview review;
    private FutureTask<Runnable> pending;
    private int first;
    private State state = State.CHECKING;
    private Component message = text("checking");

    ProfileSwitchScreen(Screen parent, String endpoint, ServerProfile target) {
        super(parent.getTitle());
        this.parent = parent;
        this.endpoint = endpoint;
        this.target = target;
    }

    @Override public void added() {
        start(() -> {
            var scan = LocalMods.scan(LoadedMods.gameDirectory(), LoadedMods.snapshot(), LoadedMods.files(), LoadedMods.directIds());
            return () -> {
                local = scan;
                extras = scan.extras(target);
                if (extras.isEmpty()) check();
                else choose();
            };
        });
    }

    private void start(Callable<Runnable> task) {
        pending = new FutureTask<>(task);
        Thread.ofPlatform().daemon().name("mcmoddownloader-profile-switch").start(pending);
    }

    private void show(State next, Component body) {
        state = next;
        message = body;
        rebuildWidgets();
    }

    private void choose() {
        show(State.CHOOSE, text("profile_extras"));
    }

    private void check() {
        show(State.CHECKING, text("checking"));
        var selection = Set.copyOf(disable);
        start(() -> {
            var plan = local.reviewProfile(endpoint, target, selection);
            return () -> {
                if (plan.changes().isEmpty()) {
                    show(State.INFO, text("profile_unchanged"));
                    return;
                }
                review = plan;
                var body = text("profile_batch", plan.changes().size()).copy().withColor(0xffdd77);
                for (var entry : plan.changes()) {
                    body.append("\n\n").append(text(entry.active() ? "disable" : "enable")
                            .copy().withColor(entry.active() ? 0xffaaaa : 0x99ff99))
                            .append("  ·  " + entry.filename());
                    entry.versions().forEach((id, version) -> body.append(Component.literal("\n" + id + "  ·  " + version)
                            .withColor(0xffffff)));
                    body.append(Component.literal("\nSHA-512  " + entry.sha512()).withColor(0xaaddff));
                }
                show(State.REVIEW, body);
            };
        });
    }

    private void confirm() {
        if (state != State.REVIEW) return;
        show(State.SCHEDULING, Component.translatable("mcmoddownloader.scheduling"));
        start(() -> {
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
            LogUtils.getLogger().warn("Profile switch failed during {}", state, ex);
            Component reason = switch (ex.getCause()) {
                case Metadata.DependencyConflict conflict -> text("dependency_blocked", conflict.owner(), conflict.dependency());
                case LocalMods.Unavailable missing -> text("profile_unavailable", missing.id(), missing.version());
                case LocalMods.Pinned pinned -> text("profile_pinned");
                case null, default -> text("profile_failed");
            };
            show(State.INFO, reason);
        }
    }

    @Override public boolean shouldCloseOnEsc() { return state != State.SCHEDULING; }

    @Override public void onClose() {
        if (state == State.SCHEDULING) return;
        if ((state == State.REVIEW || state == State.INFO) && !extras.isEmpty()) choose();
        else minecraft.setScreen(parent);
    }

    @Override public void removed() {
        if (pending != null && state != State.SCHEDULING) pending.cancel(true);
    }

    private Button button(Component label, int x, int y, int size, Runnable action) {
        return addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, size, 20).build());
    }

    @Override protected void init() {
        int center = width / 2, bottom = height - 30, span = Math.min(width - 20, 460);
        int left = center - span / 2;
        addRenderableWidget(new FittingMultiLineTextWidget(left, 30, span,
                bottom - (state == State.CHOOSE ? 152 : 40), message, font));
        if (state == State.SCHEDULING) return;
        if (state == State.CHOOSE) {
            for (int i = first; i < Math.min(first + PAGE, extras.size()); i++) {
                var entry = extras.get(i);
                var label = text(disable.contains(entry) ? "disable" : "profile_keep").copy()
                        .withColor(disable.contains(entry) ? 0xffaaaa : 0x99ff99);
                if (entry.pinned()) label.append(" · ").append(text("pinned"));
                label.append(" · " + entry.filename());
                var row = button(label, left, bottom - 116 + (i - first) * 23, span, () -> {
                    if (!disable.add(entry)) disable.remove(entry);
                    rebuildWidgets();
                });
                row.active = !entry.pinned();
                row.setTooltip(Tooltip.create(label.copy().append("\n" + entry.versions())));
            }
            button(Component.translatable("mcmoddownloader.prev"), center - 150, bottom - 24, 148,
                    () -> { first -= PAGE; rebuildWidgets(); }).active = first > 0;
            button(Component.translatable("mcmoddownloader.next"), center + 2, bottom - 24, 148,
                    () -> { first += PAGE; rebuildWidgets(); }).active = first + PAGE < extras.size();
        }
        if (state == State.REVIEW || state == State.CHOOSE) {
            button(text(state == State.REVIEW ? "confirm" : "profile_review_button"), center - 150, bottom, 148,
                    state == State.REVIEW ? this::confirm : this::check);
            button(CommonComponents.GUI_CANCEL, center + 2, bottom, 148, this::onClose);
        } else if (state == State.READY) {
            button(Component.translatable("mcmoddownloader.quit"), center - 74, bottom, 148, minecraft::stop);
        } else {
            button(state == State.INFO ? CommonComponents.GUI_BACK : CommonComponents.GUI_CANCEL,
                    center - 74, bottom, 148, this::onClose);
        }
    }

    @Override public Component getNarrationMessage() { return title.copy().append(" ").append(message); }

    @Override public void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.drawCenteredString(font, font.plainSubstrByWidth(title.getString(), width - 20), width / 2, 12, 0xffdd77);
    }
}
