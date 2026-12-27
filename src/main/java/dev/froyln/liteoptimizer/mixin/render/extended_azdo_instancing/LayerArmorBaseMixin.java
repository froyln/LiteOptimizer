package dev.froyln.liteoptimizer.mixin.render.extended_azdo_instancing;

import dev.froyln.liteoptimizer.render.instanced.ArmorModelPass;
import dev.froyln.liteoptimizer.render.instanced.InstancedEntityRenderer;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.entity.layers.LayerArmorBase;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LayerArmorBase.class)
public abstract class LayerArmorBaseMixin {
    @Redirect(method = "renderArmorLayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/model/ModelBase;render(Lnet/minecraft/entity/Entity;FFFFFF)V"))
    private void liteoptimizer$armor(ModelBase model, Entity entity, float limb, float amount, float age,
            float yaw, float pitch, float scale) {
        ArmorModelPass.render(model, entity, limb, amount, age, yaw, pitch, scale, false);
    }

    @Inject(method = "renderEnchantedGlint", at = @At("HEAD"))
    private static void liteoptimizer$flushArmorDepth(CallbackInfo ci) {
        InstancedEntityRenderer.flushIfPending();
    }

    @Redirect(method = "renderEnchantedGlint", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/model/ModelBase;render(Lnet/minecraft/entity/Entity;FFFFFF)V"))
    private static void liteoptimizer$glint(ModelBase model, Entity entity, float limb, float amount, float age,
            float yaw, float pitch, float scale) {
        ArmorModelPass.render(model, entity, limb, amount, age, yaw, pitch, scale, true);
    }
}
