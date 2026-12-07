#!/usr/bin/env python3
"""Compile and run the headless BootScheduler self-check (set JAVA_HOME for Java 8)."""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile


if __name__ == '__main__':
    java, javac = import_module('check-dependencies').jdk_commands()
    root = Path(__file__).resolve().parent.parent
    source = root / 'src/main/java/dev/froyln/liteoptimizer/boot/BootScheduler.java'
    with tempfile.TemporaryDirectory(prefix='lite-boot-chunk-workers-') as classes:
        result = subprocess.run([javac, '-d', classes, str(source)])
        if result.returncode:
            raise SystemExit(result.returncode)
        raise SystemExit(subprocess.run([
            java, '-ea', '-cp', classes, 'dev.froyln.liteoptimizer.boot.BootScheduler',
        ]).returncode)
