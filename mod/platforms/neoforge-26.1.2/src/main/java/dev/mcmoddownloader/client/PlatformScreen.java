package dev.mcmoddownloader.client;

import java.util.concurrent.Executor;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** Minecraft 26.1.2 rendering and keyboard boundary for the shared screens. */
abstract class PlatformScreen extends Screen {
    protected PlatformScreen(Component title) { super(title); }

    @Override public final void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        renderContents(new Drawing(graphics), mouseX, mouseY, partialTick);
    }

    protected abstract void renderContents(ScreenGraphics graphics, int mouseX, int mouseY, float partialTick);
    protected final Executor ioExecutor() { return net.minecraft.util.Util.ioPool(); }
    protected boolean handleKey(int key, int scanCode, int modifiers) { return false; }
    protected final int protocolVersion() { return SharedConstants.getCurrentVersion().protocolVersion(); }

    @Override public final boolean keyPressed(KeyEvent event) {
        return handleKey(event.key(), event.scancode(), event.modifiers()) || super.keyPressed(event);
    }

    private record Drawing(GuiGraphicsExtractor graphics) implements ScreenGraphics {
        @Override public void drawCenteredString(Font font, String text, int x, int y, int color) {
            graphics.centeredText(font, text, x, y, 0xff000000 | color);
        }
        @Override public void drawCenteredString(Font font, Component text, int x, int y, int color) {
            graphics.centeredText(font, text, x, y, 0xff000000 | color);
        }
        @Override public void drawCenteredString(Font font, FormattedCharSequence text, int x, int y, int color) {
            graphics.centeredText(font, text, x, y, 0xff000000 | color);
        }
    }
}

