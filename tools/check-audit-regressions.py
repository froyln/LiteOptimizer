#!/usr/bin/env python3
"""Check cache behavior and the worker wait protocol without Minecraft/OpenGL.

Minecraft boundaries are stubbed. Helpers/mixin bodies are real; only the test
copy of EntityLivingMixin's constructor is made protected for a concrete entity.
The worker harness compiles the actual getNextJob method in a minimal executor.
"""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile

dependencies = import_module('check-dependencies')

root = Path(__file__).resolve().parent.parent
src = root / 'src/main/java'
classpath = ':'.join(str(dependencies.binary_jar(path)) for path in (
    'org.spongepowered/mixin/0.7.4-SNAPSHOT', 'it.unimi.dsi/fastutil/7.1.0',
    'com.google.guava/guava/21.0'))
java, javac = dependencies.jdk_commands()


def method(source, signature):
    start = source.index(signature)
    brace = source.index('{', start)
    depth = 1
    end = brace + 1
    while depth:
        depth += (source[end] == '{') - (source[end] == '}')
        end += 1
    return source[start:end]


builder = (src / 'me/jellysquid/mods/sodium/client/render/chunk/compile/ChunkBuilder.java').read_text()
wait_method = method(builder, 'private WrappedTask<T> getNextJob()').replace('WrappedTask<T>', 'Object').replace('ChunkBuilder.this', 'WorkerCheck.this')
thread_method = method(builder, 'private static int getThreadCount()').replace('SodiumClientMod.options().performance.chunkBuilderThreads', 'requestedThreads')
stubs = {
    'net/minecraft/block/properties/IProperty.java': 'package net.minecraft.block.properties; public interface IProperty<T extends Comparable<T>> { java.util.Collection<T> getAllowedValues(); }',
    'net/minecraft/block/state/IBlockState.java': 'package net.minecraft.block.state; public interface IBlockState {}',
    'net/minecraft/world/World.java': '''package net.minecraft.world; import dev.froyln.liteoptimizer.world.*;
public class World implements ICountingWorld { public final EntityTypeCounts counts=new EntityTypeCounts(); public EntityTypeCounts liteoptimizer$counts(){return counts;} }''',
    'net/minecraft/entity/Entity.java': 'package net.minecraft.entity; public class Entity {}',
    'net/minecraft/entity/EntityLivingBase.java': 'package net.minecraft.entity; public class EntityLivingBase extends Entity { public net.minecraft.world.World world; public EntityLivingBase(net.minecraft.world.World w){world=w;} }',
    'net/minecraft/entity/item/EntityItem.java': 'package net.minecraft.entity.item; public class EntityItem extends net.minecraft.entity.Entity {}',
    'net/minecraft/entity/EntityLiving.java': '''package net.minecraft.entity;
import java.lang.reflect.*; import dev.froyln.liteoptimizer.world.*; import dev.froyln.liteoptimizer.mixin.world.entity_type_counts.EntityLivingMixin;
public class EntityLiving extends EntityLivingMixin implements ICountedEntity {
 public boolean counted;
 public EntityLiving(net.minecraft.world.World w){super(w);}
 public boolean liteoptimizer$isCounted(){return counted;} public void liteoptimizer$setCounted(boolean c){counted=c;}
 public boolean isNoDespawnRequired(){try{Field f=EntityLivingMixin.class.getDeclaredField("persistenceRequired");f.setAccessible(true);return f.getBoolean(this);}catch(Exception e){throw new RuntimeException(e);}}
 public void readPersistence(boolean value) throws Exception {
  for(Method m:EntityLivingMixin.class.getDeclaredMethods()) {
   org.spongepowered.asm.mixin.injection.Redirect a=m.getAnnotation(org.spongepowered.asm.mixin.injection.Redirect.class);
   if(a!=null && java.util.Arrays.asList(a.method()).contains("readEntityFromNBT")){m.setAccessible(true);m.invoke(this,this,value);return;}
  }
  Field f=EntityLivingMixin.class.getDeclaredField("persistenceRequired");f.setAccessible(true);f.setBoolean(this,value);
 }
}''',
    'net/minecraft/item/Item.java': 'package net.minecraft.item; public class Item {}',
    'net/minecraft/item/ItemStack.java': '''package net.minecraft.item; public class ItemStack {
 public static final ItemStack EMPTY=new ItemStack(null,0); private final Item item; private final int meta;
 public ItemStack(Item i,int m){item=i;meta=m;} public Item getItem(){return item;} public int getMetadata(){return meta;} public boolean isEmpty(){return item==null;}
}''',
    'net/minecraft/item/crafting/FurnaceRecipes.java': 'package net.minecraft.item.crafting; public class FurnaceRecipes {}',
    'CacheCheck.java': r'''
import java.util.*; import java.lang.reflect.*;
import net.minecraft.entity.*; import net.minecraft.world.World;
import net.minecraft.block.properties.IProperty; import net.minecraft.block.state.IBlockState;
import net.minecraft.item.*; import dev.froyln.liteoptimizer.memory.StateTable;
import dev.froyln.liteoptimizer.mixin.world.furnace_recipe_cache.FurnaceRecipesMixin;
import org.spongepowered.asm.mixin.injection.callback.*;
public class CacheCheck {
 static class Property implements IProperty<Integer> {
  public Collection<Integer> getAllowedValues(){return Arrays.asList(0,1);}
  public boolean equals(Object o){return o instanceof Property;} public int hashCode(){return 1;}
 }
 static class State implements IBlockState {}
 static void states() {
  Property p=new Property(); Map<Map<IProperty<?>,Comparable<?>>,IBlockState> all=new HashMap<>();
  Map<IProperty<?>,Comparable<?>> zero=Collections.<IProperty<?>,Comparable<?>>singletonMap(p,0);
  State a=new State(),b=new State(); all.put(zero,a);all.put(Collections.<IProperty<?>,Comparable<?>>singletonMap(p,1),b);
  StateTable table=StateTable.forContainer(all,Arrays.<IProperty<?>>asList(p)); int index=table.indexOf(zero);
  assert table.with(index,p,1)==b;
  assert table.with(index,new Property(),1)==b : "equal property must find neighbor";
  assert table.with(index,new Property(),2)==null;
 }
 static void persistence() throws Exception {
  World w=new World();EntityLiving mob=new EntityLiving(w);List<Entity> loaded=new ArrayList<>();loaded.add(mob);mob.counted=true;
  assert w.counts.count(EntityLiving.class,loaded)==1;
  mob.readPersistence(true); assert w.counts.count(EntityLiving.class,loaded)==0 : "persistent mob still counted";
  mob.readPersistence(true); assert w.counts.count(EntityLiving.class,loaded)==0;
  mob.readPersistence(false); assert w.counts.count(EntityLiving.class,loaded)==1 : "nonpersistent mob not counted";
  mob.readPersistence(false); assert w.counts.count(EntityLiving.class,loaded)==1;
  w.counts.removed(mob);loaded.clear();mob.counted=false;
  assert w.counts.count(EntityLiving.class,loaded)==0;
  mob.readPersistence(true);mob.readPersistence(false);assert w.counts.count(EntityLiving.class,loaded)==0;
 }
 static class Recipes extends FurnaceRecipesMixin {
  private final Field smeltingList=FurnaceRecipesMixin.class.getDeclaredField("smeltingList");
  Recipes(ItemStack key,ItemStack out) throws Exception {
   Map<ItemStack,ItemStack> initial=new LinkedHashMap<>();
   initial.put(key,out);
   smeltingList.setAccessible(true);
   smeltingList.set(this,initial);
   Method init=FurnaceRecipesMixin.class.getDeclaredMethod("liteoptimizer$trackRecipeMutations",CallbackInfo.class);
   init.setAccessible(true);
   init.invoke(this,new CallbackInfo("<init>",false));
  }
  @SuppressWarnings("unchecked")
  Map<ItemStack,ItemStack> getSmeltingList() throws Exception {
   return (Map<ItemStack,ItemStack>)smeltingList.get(this);
  }
  ItemStack getSmeltingResult(ItemStack input) throws Exception {
   Method lookup=FurnaceRecipesMixin.class.getDeclaredMethod("liteoptimizer$lookupRecipe",ItemStack.class,CallbackInfoReturnable.class);
   lookup.setAccessible(true);
   CallbackInfoReturnable<ItemStack> result=new CallbackInfoReturnable<>("getSmeltingResult",true);
   lookup.invoke(this,input,result);
   assert result.isCancelled() : "wrapped recipes must handle getSmeltingResult";
   return result.getReturnValue();
  }
 }
 static void recipes() throws Exception {
  Item item=new Item();ItemStack key=new ItemStack(item,0),input=new ItemStack(item,0),out=new ItemStack(new Item(),0);
  Recipes r=new Recipes(key,out);
  assert r.getSmeltingResult(input)==out;assert r.getSmeltingResult(input)==out;
  Map<ItemStack,ItemStack> live=r.getSmeltingList();assert r.getSmeltingResult(input)==out;
  live.remove(key);assert r.getSmeltingResult(input)==ItemStack.EMPTY : "removed recipe still cached";
  live.put(key,out);assert r.getSmeltingResult(input)==out : "negative result still cached";
  live.clear();assert r.getSmeltingResult(input)==ItemStack.EMPTY;
 }
 public static void main(String[] args) throws Exception {
  if(args[0].equals("states"))states();else if(args[0].equals("persistence"))persistence();else recipes();
  System.out.println(args[0]+" check passed");
 }
}
''',
    'StateTableCheck.java': r'''
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableTable;
import dev.froyln.liteoptimizer.memory.StateTable;
import dev.froyln.liteoptimizer.mixin.memory.blockstate_property_storage.StateImplementationMixin;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public class StateTableCheck {
 static class Value implements Comparable<Value> {
  final int number;
  Value(int number) { this.number=number; }
  public int compareTo(Value other) { return Integer.compare(number,other.number); }
  public boolean equals(Object other) { return other instanceof Value && compareTo((Value)other)==0; }
  public int hashCode() { return number; }
 }
 static class Property implements IProperty<Value> {
  final Collection<Value> values;
  Property(Value... values) { this.values=Arrays.asList(values); }
  public Collection<Value> getAllowedValues() { return values; }
 }
 static class State extends StateImplementationMixin implements IBlockState {}
 static final Value ZERO=new Value(0), ONE=new Value(1);
 static class Container {
  final Property first,second=new Property(ZERO,ONE);
  final Map<Map<IProperty<?>,Comparable<?>>,IBlockState> all=new LinkedHashMap<>();
  final State[] states=new State[4];
  Container(Property first) {
   this.first=first;
   for(int i=0;i<states.length;i++) {
    states[i]=new State();
    all.put(values(i),states[i]);
   }
  }
  ImmutableMap<IProperty<?>,Comparable<?>> values(int i) {
   return ImmutableMap.of(first,(i&1)==0?ZERO:ONE,second,i<2?ZERO:ONE);
  }
  List<IProperty<?>> properties() { return Arrays.asList(first,second); }
  StateTable table() { return StateTable.forContainer(all,properties()); }
  void verify(StateTable table) {
   for(int i=0;i<states.length;i++) {
    int index=table.indexOf(values(i));
    assert index==i : "expected distinct dense indices in first-occurrence order";
    assert table.with(index,first,new Value(0))==states[i&2] : "wrong first-axis zero state";
    assert table.with(index,first,new Value(1))==states[i|1] : "wrong first-axis one state";
    assert table.with(index,second,new Value(0))==states[i&1] : "wrong second-axis zero state";
    assert table.with(index,second,new Value(1))==states[i|2] : "wrong second-axis one state";
   }
  }
 }
 static void duplicates() {
  Container c=new Container(new Property(ZERO,new Value(0),ONE,new Value(1)));
  StateTable table=c.table();
  c.verify(table);
  assert c.table()==table : "same map did not reuse table";
  assert table.with(0,c.first,new Value(2))==null : "disallowed value must remain a miss";
  assert table.with(0,new Property(ZERO,ONE),ZERO)==null : "absent property must remain a miss";
 }
 static void initialization() throws Exception {
  Container c=new Container(new Property(ZERO,ONE));
  Container other=new Container(c.first);
  // Give the rejected replacement the same keys but distinct state identities.
  Map<Map<IProperty<?>,Comparable<?>>,IBlockState> replacement=new LinkedHashMap<>();
  for(int i=0;i<c.states.length;i++) replacement.put(c.values(i),other.states[i]);
  State state=c.states[0];
  Class<?> mixin=StateImplementationMixin.class;
  Field properties=mixin.getDeclaredField("properties");
  properties.setAccessible(true);
  properties.set(state,c.values(0));
  Method build=mixin.getDeclaredMethod("liteoptimizer$buildTable",Map.class,CallbackInfo.class);
  build.setAccessible(true);
  Method neighbour=mixin.getDeclaredMethod("liteoptimizer$neighbour",ImmutableTable.class,Object.class,Object.class);
  neighbour.setAccessible(true);
  CallbackInfo first=new CallbackInfo("buildPropertyValueTable",true);
  build.invoke(state,c.all,first);
  assert first.isCancelled() : "first build must cancel vanilla table allocation";
  assert neighbour.invoke(state,null,c.second,ONE)==c.states[2];
  StateTable original=c.table();
  CallbackInfo second=new CallbackInfo("buildPropertyValueTable",true);
  try {
   build.invoke(state,replacement,second);
   throw new AssertionError("second build accepted");
  } catch (InvocationTargetException e) {
   Throwable cause=e.getCause();
   if(cause.getClass()!=IllegalStateException.class || cause.getMessage()!=null) throw e;
  }
  assert !second.isCancelled() : "rejected build must not cancel the callback";
  assert c.table()==original : "rejected build replaced the shared cache entry";
  assert neighbour.invoke(state,null,c.second,ONE)==c.states[2] : "rejected build replaced the first table";
  assert neighbour.invoke(state,null,c.second,new Value(2))==null : "disallowed value must still reach vanilla's error path";
  assert neighbour.invoke(state,null,new Property(ZERO,ONE),ONE)==null : "unknown property must remain a miss";
 }
 static void await(CountDownLatch latch) {
  try {
   if(!latch.await(3,TimeUnit.SECONDS)) throw new AssertionError("cache harness latch timed out");
  } catch(InterruptedException e) { throw new AssertionError(e); }
 }
 static Thread start(FutureTask<?> task) {
  Thread t=new Thread(task);
  t.setDaemon(true);
  t.start();
  return t;
 }
 static void publication() throws Exception {
  Container c=new Container(new Property(ZERO,ONE));
  CountDownLatch entered=new CountDownLatch(1),resume=new CountDownLatch(1);
  FutureTask<StateTable> a=new FutureTask<>(()->StateTable.forContainer(c.all,()->{
   entered.countDown();
   await(resume);
   return c.properties().iterator();
  }));
  start(a);
  FutureTask<StateTable> b=new FutureTask<>(c::table);
  try {
   await(entered);
   Thread contender=start(b);
   // Let the second call reach the cache while the first is still constructing.
   long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
   while(!b.isDone() && contender.getState()!=Thread.State.BLOCKED) {
    if(System.nanoTime()>=deadline) throw new AssertionError("second cache lookup did not reach the cache");
    Thread.yield();
   }
  } finally {
   resume.countDown();
  }
  StateTable first=a.get(3,TimeUnit.SECONDS),second=b.get(3,TimeUnit.SECONDS);
  assert first==second : "concurrent lookups for one container published two tables";
  c.verify(first);
  for(String name : Arrays.asList("lastMap","lastTable")) {
   java.lang.reflect.Field field=StateTable.class.getDeclaredField(name);
   field.setAccessible(true);
   Object entry=field.get(null);
   assert entry instanceof java.lang.ref.WeakReference : name+" pins the last container";
   ((java.lang.ref.WeakReference<?>)entry).clear();
   StateTable rebuilt=c.table();
   c.verify(rebuilt);
   assert rebuilt==c.table() : "live table must be reused";
  }

  CyclicBarrier startTogether=new CyclicBarrier(2);
  FutureTask<Void> left=new FutureTask<>(()->verifyContainers(startTogether));
  FutureTask<Void> right=new FutureTask<>(()->verifyContainers(startTogether));
  start(left);
  start(right);
  left.get(5,TimeUnit.SECONDS);
  right.get(5,TimeUnit.SECONDS);
 }
 static Void verifyContainers(CyclicBarrier startTogether) throws Exception {
  startTogether.await(3,TimeUnit.SECONDS);
  for(int i=0;i<1000;i++) {
   Container c=new Container(new Property(ZERO,ONE));
   c.verify(c.table());
  }
  return null;
 }
 public static void main(String[] args) throws Exception {
  switch(args[0]) {
   case "state-duplicates": duplicates(); break;
   case "state-reinitialization": initialization(); break;
   case "state-publication": publication(); break;
   default: throw new AssertionError(args[0]);
  }
  System.out.println(args[0]+" check passed");
 }
}
''',
    'WorkerCheck.java': r'''
import java.util.concurrent.*; import java.util.concurrent.atomic.*;
public class WorkerCheck {
 final Object jobNotifier=new Object();final AtomicBoolean running=new AtomicBoolean(true);
 int activeBuilds;
 final CountDownLatch polled=new CountDownLatch(1),resume=new CountDownLatch(1),notified=new CountDownLatch(1);
 final ConcurrentLinkedDeque<Object> buildQueue=new ConcurrentLinkedDeque<Object>() {
  boolean first=true;
  public Object poll(){Object job=super.poll();if(first){first=false;polled.countDown();try{if(!resume.await(2,TimeUnit.SECONDS))throw new AssertionError("poll stalled");}catch(InterruptedException e){throw new AssertionError(e);}}return job;}
 };
 class Worker {
 final AtomicBoolean running=WorkerCheck.this.running;
 WAIT_METHOD
 }
 void check(boolean stop) throws Exception {
  AtomicReference<Object> result=new AtomicReference<>();Object task=new Object();
  Thread worker=new Thread(()->result.set(new Worker().getNextJob()));worker.setDaemon(true);worker.start();
  assert polled.await(2,TimeUnit.SECONDS);
  Thread notifier=new Thread(()->{if(stop)running.set(false);else buildQueue.add(task);synchronized(jobNotifier){jobNotifier.notifyAll();}notified.countDown();});
  notifier.setDaemon(true);notifier.start();
  // Old code allows notification to finish while the worker is between poll and wait.
  notified.await(100,TimeUnit.MILLISECONDS);resume.countDown();
  notifier.join(2000);worker.join(2000);
  boolean stuck=worker.isAlive();
  if(stuck){synchronized(jobNotifier){jobNotifier.notifyAll();}worker.join(2000);}
  assert !stuck : "worker missed "+(stop?"shutdown":"task")+" notification";
  assert stop || result.get()==task : "queued task not returned";
  assert activeBuilds == (stop ? 0 : 1) : "queued-to-active handoff was not counted";
 }
 public static void main(String[] args) throws Exception {new WorkerCheck().check(args[0].equals("stop"));System.out.println("worker "+args[0]+" check passed");}
}
'''.replace('WAIT_METHOD', wait_method),
    'ThreadCountCheck.java': '''public class ThreadCountCheck {
 static int requestedThreads;
 static int getOptimalThreadCount(){return 2;} static int getMaxThreadCount(){return 4;}
 THREAD_METHOD
 public static void main(String[] args){
  requestedThreads=-1;assert getThreadCount()==2 : "negative worker count must use automatic setting";
  requestedThreads=0;assert getThreadCount()==2;
  requestedThreads=1;assert getThreadCount()==1;
  requestedThreads=100;assert getThreadCount()==4;
  System.out.println("worker count check passed");
 }
}'''.replace('THREAD_METHOD', thread_method),
}

with tempfile.TemporaryDirectory(prefix='audit-regressions-') as d:
    scratch = Path(d)
    sources = []
    for name, content in stubs.items():
        path = scratch / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content)
        sources.append(str(path))
    for name in ('memory/StateTable.java', 'mixin/memory/blockstate_property_storage/StateImplementationMixin.java',
                 'world/EntityTypeCounts.java', 'world/ICountedEntity.java',
                 'world/ICountingWorld.java', 'world/FurnaceRecipeMemo.java',
                 'mixin/world/furnace_recipe_cache/FurnaceRecipesMixin.java',
                 'mixin/world/entity_type_counts/EntityLivingMixin.java'):
        path = src / 'dev/froyln/liteoptimizer' / name
        if name.endswith('EntityLivingMixin.java'):
            copy = scratch / path.name
            copy.write_text(path.read_text().replace('private EntityLivingMixin(', 'protected EntityLivingMixin('))
            path = copy
        sources.append(str(path))
    subprocess.run([javac, '-proc:none', '-cp', classpath, '-d', d, *sources], check=True)
    failed = []
    for main, case in [('CacheCheck', 'states'), ('CacheCheck', 'persistence'), ('CacheCheck', 'recipes'),
                       ('WorkerCheck', 'task'), ('WorkerCheck', 'stop'), ('ThreadCountCheck', 'threads'),
                       ('StateTableCheck', 'state-duplicates'), ('StateTableCheck', 'state-reinitialization'),
                       ('StateTableCheck', 'state-publication')]:
        result = subprocess.run([java, '-ea', '-cp', d + ':' + classpath, main, case], timeout=15)
        if result.returncode:
            failed.append(case)
    if failed:
        raise SystemExit('Failed checks: ' + ', '.join(failed))
