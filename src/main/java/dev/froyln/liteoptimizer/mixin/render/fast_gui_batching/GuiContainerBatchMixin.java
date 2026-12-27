package dev.froyln.liteoptimizer.mixin.render.fast_gui_batching;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.GuiSlotBatcher;
import dev.froyln.liteoptimizer.render.instanced.GuiItemBatch;

/**
 * Brackets {@code GuiContainer.drawScreen}'s slot loop so stack counts, durability bars, and
 * cooldown overlays render in grouped passes before the foreground layer and dragged stack.
 */
@Mixin(GuiContainer.class)
public abstract class GuiContainerBatchMixin extends GuiScreen {
    @Inject(
        method = "drawScreen(IIF)V",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/gui/inventory/GuiContainer;hoveredSlot:Lnet/minecraft/inventory/Slot;",
            opcode = 181,
            ordinal = 0
        )
    )
    private void liteoptimizer$beginSlotOverlayBatch(int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        GuiSlotBatcher.begin();
        GuiItemBatch.begin(this);
    }

    @Inject(method = "drawScreen(IIF)V", at = @At(value = "FIELD",
        target = "Lnet/minecraft/client/gui/inventory/GuiContainer;hoveredSlot:Lnet/minecraft/inventory/Slot;",
        opcode = 181, ordinal = 1))
    private void liteoptimizer$beforeHover(int x, int y, float ticks, CallbackInfo ci) {
        GuiItemBatch.flush();
    }

    @Inject(
        method = "drawScreen(IIF)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/inventory/GuiContainer;drawGuiContainerForegroundLayer(II)V"
        )
    )
    private void liteoptimizer$flushSlotOverlayBatch(int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        GuiItemBatch.end();
        GuiSlotBatcher.flush(this.fontRenderer);
    }

    @Inject(method = "drawScreen(IIF)V", at = @At("RETURN"))
    private void liteoptimizer$abortSlotOverlayBatch(int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        GuiItemBatch.end();
        GuiSlotBatcher.abort();
    }
}
