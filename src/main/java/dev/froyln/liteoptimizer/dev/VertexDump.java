package dev.froyln.liteoptimizer.dev;

import net.minecraft.launchwrapper.Launch;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.UUID;

/**
 * Bench profile mode: every built terrain section's vertex bytes (vanilla's BLOCK layout, 28 B per
 * vertex) go to {@code bench/vtx-<label>/<x>_<y>_<z>_<layer>.bin} under the game directory, from
 * vanilla's BufferBuilder or Sodium's mesh, so the two renderers' meshes can be compared vertex by vertex
 * ({@code tools/vtx-diff.py}).
 */
public final class VertexDump {
    public static final boolean ENABLED = System.getProperty("liteoptimizer.bench.profile") != null && System.getProperty("liteoptimizer.bench") != null;
    private static final Path DIR = new File(Launch.minecraftHome, "bench").toPath()
            .resolve("vtx-" + System.getProperty("liteoptimizer.bench"));
    private static final Set<PosixFilePermission> PRIVATE_DIRECTORY = PosixFilePermissions.fromString("rwx------");
    private static final String STAGING_PREFIX = ".vertex-dump-";
    private static final String STAGING_SUFFIX = ".tmp";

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
            publish(target, copy);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void publish(Path target, ByteBuffer copy) throws IOException {
        boolean posix = Files.getFileStore(DIR).supportsFileAttributeView(PosixFileAttributeView.class);
        Path stagingDir = null;
        Path temp = null;
        try {
            if (posix) {
                // Ordinary file creation applies the process umask. Keep the payload behind
                // an owner-only directory until the atomic move, even under a permissive umask.
                Path name = DIR.resolve(STAGING_PREFIX + UUID.randomUUID() + STAGING_SUFFIX);
                stagingDir = Files.createDirectory(name, PosixFilePermissions.asFileAttribute(PRIVATE_DIRECTORY));
                if (!Files.isWritable(stagingDir) || !Files.isExecutable(stagingDir)) {
                    // The umask may also remove the owner's access to the staging directory.
                    Files.setPosixFilePermissions(stagingDir, PRIVATE_DIRECTORY);
                }
                temp = stagingDir.resolve("dump");
            } else {
                temp = Files.createTempFile(DIR, STAGING_PREFIX, STAGING_SUFFIX);
            }
            try (FileChannel ch = posix ? FileChannel.open(temp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
                    : FileChannel.open(temp, StandardOpenOption.WRITE)) {
                while (copy.hasRemaining()) {
                    ch.write(copy);
                }
            }
            if (posix) {
                preserveExistingMode(target, temp);
            }
            // Never fall back to a non-atomic move: readers must not see partial dumps.
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            if (stagingDir != null) {
                Files.delete(stagingDir);
            }
        } catch (IOException | RuntimeException e) {
            cleanup(temp, e);
            cleanup(stagingDir, e);
            throw e;
        }
    }

    private static void preserveExistingMode(Path target, Path temp) throws IOException {
        PosixFileAttributes existing;
        try {
            existing = Files.readAttributes(target, PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return;
        }
        if (existing.isRegularFile()) {
            Files.setPosixFilePermissions(temp, existing.permissions());
        }
    }

    private static void cleanup(Path path, Exception failure) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException | RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
        }
    }
}
