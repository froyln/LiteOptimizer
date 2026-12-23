package dev.froyln.liteoptimizer.mixin.render.block_entity_rendering;

import dev.froyln.liteoptimizer.render.BlockEntityMesh;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Reloads baked sign chunks when the active client {@link FontRenderer} changes Unicode or BiDi mode. */
@Mixin(FontRenderer.class)
public abstract class SignFontMixin {
    @Shadow private boolean unicodeFlag;
    @Shadow private boolean bidiFlag;

    @Unique private boolean liteoptimizer$prevUnicode;
    @Unique private boolean liteoptimizer$prevBidi;

    @Inject(method = "setUnicodeFlag", at = @At("HEAD"))
    private void liteoptimizer$beforeUnicode(boolean unicodeFlagIn, CallbackInfo ci) {
        this.liteoptimizer$prevUnicode = this.unicodeFlag;
    }

    @Inject(method = "setUnicodeFlag", at = @At("RETURN"))
    private void liteoptimizer$afterUnicode(boolean unicodeFlagIn, CallbackInfo ci) {
        if (this.liteoptimizer$prevUnicode != this.unicodeFlag) {
            this.liteoptimizer$reloadSigns();
        }
    }

    @Inject(method = "setBidiFlag", at = @At("HEAD"))
    private void liteoptimizer$beforeBidi(boolean bidiFlagIn, CallbackInfo ci) {
        this.liteoptimizer$prevBidi = this.bidiFlag;
    }

    @Inject(method = "setBidiFlag", at = @At("RETURN"))
    private void liteoptimizer$afterBidi(boolean bidiFlagIn, CallbackInfo ci) {
        if (this.liteoptimizer$prevBidi != this.bidiFlag) {
            this.liteoptimizer$reloadSigns();
        }
    }

    @Unique
    private void liteoptimizer$reloadSigns() {
        if (!BlockEntityMesh.ENABLED) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null && (Object) this == mc.fontRenderer && mc.world != null && mc.renderGlobal != null) {
            mc.renderGlobal.loadRenderers();
        }
    }
}
