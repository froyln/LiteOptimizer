package dev.froyln.liteoptimizer.render;

/**
 * Bridge interface implemented on client-sleepable storage tile entities so
 * {@code WorldClientTeSleepMixin} avoids cross-mixin references.
 */
public interface IClientSleepableTileEntity {
    boolean liteoptimizer$isClientSleeping();
    void liteoptimizer$wakeClientTick();
}
