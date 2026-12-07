#!/usr/bin/env python3
"""Compare two vertex dumps (tools/bench.sh --profile: bench/vtx-off vs bench/vtx-on, copied to
run/bench/<world>-vtx-{off,on}/) section by section: vanilla's BLOCK layout, 28 bytes per vertex
(pos 3f, colour 4ub, uv 2f, light 2s). Reports sections with different vertex counts, then, for
equal counts, which fields differ and where. Ignores in-progress dump files and exits 1 if
any compared section has a length not divisible by 28, reporting the sizes on stderr."""
import os, struct, sys, collections


def sections(directory):
    # Match the staging names used by VertexDump until it publishes the .bin.
    return {name for name in os.listdir(directory)
            if not (name.startswith('.vertex-dump-') and name.endswith('.tmp'))}


a, b = sys.argv[1], sys.argv[2]
fa = sections(a); fb = sections(b)
print("sections only in", a, len(fa - fb), sorted(fa - fb)[:8])
print("sections only in", b, len(fb - fa), sorted(fb - fa)[:8])
V = struct.Struct('<3f4B2f2h')
stride = V.size
invalid = False
counts = collections.Counter(); examples = {}
for f in sorted(fa & fb):
    with open(os.path.join(a, f), 'rb') as left, open(os.path.join(b, f), 'rb') as right:
        da = left.read(); db = right.read()
    if len(da) % stride or len(db) % stride:
        print(f'{f}: invalid {stride}-byte stride (a: {len(da)} bytes, b: {len(db)} bytes)', file=sys.stderr)
        invalid = True
        continue
    if len(da) != len(db):
        counts['count'] += 1; examples.setdefault('count', []).append((f, len(da)//stride, len(db)//stride)); continue
    if da == db:
        counts['same'] += 1; continue
    counts['differ'] += 1
    fields = collections.Counter(); first = None
    n = len(da) // stride
    for i in range(n):
        va = V.unpack_from(da, i*stride); vb = V.unpack_from(db, i*stride)
        if va != vb:
            if va[:3] != vb[:3]: fields['pos'] += 1
            if va[3:7] != vb[3:7]: fields['color'] += 1
            if va[7:9] != vb[7:9]: fields['uv'] += 1
            if va[9:] != vb[9:]: fields['light'] += 1
            if first is None: first = (i, va, vb)
    # same multiset of vertices but different order?
    sa = sorted(da[i*stride:(i+1)*stride] for i in range(n)); sb = sorted(db[i*stride:(i+1)*stride] for i in range(n))
    order = 'order-only' if sa == sb else 'content'
    examples.setdefault('differ', []).append((f, n, dict(fields), order, first))
print(dict(counts))
for k, v in examples.items():
    for e in v[:12]: print(k, e)
if invalid:
    sys.exit(1)
