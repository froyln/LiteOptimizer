package me.jellysquid.mods.sodium.client.world.biome;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.color.IBlockColor;

public interface BlockColorsExtended {
    IBlockColor UNTINTED = (state, view, pos, tint) -> -1;
    IBlockColor getColorProvider(IBlockState state);
    boolean hasColorProvider(IBlockState state);
}
