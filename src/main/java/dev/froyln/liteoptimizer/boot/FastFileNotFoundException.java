package dev.froyln.liteoptimizer.boot;

import java.io.FileNotFoundException;

/**
 * Stackless {@link FileNotFoundException} for expected missing-resource probes (e.g. optional
 * {@code .mcmeta} or fallback pack lookups), avoiding expensive stack-trace capture during boot.
 */
public final class FastFileNotFoundException extends FileNotFoundException {
    private static final long serialVersionUID = 1L;

    public FastFileNotFoundException(String message) {
        super(message);
    }

    @Override
    public Throwable fillInStackTrace() {
        return this;
    }
}
