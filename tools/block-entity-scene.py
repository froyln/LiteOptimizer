#!/usr/bin/env python3
"""Generate a disposable 1.12.2 world for in-game block entity comparisons (requires nbtlib)."""

import argparse
import json
import struct
import zlib
from io import BytesIO
from pathlib import Path

from nbtlib import (
    Byte,
    ByteArray,
    Compound,
    Double,
    File,
    Float,
    Int,
    IntArray,
    List,
    Long,
    String,
)

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("view", choices=("front", "side", "mixed", "storage"))
parser.add_argument(
    "output",
    type=Path,
    help="New world directory under an isolated game directory's saves/",
)
args = parser.parse_args()
root = args.output
root.mkdir(parents=True, exist_ok=False)
(root / "region").mkdir()
data = Compound(
    {
        "version": Int(19133),
        "DataVersion": Int(1343),
        "LevelName": String(root.name),
        "RandomSeed": Long(123),
        "generatorName": String("flat"),
        "generatorVersion": Int(0),
        "generatorOptions": String("3;minecraft:bedrock;1;"),
        "GameType": Int(1),
        "allowCommands": Byte(1),
        "SpawnX": Int(8),
        "SpawnY": Int(64),
        "SpawnZ": Int(2),
        "Time": Long(0),
        "DayTime": Long(6000),
        "initialized": Byte(1),
        "Difficulty": Byte(0),
        "GameRules": Compound(
            {
                k: String("false")
                for k in ["doDaylightCycle", "doWeatherCycle", "doMobSpawning"]
            }
        ),
    }
)
data["Player"] = Compound(
    {
        "Pos": List[Double]([8.0, 64.0, 2.0]),
        "Motion": List[Double]([0.0, 0.0, 0.0]),
        "Rotation": List[Float]([0.0, 5.0]),
        "Dimension": Int(0),
        "Health": Float(20),
        "playerGameType": Int(1),
        "OnGround": Byte(1),
        "abilities": Compound(
            {
                "mayfly": Byte(1),
                "invulnerable": Byte(1),
                "instabuild": Byte(1),
                "walkSpeed": Float(0.1),
                "flySpeed": Float(0.05),
            }
        ),
    }
)

chunks = {}


def block(x, y, z, b, m=0, te=None, **attrs):
    sections, tiles = chunks.setdefault((x // 16, z // 16), ({}, List[Compound]()))
    ids, met = sections.setdefault(y // 16, (bytearray(4096), bytearray(2048)))
    i = (y % 16) * 256 + (z % 16) * 16 + x % 16
    ids[i] = b
    met[i // 2] |= m << (4 * (i % 2))
    if te:
        tiles.append(
            Compound(
                dict(
                    id=String("minecraft:" + te), x=Int(x), y=Int(y), z=Int(z), **attrs
                )
            )
        )


def stress(storage):
    # Twenty steps each hold two rows, with the camera facing the rising slope.
    data["Player"]["Rotation"] = List[Float]([0.0, -9.0])
    for x in range(16):
        for z in range(16):
            block(x, 63, z, 1)
    for x in range(-16, 32):
        for z in range(16, 56):
            # Each pair of rows is level for the bed head and foot.
            y = 64 + (z - 16) // 2
            block(x, y - 1, z, 1)
            kind = x % 8
            if storage or kind < 3:
                # Alternate trapped and normal chests so neighbors never form illegal triples.
                if x % 4 == 2:
                    block(x, y, z, 219, 1, "shulker_box")
                else:
                    block(x, y, z, 54 if (x + z) % 2 else 146, 2, "chest")
            elif kind == 3:
                block(x, y, z, 26, 2 if z % 2 else 10, "bed", color=Int(14))
            elif kind == 4:
                block(x, y, z, 176, 8, "banner", Base=Int(1))
            elif kind == 5:
                block(x, y, z, 144, 1, "skull", SkullType=Byte(4), Rot=Byte(0))
            else:
                block(
                    x,
                    y,
                    z,
                    63,
                    8,
                    "sign",
                    Text1=String('"Items"' if kind == 6 else '""'),
                )


if args.view in ("mixed", "storage"):
    stress(args.view == "storage")
else:
    for x in range(16):
        for z in range(16):
            block(x, 63, z, 1)
    for x, b, t in [
        (1, 54, "chest"),
        (2, 54, "chest"),
        (3, 146, "chest"),
        (4, 219, "shulker_box") if args.view == "side" else (4, 130, "ender_chest"),
        (5, 219, "shulker_box"),
        (6, 225, "shulker_box"),
    ]:
        block(x, 64, 10, b, 2 if x != 5 else 1, t)
    for x in [7, 8]:
        for z in [10, 11]:
            block(
                x,
                64,
                z,
                26,
                2 + (8 if z == 10 else 0),
                "bed",
                color=Int(14 if x == 7 else 5),
            )
    for x in [9, 10]:
        block(
            x,
            64,
            10,
            63,
            8,
            "sign",
            **{
                "Text" + str(i): String(
                    json.dumps({"text": "Hello" if i == 1 and x == 10 else ""})
                )
                for i in range(1, 5)
            },
        )
    for x in [11, 12]:
        block(
            x,
            64,
            10,
            176,
            8,
            "banner",
            Base=Int(1),
            Patterns=List[Compound](
                [Compound({"Pattern": String("cr"), "Color": Int(15)})]
            ),
        )
    for x, t in enumerate([0, 1, 2, 4], 6):
        block(x, 64, 8, 144, 1, "skull", SkullType=Byte(t), Rot=Byte(0))
    for x in [3, 4, 5, 6, 7, 8, 9, 10, 11, 12]:
        block(x, 66, 12, 1)
        if x < 7:
            block(x, 66, 11, 144, 2, "skull", SkullType=Byte([0, 1, 2, 4][x - 3]))
        elif x < 10:
            block(x, 66, 11, 68, 2, "sign")
        else:
            block(x, 66, 11, 177, 2, "banner", Base=Int(4))
    if args.view == "side":
        data["Player"]["Pos"] = List[Double]([13.5, 64.0, 5.0])
        data["Player"]["Rotation"] = List[Float]([45.0, 4.0])

        # A second row exercises rotation, wall mounts and lateral bed legs.
        for x in [5, 6]:
            block(x, 64, 6, 26, 3 + (8 if x == 6 else 0), "bed", color=Int(1))
        for x, t in [(8, 1), (9, 2), (10, 0)]:
            block(x, 64, 7, 144, 1, "skull", SkullType=Byte(t), Rot=Byte(x + 3))
        block(
            11,
            64,
            7,
            63,
            10,
            "sign",
            Text1=String('"Storage"'),
            Text2=String('"Test 123"'),
        )
        block(9, 64, 6, 176, 11, "banner", Base=Int(9))
# Encode the 1.12 Anvil location table and zlib-compressed chunk sectors.
File({"Data": data}, gzipped=True).save(root / "level.dat")
regions = {}
for (x, z), (sections, tiles) in chunks.items():
    level = Compound(
        {
            "xPos": Int(x),
            "zPos": Int(z),
            "TerrainPopulated": Byte(1),
            "LightPopulated": Byte(1),
            "HeightMap": IntArray([64] * 256),
            "Biomes": ByteArray([1] * 256),
            "TileEntities": tiles,
            "Entities": List[Compound](),
            "Sections": List[Compound](),
        }
    )
    for y, (ids, met) in sections.items():
        level["Sections"].append(
            Compound(
                {
                    "Y": Byte(y),
                    "Blocks": ByteArray([v if v < 128 else v - 256 for v in ids]),
                    "Data": ByteArray([v if v < 128 else v - 256 for v in met]),
                    "BlockLight": ByteArray([0] * 2048),
                    "SkyLight": ByteArray([-1] * 2048),
                }
            )
        )
    buf = BytesIO()
    File({"Level": level, "DataVersion": Int(1343)}).write(buf)
    b = zlib.compress(buf.getvalue())
    b = struct.pack(">IB", len(b) + 1, 2) + b
    region = regions.setdefault((x // 32, z // 32), bytearray(8192))
    i = (x % 32 + 32 * (z % 32)) * 4
    n = (len(b) + 4095) // 4096
    region[i : i + 4] = struct.pack(">I", len(region) // 4096 * 256 + n)
    region.extend(b.ljust(n * 4096, b"\0"))
for (x, z), b in regions.items():
    (root / "region" / f"r.{x}.{z}.mca").write_bytes(b)
