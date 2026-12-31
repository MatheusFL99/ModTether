package dev.mcmoddownloader.client;

import com.mojang.logging.LogUtils;
import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.BuildPlatform;
import dev.mcmoddownloader.install.CurseForge;
import dev.mcmoddownloader.install.DownloadQueue;
import dev.mcmoddownloader.install.DownloadQueue.Choice;
import dev.mcmoddownloader.install.LocalMods;
import dev.mcmoddownloader.install.Modrinth;
import dev.mcmoddownloader.install.Swap;
import dev.mcmoddownloader.install.Updates;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** No network access on entry. Results are consumed only by the screen that requested them. */
final class ManagerScreen extends PlatformScreen {
    private enum Tab { EXPLORE, INSTALLED, DOWNLOADS, SERVERS }
    private record Row(Component label, Component detail, Runnable action, Runnable profile) {
        Row(Component label, Component detail, Runnable action) { this(label, detail, action, null); }
    }
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd/MM/yy HH:mm").withZone(ZoneId.systemDefault());
    private static final int PAGE = 5;
    private final Screen parent;
    final DownloadQueue downloads;
    private final Map<String, Component> lastChecks = new HashMap<>();
    private Tab tab = Tab.EXPLORE;
    private EditBox field;
    private String query = "";
    private String searched;
    private boolean useCurseForge;
    private final boolean showSources;
    private Component lookupError;
    private Modrinth.SearchPage results = new Modrinth.SearchPage(List.of(), false);
    private int offset;
    private int first;
    private Component hint;
    private Component notice;
    private FutureTask<Runnable> pending;
    private Callable<Runnable> retry;
    private LocalMods local;
    private List<Updates.Result> updates;
    private List<Swap.History> history;
    private boolean scanning;

    ManagerScreen(Screen parent, DownloadQueue downloads) {
        this(parent, downloads, false);
    }

    // Only the isolated F5 smoke fixture opts into the pending provider.
    ManagerScreen(Screen parent, DownloadQueue downloads, boolean showSources) {
        super(text("title"));
        this.showSources = showSources;
        this.parent = parent;
        this.downloads = downloads;
    }

    static Component platformLabel() {
        var target = BuildPlatform.TARGET;
        return text("platform", target.minecraft(), target.loader().displayName());
    }

    static Component text(String key, Object... args) {
        return Component.translatable("mcmoddownloader.manager." + key, args);
    }

    void rememberServer(String address, Component summary) {
        lastChecks.put(address, summary);
    }

    private void request(Callable<Runnable> operation) {
        lookupError = null;
        retry = operation;
        pending = new FutureTask<>(operation);
        Thread.ofPlatform().daemon().name("mcmoddownloader-catalog").start(pending);
        rebuildWidgets();
    }

    @Override public void tick() {
        if (pending == null || !pending.isDone() || minecraft.screen != this) return;
        var done = pending;
        pending = null;
        try {
            Runnable apply = done.get();
            retry = null;
            apply.run();
        } catch (ExecutionException | InterruptedException ex) {
            if (ex.getCause() instanceof CurseForge.Unauthorized) lookupError = text("cf_key");
            else if (ex.getCause() instanceof CurseForge.RateLimited || ex.getCause() instanceof Modrinth.RateLimited) {
                lookupError = text("rate_limit");
            }
            LogUtils.getLogger().warn("Mod lookup failed", ex);
            rebuildWidgets();
        }
    }

    private void switchSource() {
        useCurseForge = !useCurseForge;
        searched = null;
        results = new Modrinth.SearchPage(List.of(), false);
        first = offset = 0;
        rebuildWidgets();
    }

    private void search(String value, int start, int row) {
        boolean curse = useCurseForge;
        if (curse && !CurseForge.configured()) return;
        request(() -> {
            var hits = curse ? new CurseForge().search(value, start) : new Modrinth().search(value, start);
            return () -> {
                results = hits;
                searched = query = value;
                offset = start;
                first = row;
                rebuildWidgets();
            };
        });
    }

    private void versions(Modrinth.Project project) {
        if (useCurseForge) {
            request(() -> {
                var files = new CurseForge().files(project.id());
                return () -> minecraft.setScreen(new CurseFilesScreen(this, project, files));
            });
            return;
        }
        request(() -> {
            var versions = new Modrinth().releases(project.id());
            return () -> minecraft.setScreen(new VersionsScreen(this, this,
                    Component.literal(project.title() + "  ·  " + project.author() + "\n" + project.description()),
                    versions, null, null));
        });
    }

    private void scanInstalled() {
        scanning = true;
        request(() -> {
            var result = LocalMods.scan(LoadedMods.gameDirectory(), LoadedMods.snapshot(), LoadedMods.files(), LoadedMods.directIds());
            return () -> {
                scanning = false;
                local = result;
                updates = null;
                tab = Tab.INSTALLED;
                first = 0;
                rebuildWidgets();
            };
        });
    }

    private void checkUpdates() {
        minecraft.setScreen(new ConfirmScreen(confirmed -> {
            minecraft.setScreen(this);
            if (!confirmed) return;
            var entries = local.entries();
            request(() -> {
                var checked = Updates.check(entries, new Modrinth()).stream()
                        .sorted(Comparator.comparing(result -> result.candidate() == null)).toList();
                return () -> {
                    updates = checked;
                    first = 0;
                    rebuildWidgets();
                };
            });
        }, text("updates"), text("update_privacy"), text("check_updates"), CommonComponents.GUI_CANCEL));
    }

    private void updateRows(List<Row> rows, int left, int y, int span) {
        long count = updates.stream().filter(result -> result.candidate() != null).count();
        button(text("update_count", count), left, y, span / 2 - 2, this::checkUpdates);
        button(text("installed"), left + span / 2 + 2, y, span / 2 - 2, this::scanInstalled);
        for (var result : updates) {
            var entry = result.entry();
            var candidate = result.candidate();
            var label = Component.literal(entry.id() + "  ·  " + entry.version());
            if (candidate != null) {
                label.append(Component.literal(" → " + candidate.number()).withColor(0x99ff99));
            } else {
                label.append("  ·  ").append(text("update_" + result.status().name().toLowerCase(Locale.ROOT)));
            }
            rows.add(new Row(label, Component.literal(entry.filename()), () -> {
                if (candidate != null) minecraft.setScreen(new VersionsScreen(this, this,
                        Component.literal(entry.filename()), List.of(candidate), entry.id(), result.current()));
                else {
                    updates = null;
                    first = 0;
                    minecraft.setScreen(new LocalModScreen(this, local, entry));
                }
            }));
        }
    }

    void openDownloads(Choice choice) {
        downloads.put(choice);
        tab = Tab.DOWNLOADS;
        history = null;
        first = downloads.choices().indexOf(choice) / PAGE * PAGE;
        minecraft.setScreen(this);
    }

    private void loadHistory() {
        scanning = true;
        request(() -> {
            var records = Swap.history(LoadedMods.gameDirectory());
            return () -> {
                scanning = false;
                history = records;
                first = 0;
                rebuildWidgets();
            };
        });
    }

    private void downloadRows(List<Row> rows, int left, int y, int span) {
        if (history != null) {
            button(text("queue"), left, y, span, () -> select(Tab.DOWNLOADS));
            notice = text("no_history");
            for (var attempt : downloads.attempts()) {
                var file = attempt.filename() == null ? attempt.choices().getFirst().release().artifact().filename() : attempt.filename();
                var label = text(attempt.cancelled() ? "cancelled" : "attempt_failed").copy()
                        .append("  ·  " + TIME.format(attempt.time()) + "  ·  " + file);
                if (attempt.choices().size() > 1) label.append("  (" + attempt.choices().size() + ")");
                rows.add(new Row(label, Component.literal(file), () -> minecraft.setScreen(
                        new DownloadDetailsScreen(this, label, attempt.choices(), false))));
            }
            for (var item : history) {
                var file = item.items().isEmpty() ? item.localFile() : item.items().getFirst().filename();
                var label = text("history_" + item.status().toLowerCase(Locale.ROOT)).copy()
                        .append("  ·  " + TIME.format(item.time()));
                if (file != null) label.append("  ·  " + file);
                if (item.items().size() > 1) label.append("  (" + item.items().size() + ")");
                rows.add(new Row(label, label, () -> minecraft.setScreen(new DownloadDetailsScreen(this, label, item))));
            }
            return;
        }
        notice = text("no_queue");
        var choices = downloads.choices();
        button(text("review_all", choices.size()), left, y, span / 2 - 2,
                () -> minecraft.setScreen(new DownloadDetailsScreen(this, text("queue"), choices, false)))
                .active = !choices.isEmpty();
        button(text("history"), left + span / 2 + 2, y, span / 2 - 2, this::loadHistory);
        for (var choice : choices) {
            var file = choice.release().artifact();
            rows.add(new Row(Component.literal(file.filename() + "  ·  " + choice.provider()), Component.literal(choice.origin()),
                    () -> minecraft.setScreen(new DownloadDetailsScreen(this, text("queue"), List.of(choice), true))));
        }
    }

    private List<Row> rows(int left, int top, int span) {
        var rows = new ArrayList<Row>();
        switch (tab) {
            case EXPLORE -> {
                var provider = useCurseForge ? "CurseForge" : "Modrinth";
                int inset = showSources ? 114 : 1;
                if (showSources) button(text("source", provider), left, top + 56, 108, this::switchSource)
                        .setTooltip(Tooltip.create(text("change_source")));
                field = addRenderableWidget(new EditBox(font, left + inset, top + 57, span - inset - 70, 18, text("search")));
                field.setHint(showSources ? text("placeholder") : Component.literal("Modrinth  ·  ").append(text("placeholder")));
                field.setMaxLength(80);
                field.setValue(query);
                field.setResponder(value -> query = value);
                boolean available = !useCurseForge || CurseForge.configured();
                button(text("search"), left + span - 64, top + 56, 64, () -> search(query, 0, 0)).active = available;
                notice = !available ? text("cf_key") : text(searched == null ? "welcome" : "empty");
                for (var project : results.projects()) {
                    rows.add(new Row(Component.literal(project.title() + "  ·  " + project.author()),
                            Component.literal(provider + "  " + project.id() + "\n" + project.description()), () -> versions(project)));
                }
            }
            case INSTALLED -> {
                notice = text("no_installed");
                if (updates != null) {
                    updateRows(rows, left, top + 56, span);
                    break;
                }
                button(text("updates"), left, top + 56, span, this::checkUpdates).active = !local.entries().isEmpty();
                for (var entry : local.entries()) {
                    var label = Component.literal(entry.id() + "  ·  " + entry.version() + "  ·  ")
                            .append(LocalModScreen.status(entry));
                    rows.add(new Row(label, Component.literal(entry.filename()).append("\n").append(text("manage_hint")),
                            () -> minecraft.setScreen(new LocalModScreen(this, local, entry))));
                }
            }
            case DOWNLOADS -> downloadRows(rows, left, top + 56, span);
            case SERVERS -> {
                hint = text("inspect");
                notice = text("no_servers");
                var servers = new ServerList(minecraft);
                servers.load();
                for (int i = 0; i < servers.size(); i++) {
                    var server = servers.get(i);
                    var label = Component.literal(server.name);
                    var summary = lastChecks.get(server.ip);
                    if (summary != null) label.append("  ·  ").append(summary);
                    var detail = label.copy();
                    if (!minecraft.options.hideServerAddress) detail.append("\n" + server.ip);
                    rows.add(new Row(label, detail,
                            () -> minecraft.setScreen(DiagnosticScreen.inspect(this, server)),
                            () -> minecraft.setScreen(new ServerProfileScreen(this, server))));
                }
            }
        }
        return rows;
    }

    private Button button(Component label, int x, int y, int size, Runnable action) {
        return addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, size, 20).build());
    }

    private void select(Tab next) {
        history = null;
        updates = null;
        if (next == Tab.INSTALLED) {
            scanInstalled();
            return;
        }
        tab = next;
        first = 0;
        rebuildWidgets();
    }

    private void move(int delta) {
        first += delta;
        rebuildWidgets();
    }

    private int top() { return (height - 240) / 2 + 8; }

    @Override protected void init() {
        field = null;
        hint = null;
        int span = Math.min(440, width - 20);
        int left = (width - span) / 2;
        int top = top();
        int footer = top + 202;
        if (retry != null) {
            notice = scanning ? text(pending == null ? "scan_failed" : "scanning")
                    : lookupError != null ? lookupError
                    : tab == Tab.EXPLORE && useCurseForge ? text(pending == null ? "cf_failed" : "cf_loading")
                    : text(pending == null ? "failed" : "loading");
            if (pending == null) button(text("retry"), width / 2 - 70, top + 165, 140, () -> request(retry));
            button(CommonComponents.GUI_CANCEL, width / 2 - 70, footer, 140, this::onClose);
            return;
        }
        int column = (span + 3) / Tab.values().length;
        for (Tab item : Tab.values()) {
            button(text(item.name().toLowerCase(java.util.Locale.ROOT)), left + column * item.ordinal(),
                    top + 31, column - 3, () -> select(item)).active = item != tab;
        }
        var list = rows(left, top, span);
        if (first >= list.size()) first = 0;
        if (!list.isEmpty()) notice = null;
        for (int i = first; i < Math.min(first + PAGE, list.size()); i++) {
            var row = list.get(i);
            int y = top + 84 + (i - first) * 22;
            var control = button(row.label(), left, y, row.profile() == null ? span : span - 78, row.action());
            control.setTooltip(Tooltip.create(row.detail()));
            if (row.profile() != null) {
                button(text("profile"), left + span - 74, y, 74, row.profile())
                        .setTooltip(Tooltip.create(text("profile_for", row.label())));
            }
        }
        boolean catalog = tab == Tab.EXPLORE;
        if (first > 0 || catalog && offset > 0) {
            button(Component.translatable("mcmoddownloader.prev"), left, footer, 84, () -> {
                if (first > 0) move(-PAGE);
                else search(searched, offset - 10, PAGE);
            });
        }
        if (first + PAGE < list.size() || catalog && results.hasMore()) {
            button(Component.translatable("mcmoddownloader.next"), left + span - 84, footer, 84, () -> {
                if (first + PAGE < list.size()) move(PAGE);
                else search(searched, offset + 10, 0);
            });
        }
        button(CommonComponents.GUI_BACK, width / 2 - 55, footer, 110, this::onClose);
    }

    @Override protected void setInitialFocus() {
        if (field != null && searched == null) setInitialFocus(field);
        else super.setInitialFocus();
    }

    @Override protected boolean handleKey(int key, int scanCode, int modifiers) {
        if (field != null && field.isFocused() && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            search(query, 0, 0);
            return true;
        }
        return false;
    }

    @Override public void onClose() {
        if (retry != null) {
            removed();
            rebuildWidgets();
        } else if (tab == Tab.DOWNLOADS && history != null) select(Tab.DOWNLOADS);
        else if (tab == Tab.INSTALLED && updates != null) select(Tab.INSTALLED);
        else minecraft.setScreen(parent);
    }

    @Override public void removed() {
        if (pending != null) pending.cancel(true);
        pending = null;
        retry = null;
        scanning = false;
    }

    @Override public Component getNarrationMessage() {
        var message = title.copy().append(" ").append(platformLabel());
        if (hint != null) message.append(" ").append(hint);
        if (notice != null) message.append(" ").append(notice);
        return message;
    }

    @Override public void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.drawCenteredString(font, title, width / 2, top(), 0xffdd77);
        graphics.drawCenteredString(font, platformLabel(), width / 2, top() + 14, 0xaaddff);
        if (hint != null) ScreenTextBlock.create(font, hint, width - 20).renderCentered(graphics, width / 2, top() + 57, 10, 0xffffff);
        if (notice != null) ScreenTextBlock.create(font, notice, Math.min(300, width - 28))
                .renderCentered(graphics, width / 2, top() + 100, 11, 0xffffff);
    }
}
