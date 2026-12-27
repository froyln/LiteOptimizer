#!/usr/bin/env python3
"""Check Sodium page registrations in source, not live Minecraft GUI behavior."""
from pathlib import Path


def main():
    root = Path(__file__).resolve().parents[1]
    pages = (root / "src/main/java/me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java").read_text(encoding="utf-8")
    sprite_util = (root / "src/main/java/me/jellysquid/mods/sodium/client/render/texture/SpriteUtil.java").read_text(encoding="utf-8")
    if "AnimatedTextureTracker.markActive(sprite)" not in sprite_util:
        raise SystemExit("FAIL: SpriteUtil.java is not wired to AnimatedTextureTracker")

    _, start, following = pages.partition("public static OptionPage advanced() {")
    advanced, end, _ = following.partition("public static OptionPage performance() {")
    if not (start and end):
        raise SystemExit("FAIL: could not locate the Advanced page builder")

    neighbors = [advanced.find(f'.setName(new TextComponentTranslation("sodium.options.{key}.name"))')
                 for key in ("use_particle_culling", "animate_only_visible_textures", "allow_direct_memory_access")]
    if not (0 <= neighbors[0] < neighbors[1] < neighbors[2]):
        raise SystemExit("FAIL: Advanced page missing or misordered animate_only_visible_textures toggle")
    if "opts.advanced.animateOnlyVisibleTextures" not in advanced:
        raise SystemExit("FAIL: animate_only_visible_textures binding missing in Advanced page")

    print("PASS: animate_only_visible_textures wired in Advanced page and SpriteUtil delegates to AnimatedTextureTracker")


if __name__ == "__main__":
    main()
