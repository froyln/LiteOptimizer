package dev.froyln.liteoptimizer.world;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;

/** One lease per active Entity.move query. Public world callers always get owned lists. */
public final class MoveBoxPool {
    private static final ThreadLocal<MoveBoxPool> LOCAL = ThreadLocal.withInitial(MoveBoxPool::new);
    private static final int LIMIT = 4;
    private final Slot[] slots = new Slot[LIMIT];
    private int depth;

    private static final class Slot {
        ArrayList<AxisAlignedBB> boxes;
        AxisAlignedBB request;
        boolean privateScan;
    }

    private MoveBoxPool() {}

    public static List<AxisAlignedBB> query(World world, Entity entity, AxisAlignedBB box) {
        MoveBoxPool pool = LOCAL.get();
        int level = pool.depth++;
        Slot slot = null;
        if (level < LIMIT) {
            slot = pool.slots[level];
            if (slot == null) pool.slots[level] = slot = new Slot();
            slot.request = box;
            slot.privateScan = false;
        }
        boolean returned = false;
        try {
            List<AxisAlignedBB> result = world.getCollisionBoxes(entity, box);
            if (slot != null && result != slot.boxes) slot.privateScan = false;
            returned = true;
            return result;
        } finally {
            if (slot != null) slot.request = null;
            if (!returned) {
                if (slot != null) slot.boxes = null;
                pool.depth = level;
            }
        }
    }

    private Slot top() {
        return depth > 0 && depth <= LIMIT ? slots[depth - 1] : null;
    }

    public static ArrayList<AxisAlignedBB> allocate(AxisAlignedBB box) {
        Slot slot = LOCAL.get().top();
        if (slot == null || slot.request == null || slot.request != box) return new ArrayList<>();
        slot.request = null;
        if (slot.boxes == null) slot.boxes = new ArrayList<>();
        return slot.boxes;
    }

    // Only the optimized block scan can prove the list never escaped to a block callback.
    public static void privateScan(List<AxisAlignedBB> boxes) {
        Slot slot = LOCAL.get().top();
        if (slot != null && slot.boxes == boxes) slot.privateScan = true;
    }

    public static void skip() {
        MoveBoxPool pool = LOCAL.get();
        int level = pool.depth++;
        if (level < LIMIT && pool.slots[level] != null) pool.slots[level].request = null;
    }

    public static void release() {
        MoveBoxPool pool = LOCAL.get();
        Slot slot = pool.top();
        if (slot != null) {
            if (slot.privateScan && slot.boxes != null && slot.boxes.size() <= 256) {
                slot.boxes.clear();
            } else {
                slot.boxes = null;
            }
        }
        if (pool.depth > 0) pool.depth--;
    }
}
