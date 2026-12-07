#!/usr/bin/env python3
"""Check the furnace parity redirect in a built LiteOptimizer .litemod."""
import argparse
import json
import sys
from zipfile import ZipFile

MIXIN = 'dev/froyln/liteoptimizer/mixin/dev/parity/SlotFurnaceOutputMathMixin'
METHOD = 'onCrafting(Lnet/minecraft/item/ItemStack;)V'
NOTCH_TARGET = 'Lage;c(Laip;)V'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('artifact', help='path to the built .litemod')
    args = parser.parse_args()
    with ZipFile(args.artifact) as artifact:
        refmap = json.loads(artifact.read('mixins.liteoptimizer.refmap.json'))
    mappings = refmap['mappings'].get(MIXIN, {})
    if mappings.get(METHOD) != NOTCH_TARGET:
        sys.exit(f'Expected {METHOD} -> {NOTCH_TARGET}; found {mappings}')
    print('Furnace parity refmap check passed')


if __name__ == '__main__':
    main()
