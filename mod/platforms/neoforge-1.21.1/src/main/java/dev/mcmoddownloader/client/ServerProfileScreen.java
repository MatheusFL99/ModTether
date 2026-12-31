package dev.mcmoddownloader.client;

import static dev.mcmoddownloader.client.ManagerScreen.text;

import dev.mcmoddownloader.LoadedMods;
import dev.mcmoddownloader.core.ServerProfile;
import dev.mcmoddownloader.install.ServerProfiles;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FittingMultiLineTextWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/** Preferences for a saved endpoint. Opening a profile must work without contacting the server. */
final class ServerProfileScreen extends PlatformScreen {
    private enum Mode { LOADING, VIEW, EDIT, SAVE, DELETE, WRITING, ERROR,
        EXPORTING, LISTING, FILES, READING, IMPORT, TRANSFER_ERROR }
    private static final int PAGE = 4;
    private final ManagerScreen parent;
    private final ServerData server;
    private final Path game = LoadedMods.gameDirectory();
    private final Map<String, String> draft = new TreeMap<>();
    private String endpoint;
    private ServerProfile active;
    private ServerProfile saved;
    private List<ServerProfile.Entry> entries = List.of();
    private int first;
    private Mode mode = Mode.LOADING;
    private FutureTask<Runnable> pending;
    private List<String> files = List.of();
    private String filename;
    private ServerProfile incoming;
    private Component content;
    private Component feedback;

    ServerProfileScreen(ManagerScreen parent, ServerData server) {
        super(text("profile_for", server.name));
        this.parent = parent;
        this.server = server;
    }

    @Override public void added() {
        if (mode != Mode.LOADING || pending != null) return;
        try {
            if (!ServerAddress.isValidAddress(server.ip)) throw new IllegalArgumentException();
            var address = ServerAddress.parseString(server.ip);
            String host = address.getHost().toLowerCase(Locale.ROOT);
            if (host.isBlank()) throw new IllegalArgumentException();
            endpoint = (host.contains(":") ? "[" + host + "]" : host) + ":" + address.getPort();
            active = ServerProfile.capture(LoadedMods.snapshot(), LoadedMods.files(), LoadedMods.directIds());
            start(() -> {
                var result = ServerProfiles.load(game, endpoint);
                return () -> {
                    saved = result;
                    show(Mode.VIEW);
                };
            });
        } catch (RuntimeException ex) {
            mode = Mode.ERROR;
        }
    }

    private void start(Callable<Runnable> task) {
        pending = new FutureTask<>(task);
        Thread.ofPlatform().daemon().name("mcmoddownloader-profile").start(pending);
    }

    private void show(Mode next) {
        mode = next;
        rebuildWidgets();
    }

    @Override public void tick() {
        if (pending == null || !pending.isDone() || minecraft.screen != this) return;
        var task = pending;
        pending = null;
        try {
            task.get().run();
        } catch (ExecutionException | InterruptedException ex) {
            if (mode == Mode.LOADING || mode == Mode.WRITING) {
                show(Mode.ERROR);
                return;
            }
            feedback = ex.getCause() instanceof ServerProfiles.Incompatible mismatch
                    ? text("profile_incompatible", mismatch.profile.minecraft(), mismatch.profile.platform().loaderLabel(),
                            active.minecraft(), active.platform().loaderLabel())
                    : text(mode == Mode.EXPORTING ? "profile_export_error" : "profile_import_error");
            show(Mode.TRANSFER_ERROR);
        }
    }

    private void exportProfile() {
        show(Mode.EXPORTING);
        start(() -> {
            String name = ServerProfiles.exportProfile(game, endpoint, saved);
            return () -> {
                feedback = text("profile_exported", name);
                show(Mode.VIEW);
            };
        });
    }

    private void listFiles() {
        feedback = null;
        show(Mode.LISTING);
        start(() -> {
            var names = ServerProfiles.imports(game);
            return () -> {
                files = names;
                first = 0;
                show(Mode.FILES);
            };
        });
    }

    private void preview(String name) {
        show(Mode.READING);
        start(() -> {
            var result = ServerProfiles.preview(game, name, active);
            return () -> {
                incoming = result;
                filename = name;
                show(Mode.IMPORT);
            };
        });
    }

    private void edit() {
        draft.clear();
        draft.putAll((saved == null ? active : saved).mods());
        // Keep the row order stable while the player changes the selection.
        entries = (saved == null ? active : saved).compare(active);
        first = 0;
        feedback = null;
        show(Mode.EDIT);
    }

    private void toggle(ServerProfile.Entry entry) {
        if (draft.remove(entry.id()) == null) {
            draft.put(entry.id(), entry.active() == null ? entry.saved() : entry.active());
        }
        rebuildWidgets();
    }

    private ServerProfile selection() {
        return new ServerProfile(active.platform(), draft);
    }

    private void confirm() {
        if (mode != Mode.SAVE && mode != Mode.DELETE && mode != Mode.IMPORT) return;
        boolean importing = mode == Mode.IMPORT;
        var next = importing ? incoming : mode == Mode.DELETE ? null : selection();
        var expected = saved;
        show(Mode.WRITING);
        start(() -> {
            if (importing) ServerProfiles.importProfile(game, endpoint, expected, filename, next, active);
            else ServerProfiles.save(game, endpoint, expected, next);
            return () -> {
                saved = next;
                feedback = text(saved == null ? "profile_deleted" : "profile_saved");
                show(Mode.VIEW);
            };
        });
    }

    private Component overview() {
        var body = Component.empty();
        if (feedback != null) body.append(feedback.copy().withColor(0x99ff99)).append("\n");
        if (saved == null) return body.append(text("profile_none", active.mods().size()));
        body.append(Component.literal("Minecraft " + saved.minecraft() + "  ·  " + saved.platform().loaderLabel()).withColor(0xaaddff));
        if (!saved.samePlatform(active)) return body.append("\n\n").append(text("profile_platform"));
        var comparison = saved.compare(active);
        long changes = comparison.stream().filter(item -> item.status() != ServerProfile.Status.MATCH).count();
        body.append("\n").append(text("profile_summary", saved.mods().size(), changes))
                .append("\n").append(text("profile_local").copy().withColor(0xaaaaaa));
        for (var entry : comparison) {
            var line = switch (entry.status()) {
                case MISSING -> text("profile_missing", entry.id(), entry.saved());
                case DIFFERENT -> text("profile_different", entry.id(), entry.saved(), entry.active());
                case EXTRA -> text("profile_extra", entry.id(), entry.active());
                case MATCH -> text("profile_match", entry.id(), entry.saved());
            };
            body.append("\n\n").append(line.copy().withColor(entry.status() == ServerProfile.Status.MATCH ? 0x99ff99 : 0xffdd77));
        }
        return body;
    }

    private Component review() {
        var mods = mode == Mode.IMPORT ? incoming.mods() : draft;
        var body = Component.empty();
        if (mode == Mode.IMPORT) {
            body.append(text("profile_from", filename, incoming.minecraft(), incoming.platform().loaderLabel())).append("\n");
        }
        body.append(text("profile_review", mods.size()).copy().withColor(0xffdd77));
        mods.forEach((id, version) -> {
            String previous = saved == null ? null : saved.mods().get(id);
            String change = previous != null && !previous.equals(version) ? previous + " → " + version : version;
            String prefix = "";
            if (mode == Mode.IMPORT) prefix = previous == null ? "+ " : previous.equals(version) ? "= " : "";
            body.append(Component.literal("\n" + prefix + id + "  ·  " + change).withColor(0xffffff));
            if (mode == Mode.IMPORT && !version.equals(active.mods().get(id))) {
                var loaded = active.mods().get(id);
                body.append("  ·  ").append(loaded == null ? text("not_loaded") : text("profile_loaded", loaded));
            }
        });
        if (saved != null) saved.mods().forEach((id, version) -> {
            if (!mods.containsKey(id)) body.append("\n").append(text("profile_exclude", id, version).copy().withColor(0xffaaaa));
        });
        return body;
    }

    private Button button(Component label, int x, int y, int size, Runnable action) {
        return addRenderableWidget(Button.builder(label, b -> action.run()).bounds(x, y, size, 20).build());
    }

    private void editor(int center, int bottom, int span) {
        int left = center - span / 2;
        int top = (height - 240) / 2 + 65;
        content = text("profile_selection", draft.size(), ServerProfile.MAX_MODS);
        for (int i = first; i < Math.min(first + PAGE, entries.size()); i++) {
            var entry = entries.get(i);
            var selected = draft.get(entry.id());
            String version = selected != null ? selected : entry.active() == null ? entry.saved() : entry.active();
            var label = Component.literal((selected == null ? "[ ]  " : "[+]  ") + entry.id() + "  ·  " + version);
            if (entry.active() == null) label.append("  ·  ").append(text("not_loaded"));
            if (selected != null) label.withColor(0x99ff99);
            var row = button(label, left, top + (i - first) * 23, span, () -> toggle(entry));
            row.setTooltip(Tooltip.create(label.copy().append("\n").append(text("profile_toggle"))));
            row.active = selected != null || draft.size() < ServerProfile.MAX_MODS;
        }
        pagination(center, top + 96, entries.size());
        button(text("profile_active"), center - 150, bottom, 105, () -> {
            draft.clear();
            draft.putAll(active.mods());
            rebuildWidgets();
        }).setTooltip(Tooltip.create(text("profile_reset")));
        button(text("profile_review_button"), center - 42, bottom, 91, () -> show(Mode.SAVE))
                .active = saved == null || !saved.mods().equals(draft);
        button(CommonComponents.GUI_CANCEL, center + 52, bottom, 98, this::onClose);
    }

    private void pagination(int center, int y, int count) {
        button(Component.translatable("mcmoddownloader.prev"), center - 150, y, 90, () -> {
            first -= PAGE;
            rebuildWidgets();
        }).active = first > 0;
        button(Component.translatable("mcmoddownloader.next"), center + 60, y, 90, () -> {
            first += PAGE;
            rebuildWidgets();
        }).active = first + PAGE < count;
    }

    private void picker(int center, int bottom, int span) {
        content = text(files.isEmpty() ? "profile_no_files" : "profile_files");
        int left = center - span / 2;
        addRenderableWidget(new FittingMultiLineTextWidget(left, 38, span, bottom - 160, content, font));
        for (int i = first; i < Math.min(first + PAGE, files.size()); i++) {
            String name = files.get(i);
            var label = Component.literal(name);
            button(label, left, bottom - 116 + (i - first) * 23, span, () -> preview(name))
                    .setTooltip(Tooltip.create(label));
        }
        pagination(center, bottom - 24, files.size());
        button(text("profile_refresh"), center - 150, bottom, 148, this::listFiles);
        button(CommonComponents.GUI_BACK, center + 2, bottom, 148, this::onClose);
    }

    @Override protected void init() {
        int center = width / 2;
        int bottom = height - 30;
        int span = Math.min(width - 20, 440);
        if (mode == Mode.FILES) {
            picker(center, bottom, span);
            return;
        }
        if (mode == Mode.EDIT) {
            editor(center, bottom, span);
            return;
        }
        content = switch (mode) {
            case LOADING, LISTING, READING -> text("profile_loading");
            case EXPORTING -> text("profile_exporting");
            case TRANSFER_ERROR -> feedback;
            case WRITING -> text("profile_writing");
            case ERROR -> text("profile_error");
            case VIEW -> overview();
            case SAVE, IMPORT -> review();
            case DELETE -> text("profile_delete_confirm", server.name);
            case EDIT, FILES -> throw new IllegalStateException();
        };
        int reserve = mode == Mode.VIEW ? (saved == null ? 72 : 96) : 48;
        addRenderableWidget(new FittingMultiLineTextWidget(center - span / 2, 38, span, bottom - reserve, content, font));
        if (!shouldCloseOnEsc()) return;
        if (mode == Mode.SAVE || mode == Mode.DELETE || mode == Mode.IMPORT) {
            String key = mode == Mode.IMPORT ? "profile_import_confirm" : mode == Mode.SAVE ? "profile_save" : "profile_delete";
            button(text(key), center - 150, bottom, 148, this::confirm);
            button(CommonComponents.GUI_CANCEL, center + 2, bottom, 148, this::onClose);
        } else if (mode == Mode.VIEW) {
            int transferY = bottom - (saved == null ? 24 : 48);
            button(text("profile_import"), center - 150, transferY, saved == null ? 300 : 148, this::listFiles)
                    .active = saved == null || saved.samePlatform(active);
            if (saved != null) button(text("profile_export"), center + 2, transferY, 148, this::exportProfile);
            button(text(saved == null ? "profile_create" : "profile_edit"), center - 150, bottom, 108, this::edit)
                    .active = saved == null || saved.samePlatform(active);
            if (saved != null) button(text("profile_apply"), center - 150, bottom - 24, 300,
                    () -> minecraft.setScreen(new ProfileSwitchScreen(this, endpoint, saved))).active = saved.samePlatform(active);
            if (saved != null) button(text("profile_delete"), center - 39, bottom, 103, () -> show(Mode.DELETE));
            button(CommonComponents.GUI_BACK, center + 67, bottom, 83, this::onClose);
        } else button(CommonComponents.GUI_BACK, center - 70, bottom, 140, this::onClose);
    }

    @Override public boolean shouldCloseOnEsc() { return mode != Mode.WRITING && mode != Mode.EXPORTING; }

    @Override public void onClose() {
        if (!shouldCloseOnEsc()) return;
        if (pending != null) pending.cancel(true);
        pending = null;
        if (mode == Mode.SAVE) show(Mode.EDIT);
        else if (mode == Mode.IMPORT || mode == Mode.READING) show(Mode.FILES);
        else if (mode == Mode.EDIT || mode == Mode.DELETE || mode == Mode.FILES || mode == Mode.LISTING
                || mode == Mode.TRANSFER_ERROR) {
            feedback = null;
            show(Mode.VIEW);
        } else minecraft.setScreen(parent);
    }

    @Override public void removed() {
        if (pending != null && shouldCloseOnEsc()) pending.cancel(true);
    }

    @Override public Component getNarrationMessage() {
        return title.copy().append(" ").append(content);
    }

    @Override public void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.drawCenteredString(font, font.plainSubstrByWidth(title.getString(), width - 20), width / 2, 12, 0xffdd77);
        if (!minecraft.options.hideServerAddress) {
            graphics.drawCenteredString(font, font.plainSubstrByWidth(server.ip, width - 20), width / 2, 24, 0xaaaaaa);
        }
        if (mode == Mode.EDIT) {
            int top = (height - 240) / 2;
            graphics.drawCenteredString(font, content, width / 2, top + 45, 0xaaddff);
            if (entries.isEmpty()) graphics.drawCenteredString(font, text("no_installed"), width / 2, top + 91, 0xffffff);
            graphics.drawCenteredString(font, (first / PAGE + 1) + " / " + Math.max(1, (entries.size() + PAGE - 1) / PAGE),
                    width / 2, top + 167, 0xffffff);
        }
    }
}
