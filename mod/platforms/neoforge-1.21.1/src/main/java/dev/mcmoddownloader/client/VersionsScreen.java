package dev.mcmoddownloader.client;

import static dev.mcmoddownloader.client.ManagerScreen.text;

import dev.mcmoddownloader.install.DownloadQueue.Choice;
import dev.mcmoddownloader.install.CurseForge;
import dev.mcmoddownloader.install.Modrinth.Release;
import java.time.ZoneOffset;
import java.util.List;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

final class VersionsScreen extends PlatformScreen {
    private final Screen parent;
    private final ManagerScreen manager;
    private final Component description;
    private final List<Release> versions;
    private final String replaceId;
    private final Release current;
    private final CurseForge.File source;
    private int index;
    private Component body;

    VersionsScreen(Screen parent, ManagerScreen manager, Component description, List<Release> versions, String replaceId, Release current) {
        this(parent, manager, description, versions, replaceId, current, null);
    }

    VersionsScreen(Screen parent, ManagerScreen manager, Component description, List<Release> versions, String replaceId,
            Release current, CurseForge.File source) {
        super(text("versions"));
        this.source = source;
        this.parent = parent;
        this.manager = manager;
        this.description = description;
        this.versions = versions;
        this.replaceId = replaceId;
        this.current = current;
    }

    private void enqueue(Choice choice) {
        var previous = manager.downloads.previous(choice);
        if (previous == null || previous.equals(choice)) manager.openDownloads(choice);
        else minecraft.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) manager.openDownloads(choice);
            else minecraft.setScreen(this);
        }, text("queue"), text("replace_queued", previous.provider() + " · " + previous.release().artifact().filename(),
                choice.provider() + " · " + choice.release().artifact().filename())));
    }

    private void move(int delta) {
        index += delta;
        rebuildWidgets();
    }

    @Override protected void init() {
        int center = width / 2;
        int bottom = height - 30;
        int span = Math.min(width - 28, 460);
        boolean empty = versions.isEmpty();
        if (empty) {
            body = description.copy().append("\n\n").append(text(replaceId != null && current == null ? "unknown" : "none"));
        } else {
            var selected = versions.get(index);
            var artifact = selected.artifact();
            boolean installed = current != null && current.artifact().sha512().equals(artifact.sha512());
            var content = text("version", selected.number(), text(selected.type()),
                    selected.published().atOffset(ZoneOffset.UTC).toLocalDate().toString()).copy().withColor(0xffdd77);
            if (current != null && selected.published().isAfter(current.published())) {
                content.append("\n").append(text("newer").copy().withColor(0x99ff99));
            }
            var choice = new Choice(selected, replaceId, source);
            if (source != null) content.append("\n").append(text("download_source", choice.origin()));
            content.append(Component.literal("\n" + artifact.filename() + "\nModrinth  " + artifact.project()
                    + " / " + artifact.version()).withColor(0xaaddff));
            if (manager.downloads.previous(choice) != null) {
                content.append("\n").append(text("queued", manager.downloads.previous(choice).origin()));
            }
            body = content.append("\n\n").append(description.copy().withColor(0xffffff));
            addRenderableWidget(Button.builder(Component.translatable("mcmoddownloader.prev"), b -> move(-1))
                    .bounds(center - 150, bottom - 54, 88, 20).build()).active = index > 0;
            addRenderableWidget(Button.builder(Component.translatable("mcmoddownloader.next"), b -> move(1))
                    .bounds(center + 62, bottom - 54, 88, 20).build()).active = index + 1 < versions.size();
            boolean accepts = manager.downloads.accepts(choice);
            addRenderableWidget(Button.builder(text(installed ? "current" : "review_one"),
                    b -> minecraft.setScreen(new InstallScreen(this, manager.downloads, List.of(choice))))
                    .bounds(center - 150, bottom, 112, 20).build()).active = !installed;
            addRenderableWidget(Button.builder(text(accepts ? "enqueue" : manager.downloads.conflicts(choice) ? "duplicate" : "full"), b -> enqueue(choice))
                    .bounds(center - 35, bottom, 107, 20).build()).active = accepts && !installed;
        }
        addRenderableWidget(new FittingMultiLineTextWidget(center - span / 2, 40, span, bottom - (empty ? 46 : 100), body, font));
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(empty ? center - 60 : center + 75, bottom, empty ? 120 : 75, 20).build());
    }

    @Override public void onClose() { minecraft.setScreen(parent); }

    @Override public Component getNarrationMessage() {
        var message = title.copy().append(" ").append(body);
        if (!versions.isEmpty()) message.append(" ").append(text("privacy"));
        return message;
    }

    @Override public void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.drawCenteredString(font, title, width / 2, 10, 0xffdd77);
        graphics.drawCenteredString(font, ManagerScreen.platformLabel(), width / 2, 24, 0xaaddff);
        if (!versions.isEmpty()) {
            graphics.drawCenteredString(font, (index + 1) + " / " + versions.size(), width / 2, height - 78, 0xffffff);
            ScreenTextBlock.create(font, text("privacy"), width - 20).renderCentered(graphics, width / 2, height - 58, 10, 0xaaddff);
        }
    }
}
