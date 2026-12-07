package dev.froyln.liteoptimizer.mixin.world.furnace_recipe_cache;

import java.util.Map;

import dev.froyln.liteoptimizer.world.FurnaceRecipeMemo;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.FurnaceRecipes;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Catalog row world/furnace_recipe_cache (audit B4; FastFurnace). */
@Mixin(FurnaceRecipes.class)
public abstract class FurnaceRecipesMixin {
    @Shadow @Final @Mutable
    private Map<ItemStack, ItemStack> smeltingList;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void liteoptimizer$trackRecipeMutations(CallbackInfo ci) {
        // Vanilla has registered its initial recipes but has not exposed the map yet.
        // Both addSmeltingRecipe and getSmeltingList subsequently use this same live wrapper.
        this.smeltingList = new FurnaceRecipeMemo(this.smeltingList);
    }

    @Inject(method = "getSmeltingResult", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$lookupRecipe(ItemStack stack, CallbackInfoReturnable<ItemStack> cir) {
        if (this.smeltingList instanceof FurnaceRecipeMemo) {
            cir.setReturnValue(((FurnaceRecipeMemo) this.smeltingList).lookup(stack));
        }
    }
}
