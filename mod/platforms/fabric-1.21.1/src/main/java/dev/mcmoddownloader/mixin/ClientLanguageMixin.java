package dev.mcmoddownloader.mixin;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import net.minecraft.client.resources.language.ClientLanguage;
import net.minecraft.locale.Language;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(ClientLanguage.class)
abstract class ClientLanguageMixin {
    // Plain Fabric Loader does not mount mod resources. Seed the language map before
    // vanilla applies resource packs so user translations can still override ours.
    @ModifyVariable(method = "loadFrom", at = @At("STORE"), ordinal = 0)
    private static Map<String, String> mcmoddownloader$translations(Map<String, String> entries,
            ResourceManager resources, List<String> languages, boolean rightToLeft) {
        for (String language : languages) {
            if (!language.equals("en_us") && !language.equals("pt_br")) continue;
            String path = "/assets/mcmoddownloader/lang/" + language + ".json";
            try (var input = ClientLanguage.class.getResourceAsStream(path)) {
                if (input == null) throw new IOException("Missing " + path);
                Language.loadFromJson(input, (key, value) -> {
                    if (key.startsWith("mcmoddownloader.")) entries.put(key, value);
                });
            } catch (IOException | RuntimeException failure) {
                LogUtils.getLogger().warn("Could not load {}", path, failure);
            }
        }
        return entries;
    }
}
