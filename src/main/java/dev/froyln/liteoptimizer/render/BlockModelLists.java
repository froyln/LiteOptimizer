package dev.froyln.liteoptimizer.render;

import java.util.IdentityHashMap;
import java.util.function.IntConsumer;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.lwjgl.opengl.GL11;

/**
 * Helper for render/model_display_lists, BlockModelRenderer.renderModelBrightnessColor part:
 * vanilla issues one Tessellator draw per quad (an item frame's frame is ~50 draws, every frame
 * per frame). The output depends only on (state, model, brightness, r, g, b); it is compiled once
 * into a display list and replayed. Only the item-frame call (state == null, the 4-arg overload
 * from RenderItemFrame) is served: the other callers (primed TNT, minecart contents, enderman
 * block, mooshroom/golem layers) are entity poses the parity screenshot cannot cover yet. Entries per model are a short array scanned linearly — a
 * model has a handful of (state, colour) variants, and a lookup allocates nothing.
 */
public final class BlockModelLists {
    private static final int MAX_LISTS = 4096;

    private static final class Entry {
        IBlockState state;
        int brightness, red, green, blue;  // float bits
        int list;
    }

    private static final IdentityHashMap<IBakedModel, Entry[]> BY_MODEL = new IdentityHashMap<IBakedModel, Entry[]>();
    private static int listCount;
    private static boolean compiling;
    private static BufferBuilder activeBuffer;

    private BlockModelLists() {}

    public static void render(IBlockState state, IBakedModel model, float brightness, float red, float green, float blue, Runnable draw) {
        if (compiling || state != null) {
            draw.run();
            return;
        }
        int b = Float.floatToRawIntBits(brightness), r = Float.floatToRawIntBits(red), g = Float.floatToRawIntBits(green), bl = Float.floatToRawIntBits(blue);
        Entry[] entries = BY_MODEL.get(model);
        if (entries != null) {
            for (int i = 0; i < entries.length; i++) {
                Entry e = entries[i];
                if (e.state == state && e.brightness == b && e.red == r && e.green == g && e.blue == bl) {
                    replay(e.list);
                    return;
                }
            }
            if (entries.length >= 16) {
                draw.run();  // a model with that many variants is not worth caching
                return;
            }
        }
        if (listCount >= MAX_LISTS) {
            clear();
        }
        Entry e = new Entry();
        e.state = state;
        e.brightness = b;
        e.red = r;
        e.green = g;
        e.blue = bl;
        compile(draw, id -> {
            e.list = id;
            Entry[] previous = BY_MODEL.get(model);
            Entry[] grown = new Entry[previous == null ? 1 : previous.length + 1];
            if (previous != null) {
                System.arraycopy(previous, 0, grown, 0, previous.length);
            }
            grown[grown.length - 1] = e;
            BY_MODEL.put(model, grown);
            listCount++;
        });
    }

    // Both caches use the same GL context: a nested draw must not open or replay another list.
    static boolean isCompiling() {
        return compiling;
    }

    static void replay(int id) {
        GlStateManager.callList(id);
        // A colour-array draw leaves the current colour undefined; vanilla's uploader resets too.
        GlStateManager.resetColor();
    }

    /** Track only a successful begin owned by the current list; never discard a caller's buffer. */
    public static void beginBuffer(BufferBuilder buffer, int mode, VertexFormat format) {
        buffer.begin(mode, format);
        if (compiling) {
            activeBuffer = buffer;
        }
    }

    public static void uploadBuffer(Tessellator tessellator) {
        if (activeBuffer == tessellator.getBuffer()) {
            activeBuffer = null; // Tessellator.draw starts by finishing this buffer.
        }
        tessellator.draw();
    }

    private static void discardBuffer() {
        BufferBuilder buffer = activeBuffer;
        if (buffer != null) {
            activeBuffer = null;
            try {
                buffer.finishDrawing();
            } finally {
                buffer.reset(); // Discard vertices without uploading them into the list.
            }
        }
    }

    static void compile(Runnable draw, IntConsumer publish) {
        int id = GLAllocation.generateDisplayLists(1);
        boolean published = false;
        compiling = true;
        try {
            GlStateManager.glNewList(id, GL11.GL_COMPILE);
            try {
                draw.run();
            } finally {
                try {
                    discardBuffer();
                } finally {
                    GlStateManager.glEndList();
                }
            }
            replay(id);
            publish.accept(id);
            published = true;
        } finally {
            compiling = false;
            if (!published) {
                GLAllocation.deleteDisplayLists(id);
            }
        }
    }

    public static void clear() {
        for (Entry[] entries : BY_MODEL.values()) {
            for (Entry e : entries) {
                GLAllocation.deleteDisplayLists(e.list);
            }
        }
        BY_MODEL.clear();
        listCount = 0;
    }
}
