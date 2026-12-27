package dev.froyln.liteoptimizer.mixin.world.fast_recipe_lookup;

import dev.froyln.liteoptimizer.world.recipes.FastRecipeIndex;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replaces linear {@link CraftingManager#REGISTRY} scans with {@link FastRecipeIndex} while
 * preserving exact registration order and dynamic recipe fallbacks.
 */
@Mixin(CraftingManager.class)
public abstract class CraftingManagerFastMixin {
    @Inject(
        method = "register(Lnet/minecraft/util/ResourceLocation;Lnet/minecraft/item/crafting/IRecipe;)V",
        at = @At("RETURN")
    )
    private static void liteoptimizer$invalidateRecipeIndex(ResourceLocation name, IRecipe recipe, CallbackInfo ci) {
        FastRecipeIndex.markDirty();
    }

    @Inject(method = "findMatchingRecipe", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$fastFindMatchingRecipe(
        InventoryCrafting craftMatrix,
        World worldIn,
        CallbackInfoReturnable<IRecipe> cir
    ) {
        cir.setReturnValue(FastRecipeIndex.findMatchingRecipe(craftMatrix, worldIn));
    }

    @Inject(method = "findMatchingResult", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$fastFindMatchingResult(
        InventoryCrafting craftMatrix,
        World worldIn,
        CallbackInfoReturnable<ItemStack> cir
    ) {
        cir.setReturnValue(FastRecipeIndex.findMatchingResult(craftMatrix, worldIn));
    }

    @Inject(method = "getRemainingItems", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$fastGetRemainingItems(
        InventoryCrafting craftMatrix,
        World worldIn,
        CallbackInfoReturnable<NonNullList<ItemStack>> cir
    ) {
        cir.setReturnValue(FastRecipeIndex.getRemainingItems(craftMatrix, worldIn));
    }
}
