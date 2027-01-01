package dev.mcmoddownloader.mixin;

import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.gui.ModMismatchDisconnectedScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = ModMismatchDisconnectedScreen.class, remap = false)
public interface MismatchAccessor {
    @Accessor("mismatchedChannelData")
    Map<ResourceLocation, Component> mcmoddownloader$channels();
}
