package dev.froyln.liteoptimizer.mixin.render.sodium.core.pipeline;

import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.gl.attribute.BufferVertexFormat;
import me.jellysquid.mods.sodium.client.model.vertex.VertexDrain;
import me.jellysquid.mods.sodium.client.model.vertex.VertexSink;
import me.jellysquid.mods.sodium.client.model.vertex.buffer.VertexBufferView;
import me.jellysquid.mods.sodium.client.model.vertex.type.BlittableVertexType;
import me.jellysquid.mods.sodium.client.model.vertex.type.VertexType;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.math.MathHelper;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

@Mixin(BufferBuilder.class)
public abstract class MixinBufferBuilder implements VertexBufferView, VertexDrain {

    @Shadow
    private ByteBuffer byteBuffer;

    @Shadow
    private IntBuffer rawIntBuffer;

    @Shadow
    private FloatBuffer rawFloatBuffer;

    @Shadow
    private ShortBuffer rawShortBuffer;

    @Shadow
    @Final
    private static Logger LOGGER;

    @Shadow
    private VertexFormat vertexFormat;

    @Shadow
    private int vertexCount;

    @Invoker("growBuffer")
    public abstract void liteoptimizer$growVanillaBuffer(int bytes);

    @Override
    public boolean ensureBufferCapacity(int bytes) {
        VertexFormat format = this.vertexFormat;
        int stride = format == null ? 0 : format.getSize();
        // With a format, reserve one spare vertex for the next vanilla write.
        int reserve = bytes + stride;
        if (this.vertexCount * stride + reserve <= this.byteBuffer.capacity()) {
            return false;
        }

        if (format != null) {
            this.liteoptimizer$growVanillaBuffer(reserve);
            return true;
        }

        // Vanilla growth assumes a vertex format. Before begin(), reserve raw bytes
        // and use the same copy range and view cursors as growBuffer().
        int newSize = this.byteBuffer.capacity() + MathHelper.roundUp(reserve, 2097152);
        LOGGER.debug("Needed to grow BufferBuilder buffer: Old size {} bytes, new size {} bytes.", this.byteBuffer.capacity(), newSize);

        int intPosition = this.rawIntBuffer.position();
        ByteBuffer byteBuffer = GLAllocation.createDirectByteBuffer(newSize);
        this.byteBuffer.position(0);
        byteBuffer.put(this.byteBuffer);
        byteBuffer.rewind();

        this.byteBuffer = byteBuffer;
        this.rawFloatBuffer = byteBuffer.asFloatBuffer().asReadOnlyBuffer();
        this.rawIntBuffer = byteBuffer.asIntBuffer();
        this.rawIntBuffer.position(intPosition);
        this.rawShortBuffer = byteBuffer.asShortBuffer();
        this.rawShortBuffer.position(intPosition << 1);
        return true;
    }

    @Override
    public ByteBuffer getDirectBuffer() {
        return this.byteBuffer;
    }

    @Override
    public int getWriterPosition() {
        return this.vertexCount * this.vertexFormat.getSize();
    }

    @Override
    public BufferVertexFormat getVertexFormat() {
        return BufferVertexFormat.from(this.vertexFormat);
    }

    @Override
    public void flush(int vertexCount, BufferVertexFormat format) {
        if (BufferVertexFormat.from(this.vertexFormat) != format) {
            throw new IllegalStateException("Mis-matched vertex format (expected: [" + format + "], currently using: [" + this.vertexFormat + "])");
        }

        this.vertexCount += vertexCount;
        //this.elementOffset += vertexCount * format.getStride();
    }

    @Override
    public <T extends VertexSink> T createSink(VertexType<T> factory) {
        BlittableVertexType<T> blittable = factory.asBlittable();

        if (blittable != null && blittable.getBufferVertexFormat() == this.getVertexFormat())  {
            return blittable.createBufferWriter(this, SodiumClientMod.isDirectMemoryAccessEnabled());
        }

        return factory.createFallbackWriter((BufferBuilder) (Object) this);
    }
}
