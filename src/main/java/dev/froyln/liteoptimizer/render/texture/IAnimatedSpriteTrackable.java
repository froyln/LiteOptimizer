package dev.froyln.liteoptimizer.render.texture;

/**
 * Duck interface implemented on {@code TextureAtlasSprite} to track whether an animated sprite
 * was visible or sampled during the current tick before updating its GPU texture region.
 */
public interface IAnimatedSpriteTrackable {
    boolean liteoptimizer$isAnimated();

    void liteoptimizer$markActive();

    boolean liteoptimizer$consumeActive();
}
