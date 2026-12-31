package dev.mcmoddownloader.client;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Drawing operations used by the shared screens across Minecraft render APIs. */
interface ScreenGraphics {
    void drawCenteredString(Font font, String text, int x, int y, int color);
    void drawCenteredString(Font font, Component text, int x, int y, int color);
    void drawCenteredString(Font font, FormattedCharSequence text, int x, int y, int color);
}
