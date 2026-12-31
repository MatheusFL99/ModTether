package dev.mcmoddownloader.client;

import static dev.mcmoddownloader.client.ManagerScreen.text;

import dev.mcmoddownloader.core.ServerComparison;
import java.util.Locale;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Read-only comparison of one saved server. Only a separate review can authorize changes. */
final class ServerRequirementsScreen extends PlatformScreen {
    private final Screen parent;
    private final ServerData server;
    private final ServerComparison comparison;
    private final Component summary;
    private final Component problem;
    private boolean changesOnly;
    private Component content;
    private ScreenTextBlock privacy = ScreenTextBlock.EMPTY;

    ServerRequirementsScreen(Screen parent, ServerData server, ServerComparison comparison, Component problem) {
        super(mc("title"));
        this.parent = parent;
        this.server = server;
        this.comparison = comparison;
        this.problem = problem;
        summary = comparison == null ? text("server_unknown").copy().withColor(0xffcc88)
                : text("server_summary", comparison.manifest().requirements().size(), comparison.changes().size())
                        .copy().withColor(comparison.changes().isEmpty() ? 0x99ff99 : 0xffdd77);
        if (parent instanceof ManagerScreen manager) manager.rememberServer(server.ip, summary);
    }

    private static Component mc(String key, Object... args) {
        return Component.translatable("mcmoddownloader." + key, args);
    }

    private Component details() {
        var body = Component.literal(server.name).withColor(0xffffff);
        if (!minecraft.options.hideServerAddress) body.append(Component.literal("  ·  " + server.ip).withColor(0xaaaaaa));
        if (comparison == null) return body.append("\n\n").append(problem.copy().withColor(0xffcc88));
        var manifest = comparison.manifest();
        body.append(Component.literal("\nMinecraft " + manifest.minecraft() + "  ·  " + manifest.platform().loaderLabel())
                .withColor(0xaaddff));
        if (manifest.requirements().isEmpty()) return body.append("\n\n").append(text("server_empty"));
        if (comparison.changes().isEmpty()) {
            body.append("\n\n").append(text("matched", comparison.matching().size()).copy().withColor(0x99ff99));
        } else if (!comparison.canResolve()) {
            body.append("\n\n").append(text("server_incomplete").copy().withColor(0xffcc88));
        }
        for (var diff : comparison.changes()) {
            var mod = diff.requirement();
            Component local = diff.localVersion() == null ? mc("absent") : Component.literal(diff.localVersion());
            body.append("\n\n" + mod.name() + " (" + mod.id() + ")\n")
                    .append(text("server_versions", local, mod.version())).append("\n")
                    .append(mc(diff.kind().name().toLowerCase(Locale.ROOT)).copy().withColor(0xffdd77));
            if (!comparison.hasHash(mod.id())) {
                body.append("\n").append(text("no_hash").copy().withColor(0xffaaaa));
            }
        }
        if (!changesOnly) {
            for (var mod : comparison.matching()) {
                body.append("\n\n" + mod.name() + " (" + mod.id() + ")\n")
                        .append(text("server_versions", mod.version(), mod.version())).append("\n")
                        .append(text("same_version").copy().withColor(0x99ff99));
            }
        }
        return body;
    }

    private boolean canReview() { return comparison != null && comparison.canResolve(); }

    private void button(Component label, int x, int y, int size, Runnable action) {
        addRenderableWidget(Button.builder(label, b -> action.run()).bounds(x, y, size, 20).build());
    }

    @Override protected void init() {
        int center = width / 2;
        int bottom = height - 30;
        int span = Math.min(width - 28, 460);
        boolean filter = comparison != null && !comparison.changes().isEmpty() && !comparison.matching().isEmpty();
        int topOfControls = bottom;
        if (canReview()) {
            button(mc("resolve"), center - 150, bottom - 24, 300, () -> minecraft.setScreen(
                    new InstallScreen(this, server.ip, comparison.manifest(), comparison.hashes())));
            privacy = ScreenTextBlock.create(font, mc("privacy"), width - 20);
            topOfControls -= 28 + privacy.getLineCount() * 10;
        }
        content = details();
        addRenderableWidget(new FittingMultiLineTextWidget(center - span / 2, 40, span, topOfControls - 48, content, font));
        button(text("refresh"), center - 150, bottom, filter ? 88 : 148,
                () -> minecraft.setScreen(DiagnosticScreen.inspect(parent, server)));
        if (filter) {
            button(text(changesOnly ? "server_all" : "server_changes"), center - 59, bottom, 126, () -> {
                changesOnly = !changesOnly;
                rebuildWidgets();
            });
        }
        button(CommonComponents.GUI_BACK, center + (filter ? 70 : 2), bottom, filter ? 80 : 148, this::onClose);
    }

    @Override public void onClose() { minecraft.setScreen(parent); }

    @Override public Component getNarrationMessage() {
        var message = title.copy().append(" ").append(summary).append(" ").append(content);
        if (canReview()) message.append(" ").append(mc("privacy"));
        return message;
    }

    @Override public void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.drawCenteredString(font, title, width / 2, 10, 0xffdd77);
        graphics.drawCenteredString(font, summary, width / 2, 24, 0xffffff);
        privacy.renderCentered(graphics, width / 2, height - 58 - privacy.getLineCount() * 10, 10, 0xaaddff);
    }
}
