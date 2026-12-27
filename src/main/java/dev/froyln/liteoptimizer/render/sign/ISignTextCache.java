package dev.froyln.liteoptimizer.render.sign;

/**
 * Duck interface implemented on {@code TileEntitySign} to hold cached formatted lines and widths.
 */
public interface ISignTextCache {
    SignTextCache liteoptimizer$getTextCache();

    void liteoptimizer$setTextCache(SignTextCache cache);

    void liteoptimizer$invalidateTextCache();
}
