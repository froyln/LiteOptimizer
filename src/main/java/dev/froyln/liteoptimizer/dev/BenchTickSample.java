package dev.froyln.liteoptimizer.dev;

/** The integrated server's latest completed tick, consumed by the render thread. */
public final class BenchTickSample {
    public final long durationNs;

    public BenchTickSample(long durationNs) {
        this.durationNs = durationNs;
    }

    public interface Source {
        BenchTickSample liteoptimizer$completedBenchTick();
    }
}
