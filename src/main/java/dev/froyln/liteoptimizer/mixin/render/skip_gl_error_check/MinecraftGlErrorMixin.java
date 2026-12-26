package dev.froyln.liteoptimizer.mixin.render.skip_gl_error_check;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips per-frame {@code GL11.glGetError()} checks in {@code Minecraft.checkGLError} that force
 * synchronous GPU-to-CPU pipeline stalls. Set {@code -Dliteoptimizer.gl_error_check=true} when
 * diagnosing OpenGL errors.
 */
@Mixin(Minecraft.class)
public abstract class MinecraftGlErrorMixin {
    private static final boolean LITEOPTIMIZER$FORCE_GL_ERRORS = Boolean.getBoolean("liteoptimizer.gl_error_check");

    @Inject(method = "checkGLError(Ljava/lang/String;)V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipGlErrorCheck(String message, CallbackInfo ci) {
        if (!LITEOPTIMIZER$FORCE_GL_ERRORS) {
            ci.cancel();
        }
    }
}
