package dev.froyln.liteoptimizer.dev;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * Bench profile mode: every built terrain section's vertex bytes (vanilla's BLOCK layout, 28 B per
 * vertex) go to {@code bench/vtx-<label>/<x>_<y>_<z>_<layer>.bin}, from vanilla's BufferBuilder or
 * from Sodium's mesh, so the two renderers' meshes can be compared vertex by vertex
 * ({@code tools/vtx-diff.py}).
 */
public final class VertexDump {
    public static final boolean ENABLED = System.getProperty("liteoptimizer.bench.profile") != null && System.getProperty("liteoptimizer.bench") != null;
    private static final Path DIR = Paths.get("bench", "vtx-" + System.getProperty("liteoptimizer.bench"));

    private VertexDump() {
    }

    public static void dump(int x, int y, int z, String layer, ByteBuffer data) {
        if (!ENABLED) {
            return;
        }
        Path target = DIR.resolve(x + "_" + y + "_" + z + "_" + layer + ".bin");
        ByteBuffer copy = data.duplicate();
        try {
            Files.createDirectories(DIR);
            Path temp = Files.createTempFile(DIR, ".vertex-dump-", ".tmp");
            try {
                try (FileChannel ch = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                    while (copy.hasRemaining()) {
                        ch.write(copy);
                    }
                }
                // Never fall back to a non-atomic move: readers must not see partial dumps.
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException e) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException | RuntimeException cleanup) {
                    e.addSuppressed(cleanup);
                }
                throw e;
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
