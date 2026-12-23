#!/usr/bin/env python3
"""Run the actual lazy search tree HEAD hooks against a Java 8 fixture, without Minecraft."""
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
MIXIN = 'dev.froyln.liteoptimizer.mixin.boot.lazy_search_tree.SearchTreeMixin'
ASM = 'org.spongepowered.asm.mixin'
INJECTION = ASM + '.injection'
CALLBACK = INJECTION + '.callback'
SOURCES = {
    'net.minecraft.client.util.SearchTree': '''
        public class SearchTree<T> {
            public void add(T element) {}
            public void recalculate() {}
            public java.util.List<T> search(String query) { return null; }
        }
    ''',
    ASM + '.Mixin': 'public @interface Mixin { Class<?> value(); }',
    ASM + '.Shadow': 'public @interface Shadow {}',
    INJECTION + '.At': 'public @interface At { String value(); String target() default ""; }',
    INJECTION + '.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject { String method(); At at(); boolean cancellable() default false; }
    ''',
    INJECTION + '.Redirect': 'public @interface Redirect { String method(); At at(); }',
    CALLBACK + '.CallbackInfo': '''
        public class CallbackInfo {
            private boolean cancelled;
            public void cancel() { cancelled = true; }
            public boolean isCancelled() { return cancelled; }
        }
    ''',
    CALLBACK + '.CallbackInfoReturnable': 'public class CallbackInfoReturnable<T> extends CallbackInfo {}',
    'check.SearchTreeCheck': '''
        import dev.froyln.liteoptimizer.mixin.boot.lazy_search_tree.SearchTreeMixin;
        import org.spongepowered.asm.mixin.injection.Inject;
        import org.spongepowered.asm.mixin.injection.callback.*;
        import java.lang.reflect.*;
        import java.util.*;
        import java.util.concurrent.*;

        public final class SearchTreeCheck extends SearchTreeMixin<String> {
            private static final Method RECALCULATE = head("recalculate", true);
            private static final Method SEARCH = head("search", false);
            private static final RuntimeException BUILD_FAILURE = new IllegalStateException("fixture build failure");

            private volatile String contents = "old";
            private String indexed;
            private int builds;
            private boolean fail;
            private final CountDownLatch captured = new CountDownLatch(1);
            private final CountDownLatch release = new CountDownLatch(1);
            private boolean hold;
            private SearchTreeCheck nested;

            private static Method head(String name, boolean cancellable) {
                for (Method method : SearchTreeMixin.class.getDeclaredMethods()) {
                    Inject hook = method.getAnnotation(Inject.class);
                    if (hook != null && hook.method().equals(name) && hook.at().value().equals("HEAD")
                            && hook.cancellable() == cancellable) {
                        method.setAccessible(true);
                        return method;
                    }
                }
                throw new AssertionError("missing HEAD hook for " + name);
            }

            private void invoke(Method method, Object... args) {
                try {
                    method.invoke(this, args);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof RuntimeException) throw (RuntimeException) cause;
                    if (cause instanceof Error) throw (Error) cause;
                    throw new AssertionError(cause);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }

            @Override
            public void recalculate() {
                CallbackInfo callback = new CallbackInfo();
                invoke(RECALCULATE, callback);
                if (callback.isCancelled()) return;
                ++builds;
                if (nested != null) nested.recalculate();
                if (fail) throw BUILD_FAILURE;
                String snapshot = contents;
                if (hold) {
                    hold = false;
                    captured.countDown();
                    await(release, "held build was not released");
                }
                indexed = snapshot;
            }

            public List<String> search(String query) {
                invoke(SEARCH, query, new CallbackInfoReturnable<List<String>>());
                return indexed != null && indexed.contains(query)
                        ? Collections.singletonList(indexed) : Collections.emptyList();
            }

            private static void await(CountDownLatch latch, String message) {
                try {
                    require(latch.await(10, TimeUnit.SECONDS), message);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            }

            private static <T> FutureTask<T> start(Callable<T> call) {
                FutureTask<T> task = new FutureTask<>(call);
                Thread thread = new Thread(task);
                thread.setDaemon(true);
                thread.start();
                return task;
            }

            private static void require(boolean condition, String message) {
                if (!condition) throw new AssertionError(message);
            }

            private void expectSearch(String label, String query, String expected, int count) {
                List<String> result = search(query);
                require(result.equals(Collections.singletonList(expected)) && builds == count,
                        label + ": expected [" + expected + "] after " + count + " builds; got " + result
                                + " after " + builds);
            }

            private static void stable() {
                SearchTreeCheck tree = new SearchTreeCheck();
                require(tree.search("").isEmpty() && tree.builds == 0, "clean tree must not rebuild");
                tree.recalculate();
                tree.recalculate();
                require(tree.builds == 0, "ordinary recalculations must stay deferred");
                tree.expectSearch("first lazy search", "old", "old", 1);
                tree.expectSearch("stable search", "old", "old", 1);
            }

            private static void failedBuildRetries() {
                SearchTreeCheck tree = new SearchTreeCheck();
                tree.recalculate();
                tree.fail = true;
                try {
                    tree.search("");
                    throw new AssertionError("search did not propagate the rebuild failure");
                } catch (RuntimeException e) {
                    require(e == BUILD_FAILURE && tree.builds == 1, "unexpected rebuild failure");
                }
                tree.fail = false;
                // No new invalidation before retrying.
                tree.expectSearch("failed rebuild retry", "old", "old", 2);
                tree.expectSearch("stable after retry", "old", "old", 2);
                tree.contents = "new";
                tree.recalculate();
                require(tree.builds == 2, "later recalculation must still be deferred");
                tree.expectSearch("after later invalidation", "new", "new", 3);
            }

            private static void nestedInvalidation() {
                SearchTreeCheck outer = new SearchTreeCheck();
                outer.nested = new SearchTreeCheck();
                outer.recalculate();
                outer.expectSearch("outer", "", "old", 1);
                require(outer.nested.builds == 0, "nested invalidation rebuilt eagerly");
                outer.nested.expectSearch("nested", "", "old", 1);
            }

            private static void addAfterBuild() throws Exception {
                SearchTreeCheck tree = new SearchTreeCheck();
                tree.recalculate();
                tree.expectSearch("initial build", "", "old", 1);
                Method add = SearchTreeMixin.class.getDeclaredMethod("liteoptimizer$skipEagerIndex",
                    net.minecraft.client.util.SearchTree.class, Object.class);
                add.setAccessible(true);
                tree.contents = "new";
                tree.invoke(add, null, "new");
                tree.expectSearch("add without explicit reload", "new", "new", 2);
            }

            private static void invalidateDuringBuild() throws Exception {
                SearchTreeCheck tree = new SearchTreeCheck();
                tree.hold = true;
                tree.recalculate();
                FutureTask<List<String>> first = start(() -> tree.search(""));
                try {
                    await(tree.captured, "first rebuild did not capture its input");
                    FutureTask<Void> invalidation = start(() -> {
                        tree.contents = "new";
                        tree.recalculate();
                        return null;
                    });
                    invalidation.get(5, TimeUnit.SECONDS);
                } finally {
                    tree.release.countDown();
                }
                require(first.get(10, TimeUnit.SECONDS).equals(Collections.singletonList("old")) && tree.builds == 1,
                        "held rebuild must publish only the captured snapshot; invalidation must stay deferred");
                tree.expectSearch("invalidation during rebuild", "", "new", 2);
                tree.expectSearch("stable after invalidation", "new", "new", 2);
            }

            public static void main(String[] args) throws Exception {
                require(System.getProperty("java.specification.version").equals("1.8"), "Java 8 required");
                stable();
                addAfterBuild();
                nestedInvalidation();
                failedBuildRetries();
                invalidateDuringBuild();
                System.out.println("PASS: stable search, late addition, failed-build retry, and invalidation during rebuild or nested callbacks (5 cases)");
            }
        }
    ''',
}


def main():
    java_bin = Path(os.environ.get('JAVA_HOME', '/usr/lib/jvm/java-8-openjdk')) / 'bin'
    with tempfile.TemporaryDirectory(prefix='search-tree-invalidation-') as tmp:
        scratch = Path(tmp)
        sources = [ROOT / 'src/main/java' / (MIXIN.replace('.', '/') + '.java')]
        for name, declaration in SOURCES.items():
            path = scratch / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}', encoding='utf-8')
            sources.append(path)
        compiled = subprocess.run([java_bin / 'javac', '-d', scratch, *sources], cwd=scratch, timeout=30)
        if compiled.returncode:
            return compiled.returncode
        return subprocess.run([java_bin / 'java', '-cp', scratch, 'check.SearchTreeCheck'], cwd=scratch,
                              timeout=30).returncode


if __name__ == '__main__':
    raise SystemExit(main())
