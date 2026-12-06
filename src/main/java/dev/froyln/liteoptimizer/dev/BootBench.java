package dev.froyln.liteoptimizer.dev;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.util.Locale;

import net.minecraft.client.Minecraft;

import dev.froyln.liteoptimizer.config.Config;

/**
 * Dev-only startup benchmark helper, gated by {@code -Dliteoptimizer.bootbench=<label>}.
 * Measures JVM wall time to the first {@code GuiMainMenu} frame, {@code Minecraft.init()} duration,
 * and total JVM process CPU time (plus average core utilization) so Smooth Boot changes can be
 * verified with before/after numbers.
 */
public final class BootBench {
    public static final String LABEL = System.getProperty("liteoptimizer.bootbench");
    public static final boolean QUIT = System.getProperty("liteoptimizer.bootbench.quit") != null;

    private static final long JVM_START_MS = ManagementFactory.getRuntimeMXBean().getStartTime();
    private static long initStartNs;
    private static long initEndNs;
    private static boolean recorded;

    private BootBench() {
    }

    public static void onInitStart() {
        if (initStartNs == 0L) {
            initStartNs = System.nanoTime();
        }
    }

    public static void onInitEnd() {
        if (initEndNs == 0L) {
            initEndNs = System.nanoTime();
        }
    }

    public static void onMainMenuReady(Minecraft mc) {
        if (LABEL == null || recorded) {
            return;
        }
        recorded = true;
        long wallMs = System.currentTimeMillis() - JVM_START_MS;
        long initMs = (initStartNs != 0L && initEndNs >= initStartNs)
            ? (initEndNs - initStartNs) / 1_000_000L
            : -1L;
        long cpuMs = readProcessCpuMs();
        int cpus = Runtime.getRuntime().availableProcessors();
        double avgCores = (wallMs > 0L && cpuMs >= 0L) ? ((double) cpuMs / (double) wallMs) : -1.0;
        double cpuPct = (avgCores >= 0.0 && cpus > 0) ? (100.0 * avgCores / cpus) : -1.0;

        String line = String.format(Locale.ROOT,
            "label=%s wall_ms=%d init_ms=%d cpu_ms=%d avg_cores=%.2f cpu_pct=%.1f cpus=%d",
            LABEL, wallMs, initMs, cpuMs, avgCores, cpuPct, cpus
        );
        Config.LOG.info("[LiteOptimizer] bootbench {}", line);

        File out = new File(new File(mc.gameDir, "bench"), "boot-" + LABEL + ".txt");
        try {
            out.getParentFile().mkdirs();
            FileWriter w = new FileWriter(out);
            try {
                w.write(line);
                w.write('\n');
            } finally {
                w.close();
            }
        } catch (IOException e) {
            Config.LOG.warn("[LiteOptimizer] bootbench failed to write {}: {}", out, e.toString());
        }

        if (QUIT) {
            mc.shutdown();
        }
    }

    private static long readProcessCpuMs() {
        try {
            OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
            if (bean instanceof com.sun.management.OperatingSystemMXBean) {
                long ns = ((com.sun.management.OperatingSystemMXBean) bean).getProcessCpuTime();
                if (ns >= 0L) {
                    return ns / 1_000_000L;
                }
            }
        } catch (Throwable ignored) {
        }
        return -1L;
    }
}
