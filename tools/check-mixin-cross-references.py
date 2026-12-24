#!/usr/bin/env python3
"""Verify no mixin class directly references another mixin class in source or bytecode."""
from pathlib import Path
import re
import struct
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
MIXIN_SRC = ROOT / 'src/main/java/dev/froyln/liteoptimizer/mixin'
MIXIN_PKG = 'dev.froyln.liteoptimizer.mixin'
MIXIN_INTERNAL = 'dev/froyln/liteoptimizer/mixin/'
INTERNAL_REF_RE = re.compile(r'dev/froyln/liteoptimizer/mixin/[A-Za-z0-9_/$]+')
TOKEN_RE = re.compile(r'\b[A-Za-z_$][A-Za-z0-9_$]*\b')
IMPORT_RE = re.compile(r'^\s*import\s+(?:static\s+)?(dev\.froyln\.liteoptimizer\.mixin\.[A-Za-z0-9_.$*]+)\s*;', re.MULTILINE)
DECL_RE = re.compile(r'\b(?:class|interface|enum)\s+([A-Za-z_$][A-Za-z0-9_$]*)\b')
PKG_RE = re.compile(r'^\s*package\s+([A-Za-z0-9_.]+)\s*;', re.MULTILINE)


def strip_comments_and_literals(text):
    out = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ''
        if ch == '/' and nxt == '/':
            i += 2
            while i < n and text[i] != '\n':
                i += 1
        elif ch == '/' and nxt == '*':
            i += 2
            while i + 1 < n and not (text[i] == '*' and text[i + 1] == '/'):
                if text[i] == '\n':
                    out.append('\n')
                i += 1
            i += 2
        elif ch in ('"', "'"):
            quote = ch
            i += 1
            while i < n:
                if text[i] == '\\':
                    i += 2
                    continue
                if text[i] == quote:
                    i += 1
                    break
                if text[i] == '\n':
                    out.append('\n')
                i += 1
            out.append(' ')
        else:
            out.append(ch)
            i += 1
    return ''.join(out)


def check_sources():
    files = sorted(MIXIN_SRC.rglob('*.java'))
    pkg_types = {}
    file_info = []
    for path in files:
        cleaned = strip_comments_and_literals(path.read_text(encoding='utf-8'))
        pkg_match = PKG_RE.search(cleaned)
        if not pkg_match:
            continue
        pkg = pkg_match.group(1)
        top_name = path.stem
        pkg_types.setdefault(pkg, set()).add(top_name)
        file_info.append((path, pkg, top_name, cleaned))

    errors = []
    for path, pkg, top_name, cleaned in file_info:
        rel = path.relative_to(ROOT)
        self_fqn = f'{pkg}.{top_name}'
        for match in IMPORT_RE.finditer(cleaned):
            imported = match.group(1)
            if imported == self_fqn or imported.startswith(self_fqn + '.'):
                continue
            errors.append(f'source import: {rel} -> {imported}')
        body = re.sub(r'^\s*(?:package|import)\b[^\n;]*;', '', cleaned, flags=re.MULTILINE)
        peers = pkg_types.get(pkg, set()) - {top_name}
        if peers:
            found = sorted(peers.intersection(TOKEN_RE.findall(body)))
            for peer in found:
                errors.append(f'source ref: {rel} -> {pkg}.{peer}')
    return len(files), errors


def parse_constant_pool_utf8(data):
    magic, _minor, _major, cp_count = struct.unpack_from('>IHHH', data, 0)
    if magic != 0xCAFEBABE:
        raise ValueError(f'bad class magic: {magic:#x}')
    pos = 10
    utf8_entries = []
    idx = 1
    while idx < cp_count:
        tag = data[pos]
        pos += 1
        if tag == 1:  # CONSTANT_Utf8
            (length,) = struct.unpack_from('>H', data, pos)
            pos += 2
            utf8_entries.append(data[pos:pos + length].decode('utf-8', errors='replace'))
            pos += length
        elif tag in (3, 4, 9, 10, 11, 12, 18):  # Int, Float, Field/Method/InterfaceRef, NameAndType, InvokeDynamic
            pos += 4
        elif tag in (5, 6):  # Long, Double (consume two CP slots)
            pos += 8
            idx += 1
        elif tag in (7, 8, 16):  # Class, String, MethodType
            pos += 2
        elif tag == 15:  # MethodHandle
            pos += 3
        else:
            raise ValueError(f'unknown constant pool tag {tag} at index {idx}')
        idx += 1
    return utf8_entries


def check_bytecode(jar_path):
    errors = []
    count = 0
    with zipfile.ZipFile(jar_path) as zf:
        class_names = sorted(
            name for name in zf.namelist()
            if name.startswith(MIXIN_INTERNAL) and name.endswith('.class')
        )
        for name in class_names:
            count += 1
            cls_internal = name[:-6]
            entries = parse_constant_pool_utf8(zf.read(name))
            refs = set()
            for entry in entries:
                for ref in INTERNAL_REF_RE.findall(entry):
                    if ref == cls_internal or ref.startswith(cls_internal + '$') or cls_internal.startswith(ref + '$'):
                        continue
                    refs.add(ref)
            for ref in sorted(refs):
                errors.append(f'bytecode ref: {cls_internal} -> {ref}')
    return count, errors


def main():
    src_count, src_errors = check_sources()
    jar_path = None
    if len(sys.argv) > 1:
        jar_path = Path(sys.argv[1])
    else:
        candidates = sorted((ROOT / 'build/libs').glob('liteoptimizer-liteloader-1.12.2-*.litemod'))
        if candidates:
            jar_path = candidates[-1]

    bc_count = 0
    bc_errors = []
    if jar_path is not None:
        if not jar_path.is_file():
            print(f'ERROR: litemod not found: {jar_path}', file=sys.stderr)
            return 2
        bc_count, bc_errors = check_bytecode(jar_path)

    all_errors = src_errors + bc_errors
    if all_errors:
        for err in all_errors:
            print(err, file=sys.stderr)
        print(f'FAIL: {len(src_errors)} source and {len(bc_errors)} bytecode cross-mixin references found', file=sys.stderr)
        return 1

    if jar_path is not None:
        print(f'PASS: 0 cross-mixin source refs ({src_count} files) and 0 bytecode refs ({bc_count} classes in {jar_path.name})')
    else:
        print(f'PASS: 0 cross-mixin source refs ({src_count} files); no litemod found for bytecode scan')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
