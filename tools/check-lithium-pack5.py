#!/usr/bin/env python3
"""Verify Pack 5 (Lithium I Completion Pack): EquipmentCheck, CrammingCollisionHelper,
FallingMovementHelper, ThreadLocalBlockPosPool, and Option/Mixin/UI/locale wiring."""
from importlib import import_module
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
RESOURCES = ROOT / 'src/main/resources'
MOD = 'dev.froyln.liteoptimizer'

STUBS = {
    'com.google.common.base.Predicate': '''
        public interface Predicate<T> {
            boolean apply(T input);
        }
    ''',
    'com.google.common.base.Predicates': '''
        public final class Predicates {
            private static final Predicate<Object> ALWAYS_FALSE = new Predicate<Object>() {
                public boolean apply(Object o) { return false; }
            };
            @SuppressWarnings("unchecked")
            public static <T> Predicate<T> alwaysFalse() { return (Predicate<T>) ALWAYS_FALSE; }
        }
    ''',
    'net.minecraft.nbt.NBTTagCompound': '''
        public class NBTTagCompound {
            public final String val;
            public NBTTagCompound(String val) { this.val = val; }
            @Override public boolean equals(Object o) {
                return o instanceof NBTTagCompound && java.util.Objects.equals(val, ((NBTTagCompound) o).val);
            }
            @Override public int hashCode() { return java.util.Objects.hashCode(val); }
        }
    ''',
    'net.minecraft.item.Item': 'public class Item { public final String id; public Item(String id) { this.id = id; } }',
    'net.minecraft.item.ItemStack': '''
        import net.minecraft.nbt.NBTTagCompound;
        public class ItemStack {
            public static final ItemStack EMPTY = new ItemStack(null, 0, 0, null, true);
            private final Item item;
            private final int count;
            private final int meta;
            private final NBTTagCompound tag;
            private final boolean empty;
            public ItemStack(Item item, int count, int meta, NBTTagCompound tag) {
                this(item, count, meta, tag, count <= 0 || item == null);
            }
            private ItemStack(Item item, int count, int meta, NBTTagCompound tag, boolean empty) {
                this.item = item; this.count = count; this.meta = meta; this.tag = tag; this.empty = empty;
            }
            public boolean isEmpty() { return empty; }
            public int getCount() { return count; }
            public Item getItem() { return item; }
            public int getMetadata() { return meta; }
            public NBTTagCompound getTagCompound() { return tag; }
        }
    ''',
    'net.minecraft.util.NonNullList': '''
        import java.util.ArrayList;
        import java.util.List;
        public class NonNullList<E> {
            private final List<E> delegate;
            public NonNullList(int size, E fill) {
                delegate = new ArrayList<E>(size);
                for (int i = 0; i < size; i++) delegate.add(fill);
            }
            public E get(int i) { return delegate.get(i); }
            public E set(int i, E v) { return delegate.set(i, v); }
        }
    ''',
    'net.minecraft.inventory.EntityEquipmentSlot': '''
        public enum EntityEquipmentSlot {
            MAINHAND, OFFHAND, FEET, LEGS, CHEST, HEAD;
        }
    ''',
    'net.minecraft.scoreboard.Team': '''
        public class Team {
            public enum CollisionRule { ALWAYS, NEVER, HIDE_FOR_OTHER_TEAMS, HIDE_FOR_OWN_TEAM; }
            public final String name;
            public CollisionRule rule;
            public Team(String name, CollisionRule rule) { this.name = name; this.rule = rule; }
            public CollisionRule getCollisionRule() { return rule; }
            public boolean isSameTeam(Team other) { return other != null && this.name.equals(other.name); }
        }
    ''',
    'net.minecraft.util.math.AxisAlignedBB': '''
        public class AxisAlignedBB {
            public final double minX, minY, minZ, maxX, maxY, maxZ;
            public AxisAlignedBB(double x1, double y1, double z1, double x2, double y2, double z2) {
                this.minX = x1; this.minY = y1; this.minZ = z1; this.maxX = x2; this.maxY = y2; this.maxZ = z2;
            }
            public AxisAlignedBB expand(double x, double y, double z) {
                double a = minX, b = minY, c = minZ, d = maxX, e = maxY, f = maxZ;
                if (x < 0) a += x; else if (x > 0) d += x;
                if (y < 0) b += y; else if (y > 0) e += y;
                if (z < 0) c += z; else if (z > 0) f += z;
                return new AxisAlignedBB(a, b, c, d, e, f);
            }
            public AxisAlignedBB grow(double v) {
                return new AxisAlignedBB(minX - v, minY - v, minZ - v, maxX + v, maxY + v, maxZ + v);
            }
        }
    ''',
    'net.minecraft.util.math.MathHelper': '''
        public final class MathHelper {
            public static int floor(double v) { int i = (int) v; return v < (double) i ? i - 1 : i; }
            public static int ceil(double v) { int i = (int) v; return v > (double) i ? i + 1 : i; }
            public static int clamp(int v, int min, int max) { return v < min ? min : (v > max ? max : v); }
        }
    ''',
    'net.minecraft.util.math.BlockPos': '''
        import dev.froyln.liteoptimizer.world.IPooledBlockPos;
        public class BlockPos {
            public int x, y, z;
            public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
            public static class PooledMutableBlockPos extends BlockPos implements IPooledBlockPos {
                private boolean released;
                public PooledMutableBlockPos(int x, int y, int z) { super(x, y, z); }
                public PooledMutableBlockPos setPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; return this; }
                public boolean liteoptimizer$isReleased() { return released; }
                public void liteoptimizer$setReleased(boolean released) { this.released = released; }
            }
        }
    ''',
    'net.minecraft.block.Block': 'public class Block { public final String name; public Block(String n) { name = n; } }',
    'net.minecraft.init.Blocks': '''
        import net.minecraft.block.Block;
        public final class Blocks {
            public static final Block AIR = new Block("air");
            public static final Block STONE = new Block("stone");
        }
    ''',
    'net.minecraft.block.state.IBlockState': '''
        import net.minecraft.block.Block;
        public interface IBlockState { Block getBlock(); }
    ''',
    'net.minecraft.util.ClassInheritanceMultiMap': '''
        import java.util.ArrayList;
        public class ClassInheritanceMultiMap<T> extends ArrayList<T> {}
    ''',
    'net.minecraft.world.chunk.storage.ExtendedBlockStorage': '''
        import net.minecraft.block.Block;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.init.Blocks;
        public class ExtendedBlockStorage {
            private final Block[][][] blocks = new Block[16][16][16];
            private boolean empty = true;
            public ExtendedBlockStorage() {
                for (int x = 0; x < 16; x++)
                    for (int y = 0; y < 16; y++)
                        for (int z = 0; z < 16; z++)
                            blocks[x][y][z] = Blocks.AIR;
            }
            public void setBlock(int x, int y, int z, Block b) {
                blocks[x][y][z] = b;
                if (b != Blocks.AIR) empty = false;
            }
            public boolean isEmpty() { return empty; }
            public IBlockState get(final int x, final int y, final int z) {
                return new IBlockState() { public Block getBlock() { return blocks[x][y][z]; } };
            }
        }
    ''',
    'net.minecraft.world.chunk.Chunk': '''
        import java.util.ArrayList;
        import java.util.List;
        import dev.froyln.liteoptimizer.world.IHardHitboxChunk;
        import net.minecraft.entity.Entity;
        import net.minecraft.util.ClassInheritanceMultiMap;
        import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
        public class Chunk implements IHardHitboxChunk {
            public static final ExtendedBlockStorage NULL_BLOCK_STORAGE = null;
            public final ExtendedBlockStorage[] storages = new ExtendedBlockStorage[16];
            @SuppressWarnings("unchecked")
            public final ClassInheritanceMultiMap<Entity>[] entityLists = new ClassInheritanceMultiMap[16];
            public final List<Entity>[] hard = new List[16];
            public Chunk() {
                for (int i = 0; i < 16; i++) entityLists[i] = new ClassInheritanceMultiMap<Entity>();
            }
            public ExtendedBlockStorage[] getBlockStorageArray() { return storages; }
            public ClassInheritanceMultiMap<Entity>[] getEntityLists() { return entityLists; }
            public List<Entity> liteoptimizer$hardHitboxEntities(int section) { return hard[section]; }
        }
    ''',
    'net.minecraft.world.chunk.IChunkProvider': '''
        public interface IChunkProvider { Chunk getLoadedChunk(int x, int z); }
    ''',
    'net.minecraft.world.border.WorldBorder': '''
        import net.minecraft.util.math.AxisAlignedBB;
        public class WorldBorder {
            public double minX = -1000, minZ = -1000, maxX = 1000, maxZ = 1000;
            public boolean contains(AxisAlignedBB bb) {
                return bb.minX > minX && bb.maxX < maxX && bb.minZ > minZ && bb.maxZ < maxZ;
            }
        }
    ''',
    'net.minecraft.world.World': '''
        import java.util.HashMap;
        import java.util.Map;
        import net.minecraft.world.border.WorldBorder;
        import net.minecraft.world.chunk.Chunk;
        import net.minecraft.world.chunk.IChunkProvider;
        public class World {
            public boolean isRemote;
            public final WorldBorder border = new WorldBorder();
            public final Map<Long, Chunk> chunks = new HashMap<Long, Chunk>();
            public void putChunk(int cx, int cz, Chunk c) { chunks.put(key(cx, cz), c); }
            private static long key(int x, int z) { return (((long) x) << 32) | (z & 0xffffffffL); }
            public WorldBorder getWorldBorder() { return border; }
            public IChunkProvider getChunkProvider() {
                return new IChunkProvider() {
                    public Chunk getLoadedChunk(int x, int z) { return chunks.get(key(x, z)); }
                };
            }
        }
    ''',
    'net.minecraft.entity.Entity': '''
        import net.minecraft.scoreboard.Team;
        import net.minecraft.util.math.AxisAlignedBB;
        import net.minecraft.world.World;
        public class Entity {
            public World world;
            public Team team;
            public boolean pushable = true;
            public AxisAlignedBB collisionBB;
            public Team getTeam() { return team; }
            public boolean canBePushed() { return pushable; }
            public AxisAlignedBB getCollisionBoundingBox() { return collisionBB; }
        }
    ''',
    'net.minecraft.entity.player.EntityPlayer': '''
        import net.minecraft.entity.Entity;
        public class EntityPlayer extends Entity {
            public boolean spectator;
            public boolean user = true;
            public boolean isSpectator() { return spectator; }
            public boolean isUser() { return user; }
        }
    ''',
    'net.minecraft.entity.EntityLivingBase': '''
        import java.util.EnumMap;
        import net.minecraft.entity.Entity;
        import net.minecraft.inventory.EntityEquipmentSlot;
        import net.minecraft.item.ItemStack;
        public class EntityLivingBase extends Entity {
            public final EnumMap<EntityEquipmentSlot, ItemStack> slots = new EnumMap<EntityEquipmentSlot, ItemStack>(EntityEquipmentSlot.class);
            public EntityLivingBase() {
                for (EntityEquipmentSlot s : EntityEquipmentSlot.values()) slots.put(s, ItemStack.EMPTY);
            }
            public ItemStack getItemStackFromSlot(EntityEquipmentSlot s) { return slots.get(s); }
        }
    ''',
    'net.minecraft.entity.item.EntityFallingBlock': 'import net.minecraft.entity.Entity; public class EntityFallingBlock extends Entity {}',
    'net.minecraft.entity.item.EntityTNTPrimed': 'import net.minecraft.entity.Entity; public class EntityTNTPrimed extends Entity {}',
    'check.Pack5Check': '''
        import com.google.common.base.Predicate;
        import com.google.common.base.Predicates;
        import dev.froyln.liteoptimizer.world.CrammingCollisionHelper;
        import dev.froyln.liteoptimizer.world.EquipmentCheck;
        import dev.froyln.liteoptimizer.world.FallingMovementHelper;
        import dev.froyln.liteoptimizer.world.ThreadLocalBlockPosPool;
        import java.util.Collections;
        import java.util.IdentityHashMap;
        import java.util.Set;
        import net.minecraft.entity.Entity;
        import net.minecraft.entity.EntityLivingBase;
        import net.minecraft.entity.item.EntityFallingBlock;
        import net.minecraft.entity.item.EntityTNTPrimed;
        import net.minecraft.entity.player.EntityPlayer;
        import net.minecraft.init.Blocks;
        import net.minecraft.inventory.EntityEquipmentSlot;
        import net.minecraft.item.Item;
        import net.minecraft.item.ItemStack;
        import net.minecraft.nbt.NBTTagCompound;
        import net.minecraft.scoreboard.Team;
        import net.minecraft.util.NonNullList;
        import net.minecraft.util.math.AxisAlignedBB;
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.World;
        import net.minecraft.world.chunk.Chunk;
        import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

        public class Pack5Check {
            private static void check(boolean ok, String msg) {
                if (!ok) throw new AssertionError(msg);
            }

            private static boolean vanillaApply(Entity self, Entity other) {
                if (other instanceof EntityPlayer && ((EntityPlayer) other).isSpectator()) return false;
                Team team = self.getTeam();
                Team.CollisionRule rule = team == null ? Team.CollisionRule.ALWAYS : team.getCollisionRule();
                if (rule == Team.CollisionRule.NEVER) return false;
                if (!other.canBePushed()) return false;
                if (self.world.isRemote && (!(other instanceof EntityPlayer) || !((EntityPlayer) other).isUser())) return false;
                Team otherTeam = other.getTeam();
                Team.CollisionRule otherRule = otherTeam == null ? Team.CollisionRule.ALWAYS : otherTeam.getCollisionRule();
                if (otherRule == Team.CollisionRule.NEVER) return false;
                boolean same = team != null && team.isSameTeam(otherTeam);
                if ((rule == Team.CollisionRule.HIDE_FOR_OWN_TEAM || otherRule == Team.CollisionRule.HIDE_FOR_OWN_TEAM) && same) return false;
                if ((rule == Team.CollisionRule.HIDE_FOR_OTHER_TEAMS || otherRule == Team.CollisionRule.HIDE_FOR_OTHER_TEAMS) && !same) return false;
                return true;
            }

            private static void checkEquipment() {
                Item sword = new Item("sword");
                Item helm = new Item("helm");
                ItemStack s1 = new ItemStack(sword, 1, 0, new NBTTagCompound("a"));
                ItemStack s2 = new ItemStack(sword, 1, 0, new NBTTagCompound("a"));
                ItemStack s3 = new ItemStack(sword, 1, 0, new NBTTagCompound("b"));
                ItemStack sCount = new ItemStack(sword, 2, 0, new NBTTagCompound("a"));
                ItemStack sMeta = new ItemStack(sword, 1, 5, new NBTTagCompound("a"));
                ItemStack h1 = new ItemStack(helm, 1, 0, null);
                ItemStack empty2 = new ItemStack(sword, 0, 0, null);

                check(EquipmentCheck.areStacksEqual(s1, s1), "same ref");
                check(EquipmentCheck.areStacksEqual(s1, s2), "equal NBT");
                check(!EquipmentCheck.areStacksEqual(s1, s3), "diff NBT");
                check(!EquipmentCheck.areStacksEqual(s1, sCount), "diff count");
                check(!EquipmentCheck.areStacksEqual(s1, sMeta), "diff meta");
                check(!EquipmentCheck.areStacksEqual(s1, h1), "diff item");
                check(EquipmentCheck.areStacksEqual(ItemStack.EMPTY, empty2), "both empty");
                check(!EquipmentCheck.areStacksEqual(ItemStack.EMPTY, s1), "empty vs non-empty");
                check(!EquipmentCheck.areStacksEqual(s1, null), "non-null vs null");

                EntityLivingBase entity = new EntityLivingBase();
                NonNullList<ItemStack> hands = new NonNullList<ItemStack>(2, ItemStack.EMPTY);
                NonNullList<ItemStack> armor = new NonNullList<ItemStack>(4, ItemStack.EMPTY);
                check(EquipmentCheck.selectChangedSlots(entity, hands, armor) == EquipmentCheck.NO_SLOTS, "0 changed");

                entity.slots.put(EntityEquipmentSlot.MAINHAND, s1);
                EntityEquipmentSlot[] one = EquipmentCheck.selectChangedSlots(entity, hands, armor);
                check(one.length == 1 && one[0] == EntityEquipmentSlot.MAINHAND, "1 changed mainhand");
                check(one == EquipmentCheck.selectChangedSlots(entity, hands, armor), "singleton reused");

                hands.set(0, s2);
                check(EquipmentCheck.selectChangedSlots(entity, hands, armor) == EquipmentCheck.NO_SLOTS, "synced equal");

                entity.slots.put(EntityEquipmentSlot.HEAD, h1);
                one = EquipmentCheck.selectChangedSlots(entity, hands, armor);
                check(one.length == 1 && one[0] == EntityEquipmentSlot.HEAD, "1 changed head");

                entity.slots.put(EntityEquipmentSlot.OFFHAND, s3);
                check(EquipmentCheck.selectChangedSlots(entity, hands, armor) == EquipmentCheck.ALL_SLOTS, "2 changed");
                System.out.println("PASS EquipmentCheck");
            }

            private static void checkCramming() {
                World server = new World(); server.isRemote = false;
                World client = new World(); client.isRemote = true;

                Entity sNone1 = new Entity(); sNone1.world = server;
                Entity sNone2 = new Entity(); sNone2.world = server;
                Entity cNone1 = new Entity(); cNone1.world = client;
                Entity cNone2 = new Entity(); cNone2.world = client;
                check(CrammingCollisionHelper.getTeamCollisionPredicate(sNone1)
                        == CrammingCollisionHelper.getTeamCollisionPredicate(sNone2), "NO_TEAM_SERVER singleton");
                check(CrammingCollisionHelper.getTeamCollisionPredicate(cNone1)
                        == CrammingCollisionHelper.getTeamCollisionPredicate(cNone2), "NO_TEAM_CLIENT singleton");

                Team neverTeam = new Team("red", Team.CollisionRule.NEVER);
                Entity neverEnt = new Entity(); neverEnt.world = server; neverEnt.team = neverTeam;
                Predicate<Entity> neverPred = CrammingCollisionHelper.getTeamCollisionPredicate(neverEnt);
                check(neverPred == Predicates.<Entity>alwaysFalse() && CrammingCollisionHelper.isAlwaysFalse(neverPred), "NEVER -> alwaysFalse");

                Team.CollisionRule[] rules = Team.CollisionRule.values();
                int checks = 0;
                for (boolean remote : new boolean[] { false, true }) {
                    World w = remote ? client : server;
                    for (int t1 = 0; t1 < 1 + rules.length; t1++) {
                        Entity self = new Entity(); self.world = w;
                        self.team = t1 == 0 ? null : new Team("A", rules[t1 - 1]);
                        Predicate<Entity> pred = CrammingCollisionHelper.getTeamCollisionPredicate(self);
                        for (int t2 = 0; t2 < 1 + rules.length * 2; t2++) {
                            Team otherTeam = null;
                            if (t2 > 0 && t2 <= rules.length) otherTeam = new Team("A", rules[t2 - 1]);
                            else if (t2 > rules.length) otherTeam = new Team("B", rules[t2 - 1 - rules.length]);
                            for (boolean isPlayer : new boolean[] { false, true }) {
                                for (boolean spectator : new boolean[] { false, true }) {
                                    for (boolean pushable : new boolean[] { false, true }) {
                                        for (boolean isUser : new boolean[] { false, true }) {
                                            Entity other;
                                            if (isPlayer) {
                                                EntityPlayer p = new EntityPlayer();
                                                p.spectator = spectator; p.user = isUser;
                                                other = p;
                                            } else {
                                                other = new Entity();
                                            }
                                            other.world = w; other.team = otherTeam; other.pushable = pushable;
                                            boolean expected = vanillaApply(self, other);
                                            boolean actual = pred.apply(other);
                                            check(actual == expected, "Mismatch remote=" + remote + " self=" + self.team + " other=" + otherTeam + " player=" + isPlayer + " spec=" + spectator + " push=" + pushable + " user=" + isUser + " exp=" + expected + " act=" + actual);
                                            checks++;
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                System.out.println("PASS CrammingCollisionHelper (" + checks + " cases)");
            }

            private static void checkFalling() {
                World world = new World();
                EntityFallingBlock fb = new EntityFallingBlock();
                EntityTNTPrimed tnt = new EntityTNTPrimed();
                check(FallingMovementHelper.isTargetEntity(fb), "falling block target");
                check(FallingMovementHelper.isTargetEntity(tnt), "tnt target");
                check(!FallingMovementHelper.isTargetEntity(new Entity()), "other entity not target");

                AxisAlignedBB bb = new AxisAlignedBB(1.0, 64.0, 1.0, 1.98, 64.98, 1.98);
                check(!FallingMovementHelper.isEmptyAirSweep(world, fb, bb, 0, -0.1, 0), "unloaded chunk");

                for (int cx = -1; cx <= 1; cx++)
                    for (int cz = -1; cz <= 1; cz++)
                        world.putChunk(cx, cz, new Chunk());

                check(FallingMovementHelper.isEmptyAirSweep(world, fb, bb, 0, -0.5, 0), "empty air sweep");
                check(!FallingMovementHelper.isEmptyAirSweep(world, fb, bb, Double.NaN, -0.5, 0), "NaN rejected");
                check(!FallingMovementHelper.isEmptyAirSweep(world, fb, bb, 0, -40.0, 0), "large move rejected");

                // Block in fence margin (minX - 1 = 0, minY - 1 = 62)
                Chunk c0 = world.chunks.get(0L);
                ExtendedBlockStorage s = new ExtendedBlockStorage();
                c0.storages[3] = s; // y 48..63
                s.setBlock(0, 62 & 15, 1, Blocks.STONE);
                check(!FallingMovementHelper.isEmptyAirSweep(world, fb, bb, 0, -0.5, 0), "fence margin block detected");
                s.setBlock(0, 62 & 15, 1, Blocks.AIR);
                c0.storages[3] = null;
                check(FallingMovementHelper.isEmptyAirSweep(world, fb, bb, 0, -0.5, 0), "air again");

                // Hard-hitbox entity in nearby section
                c0.hard[4] = Collections.singletonList((Entity) new Entity());
                check(!FallingMovementHelper.isEmptyAirSweep(world, fb, bb, 0, -0.5, 0), "hard hitbox detected");
                c0.hard[4] = null;
                check(FallingMovementHelper.isEmptyAirSweep(world, fb, bb, 0, -0.5, 0), "cleared hard hitbox");

                // Outside world border
                world.border.maxX = 1.5;
                check(!FallingMovementHelper.isEmptyAirSweep(world, fb, bb, 0, -0.5, 0), "outside border rejected");
                System.out.println("PASS FallingMovementHelper");
            }

            private static void checkPool() throws Exception {
                check(ThreadLocalBlockPosPool.poll(1, 2, 3) == null, "empty pool returns null");
                BlockPos.PooledMutableBlockPos p1 = new BlockPos.PooledMutableBlockPos(10, 20, 30);
                ThreadLocalBlockPosPool.release(p1);
                ThreadLocalBlockPosPool.release(p1); // double release must be ignored
                BlockPos.PooledMutableBlockPos r1 = ThreadLocalBlockPosPool.poll(4, 5, 6);
                check(r1 == p1 && r1.x == 4 && r1.y == 5 && r1.z == 6 && !r1.liteoptimizer$isReleased(), "poll reuses released pos");
                check(ThreadLocalBlockPosPool.poll(0, 0, 0) == null, "double release did not duplicate entry");

                // Cap at 100
                Set<BlockPos.PooledMutableBlockPos> unique = Collections.newSetFromMap(new IdentityHashMap<BlockPos.PooledMutableBlockPos, Boolean>());
                for (int i = 0; i < 120; i++) {
                    BlockPos.PooledMutableBlockPos p = new BlockPos.PooledMutableBlockPos(i, 0, 0);
                    ThreadLocalBlockPosPool.release(p);
                }
                int count = 0;
                BlockPos.PooledMutableBlockPos popped;
                while ((popped = ThreadLocalBlockPosPool.poll(0, 0, 0)) != null) {
                    check(unique.add(popped), "duplicate pooled instance");
                    count++;
                }
                check(count == 100, "pool cap expected 100, got " + count);

                // Thread isolation
                final BlockPos.PooledMutableBlockPos mainPos = new BlockPos.PooledMutableBlockPos(7, 8, 9);
                ThreadLocalBlockPosPool.release(mainPos);
                final BlockPos.PooledMutableBlockPos[] otherGot = new BlockPos.PooledMutableBlockPos[1];
                Thread t = new Thread(new Runnable() {
                    public void run() {
                        otherGot[0] = ThreadLocalBlockPosPool.poll(0, 0, 0);
                    }
                });
                t.start();
                t.join();
                check(otherGot[0] == null, "other thread must not see main thread pool");
                check(ThreadLocalBlockPosPool.poll(1, 1, 1) == mainPos, "main thread still owns its pos");
                System.out.println("PASS ThreadLocalBlockPosPool");
            }

            public static void main(String[] args) throws Exception {
                checkEquipment();
                checkCramming();
                checkFalling();
                checkPool();
            }
        }
    ''',
}


def check_wiring_and_locales():
    opt_text = (JAVA / 'dev/froyln/liteoptimizer/config/Option.java').read_text(encoding='utf-8')
    entries = re.findall(r'^\s+[A-Z0-9_]+\("([^"]+)",\s*[A-Z]+,\s*(true|false),', opt_text, re.MULTILINE)
    assert len(entries) >= 52, f'Expected all Option entries, found {len(entries)}'
    false_opts = [k for k, v in entries if v == 'false']
    assert not false_opts, f'Options still defaulting to false: {false_opts}'

    mixins = json.loads((RESOURCES / 'mixins.liteoptimizer.json').read_text(encoding='utf-8'))['mixins']
    expected_mixins = [
        'world.equipment_change_check.EntityLivingBaseMixin',
        'world.cramming_predicate_cache.EntitySelectorsMixin',
        'world.cramming_predicate_cache.ScoreboardMixin',
        'world.cramming_predicate_cache.EntityLivingBaseMixin',
        'world.falling_block_movement.EntityMixin',
        'world.blockpos_garbage.PooledMutableBlockPosMixin',
        'world.blockpos_garbage.WorldLightBlockPosMixin',
        'world.blockpos_garbage.EntityBlockPosMixin',
    ]
    for m in expected_mixins:
        assert m in mixins, f'Missing mixin registration: {m}'

    pages = (JAVA / 'me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java').read_text(encoding='utf-8')
    for enum_name, key in (
        ('EQUIPMENT_CHANGE_CHECK', 'equipment_change_check'),
        ('CRAMMING_PREDICATE_CACHE', 'cramming_predicate_cache'),
        ('FALLING_BLOCK_MOVEMENT', 'falling_block_movement'),
        ('BLOCKPOS_GARBAGE', 'blockpos_garbage'),
    ):
        assert f'Option.{enum_name}' in pages, f'Missing UI toggle for {enum_name}'
        for locale in ('en_us.lang', 'ru_ru.lang', 'zh_cn.lang'):
            lang_text = (RESOURCES / 'assets/sodium/lang' / locale).read_text(encoding='utf-8')
            assert f'liteoptimizer.options.{key}.name=' in lang_text, f'Missing {key}.name in {locale}'
            assert f'liteoptimizer.options.{key}.tooltip=' in lang_text, f'Missing {key}.tooltip in {locale}'
    print(f'PASS wiring & locales: {len(entries)}/{len(entries)} Option defaults true, 8 mixins, 4 UI toggles, 3 locales')


def main():
    deps = import_module('check-dependencies')
    java, javac = deps.jdk_commands()
    with tempfile.TemporaryDirectory(prefix='lite-pack5-') as tmp:
        scratch = Path(tmp)
        sources = [JAVA / (name.replace('.', '/') + '.java') for name in (
            f'{MOD}.world.EquipmentCheck',
            f'{MOD}.world.CrammingCollisionHelper',
            f'{MOD}.world.IHardHitboxChunk',
            f'{MOD}.world.FallingMovementHelper',
            f'{MOD}.world.IPooledBlockPos',
            f'{MOD}.world.ThreadLocalBlockPosPool',
        )]
        for name, decl in STUBS.items():
            path = scratch / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {name.rsplit(".", 1)[0]};\n{decl}\n', encoding='utf-8')
            sources.append(path)
        classes = scratch / 'classes'
        classes.mkdir()
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', classes, *sources], cwd=scratch, check=True)
        result = subprocess.run([java, '-cp', str(classes), 'check.Pack5Check'],
                                cwd=scratch, capture_output=True, text=True, timeout=30)
        print(result.stdout, end='')
        if result.stderr:
            print(result.stderr, end='')
        if result.returncode != 0:
            raise SystemExit(f'Pack5Check failed with exit {result.returncode}')
    check_wiring_and_locales()
    print('Pack 5 (Lithium I Completion Pack) checks passed')


if __name__ == '__main__':
    main()
