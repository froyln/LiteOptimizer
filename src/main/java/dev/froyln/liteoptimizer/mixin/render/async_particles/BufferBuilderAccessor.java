package dev.froyln.liteoptimizer.mixin.render.async_particles;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.nio.ByteBuffer;

@Mixin(BufferBuilder.class)
public interface BufferBuilderAccessor {
    @Accessor("byteBuffer")
    ByteBuffer liteopt$getByteBuffer();

    @Accessor("vertexCount")
    int liteopt$getVertexCount();

    @Accessor("vertexCount")
    void liteopt$setVertexCount(int count);

    @Accessor("vertexFormat")
    VertexFormat liteopt$getVertexFormat();

    @Accessor("noColor")
    boolean liteopt$isNoColor();

    @Accessor("xOffset")
    double liteopt$getXOffset();

    @Accessor("yOffset")
    double liteopt$getYOffset();

    @Accessor("zOffset")
    double liteopt$getZOffset();

    @Invoker("growBuffer")
    void liteopt$growBuffer(int increaseAmount);
}
