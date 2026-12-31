package dev.mcmoddownloader.client;

import java.util.concurrent.Executor;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Minecraft 1.21.1 rendering and keyboard boundary for the shared screens. */
abstract class PlatformScreen extends Screen {
    protected PlatformScreen(Component title) { super(title); }

    @Override public final void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderContents(new Drawing(graphics), mouseX, mouseY, partialTick);
    }

    protected abstract void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick);
    protected final Executor ioExecutor() { return net.minecraft.Util.ioPool(); }
    protected boolean handleKey(int key, int scanCode, int modifiers) { return false; }
    protected final int protocolVersion() { return SharedConstants.getCurrentVersion().getProtocolVersion(); }

    @Override public final boolean keyPressed(int key, int scanCode, int modifiers) {
        return handleKey(key, scanCode, modifiers) || super.keyPressed(key, scanCode, modifiers);
    }

    private record Drawing(GuiGraphics graphics) implements ScreenGraphics {
        @Override public void drawCenteredString(Font font, String text, int x, int y, int color) {
            graphics.drawCenteredString(font, text, x, y, color);
        }
        @Override public void drawCenteredString(Font font, Component text, int x, int y, int color) {
            graphics.drawCenteredString(font, text, x, y, color);
        }
        @Override public void drawCenteredString(Font font, FormattedCharSequence text, int x, int y, int color) {
            graphics.drawCenteredString(font, text, x, y, color);
        }
    }
}
