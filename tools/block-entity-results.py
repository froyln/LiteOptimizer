#!/usr/bin/env python3
"""Validate paired BenchRecorder runs and print a compact result table."""

import argparse
import csv
import json
from pathlib import Path
from statistics import mean, median

SECTION = "root.gameRenderer.level.entities.blockentities"


def read_run(directory, label, enabled):
    def artifact(suffix):
        return directory / (label + suffix)

    config = json.loads(artifact(".json").read_text(encoding="utf-8"))
    config.pop("_help", None)
    if config.pop("block_entity_rendering") is not enabled or not (
        config["render"] and config["sodium"]
    ):
        raise ValueError(f"{label} has the wrong renderer settings")

    with artifact(".csv").open(newline="") as stream:
        frames = sorted(int(row["frame_ns"]) / 1e6 for row in csv.DictReader(stream))
    if not frames or frames[0] <= 0 or sum(frames) < 20000 - frames[-1]:
        raise ValueError(f"{label} has incomplete frame data")

    profile = artifact(".profile.txt").read_text(encoding="utf-8").splitlines()
    if not profile[0].startswith(f"# {label}: {len(frames)} frames,"):
        raise ValueError(f"{label} has a mismatched profile")
    rendering = next(
        float(row.split()[0]) for row in profile if row.endswith("  " + SECTION)
    )
    sections = artifact(".chunks.txt").read_bytes()
    if not sections:
        raise ValueError(f"{label} has no rendered terrain")
    metrics = (
        1000 / mean(frames),
        mean(frames),
        mean(frames[int(len(frames) * 0.99) :]),
        rendering,
    )
    return (config, sections), metrics, len(frames)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("scene", choices=("mixed", "storage"))
    comparison = parser.add_mutually_exclusive_group()
    comparison.add_argument(
        "--reference",
        action="store_true",
        help="Compare LiteBlockEntities (lbe) with native chunk meshing (final)",
    )
    comparison.add_argument(
        "--directional",
        action="store_true",
        help="Compare native meshes before (base) and after (new) directional culling",
    )
    comparison.add_argument(
        "--merged",
        action="store_true",
        help="Compare directional, merged and LiteBlockEntities storage runs",
    )
    args = parser.parse_args()
    modes = ("lbe", "final") if args.reference else ("off", "on")
    if args.directional:
        modes = ("base", "new")
    if args.merged:
        modes = ("base", "new", "lbe")
    baseline = None
    trials = []
    print("| Run | Frames | FPS | Mean ms | Slowest 1% mean ms | Block entity ms |")
    print("| --- | ---: | ---: | ---: | ---: | ---: |")
    for pair in range(1, 4):
        results = {}
        for mode in modes:
            label = f"{args.scene}-{mode}{pair}"
            controls, metrics, count = read_run(args.directory, label, mode not in ("off", "lbe"))
            if baseline is None:
                baseline = controls
            if controls != baseline:
                raise ValueError(
                    f"{label} differs in configuration or terrain draw order"
                )
            results[mode] = metrics
            print(
                f"| {label} | {count} | "
                + " | ".join(f"{v:.3f}" for v in metrics)
                + " |"
            )
        trials.append(results)
    comparisons = [("base", "new"), ("lbe", "new")] if args.merged else [modes]
    for before, after in comparisons:
        changes = [
            [100 * (on / off - 1) for off, on in zip(run[before], run[after])]
            for run in trials
        ]
        title = f"Median paired change vs {before}" if args.merged else "Median paired change"
        print(
            f"| {title} | | "
            + " | ".join(f"{median(column):+.2f}%" for column in zip(*changes))
            + " |"
        )


if __name__ == "__main__":
    main()
