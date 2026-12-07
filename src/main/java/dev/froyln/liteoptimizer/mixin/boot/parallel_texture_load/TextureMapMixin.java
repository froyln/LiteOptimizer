package dev.froyln.liteoptimizer.mixin.boot.parallel_texture_load;

import java.io.IOException;
import java.util.Map;

import net.minecraft.client.renderer.texture.PngSizeInfo;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.boot.TexturePreloader;

/** Decodes plain sprites on boot workers, leaving mipmap generation and stitch order to vanilla. */
@Mixin(TextureMap.class)
public abstract class TextureMapMixin {
    @Shadow @Final
    private Map<String, TextureAtlasSprite> mapRegisteredSprites;

    @Shadow @Final
    private String basePath;

    @Redirect(
        method = "loadSprites",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/TextureMap;loadTextureAtlas(Lnet/minecraft/client/resources/IResourceManager;)V"
        )
    )
    private void liteoptimizer$loadPreloadedAtlas(TextureMap atlas, IResourceManager resourceManager) {
        // Sprites are registered by this point. Scope the real call (including stitch and upload)
        // so throwing exits are covered; callers that bypass loadSprites get the vanilla path.
        try (TexturePreloader.Scope scope = TexturePreloader.beginPreload(
            this, resourceManager, this.mapRegisteredSprites, this.basePath
        )) {
            atlas.loadTextureAtlas(resourceManager);
        }
    }

    @Redirect(
        method = "loadTextureAtlas",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/resources/IResourceManager;getResource(Lnet/minecraft/util/ResourceLocation;)Lnet/minecraft/client/resources/IResource;"
        ),
        require = 2
    )
    private IResource liteoptimizer$reusePreloadedResource(IResourceManager manager, ResourceLocation location) throws IOException {
        return TexturePreloader.interceptGetResource(this, manager, location);
    }

    @Redirect(
        method = "loadTextureAtlas",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/PngSizeInfo;makeFromResource(Lnet/minecraft/client/resources/IResource;)Lnet/minecraft/client/renderer/texture/PngSizeInfo;"
        )
    )
    private PngSizeInfo liteoptimizer$skipPreloadedSizeRead(IResource resource) throws IOException {
        if (resource == TexturePreloader.EMPTY_RESOURCE) {
            return null;
        }
        return PngSizeInfo.makeFromResource(resource);
    }

    @Redirect(
        method = "loadTextureAtlas",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;loadSprite(Lnet/minecraft/client/renderer/texture/PngSizeInfo;Z)V"
        )
    )
    private void liteoptimizer$skipPreloadedLoadSprite(TextureAtlasSprite sprite, PngSizeInfo size, boolean hasAnim) throws IOException {
        if (size == null && TexturePreloader.isPreloadedSprite(this, sprite)) {
            return;
        }
        sprite.loadSprite(size, hasAnim);
    }

    @Redirect(
        method = "generateMipmaps",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/resources/IResourceManager;getResource(Lnet/minecraft/util/ResourceLocation;)Lnet/minecraft/client/resources/IResource;"
        )
    )
    private IResource liteoptimizer$reusePreloadedFrameResource(IResourceManager manager, ResourceLocation location) throws IOException {
        return TexturePreloader.interceptGetResource(this, manager, location);
    }

    @Redirect(
        method = "generateMipmaps",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;loadSpriteFrames(Lnet/minecraft/client/resources/IResource;I)V"
        )
    )
    private void liteoptimizer$reusePreloadedFrames(TextureAtlasSprite sprite, IResource resource, int frameLevels) throws IOException {
        if (resource == TexturePreloader.EMPTY_RESOURCE) {
            TexturePreloader.preparePreloadedFrames(sprite, frameLevels);
        } else {
            sprite.loadSpriteFrames(resource, frameLevels);
        }
    }
}
