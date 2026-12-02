package me.jellysquid.mods.sodium.client.render.chunk.format.sfp;

import me.jellysquid.mods.sodium.client.model.vertex.buffer.VertexBufferView;
import me.jellysquid.mods.sodium.client.model.vertex.buffer.VertexBufferWriterNio;
import me.jellysquid.mods.sodium.client.render.chunk.format.ChunkModelOffset;
import me.jellysquid.mods.sodium.client.render.chunk.format.ModelVertexSink;

import java.nio.ByteBuffer;

public class SFPModelVertexBufferWriterNio extends VertexBufferWriterNio implements ModelVertexSink {
    private final ChunkModelOffset context;

    public SFPModelVertexBufferWriterNio(VertexBufferView backingBuffer, SFPModelVertexType type, ChunkModelOffset context) {
        super(backingBuffer, type);
        this.context = context;
    }

    @Override
    public void writeQuad(float x, float y, float z, int color, float u, float v, int light) {
        int i = this.writeOffset;

        ByteBuffer buffer = this.byteBuffer;
        buffer.putFloat(i, x);
        buffer.putFloat(i + 4, y);
        buffer.putFloat(i + 8, z);
        buffer.putInt(i + 12, color);
        buffer.putFloat(i + 16, u);
        buffer.putFloat(i + 20, v);
        buffer.putInt(i + 24, light); // LiteOptimizer: vanilla's raw (sky << 16 | block) short pair, as putBrightness4

        if (this.context != null) {
            buffer.putFloat(i + SFPModelVertexType.BLOCK_ID_OFFSET, this.context.blockId);
        }
        this.advance();
    }

}
