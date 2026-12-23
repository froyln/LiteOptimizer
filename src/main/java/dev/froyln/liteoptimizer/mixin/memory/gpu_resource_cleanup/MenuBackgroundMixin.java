package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import java.util.Map;

import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.util.ResourceLocation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiMainMenu.class)
public abstract class MenuBackgroundMixin extends GuiScreen {
    @Shadow private DynamicTexture viewportTexture;
    @Shadow private ResourceLocation backgroundTexture;

    @Inject(method = "initGui", at = @At("HEAD"))
    private void liteoptimizer$beforeResize(CallbackInfo ci) {
        this.liteoptimizer$releaseBackground();
    }

    @Inject(method = "onGuiClosed", at = @At("RETURN"))
    private void liteoptimizer$afterClose(CallbackInfo ci) {
        this.liteoptimizer$releaseBackground();
    }

    private void liteoptimizer$releaseBackground() {
        if (this.viewportTexture == null || this.backgroundTexture == null) return;
        // Vanilla deleteTexture leaves the dynamic registration and its pixel array in the map.
        Map<ResourceLocation, ITextureObject> textures =
                ((TextureMapAccessor) this.mc.getTextureManager()).liteoptimizer$getTextures();
        DynamicTexture previous = this.viewportTexture;
        ResourceLocation location = this.backgroundTexture;
        this.viewportTexture = null;
        this.backgroundTexture = null;
        if (textures.get(location) != previous) return;
        textures.remove(location);
        for (ITextureObject other : textures.values()) {
            if (other == previous) return;
        }
        previous.deleteGlTexture();
    }
}
