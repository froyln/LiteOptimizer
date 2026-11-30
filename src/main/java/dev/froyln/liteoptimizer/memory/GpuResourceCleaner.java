package dev.froyln.liteoptimizer.memory;

import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureUtil;

import dev.froyln.liteoptimizer.config.Config;

/** Render-thread OpenGL deleter for {@link GpuResourceTracker}. */
public final class GpuResourceCleaner {
    private static final GpuResourceTracker.Releaser GL_RELEASER = new GpuResourceTracker.Releaser() {
        @Override
        public void release(int kind, int id) {
            switch (kind) {
                case GpuResourceTracker.KIND_TEXTURE:
                    TextureUtil.deleteTexture(id);
                    break;
                case GpuResourceTracker.KIND_VBO:
                    OpenGlHelper.glDeleteBuffers(id);
                    break;
                case GpuResourceTracker.KIND_FBO:
                    if (OpenGlHelper.isFramebufferEnabled()) {
                        OpenGlHelper.glDeleteFramebuffers(id);
                    }
                    break;
                case GpuResourceTracker.KIND_RBO:
                    if (OpenGlHelper.isFramebufferEnabled()) {
                        OpenGlHelper.glDeleteRenderbuffers(id);
                    }
                    break;
                default:
                    break;
            }
        }
    };

    private static long totalReaped;

    private GpuResourceCleaner() {
    }

    /** Called once per frame on the GL render thread; O(1) no-op when nothing was leaked. */
    public static void drainOnRenderThread() {
        int freed = GpuResourceTracker.drain(GL_RELEASER);
        if (freed > 0) {
            totalReaped += freed;
            Config.LOG.debug("[LiteOptimizer] memory/gpu_resource_cleanup: reaped {} orphaned GL handle(s) (total={})",
                freed, totalReaped);
        }
    }
}
