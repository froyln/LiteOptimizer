#!/usr/bin/env python3
"""Compile and exercise the ItemStack redirect with Java 8, without a game or Mixin launch."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = 'dev.froyln.liteoptimizer.mixin.memory.itemstack_is_empty'
MIXIN = ROOT / 'src/main/java' / PACKAGE.replace('.', '/') / 'ItemStackMixin.java'
INJECTION = 'org.spongepowered.asm.mixin.injection'

STUBS = {
    'org.spongepowered.asm.mixin.Mixin': 'public @interface Mixin { Class<?>[] value(); }',
    f'{INJECTION}.At': 'public @interface At { String value(); String target(); }',
    f'{INJECTION}.Redirect': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Redirect { String method(); At at(); }
    ''',
    'net.minecraft.block.Block': 'public final class Block {}',
    'net.minecraft.init.Blocks': '''
        public final class Blocks {
            public static final net.minecraft.block.Block AIR = new net.minecraft.block.Block();
        }
    ''',
    'net.minecraft.item.Item': '''
        import net.minecraft.block.Block;
        import net.minecraft.init.Items;
        import fixture.BootstrapCheck;

        public class Item {
            public static final java.util.Map<Block, Item> BLOCK_TO_ITEM = new java.util.IdentityHashMap<>();
            public static Item getItemFromBlock(Block block) {
                BootstrapCheck.lookups++;
                Item item = BLOCK_TO_ITEM.get(block);
                return item == null ? Items.AIR : item;
            }
        }
    ''',
    'net.minecraft.init.Items': '''
        import fixture.BootstrapCheck;
        import net.minecraft.item.Item;

        public final class Items {
            public static final Item AIR;
            static {
                BootstrapCheck.itemsInitializations++;
                BootstrapCheck.beforeAirAssignment.run();
                AIR = BootstrapCheck.airItem;
                if (!BootstrapCheck.knowledgeBookRegistered) {
                    throw new IllegalStateException("Invalid Item requested: knowledge_book");
                }
            }
        }
    ''',
    'net.minecraft.item.ItemStack': '''
        import fixture.BootstrapCheck;
        import net.minecraft.init.Blocks;

        public final class ItemStack {
            public static final ItemStack EMPTY = new ItemStack(null, 0, 0);
            private final Item item;
            private final int size, damage;
            public ItemStack(Item item, int size, int damage) {
                this.item = item;
                this.size = size;
                this.damage = damage;
            }
            public boolean isEmpty() {
                // Vanilla 1.12.2 branch order and bounds, with only the AIR lookup redirected.
                if (this == EMPTY) return true;
                if (item == null || item == BootstrapCheck.redirect(Blocks.AIR)) return true;
                return size <= 0 || damage < -32768 || damage > 65535;
            }
        }
    ''',
    'fixture.BootstrapCheck': '''
        import java.lang.reflect.*;
        import net.minecraft.block.Block;
        import net.minecraft.init.Blocks;
        import net.minecraft.init.Items;
        import net.minecraft.item.Item;
        import net.minecraft.item.ItemStack;
        import org.spongepowered.asm.mixin.injection.Redirect;
        import dev.froyln.liteoptimizer.mixin.memory.itemstack_is_empty.ItemStackMixin;

        public final class BootstrapCheck {
            public static final Item airItem = new Item();
            public static boolean knowledgeBookRegistered;
            public static int itemsInitializations, lookups;
            public static Runnable beforeAirAssignment = () -> {};
            private static final Item ordinary = new Item();
            private static final ItemStackMixin mixin = new ItemStackMixin() {};
            private static Method hook;

            public static Item redirect(Block block) {
                try {
                    return (Item) hook.invoke(mixin, block);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof Error) throw (Error) cause;
                    throw new AssertionError(cause);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }

            private static void expect(boolean empty, ItemStack stack, String context) {
                if (stack.isEmpty() != empty) throw new AssertionError(context);
            }

            private static void require(boolean condition, String context) {
                if (!condition) throw new AssertionError(context);
            }

            private static void registeredAir() {
                expect(true, ItemStack.EMPTY, "EMPTY sentinel");
                expect(true, new ItemStack(null, 1, 0), "null item");
                require(lookups == 0 && itemsInitializations == 0, "empty stacks must skip the lookup");

                Item.BLOCK_TO_ITEM.put(Blocks.AIR, airItem);
                expect(false, new ItemStack(ordinary, 1, 0), "ordinary stack during item registration");
                expect(true, new ItemStack(airItem, 1, 0), "AIR during item registration");
                require(itemsInitializations == 0, "redirect must not initialize Items during registration");
                require(lookups == 1, "registered AIR should be cached");

                knowledgeBookRegistered = true;
                require(Items.AIR == airItem && itemsInitializations == 1, "Items can initialize after registration");
                expect(false, new ItemStack(ordinary, 1, 0), "ordinary stack after registration");
                expect(true, new ItemStack(airItem, 1, 0), "AIR after registration");
                expect(true, new ItemStack(ordinary, 0, 0), "zero size");
                expect(true, new ItemStack(ordinary, -1, 0), "negative size");
                expect(true, new ItemStack(ordinary, 1, -32769), "damage below lower bound");
                expect(false, new ItemStack(ordinary, 1, -32768), "inclusive lower damage bound");
                expect(false, new ItemStack(ordinary, 1, 65535), "inclusive upper damage bound");
                expect(true, new ItemStack(ordinary, 1, 65536), "damage above upper bound");
                require(lookups == 1, "ordinary and empty stacks must reuse registered AIR");
            }

            private static void earlyMiss() {
                // Simulate a reentrant call during Items.<clinit>: the vanilla fallback
                // can read the default null before that thread assigns Items.AIR.
                beforeAirAssignment = () -> {
                    expect(false, new ItemStack(ordinary, 1, 0), "ordinary stack on the first miss");
                    expect(false, new ItemStack(ordinary, 1, 0), "ordinary stack on the second miss");
                    require(lookups == 2, "a null result must not be cached");
                };
                knowledgeBookRegistered = true;
                require(Items.AIR == airItem, "fixture AIR assignment");
                Item.BLOCK_TO_ITEM.put(Blocks.AIR, airItem);
                expect(true, new ItemStack(airItem, 1, 0), "AIR must be recognized after the early miss");
                expect(false, new ItemStack(ordinary, 1, 0), "non-AIR remains nonempty");
                require(lookups == 3 && itemsInitializations == 1, "only the successful lookup is cached");
            }

            public static void main(String[] args) {
                require("1.8".equals(System.getProperty("java.specification.version")), "run with Java 8");
                for (Method candidate : ItemStackMixin.class.getDeclaredMethods()) {
                    Redirect annotation = candidate.getAnnotation(Redirect.class);
                    if (annotation != null && "isEmpty".equals(annotation.method())
                            && "INVOKE".equals(annotation.at().value())
                            && ("Lnet/minecraft/item/Item;getItemFromBlock"
                              + "(Lnet/minecraft/block/Block;)Lnet/minecraft/item/Item;").equals(annotation.at().target())) {
                        require(hook == null, "ambiguous AIR redirect");
                        hook = candidate;
                    }
                }
                require(hook != null, "missing AIR redirect");
                hook.setAccessible(true);
                switch (args[0]) {
                    case "registered-air": registeredAir(); break;
                    case "early-miss": earlyMiss(); break;
                    default: throw new AssertionError(args[0]);
                }
                System.out.println("OK " + args[0]);
            }
        }
    ''',
}


def jdk_command(name):
    java_home = os.environ.get('JAVA_HOME')
    return str(Path(java_home) / 'bin' / name) if java_home else name


class ItemStackBootstrapTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        scratch = tempfile.TemporaryDirectory(prefix='itemstack-bootstrap-')
        cls.addClassCleanup(scratch.cleanup)
        cls.classes = Path(scratch.name)
        sources = [MIXIN]
        for name, body in STUBS.items():
            source = cls.classes / (name.replace('.', '/') + '.java')
            source.parent.mkdir(parents=True, exist_ok=True)
            package, _, _ = name.rpartition('.')
            source.write_text(f'package {package};\n{body}', encoding='utf-8')
            sources.append(source)
        subprocess.run([jdk_command('javac'), '-proc:none', '-d', cls.classes, *sources], check=True)

    def run_case(self, name):
        result = subprocess.run(
            [jdk_command('java'), '-cp', self.classes, 'fixture.BootstrapCheck', name],
            capture_output=True, text=True,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout, f'OK {name}\n')
        self.assertEqual(result.stderr, '')

    def test_registered_air_does_not_initialize_items(self):
        self.run_case('registered-air')

    def test_early_null_does_not_prevent_later_cache(self):
        self.run_case('early-miss')


if __name__ == '__main__':
    unittest.main()
