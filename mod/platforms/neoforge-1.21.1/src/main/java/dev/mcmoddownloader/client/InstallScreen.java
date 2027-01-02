package dev.mcmoddownloader.client;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.install.CurseForge;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.install.DownloadQueue;
import dev.mcmoddownloader.install.DownloadQueue.Choice;
import dev.mcmoddownloader.install.Installation;
import dev.mcmoddownloader.install.LocalMods;
import dev.mcmoddownloader.install.Modrinth;
import dev.mcmoddownloader.install.Swap;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

final class InstallScreen extends PlatformScreen {
    private enum Step { RESOLVE, REVIEW, DOWNLOAD, SCHEDULE, READY, ERROR }

    private final Screen parent;
    private final String address;
    private final DownloadQueue downloads;
    private final List<Choice> selected;
    private Installation.TransferFailure transferFailure;
    private volatile Modrinth.Artifact downloading;
    private Modrinth.Artifact displayed;
    private Step step = Step.RESOLVE;
    private Component message = text("resolving");
    private FutureTask<?> pending;
    private Installation plan;
    private boolean prism;

    InstallScreen(Screen parent, String address, Manifest manifest, Map<String, String> hashes) {
        super(text("batch"));
        this.parent = parent;
        this.address = address;
        this.selected = List.of();
        this.downloads = null;
        start(new FutureTask<>(() -> Installation.review(LoadedMods.gameDirectory(), new Modrinth(),
                manifest, hashes, LoadedMods.snapshot(), LoadedMods.files(), LoadedMods.directIds(), LoadedMods.baseline())));
    }

    InstallScreen(Screen parent, DownloadQueue downloads, List<Choice> choices) {
        super(ManagerScreen.text("queue"));
        this.parent = parent;
        this.address = null;
        this.downloads = downloads;
        this.selected = List.copyOf(choices);
        start(new FutureTask<>(() -> Installation.reviewCatalog(LoadedMods.gameDirectory(), new Modrinth(),
                selected.stream().map(Choice::selection).toList(), LoadedMods.snapshot(), LoadedMods.files(),
                LoadedMods.directIds(), LoadedMods.baseline())));
    }

    InstallScreen(Screen parent, String missingId, Modrinth.Release release) {
        super(text("batch"));
        this.parent = parent;
        this.address = null;
        this.downloads = new DownloadQueue();
        this.selected = List.of(new Choice(release, null));
        start(new FutureTask<>(() -> Installation.reviewMissing(LoadedMods.gameDirectory(), new Modrinth(),
                release.artifact(), missingId, LoadedMods.snapshot(), LoadedMods.files(), LoadedMods.directIds(),
                LoadedMods.baseline())));
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("mcmoddownloader." + key, args);
    }

    private void start(FutureTask<?> task) {
        pending = task;
        Thread.ofPlatform().daemon().name("mcmoddownloader-install").start(task);
    }

    private Component review() {
        int count = plan.changes().size();
        var body = (downloads == null ? text("warning", count) : ManagerScreen.text("warning", count)).copy().withColor(0xffdd77);
        for (var change : plan.changes()) {
            var artifact = change.artifact();
            body.append("\n\n");
            var root = selected.stream().filter(choice -> choice.release().artifact().equals(artifact)).findFirst();
            if (root.isPresent()) {
                body.append(ManagerScreen.text("selected", root.get().release().number())).append("\n");
                if (change.source() != null) {
                    body.append(ManagerScreen.text("download_source", root.get().origin())).append("\n");
                    body.append(ManagerScreen.text("cf_identity")).append("\n");
                }
            } else if (change.differences().isEmpty()) body.append(text("dependency"));
            for (var diff : change.differences()) {
                body.append(text(diff.kind().name().toLowerCase(Locale.ROOT))).append("\n")
                        .append(diff.requirement().id()).append("  ")
                        .append(diff.localVersion() == null ? text("absent") : Component.literal(diff.localVersion()))
                        .append(" → ").append(diff.requirement().version()).append("\n");
            }
            body.append(Component.literal(artifact.filename() + " (" + artifact.size() + " B)").withColor(0xffffff));
            body.append(Component.literal("\nModrinth  " + artifact.project() + " / " + artifact.version()
                    + "\nSHA-512  " + artifact.sha512()).withColor(0xaaddff));
            if (change.previous() != null) {
                body.append("\n").append(text("backup", change.previous().getFileName().toString()));
            }
        }
        return body;
    }

    private void approve() {
        if (step != Step.REVIEW && (step != Step.ERROR || transferFailure == null)) return;
        var retry = transferFailure;
        transferFailure = null;
        displayed = downloading = null;
        step = Step.DOWNLOAD;
        message = text("downloading");
        start(new FutureTask<>(() -> retry == null ? plan.prepare(address, file -> downloading = file)
                : retry.retry(file -> downloading = file)));
        rebuildWidgets();
    }

    @Override
    public void tick() {
        var active = downloading;
        if (step == Step.DOWNLOAD && active != displayed) {
            displayed = active;
            int index = 0;
            for (var change : plan.changes()) {
                index++;
                if (active.equals(change.artifact())) break;
            }
            message = ManagerScreen.text("progress", index, plan.changes().size(), active.filename());
            rebuildWidgets();
        }
        if (pending == null || !pending.isDone() || minecraft.screen != this) return;
        var task = pending;
        pending = null;
        try {
            var result = task.get();
            switch (step) {
                case RESOLVE -> {
                    plan = (Installation) result;
                    step = Step.REVIEW;
                    message = review();
                }
                case DOWNLOAD -> {
                    // Only the still-active screen may authorize a durable change.
                    step = Step.SCHEDULE;
                    message = text("scheduling");
                    start(new FutureTask<>(() -> {
                        plan.schedule((Path) result);
                        return Swap.awaitPrismReady(LoadedMods.gameDirectory());
                    }));
                }
                case SCHEDULE -> {
                    step = Step.READY;
                    if (downloads != null) selected.forEach(downloads::remove);
                    message = downloads == null ? text("restart") : ManagerScreen.text("restart");
                    prism = Boolean.TRUE.equals(result);
                    if (prism) message = text("prism_ready");
                }
                default -> throw new IllegalStateException("Unexpected installation state");
            }
        } catch (ExecutionException | InterruptedException ex) {
            boolean duplicate = ex.getCause() instanceof Installation.AlreadyInstalled;
            if (!duplicate) LogUtils.getLogger().warn("Installation failed during {}", step, ex);
            var failed = step;
            step = Step.ERROR;
            String reason = ex.getCause() instanceof IOException io ? io.getMessage() : null;
            if (downloads != null) downloads.record(selected, false, downloading);
            var cause = ex.getCause() instanceof Installation.TransferFailure transfer ? transfer.getCause() : ex.getCause();
            if (cause instanceof Installation.SourceUnavailable || cause instanceof CurseForge.Restricted) {
                message = ManagerScreen.text("cf_manual");
            } else if (cause instanceof CurseForge.Unauthorized) {
                message = ManagerScreen.text("cf_key");
            } else if (ex.getCause() instanceof Installation.TransferFailure failure) {
                transferFailure = failure;
                message = ManagerScreen.text("retry_file", failure.artifact().filename());
            } else if (ex.getCause() instanceof LocalMods.Pinned || ex.getCause() instanceof LocalMods.Disabled) {
                message = ManagerScreen.text(ex.getCause() instanceof LocalMods.Pinned ? "pin_blocked" : "disabled_blocked");
            } else message = downloads == null
                    ? text("blocked", reason == null ? "" : reason).copy().append("\n\n").append(text("instructions"))
                    : ManagerScreen.text("blocked", ManagerScreen.text(duplicate ? "current" : "error_" + failed.name().toLowerCase(Locale.ROOT)));
        }
        rebuildWidgets();
    }

    @Override
    protected void init() {
        int center = width / 2;
        int y = height - 30;
        addRenderableWidget(new FittingMultiLineTextWidget(14, 36, width - 28, height - 74, message, font));
        if (step == Step.SCHEDULE) return;
        if (step == Step.READY && prism) {
            addRenderableWidget(Button.builder(text("prism_restart"), button -> restartPrism())
                    .bounds(center - 150, y, 148, 20).build());
        }
        boolean review = step == Step.REVIEW || transferFailure != null;
        if (review) {
            addRenderableWidget(Button.builder(transferFailure == null ? text("install") : ManagerScreen.text("retry"), button -> approve())
                    .bounds(center - 150, y, 148, 20).build());
        }
        addRenderableWidget(Button.builder(step == Step.READY ? text("quit") : CommonComponents.GUI_CANCEL,
                button -> { if (step == Step.READY) minecraft.stop(); else onClose(); })
                .bounds(review || prism ? center + 2 : center - 74, y, 148, 20).build());
    }

    private void restartPrism() {
        try {
            Swap.requestPrismRestart(LoadedMods.gameDirectory());
            minecraft.stop();
        } catch (IOException ex) {
            LogUtils.getLogger().warn("Cannot schedule Prism restart", ex);
            prism = false;
            message = text("prism_failed");
            rebuildWidgets();
        }
    }

    @Override public boolean shouldCloseOnEsc() { return step != Step.SCHEDULE; }
    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override public void removed() {
        if (downloads != null && (step == Step.DOWNLOAD || step == Step.REVIEW || step == Step.RESOLVE)) {
            downloads.record(selected, true, downloading);
        }
        if (pending != null && step != Step.SCHEDULE) pending.cancel(true);
    }
    @Override public Component getNarrationMessage() { return title.copy().append(" ").append(message); }

    @Override
    public void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.drawCenteredString(font, title, width / 2, 15, 0xffdd77);
    }
}
