#!/usr/bin/env python3
"""Check Sodium page registrations in source, not live Minecraft GUI behavior."""
from pathlib import Path


def main():
    root = Path(__file__).resolve().parents[1]
    pages = (root / "src/main/java/me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java").read_text(encoding="utf-8")
    if any(token in pages for token in (
        "animate_only_visible_textures", "animateOnlyVisibleTextures", "Animate Only Visible Textures"
    )):
        raise SystemExit("FAIL: Sodium page source still references the unsupported visible-texture toggle")

    _, start, following = pages.partition("public static OptionPage advanced() {")
    advanced, end, _ = following.partition("public static OptionPage performance() {")
    if not (start and end):
        raise SystemExit("FAIL: could not locate the Advanced page builder")

    neighbors = [advanced.find(f'.setName(new TextComponentTranslation("sodium.options.{key}.name"))')
                 for key in ("use_particle_culling", "allow_direct_memory_access")]
    if not 0 <= neighbors[0] < neighbors[1]:
        raise SystemExit("FAIL: Advanced page lost or reordered the neighboring options")

    print("PASS: unsupported toggle absent from Sodium page source; neighboring Advanced options retained in order")


if __name__ == "__main__":
    main()
