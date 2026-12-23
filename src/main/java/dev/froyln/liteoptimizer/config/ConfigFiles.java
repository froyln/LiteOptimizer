package dev.froyln.liteoptimizer.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Publish complete UTF-8 settings files without truncating the previous version. */
public final class ConfigFiles {
    private ConfigFiles() {
    }

    public static void write(Path path, String json) throws IOException {
        Path target = path.toAbsolutePath();
        if (Files.isSymbolicLink(target)) {
            target = target.toRealPath();
        }
        if (!Files.notExists(target) && (!Files.isRegularFile(target) || !Files.isWritable(target))) {
            throw new AccessDeniedException(path.toString());
        }
        Path directory = target.getParent();
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, ".liteoptimizer-", ".tmp");
        try {
            Files.write(temp, json.getBytes(StandardCharsets.UTF_8));
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
