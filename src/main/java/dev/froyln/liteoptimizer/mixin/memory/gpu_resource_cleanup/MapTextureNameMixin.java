package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(targets = "net.minecraft.client.gui.MapItemRenderer$Instance")
public abstract class MapTextureNameMixin {
    @ModifyArg(method = "<init>(Lnet/minecraft/client/gui/MapItemRenderer;Lnet/minecraft/world/storage/MapData;)V", index = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/TextureManager;getDynamicTextureLocation(Ljava/lang/String;Lnet/minecraft/client/renderer/texture/DynamicTexture;)Lnet/minecraft/util/ResourceLocation;"))
    private String liteoptimizer$mapTextureName(String name) {
        // TextureManager keeps a counter per name forever. Its suffix already makes each location unique.
        return "map/liteoptimizer";
    }
}
