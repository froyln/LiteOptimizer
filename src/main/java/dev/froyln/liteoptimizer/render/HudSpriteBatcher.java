package dev.froyln.liteoptimizer.render;

import org.lwjgl.opengl.GL11;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;

/**
 * Batches consecutive {@code Gui.drawTexturedModalRect} sprite draws on the same bound texture
 * into a dedicated {@link BufferBuilder} uploaded via {@link WorldVertexBufferUploader}, avoiding
 * per-icon Tessellator draw calls without touching {@code Tessellator.getInstance()}.
 */
public final class HudSpriteBatcher {
    public static final float UV_SCALE = 0.00390625F;

    private static final BufferBuilder BUFFER = new BufferBuilder(4096);
    private static final WorldVertexBufferUploader UPLOADER = new WorldVertexBufferUploader();

    private static final BatchState STATE = new BatchState(new QuadSink() {
        @Override
        public void begin() {
            BUFFER.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX);
        }

        @Override
        public void quad(float x, float y, int texX, int texY, int width, int height, float zLevel) {
            double x0 = x;
            double x1 = x + width;
            double y0 = y;
            double y1 = y + height;
            double z = zLevel;
            double u0 = texX * UV_SCALE;
            double u1 = (texX + width) * UV_SCALE;
            double v0 = texY * UV_SCALE;
            double v1 = (texY + height) * UV_SCALE;
            BUFFER.pos(x0, y1, z).tex(u0, v1).endVertex();
            BUFFER.pos(x1, y1, z).tex(u1, v1).endVertex();
            BUFFER.pos(x1, y0, z).tex(u1, v0).endVertex();
            BUFFER.pos(x0, y0, z).tex(u0, v0).endVertex();
        }

        @Override
        public void flush() {
            BUFFER.finishDrawing();
            UPLOADER.draw(BUFFER);
        }
    });

    private HudSpriteBatcher() {
    }

    public static void beginBatch() {
        STATE.beginBatch();
    }

    public static boolean isBatching() {
        return STATE.isBatching();
    }

    public static void emitTexturedModalRect(float x, float y, int texX, int texY, int width, int height, float zLevel) {
        STATE.emit(x, y, texX, texY, width, height, zLevel);
    }

    public static void flush() {
        STATE.flush();
    }

    public static void endBatch() {
        STATE.endBatch();
    }

    public static void resetIfNeeded() {
        STATE.resetIfNeeded();
    }

    public interface QuadSink {
        void begin();

        void quad(float x, float y, int texX, int texY, int width, int height, float zLevel);

        void flush();
    }

    public static final class BatchState {
        private final QuadSink sink;
        private int depth;
        private boolean building;
        private int quadCount;

        public BatchState(QuadSink sink) {
            this.sink = sink;
        }

        public void beginBatch() {
            this.depth++;
        }

        public boolean isBatching() {
            return this.depth > 0;
        }

        public void emit(float x, float y, int texX, int texY, int width, int height, float zLevel) {
            if (!this.building) {
                this.sink.begin();
                this.building = true;
            }
            this.sink.quad(x, y, texX, texY, width, height, zLevel);
            this.quadCount++;
        }

        public void flush() {
            if (this.building) {
                try {
                    this.sink.flush();
                } finally {
                    this.building = false;
                    this.quadCount = 0;
                }
            }
        }

        public void endBatch() {
            if (this.depth > 0 && --this.depth == 0) {
                flush();
            }
        }

        public void resetIfNeeded() {
            if (this.depth > 0 || this.building) {
                try {
                    flush();
                } finally {
                    this.depth = 0;
                }
            }
        }

        public int getDepth() {
            return this.depth;
        }

        public int getQuadCount() {
            return this.quadCount;
        }
    }
}
