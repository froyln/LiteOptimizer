#!/usr/bin/env python3
"""Exercise benchmark tooling using temporary files, a mock launcher and a mock JDK.

Run with Python 3 and matplotlib (the chart script's normal dependency).
"""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
OPTION = Path('src/main/java/dev/froyln/liteoptimizer/config/Option.java')
METRICS = ('frame_mean_ms', 'slowest_1pct_mean_ms', 'fps', 'mspt_mean')


class Fixture(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.home = self.root / 'home'
        self.home.mkdir()
        self.bin = self.root / 'bin'
        self.bin.mkdir()
        (self.root / 'tools').mkdir()
        self.env = dict(os.environ, HOME=str(self.home), TMPDIR=str(self.root),
                        MPLCONFIGDIR=str(self.root / 'mpl'), PYTHONDONTWRITEBYTECODE='1',
                        PATH=str(self.bin) + os.pathsep + os.defpath)
        self.env.pop('JAVA_HOME', None)

    def copy(self, name):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy(ROOT / name, path)
        return path

    def script(self, path, body):
        path.write_text('#!/bin/sh\n' + body)
        path.chmod(0o755)

    def invoke(self, *args):
        return subprocess.run(args, env=self.env, cwd=self.root, text=True,
                              capture_output=True, timeout=30)


class Boot(Fixture):
    missing_artifact = 'No litemod in build/libs/ - run ./gradlew build --offline first.\n'

    def setUp(self):
        super().setUp()
        self.copy('tools/boot-bench.sh')
        self.copy(OPTION)
        self.instance = self.home / '.local/share/multimc/instances/1.12.2'
        self.mc = self.instance / 'minecraft'
        self.mods = self.mc / 'mods/1.12.2'
        self.mods.mkdir(parents=True)
        (self.mods / 'liteoptimizer-old.litemod').write_text('original mod')
        (self.mc / 'bench').mkdir()
        self.opt = self.mc / 'liteconfig/common/liteoptimizer.json'
        (self.instance / 'instance.cfg').write_text('JvmArgs=-Xmx1G\n')
        self.artifact = self.root / 'build/libs/liteoptimizer-liteloader-fixture.litemod'
        self.artifact.parent.mkdir(parents=True)
        self.env.update(MC=str(self.mc), OPT=str(self.opt), FIXTURE=str(self.root))
        (self.home / 'Dev').mkdir()
        self.script(self.home / 'Dev/ai-desktop.sh', '''
set -eu
[ "$1" = status ] && exit 0
[ "$*" = 'exec multimc -l 1.12.2 -o -n BootBenchTester' ]
label=$(sed -n 's/.*-Dliteoptimizer.bootbench=\\([^ ]*\\).*/\\1/p' "$MC/../instance.cfg")
cp "$OPT" "$FIXTURE/config-$label"
[ "${CRASH:-0}" = 1 ] && exit 0
case "$label" in
    off-1) cpu=-1; cores=-1; pct=-1;;
    off-*) cpu=60; cores=0.6; pct=15;;
    on-1) cpu=30; cores=0.3; pct=-1;;
    on-*) cpu=30; cores=0.3; pct=-1;;
esac
printf 'label=%s wall_ms=100 init_ms=50 cpu_ms=%s avg_cores=%s cpu_pct=%s cpus=4\\n' \
    "$label" "$cpu" "$cores" "$pct" > "$MC/bench/boot-$label.txt"
''')
        self.script(self.bin / 'pgrep', '''
case "$2" in
    *=) exit 1;;
    *=*) [ "${FAST_EXIT:-0}" = 0 ] || exit 1
         [ -f "$MC/bench/boot-${2##*=}.txt" ] || exit 1
         [ ! -f "$FIXTURE/seen-${2##*=}" ] || exit 1
         touch "$FIXTURE/seen-${2##*=}";;
esac
''')
        self.script(self.bin / 'sleep', 'echo "$1" >> "$FIXTURE/sleeps"\n')

    def bench(self, *args):
        return self.invoke('bash', 'tools/boot-bench.sh', *args)

    def restored(self, original=None):
        self.assertEqual((self.instance / 'instance.cfg').read_text(), 'JvmArgs=-Xmx1G\n')
        self.assertEqual({p.name: p.read_text() for p in self.mods.iterdir()},
                         {'liteoptimizer-old.litemod': 'original mod'})
        self.assertFalse(list(self.instance.rglob('*.bootbench-backup')))
        if original is None:
            self.assertFalse(self.opt.exists())
        else:
            self.assertEqual(self.opt.read_text(), original)

    def test_missing_artifact(self):
        result = self.bench('1')
        self.assertEqual((result.returncode, result.stdout, result.stderr), (1, '', self.missing_artifact))
        self.restored()
        self.assertFalse(list(self.root.glob('config-*')))

    def test_generated_config_is_removed(self):
        self.artifact.touch()
        result = self.bench('1')
        self.assertEqual((result.returncode, result.stderr), (0, ''))
        self.assertIn('=== Boot Benchmark Summary (median of 1 runs) ===', result.stdout)
        self.restored()

    def test_crash_before_first_poll(self):
        self.artifact.touch()
        self.opt.parent.mkdir(parents=True)
        self.opt.write_text('original config\n')
        self.env['CRASH'] = '1'
        result = self.bench('1')
        self.assertEqual((result.returncode, result.stderr),
                         (3, f"[boot-bench] missing output for 'off-1' — check {self.mc}/logs/latest.log\n"))
        self.assertEqual(result.stdout, "[boot-bench] testing liteoptimizer-liteloader-fixture.litemod "
                         "on MultiMC '1.12.2' via ai-desktop (1 runs each, only='all')\n")
        self.restored('original config\n')
        self.assertEqual(len(list(self.root.glob('config-*'))), 1)
        self.assertLessEqual((self.root / 'sleeps').read_text().splitlines().count('1'), 10)

    def test_output_before_first_poll(self):
        self.artifact.touch()
        self.env['FAST_EXIT'] = '1'
        result = self.bench('1')
        self.assertEqual((result.returncode, result.stderr), (0, ''))
        self.assertIn('=== Boot Benchmark Summary (median of 1 runs) ===', result.stdout)
        self.assertEqual((self.root / 'sleeps').read_text(), '2\n2\n')

    def test_sentinel_samples(self):
        self.artifact.touch()
        result = self.bench('2')
        self.assertEqual((result.returncode, result.stderr), (0, ''))
        summary = result.stdout.split('=== Boot Benchmark Summary (median of 2 runs) ===\n')[1]
        self.assertEqual(summary.splitlines(), [
            '  wall_ms   : off=  100.0ms  on=  100.0ms  delta=  +0.0%',
            '  init_ms   : off=   50.0ms  on=   50.0ms  delta=  +0.0%',
            '  cpu_ms    : off=   60.0ms  on=   30.0ms  delta= -50.0%',
            '  avg_cores : off=    0.6cores  on=    0.3cores  delta= -50.0%',
            '  cpu_pct   : off=   15.0%  on=    n/a  delta=   n/a',
        ])

    def check_options(self, *args, only=None, all_off=False):
        self.artifact.touch()
        result = self.bench('1', *args)
        self.assertEqual((result.returncode, result.stderr), (0, ''))
        options = re.findall(r'^\s*\w+\("(\w+)", (\w+), (true|false),', (ROOT / OPTION).read_text(), re.M)
        self.assertTrue(any(default == 'false' for _, _, default in options))
        for mode in ('off', 'on'):
            expected = {key: (mode == 'on' and (key == 'boot' or only in (None, key)))
                        if key == 'boot' or pillar == 'BOOT' else default == 'true' and not all_off
                        for key, pillar, default in options}
            self.assertEqual(json.loads((self.root / f'config-{mode}-1').read_text()), expected)

    def test_non_boot_options_follow_defaults(self):
        self.check_options()

    def test_only_keeps_default_non_boot_options(self):
        self.check_options('--only', 'smooth_boot_threads', only='smooth_boot_threads')

    def test_all_off_baseline_preserves_boot_selection(self):
        self.check_options('--all-off-baseline', '--only', 'smooth_boot_threads',
                           only='smooth_boot_threads', all_off=True)


class Summary(Fixture):
    def setUp(self):
        super().setUp()
        self.copy('tools/bench-summary.py')
        for name, data in [('valid', '10000000,2\n'), ('missing', '20000000,\n'), ('empty', '')]:
            (self.root / f'{name}.csv').write_text('frame_ns,mspt_ms\n' + data)

    def summary(self, *args):
        return self.invoke(sys.executable, '-Werror::ResourceWarning', 'tools/bench-summary.py', *args)

    def test_no_arguments(self):
        result = self.summary()
        self.assertEqual((result.returncode, result.stdout, result.stderr),
                         (2, '', 'Usage: tools/bench-summary.py <a.csv> [b.csv]\n'))

    def test_header_only(self):
        for args in [('empty.csv',), ('valid.csv', 'empty.csv')]:
            with self.subTest(args=args):
                result = self.summary(*args)
                self.assertEqual((result.returncode, result.stdout, result.stderr),
                                 (1, '', 'empty.csv: no benchmark samples\n'))

    def test_missing_mspt_and_closed_files(self):
        valid = 'valid.csv: 1 frames, 100.0 fps, avg 10.00 ms, 1% low 10.00 ms, max 10.0 ms, mspt avg 2.00 max 2.00\n'
        missing = 'missing.csv: 1 frames, 50.0 fps, avg 20.00 ms, 1% low 20.00 ms, max 20.0 ms, mspt avg nan max nan\n'
        for args, expected in [(('valid.csv',), valid),
                               (('valid.csv', 'missing.csv'), valid + missing +
                                '  frame_avg_ms: +100.0%\n  frame_1pct_low_ms: +100.0%\n'),
                               (('missing.csv', 'valid.csv'), missing + valid +
                                '  frame_avg_ms: -50.0%\n  frame_1pct_low_ms: -50.0%\n')]:
            with self.subTest(args=args):
                result = self.summary(*args)
                self.assertEqual((result.returncode, result.stdout, result.stderr), (0, expected, ''))
        result = self.summary('valid.csv', 'valid.csv')
        self.assertEqual((result.returncode, result.stdout, result.stderr),
                         (0, valid * 2 + '  frame_avg_ms: +0.0%\n  frame_1pct_low_ms: +0.0%\n  mspt_avg: +0.0%\n', ''))


class Plot(Fixture):
    def test_chart_signs_and_even_pair_medians(self):
        self.copy('tools/plot-benchmarks.py')
        bench = self.root / 'docs/benchmarks'
        for case, frame in [('terrain-rd16', 10500000), ('terrain-rd10', 9500000), ('item-frames', 10000000)]:
            directory = bench / case
            directory.mkdir(parents=True)
            for mode, value in [('off', 10000000), ('on', frame)]:
                (directory / f'{mode}.csv').write_text(f'frame_ns\n{value}\n')
        stats = {metric: {'median': 10, 'min': 9, 'max': 11} for metric in METRICS}
        changes = [(-9, 5), (3, 9)]
        current = {workload: dict(off=stats, on=stats, per_pair_change_percent=dict.fromkeys(METRICS, pair))
                   for workload, pair in zip(('B1-full', 'B6-full'), changes)}
        summary = bench / '2026-10-20/summary.json'
        summary.parent.mkdir()
        summary.write_text(json.dumps(current))
        result = self.invoke(sys.executable, 'tools/plot-benchmarks.py')
        charts = bench / 'charts'
        self.assertEqual((result.returncode, result.stdout, result.stderr), (0, f'Charts written to {charts}\n', ''))
        for pattern, expected in [('*frame-time-comparison*.svg', ['+5.0%', '−5.0%', '+0.0%'] * 2),
                                  ('*fps-comparison*.svg', ['−4.8%', '+5.3%', '+0.0%']),
                                  ('whole-mod-*.svg', ['−2.0%', '+6.0%'])]:
            paths = list(charts.glob(pattern))
            self.assertEqual(len(paths), 4 if pattern.startswith('whole') else 1)
            for path in paths:
                with self.subTest(chart=path.name):
                    self.assertEqual(re.findall(r'>([^<>]*\d\.\d%)</text>', path.read_text()), expected)


CHECKS = {
    'audit-regressions': ['org.spongepowered/mixin/0.7.4-SNAPSHOT', 'it.unimi.dsi/fastutil/7.1.0'],
    'chunk-build-revisions': ['it.unimi.dsi/fastutil/7.1.0'],
    'sodium-options': ['com.google.code.gson/gson/2.8.0'],
    'tweakeroo-bridge': ['org.apache.logging.log4j/log4j-api/2.8.1', 'org.apache.logging.log4j/log4j-core/2.8.1'],
}


class JavaChecks(Fixture):
    def setUp(self):
        super().setUp()
        (self.root / 'src').symlink_to(ROOT / 'src', target_is_directory=True)
        helper = 'tools/check-dependencies.py'
        if (ROOT / helper).is_file():
            self.copy(helper)
        self.cache = self.home / '.gradle/caches/modules-2/files-2.1'

    def test_rejects_source_and_javadoc_without_binary_jar(self):
        for name, dependencies in CHECKS.items():
            if name == 'sodium-options':
                continue
            script = self.copy(f'tools/check-{name}.py')
            for suffix in ('sources', 'javadoc'):
                with self.subTest(check=name, classifier=suffix):
                    home = self.root / f'{name}-{suffix}'
                    self.env['HOME'] = str(home)
                    cache = home / self.cache.relative_to(self.home)
                    dependency = cache / dependencies[0]
                    jar = dependency / suffix / f'fixture-{suffix}.jar'
                    jar.parent.mkdir(parents=True)
                    jar.touch()
                    # Give every other dependency a binary so only this classifier is rejected.
                    for other in dependencies[1:]:
                        binary = cache / other / 'binary/fixture.jar'
                        binary.parent.mkdir(parents=True)
                        binary.touch()
                    result = self.invoke(sys.executable, str(script))
                    self.assertEqual((result.returncode, result.stdout, result.stderr),
                                     (1, '', f'No binary JAR found in {dependency}\n'))

    def test_jdk_from_home_or_path_and_binary_dependencies(self):
        jdk = self.root / 'jdk/bin'
        jdk.mkdir(parents=True)
        self.env['MOCK_TRACE'] = str(self.root / 'java-commands')
        for directory in (jdk, self.bin):
            for tool in ('java', 'javac'):
                self.script(directory / tool, 'printf "%s\\n" "$0 $*" >> "$MOCK_TRACE"\n')
        cache = self.cache
        for name, dependencies in CHECKS.items():
            script = self.copy(f'tools/check-{name}.py')
            for dependency in dependencies:
                base = cache / dependency
                for kind, suffix in [('docs', '-javadoc'), ('source', '-sources'), ('binary', '')]:
                    if kind == 'docs' and name == 'sodium-options':
                        continue  # This check's existing Gson selection is outside #105.
                    artifact = base / kind / f'fixture{suffix}.jar'
                    artifact.parent.mkdir(parents=True, exist_ok=True)
                    artifact.touch()
            for bin_path in (jdk, self.bin):
                with self.subTest(check=name, java_home=bin_path == jdk):
                    if bin_path == jdk:
                        self.env['JAVA_HOME'] = str(jdk.parent)
                    else:
                        self.env.pop('JAVA_HOME', None)
                    trace = Path(self.env['MOCK_TRACE'])
                    trace.write_text('')
                    result = self.invoke(sys.executable, str(script))
                    stdout = 'Tweakeroo bridge present/absent checks passed\n' if name == 'tweakeroo-bridge' else ''
                    self.assertEqual((result.returncode, result.stdout, result.stderr), (0, stdout, ''))
                    lines = trace.read_text().splitlines()
                    self.assertTrue(any(line.startswith(f'{bin_path}/javac ') for line in lines))
                    self.assertTrue(any(line.startswith(f'{bin_path}/java ') for line in lines))
                    for line in lines:
                        self.assertTrue(line.startswith(f'{bin_path}/java'))
                        self.assertNotIn('-sources.jar', line)
                        self.assertNotIn('-javadoc.jar', line)
                        for dependency in dependencies:
                            self.assertIn(str(cache / dependency / 'binary/fixture.jar'), line)


if __name__ == '__main__':
    unittest.main(verbosity=2)
