package dev.froyln.liteoptimizer.dev;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.server.integrated.IntegratedServer;

import dev.froyln.liteoptimizer.config.Config;

/**
 * {@code -Dliteoptimizer.bench=<label> [-Dliteoptimizer.bench.warmup=30] [-Dliteoptimizer.bench.seconds=60]}
 * (no commas anywhere — PrismLauncher splits JvmArgs on commas): once a world is loaded,
 * waits the warm-up, then records every frame's duration and, when an integrated server is running,
 * its latest completed tick time, to {@code <gameDir>/bench/<label>.csv}. Leaving the world mid-run
 * restarts the warm-up on re-entry. A finished or failed run quits if {@code -Dliteoptimizer.bench.quit}
 * is set. Combine with {@code -Dliteoptimizer.parity.world=<save>} to auto-load the world
 * without enabling parity instrumentation. JVM flags can also be supplied as benchmark settings in
 * {@code <gameDir>/parity/run.properties}.
 * {@code -Dliteoptimizer.bench.fly=<blocks per tick>} moves the player straight ahead (creative flight)
 * during the recording window — the chunk loading/meshing benchmark (B6).
 * {@code -Dliteoptimizer.bench.profile=1} also keeps vanilla's section profiler running for the
 * recording window and writes {@code <gameDir>/bench/<label>.profile.txt} (ms per frame per section).
 */
public final class BenchRecorder {
    private static final String SPEC = System.getProperty("liteoptimizer.bench");
    private static String label;
    private static long warmupNs = 30_000_000_000L;
    private static long shotAtTick;
    private static boolean shotTaken;
    private static long durationNs = 60_000_000_000L;
    private static long worldSeenAt = -1;
    private static long lastFrame = -1;
    private static long startedAt = -1;
    private static WorldClient recordingWorld;
    private static BenchTickSample lastTick;
    private static FileOutputStream outputFile;
    private static Writer out;
    private static boolean done;
    private static final boolean PROFILE = System.getProperty("liteoptimizer.bench.profile") != null;
    /** blocks per tick flown straight ahead (along the yaw, level) during the recording window; 0 = static pose */
    private static final double FLY = Double.parseDouble(System.getProperty("liteoptimizer.bench.fly", "0"));
    private static int lastPlayerTick = -1;
    public static final boolean SCREENSHOT = System.getProperty("liteoptimizer.screenshot") != null;
    private static int frames;

    static {
        if (SPEC != null) {
            label = SPEC;
            warmupNs = (long) (Double.parseDouble(System.getProperty("liteoptimizer.bench.warmup", "30")) * 1e9);
            durationNs = (long) (Double.parseDouble(System.getProperty("liteoptimizer.bench.seconds", "60")) * 1e9);
        }
    }

    private BenchRecorder() {
    }

    /** Called at the end of every {@code Minecraft.runGameLoop()}, after vanilla switched the profiler off. */
    public static void afterFrame(Minecraft mc) {
        if (PROFILE && startedAt > 0 && !done) {
            mc.profiler.profilingEnabled = true;
        }
    }

    /** one tick of level flight along the yaw; the integrated server's owner is exempt from the speed check */
    private static void fly(net.minecraft.client.entity.EntityPlayerSP player) {
        double yaw = Math.toRadians(player.rotationYaw);
        player.capabilities.isFlying = true;
        player.motionX = 0;
        player.motionY = 0;
        player.motionZ = 0;
        player.setPosition(player.posX - Math.sin(yaw) * FLY, player.posY, player.posZ + Math.cos(yaw) * FLY);
    }

    private static File outputPath(Minecraft mc, String suffix) {
        return new File(new File(mc.gameDir, "bench"), label + suffix);
    }

    private static void writeProfile(Minecraft mc) throws IOException {
        java.util.Map<String, Long> map = ((dev.froyln.liteoptimizer.mixin.dev.bench.ProfilerAccessor) mc.profiler).liteoptimizer$profilingMap();
        long root = map.getOrDefault("root", 1L);
        java.util.List<java.util.Map.Entry<String, Long>> rows = new java.util.ArrayList<>(map.entrySet());
        rows.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        File profile = outputPath(mc, ".profile.txt");
        try (FileOutputStream file = new FileOutputStream(profile);
                Writer w = new OutputStreamWriter(file)) {
            w.write(String.format(Locale.ROOT, "# %s: %d frames, %.3f ms/frame in profiled sections; ms/frame  %%root  section%n", label, frames, root / 1e6 / Math.max(1, frames)));
            w.write("# renders: " + mc.renderGlobal.getDebugInfoRenders() + "\n");
            for (java.util.Map.Entry<String, Long> e : rows) {
                if (e.getValue() * 1000 < root) {
                    break; // < 0.1 %
                }
                w.write(String.format(Locale.ROOT, "%8.3f %6.2f  %s%n", e.getValue() / 1e6 / Math.max(1, frames), 100.0 * e.getValue() / root, e.getKey()));
            }
        }
        Config.LOG.info("[LiteOptimizer] profile written to {}", profile.getAbsolutePath());
        writeRenderList(mc);
    }

    /** the terrain sections rendered this frame, in render order — vanilla's renderInfos or Sodium's solid list */
    private static void writeRenderList(Minecraft mc) throws IOException {
        java.util.List<String> rows = new java.util.ArrayList<>();
        for (Object info : ((dev.froyln.liteoptimizer.mixin.dev.bench.RenderGlobalAccessor) mc.renderGlobal).liteoptimizer$renderInfos()) {
            for (java.lang.reflect.Field f : info.getClass().getDeclaredFields()) {
                if (f.getType() == net.minecraft.client.renderer.chunk.RenderChunk.class) {
                    f.setAccessible(true);
                    try {
                        net.minecraft.client.renderer.chunk.RenderChunk rc = (net.minecraft.client.renderer.chunk.RenderChunk) f.get(info);
                        net.minecraft.util.math.BlockPos p = rc.getPosition();
                        for (net.minecraft.util.BlockRenderLayer layer : net.minecraft.util.BlockRenderLayer.values()) {
                            if (!rc.getCompiledChunk().isLayerEmpty(layer)) {
                                rows.add(layer.name() + " " + p.getX() + " " + p.getY() + " " + p.getZ());
                            }
                        }
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
        }
        me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer sodium = me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer.getInstanceNullable();
        if (rows.isEmpty() && sodium != null) {
            rows = sodium.debugRenderList();
        }
        try (FileOutputStream file = new FileOutputStream(outputPath(mc, ".chunks.txt"));
                Writer w = new OutputStreamWriter(file)) {
            for (String r : rows) {
                w.write(r + "\n");
            }
        }
    }

    private static void closeOutput() throws IOException {
        Writer writer = out;
        // Close the raw file even if the encoder fails while flushing on close.
        try (FileOutputStream file = outputFile) {
            out = null;
            outputFile = null;
            if (writer != null) {
                writer.close();
            }
        }
    }

    private static void resetRecording(Minecraft mc) {
        try {
            closeOutput();
        } catch (IOException e) {
            Config.LOG.error("[LiteOptimizer] bench failed", e);
        } finally {
            stopProfiling(mc);
            recordingWorld = null;
            worldSeenAt = -1;
            startedAt = -1;
            lastFrame = -1;
            lastTick = null;
            lastPlayerTick = -1;
            frames = 0;
            shotAtTick = 0;
            shotTaken = false;
        }
    }

    private static void stopProfiling(Minecraft mc) {
        if (PROFILE && startedAt != -1) {
            mc.profiler.profilingEnabled = false;
        }
    }

    /** Called at the head of every {@code Minecraft.runGameLoop()}. */
    public static void onFrame(Minecraft mc) {
        if (SPEC == null || done) {
            return;
        }
        long now = System.nanoTime();
        if (recordingWorld != null && (recordingWorld != mc.world || mc.player == null)) {
            resetRecording(mc);
        }
        if (mc.world == null || mc.player == null) {
            return;
        }
        if (mc.player.capabilities.allowFlying) {
            mc.player.capabilities.isFlying = true; // hold an airborne pose (creative)
        }
        if (recordingWorld == null) {
            recordingWorld = mc.world;
            worldSeenAt = now;
            // the next multiple of 100 ticks after the warm-up: an absolute world tick, so two runs
            // whose join tick differs by a few ticks still shoot the same tick (beacon beams rotate per tick)
            shotAtTick = (mc.world.getTotalWorldTime() + (long) (warmupNs / 1e9) * 20L) / 100L * 100L + 100L;
        }
        String shot = System.getProperty("liteoptimizer.screenshot");
        if (shot != null && !shotTaken && mc.world.getTotalWorldTime() >= shotAtTick) {
            // the frame of a fixed client tick, from the main framebuffer: the render-parity
            // evidence. A fixed tick (not wall clock) so the lightmap and world time are the same
            // in every run; see EntityRendererFlickerMixin for the torch flicker.
            shotTaken = true;
            net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.gameDir, shot + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
            Config.LOG.info("[LiteOptimizer] screenshot {} saved at client tick {}", shot, shotAtTick);
        }
        if (now - worldSeenAt < warmupNs) {
            lastFrame = -1;
            return;
        }
        boolean finished = false;
        try {
            if (out == null) {
                File f = outputPath(mc, ".csv");
                f.getParentFile().mkdirs();
                outputFile = new FileOutputStream(f);
                out = new OutputStreamWriter(outputFile);
                out.write("frame_ns,mspt_ms\n");
                startedAt = now;
                if (PROFILE) {
                    mc.profiler.clearProfiling();
                    mc.profiler.profilingEnabled = true;
                }
                Config.LOG.info("[LiteOptimizer] bench '{}' recording for {} s", label, durationNs / 1e9);
            }
            // the flight starts after the screenshot (a fixed tick), so both runs fly the same ticks
            if (FLY > 0 && (shotTaken || !SCREENSHOT) && mc.player.ticksExisted != lastPlayerTick) {
                lastPlayerTick = mc.player.ticksExisted;
                fly(mc.player);
            }
            if (lastFrame > 0) {
                String mspt = "";
                IntegratedServer server = mc.getIntegratedServer();
                BenchTickSample tick = server == null ? null : ((BenchTickSample.Source) server).liteoptimizer$completedBenchTick();
                if (tick != null && tick != lastTick) {
                    lastTick = tick;
                    mspt = String.format(Locale.ROOT, "%.3f", tick.durationNs / 1e6);
                }
                out.write((now - lastFrame) + "," + mspt + "\n");
                frames++;
            }
            lastFrame = now;
            finished = now - startedAt >= durationNs && (shotTaken || !SCREENSHOT);
            if (finished) {
                closeOutput();
                Config.LOG.info("[LiteOptimizer] bench '{}' written to {}", label, outputPath(mc, ".csv").getAbsolutePath());
                if (PROFILE) {
                    writeProfile(mc);
                }
            }
        } catch (IOException e) {
            finished = true;
            try {
                closeOutput();
            } catch (IOException closeFailure) {
                e.addSuppressed(closeFailure);
            }
            Config.LOG.error("[LiteOptimizer] bench failed", e);
        } finally {
            if (finished) {
                done = true;
                recordingWorld = null;
                stopProfiling(mc);
                if (System.getProperty("liteoptimizer.bench.quit") != null) {
                    mc.shutdown();
                }
            }
        }
    }
}
