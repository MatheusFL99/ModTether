package dev.mcmoddownloader.mixin;

import dev.mcmoddownloader.client.DownloaderClient;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TitleScreen.class)
abstract class TitleScreenMixin extends Screen {
    protected TitleScreenMixin(Component title) { super(title); }

    @Inject(method = "init", at = @At("RETURN"))
    private void mcmoddownloader$addManager(CallbackInfo callback) {
        for (var child : children()) {
            if (child instanceof Button row && row.getWidth() == 200
                    && row.getMessage().equals(Component.translatable("menu.online"))) {
                row.setWidth(98);
                addRenderableWidget(DownloaderClient.managerButton((TitleScreen) (Object) this, row));
                return;
            }
        }
    }
}
