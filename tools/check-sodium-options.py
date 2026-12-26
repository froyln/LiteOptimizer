#!/usr/bin/env python3
"""Check real Sodium JSON loading/saving without starting Minecraft or OpenGL."""
from importlib import import_module
import os
from pathlib import Path
import subprocess
import tempfile

dependencies = import_module('check-dependencies')

root = Path(__file__).resolve().parent.parent
java, javac = dependencies.jdk_commands()
gson = dependencies.binary_jar('com.google.code.gson/gson/2.8.0')
# Only Minecraft text/logging boundaries are stubbed; config code and Gson are real.
stubs = {
    'net/minecraft/util/text/ITextComponent.java': 'package net.minecraft.util.text; public interface ITextComponent {}',
    'net/minecraft/util/text/TextComponentTranslation.java': 'package net.minecraft.util.text; public class TextComponentTranslation implements ITextComponent { public TextComponentTranslation(String key) {} }',
    'me/jellysquid/mods/sodium/client/SodiumClientMod.java': '''
package me.jellysquid.mods.sodium.client;
public class SodiumClientMod {
    public static final String MODNAME = "LiteOptimizer";
    public static me.jellysquid.mods.sodium.client.gui.SodiumGameOptions settings;
    public static me.jellysquid.mods.sodium.client.gui.SodiumGameOptions options() { return settings; }
    private static final Log LOG = new Log();
    public static Log logger() { return LOG; }
    public static class Log {
        public void info(String message) { throw new AssertionError("reported successful save"); }
        public int errors;
        public int warnings;
        public String warning;
        public Throwable cause;
        public void error(String text, Throwable error) { errors++; }
        public void warn(String text, Throwable error) {
            warnings++;
            warning = text;
            cause = error;
        }
    }
}
''',
    'SodiumOptionsCheck.java': r'''
import java.io.IOException;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.gui.SodiumGameOptions;
public class SodiumOptionsCheck {
    private static void safe(SodiumGameOptions c) {
        assert c.quality.cloudQuality != null;
        assert c.quality.weatherQuality != null;
        assert c.quality.leavesQuality != null;
        assert c.quality.smoothLighting != null;
        assert c.performance.chunkBuilderThreads >= 0;
        assert c.quality.cloudQuality != null;
    }
    private static void defaultsEnabled(SodiumGameOptions c) {
        safe(c);
        assert c.advanced.useEntityCulling;
        assert c.advanced.useChunkMultidraw;
        assert c.advanced.useCompactVertexFormat;
        assert c.advanced.useBlockFaceCulling;
        assert c.advanced.useFogOcclusion;
        assert c.advanced.translucencySorting;
    }
    private static void failedWriteback(Path p, String fixture) throws Exception {
        byte[] original = Files.readAllBytes(p);
        try {
            Files.write(p, original);
            throw new AssertionError("Fixture unexpectedly allowed a write to " + p);
        } catch (FileSystemException e) {
            assert p.toString().equals(e.getFile()) : e;
            assert Arrays.equals(original, Files.readAllBytes(p));
            System.out.println(fixture + ": target write rejected: " + e.getReason());
        }

        SodiumGameOptions c = SodiumGameOptions.load(p);
        safe(c);
        assert !c.quality.enableClouds;
        assert c.performance.chunkBuilderThreads == 3;
        assert Arrays.equals(original, Files.readAllBytes(p));
        SodiumClientMod.Log log = SodiumClientMod.logger();
        assert log.errors == 0 && log.warnings == 1;
        assert ("Couldn't update config file: " + p).equals(log.warning) : log.warning;
        assert log.cause instanceof FileSystemException : log.cause;
        assert p.toString().equals(((FileSystemException) log.cause).getFile()) : log.cause;

        try {
            c.writeChanges();
            throw new AssertionError("Explicit save should propagate the write failure");
        } catch (IOException e) {
            assert log.cause.getMessage().equals(e.getMessage()) : e;
        }
        assert log.errors == 0 && log.warnings == 1;
        assert Arrays.equals(original, Files.readAllBytes(p));
        SodiumClientMod.settings = c;
        new me.jellysquid.mods.sodium.client.gui.options.storage.SodiumOptionsStorage().save();
        assert log.warnings == 2 && log.warning.contains("session only");
        assert Arrays.equals(original, Files.readAllBytes(p));
        System.out.println(fixture + ": startup and GUI writeback checks passed");
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2) {
            failedWriteback(Paths.get(args[0]), args[1]);
            return;
        }
        Path p = Paths.get(args[0]).resolve("options.json");
        defaultsEnabled(new SodiumGameOptions());
        defaultsEnabled(SodiumGameOptions.load(p));
        String old = "{\"advanced\":{\"use_chunk_multidraw\":false,\"use_compact_vertex_format\":false,\"use_block_face_culling\":false,\"use_fog_occlusion\":false,\"translucency_sorting\":false,\"use_entity_culling\":false},\"quality\":{\"enable_clouds\":false},\"performance\":{\"chunk_builder_threads\":3}}";
        Files.write(p, ("\uFEFF" + old).getBytes(StandardCharsets.UTF_8));
        assert !SodiumGameOptions.load(p).quality.enableClouds : "UTF-8 BOM lost saved settings";
        Files.write(p, old.getBytes(StandardCharsets.UTF_8));
        Files.copy(p, p.resolveSibling("legacy.json"));
        SodiumGameOptions c = SodiumGameOptions.load(p);
        safe(c);
        assert !c.quality.enableClouds && !c.advanced.useEntityCulling && !c.advanced.useChunkMultidraw
                && !c.advanced.useCompactVertexFormat && !c.advanced.useBlockFaceCulling && !c.advanced.useFogOcclusion;
        assert !c.advanced.translucencySorting;
        assert c.performance.chunkBuilderThreads == 3;
        safe(SodiumGameOptions.load(p));
        c.advanced.useEntityCulling = true;
        c.advanced.useChunkMultidraw = true;
        c.advanced.useCompactVertexFormat = true;
        c.advanced.useBlockFaceCulling = true;
        c.advanced.useFogOcclusion = true;
        c.advanced.translucencySorting = true;
        c.writeChanges();
        defaultsEnabled(c);
        SodiumGameOptions saved = SodiumGameOptions.load(p);
        defaultsEnabled(saved);
        assert !saved.quality.enableClouds && saved.advanced.useEntityCulling && saved.advanced.useChunkMultidraw;
        assert saved.performance.chunkBuilderThreads == 3;
        Files.copy(p, p.resolveSibling("normalized.json"));
        for (String invalid : new String[]{"null", "{\"advanced\":null}", "{\"quality\":null}", "{\"performance\":null}", "{\"notifications\":null}", "{",
                "{\"quality\":{\"cloud_quality\":\"INVALID\"}}", "{\"quality\":{\"weather_quality\":null}}",
                "{\"quality\":{\"leaves_quality\":\"INVALID\"}}", "{\"quality\":{\"smooth_lighting\":null}}",
                "{\"performance\":{\"chunk_builder_threads\":-1}}"}) {
            Files.write(p, invalid.getBytes(StandardCharsets.UTF_8));
            safe(SodiumGameOptions.load(p));
        }
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Path linked = p.resolveSibling("link.json");
            Files.createSymbolicLink(linked, p.getFileName());
            SodiumGameOptions linkedOptions = SodiumGameOptions.load(linked);
            linkedOptions.performance.chunkBuilderThreads = 2;
            linkedOptions.writeChanges();
            assert Files.isSymbolicLink(linked);
            assert SodiumGameOptions.load(p).performance.chunkBuilderThreads == 2;
        }
        Path directory = Files.createDirectory(p.resolveSibling("blocked"));
        safe(SodiumGameOptions.load(directory));
        assert Files.isDirectory(directory);
        safe(SodiumGameOptions.load(p.resolve("child.json")));
        byte[] corrupt = {(byte) 0xc3, 0x28};
        Files.write(p, corrupt);
        safe(SodiumGameOptions.load(p));
        assert Arrays.equals(corrupt, Files.readAllBytes(p));
        System.out.println("Sodium options check passed");
    }
}
''',
}
with tempfile.TemporaryDirectory(prefix='sodium-options-check-') as d:
    scratch = Path(d)
    sources = [str(root / 'src/main/java/dev/froyln/liteoptimizer/config/ConfigFiles.java')]
    for name, content in stubs.items():
        path = scratch / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content)
        sources.append(str(path))
    for name in ('gui/SodiumGameOptions.java', 'gui/options/FormattedTextProvider.java',
                 'gui/options/storage/OptionStorage.java', 'gui/options/storage/SodiumOptionsStorage.java'):
        sources.append(str(root / 'src/main/java/me/jellysquid/mods/sodium/client' / name))
    subprocess.run([javac, '-cp', str(gson), '-d', d, *sources], check=True)
    runner = [java, '-Dfile.encoding=windows-1252', '-ea', '-cp', d + ':' + str(gson), 'SodiumOptionsCheck']
    subprocess.run([*runner, d], check=True)

    if hasattr(os, 'memfd_create'):
        import fcntl

        for fixture in ('normalized.json', 'legacy.json'):
            # A sealed memfd stays readable but rejects writes even when the runner is root.
            with os.fdopen(os.memfd_create(fixture, os.MFD_ALLOW_SEALING), 'wb') as file:
                file.write((scratch / fixture).read_bytes())
                file.flush()
                fd = file.fileno()
                fcntl.fcntl(fd, fcntl.F_ADD_SEALS, fcntl.F_SEAL_WRITE | fcntl.F_SEAL_SHRINK | fcntl.F_SEAL_GROW)
                subprocess.run([*runner, f'/proc/self/fd/{fd}', fixture], pass_fds=(fd,), check=True)
    else:
        print('Startup writeback checks skipped: Linux memfd_create unavailable')
