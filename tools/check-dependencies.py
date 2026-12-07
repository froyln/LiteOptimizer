"""Dependency lookup shared by the headless Java checks in this directory."""
import os
from pathlib import Path
import shutil


def binary_jar(coordinate):
    directory = Path.home() / '.gradle/caches/modules-2/files-2.1' / coordinate
    for jar in sorted(directory.glob('*/*.jar')):
        if not jar.name.endswith(('-sources.jar', '-javadoc.jar')) and jar.is_file():
            return jar
    raise SystemExit(f'No binary JAR found in {directory}')


def jdk_commands():
    """Return (java, javac), preferring a complete JDK under JAVA_HOME."""
    java_home = os.environ.get('JAVA_HOME')
    if java_home:
        bin_dir = Path(java_home) / 'bin'
        java = shutil.which(str(bin_dir / 'java'))
        javac = shutil.which(str(bin_dir / 'javac'))
        if java and javac:
            return java, javac
    java = shutil.which('java')
    javac = shutil.which('javac')
    if java and javac:
        return java, javac
    raise SystemExit('JDK not found: set JAVA_HOME or put java and javac on PATH')
