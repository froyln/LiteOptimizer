package dev.froyln.liteoptimizer.mixin.memory.compact_baked_models;

import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.util.EnumFacing;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.memory.CompactModelHelper;

/** Compacts {@link SimpleBakedModel} quad lists and shares a canonical empty face map. */
@Mixin(SimpleBakedModel.class)
public abstract class SimpleBakedModelMixin {
    @Shadow @Mutable @Final
    protected List<BakedQuad> generalQuads;

    @Shadow @Mutable @Final
    protected Map<EnumFacing, List<BakedQuad>> faceQuads;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void liteoptimizer$compactQuads(CallbackInfo ci) {
        if (((Object) this).getClass() != SimpleBakedModel.class) {
            return;
        }
        this.generalQuads = CompactModelHelper.compactList(this.generalQuads);
        this.faceQuads = CompactModelHelper.compactFaceQuads(this.faceQuads);
    }
}
