#!/usr/bin/env python3
"""Compile and exercise the real furnace mixin hooks on a headless Java 8 stub."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[1] / 'src/main/java/dev/froyln/liteoptimizer'
MIXIN = ROOT / 'mixin/world/furnace_recipe_cache/FurnaceRecipesMixin.java'
MEMO = ROOT / 'world/FurnaceRecipeMemo.java'

STUBS = {
    'net.minecraft.item.Item': 'public class Item {}',
    'net.minecraft.item.ItemStack': '''public class ItemStack {
        public static final ItemStack EMPTY = new ItemStack(null, 0);
        private final Item item;
        private final int metadata;
        public ItemStack(Item item, int metadata) { this.item = item; this.metadata = metadata; }
        public Item getItem() { return item; }
        public int getMetadata() { return metadata; }
        public boolean isEmpty() { return item == null; }
    }''',
    'net.minecraft.item.crafting.FurnaceRecipes': 'public class FurnaceRecipes {}',
    'org.spongepowered.asm.mixin.Mixin': 'public @interface Mixin { Class<?>[] value(); }',
    'org.spongepowered.asm.mixin.Shadow': 'public @interface Shadow {}',
    'org.spongepowered.asm.mixin.Final': 'public @interface Final {}',
    'org.spongepowered.asm.mixin.Mutable': 'public @interface Mutable {}',
    'org.spongepowered.asm.mixin.injection.At': 'public @interface At { String value(); }',
    'org.spongepowered.asm.mixin.injection.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject {
            String method(); At at(); boolean cancellable() default false;
        }''',
    'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': '''
        public class CallbackInfo {}''',
    'org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable': '''
        public class CallbackInfoReturnable<T> extends CallbackInfo {
            private T value;
            private boolean cancelled;
            public CallbackInfoReturnable(T value) { this.value = value; }
            public void setReturnValue(T value) { this.value = value; cancelled = true; }
            public T getReturnValue() { return value; }
            public boolean isCancelled() { return cancelled; }
        }''',
    # Required only to run the check on the pre-fix mixin; use Java collections in the stub.
    'it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap': '''
        public class Int2ObjectOpenHashMap<T> extends java.util.HashMap<Integer, T> {}''',
}

CHECK = r'''
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.item.*;
import dev.froyln.liteoptimizer.mixin.world.furnace_recipe_cache.FurnaceRecipesMixin;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.*;

public final class FurnaceRecipeMemoCheck {
    static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    // Model vanilla calls around the actual injected hooks, without loading Mixin or the game.
    static final class Recipes extends FurnaceRecipesMixin {
        private final Map<ItemStack, ItemStack> vanilla = new LinkedHashMap<>();
        private final Field field;

        Recipes(ItemStack key, ItemStack result) throws Exception {
            vanilla.put(key, result);
            Field shadow;
            try {
                shadow = FurnaceRecipesMixin.class.getDeclaredField("smeltingList");
                shadow.setAccessible(true);
                shadow.set(this, vanilla);
            } catch (NoSuchFieldException baseline) {
                shadow = null;
            }
            field = shadow;
            hook("<init>", "RETURN", new CallbackInfo());
        }

        @SuppressWarnings("unchecked")
        private Map<ItemStack, ItemStack> backing() throws Exception {
            return field == null ? vanilla : (Map<ItemStack, ItemStack>) field.get(this);
        }

        private void hook(String target, String at, Object... args) throws Exception {
            for (Method method : FurnaceRecipesMixin.class.getDeclaredMethods()) {
                Inject inject = method.getAnnotation(Inject.class);
                if (inject != null && inject.method().equals(target) && inject.at().value().equals(at)) {
                    method.setAccessible(true);
                    method.invoke(this, args);
                }
            }
        }

        Map<ItemStack, ItemStack> getSmeltingList() throws Exception {
            hook("getSmeltingList", "HEAD", new CallbackInfoReturnable<Map<ItemStack, ItemStack>>(null));
            CallbackInfoReturnable<Map<ItemStack, ItemStack>> result = new CallbackInfoReturnable<>(backing());
            hook("getSmeltingList", "RETURN", result);
            return result.getReturnValue();
        }

        void addSmeltingRecipe(ItemStack key, ItemStack result) throws Exception {
            hook("addSmeltingRecipe", "HEAD", new CallbackInfo());
            backing().put(key, result);
            hook("addSmeltingRecipe", "RETURN", new CallbackInfo());
        }

        ItemStack getSmeltingResult(ItemStack input) throws Exception {
            CallbackInfoReturnable<ItemStack> hit = new CallbackInfoReturnable<>(null);
            hook("getSmeltingResult", "HEAD", input, hit);
            if (hit.isCancelled()) return hit.getReturnValue();
            ItemStack result = ItemStack.EMPTY;
            for (Map.Entry<ItemStack, ItemStack> entry : backing().entrySet()) {
                ItemStack key = entry.getKey();
                if (key.getItem() == input.getItem()
                        && (key.getMetadata() == 32767 || key.getMetadata() == input.getMetadata())) {
                    result = entry.getValue();
                    break;
                }
            }
            CallbackInfoReturnable<ItemStack> returned = new CallbackInfoReturnable<>(result);
            hook("getSmeltingResult", "RETURN", input, returned);
            return returned.getReturnValue();
        }
    }

    static final class Probe extends ItemStack {
        final AtomicInteger scans = new AtomicInteger();
        final CountDownLatch scanned = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        final boolean blockClient;

        Probe(Item item, int meta, boolean blockClient) {
            super(item, meta);
            this.blockClient = blockClient;
        }

        @Override public Item getItem() {
            Item item = super.getItem();
            scans.incrementAndGet();
            if (blockClient && Thread.currentThread().getName().equals("client") && scanned.getCount() > 0) {
                scanned.countDown();
                await(resume, "client scan was not released");
            }
            return item;
        }
    }

    static void await(CountDownLatch latch, String error) {
        try {
            require(latch.await(3, TimeUnit.SECONDS), error);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    static ItemStack output() { return new ItemStack(new Item(), 0); }

    static void startup() throws Exception {
        Item item = new Item();
        Probe key = new Probe(item, 0, false);
        ItemStack output = output();
        Recipes recipes = new Recipes(key, output);
        Map<ItemStack, ItemStack> exposed = recipes.getSmeltingList();
        require(exposed.values().iterator().next() == output, "startup could not read recipe outputs");
        require(recipes.getSmeltingResult(new ItemStack(item, 0)) == output, "positive lookup");
        require(recipes.getSmeltingResult(new ItemStack(item, 0)) == output, "positive lookup repeat");
        require(key.scans.get() == 1, "positive result did not hit the memo after startup exposure");
        int before = key.scans.get();
        Item missing = new Item();
        require(recipes.getSmeltingResult(new ItemStack(missing, 0)) == ItemStack.EMPTY, "negative lookup");
        require(recipes.getSmeltingResult(new ItemStack(missing, 0)) == ItemStack.EMPTY, "negative lookup repeat");
        require(key.scans.get() == before + 1, "negative result did not hit the memo after startup exposure");
    }

    static void retained() throws Exception {
        ItemStack key = new ItemStack(new Item(), 0), old = output(), replacement = output();
        Recipes recipes = new Recipes(key, old);
        Map<ItemStack, ItemStack> retained = recipes.getSmeltingList();
        require(retained == recipes.getSmeltingList(), "lookup must expose the same live map");
        require(recipes.getSmeltingResult(key) == old, "old recipe missing");
        require(retained.put(key, replacement) == old && retained.size() == 1, "same-size map replacement failed");
        require(recipes.getSmeltingResult(key) == replacement, "same-size replacement returned stale output");
        Map.Entry<ItemStack, ItemStack> entry = retained.entrySet().iterator().next();
        require(entry.setValue(old) == replacement, "entry mutation did not return old value");
        require(recipes.getSmeltingResult(key) == old, "entry setValue returned stale output");
        Iterator<ItemStack> outputs = retained.values().iterator();
        require(outputs.next() == old, "values view is not live");
        outputs.remove();
        require(recipes.getSmeltingResult(key) == ItemStack.EMPTY, "removed recipe still cached");
        require(retained.computeIfAbsent(key, ignored -> replacement) == replacement, "compute failed");
        require(recipes.getSmeltingResult(key) == replacement, "negative result still cached");
        retained.clear();
        require(recipes.getSmeltingResult(key) == ItemStack.EMPTY, "cleared recipe still cached");
    }

    static void race(boolean formerlyMissing) throws Exception {
        Item item = new Item();
        Probe key = new Probe(item, 0, true);
        ItemStack input = new ItemStack(item, formerlyMissing ? 1 : 0);
        ItemStack old = output(), replacement = output();
        Recipes recipes = new Recipes(key, old);
        ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "client"));
        ExecutorService server = Executors.newSingleThreadExecutor(r -> new Thread(r, "server"));
        try {
            Future<ItemStack> client = worker.submit(() -> recipes.getSmeltingResult(input));
            await(key.scanned, "client did not reach the uncached scan");
            server.submit(() -> {
                if (!formerlyMissing) recipes.backing().remove(key);
                recipes.addSmeltingRecipe(new ItemStack(item, input.getMetadata()), replacement);
                return null;
            }).get(3, TimeUnit.SECONDS);
            key.resume.countDown();
            ItemStack clientResult = client.get(3, TimeUnit.SECONDS);
            require(server.submit(() -> recipes.getSmeltingResult(input)).get(3, TimeUnit.SECONDS) == replacement,
                    formerlyMissing ? "client republished an invalidated negative result"
                                    : "client republished an invalidated positive result");
            require(clientResult == replacement, "client did not retry an invalidated lookup");
        } finally {
            key.resume.countDown();
            worker.shutdownNow();
            server.shutdownNow();
        }
    }

    static void parity() throws Exception {
        Item item = new Item();
        ItemStack key = new ItemStack(item, 32767), wildcard = output();
        Recipes recipes = new Recipes(key, wildcard);
        recipes.addSmeltingRecipe(new ItemStack(item, 1), output());
        require(recipes.getSmeltingResult(new ItemStack(item, 1)) == wildcard, "first wildcard match changed");
        require(recipes.getSmeltingResult(new ItemStack(item, 2)) == wildcard, "wildcard did not match");
        require(recipes.getSmeltingResult(new ItemStack(new Item(), 1)) == ItemStack.EMPTY,
                "unregistered item was not empty");
    }

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "startup": startup(); break;
            case "retained": retained(); break;
            case "positive-race": race(false); break;
            case "negative-race": race(true); break;
            case "parity": parity(); break;
            default: throw new AssertionError(args[0]);
        }
        System.out.println(args[0] + " passed");
    }
}
'''


def jdk_command(command):
    home = os.environ.get('JAVA_HOME')
    executable = str(Path(home) / 'bin' / command) if home else command
    resolved = shutil.which(executable)
    if not resolved:
        raise SystemExit(f'{executable} not found; set JAVA_HOME to a Java 8 JDK')
    return resolved


def main():
    java, javac = (jdk_command(command) for command in ('java', 'javac'))
    version = subprocess.check_output([javac, '-version'], stderr=subprocess.STDOUT, text=True, timeout=10)
    if not version.startswith('javac 1.8.'):
        raise SystemExit(f'Java 8 JDK required, found {version.strip()}; set JAVA_HOME')
    with tempfile.TemporaryDirectory(prefix='furnace-recipe-memo-') as directory:
        scratch = Path(directory)
        sources = [MIXIN] + ([MEMO] if MEMO.exists() else [])
        for name, content in STUBS.items():
            package, _, _ = name.rpartition('.')
            path = scratch / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {package};\n{content}', encoding='utf-8')
            sources.append(path)
        harness = scratch / 'FurnaceRecipeMemoCheck.java'
        harness.write_text(CHECK, encoding='utf-8')
        subprocess.run([javac, '-proc:none', '-d', scratch, *sources, harness], check=True, timeout=30)
        failed = []
        for case in ('startup', 'retained', 'positive-race', 'negative-race', 'parity'):
            result = subprocess.run([java, '-cp', scratch, 'FurnaceRecipeMemoCheck', case], timeout=15)
            if result.returncode:
                failed.append(case)
        if failed:
            raise SystemExit('Failed checks: ' + ', '.join(failed))


if __name__ == '__main__':
    main()
