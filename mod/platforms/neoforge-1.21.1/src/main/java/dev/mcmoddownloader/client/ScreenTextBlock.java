package dev.mcmoddownloader.client;

import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Wrapped text whose layout stays independent of the renderer used by the platform. */
final class ScreenTextBlock {
    static final ScreenTextBlock EMPTY = new ScreenTextBlock(null, List.of());
    private final Font font;
    private final List<FormattedCharSequence> lines;

    private ScreenTextBlock(Font font, List<FormattedCharSequence> lines) {
        this.font = font;
        this.lines = List.copyOf(lines);
    }

    static ScreenTextBlock create(Font font, Component content, int width) {
        return new ScreenTextBlock(font, font.split(content, width));
    }

    int getLineCount() { return lines.size(); }

    void renderCentered(ScreenGraphics graphics, int x, int y, int lineHeight, int color) {
        for (int index = 0; index < lines.size(); index++) {
            graphics.drawCenteredString(font, lines.get(index), x, y + index * lineHeight, color);
        }
    }
}
