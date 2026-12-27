package dev.froyln.liteoptimizer.mixin.render.extended_azdo_instancing;

import dev.froyln.liteoptimizer.render.instanced.DynamicTileModel;
import net.minecraft.client.model.ModelBook;
import net.minecraft.client.renderer.tileentity.TileEntityEnchantmentTableRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(TileEntityEnchantmentTableRenderer.class)
public abstract class TileEntityEnchantmentTableRendererMixin implements DynamicTileModel {
    @Shadow @Final private ModelBook modelBook;

    @Override
    public boolean liteoptimizer$usesVanillaParts() {
        return ((Object) this).getClass() == TileEntityEnchantmentTableRenderer.class
                && this.modelBook != null && this.modelBook.getClass() == ModelBook.class;
    }
}
