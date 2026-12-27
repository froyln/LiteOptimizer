package dev.froyln.liteoptimizer.mixin.world.fast_villages_worldgen;

import java.util.List;

import dev.froyln.liteoptimizer.world.villages.FastVillageSearch;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.block.BlockDoor;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.Village;
import net.minecraft.village.VillageCollection;
import net.minecraft.village.VillageDoorInfo;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replaces linear villager-position membership checks with a {@link LongOpenHashSet}, accelerates
 * {@code getNearestVillage}, and scans doors directly from pre-fetched {@link ExtendedBlockStorage}
 * sections without allocating 8,192 temporary {@link BlockPos} objects.
 */
@Mixin(VillageCollection.class)
public abstract class VillageCollectionFastMixin {
    @Shadow
    private World world;

    @Shadow
    @Final
    private List<BlockPos> villagerPositionsList;

    @Shadow
    @Final
    private List<Village> villageList;

    @Shadow
    private int tickCounter;

    @Shadow
    private VillageDoorInfo checkDoorExistence(BlockPos doorBlock) {
        throw new AssertionError();
    }

    @Shadow
    private void addToNewDoorsList(BlockPos pos) {
        throw new AssertionError();
    }

    @Unique
    private final LongOpenHashSet liteoptimizer$villagerPosSet = new LongOpenHashSet();

    @Unique
    private final ExtendedBlockStorage[] liteoptimizer$sectionScratch = new ExtendedBlockStorage[FastVillageSearch.MAX_SECTIONS];

    @Inject(method = "positionInList", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastPositionInList(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (this.villagerPositionsList.isEmpty()) {
            if (!this.liteoptimizer$villagerPosSet.isEmpty()) {
                this.liteoptimizer$villagerPosSet.clear();
            }
            cir.setReturnValue(Boolean.FALSE);
            return;
        }
        if (this.liteoptimizer$villagerPosSet.size() != this.villagerPositionsList.size()) {
            this.liteoptimizer$villagerPosSet.clear();
            for (int i = 0, n = this.villagerPositionsList.size(); i < n; i++) {
                this.liteoptimizer$villagerPosSet.add(this.villagerPositionsList.get(i).toLong());
            }
        }
        cir.setReturnValue(Boolean.valueOf(this.liteoptimizer$villagerPosSet.contains(pos.toLong())));
    }

    @Inject(
        method = "addToVillagerPositionList",
        at = @At(value = "INVOKE", target = "Ljava/util/List;add(Ljava/lang/Object;)Z")
    )
    private void liteoptimizer$trackAddedVillagerPos(BlockPos pos, CallbackInfo ci) {
        this.liteoptimizer$villagerPosSet.add(pos.toLong());
    }

    @Inject(method = "dropOldestVillagerPosition", at = @At("HEAD"))
    private void liteoptimizer$untrackDroppedVillagerPos(CallbackInfo ci) {
        if (!this.villagerPositionsList.isEmpty()) {
            this.liteoptimizer$villagerPosSet.remove(this.villagerPositionsList.get(0).toLong());
        }
    }

    @Inject(method = "getNearestVillage", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastGetNearestVillage(BlockPos doorBlock, int radius, CallbackInfoReturnable<Village> cir) {
        cir.setReturnValue(FastVillageSearch.findNearestVillage(this.villageList, doorBlock, radius));
    }

    @Inject(method = "addDoorsAround", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastAddDoorsAround(BlockPos central, CallbackInfo ci) {
        int cx0 = central.getX();
        int cy0 = central.getY();
        int cz0 = central.getZ();
        int minX = cx0 - 16;
        int maxX = cx0 + 15;
        int minY = cy0 - 4;
        int maxY = cy0 + 3;
        int minZ = cz0 - 16;
        int maxZ = cz0 + 15;
        if (!FastVillageSearch.collectSections(this.world, minX, minY, minZ, maxX, maxY, maxZ, this.liteoptimizer$sectionScratch)) {
            ci.cancel();
            return;
        }
        int minCx = minX >> 4;
        int minSy = minY >> 4;
        int minCz = minZ >> 4;
        ExtendedBlockStorage[] sections = this.liteoptimizer$sectionScratch;
        for (int dx = -16; dx < 16; dx++) {
            int x = cx0 + dx;
            int cxBase = ((x >> 4) - minCx) * 6;
            int lx = x & 15;
            for (int dy = -4; dy < 4; dy++) {
                int y = cy0 + dy;
                int syOff = (y >> 4) - minSy;
                int ly = y & 15;
                for (int dz = -16; dz < 16; dz++) {
                    int z = cz0 + dz;
                    ExtendedBlockStorage storage = sections[cxBase + ((z >> 4) - minCz) * 2 + syOff];
                    if (storage == null) {
                        continue;
                    }
                    IBlockState state = storage.get(lx, ly, z & 15);
                    if (state.getBlock() instanceof BlockDoor && state.getMaterial() == Material.WOOD) {
                        BlockPos pos = new BlockPos(x, y, z);
                        VillageDoorInfo info = this.checkDoorExistence(pos);
                        if (info == null) {
                            this.addToNewDoorsList(pos);
                        } else {
                            info.setLastActivityTimestamp(this.tickCounter);
                        }
                    }
                }
            }
        }
        ci.cancel();
    }
}
