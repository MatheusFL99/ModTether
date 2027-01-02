package dev.mcmoddownloader.client;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.PlatformInfo;
import dev.mcmoddownloader.core.Difference;
import dev.mcmoddownloader.core.Manifest;
import dev.mcmoddownloader.core.ServerComparison;
import dev.mcmoddownloader.protocol.StatusQuery;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

public final class DiagnosticScreen extends PlatformScreen {
    private final Screen parent;
    private final ServerData server;
    private final ServerAddress address;
    private final boolean inspectOnly;
    private final StatusQuery query = new StatusQuery();
    private CompletableFuture<Optional<Manifest>> pending;
    private List<Difference> differences = List.of();
    private ServerComparison comparison;
    private int page;
    private boolean manual;
    private Component message = text("checking");
    private ScreenTextBlock body = ScreenTextBlock.EMPTY;

    public DiagnosticScreen(Screen parent, ServerData server) {
        this(parent, server, false);
    }

    public static DiagnosticScreen inspect(Screen parent, ServerData server) {
        return new DiagnosticScreen(parent, server, true);
    }

    private DiagnosticScreen(Screen parent, ServerData server, boolean inspectOnly) {
        super(text("title"));
        this.parent = parent;
        this.server = server;
        this.inspectOnly = inspectOnly;
        address = ServerAddress.parseString(server.ip);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("mcmoddownloader." + key, args);
    }

    @Override
    public void added() {
        pending = CompletableFuture.supplyAsync(() -> {
            try (query) {
                if (inspectOnly && !ServerAddress.isValidAddress(server.ip)) throw new IOException("Invalid server address");
                var resolved = ServerNameResolver.DEFAULT.resolveAddress(address).orElseThrow(IOException::new);
                return query.query(resolved.asInetSocketAddress(), address.getHost(), address.getPort(),
                        protocolVersion());
            } catch (IOException ex) {
                throw new CompletionException(ex);
            }
        }, ioExecutor()).orTimeout(7, TimeUnit.SECONDS);
    }

    @Override
    public void tick() {
        // Consume the result only on the active screen. A cancelled attempt cannot resume login.
        if (pending == null || !pending.isDone() || minecraft.screen != this) return;
        var result = pending;
        pending = null;
        query.close();
        try {
            var manifest = result.join();
            if (manifest.isPresent()) {
                var local = LoadedMods.snapshot();
                var requirements = manifest.get();
                if (inspectOnly && !requirements.matchesPlatform(local)) {
                    showInspection(null, ManagerScreen.text("server_platform_mismatch",
                            requirements.minecraft(), requirements.platform().loaderLabel(),
                            local.versionOf("minecraft").orElse("?"), PlatformInfo.from(local).loaderLabel()));
                    return;
                }
                comparison = new ServerComparison(requirements, query.hashes(), local);
                differences = comparison.changes();
            }
            if (inspectOnly) {
                showInspection(comparison, manifest.isEmpty() ? ManagerScreen.text("unsupported") : null);
                return;
            }
            if (differences.isEmpty()) {
                LogUtils.getLogger().info("ModTether: {}", manifest.isEmpty()
                        ? "no status extension" : "no differences in declared requirements");
                connect();
                return;
            }
            LogUtils.getLogger().info("ModTether: {} differences before login", differences.size());
        } catch (CompletionException | IllegalArgumentException ex) {
            LogUtils.getLogger().warn("ModTether: could not verify server requirements", ex);
            if (inspectOnly) {
                showInspection(null, ManagerScreen.text("unverified"));
                return;
            }
            message = text("failed");
        }
        rebuildWidgets();
    }

    private void showInspection(ServerComparison comparison, Component problem) {
        minecraft.setScreen(new ServerRequirementsScreen(parent, server, comparison, problem,
                comparison == null ? java.util.Map.of() : query.inventory()));
    }

    private void connect() {
        ConnectionFailures.SESSION.begin(address.getHost(), address.getPort(), server.ip,
                comparison == null ? java.util.Map.of() : query.inventory());
        ConnectScreen.startConnecting(parent, minecraft, address, server, false, null);
    }

    @Override
    public void removed() {
        if (pending != null) pending.cancel(false);
        query.close();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    private void button(Component label, int x, int y, int width, Runnable action) {
        addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, width, 20).build());
    }

    @Override
    protected void init() {
        int center = width / 2;
        int bottom = height - 30;
        if (pending == null && !inspectOnly) {
            button(text("continue"), center - 150, bottom, 148, this::connect);
        }
        button(CommonComponents.GUI_CANCEL, pending != null || inspectOnly ? center - 74 : center + 2, bottom, 148, this::onClose);
        if (differences.isEmpty()) {
            layoutMessage();
            return;
        }

        var diff = differences.get(page);
        var mod = diff.requirement();
        Component local = diff.localVersion() == null ? text("absent") : Component.literal(diff.localVersion());
        message = text("detail", mod.name(), mod.id(), local, mod.version(),
                text(diff.kind().name().toLowerCase(java.util.Locale.ROOT)));
        if (manual) message = message.copy().append("\n\n").append(text("instructions").copy().withColor(0xaaddff));
        if (canResolve()) {
            message = message.copy().append("\n\n").append(text("privacy").copy().withColor(0xaaddff));
            button(text("resolve"), center - 150, bottom - 48, 300, () ->
                    minecraft.setScreen(new InstallScreen(parent, server.ip, comparison.manifest(), comparison.hashes())));
        }
        layoutMessage();
        if (page > 0) button(text("prev"), center - 150, bottom - 24, 68, () -> changePage(-1));
        if (page + 1 < differences.size()) button(text("next"), center + 82, bottom - 24, 68, () -> changePage(1));
        button(manual ? CommonComponents.GUI_BACK : text("manual"), center - 78, bottom - 24, 156, () -> {
            manual = !manual;
            rebuildWidgets();
        });
    }

    private int headingY() {
        return Math.max(8, height / 2 - 100);
    }

    private boolean canResolve() {
        return !manual && comparison != null && comparison.canResolve();
    }

    private void layoutMessage() {
        int top = headingY() + 19;
        int available = height - (canResolve() ? 88 : 64) - top;
        body = ScreenTextBlock.create(font, message, width - 28);
        if (body.getLineCount() * 11 > available) {
            body = ScreenTextBlock.EMPTY;
            addRenderableWidget(new FittingMultiLineTextWidget(14, top, width - 28, available, message, font));
        }
    }

    private void changePage(int delta) {
        page += delta;
        manual = false;
        rebuildWidgets();
    }

    @Override
    public Component getNarrationMessage() {
        return title.copy().append(" ").append(message);
    }

    @Override
    public void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int center = width / 2;
        int top = headingY();
        var heading = differences.isEmpty() ? title : text("page", page + 1, differences.size());
        graphics.drawCenteredString(font, heading, center, top, 0xffdd77);
        body.renderCentered(graphics, center, top + 19, 11, 0xffffff);
    }
}
