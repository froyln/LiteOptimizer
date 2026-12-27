package dev.froyln.liteoptimizer.world.recipes;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.util.NonNullList;
import net.minecraft.world.World;

/**
 * Indexes standard {@link ShapedRecipes} and {@link ShapelessRecipes} by non-empty ingredient
 * count (1..9) and the rarest single ingredient's distinct {@link Item}s while preserving exact
 * {@link CraftingManager#REGISTRY} iteration order.
 */
public final class FastRecipeIndex {
    private static final RecipeEntry[] EMPTY_ENTRIES = new RecipeEntry[0];
    private static volatile Index cachedIndex;
    private static volatile boolean dirty = true;

    private FastRecipeIndex() {
    }

    public static void markDirty() {
        dirty = true;
    }

    public static IRecipe findMatchingRecipe(InventoryCrafting inv, World world) {
        Index index = getIndex();
        return index.findMatchingRecipe(inv, world, CraftingManager.REGISTRY);
    }

    public static ItemStack findMatchingResult(InventoryCrafting inv, World world) {
        IRecipe recipe = findMatchingRecipe(inv, world);
        return recipe == null ? ItemStack.EMPTY : recipe.getCraftingResult(inv);
    }

    public static NonNullList<ItemStack> getRemainingItems(InventoryCrafting inv, World world) {
        IRecipe recipe = findMatchingRecipe(inv, world);
        if (recipe != null) {
            return recipe.getRemainingItems(inv);
        }
        int size = inv.getSizeInventory();
        NonNullList<ItemStack> list = NonNullList.withSize(size, ItemStack.EMPTY);
        for (int i = 0; i < size; i++) {
            list.set(i, inv.getStackInSlot(i));
        }
        return list;
    }

    private static Index getIndex() {
        int currentSize = CraftingManager.REGISTRY.getKeys().size();
        Index idx = cachedIndex;
        if (!dirty && idx != null && idx.registrySize == currentSize) {
            return idx;
        }
        synchronized (FastRecipeIndex.class) {
            currentSize = CraftingManager.REGISTRY.getKeys().size();
            idx = cachedIndex;
            if (!dirty && idx != null && idx.registrySize == currentSize) {
                return idx;
            }
            idx = Index.build(CraftingManager.REGISTRY, currentSize);
            cachedIndex = idx;
            dirty = false;
            return idx;
        }
    }

    public static final class RecipeEntry {
        public final int order;
        public final IRecipe recipe;

        public RecipeEntry(int order, IRecipe recipe) {
            this.order = order;
            this.recipe = recipe;
        }
    }

    /** Immutable recipe index snapshot, also directly testable without Minecraft's global registry. */
    public static final class Index {
        public final int registrySize;
        public final IdentityHashMap<Item, RecipeEntry[]>[] byCountAndItem;
        public final RecipeEntry[] dynamicRecipes;
        public final int indexedCount;

        private Index(
            int registrySize,
            IdentityHashMap<Item, RecipeEntry[]>[] byCountAndItem,
            RecipeEntry[] dynamicRecipes,
            int indexedCount
        ) {
            this.registrySize = registrySize;
            this.byCountAndItem = byCountAndItem;
            this.dynamicRecipes = dynamicRecipes;
            this.indexedCount = indexedCount;
        }

        @SuppressWarnings("unchecked")
        public static Index build(Iterable<IRecipe> recipes, int expectedSize) {
            IdentityHashMap<Item, List<RecipeEntry>>[] builders = new IdentityHashMap[10];
            for (int c = 1; c <= 9; c++) {
                builders[c] = new IdentityHashMap<Item, List<RecipeEntry>>();
            }
            List<RecipeEntry> dynamic = new ArrayList<RecipeEntry>();
            int order = 0;
            int indexed = 0;

            for (IRecipe recipe : recipes) {
                RecipeEntry entry = new RecipeEntry(order++, recipe);
                if (!tryIndex(recipe, entry, builders)) {
                    dynamic.add(entry);
                } else {
                    indexed++;
                }
            }

            IdentityHashMap<Item, RecipeEntry[]>[] frozen = new IdentityHashMap[10];
            for (int c = 1; c <= 9; c++) {
                IdentityHashMap<Item, RecipeEntry[]> map = new IdentityHashMap<Item, RecipeEntry[]>(builders[c].size());
                for (Map.Entry<Item, List<RecipeEntry>> e : builders[c].entrySet()) {
                    List<RecipeEntry> list = e.getValue();
                    map.put(e.getKey(), list.toArray(new RecipeEntry[list.size()]));
                }
                frozen[c] = map;
            }
            RecipeEntry[] dynamicArr = dynamic.isEmpty()
                ? EMPTY_ENTRIES
                : dynamic.toArray(new RecipeEntry[dynamic.size()]);
            return new Index(expectedSize >= 0 ? expectedSize : order, frozen, dynamicArr, indexed);
        }

        private static boolean tryIndex(
            IRecipe recipe,
            RecipeEntry entry,
            IdentityHashMap<Item, List<RecipeEntry>>[] builders
        ) {
            if (recipe == null || recipe.isDynamic()) {
                return false;
            }
            Class<?> cls = recipe.getClass();
            boolean isShapeless = (cls == ShapelessRecipes.class);
            if (cls != ShapedRecipes.class && !isShapeless) {
                return false;
            }
            NonNullList<Ingredient> ingredients = recipe.getIngredients();
            if (ingredients == null || ingredients.isEmpty()) {
                return false;
            }

            int nonEmptyCount = 0;
            Item[] bestItems = null;
            int bestItemCount = Integer.MAX_VALUE;

            for (int i = 0, n = ingredients.size(); i < n; i++) {
                Ingredient ing = ingredients.get(i);
                if (ing == null || ing == Ingredient.EMPTY) {
                    if (isShapeless) {
                        return false;
                    }
                    continue;
                }
                nonEmptyCount++;
                if (nonEmptyCount > 9) {
                    return false;
                }
                if (ing.getClass() != Ingredient.class) {
                    continue;
                }
                ItemStack[] stacks = ing.getMatchingStacks();
                if (stacks == null || stacks.length == 0) {
                    continue;
                }
                Item[] distinct = collectDistinctItems(stacks);
                if (distinct != null && distinct.length < bestItemCount) {
                    bestItems = distinct;
                    bestItemCount = distinct.length;
                }
            }

            if (nonEmptyCount < 1 || nonEmptyCount > 9 || bestItems == null) {
                return false;
            }
            IdentityHashMap<Item, List<RecipeEntry>> countMap = builders[nonEmptyCount];
            for (int i = 0; i < bestItems.length; i++) {
                Item item = bestItems[i];
                List<RecipeEntry> bucket = countMap.get(item);
                if (bucket == null) {
                    bucket = new ArrayList<RecipeEntry>(4);
                    countMap.put(item, bucket);
                }
                bucket.add(entry);
            }
            return true;
        }

        private static Item[] collectDistinctItems(ItemStack[] stacks) {
            List<Item> distinct = new ArrayList<Item>(stacks.length);
            for (int i = 0; i < stacks.length; i++) {
                ItemStack stack = stacks[i];
                if (stack == null || stack.isEmpty()) {
                    return null;
                }
                Item item = stack.getItem();
                if (!containsIdentity(distinct, item)) {
                    distinct.add(item);
                }
            }
            return distinct.isEmpty() ? null : distinct.toArray(new Item[distinct.size()]);
        }

        private static boolean containsIdentity(List<Item> items, Item target) {
            for (int i = 0, n = items.size(); i < n; i++) {
                if (items.get(i) == target) {
                    return true;
                }
            }
            return false;
        }

        public IRecipe findMatchingRecipe(InventoryCrafting inv, World world, Iterable<IRecipe> fallbackAll) {
            int size = inv.getSizeInventory();
            int nonEmpty = 0;
            Item[] distinctItems = new Item[9];
            int distinctCount = 0;

            for (int i = 0; i < size; i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack == null || stack.isEmpty()) {
                    continue;
                }
                nonEmpty++;
                if (nonEmpty > 9) {
                    for (IRecipe recipe : fallbackAll) {
                        if (recipe.matches(inv, world)) {
                            return recipe;
                        }
                    }
                    return null;
                }
                Item item = stack.getItem();
                boolean seen = false;
                for (int j = 0; j < distinctCount; j++) {
                    if (distinctItems[j] == item) {
                        seen = true;
                        break;
                    }
                }
                if (!seen) {
                    distinctItems[distinctCount++] = item;
                }
            }

            if (nonEmpty == 0) {
                for (int i = 0; i < this.dynamicRecipes.length; i++) {
                    IRecipe r = this.dynamicRecipes[i].recipe;
                    if (r.matches(inv, world)) {
                        return r;
                    }
                }
                return null;
            }

            int bestOrder = Integer.MAX_VALUE;
            IRecipe best = null;
            IdentityHashMap<Item, RecipeEntry[]> countMap = this.byCountAndItem[nonEmpty];
            for (int i = 0; i < distinctCount; i++) {
                RecipeEntry[] bucket = countMap.get(distinctItems[i]);
                if (bucket == null) {
                    continue;
                }
                for (int j = 0; j < bucket.length; j++) {
                    RecipeEntry entry = bucket[j];
                    if (entry.order >= bestOrder) {
                        break;
                    }
                    if (entry.recipe.matches(inv, world)) {
                        bestOrder = entry.order;
                        best = entry.recipe;
                        break;
                    }
                }
            }
            for (int i = 0; i < this.dynamicRecipes.length; i++) {
                RecipeEntry entry = this.dynamicRecipes[i];
                if (entry.order >= bestOrder) {
                    break;
                }
                if (entry.recipe.matches(inv, world)) {
                    best = entry.recipe;
                    break;
                }
            }
            return best;
        }
    }
}
