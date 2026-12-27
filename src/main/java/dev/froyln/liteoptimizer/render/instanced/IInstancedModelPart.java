package dev.froyln.liteoptimizer.render.instanced;

import java.util.List;

import net.minecraft.client.model.ModelRenderer;

/**
 * Duck interface on {@code ModelRenderer} exposing compiled mega-VBO mesh ID and transform fields
 * so {@code InstancedEntityRenderer} can traverse whole entity skeletons in CPU JOML math.
 */
public interface IInstancedModelPart {
    int liteoptimizer$getMegaMeshId();

    boolean liteoptimizer$isHidden();

    boolean liteoptimizer$isShowModel();

    boolean liteoptimizer$isCompiled();

    void liteoptimizer$ensureCompiled(float scale);

    float liteoptimizer$getOffsetX();

    float liteoptimizer$getOffsetY();

    float liteoptimizer$getOffsetZ();

    float liteoptimizer$getRotPointX();

    float liteoptimizer$getRotPointY();

    float liteoptimizer$getRotPointZ();

    float liteoptimizer$getRotAngleX();

    float liteoptimizer$getRotAngleY();

    float liteoptimizer$getRotAngleZ();

    List<ModelRenderer> liteoptimizer$getChildModels();
}
