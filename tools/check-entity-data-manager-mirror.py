#!/usr/bin/env python3
"""Exercise the real data-manager mixin hooks under Java 8 with a vanilla-shaped fixture."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
MIXIN = 'dev.froyln.liteoptimizer.mixin.memory.entity_data_manager.EntityDataManagerMixin'
OPTION = 'dev.froyln.liteoptimizer.config.Option'
ASM = 'org.spongepowered.asm.mixin'
DATA = 'net.minecraft.network.datasync'
RUNTIME = '@java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)'
CASES = ('write-lock', 'resize', 'in-capacity', 'negative-read', 'negative-register',
         'vanilla-fallback', 'release-disabled')
STUBS = {
    f'{ASM}.Mixin': 'public @interface Mixin { Class<?>[] value(); }',
    **{f'{ASM}.{name}': f'public @interface {name} {{}}' for name in ('Shadow', 'Final', 'Unique')},
    f'{ASM}.Overwrite': f'{RUNTIME} public @interface Overwrite {{}}',
    f'{ASM}.injection.At': '''public @interface At {
        String value(); String target() default ""; Shift shift() default Shift.NONE;
        enum Shift { NONE, BEFORE, AFTER }
    }''',
    f'{ASM}.injection.Inject': f'''{RUNTIME} public @interface Inject {{
        String method(); At at(); boolean cancellable() default false; int require() default -1;
    }}''',
    f'{ASM}.injection.callback.CallbackInfo': 'public class CallbackInfo {}',
    f'{ASM}.injection.callback.CallbackInfoReturnable': '''public class CallbackInfoReturnable<T> extends CallbackInfo {
        public T value;
        public boolean cancelled;
        public void setReturnValue(T value) { this.value = value; this.cancelled = true; }
    }''',
    f'{DATA}.DataParameter': '''public class DataParameter<T> {
        private final int id;
        public DataParameter(int id) { this.id = id; }
        public int getId() { return id; }
    }''',
    f'{DATA}.EntityDataManager': '''public class EntityDataManager {
        public static class DataEntry<T> {
            public final T value;
            public DataEntry(T value) { this.value = value; }
        }
    }''',
    'fixture.MirrorCheck': '''
        import java.lang.reflect.*;
        import java.util.*;
        import java.util.concurrent.*;
        import java.util.concurrent.atomic.AtomicReferenceArray;
        import java.util.concurrent.locks.ReentrantReadWriteLock;
        import dev.froyln.liteoptimizer.config.Option;
        import dev.froyln.liteoptimizer.mixin.memory.entity_data_manager.EntityDataManagerMixin;
        import net.minecraft.network.datasync.*;
        import net.minecraft.network.datasync.EntityDataManager.DataEntry;
        import org.spongepowered.asm.mixin.Overwrite;
        import org.spongepowered.asm.mixin.injection.*;
        import org.spongepowered.asm.mixin.injection.callback.*;

        public class MirrorCheck {
            private final EntityDataManagerMixin mixin = new EntityDataManagerMixin() {};
            private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
            private final Field slots = field("liteoptimizer$byId");
            private final Method mirror = method("setEntry");
            private final Method lookup = method("getEntry");
            private final Map<Integer, DataEntry<?>> entries = new HashMap<Integer, DataEntry<?>>() {
                @Override public DataEntry<?> get(Object id) {
                    if (mirroring) {
                        writeLockAtLookup = lock.isWriteLockedByCurrentThread();
                        slotsAtLookup = slots();
                    } else {
                        check(lock.getReadHoldCount() > 0, "fallback map lookup lacked read lock");
                        fallbackReads++;
                        if (lookupFailure != null) throw lookupFailure;
                    }
                    return super.get(id);
                }
            };
            private boolean mirroring, writeLockAtLookup;
            private Object slotsAtLookup;
            private int fallbackReads;
            private RuntimeException lookupFailure;

            private MirrorCheck() throws Exception { field("entries").set(mixin, entries); }

            private static void check(boolean condition, String message) {
                if (!condition) throw new AssertionError(message);
            }

            private static Field field(String name) throws Exception {
                Field field = EntityDataManagerMixin.class.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            }

            private static Method method(String name) {
                for (Method method : EntityDataManagerMixin.class.getDeclaredMethods()) {
                    Inject inject = method.getAnnotation(Inject.class);
                    if ((inject != null && inject.method().equals(name)) ||
                        (method.isAnnotationPresent(Overwrite.class) && method.getName().equals(name))) {
                        method.setAccessible(true);
                        return method;
                    }
                }
                throw new AssertionError("no mixin method for " + name);
            }

            private Object invoke(Method method, Object... args) throws Exception {
                try { return method.invoke(mixin, args); }
                catch (InvocationTargetException e) { throw new AssertionError(e.getCause().toString(), e.getCause()); }
            }

            private Object slots() {
                try { return slots.get(mixin); }
                catch (IllegalAccessException e) { throw new AssertionError(e); }
            }

            private static int capacity(Object slots) {
                return slots instanceof AtomicReferenceArray ? ((AtomicReferenceArray<?>) slots).length()
                                                             : Array.getLength(slots);
            }

            private void mirror(DataParameter<String> key, String value) throws Exception {
                mirroring = true;
                try { invoke(mirror, key, value, new CallbackInfo()); }
                finally { mirroring = false; }
            }

            // Model the target's Map.put and unlock instruction boundaries, not a copy of the mirror.
            private DataEntry<String> register(int id, String value, boolean readWhileLocked) throws Exception {
                check(id <= 254 && !entries.containsKey(id), "fixture registration rejected");
                DataParameter<String> key = new DataParameter<>(id);
                DataEntry<String> entry = new DataEntry<>(value);
                At at = mirror.getAnnotation(Inject.class).at();
                boolean afterPut = "INVOKE".equals(at.value()) && at.shift() == At.Shift.AFTER &&
                    "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;".equals(at.target());
                boolean onReturn = "RETURN".equals(at.value());
                check(afterPut || onReturn, "unsupported setEntry injection point");
                lock.writeLock().lock();
                try {
                    entries.put(id, entry);
                    if (afterPut) mirror(key, value);
                    if (readWhileLocked) {
                        FutureTask<DataEntry<?>> read = new FutureTask<>(() -> getEntry(id, true));
                        new Thread(read, "mirror-reader").start();
                        check(read.get() == entry, "reader missed the exact registered entry before unlock");
                    }
                } finally { lock.writeLock().unlock(); }
                if (onReturn) mirror(key, value);
                return entry;
            }

            private DataEntry<?> getEntry(int id, boolean fastOnly) throws Exception {
                DataParameter<String> key = new DataParameter<>(id);
                Inject inject = lookup.getAnnotation(Inject.class);
                if (inject == null) return (DataEntry<?>) invoke(lookup, key);
                check("HEAD".equals(inject.at().value()) && inject.cancellable(), "invalid getEntry hook");
                CallbackInfoReturnable<DataEntry<?>> result = new CallbackInfoReturnable<>();
                invoke(lookup, key, result);
                if (result.cancelled) return result.value;
                check(!fastOnly, "registered entry unexpectedly needed the vanilla read lock");
                lock.readLock().lock();
                try { return entries.get(id); }
                catch (RuntimeException e) { throw new Reported(e); }
                finally { lock.readLock().unlock(); }
            }

            private static class Reported extends RuntimeException {
                Reported(Throwable cause) { super(cause); }
            }

            private void run(String name) throws Exception {
                switch (name) {
                    case "write-lock":
                        register(2, "first", false);
                        check(writeLockAtLookup, "mirror map read happened after write-lock release");
                        register(10, "second", false);
                        check(writeLockAtLookup, "growth map read happened after write-lock release");
                        break;
                    case "resize": {
                        DataEntry<?> old = register(0, "old", false);
                        Object before = slots();
                        DataEntry<?> added = register(5, "grown", false);
                        check(slotsAtLookup == before, "grown mirror escaped before fetching the new entry");
                        check(capacity(slots()) > capacity(before), "mirror did not grow");
                        register(20, "grown again", true);
                        check(getEntry(0, true) == old && getEntry(5, true) == added && fallbackReads == 0,
                              "resize lost entry identity or used fallback");
                        break;
                    }
                    case "in-capacity": {
                        register(5, "grown", false);
                        Object before = slots();
                        // Thread start orders this test, so also check the JMM primitives themselves.
                        check(Modifier.isVolatile(slots.getModifiers()) && before instanceof AtomicReferenceArray,
                              "mirror lacks a volatile resize reference and atomic in-capacity slots");
                        DataEntry<?> added = register(2, "in-capacity", true);
                        check(slots() == before && getEntry(2, true) == added && fallbackReads == 0,
                              "in-capacity registration replaced the array or used fallback");
                        break;
                    }
                    case "negative-read":
                        check(getEntry(Integer.MIN_VALUE, false) == null && fallbackReads == 1,
                              "unregistered negative ID did not stay on the vanilla path");
                        break;
                    case "negative-register": {
                        Object before = slots();
                        DataEntry<?> entry = register(-1, "negative", false);
                        check(getEntry(-1, false) == entry && slots() == before && fallbackReads == 1,
                              "negative registration did not stay on the vanilla path");
                        break;
                    }
                    case "vanilla-fallback": {
                        DataEntry<?> entry = register(5, "valid", false);
                        check(getEntry(5, true) == entry && fallbackReads == 0, "registered hit changed");
                        check(getEntry(2, false) == null && getEntry(6, false) == null && fallbackReads == 2,
                              "missing slot or out-of-capacity ID did not take the vanilla path");
                        lookupFailure = new IllegalStateException("fixture lookup failure");
                        try {
                            getEntry(2, false);
                            throw new AssertionError("vanilla lookup exception was swallowed");
                        } catch (Reported expected) {
                            check(expected.getCause() == lookupFailure && lock.getReadHoldCount() == 0,
                                  "vanilla exception or lock release changed");
                        }
                        break;
                    }
                    case "release-disabled":
                        check(!Option.ENTITY_DATA_MANAGER.defaultValue, "release default changed");
                        break;
                    default: throw new AssertionError(name);
                }
            }

            public static void main(String[] args) {
                try {
                    new MirrorCheck().run(args[0]);
                    System.out.println(args[0] + ": passed");
                } catch (Throwable e) {
                    System.err.println(args[0] + ": " + e.getMessage());
                    System.exit(1);
                }
            }
        }
    ''',
}


def main():
    for exe, prefix in (('javac', 'javac 1.8.'), ('java', 'openjdk version "1.8.')):
        version = subprocess.run([exe, '-version'], check=True, capture_output=True, text=True)
        output = version.stdout + version.stderr
        if not output.startswith((prefix, prefix.replace('openjdk version', 'java version'))):
            raise SystemExit('Put a Java 8 JDK on PATH before running this check')

    passed = 0
    with tempfile.TemporaryDirectory(prefix='entity-data-manager-mirror-') as tmp:
        work = Path(tmp)
        sources = [JAVA / (name.replace('.', '/') + '.java') for name in (MIXIN, OPTION)]
        for name, declaration in STUBS.items():
            source = work / (name.replace('.', '/') + '.java')
            source.parent.mkdir(parents=True, exist_ok=True)
            source.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
            sources.append(source)
        classes = work / 'classes'
        classes.mkdir()
        subprocess.run(['javac', '-proc:none', '-d', classes, *sources], cwd=work, check=True, timeout=30)
        for case in CASES:
            result = subprocess.run(['java', '-cp', classes, 'fixture.MirrorCheck', case], cwd=work,
                                    capture_output=True, text=True, timeout=10)
            if (result.returncode, result.stdout, result.stderr) == (0, f'{case}: passed\n', ''):
                print(f'{case}: passed (JVM exit 0, stderr empty)')
                passed += 1
            else:
                print(f'{case}: failed (JVM exit {result.returncode}, stdout={result.stdout!r}, '
                      f'stderr={result.stderr!r})')
    print(f'{passed}/{len(CASES)} cases passed')
    return passed != len(CASES)


if __name__ == '__main__':
    raise SystemExit(main())
