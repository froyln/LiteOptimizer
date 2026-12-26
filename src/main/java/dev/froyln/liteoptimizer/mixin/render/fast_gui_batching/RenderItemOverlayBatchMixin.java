package dev.froyln.liteoptimizer.mixin.render.fast_gui_batching;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.GuiSlotBatcher;

/**
 * Defers container slot overlays into {@link GuiSlotBatcher} while a container slot loop is active.
 */
@Mixin(RenderItem.class)
public abstract class RenderItemOverlayBatchMixin {
    @Inject(
        method = "renderItemOverlayIntoGUI(Lnet/minecraft/client/gui/FontRenderer;Lnet/minecraft/item/ItemStack;IILjava/lang/String;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$batchOverlay(
            FontRenderer fr,
            ItemStack stack,
            int xPosition,
            int yPosition,
            String text,
            CallbackInfo ci) {
        if (GuiSlotBatcher.isActive()) {
            GuiSlotBatcher.recordOverlay(stack, xPosition, yPosition, text);
            ci.cancel();
        }
    }
}
