package dev.froyln.liteoptimizer.render;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import me.jellysquid.mods.sodium.client.render.chunk.format.ModelVertexSink;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;

/** Precompute plain ASCII glyphs on the client thread. Workers never touch FontRenderer. */
public final class SignMesh {
    static final SignMesh EMPTY = new SignMesh(null, new float[0]);
    private static WeakReference<TileEntitySign> editingSign;
    private final EntityAtlas font;
    private final float[] vertices;

    private SignMesh(EntityAtlas font, float[] vertices) {
        this.font = font;
        this.vertices = vertices;
    }

    public static void beginEditing(TileEntitySign sign) {
        editingSign = sign == null ? null : new WeakReference<TileEntitySign>(sign);
    }

    public static void endEditing(TileEntitySign sign) {
        WeakReference<TileEntitySign> ref = editingSign;
        if (ref != null) {
            TileEntitySign current = ref.get();
            if (current == null || current == sign) {
                editingSign = null;
            }
        }
    }

    static SignMesh capture(TileEntitySign sign, int pose, FontRenderer renderer, EntityAtlas font) {
        if (sign.lineBeingEdited >= 0 || (editingSign != null && editingSign.get() == sign) || renderer == null) return null;
        float[] data = null;
        int offset = 0;
        for (int i = 0; i < sign.signText.length; i++) {
            ITextComponent line = sign.signText[i];
            if (line == null) continue;
            // Delegate formatting, wrapping and nonliteral components to vanilla.
            if (line.getClass() != TextComponentString.class || !line.getSiblings().isEmpty()
                    || !line.getStyle().isEmpty()) return null;
            String text = ((TextComponentString) line).getText();
            if (text.isEmpty()) continue;
            if (font == null || renderer.getUnicodeFlag() || renderer.getBidiFlag() || text.length() > 90) return null;
            int width = renderer.getStringWidth(text);
            if (width > 90) return null;
            int x = -width / 2, y = i * 10 - 20;
            for (int j = 0; j < text.length(); j++) {
                char ch = text.charAt(j);
                if (ch < 32 || ch > 126) return null;
                int advance = renderer.getCharWidth(ch);
                if (ch != ' ') {
                    if (data == null) data = new float[320];
                    if (offset == data.length) data = Arrays.copyOf(data, data.length * 2);
                    for (int k = 0; k < 4; k++) {
                        float dx = k >= 2 ? Math.max(0.0f, advance - 1.01f) : 0;
                        float dy = k == 1 || k == 2 ? 7.99f : 0;
                        Vec3d v = BlockEntityModel.transform(pose, (x + dx) / 64, (y + dy) / 64 - 0.5, -0.07);
                        data[offset++] = (float) v.x + 0.5f;
                        data[offset++] = (float) v.y + 0.5f;
                        data[offset++] = (float) v.z + 0.5f;
                        data[offset++] = ((ch % 16) * 8 + dx) / 128;
                        data[offset++] = ((ch / 16) * 8 + dy) / 128;
                    }
                }
                x += advance;
            }
        }
        return data == null ? EMPTY : new SignMesh(font, Arrays.copyOf(data, offset));
    }

    void emit(ModelVertexSink sink, int light) {
        sink.ensureCapacity(vertices.length / 5);
        for (int i = 0; i < vertices.length; i += 5) {
            sink.writeQuad(vertices[i], vertices[i + 1], vertices[i + 2], 0xff000000,
                    font.u(vertices[i + 3]), font.v(vertices[i + 4]), light);
        }
        sink.flush();
    }
}
