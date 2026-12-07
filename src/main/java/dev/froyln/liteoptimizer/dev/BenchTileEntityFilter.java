package dev.froyln.liteoptimizer.dev;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;

/** Parses and matches the benchmark's block entity renderer exclusions. */
public final class BenchTileEntityFilter {
    private final Set<ResourceLocation> ids = new HashSet<>();

    public BenchTileEntityFilter(String spec) {
        if (spec == null) {
            return;
        }
        for (String entry : spec.split("[;,]")) {
            String id = entry.trim();
            switch (id) {
                case "":
                    continue;
                case "TileEntityChest":
                    id = "minecraft:chest";
                    break;
                case "TileEntitySign":
                    id = "minecraft:sign";
                    break;
                default:
                    break;
            }
            ids.add(new ResourceLocation(id));
        }
    }

    public boolean shouldSkip(TileEntity tileEntity) {
        return !ids.isEmpty() && ids.contains(TileEntity.getKey(tileEntity.getClass()));
    }
}
