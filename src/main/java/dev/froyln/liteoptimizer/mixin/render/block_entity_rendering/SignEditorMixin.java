package dev.froyln.liteoptimizer.mixin.render.block_entity_rendering;

import dev.froyln.liteoptimizer.render.BlockEntityMesh;
import dev.froyln.liteoptimizer.render.SignMesh;
import net.minecraft.client.gui.inventory.GuiEditSign;
import net.minecraft.tileentity.TileEntitySign;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiEditSign.class)
public abstract class SignEditorMixin {
    @Shadow @Final private TileEntitySign tileSign;

    @Inject(method = "initGui", at = @At("RETURN"))
    private void liteoptimizer$enterEdit(CallbackInfo ci) {
        SignMesh.beginEditing(tileSign);
        BlockEntityMesh.invalidate(tileSign);
    }

    @Inject(method = "onGuiClosed", at = @At("RETURN"))
    private void liteoptimizer$refreshText(CallbackInfo ci) {
        SignMesh.endEditing(tileSign);
        BlockEntityMesh.invalidate(tileSign);
    }
}
