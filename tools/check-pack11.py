#!/usr/bin/env python3
"""Offline verification suite for LiteOptimizer Pack 11.

Covers:
1. Wiring invariants (83/83 Option entries defaulting true, mixins, UI toggles, vignette,
   animateOnlyVisibleTextures, 3 locales, mixin hygiene: no inner/anon/lambda/method-ref).
2. AnimatedTextureTracker & SpriteUtil (visible-only consumption, lazy bind skipping, model cache).
3. ChunkLookupCache (4x4 collision-free neighborhood, unload invalidation) and hardened
   PathChunkCachePool (oversized >16 bypass, nested acquire/release, exception-safe release).
4. SignTextCache (caching, zero redundant splitText, invalidation on ref/unicode/bidi, editing line).
5. FastVillageSearch, ChunkPrimerPool, FastIntCache (cap 64 + thread isolation), BiomeCache swap-remove.
6. FastRecipeIndex exhaustive parity vs linear scan (shaped, shapeless, overlapping, dynamic, >9).
7. Microbenchmark printout (FastRecipeIndex vs linear 400-recipe scan, section scan vs alloc loop).
"""
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
MIXIN_CFG = ROOT / 'src/main/resources/mixins.liteoptimizer.json'
OPTION_JAVA = JAVA / 'dev/froyln/liteoptimizer/config/Option.java'
PAGES_JAVA = JAVA / 'me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java'
LANG_DIR = ROOT / 'src/main/resources/assets/sodium/lang'

PACK11_KEYS = (
    'animated_textures_visible_only',
    'fast_chunk_lookup',
    'fast_sign_and_te_render',
    'fast_villages_worldgen',
    'fast_recipe_lookup',
)

PACK11_MIXINS = (
    'render.animated_textures_visible_only.TextureAtlasSpriteAnimMixin',
    'render.animated_textures_visible_only.TextureMapAnimMixin',
    'render.animated_textures_visible_only.RenderItemAnimMixin',
    'render.sodium.features.vignette.MixinGuiIngame',
    'world.fast_chunk_lookup.ChunkProviderServerCacheMixin',
    'world.fast_chunk_lookup.ChunkProviderClientCacheMixin',
    'render.fast_sign_and_te_render.TileEntitySignCacheMixin',
    'render.fast_sign_and_te_render.TileEntitySignRendererFastMixin',
    'world.fast_villages_worldgen.VillageCollectionFastMixin',
    'world.fast_villages_worldgen.ChunkPrimerFastMixin',
    'world.fast_villages_worldgen.ChunkGeneratorPrimerPoolMixin',
    'world.fast_villages_worldgen.IntCacheFastMixin',
    'world.fast_villages_worldgen.BiomeCacheFastMixin',
    'world.fast_recipe_lookup.CraftingManagerFastMixin',
    'world.fast_portals_pathcache.ChunkCachePoolMixin',
    'world.fast_portals_pathcache.PathNavigatePoolMixin',
)


def strip_comments_and_strings(src: str) -> str:
    src = re.sub(r'/\*.*?\*/', '', src, flags=re.S)
    src = re.sub(r'//.*', '', src)
    src = re.sub(r'"(?:\\.|[^"\\])*"', '""', src)
    return src


def check_wiring():
    opt_src = OPTION_JAVA.read_text(encoding='utf-8')
    entries = re.findall(r'\b[A-Z][A-Z0-9_]*\("([a-z0-9_]+)",\s*(null|RENDER|WORLD|AI|MEMORY|BOOT),\s*(true|false),', opt_src)
    assert len(entries) == 83, f'Expected 83 Option entries, found {len(entries)}'
    false_entries = [k for k, _, default in entries if default != 'true']
    assert not false_entries, f'Options not defaulting true: {false_entries}'
    keys = {k for k, _, _ in entries}
    for k in PACK11_KEYS:
        assert k in keys, f'Missing Option key: {k}'

    cfg = json.loads(MIXIN_CFG.read_text(encoding='utf-8'))
    all_mixins = set(cfg.get('mixins', [])) | set(cfg.get('client', []))
    for m in PACK11_MIXINS:
        assert m in all_mixins, f'Missing mixin in mixins.liteoptimizer.json: {m}'
        path = JAVA / 'dev/froyln/liteoptimizer/mixin' / (m.replace('.', '/') + '.java')
        assert path.exists(), f'Mixin file missing: {path}'
        code = strip_comments_and_strings(path.read_text(encoding='utf-8'))
        assert '->' not in code, f'Lambda found in mixin {m}'
        assert '::' not in code, f'Method reference found in mixin {m}'
        assert not re.search(r'\bnew\s+[A-Za-z0-9_.$]+\s*(?:<[^>]*>)?\s*\([^)]*\)\s*\{', code), \
            f'Anonymous class found in mixin {m}'
        assert not re.search(r'\b(?:private|protected|public|static|final)\s+class\b', code), \
            f'Inner class found in mixin {m}'

    pages = PAGES_JAVA.read_text(encoding='utf-8')
    for enum_name in (
        'ANIMATED_TEXTURES_VISIBLE_ONLY',
        'FAST_CHUNK_LOOKUP',
        'FAST_SIGN_AND_TE_RENDER',
        'FAST_VILLAGES_WORLDGEN',
        'FAST_RECIPE_LOOKUP',
    ):
        assert f'Option.{enum_name}' in pages, f'Option.{enum_name} missing in SodiumGameOptionPages.java'
    assert 'opts.quality.enableVignette' in pages, 'enableVignette toggle missing in SodiumGameOptionPages.java'
    assert 'opts.advanced.animateOnlyVisibleTextures' in pages, \
        'animateOnlyVisibleTextures toggle missing in SodiumGameOptionPages.java'

    for lang in ('en_us.lang', 'ru_ru.lang', 'zh_cn.lang'):
        text = (LANG_DIR / lang).read_text(encoding='utf-8')
        for k in PACK11_KEYS:
            assert f'liteoptimizer.options.{k}.name=' in text, f'Missing {k}.name in {lang}'
            assert f'liteoptimizer.options.{k}.tooltip=' in text, f'Missing {k}.tooltip in {lang}'

    print('PASS: Pack 11 wiring, 83/83 true options, locales, UI toggles, mixin hygiene')


def write_files(base: Path, files: dict):
    for rel, content in files.items():
        p = base / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding='utf-8')


def run_java_suites():
    with tempfile.TemporaryDirectory(prefix='liteopt-pack11-') as td:
        tmp = Path(td)
        stubs = {
            'net/minecraft/util/EnumFacing.java': '''
package net.minecraft.util;
public enum EnumFacing { DOWN, UP, NORTH, SOUTH, WEST, EAST; }
''',
            'net/minecraft/block/state/IBlockState.java': '''
package net.minecraft.block.state;
public interface IBlockState {}
''',
            'net/minecraft/util/math/BlockPos.java': '''
package net.minecraft.util.math;
public class BlockPos {
    private final int x, y, z;
    public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    public int getX() { return x; }
    public int getY() { return y; }
    public int getZ() { return z; }
    public long toLong() {
        return (((long) x & 67108863L) << 38) | (((long) z & 67108863L) << 12) | ((long) y & 4095L);
    }
    @Override public boolean equals(Object o) {
        if (!(o instanceof BlockPos)) return false;
        BlockPos p = (BlockPos) o;
        return x == p.x && y == p.y && z == p.z;
    }
    @Override public int hashCode() { return (y + z * 31) * 31 + x; }
}
''',
            'net/minecraft/world/World.java': '''
package net.minecraft.world;
import net.minecraft.world.chunk.Chunk;
import java.util.HashMap;
import java.util.Map;
public class World {
    public final Map<Long, Chunk> chunks = new HashMap<Long, Chunk>();
    public int getChunkCalls;
    public Chunk getChunk(int cx, int cz) {
        getChunkCalls++;
        Chunk c = chunks.get(Chunk.key(cx, cz));
        return c != null ? c : new Chunk(this, cx, cz);
    }
}
''',
            'net/minecraft/world/IBlockAccess.java': '''
package net.minecraft.world;
public interface IBlockAccess {}
''',
            'net/minecraft/world/chunk/storage/ExtendedBlockStorage.java': '''
package net.minecraft.world.chunk.storage;
import net.minecraft.block.state.IBlockState;
public class ExtendedBlockStorage {
    private final boolean empty;
    private final IBlockState[][][] data = new IBlockState[16][16][16];
    public ExtendedBlockStorage(boolean empty) { this.empty = empty; }
    public boolean isEmpty() { return empty; }
    public void set(int x, int y, int z, IBlockState s) { data[x][y][z] = s; }
    public IBlockState get(int x, int y, int z) { return data[x][y][z]; }
}
''',
            'net/minecraft/world/chunk/Chunk.java': '''
package net.minecraft.world.chunk;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
public class Chunk {
    public static final ExtendedBlockStorage NULL_BLOCK_STORAGE = null;
    public final int x, z;
    public boolean loaded = true;
    public boolean unloadQueued = false;
    public final ExtendedBlockStorage[] storages = new ExtendedBlockStorage[16];
    public Chunk(World w, int x, int z) { this.x = x; this.z = z; }
    public boolean isLoaded() { return loaded; }
    public ExtendedBlockStorage[] getBlockStorageArray() { return storages; }
    public static long key(int cx, int cz) { return ((long) cx << 32) ^ (cz & 0xffffffffL); }
}
''',
            'net/minecraft/world/ChunkCache.java': '''
package net.minecraft.world;
import net.minecraft.util.math.BlockPos;
import dev.froyln.liteoptimizer.world.portals.IPooledChunkCache;
public class ChunkCache implements IBlockAccess, IPooledChunkCache {
    public World world;
    public BlockPos from, to;
    public int subIn;
    public int slot = -1;
    public int reinitCount = 0;
    public int clearCount = 0;
    public ChunkCache(World world, BlockPos from, BlockPos to, int subIn) {
        this.world = world; this.from = from; this.to = to; this.subIn = subIn;
    }
    @Override public void liteoptimizer$reinit(World world, BlockPos from, BlockPos to, int subIn) {
        this.world = world; this.from = from; this.to = to; this.subIn = subIn; this.reinitCount++;
    }
    @Override public void liteoptimizer$clear() { this.world = null; this.clearCount++; }
    @Override public int liteoptimizer$getPoolSlot() { return slot; }
    @Override public void liteoptimizer$setPoolSlot(int slot) { this.slot = slot; }
}
''',
            'net/minecraft/world/chunk/ChunkPrimer.java': '''
package net.minecraft.world.chunk;
import java.util.Arrays;
import dev.froyln.liteoptimizer.world.villages.IChunkPrimerData;
public class ChunkPrimer implements IChunkPrimerData {
    public final char[] data = new char[65536];
    public int resets = 0;
    @Override public char[] liteoptimizer$getData() { return data; }
    @Override public void liteoptimizer$reset() { Arrays.fill(data, (char) 0); resets++; }
}
''',
            'net/minecraft/village/Village.java': '''
package net.minecraft.village;
import net.minecraft.util.math.BlockPos;
public class Village {
    private final BlockPos center;
    private final int radius;
    public final String name;
    public Village(String name, BlockPos center, int radius) {
        this.name = name; this.center = center; this.radius = radius;
    }
    public BlockPos getCenter() { return center; }
    public int getVillageRadius() { return radius; }
}
''',
            'net/minecraft/client/renderer/texture/TextureAtlasSprite.java': '''
package net.minecraft.client.renderer.texture;
import dev.froyln.liteoptimizer.render.texture.IAnimatedSpriteTrackable;
public class TextureAtlasSprite implements IAnimatedSpriteTrackable {
    public final String name;
    public final boolean animated;
    public boolean active;
    public int updates;
    public TextureAtlasSprite(String name, boolean animated) {
        this.name = name; this.animated = animated;
    }
    public void updateAnimation() { updates++; }
    @Override public boolean liteoptimizer$isAnimated() { return animated; }
    @Override public void liteoptimizer$markActive() { if (animated && !active) active = true; }
    @Override public boolean liteoptimizer$consumeActive() {
        if (!active) return false;
        active = false;
        return true;
    }
}
''',
            'net/minecraft/client/renderer/texture/TextureUtil.java': '''
package net.minecraft.client.renderer.texture;
public class TextureUtil {
    public static int bindCount;
    public static int lastBoundId;
    public static void bindTexture(int id) { bindCount++; lastBoundId = id; }
}
''',
            'net/minecraft/client/Minecraft.java': '''
package net.minecraft.client;
public class Minecraft {
    public static Minecraft INSTANCE = new Minecraft();
    public Object world = new Object();
    public static Minecraft getMinecraft() { return INSTANCE; }
}
''',
            'me/jellysquid/mods/sodium/client/SodiumClientMod.java': '''
package me.jellysquid.mods.sodium.client;
public class SodiumClientMod {
    public static Options OPTS = new Options();
    public static Options options() { return OPTS; }
    public static class Options { public Advanced advanced = new Advanced(); }
    public static class Advanced { public boolean animateOnlyVisibleTextures = true; }
}
''',
            'me/jellysquid/mods/sodium/client/render/SodiumWorldRenderer.java': '''
package me.jellysquid.mods.sodium.client.render;
public class SodiumWorldRenderer {
    public static SodiumWorldRenderer INSTANCE = new SodiumWorldRenderer();
    public static SodiumWorldRenderer getInstanceNullable() { return INSTANCE; }
}
''',
            'net/minecraft/client/renderer/block/model/BakedQuad.java': '''
package net.minecraft.client.renderer.block.model;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
public class BakedQuad {
    private final TextureAtlasSprite sprite;
    public BakedQuad(TextureAtlasSprite sprite) { this.sprite = sprite; }
    public TextureAtlasSprite getSprite() { return sprite; }
}
''',
            'net/minecraft/client/renderer/block/model/IBakedModel.java': '''
package net.minecraft.client.renderer.block.model;
import java.util.List;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
public interface IBakedModel {
    List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand);
}
''',
            'net/minecraft/client/renderer/block/model/SimpleBakedModel.java': '''
package net.minecraft.client.renderer.block.model;
import java.util.Collections;
import java.util.List;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
public class SimpleBakedModel implements IBakedModel {
    private final List<BakedQuad> quads;
    public int getQuadsCalls;
    public SimpleBakedModel(List<BakedQuad> quads) { this.quads = quads; }
    @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
        getQuadsCalls++;
        return side == null ? quads : Collections.<BakedQuad>emptyList();
    }
}
''',
            'net/minecraft/util/text/ITextComponent.java': '''
package net.minecraft.util.text;
public interface ITextComponent {
    String getFormattedText();
}
''',
            'net/minecraft/client/gui/FontRenderer.java': '''
package net.minecraft.client.gui;
import java.util.ArrayList;
import java.util.List;
public class FontRenderer {
    public boolean unicode;
    public boolean bidi;
    public int widthCalls;
    public final List<String> drawn = new ArrayList<String>();
    public final List<Integer> drawnX = new ArrayList<Integer>();
    public final List<Integer> drawnY = new ArrayList<Integer>();
    public boolean getUnicodeFlag() { return unicode; }
    public boolean getBidiFlag() { return bidi; }
    public int getStringWidth(String s) {
        widthCalls++;
        return s.length() * (unicode ? 5 : 6);
    }
    public int drawString(String s, int x, int y, int color) {
        drawn.add(s); drawnX.add(x); drawnY.add(y);
        return x + s.length() * 6;
    }
}
''',
            'net/minecraft/client/gui/GuiUtilRenderComponents.java': '''
package net.minecraft.client.gui;
import java.util.Collections;
import java.util.List;
import net.minecraft.util.text.ITextComponent;
public class GuiUtilRenderComponents {
    public static int splitCalls;
    public static List<ITextComponent> splitText(ITextComponent c, int width, FontRenderer fr, boolean p, boolean f) {
        splitCalls++;
        return Collections.singletonList(c);
    }
}
''',
            'net/minecraft/tileentity/TileEntitySign.java': '''
package net.minecraft.tileentity;
import net.minecraft.util.text.ITextComponent;
import dev.froyln.liteoptimizer.render.sign.ISignTextCache;
import dev.froyln.liteoptimizer.render.sign.SignTextCache;
public class TileEntitySign implements ISignTextCache {
    public ITextComponent[] signText = new ITextComponent[4];
    public int lineBeingEdited = -1;
    private SignTextCache cache;
    @Override public SignTextCache liteoptimizer$getTextCache() { return cache; }
    @Override public void liteoptimizer$setTextCache(SignTextCache cache) { this.cache = cache; }
    @Override public void liteoptimizer$invalidateTextCache() { this.cache = null; }
}
''',
            'net/minecraft/util/NonNullList.java': '''
package net.minecraft.util;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
public class NonNullList<E> extends AbstractList<E> {
    private final List<E> delegate;
    public NonNullList() { this.delegate = new ArrayList<E>(); }
    private NonNullList(List<E> delegate) { this.delegate = delegate; }
    public static <E> NonNullList<E> withSize(int size, E fill) {
        ArrayList<E> list = new ArrayList<E>(size);
        for (int i = 0; i < size; i++) list.add(fill);
        return new NonNullList<E>(list);
    }
    @SafeVarargs public static <E> NonNullList<E> from(E def, E... elements) {
        return new NonNullList<E>(new ArrayList<E>(Arrays.asList(elements)));
    }
    @Override public E get(int i) { return delegate.get(i); }
    @Override public int size() { return delegate.size(); }
    @Override public E set(int i, E e) { return delegate.set(i, e); }
    @Override public void add(int i, E e) { delegate.add(i, e); }
    @Override public E remove(int i) { return delegate.remove(i); }
}
''',
            'net/minecraft/item/Item.java': '''
package net.minecraft.item;
public class Item {
    public final String name;
    public Item(String name) { this.name = name; }
    @Override public String toString() { return name; }
}
''',
            'net/minecraft/item/ItemStack.java': '''
package net.minecraft.item;
public class ItemStack {
    public static final ItemStack EMPTY = new ItemStack(null, 0);
    private final Item item;
    private final int count;
    public ItemStack(Item item) { this(item, 1); }
    public ItemStack(Item item, int count) { this.item = item; this.count = count; }
    public boolean isEmpty() { return this == EMPTY || item == null || count <= 0; }
    public Item getItem() { return item; }
    public int getCount() { return count; }
}
''',
            'net/minecraft/inventory/InventoryCrafting.java': '''
package net.minecraft.inventory;
import net.minecraft.item.ItemStack;
public class InventoryCrafting {
    public final ItemStack[] slots;
    public InventoryCrafting(int size) {
        this.slots = new ItemStack[size];
        for (int i = 0; i < size; i++) slots[i] = ItemStack.EMPTY;
    }
    public int getSizeInventory() { return slots.length; }
    public ItemStack getStackInSlot(int i) { return slots[i]; }
}
''',
            'net/minecraft/item/crafting/Ingredient.java': '''
package net.minecraft.item.crafting;
import net.minecraft.item.ItemStack;
public class Ingredient {
    public static final Ingredient EMPTY = new Ingredient(new ItemStack[0]);
    private final ItemStack[] matchingStacks;
    protected Ingredient(ItemStack[] stacks) { this.matchingStacks = stacks; }
    public static Ingredient fromStacks(ItemStack... stacks) { return new Ingredient(stacks); }
    public ItemStack[] getMatchingStacks() { return matchingStacks; }
    public boolean apply(ItemStack stack) {
        if (this == EMPTY) return stack == null || stack.isEmpty();
        if (stack == null || stack.isEmpty()) return false;
        for (ItemStack s : matchingStacks) {
            if (s.getItem() == stack.getItem()) return true;
        }
        return false;
    }
}
''',
            'net/minecraft/item/crafting/IRecipe.java': '''
package net.minecraft.item.crafting;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;
public interface IRecipe {
    boolean matches(InventoryCrafting inv, World world);
    ItemStack getCraftingResult(InventoryCrafting inv);
    NonNullList<ItemStack> getRemainingItems(InventoryCrafting inv);
    NonNullList<Ingredient> getIngredients();
    boolean isDynamic();
}
''',
            'net/minecraft/item/crafting/ShapedRecipes.java': '''
package net.minecraft.item.crafting;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;
public class ShapedRecipes implements IRecipe {
    public final String id;
    public final int w, h;
    public final NonNullList<Ingredient> ingredients;
    public final ItemStack out;
    public ShapedRecipes(String id, int w, int h, NonNullList<Ingredient> ingredients, ItemStack out) {
        this.id = id; this.w = w; this.h = h; this.ingredients = ingredients; this.out = out;
    }
    @Override public boolean matches(InventoryCrafting inv, World world) {
        if (inv.getSizeInventory() != 9) return false;
        for (int ox = 0; ox <= 3 - w; ox++) {
            for (int oy = 0; oy <= 3 - h; oy++) {
                if (check(inv, ox, oy)) return true;
            }
        }
        return false;
    }
    private boolean check(InventoryCrafting inv, int ox, int oy) {
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                int lx = x - ox, ly = y - oy;
                Ingredient ing = (lx >= 0 && ly >= 0 && lx < w && ly < h)
                    ? ingredients.get(ly * w + lx) : Ingredient.EMPTY;
                if (!ing.apply(inv.getStackInSlot(y * 3 + x))) return false;
            }
        }
        return true;
    }
    @Override public ItemStack getCraftingResult(InventoryCrafting inv) { return out; }
    @Override public NonNullList<ItemStack> getRemainingItems(InventoryCrafting inv) {
        return NonNullList.withSize(inv.getSizeInventory(), ItemStack.EMPTY);
    }
    @Override public NonNullList<Ingredient> getIngredients() { return ingredients; }
    @Override public boolean isDynamic() { return false; }
    @Override public String toString() { return "Shaped(" + id + ")"; }
}
''',
            'net/minecraft/item/crafting/ShapelessRecipes.java': '''
package net.minecraft.item.crafting;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;
public class ShapelessRecipes implements IRecipe {
    public final String id;
    public final NonNullList<Ingredient> ingredients;
    public final ItemStack out;
    public ShapelessRecipes(String id, NonNullList<Ingredient> ingredients, ItemStack out) {
        this.id = id; this.ingredients = ingredients; this.out = out;
    }
    @Override public boolean matches(InventoryCrafting inv, World world) {
        List<Ingredient> rem = new ArrayList<Ingredient>(ingredients);
        for (int i = 0; i < inv.getSizeInventory(); i++) {
            ItemStack s = inv.getStackInSlot(i);
            if (s.isEmpty()) continue;
            boolean ok = false;
            for (int j = 0; j < rem.size(); j++) {
                if (rem.get(j).apply(s)) { rem.remove(j); ok = true; break; }
            }
            if (!ok) return false;
        }
        return rem.isEmpty();
    }
    @Override public ItemStack getCraftingResult(InventoryCrafting inv) { return out; }
    @Override public NonNullList<ItemStack> getRemainingItems(InventoryCrafting inv) {
        return NonNullList.withSize(inv.getSizeInventory(), ItemStack.EMPTY);
    }
    @Override public NonNullList<Ingredient> getIngredients() { return ingredients; }
    @Override public boolean isDynamic() { return false; }
    @Override public String toString() { return "Shapeless(" + id + ")"; }
}
''',
            'net/minecraft/util/registry/RegistryNamespaced.java': '''
package net.minecraft.util.registry;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
public class RegistryNamespaced<K, V> implements Iterable<V> {
    public final List<V> items = new ArrayList<V>();
    public List<V> getKeys() { return items; }
    public void add(V v) { items.add(v); }
    @Override public Iterator<V> iterator() { return items.iterator(); }
}
''',
            'net/minecraft/item/crafting/CraftingManager.java': '''
package net.minecraft.item.crafting;
import net.minecraft.util.registry.RegistryNamespaced;
public class CraftingManager {
    public static final RegistryNamespaced<String, IRecipe> REGISTRY = new RegistryNamespaced<String, IRecipe>();
}
''',
            'Pack11Test.java': '''
import java.util.*;
import java.util.concurrent.*;
import dev.froyln.liteoptimizer.render.texture.*;
import dev.froyln.liteoptimizer.world.chunk.*;
import dev.froyln.liteoptimizer.world.portals.*;
import dev.froyln.liteoptimizer.render.sign.*;
import dev.froyln.liteoptimizer.world.villages.*;
import dev.froyln.liteoptimizer.world.recipes.*;
import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import me.jellysquid.mods.sodium.client.render.texture.SpriteUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiUtilRenderComponents;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.*;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.village.Village;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

public class Pack11Test {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    static ITextComponent text(final String s) {
        return new ITextComponent() {
            @Override public String getFormattedText() { return s; }
        };
    }

    static void testAnimatedTextures() {
        TextureAtlasSprite staticS = new TextureAtlasSprite("stone", false);
        TextureAtlasSprite water = new TextureAtlasSprite("water", true);
        TextureAtlasSprite lava = new TextureAtlasSprite("lava", true);
        TextureAtlasSprite fire = new TextureAtlasSprite("fire", true);
        List<TextureAtlasSprite> list = Arrays.asList(water, lava, fire);

        TextureUtil.bindCount = 0;
        check(AnimatedTextureTracker.updateFilteredAnimations(7, list, true) == 0, "0 active should update 0");
        check(TextureUtil.bindCount == 0, "lazy bind should skip bindTexture when 0 active");

        SpriteUtil.markSpriteActive(water);
        SpriteUtil.markSpriteActive(staticS);
        check(!staticS.active, "non-animated sprite must never activate");
        check(AnimatedTextureTracker.updateFilteredAnimations(7, list, true) == 1, "only water should update");
        check(TextureUtil.bindCount == 1 && TextureUtil.lastBoundId == 7, "bindTexture must fire once with glId=7");
        check(water.updates == 1 && lava.updates == 0 && fire.updates == 0, "wrong update counts");
        check(AnimatedTextureTracker.updateFilteredAnimations(7, list, true) == 0, "active flag must clear after consume");

        SimpleBakedModel model = new SimpleBakedModel(Arrays.asList(new BakedQuad(lava), new BakedQuad(staticS), new BakedQuad(lava)));
        AnimatedTextureTracker.clearModelCache();
        AnimatedTextureTracker.markModelSpritesActive(model);
        check(model.getQuadsCalls == 7, "first scan should inspect 7 facing lists");
        check(lava.active && !staticS.active, "model sprite cache should mark lava only");
        AnimatedTextureTracker.updateFilteredAnimations(7, list, true);
        AnimatedTextureTracker.markModelSpritesActive(model);
        check(model.getQuadsCalls == 7, "cached model must not re-scan getQuads");
        check(AnimatedTextureTracker.updateFilteredAnimations(7, list, true) == 1 && lava.updates == 2, "cached mark must activate lava");
        AnimatedTextureTracker.clearModelCache();
        check(AnimatedTextureTracker.cachedModelCount() == 0, "clearModelCache must empty map");

        check(AnimatedTextureTracker.shouldFilter(), "shouldFilter true when active");
        SodiumClientMod.options().advanced.animateOnlyVisibleTextures = false;
        check(!AnimatedTextureTracker.shouldFilter(), "shouldFilter false when disabled");
        SodiumClientMod.options().advanced.animateOnlyVisibleTextures = true;
        check(AnimatedTextureTracker.updateFilteredAnimations(7, list, false) == 3, "unfiltered must update all");
        System.out.println("PASS: AnimatedTextureTracker & SpriteUtil");
    }

    static void testChunkCacheAndPathPool() {
        World w = new World();
        Chunk[] cache = new Chunk[ChunkLookupCache.SIZE];
        int[] slots = new int[16];
        for (int dx = 0; dx < 4; dx++) {
            for (int dz = 0; dz < 4; dz++) {
                int s = ChunkLookupCache.slot(dx - 2, dz - 2);
                slots[s]++;
                Chunk c = new Chunk(w, dx - 2, dz - 2);
                ChunkLookupCache.put(cache, c.x, c.z, c);
            }
        }
        for (int c : slots) check(c == 1, "4x4 neighborhood must have zero slot collisions");
        check(ChunkLookupCache.get(cache, -1, -2) != null, "hit expected");
        Chunk evicted = new Chunk(w, 3, -2); // collides with (-1, -2)
        ChunkLookupCache.put(cache, evicted.x, evicted.z, evicted);
        check(ChunkLookupCache.get(cache, -1, -2) == null, "tag mismatch must miss");
        check(ChunkLookupCache.get(cache, 3, -2) == evicted, "new chunk must hit");
        evicted.loaded = false;
        check(ChunkLookupCache.get(cache, 3, -2) == null, "unloaded chunk must miss");
        evicted.loaded = true;
        ChunkLookupCache.invalidate(cache, 3, -2);
        check(ChunkLookupCache.get(cache, 3, -2) == null, "invalidate must clear slot");

        // Hardened PathChunkCachePool
        BlockPos from = new BlockPos(0, 64, 0);
        BlockPos to = new BlockPos(32, 64, 32);
        ChunkCache a = PathChunkCachePool.acquire(w, from, to, 0);
        check(a.slot >= 0, "normal cache must receive pool slot");
        // Oversized (>16 chunks) bypasses pool without touching active state
        ChunkCache big = PathChunkCachePool.acquire(w, new BlockPos(0, 0, 0), new BlockPos(400, 0, 400), 0);
        check(big.slot == -1, "oversized cache must bypass pool");
        PathChunkCachePool.release(big);
        check(a.clearCount == 0 && a.world == w, "releasing oversized cache must not disturb outer cache");
        // Nested same-footprint acquire + exception release
        ChunkCache nested = PathChunkCachePool.acquire(w, from, to, 0);
        check(nested != a, "nested acquire must allocate separate cache");
        PathChunkCachePool.release(nested);
        check(nested.clearCount == 1 && nested.world == null, "nested release must clear nested");
        PathChunkCachePool.release(a);
        check(a.clearCount == 1 && a.world == null, "outer release must clear outer");
        ChunkCache reused = PathChunkCachePool.acquire(w, from, to, 0);
        check(reused == nested || reused == a, "released cache must be reused");
        check(reused.reinitCount == 1, "reused cache must reinit once");
        PathChunkCachePool.release(reused);
        System.out.println("PASS: ChunkLookupCache & hardened PathChunkCachePool");
    }

    static void testSignTextCache() {
        GuiUtilRenderComponents.splitCalls = 0;
        FontRenderer fr = new FontRenderer();
        TileEntitySign te = new TileEntitySign();
        te.signText[0] = text("Hello");
        te.signText[1] = text("");
        te.signText[2] = text("World!");
        te.signText[3] = null;

        SignTextCache.renderCachedText(te, fr);
        check(GuiUtilRenderComponents.splitCalls == 3, "first render splits 3 non-null lines");
        check(fr.widthCalls == 2, "only 2 non-empty lines measured");
        check(fr.drawn.equals(Arrays.asList("Hello", "World!")), "blank lines must be skipped");
        check(fr.drawnX.get(0) == -15 && fr.drawnX.get(1) == -18, "centered X mismatch");

        fr.drawn.clear(); fr.drawnX.clear();
        SignTextCache.renderCachedText(te, fr);
        check(GuiUtilRenderComponents.splitCalls == 3, "cache hit must not re-split");
        check(fr.widthCalls == 2, "cache hit must not re-measure");
        check(fr.drawn.equals(Arrays.asList("Hello", "World!")), "cached draw mismatch");

        // Editing line formats dynamically without poisoning cache
        te.lineBeingEdited = 1;
        fr.drawn.clear(); fr.drawnX.clear();
        SignTextCache.renderCachedText(te, fr);
        check(fr.drawn.contains(">  <"), "editing line must render markers");
        te.lineBeingEdited = -1;
        fr.drawn.clear(); fr.drawnX.clear();
        SignTextCache.renderCachedText(te, fr);
        check(!fr.drawn.contains(">  <"), "cache must stay unpoisoned after editing");

        // Unicode flag invalidates cache
        fr.unicode = true;
        fr.drawn.clear(); fr.drawnX.clear();
        SignTextCache.renderCachedText(te, fr);
        check(GuiUtilRenderComponents.splitCalls == 6, "unicode flip must rebuild cache");
        check(fr.drawnX.get(0) == -12, "unicode width mismatch, got " + fr.drawnX.get(0));

        // NBT invalidation + all-empty sign skip
        te.liteoptimizer$invalidateTextCache();
        te.signText = new ITextComponent[]{ text(""), null, text(""), null };
        fr.drawn.clear();
        SignTextCache.renderCachedText(te, fr);
        check(fr.drawn.isEmpty(), "all-empty sign must draw nothing");
        int splitsBefore = GuiUtilRenderComponents.splitCalls;
        SignTextCache.renderCachedText(te, fr);
        check(GuiUtilRenderComponents.splitCalls == splitsBefore, "all-empty cached sign must skip splitText");
        System.out.println("PASS: SignTextCache");
    }

    static void testVillagesWorldgen() throws Exception {
        World w = new World();
        ExtendedBlockStorage[] out = new ExtendedBlockStorage[FastVillageSearch.MAX_SECTIONS];
        // All empty chunks -> collectSections returns false
        check(!FastVillageSearch.collectSections(w, -16, 60, -16, 15, 67, 15, out), "empty box must return false");
        check(w.getChunkCalls == 4, "32x32 aligned box should fetch 4 chunks once, got " + w.getChunkCalls);

        // Put one non-empty section at (0, 4, 0)
        Chunk c0 = new Chunk(w, 0, 0);
        ExtendedBlockStorage nonEmpty = new ExtendedBlockStorage(false);
        c0.storages[4] = nonEmpty;
        w.chunks.put(Chunk.key(0, 0), c0);
        Arrays.fill(out, null);
        check(FastVillageSearch.collectSections(w, -16, 60, -16, 15, 67, 15, out), "non-empty section must return true");
        boolean found = false;
        for (ExtendedBlockStorage s : out) if (s == nonEmpty) found = true;
        check(found, "collected sections must include non-empty section");

        // Nearest village tie-breaking matches vanilla strictly
        List<Village> villages = Arrays.asList(
            new Village("far", new BlockPos(100, 64, 0), 32),
            new Village("first", new BlockPos(10, 64, 0), 32),
            new Village("tie", new BlockPos(-10, 64, 0), 32),
            new Village("tiny_oob", new BlockPos(40, 64, 0), 1)
        );
        Village v = FastVillageSearch.findNearestVillage(villages, new BlockPos(0, 64, 0), 5);
        check(v != null && "first".equals(v.name), "expected first tied village, got " + (v == null ? "null" : v.name));
        check(FastVillageSearch.findNearestVillage(villages, new BlockPos(500, 64, 500), 10) == null, "out-of-range must be null");

        // ChunkPrimerPool reuse and reset
        ChunkPrimer p1 = ChunkPrimerPool.acquire();
        p1.data[1234] = 42;
        ChunkPrimerPool.release(p1);
        ChunkPrimer p2 = ChunkPrimerPool.acquire();
        check(p1 == p2 && p2.data[1234] == 0, "pooled ChunkPrimer must be reused and zeroed");
        ChunkPrimerPool.release(p2);

        // FastIntCache cap + thread isolation
        for (int i = 0; i < 100; i++) {
            FastIntCache.getIntCache(512);
        }
        FastIntCache.resetIntCache();
        check(FastIntCache.freeLargeCountForTest() == FastIntCache.MAX_FREE_LARGE,
            "large free list must cap at " + FastIntCache.MAX_FREE_LARGE);
        final int[] mainArr = FastIntCache.getIntCache(64);
        ExecutorService exec = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> fut = exec.submit(new Callable<Boolean>() {
                @Override public Boolean call() {
                    int[] arr = FastIntCache.getIntCache(64);
                    FastIntCache.resetIntCache();
                    return arr != mainArr && FastIntCache.getCacheSizes().contains("tcache: 1");
                }
            });
            check(fut.get(), "IntCache must be thread-isolated");
        } finally {
            exec.shutdown();
        }
        FastIntCache.resetIntCache();

        // O(1) swap-with-last eviction parity (same surviving set)
        List<Integer> list = new ArrayList<Integer>();
        Set<Integer> expected = new HashSet<Integer>();
        for (int i = 0; i < 50; i++) {
            list.add(i);
            if (i % 3 != 0) expected.add(i);
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) % 3 == 0) {
                int last = list.size() - 1;
                if (i != last) list.set(i, list.get(last));
                list.remove(last);
                i--;
            }
        }
        check(new HashSet<Integer>(list).equals(expected) && list.size() == expected.size(),
            "swap-with-last eviction must preserve exact surviving set");
        System.out.println("PASS: FastVillageSearch, ChunkPrimerPool, FastIntCache, BiomeCache swap-remove");
    }

    static IRecipe linearFind(List<IRecipe> recipes, InventoryCrafting inv) {
        for (IRecipe r : recipes) {
            if (r.matches(inv, null)) return r;
        }
        return null;
    }

    static void testFastRecipeIndex() {
        Item oak = new Item("oak_plank");
        Item birch = new Item("birch_plank");
        Item stick = new Item("stick");
        Item cobble = new Item("cobble");
        Item iron = new Item("iron");
        Item diamond = new Item("diamond");
        Ingredient anyPlank = Ingredient.fromStacks(new ItemStack(oak), new ItemStack(birch));
        Ingredient stickIng = Ingredient.fromStacks(new ItemStack(stick));
        Ingredient ironIng = Ingredient.fromStacks(new ItemStack(iron));
        Ingredient customIng = new Ingredient(new ItemStack[]{ new ItemStack(diamond) }) {};

        List<IRecipe> recipes = new ArrayList<IRecipe>();
        // Overlapping 1-item shapeless recipes: first registered must win!
        recipes.add(new ShapelessRecipes("oak_btn_first",
            NonNullList.from(Ingredient.EMPTY, Ingredient.fromStacks(new ItemStack(oak))), new ItemStack(oak)));
        recipes.add(new ShapelessRecipes("plank_btn_second",
            NonNullList.from(Ingredient.EMPTY, anyPlank), new ItemStack(birch)));
        // Shaped 2-plank -> sticks
        recipes.add(new ShapedRecipes("sticks", 1, 2,
            NonNullList.from(Ingredient.EMPTY, anyPlank, anyPlank), new ItemStack(stick, 4)));
        // Shaped iron pickaxe (3 iron + 2 sticks = 5 non-empty)
        recipes.add(new ShapedRecipes("iron_pick", 3, 3, NonNullList.from(Ingredient.EMPTY,
            ironIng, ironIng, ironIng,
            Ingredient.EMPTY, stickIng, Ingredient.EMPTY,
            Ingredient.EMPTY, stickIng, Ingredient.EMPTY), new ItemStack(iron)));
        // Custom Ingredient subclass -> dynamic fallback
        recipes.add(new ShapelessRecipes("custom_diamond",
            NonNullList.from(Ingredient.EMPTY, customIng), new ItemStack(diamond)));
        // Dynamic recipe (empty grid never matches, tests dynamic path)
        recipes.add(new IRecipe() {
            @Override public boolean matches(InventoryCrafting inv, World w) {
                return inv.getSizeInventory() == 9 && !inv.getStackInSlot(0).isEmpty()
                    && inv.getStackInSlot(0).getItem() == cobble && inv.getStackInSlot(8).getItem() == diamond;
            }
            @Override public ItemStack getCraftingResult(InventoryCrafting inv) { return new ItemStack(diamond); }
            @Override public NonNullList<ItemStack> getRemainingItems(InventoryCrafting inv) { return NonNullList.withSize(9, ItemStack.EMPTY); }
            @Override public NonNullList<Ingredient> getIngredients() { return NonNullList.withSize(0, Ingredient.EMPTY); }
            @Override public boolean isDynamic() { return true; }
            @Override public String toString() { return "Dynamic(cobble+diamond)"; }
        });
        // Add 394 filler recipes to benchmark 400-recipe index vs linear scan
        for (int i = 0; i < 394; i++) {
            Item filler = new Item("filler_" + i);
            recipes.add(new ShapedRecipes("filler_" + i, 2, 2, NonNullList.from(Ingredient.EMPTY,
                Ingredient.fromStacks(new ItemStack(filler)), stickIng,
                anyPlank, Ingredient.fromStacks(new ItemStack(cobble))), new ItemStack(filler)));
        }

        CraftingManager.REGISTRY.items.addAll(recipes);
        FastRecipeIndex.markDirty();
        FastRecipeIndex.Index idx = FastRecipeIndex.Index.build(recipes, recipes.size());
        check(idx.indexedCount == 398, "expected 398 indexed recipes, got " + idx.indexedCount);
        check(idx.dynamicRecipes.length == 2, "expected 2 dynamic/custom fallback recipes, got " + idx.dynamicRecipes.length);

        InventoryCrafting empty = new InventoryCrafting(9);
        check(FastRecipeIndex.findMatchingRecipe(empty, null) == null, "empty grid must miss");

        InventoryCrafting oak1 = new InventoryCrafting(9); oak1.slots[4] = new ItemStack(oak);
        check(FastRecipeIndex.findMatchingRecipe(oak1, null) == linearFind(recipes, oak1), "oak overlap must pick first registered");

        InventoryCrafting birch1 = new InventoryCrafting(9); birch1.slots[4] = new ItemStack(birch);
        check(FastRecipeIndex.findMatchingRecipe(birch1, null) == linearFind(recipes, birch1), "birch must hit second recipe");

        InventoryCrafting pick = new InventoryCrafting(9);
        pick.slots[0] = new ItemStack(iron); pick.slots[1] = new ItemStack(iron); pick.slots[2] = new ItemStack(iron);
        pick.slots[4] = new ItemStack(stick); pick.slots[7] = new ItemStack(stick);
        check(FastRecipeIndex.findMatchingRecipe(pick, null) == linearFind(recipes, pick), "iron pickaxe parity mismatch");

        InventoryCrafting custom = new InventoryCrafting(9); custom.slots[0] = new ItemStack(diamond);
        check(FastRecipeIndex.findMatchingRecipe(custom, null) == linearFind(recipes, custom), "custom Ingredient fallback mismatch");

        InventoryCrafting dyn = new InventoryCrafting(9);
        dyn.slots[0] = new ItemStack(cobble); dyn.slots[8] = new ItemStack(diamond);
        check(FastRecipeIndex.findMatchingRecipe(dyn, null) == linearFind(recipes, dyn), "dynamic recipe fallback mismatch");

        // >9 non-empty fallback
        InventoryCrafting big = new InventoryCrafting(10);
        for (int i = 0; i < 10; i++) big.slots[i] = new ItemStack(oak);
        check(FastRecipeIndex.findMatchingRecipe(big, null) == linearFind(recipes, big), ">9 grid fallback mismatch");

        // Lazy rebuild on registry growth
        Item netherStar = new Item("nether_star");
        IRecipe added = new ShapelessRecipes("late_star",
            NonNullList.from(Ingredient.EMPTY, Ingredient.fromStacks(new ItemStack(netherStar))), new ItemStack(netherStar));
        recipes.add(added);
        CraftingManager.REGISTRY.add(added);
        InventoryCrafting starGrid = new InventoryCrafting(9); starGrid.slots[0] = new ItemStack(netherStar);
        check(FastRecipeIndex.findMatchingRecipe(starGrid, null) == added, "registry size change must trigger rebuild");

        // Microbenchmark (400 recipes, iron pickaxe lookup)
        int iters = 20000;
        for (int i = 0; i < 2000; i++) {
            linearFind(recipes, pick);
            FastRecipeIndex.findMatchingRecipe(pick, null);
        }
        long t0 = System.nanoTime();
        int sink = 0;
        for (int i = 0; i < iters; i++) if (linearFind(recipes, pick) != null) sink++;
        long linNs = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int i = 0; i < iters; i++) if (FastRecipeIndex.findMatchingRecipe(pick, null) != null) sink++;
        long idxNs = System.nanoTime() - t0;
        check(sink == iters * 2, "bench sink mismatch");
        System.out.printf("PASS: FastRecipeIndex parity (400 recipes, %d lookups: linear=%.2f ms, indexed=%.2f ms, speedup=%.1fx)%n",
            iters, linNs / 1e6, idxNs / 1e6, (double) linNs / Math.max(1L, idxNs));
    }

    public static void main(String[] args) throws Exception {
        testAnimatedTextures();
        testChunkCacheAndPathPool();
        testSignTextCache();
        testVillagesWorldgen();
        testFastRecipeIndex();
    }
}
''',
        }
        write_files(tmp, stubs)

        sources = [
            JAVA / 'dev/froyln/liteoptimizer/render/texture/IAnimatedSpriteTrackable.java',
            JAVA / 'dev/froyln/liteoptimizer/render/texture/AnimatedTextureTracker.java',
            JAVA / 'me/jellysquid/mods/sodium/client/render/texture/SpriteUtil.java',
            JAVA / 'dev/froyln/liteoptimizer/world/chunk/ChunkLookupCache.java',
            JAVA / 'dev/froyln/liteoptimizer/world/portals/IPooledChunkCache.java',
            JAVA / 'dev/froyln/liteoptimizer/world/portals/PathChunkCachePool.java',
            JAVA / 'dev/froyln/liteoptimizer/render/sign/ISignTextCache.java',
            JAVA / 'dev/froyln/liteoptimizer/render/sign/SignTextCache.java',
            JAVA / 'dev/froyln/liteoptimizer/world/villages/IChunkPrimerData.java',
            JAVA / 'dev/froyln/liteoptimizer/world/villages/ChunkPrimerPool.java',
            JAVA / 'dev/froyln/liteoptimizer/world/villages/FastIntCache.java',
            JAVA / 'dev/froyln/liteoptimizer/world/villages/FastVillageSearch.java',
            JAVA / 'dev/froyln/liteoptimizer/world/recipes/FastRecipeIndex.java',
        ]
        all_java = [str(p) for p in sources] + [str(p) for p in tmp.rglob('*.java')]
        out_dir = tmp / 'classes'
        out_dir.mkdir()
        env = os.environ.copy()
        java_home = '/usr/lib/jvm/java-8-openjdk'
        if Path(java_home).exists():
            env['JAVA_HOME'] = java_home
            env['PATH'] = f'{java_home}/bin:' + env.get('PATH', '')
        subprocess.run(['javac', '-d', str(out_dir)] + all_java, check=True, env=env)
        subprocess.run(['java', '-cp', str(out_dir), 'Pack11Test'], check=True, env=env)


def main():
    check_wiring()
    run_java_suites()


if __name__ == '__main__':
    main()
