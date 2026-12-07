#!/usr/bin/env python3
"""Run the compiled entity-count hooks against Java 8 world transition fixtures.

Use javap on the cached Minecraft 1.12.2 jar to check the vanilla ordering
modeled by the fixtures. This does not launch Minecraft or weave the mixins.
"""

import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'src/main/java/dev/froyln/liteoptimizer'
CACHE = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches'
MC = CACHE / 'minecraft/net/minecraft/minecraft/1.12.2/stable/39/minecraftBin-1.12.2.jar'
JAVA = Path(os.environ.get('JAVA8_HOME', '/usr/lib/jvm/java-8-openjdk')) / 'bin'


def run(tool, *args):
    return subprocess.check_output([str(JAVA / tool), *map(str, args)], text=True)


def vanilla_order():
    def check(cls, header, tokens, absent=None):
        code = disassembled[cls].split(header, 1)[1].split('\n\n', 1)[0]
        if absent:
            assert absent not in code, header
        offsets = []
        for token in tokens:
            before, found, code = code.partition(token)
            assert found, f'{cls}.{header}: missing or out of order: {token}'
            offsets.append(re.findall(r'(?m)^\s*(\d+):', before)[-1])
        print(f'vanilla {cls}.{header.split("(")[0]}: ' + ', '.join(
            f'{offset} {token}' for offset, token in zip(offsets, tokens)), flush=True)

    disassembled = {cls: run('javap', '-p', '-c', '-classpath', MC, package + '.' + cls)
                    for cls, package in [('World', 'net.minecraft.world'), ('WorldServer', 'net.minecraft.world'),
                                         ('WorldClient', 'net.minecraft.client.multiplayer')]}
    check('World', 'void removeEntity(', ['Entity.setDead:', 'Field playerEntities:', 'List.remove:',
                                          'Method onEntityRemoved:'], 'Field loadedEntityList:')
    check('World', 'void removeEntityDangerously(', ['Field loadedEntityList:', 'List.remove:', 'pop',
                                                     'Method onEntityRemoved:'])
    for cls, method in [('World', 'void updateEntities('), ('WorldClient', 'void removeAllEntities(')]:
        check(cls, method, ['Field loadedEntityList:', 'Field unloadedEntityList:', 'List.removeAll:',
                            'Method onEntityRemoved:', 'Field loadedEntityList:', 'List.remove:(I)',
                            'Method onEntityRemoved:'])
    check('WorldServer', 'void loadEntities(', ['Method canAddEntity:', 'ifeq', 'Field loadedEntityList:',
                                               'List.add:', 'Method onEntityAdded:'])
    check('World', 'boolean spawnEntity(', ['Field loadedEntityList:', 'List.add:', 'Method onEntityAdded:'])
    check('World', 'int countEntities(', ['Field loadedEntityList:', 'EntityLiving.isNoDespawnRequired:',
                                          'Class.isAssignableFrom:'], 'isDead:')


FIXTURES = {
    'fixture.Hooks': '''
        import java.lang.reflect.Method;
        import java.util.Arrays;
        import org.spongepowered.asm.mixin.injection.*;
        public final class Hooks {
            public static boolean head(Class<?> mixin, Object target, String method, Object... args) throws Exception {
                for (Method hook : mixin.getDeclaredMethods()) {
                    Inject inject = hook.getAnnotation(Inject.class);
                    if (inject != null && Arrays.asList(inject.method()).contains(method)
                            && inject.at().length == 1 && inject.at()[0].value().equals("HEAD")) {
                        hook.setAccessible(true);
                        hook.invoke(target, args);
                        return true;
                    }
                }
                return false;
            }
            public static void persistence(Class<?> mixin, Object target, String method, boolean value) throws Exception {
                for (Method hook : mixin.getDeclaredMethods()) {
                    Redirect redirect = hook.getAnnotation(Redirect.class);
                    if (redirect != null && Arrays.asList(redirect.method()).contains(method)
                            && redirect.at().value().equals("FIELD") && redirect.at().opcode() == 181
                            && redirect.at().target().equals("Lnet/minecraft/entity/EntityLiving;persistenceRequired:Z")) {
                        hook.setAccessible(true);
                        hook.invoke(target, target, value);
                        return;
                    }
                }
                throw new AssertionError("missing persistence redirect for " + method);
            }
        }
    ''',
    'net.minecraft.world.World': '''
        import java.util.*;
        import fixture.Hooks;
        import dev.froyln.liteoptimizer.mixin.world.entity_type_counts.WorldMixin;
        import net.minecraft.entity.*;
        import net.minecraft.entity.player.EntityPlayer;
        import org.spongepowered.asm.mixin.injection.callback.*;
        public class World extends WorldMixin {
            public World() { loadedEntityList = new ArrayList<>(); }
            private void added(Entity entity) throws Exception {
                Hooks.head(WorldMixin.class, this, "onEntityAdded", entity, new CallbackInfo("add", false));
            }
            private void removed(Entity entity) throws Exception {
                Hooks.head(WorldMixin.class, this, "onEntityRemoved", entity, new CallbackInfo("remove", false));
            }
            public void spawn(Entity entity) throws Exception {
                loadedEntityList.add(entity);
                added(entity);
            }
            public void repeatAddNotification(Entity entity) throws Exception { added(entity); }
            public void removeEntity(Entity entity) throws Exception {
                entity.dead = true;
                if (entity instanceof EntityPlayer) removed(entity);
            }
            public void removeEntityDangerously(Entity entity) throws Exception {
                entity.dead = true;
                loadedEntityList.remove(entity);
                removed(entity);
            }
            public void tick(Entity... unloaded) throws Exception {
                loadedEntityList.removeAll(Arrays.asList(unloaded));
                for (Entity entity : unloaded) removed(entity);
                for (int i = 0; i < loadedEntityList.size(); i++) {
                    Entity entity = loadedEntityList.get(i);
                    if (entity.dead) {
                        loadedEntityList.remove(i--);
                        removed(entity);
                    }
                }
            }
            public int countEntities(Class<?> type) throws Exception {
                CallbackInfoReturnable<Integer> cir = new CallbackInfoReturnable<>("count", true);
                if (!Hooks.head(WorldMixin.class, this, "countEntities(Ljava/lang/Class;)I", type, cir)
                        || !cir.isCancelled()) throw new AssertionError("missing cancellable count hook");
                return cir.getReturnValue();
            }
            public int vanillaScan(Class<?> type) {
                int count = 0;
                for (Entity entity : loadedEntityList) {
                    if (entity instanceof EntityLiving && ((EntityLiving) entity).isNoDespawnRequired()) continue;
                    if (type.isAssignableFrom(entity.getClass())) count++;
                }
                return count;
            }
        }
    ''',
    'net.minecraft.entity.Entity': '''
        public class Entity extends dev.froyln.liteoptimizer.mixin.world.entity_type_counts.EntityMixin {
            public boolean dead;
        }
    ''',
    'net.minecraft.entity.player.EntityPlayer': '''
        public class EntityPlayer extends net.minecraft.entity.EntityLivingBase {
            public EntityPlayer(net.minecraft.world.World world) { super(world); }
        }
    ''',
    'net.minecraft.entity.EntityLivingBase': '''
        import net.minecraft.world.World;
        public class EntityLivingBase extends Entity {
            public final World world;
            public EntityLivingBase(World world) { this.world = world; }
        }
    ''',
    'net.minecraft.entity.EntityLiving': '''
        import dev.froyln.liteoptimizer.mixin.world.entity_type_counts.EntityLivingMixin;
        import fixture.Hooks;
        import net.minecraft.world.World;
        public class EntityLiving extends EntityLivingMixin {
            public EntityLiving(World world) { super(world); }
            public boolean isNoDespawnRequired() {
                try {
                    java.lang.reflect.Field field = EntityLivingMixin.class.getDeclaredField("persistenceRequired");
                    field.setAccessible(true);
                    return field.getBoolean(this);
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            }
            public void writePersistence(String method, boolean value) throws Exception {
                Hooks.persistence(EntityLivingMixin.class, this, method, value);
            }
        }
    ''',
    'fixture.MembershipCheck': '''
        import net.minecraft.entity.*;
        import net.minecraft.entity.player.EntityPlayer;
        import net.minecraft.world.World;
        public final class MembershipCheck {
            static class Mob extends EntityLiving { Mob(World world) { super(world); } }
            static void compare(World world, String step, Class<?> type, int expected) throws Exception {
                int vanilla = world.vanillaScan(type), cached = world.countEntities(type);
                if (vanilla != expected || cached != vanilla) throw new AssertionError(
                    step + " " + type.getSimpleName() + ": expected " + expected + ", scan " + vanilla + ", hook " + cached);
            }
            static void players() throws Exception {
                World world = new World();
                EntityPlayer player = new EntityPlayer(world);
                compare(world, "warm", EntityPlayer.class, 0);
                world.spawn(player);
                compare(world, "spawn", EntityPlayer.class, 1);
                world.removeEntity(player);
                compare(world, "early player callback", EntityPlayer.class, 1);
                compare(world, "first base-class query after early callback", Entity.class, 1);
                world.tick();
                compare(world, "dead player removed", EntityPlayer.class, 0);
                compare(world, "base-class count after dead player removed", Entity.class, 0);
                world.removeEntityDangerously(player);
                compare(world, "repeated player notification", EntityPlayer.class, 0);
            }
            static void unload() throws Exception {
                World world = new World();
                Mob removed = new Mob(world), rejected = new Mob(world), survivor = new Mob(world);
                compare(world, "warm", EntityLiving.class, 0);
                world.spawn(removed);
                world.spawn(survivor);
                compare(world, "spawn", EntityLiving.class, 2);
                world.removeEntityDangerously(removed);
                compare(world, "successful dangerous removal", EntityLiving.class, 1);
                world.tick(removed, rejected, removed);
                compare(world, "duplicate and never-added unload callbacks", EntityLiving.class, 1);
                world.tick(survivor, survivor);
                compare(world, "successful bulk removal with duplicate notification", EntityLiving.class, 0);
            }
            static void absent() throws Exception {
                World world = new World();
                compare(world, "warm", Entity.class, 0);
                world.removeEntityDangerously(new Entity());
                compare(world, "failed dangerous removal still reports callback", Entity.class, 0);
            }
            static void addition() throws Exception {
                World world = new World();
                Mob mob = new Mob(world);
                compare(world, "warm", Mob.class, 0);
                world.spawn(mob);
                compare(world, "first addition", Mob.class, 1);
                world.repeatAddNotification(mob);
                compare(world, "duplicate add notification", Mob.class, 1);
            }
            static void persistence() throws Exception {
                World world = new World();
                Mob mob = new Mob(world);
                compare(world, "warm", Entity.class, 0);
                mob.writePersistence("enablePersistence", true);
                world.spawn(mob);
                compare(world, "persistent at add", Entity.class, 0);
                mob.writePersistence("readEntityFromNBT", false);
                compare(world, "persistence cleared", Entity.class, 1);
                mob.writePersistence("updateEquipmentIfNeeded", true);
                compare(world, "equipment makes persistent", Entity.class, 0);
                mob.writePersistence("readEntityFromNBT", true);
                compare(world, "unchanged persistence", Entity.class, 0);
                mob.writePersistence("readEntityFromNBT", false);
                compare(world, "persistence cleared again", Entity.class, 1);
                world.removeEntityDangerously(mob);
                mob.writePersistence("enablePersistence", true);
                mob.writePersistence("readEntityFromNBT", false);
                compare(world, "persistence changed after removal", Entity.class, 0);
            }
            public static void main(String[] args) throws Exception {
                MembershipCheck.class.getDeclaredMethod(args[0]).invoke(null);
                System.out.println("PASS " + args[0]);
            }
        }
    ''',
}


def main():
    vanilla_order()
    mixin_cache = CACHE / 'modules-2/files-2.1/org.spongepowered/mixin/0.7.4-SNAPSHOT'
    mixin = next((jar for jar in sorted(mixin_cache.glob('*/*.jar'))
                  if not jar.name.endswith(('-sources.jar', '-javadoc.jar'))), None)
    if mixin is None:
        raise SystemExit(f'Cached Mixin binary not found: {mixin_cache}')
    with tempfile.TemporaryDirectory(prefix='entity-count-membership-') as directory:
        temp = Path(directory)
        files = []

        def write(name, content):
            path = temp / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {name.rsplit(".", 1)[0]};\n' + content, encoding='utf-8')
            files.append(path)

        for name, content in FIXTURES.items():
            write(name, content)
        # Java fixture inheritance needs access to the otherwise unused mixin constructor.
        living = SOURCE / 'mixin/world/entity_type_counts/EntityLivingMixin.java'
        copy = living.read_text(encoding='utf-8').split('\n', 1)[1]
        write('dev.froyln.liteoptimizer.mixin.world.entity_type_counts.EntityLivingMixin',
              copy.replace('private EntityLivingMixin(World world)', 'protected EntityLivingMixin(World world)'))
        files += [SOURCE / 'world' / name for name in ('EntityTypeCounts.java', 'ICountedEntity.java', 'ICountingWorld.java')]
        files += [living.with_name(name) for name in ('WorldMixin.java', 'EntityMixin.java')]
        run('javac', '-proc:none', '-cp', mixin, '-d', temp, *files)
        cases = ('players', 'unload', 'absent', 'addition', 'persistence')
        passed = 0
        for case in cases:
            result = subprocess.run([str(JAVA / 'java'), '-cp', os.pathsep.join(map(str, (temp, mixin))),
                                     'fixture.MembershipCheck', case], capture_output=True, text=True)
            if result.returncode == 0 and result.stdout == f'PASS {case}\n' and not result.stderr:
                print(result.stdout, end='', flush=True)
                passed += 1
            else:
                print(f'FAIL {case} (exit {result.returncode})\n{result.stdout}{result.stderr}', end='', flush=True)
        print(f'{passed}/{len(cases)} transition fixtures passed')
        return int(passed != len(cases))


if __name__ == '__main__':
    raise SystemExit(main())
