package dev.froyln.liteoptimizer.memory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.util.EnumFacing;

/**
 * Compacts {@code SimpleBakedModel} quad lists into empty/singleton/trimmed lists and shares a
 * single canonical map when all six directional face lists are empty.
 */
public final class CompactModelHelper {
    private static final EnumFacing[] FACINGS = EnumFacing.values();
    private static final Map<EnumFacing, List<BakedQuad>> EMPTY_FACE_QUADS;

    static {
        EnumMap<EnumFacing, List<BakedQuad>> empty = new EnumMap<EnumFacing, List<BakedQuad>>(EnumFacing.class);
        for (EnumFacing facing : FACINGS) {
            empty.put(facing, Collections.<BakedQuad>emptyList());
        }
        EMPTY_FACE_QUADS = Collections.unmodifiableMap(empty);
    }

    private CompactModelHelper() {
    }

    public static List<BakedQuad> compactList(List<BakedQuad> list) {
        if (list == null) {
            return null;
        }
        int size = list.size();
        if (size == 0) {
            return Collections.emptyList();
        }
        if (size == 1) {
            return Collections.singletonList(list.get(0));
        }
        if (list instanceof ArrayList) {
            ((ArrayList<BakedQuad>) list).trimToSize();
        }
        return list;
    }

    public static Map<EnumFacing, List<BakedQuad>> compactFaceQuads(Map<EnumFacing, List<BakedQuad>> faceQuads) {
        if (faceQuads == null || faceQuads == EMPTY_FACE_QUADS) {
            return faceQuads;
        }
        if (faceQuads.size() == FACINGS.length) {
            boolean allEmpty = true;
            for (EnumFacing facing : FACINGS) {
                List<BakedQuad> quads = faceQuads.get(facing);
                if (quads == null || !quads.isEmpty()) {
                    allEmpty = false;
                    break;
                }
            }
            if (allEmpty) {
                return EMPTY_FACE_QUADS;
            }
        }
        EnumMap<EnumFacing, List<BakedQuad>> copy = null;
        for (EnumFacing facing : FACINGS) {
            List<BakedQuad> quads = faceQuads.get(facing);
            if (quads != null) {
                List<BakedQuad> compacted = compactList(quads);
                if (compacted != quads && copy == null) {
                    copy = new EnumMap<EnumFacing, List<BakedQuad>>(faceQuads);
                }
                if (copy != null && compacted != quads) {
                    copy.put(facing, compacted);
                }
            }
        }
        return copy != null ? copy : faceQuads;
    }
}
