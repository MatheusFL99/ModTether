package dev.mcmoddownloader.client;

import static dev.mcmoddownloader.client.ManagerScreen.text;

import dev.mcmoddownloader.install.DownloadQueue.Choice;
import dev.mcmoddownloader.install.Swap;
import java.util.List;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

final class DownloadDetailsScreen extends PlatformScreen {
    private final ManagerScreen parent;
    private final List<Choice> choices;
    private final boolean removable;
    private final Component content;

    DownloadDetailsScreen(ManagerScreen parent, Component heading, List<Choice> choices, boolean removable) {
        super(text("downloads"));
        this.parent = parent;
        this.choices = List.copyOf(choices);
        this.removable = removable;
        var body = heading.copy().withColor(0xffdd77);
        body.append("\n\n").append(text("session").copy().withColor(0xffffff));
        for (var choice : choices) {
            var file = choice.release().artifact();
            body.append(Component.literal("\n\n" + file.filename() + "\n" + choice.origin())
                    .withColor(0xaaddff));
            if (choice.replaceId() != null) body.append("\n").append(text("replace", choice.replaceId()));
        }
        content = body;
    }

    DownloadDetailsScreen(ManagerScreen parent, Component heading, Swap.History record) {
        super(text("history"));
        this.parent = parent;
        choices = List.of();
        removable = false;
        var body = heading.copy().withColor(0xffdd77);
        if (record.action() != null) {
            String key = switch (record.action()) {
                case ENABLE -> "enable";
                case DISABLE -> "disable";
                case REMOVE_ACTIVE, REMOVE_DISABLED -> "remove";
            };
            body.append("\n\n").append(text(key)).append("  ·  " + record.localFile());
        }
        for (var item : record.items()) {
            body.append(Component.literal("\n\n" + item.filename() + "\nSHA-512  " + item.sha512()).withColor(0xffffff));
            if (item.oldFilename() != null) body.append("\n").append(text("original", item.oldFilename()));
        }
        content = body;
    }

    @Override protected void init() {
        int x = width / 2;
        int y = height - 30;
        int span = Math.min(460, width - 28);
        addRenderableWidget(new FittingMultiLineTextWidget(x - span / 2, 32, span,
                y - (choices.isEmpty() ? 40 : 70), content, font));
        if (!choices.isEmpty()) {
            addRenderableWidget(Button.builder(text("review"), b ->
                    minecraft.setScreen(new InstallScreen(this, parent.downloads, choices)))
                    .bounds(x - 150, y, removable ? 100 : 148, 20).build());
        }
        if (removable) {
            addRenderableWidget(Button.builder(text("dequeue"), b -> {
                parent.downloads.remove(choices.getFirst());
                onClose();
            }).bounds(x - 47, y, 114, 20).build());
        }
        int size = removable ? 80 : 148;
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(choices.isEmpty() ? x - 74 : x + 150 - size, y, size, 20).build());
    }

    @Override public void onClose() { minecraft.setScreen(parent); }

    @Override public Component getNarrationMessage() {
        var message = title.copy().append(" ").append(content);
        if (!choices.isEmpty()) message.append(" ").append(text("privacy"));
        return message;
    }

    @Override public void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.drawCenteredString(font, title, width / 2, 12, 0xffdd77);
        if (!choices.isEmpty()) ScreenTextBlock.create(font, text("privacy"), width - 20)
                .renderCentered(graphics, width / 2, height - 58, 10, 0xaaddff);
    }
}
