package dev.froyln.liteoptimizer.mixin.dev.bench;

import dev.froyln.liteoptimizer.dev.BenchTileEntityFilter;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code "-Dliteoptimizer.bench.skiptesr=minecraft:chest;minecraft:sign"} skips rendering
 * the listed block entity registry IDs. Use semicolons in PrismLauncher (which splits JVM
 * arguments on commas); commas and the old aliases {@code TileEntityChest} and
 * {@code TileEntitySign} still work. Experiment tool for the {@code entities.blockentities}
 * profiler section, since JFR cannot sample GL.
 */
@Mixin(TileEntityRendererDispatcher.class)
public abstract class TileEntityRendererSkipMixin {
    private static final BenchTileEntityFilter SKIP =
            new BenchTileEntityFilter(System.getProperty("liteoptimizer.bench.skiptesr"));

    @Inject(method = "render(Lnet/minecraft/tileentity/TileEntity;FI)V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skip(TileEntity te, float partialTicks, int destroyStage, CallbackInfo ci) {
        if (SKIP.shouldSkip(te)) {
            ci.cancel();
        }
    }
}
