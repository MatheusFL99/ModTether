package dev.mcmoddownloader.client;

import static dev.mcmoddownloader.client.ManagerScreen.text;

import dev.mcmoddownloader.install.CurseForge;
import dev.mcmoddownloader.install.Modrinth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Browsing this screen never sends a hash to a second service without a separate click. */
final class CurseFilesScreen extends PlatformScreen {
    private final ManagerScreen parent;
    private final Modrinth.Project project;
    private final List<CurseForge.File> files;
    private int index;
    private Component body;
    private Component status;
    private FutureTask<Modrinth.Release> pending;

    CurseFilesScreen(ManagerScreen parent, Modrinth.Project project, List<CurseForge.File> files) {
        super(text("cf_files", project.title()));
        this.parent = parent;
        this.project = project;
        this.files = files;
    }

    private void move(int delta) {
        index += delta;
        status = null;
        rebuildWidgets();
    }

    private void match(CurseForge.File file) {
        pending = new FutureTask<>(() -> new Modrinth().match(file));
        Thread.ofPlatform().daemon().name("mcmoddownloader-match").start(pending);
        status = text("loading");
        rebuildWidgets();
    }

    @Override public void tick() {
        if (pending == null || !pending.isDone() || minecraft.screen != this) return;
        var done = pending;
        pending = null;
        try {
            var release = done.get();
            if (release != null) {
                status = null;
                minecraft.setScreen(new VersionsScreen(this, parent, text("cf_identity"),
                        List.of(release), null, null, files.get(index)));
                return;
            }
            status = text("cf_no_match");
        } catch (ExecutionException | InterruptedException ex) {
            status = text(ex.getCause() instanceof Modrinth.RateLimited ? "rate_limit" : "failed");
        }
        rebuildWidgets();
    }

    @Override protected void init() {
        int center = width / 2;
        int bottom = height - 30;
        int span = Math.min(460, width - 24);
        body = text("none");
        if (!files.isEmpty()) {
            var file = files.get(index);
            var content = Component.literal(file.name()).withColor(0xffdd77)
                    .append("\n").append(text("version", "CurseForge  " + file.project() + " / " + file.id(),
                            text(file.type()), file.published().atOffset(ZoneOffset.UTC).toLocalDate().toString()));
            content.append("\n\n").append((status != null ? status : text(file.automatic() ? "cf_consent" : "cf_manual"))
                    .copy().withColor(0xffffff));
            content.append(Component.literal("\n" + file.page()).withColor(0xaaddff));
            content.append(Component.literal("\n\n" + project.author() + "\n" + project.description()).withColor(0xffffff));
            body = content;
            if (pending == null) {
                addRenderableWidget(Button.builder(Component.translatable("mcmoddownloader.prev"), b -> move(-1))
                        .bounds(center - 150, bottom - 26, 88, 20).build()).active = index > 0;
                addRenderableWidget(Button.builder(Component.translatable("mcmoddownloader.next"), b -> move(1))
                        .bounds(center + 62, bottom - 26, 88, 20).build()).active = index + 1 < files.size();
                addRenderableWidget(Button.builder(text("copy_page"), b -> {
                    minecraft.keyboardHandler.setClipboard(file.page());
                    b.setMessage(text("copied"));
                }).bounds(center - 150, bottom, 96, 20).build());
                if (file.automatic()) addRenderableWidget(Button.builder(text("cf_match"), b -> match(file))
                        .bounds(center - 50, bottom, 118, 20).build());
            }
        }
        addRenderableWidget(new FittingMultiLineTextWidget(center - span / 2, 32, span, bottom - 64, body, font));
        addRenderableWidget(Button.builder(pending == null ? CommonComponents.GUI_BACK : CommonComponents.GUI_CANCEL, b -> onClose())
                .bounds(center + 72, bottom, 78, 20).build());
    }

    @Override public void removed() {
        if (pending != null) pending.cancel(true);
        pending = null;
    }

    @Override public void onClose() {
        if (pending == null) minecraft.setScreen(parent);
        else {
            removed();
            status = null;
            rebuildWidgets();
        }
    }

    @Override public Component getNarrationMessage() { return title.copy().append(" ").append(body); }

    @Override public void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.drawCenteredString(font, font.plainSubstrByWidth(title.getString(), width - 20), width / 2, 12, 0xffdd77);
        if (!files.isEmpty()) graphics.drawCenteredString(font, (index + 1) + " / " + files.size(), width / 2, height - 50, 0xffffff);
    }
}
