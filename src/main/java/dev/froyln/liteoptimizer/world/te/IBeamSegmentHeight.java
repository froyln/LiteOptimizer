package dev.froyln.liteoptimizer.world.te;

/**
 * Duck interface on {@code TileEntityBeacon$BeamSegment} to advance height directly when skipping
 * empty chunk sections.
 */
public interface IBeamSegmentHeight {
    void liteoptimizer$addHeight(int delta);
}
