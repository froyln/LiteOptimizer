package dev.froyln.liteoptimizer.world;

import java.util.ArrayDeque;
import java.util.ArrayList;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/**
 * Alternate Current-style O(V) redstone wire network solver using exact Minecraft 1.12.2 directed
 * connection rules (including glowstone/slab one-way upward conduction).
 *
 * <p>Every solver invocation holds only local state, making reentrant neighbor updates safe.
 */
public final class FastRedstoneSolver {
    private static final int[] DX = { 1, -1, 0, 0 };
    private static final int[] DZ = { 0, 0, 1, -1 };

    private static final int[] N_DX = { -1, 1, 0, 0, 0, 0 };
    private static final int[] N_DY = { 0, 0, -1, 1, 0, 0 };
    private static final int[] N_DZ = { 0, 0, 0, 0, -1, 1 };

    public interface WireWorld {
        boolean isWire(int x, int y, int z);

        int getWirePower(int x, int y, int z);

        boolean isNormalCube(int x, int y, int z);

        int getExternalPower(int x, int y, int z);

        void setWirePower(int x, int y, int z, int newPower);

        void notifyNeighbors(int x, int y, int z);
    }

    private FastRedstoneSolver() {
    }

    public static long packPos(int x, int y, int z) {
        return (((long) (x & 0x3FFFFFF)) << 38) | (((long) (z & 0x3FFFFFF)) << 12) | (y & 0xFFFL);
    }

    /**
     * Solves the wire network connected to {@code (seedX, seedY, seedZ)}.
     *
     * @param removedOldPower old power level if the wire at seed was just removed, or {@code -1}
     *                        if the wire still exists
     * @return the updated power level at seed (or {@code removedOldPower} when removed)
     */
    @SuppressWarnings("unchecked")
    public static int solve(WireWorld world, int seedX, int seedY, int seedZ, int removedOldPower) {
        boolean removed = removedOldPower >= 0;
        int seedOldPower;
        if (removed) {
            seedOldPower = removedOldPower;
        } else {
            seedOldPower = world.getWirePower(seedX, seedY, seedZ);
            int ext = world.getExternalPower(seedX, seedY, seedZ);
            int maxIn = maxIncomingWirePower(world, seedX, seedY, seedZ);
            int candidate = Math.max(ext, maxIn > 0 ? maxIn - 1 : 0);
            if (candidate == seedOldPower) {
                return seedOldPower;
            }
        }

        // Phase 1: discover potentially-decreasing region D (strictly decreasing power chain)
        Long2ObjectOpenHashMap<Node> nodes = new Long2ObjectOpenHashMap<Node>(64);
        ArrayDeque<Node> bfs = new ArrayDeque<Node>(64);
        Node seed = new Node(seedX, seedY, seedZ, seedOldPower, removed);
        nodes.put(packPos(seedX, seedY, seedZ), seed);
        if (seedOldPower > 1) {
            bfs.add(seed);
        }

        while (!bfs.isEmpty()) {
            Node u = bfs.poll();
            int nextLimit = u.oldPower;
            int ux = u.x;
            int uy = u.y;
            int uz = u.z;
            for (int d = 0; d < 4; d++) {
                int nx = ux + DX[d];
                int nz = uz + DZ[d];
                // Horizontal outgoing
                tryDiscover(world, nodes, bfs, nx, uy, nz, nextLimit);
                // Upward outgoing: requires !isNormalCube(u.up())
                if (!world.isNormalCube(ux, uy + 1, uz)) {
                    tryDiscover(world, nodes, bfs, nx, uy + 1, nz, nextLimit);
                }
                // Downward outgoing: requires isNormalCube(u.down()) && !isNormalCube(nx, uy, nz)
                if (world.isNormalCube(ux, uy - 1, uz) && !world.isNormalCube(nx, uy, nz)) {
                    tryDiscover(world, nodes, bfs, nx, uy - 1, nz, nextLimit);
                }
            }
        }

        // Phase 2: seed remaining sources (external + outside wires) and propagate via 16 buckets
        ArrayList<Node>[] buckets = new ArrayList[16];
        for (Node w : nodes.values()) {
            if (w.isRemoved) {
                continue;
            }
            int p = world.getExternalPower(w.x, w.y, w.z);
            int outsideIn = maxOutsideIncomingPower(world, nodes, w.x, w.y, w.z);
            if (outsideIn > 0 && (outsideIn - 1) > p) {
                p = outsideIn - 1;
            }
            w.newPower = p;
            if (p > 0) {
                addToBucket(buckets, p, w);
            }
        }

        for (int p = 15; p >= 2; p--) {
            ArrayList<Node> bucket = buckets[p];
            if (bucket == null) {
                continue;
            }
            int nextP = p - 1;
            for (int i = 0; i < bucket.size(); i++) {
                Node u = bucket.get(i);
                if (u.newPower != p) {
                    continue;
                }
                int ux = u.x;
                int uy = u.y;
                int uz = u.z;
                for (int d = 0; d < 4; d++) {
                    int nx = ux + DX[d];
                    int nz = uz + DZ[d];
                    // Horizontal outgoing
                    tryPropagate(world, nodes, buckets, nx, uy, nz, nextP);
                    // Upward outgoing
                    if (!world.isNormalCube(ux, uy + 1, uz)) {
                        tryPropagate(world, nodes, buckets, nx, uy + 1, nz, nextP);
                    }
                    // Downward outgoing
                    if (world.isNormalCube(ux, uy - 1, uz) && !world.isNormalCube(nx, uy, nz)) {
                        tryPropagate(world, nodes, buckets, nx, uy - 1, nz, nextP);
                    }
                }
            }
        }

        // Phase 3: write all changed wire states once, then emit deduplicated neighbor updates
        ArrayList<Node> changed = new ArrayList<Node>();
        for (Node n : nodes.values()) {
            if (!n.isRemoved && n.newPower != n.oldPower) {
                changed.add(n);
            }
        }
        if (changed.isEmpty()) {
            return removed ? removedOldPower : seed.newPower;
        }

        for (int i = 0; i < changed.size(); i++) {
            Node n = changed.get(i);
            world.setWirePower(n.x, n.y, n.z, n.newPower);
        }

        LongOpenHashSet notified = new LongOpenHashSet(changed.size() * 7);
        IntList notifyX = new IntList(changed.size() * 7);
        IntList notifyY = new IntList(changed.size() * 7);
        IntList notifyZ = new IntList(changed.size() * 7);

        for (int i = 0; i < changed.size(); i++) {
            Node n = changed.get(i);
            enqueueNotify(notified, notifyX, notifyY, notifyZ, n.x, n.y, n.z);
            for (int d = 0; d < 6; d++) {
                enqueueNotify(notified, notifyX, notifyY, notifyZ,
                        n.x + N_DX[d], n.y + N_DY[d], n.z + N_DZ[d]);
            }
        }

        for (int i = 0; i < notifyX.size; i++) {
            world.notifyNeighbors(notifyX.data[i], notifyY.data[i], notifyZ.data[i]);
        }

        return removed ? removedOldPower : seed.newPower;
    }

    private static void enqueueNotify(LongOpenHashSet notified,
                                      IntList xs, IntList ys, IntList zs,
                                      int x, int y, int z) {
        long key = packPos(x, y, z);
        if (notified.add(key)) {
            xs.add(x);
            ys.add(y);
            zs.add(z);
        }
    }

    private static void tryDiscover(WireWorld world, Long2ObjectOpenHashMap<Node> nodes,
                                    ArrayDeque<Node> bfs, int x, int y, int z, int limitPower) {
        if (!world.isWire(x, y, z)) {
            return;
        }
        long key = packPos(x, y, z);
        if (nodes.containsKey(key)) {
            return;
        }
        int power = world.getWirePower(x, y, z);
        if (power > 0 && power < limitPower) {
            Node node = new Node(x, y, z, power, false);
            nodes.put(key, node);
            if (power > 1) {
                bfs.add(node);
            }
        }
    }

    private static void tryPropagate(WireWorld world, Long2ObjectOpenHashMap<Node> nodes,
                                     ArrayList<Node>[] buckets, int x, int y, int z, int nextP) {
        long key = packPos(x, y, z);
        Node existing = nodes.get(key);
        if (existing != null) {
            if (!existing.isRemoved && nextP > existing.newPower) {
                existing.newPower = nextP;
                addToBucket(buckets, nextP, existing);
            }
            return;
        }
        if (!world.isWire(x, y, z)) {
            return;
        }
        int oldPower = world.getWirePower(x, y, z);
        if (nextP > oldPower) {
            Node node = new Node(x, y, z, oldPower, false);
            node.newPower = nextP;
            nodes.put(key, node);
            addToBucket(buckets, nextP, node);
        }
    }

    private static int maxIncomingWirePower(WireWorld world, int wx, int wy, int wz) {
        int max = 0;
        boolean aboveBlocked = world.isNormalCube(wx, wy + 1, wz);
        for (int d = 0; d < 4; d++) {
            int nx = wx + DX[d];
            int nz = wz + DZ[d];
            if (world.isWire(nx, wy, nz)) {
                int p = world.getWirePower(nx, wy, nz);
                if (p > max) {
                    max = p;
                }
            }
            boolean sideNormal = world.isNormalCube(nx, wy, nz);
            if (sideNormal) {
                if (!aboveBlocked && world.isWire(nx, wy + 1, nz)) {
                    int p = world.getWirePower(nx, wy + 1, nz);
                    if (p > max) {
                        max = p;
                    }
                }
            } else {
                if (world.isWire(nx, wy - 1, nz)) {
                    int p = world.getWirePower(nx, wy - 1, nz);
                    if (p > max) {
                        max = p;
                    }
                }
            }
        }
        return max;
    }

    private static int maxOutsideIncomingPower(WireWorld world, Long2ObjectOpenHashMap<Node> nodes,
                                               int wx, int wy, int wz) {
        int max = 0;
        boolean aboveBlocked = world.isNormalCube(wx, wy + 1, wz);
        for (int d = 0; d < 4; d++) {
            int nx = wx + DX[d];
            int nz = wz + DZ[d];
            max = Math.max(max, outsideWirePower(world, nodes, nx, wy, nz));
            if (world.isNormalCube(nx, wy, nz)) {
                if (!aboveBlocked) {
                    max = Math.max(max, outsideWirePower(world, nodes, nx, wy + 1, nz));
                }
            } else {
                max = Math.max(max, outsideWirePower(world, nodes, nx, wy - 1, nz));
            }
        }
        return max;
    }

    private static int outsideWirePower(WireWorld world, Long2ObjectOpenHashMap<Node> nodes,
                                        int x, int y, int z) {
        if (nodes.containsKey(packPos(x, y, z)) || !world.isWire(x, y, z)) {
            return 0;
        }
        return world.getWirePower(x, y, z);
    }

    private static void addToBucket(ArrayList<Node>[] buckets, int power, Node node) {
        ArrayList<Node> list = buckets[power];
        if (list == null) {
            list = new ArrayList<Node>(16);
            buckets[power] = list;
        }
        list.add(node);
    }

    private static final class Node {
        final int x;
        final int y;
        final int z;
        final int oldPower;
        final boolean isRemoved;
        int newPower;

        Node(int x, int y, int z, int oldPower, boolean isRemoved) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.oldPower = oldPower;
            this.isRemoved = isRemoved;
        }
    }

    private static final class IntList {
        int[] data;
        int size;

        IntList(int initial) {
            this.data = new int[Math.max(8, initial)];
        }

        void add(int v) {
            if (this.size == this.data.length) {
                int[] next = new int[this.data.length << 1];
                System.arraycopy(this.data, 0, next, 0, this.size);
                this.data = next;
            }
            this.data[this.size++] = v;
        }
    }
}
