package me.jellysquid.mods.sodium.client.render.vertex;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import com.google.common.collect.MapMaker;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentMap;

/**
 * Inspired by modern Sodium's VertexFormatDescription.
 */
public class VertexFormatDescription {
    public enum Element {
        POSITION(DefaultVertexFormats.POSITION_3F),
        COLOR(DefaultVertexFormats.COLOR_4UB),
        TEXTURE(DefaultVertexFormats.TEX_2F),
        NORMAL(DefaultVertexFormats.NORMAL_3B);

        final VertexFormatElement underlyingElement;
        static final Map<VertexFormatElement, Element> VANILLA_TO_COMMON = new Object2ObjectOpenHashMap<>();
        Element(VertexFormatElement baseElement) {
            this.underlyingElement = baseElement;
        }

        static {
            for(Element e : Element.values()) {
                VANILLA_TO_COMMON.put(e.underlyingElement, e);
            }
        }
    }

    private static final Element[] COMMON_ELEMENTS = Element.values();

    private final int[] elementOffsets;

    // Weak keys use identity comparison. Values hold only offsets, never their keys.
    private static final ConcurrentMap<VertexFormat, VertexFormatDescription> REGISTRY =
            new MapMaker().weakKeys().makeMap();

    VertexFormatDescription(VertexFormat format) {
        this.elementOffsets = new int[COMMON_ELEMENTS.length];
        Arrays.fill(this.elementOffsets, -1);
        for(int i = 0; i < format.getElementCount(); i++) {
            Element commonElement = Element.VANILLA_TO_COMMON.get(format.getElement(i));
            if(commonElement != null) {
                elementOffsets[commonElement.ordinal()] = format.getOffset(i) / 4;
            }
        }
    }

    public static VertexFormatDescription get(VertexFormat format) {
        VertexFormatDescription cached = REGISTRY.get(format);
        if (cached != null) {
            return cached;
        }
        VertexFormatDescription created = new VertexFormatDescription(format);
        VertexFormatDescription existing = REGISTRY.putIfAbsent(format, created);
        return existing == null ? created : existing;
    }

    public int getIndex(VertexFormatDescription.Element element) {
        return this.elementOffsets[element.ordinal()];
    }
}
