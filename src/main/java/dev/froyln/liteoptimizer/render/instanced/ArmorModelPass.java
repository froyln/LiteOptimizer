package dev.froyln.liteoptimizer.render.instanced;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.entity.Entity;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

/** Keep dyed overlays and the two independently transformed enchantment draws in vanilla order. */
public final class ArmorModelPass {
    private ArmorModelPass() {}

    public static void render(ModelBase model, Entity entity, float limb, float amount, float age,
            float yaw, float pitch, float scale, boolean glint) {
        boolean standard = model.getClass() == ModelBiped.class && GlStateShadowTracker.isTracking()
                && !EntityShadowBatcher.isKorisShaderOrShadowActive();
        if (standard && glint) {
            standard = GlStateShadowTracker.canInstanceGlint()
                    && GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) == 0
                    && GL11.glGetInteger(GL11.GL_DEPTH_FUNC) == GL11.GL_EQUAL
                    && GL11.glGetInteger(GL11.GL_BLEND_SRC) == GL11.GL_SRC_COLOR
                    && GL11.glGetInteger(GL11.GL_BLEND_DST) == GL11.GL_ONE;
        }
        if (!standard) InstancedEntityRenderer.flushIfPending();
        boolean previous = InstancedEntityRenderer.bypass(!standard);
        try {
            if (standard && glint) InstancedEntityRenderer.beginGlint();
            model.render(entity, limb, amount, age, yaw, pitch, scale);
        } finally {
            try {
                if (standard && glint) InstancedEntityRenderer.endGlint();
            } finally {
                InstancedEntityRenderer.bypass(previous);
            }
        }
    }
}
