#!/usr/bin/env python3
"""Headless regression checks for VertexDump and vtx-diff (use Java 8 on PATH)."""
import os
import pathlib
import struct
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
JAVA_SOURCE = ROOT / 'src/main/java/dev/froyln/liteoptimizer/dev/VertexDump.java'
DIFF = ROOT / 'tools/vtx-diff.py'
VERTEX = struct.Struct('<3f4B2f2h')

LAUNCH_STUB = '''
package net.minecraft.launchwrapper;

public class Launch {
    public static final java.io.File minecraftHome =
            new java.io.File(System.getProperty("vertexDumpCheck.gameDir", "."));
}
'''

HARNESS = r'''
import dev.froyln.liteoptimizer.dev.VertexDump;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

public class VertexDumpCheck {
    private static final Path DIR = Paths.get("bench", "vtx-test");
    private static final Path FILE = DIR.resolve("1_2_3_SOLID.bin");

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void dump(ByteBuffer data) {
        VertexDump.dump(1, 2, 3, "SOLID", data);
    }

    private static byte[] payload(int length, byte seed) {
        byte[] data = new byte[length];
        for (int i = 0; i < length; i++) data[i] = (byte) (seed + i % 251);
        return data;
    }

    private static void onlyPublishedFile() throws Exception {
        try (Stream<Path> entries = Files.list(DIR)) {
            require(Arrays.equals(entries.toArray(), new Object[] {FILE}), "leftover staging file");
        }
    }

    private static void concurrentSnapshots() throws Exception {
        byte[] initial = payload(28, (byte) 3);
        byte[] first = payload(28 * 150000, (byte) 17);
        byte[] second = payload(28 * 110000, (byte) 31);
        dump(ByteBuffer.wrap(initial));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?> a = pool.submit(() -> { rebuild(ready, start, first); return null; });
            Future<?> b = pool.submit(() -> { rebuild(ready, start, second); return null; });
            ready.await();
            start.countDown();
            do {
                byte[] read = Files.readAllBytes(FILE);
                require(Arrays.equals(read, initial) || Arrays.equals(read, first) || Arrays.equals(read, second),
                        "observed a partial or mixed snapshot (" + read.length + " bytes)");
            } while (!a.isDone() || !b.isDone());
            a.get();
            b.get();
            byte[] read = Files.readAllBytes(FILE);
            require(Arrays.equals(read, first) || Arrays.equals(read, second), "final snapshot not a complete rebuild");
            onlyPublishedFile();
        } finally {
            pool.shutdownNow();
        }
    }

    private static void rebuild(CountDownLatch ready, CountDownLatch start, byte[] data) throws Exception {
        ready.countDown();
        start.await();
        ByteBuffer buffer = ByteBuffer.wrap(data);
        for (int i = 0; i < 24; i++) dump(buffer);
    }

    private static void preserveRange() throws Exception {
        dump(ByteBuffer.wrap(new byte[28]));
        ByteBuffer data = ByteBuffer.wrap(new byte[] {90, 1, 2, 3, 91});
        data.position(1);
        data.limit(4);
        dump(data);
        require(Arrays.equals(Files.readAllBytes(FILE), new byte[] {1, 2, 3}), "wrong buffer range");
        require(data.position() == 1 && data.limit() == 4, "input position or limit changed");
        onlyPublishedFile();
    }

    private static void failedPublication() throws Exception {
        Files.createDirectories(FILE);
        Path marker = FILE.resolve("marker");
        byte[] original = {31};
        Files.write(marker, original);
        try {
            dump(ByteBuffer.wrap(new byte[] {21}));
            throw new AssertionError("expected publication failure");
        } catch (IllegalStateException expected) {
            require(Arrays.equals(Files.readAllBytes(marker), original), "failed publication changed target");
            onlyPublishedFile();
        }
    }

    private static void publicationMode(boolean replace) throws Exception {
        Files.createDirectories(DIR);
        Set<PosixFilePermission> expected;
        if (replace) {
            Files.write(FILE, new byte[] {31});
            expected = PosixFilePermissions.fromString("r--------");
            Files.setPosixFilePermissions(FILE, expected);
        } else {
            Path ordinary = DIR.resolve("ordinary.bin");
            // The original dumper used FileOutputStream for first publication.
            try (FileOutputStream out = new FileOutputStream(ordinary.toFile())) {
                out.write(31);
            }
            expected = Files.getPosixFilePermissions(ordinary);
            Files.delete(ordinary);
        }
        byte[] data = {21, 22};
        dump(ByteBuffer.wrap(data));
        require(Arrays.equals(Files.readAllBytes(FILE), data), "wrong published data");
        onlyPublishedFile();
        Set<PosixFilePermission> actual = Files.getPosixFilePermissions(FILE);
        require(actual.equals(expected), "published mode " + PosixFilePermissions.toString(actual)
                + ", expected " + PosixFilePermissions.toString(expected));
    }

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "concurrent": concurrentSnapshots(); break;
            case "range": preserveRange(); break;
            case "game-dir": dump(ByteBuffer.wrap(new byte[] {1, 2, 3})); break;
            case "failure": failedPublication(); break;
            case "initial-mode": publicationMode(false); break;
            case "replacement-mode": publicationMode(true); break;
            case "disabled":
                dump(ByteBuffer.wrap(new byte[28]));
                require(!Files.exists(Paths.get("bench")), "disabled dump created output");
                break;
            default: throw new AssertionError(args[0]);
        }
    }
}
'''


class VertexDumpTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        scratch = tempfile.TemporaryDirectory(prefix='vertex-dump-check-')
        cls.addClassCleanup(scratch.cleanup)
        cls.classes = pathlib.Path(scratch.name)
        harness = cls.classes / 'VertexDumpCheck.java'
        harness.write_text(HARNESS, encoding='utf-8')
        launch = cls.classes / 'Launch.java'
        launch.write_text(LAUNCH_STUB, encoding='utf-8')
        subprocess.run(['javac', '-d', str(cls.classes), str(launch), str(JAVA_SOURCE), str(harness)],
                       cwd=cls.classes, check=True, timeout=30)

    def run_harness(self, case, enabled=True, umask=None):
        flags = ['-Dliteoptimizer.bench.profile', '-Dliteoptimizer.bench=test'] if enabled else []
        command = ['java', *flags, '-cp', str(self.classes), 'VertexDumpCheck', case]
        if umask is not None:
            command = ['sh', '-c', 'umask "$1" && shift && exec "$@"', 'sh', umask, *command]
        with tempfile.TemporaryDirectory(prefix='vertex-dump-case-') as cwd:
            result = subprocess.run(command, cwd=cwd, capture_output=True, text=True, timeout=30)
        self.assertEqual((result.returncode, result.stdout, result.stderr), (0, '', ''))

    def test_concurrent_publication(self):
        self.run_harness('concurrent')

    def test_dump_preserves_buffer_range(self):
        self.run_harness('range')

    def test_disabled_dump_leaves_no_output(self):
        self.run_harness('disabled', enabled=False)

    def test_dump_uses_game_directory_instead_of_working_directory(self):
        with tempfile.TemporaryDirectory(prefix='vertex-dump-game-dir-') as scratch:
            cwd = pathlib.Path(scratch, 'cwd')
            game_dir = pathlib.Path(scratch, 'game')
            cwd.mkdir()
            game_dir.mkdir()
            command = ['java', '-Dliteoptimizer.bench.profile', '-Dliteoptimizer.bench=test',
                       f'-DvertexDumpCheck.gameDir={game_dir}', '-cp', str(self.classes),
                       'VertexDumpCheck', 'game-dir']
            result = subprocess.run(command, cwd=cwd, capture_output=True, text=True, timeout=30)
            self.assertEqual((result.returncode, result.stdout, result.stderr), (0, '', ''))
            self.assertEqual(list(cwd.iterdir()), [], 'dump wrote into the JVM working directory')
            dump_dir = game_dir / 'bench' / 'vtx-test'
            dump = dump_dir / '1_2_3_SOLID.bin'
            self.assertEqual(list(dump_dir.iterdir()), [dump])
            self.assertEqual(dump.read_bytes(), bytes([1, 2, 3]))

    def test_failed_publication_leaves_target_and_no_temp_file(self):
        self.run_harness('failure')

    @unittest.skipUnless(os.name == 'posix', 'requires POSIX file modes')
    def test_initial_publication_matches_ordinary_file_mode(self):
        for mask in ('0022', '0027'):
            with self.subTest(umask=mask):
                self.run_harness('initial-mode', umask=mask)

    @unittest.skipUnless(os.name == 'posix', 'requires POSIX file modes')
    def test_replacement_preserves_restrictive_file_mode(self):
        self.run_harness('replacement-mode', umask='0022')


class VertexDiffTest(unittest.TestCase):
    maxDiff = None

    def check_diff(self, left, right, code, stdout, stderr=''):
        with tempfile.TemporaryDirectory(prefix='vertex-diff-case-') as cwd:
            for name, dumps in [('a', left), ('b', right)]:
                directory = pathlib.Path(cwd, name)
                directory.mkdir()
                for filename, data in dumps.items():
                    (directory / filename).write_bytes(data)
            result = subprocess.run([sys.executable, str(DIFF), 'a', 'b'], cwd=cwd,
                                    capture_output=True, text=True, timeout=10)
            for name, dumps in [('a', left), ('b', right)]:
                directory = pathlib.Path(cwd, name)
                self.assertEqual({p.name: p.read_bytes() for p in directory.iterdir()}, dumps)
        self.assertEqual((result.returncode, result.stdout, result.stderr), (code, stdout, stderr))

    def test_rejects_misalignment_before_classifying(self):
        vertex = bytes(28)
        self.check_diff(
            {'a-trailing.bin': vertex + b'a', 'b-shader.bin': bytes(68), 'c-identical.bin': b'a',
             'd-left.bin': b'x', 'e-right.bin': vertex},
            {'a-trailing.bin': vertex + b'b', 'b-shader.bin': bytes(67) + b'x', 'c-identical.bin': b'a',
             'd-left.bin': vertex, 'e-right.bin': vertex + b'x'},
            1,
            'sections only in a 0 []\nsections only in b 0 []\n{}\n',
            'a-trailing.bin: invalid 28-byte stride (a: 29 bytes, b: 29 bytes)\n'
            'b-shader.bin: invalid 28-byte stride (a: 68 bytes, b: 68 bytes)\n'
            'c-identical.bin: invalid 28-byte stride (a: 1 bytes, b: 1 bytes)\n'
            'd-left.bin: invalid 28-byte stride (a: 1 bytes, b: 28 bytes)\n'
            'e-right.bin: invalid 28-byte stride (a: 28 bytes, b: 29 bytes)\n',
        )

    def test_ignores_in_progress_staging_files(self):
        self.check_diff({'live.bin': bytes(28), '.vertex-dump-123.tmp': b'partial'}, {'live.bin': bytes(28)},
                        0, "sections only in a 0 []\nsections only in b 0 []\n{'same': 1}\n")

    def test_preserves_valid_comparison_results(self):
        v0 = VERTEX.pack(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        v1 = VERTEX.pack(1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        before, after = VERTEX.unpack(v0), VERTEX.unpack(v1)
        self.check_diff(
            {'a-count.bin': v0, 'b-same.bin': v1, 'c-order.bin': v0 + v1, 'd-content.bin': v0,
             'left.bin': v0},
            {'a-count.bin': v0 + v1, 'b-same.bin': v1, 'c-order.bin': v1 + v0, 'd-content.bin': v1,
             'right.bin': v1},
            0,
            "sections only in a 1 ['left.bin']\nsections only in b 1 ['right.bin']\n"
            "{'count': 1, 'same': 1, 'differ': 2}\ncount ('a-count.bin', 1, 2)\n"
            f"differ ('c-order.bin', 2, {{'pos': 2}}, 'order-only', (0, {before}, {after}))\n"
            f"differ ('d-content.bin', 1, {{'pos': 1}}, 'content', (0, {before}, {after}))\n",
        )


if __name__ == '__main__':
    unittest.main()
