package dev.froyln.liteoptimizer.mixin.render.extended_azdo_instancing;

import dev.froyln.liteoptimizer.render.instanced.DynamicTileModel;
import net.minecraft.client.model.ModelShulker;
import net.minecraft.client.renderer.tileentity.TileEntityShulkerBoxRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(TileEntityShulkerBoxRenderer.class)
public abstract class TileEntityShulkerBoxRendererMixin implements DynamicTileModel {
    @Shadow @Final private ModelShulker model;

    @Override
    public boolean liteoptimizer$usesVanillaParts() {
        return ((Object) this).getClass() == TileEntityShulkerBoxRenderer.class
                && this.model != null && this.model.getClass() == ModelShulker.class;
    }
}
