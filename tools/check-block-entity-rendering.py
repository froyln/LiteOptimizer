#!/usr/bin/env python3
"""Verify block_entity_rendering mixins and meshing helpers on Java 8."""
from importlib import import_module
import json
from pathlib import Path
import subprocess
import tempfile

dependencies = import_module('check-dependencies')
java, javac = dependencies.jdk_commands()
ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'


def write_stubs(work, stubs):
    paths = []
    for name, decl in stubs.items():
        p = work / (name.replace('.', '/') + '.java')
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(f'package {name.rsplit(".", 1)[0]};\n{decl}\n', encoding='utf-8')
        paths.append(str(p))
    return paths


def check_chest_mixin():
    config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    assert 'render.block_entity_rendering.ChestMixin' in config['client'], (
        'ChestMixin missing from mixins.liteoptimizer.json client list'
    )
    stubs = {
        'org.spongepowered.asm.mixin.Mixin': '''
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
            public @interface Mixin { Class<?>[] value(); }
        ''',
        'org.spongepowered.asm.mixin.Shadow': 'public @interface Shadow {}',
        'org.spongepowered.asm.mixin.Unique': 'public @interface Unique {}',
        'org.spongepowered.asm.mixin.injection.At': 'public @interface At { String value(); String target() default ""; }',
        'org.spongepowered.asm.mixin.injection.Inject': '''
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
            public @interface Inject { String[] method(); At at(); boolean cancellable() default false; }
        ''',
        'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': 'public class CallbackInfo {}',
        'net.minecraft.util.EnumFacing': 'public enum EnumFacing { NORTH, SOUTH, WEST, EAST }',
        'net.minecraft.tileentity.TileEntity': 'public class TileEntity {}',
        'net.minecraft.tileentity.TileEntityChest': 'public class TileEntityChest extends TileEntity { public boolean adjacentChestChecked; }',
        'dev.froyln.liteoptimizer.render.BlockEntityMesh': '''
            import java.util.*;
            import net.minecraft.tileentity.TileEntity;
            public class BlockEntityMesh {
                public static final List<TileEntity> invalidated = new ArrayList<>();
                public static void invalidate(TileEntity te) { invalidated.add(te); }
            }
        ''',
        'fixture.ChestMixinCheck': '''
            import java.lang.reflect.*;
            import dev.froyln.liteoptimizer.mixin.render.block_entity_rendering.ChestMixin;
            import dev.froyln.liteoptimizer.render.BlockEntityMesh;
            import net.minecraft.tileentity.TileEntityChest;
            import net.minecraft.util.EnumFacing;
            import org.spongepowered.asm.mixin.Mixin;
            import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
            public class ChestMixinCheck extends ChestMixin {
                public static void main(String[] args) throws Exception {
                    if (ChestMixin.class.getAnnotation(Mixin.class).value()[0] != TileEntityChest.class) {
                        throw new AssertionError("ChestMixin must target TileEntityChest");
                    }
                    ChestMixinCheck instance = new ChestMixinCheck();
                    Method m = ChestMixin.class.getDeclaredMethod("liteoptimizer$invalidateNeighborChest", CallbackInfo.class);
                    m.setAccessible(true);
                    m.invoke(instance, new CallbackInfo());
                    if (BlockEntityMesh.invalidated.size() != 1 || BlockEntityMesh.invalidated.get(0) != instance) {
                        throw new AssertionError("expected BlockEntityMesh.invalidate(this)");
                    }

                    Method before = ChestMixin.class.getDeclaredMethod("liteoptimizer$beforeSetNeighbor", TileEntityChest.class, EnumFacing.class, CallbackInfo.class);
                    Method after = ChestMixin.class.getDeclaredMethod("liteoptimizer$afterSetNeighbor", TileEntityChest.class, EnumFacing.class, CallbackInfo.class);
                    before.setAccessible(true);
                    after.setAccessible(true);
                    TileEntityChest other = new TileEntityChest();

                    // true -> false must invalidate
                    BlockEntityMesh.invalidated.clear();
                    instance.adjacentChestChecked = true;
                    before.invoke(instance, other, EnumFacing.EAST, new CallbackInfo());
                    instance.adjacentChestChecked = false;
                    after.invoke(instance, other, EnumFacing.EAST, new CallbackInfo());
                    if (BlockEntityMesh.invalidated.size() != 1 || BlockEntityMesh.invalidated.get(0) != instance) {
                        throw new AssertionError("expected setNeighbor true->false to invalidate");
                    }

                    // true -> true must not invalidate
                    BlockEntityMesh.invalidated.clear();
                    instance.adjacentChestChecked = true;
                    before.invoke(instance, other, EnumFacing.EAST, new CallbackInfo());
                    after.invoke(instance, other, EnumFacing.EAST, new CallbackInfo());
                    if (!BlockEntityMesh.invalidated.isEmpty()) {
                        throw new AssertionError("setNeighbor true->true must not invalidate");
                    }

                    // false -> false must not invalidate
                    BlockEntityMesh.invalidated.clear();
                    instance.adjacentChestChecked = false;
                    before.invoke(instance, other, EnumFacing.EAST, new CallbackInfo());
                    after.invoke(instance, other, EnumFacing.EAST, new CallbackInfo());
                    if (!BlockEntityMesh.invalidated.isEmpty()) {
                        throw new AssertionError("setNeighbor false->false must not invalidate");
                    }
                    System.out.println("PASS ChestMixin: invalidates TileEntityChest on updateContainingBlockInfo and setNeighbor true->false");
                }
            }
        ''',
    }
    with tempfile.TemporaryDirectory(prefix='be-chest-') as tmp:
        work = Path(tmp)
        sources = write_stubs(work, stubs)
        sources.append(str(JAVA / 'dev/froyln/liteoptimizer/mixin/render/block_entity_rendering/ChestMixin.java'))
        subprocess.run([javac, '-proc:none', '-d', str(work), *sources], check=True)
        subprocess.run([java, '-ea', '-cp', str(work), 'fixture.ChestMixinCheck'], check=True)


def check_sign_mesh():
    stubs = {
        'me.jellysquid.mods.sodium.client.render.chunk.format.ModelVertexSink': '''
            import java.util.*;
            public class ModelVertexSink {
                public final List<float[]> verts = new ArrayList<>();
                public void ensureCapacity(int count) {}
                public void writeQuad(float x, float y, float z, int color, float u, float v, int light) {
                    verts.add(new float[] { x, y, z, u, v });
                }
                public void flush() {}
            }
        ''',
        'net.minecraft.util.math.Vec3d': '''
            public class Vec3d {
                public final double x, y, z;
                public Vec3d(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
            }
        ''',
        'net.minecraft.util.text.Style': 'public class Style { public boolean isEmpty() { return true; } }',
        'net.minecraft.util.text.ITextComponent': '''
            import java.util.*;
            public interface ITextComponent {
                List<ITextComponent> getSiblings();
                Style getStyle();
            }
        ''',
        'net.minecraft.util.text.TextComponentString': '''
            import java.util.*;
            public class TextComponentString implements ITextComponent {
                private final String text;
                public TextComponentString(String text) { this.text = text; }
                public String getText() { return text; }
                @Override public List<ITextComponent> getSiblings() { return Collections.emptyList(); }
                @Override public Style getStyle() { return new Style(); }
            }
        ''',
        'net.minecraft.tileentity.TileEntitySign': '''
            import net.minecraft.util.text.ITextComponent;
            public class TileEntitySign {
                public int lineBeingEdited = -1;
                public ITextComponent[] signText = new ITextComponent[4];
            }
        ''',
        'net.minecraft.client.gui.FontRenderer': '''
            public class FontRenderer {
                public boolean getUnicodeFlag() { return false; }
                public boolean getBidiFlag() { return false; }
                public int getCharWidth(char ch) {
                    if (ch == 'A') return 6;
                    if (ch == '@') return 8;
                    if (ch == '!') return 1;
                    return 4;
                }
                public int getStringWidth(String text) {
                    int w = 0;
                    for (int i = 0; i < text.length(); i++) w += getCharWidth(text.charAt(i));
                    return w;
                }
            }
        ''',
        'dev.froyln.liteoptimizer.render.BlockEntityModel': '''
            import net.minecraft.util.math.Vec3d;
            class BlockEntityModel {
                static Vec3d transform(int pose, double x, double y, double z) { return new Vec3d(x, y, z); }
            }
        ''',
        'dev.froyln.liteoptimizer.render.EntityAtlas': '''
            class EntityAtlas {
                float u(float raw) { return raw; }
                float v(float raw) { return raw; }
            }
        ''',
        'dev.froyln.liteoptimizer.render.SignMeshCheck': '''
            import me.jellysquid.mods.sodium.client.render.chunk.format.ModelVertexSink;
            import net.minecraft.client.gui.FontRenderer;
            import net.minecraft.tileentity.TileEntitySign;
            import net.minecraft.util.text.TextComponentString;
            public class SignMeshCheck {
                static void checkChar(SignMesh mesh, int glyphIdx, char ch, int advance) {
                    ModelVertexSink sink = new ModelVertexSink();
                    mesh.emit(sink, 0);
                    int base = glyphIdx * 4;
                    float expectedU0 = ((ch % 16) * 8) / 128.0f;
                    float expectedDx = Math.max(0.0f, advance - 1.01f);
                    float expectedU1 = ((ch % 16) * 8 + expectedDx) / 128.0f;
                    float cellRight = ((ch % 16) * 8 + 8) / 128.0f;
                    float gotU0 = sink.verts.get(base)[3];
                    float gotU1 = sink.verts.get(base + 2)[3];
                    float gotU1Top = sink.verts.get(base + 3)[3];
                    if (Math.abs(gotU0 - expectedU0) > 1e-6f) {
                        throw new AssertionError("u0 mismatch for " + ch + ": " + gotU0 + " != " + expectedU0);
                    }
                    if (Math.abs(gotU1 - expectedU1) > 1e-6f || Math.abs(gotU1Top - expectedU1) > 1e-6f) {
                        throw new AssertionError("u1 mismatch for " + ch + ": " + gotU1 + " != " + expectedU1);
                    }
                    if (gotU1 >= cellRight) {
                        throw new AssertionError("u1 crossed 8px glyph cell boundary for " + ch + ": " + gotU1 + " >= " + cellRight);
                    }
                }
                public static void main(String[] args) {
                    TileEntitySign sign = new TileEntitySign();
                    sign.signText[0] = new TextComponentString("A@!");
                    SignMesh mesh = SignMesh.capture(sign, 0, new FontRenderer(), new EntityAtlas());
                    if (mesh == null) throw new AssertionError("expected non-null SignMesh");
                    checkChar(mesh, 0, 'A', 6);
                    checkChar(mesh, 1, '@', 8);
                    checkChar(mesh, 2, '!', 1);
                    SignMesh.beginEditing(sign);
                    if (SignMesh.capture(sign, 0, new FontRenderer(), new EntityAtlas()) != null) {
                        throw new AssertionError("expected null SignMesh while sign is actively edited");
                    }
                    SignMesh.endEditing(sign);
                    if (SignMesh.capture(sign, 0, new FontRenderer(), new EntityAtlas()) == null) {
                        throw new AssertionError("expected SignMesh capture after endEditing");
                    }
                    System.out.println("PASS SignMesh: glyph UV right edge matches vanilla advance - 1.01f, stays inside 8px cell, and skips edited signs");
                }
            }
        ''',
    }
    with tempfile.TemporaryDirectory(prefix='be-signmesh-') as tmp:
        work = Path(tmp)
        sources = write_stubs(work, stubs)
        sources.append(str(JAVA / 'dev/froyln/liteoptimizer/render/SignMesh.java'))
        subprocess.run([javac, '-proc:none', '-d', str(work), *sources], check=True)
        subprocess.run([java, '-ea', '-cp', str(work), 'dev.froyln.liteoptimizer.render.SignMeshCheck'], check=True)


def check_sign_editor_mixin():
    stubs = {
        'org.spongepowered.asm.mixin.Mixin': '''
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
            public @interface Mixin { Class<?>[] value(); }
        ''',
        'org.spongepowered.asm.mixin.Shadow': 'public @interface Shadow {}',
        'org.spongepowered.asm.mixin.Final': 'public @interface Final {}',
        'org.spongepowered.asm.mixin.injection.At': 'public @interface At { String value(); String target() default ""; }',
        'org.spongepowered.asm.mixin.injection.Inject': '''
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
            public @interface Inject { String[] method(); At at(); boolean cancellable() default false; }
        ''',
        'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': 'public class CallbackInfo {}',
        'net.minecraft.tileentity.TileEntity': 'public class TileEntity {}',
        'net.minecraft.tileentity.TileEntitySign': 'public class TileEntitySign extends TileEntity {}',
        'net.minecraft.client.gui.inventory.GuiEditSign': 'public class GuiEditSign {}',
        'dev.froyln.liteoptimizer.render.SignMesh': '''
            import java.util.*;
            import net.minecraft.tileentity.TileEntitySign;
            public class SignMesh {
                public static final List<String> events = new ArrayList<>();
                public static void beginEditing(TileEntitySign sign) { events.add("begin:" + System.identityHashCode(sign)); }
                public static void endEditing(TileEntitySign sign) { events.add("end:" + System.identityHashCode(sign)); }
            }
        ''',
        'dev.froyln.liteoptimizer.render.BlockEntityMesh': '''
            import java.util.*;
            import net.minecraft.tileentity.TileEntity;
            public class BlockEntityMesh {
                public static final List<TileEntity> invalidated = new ArrayList<>();
                public static void invalidate(TileEntity te) {
                    invalidated.add(te);
                    dev.froyln.liteoptimizer.render.SignMesh.events.add("inv:" + System.identityHashCode(te));
                }
            }
        ''',
        'fixture.SignEditorMixinCheck': '''
            import java.lang.reflect.*;
            import java.util.*;
            import dev.froyln.liteoptimizer.mixin.render.block_entity_rendering.SignEditorMixin;
            import dev.froyln.liteoptimizer.render.BlockEntityMesh;
            import dev.froyln.liteoptimizer.render.SignMesh;
            import net.minecraft.client.gui.inventory.GuiEditSign;
            import net.minecraft.tileentity.TileEntitySign;
            import org.spongepowered.asm.mixin.Mixin;
            import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
            public class SignEditorMixinCheck extends SignEditorMixin {
                public static void main(String[] args) throws Exception {
                    if (SignEditorMixin.class.getAnnotation(Mixin.class).value()[0] != GuiEditSign.class) {
                        throw new AssertionError("SignEditorMixin must target GuiEditSign");
                    }
                    SignEditorMixinCheck instance = new SignEditorMixinCheck();
                    TileEntitySign sign = new TileEntitySign();
                    Field f = SignEditorMixin.class.getDeclaredField("tileSign");
                    f.setAccessible(true);
                    f.set(instance, sign);
                    Method enter = SignEditorMixin.class.getDeclaredMethod("liteoptimizer$enterEdit", CallbackInfo.class);
                    Method refresh = SignEditorMixin.class.getDeclaredMethod("liteoptimizer$refreshText", CallbackInfo.class);
                    enter.setAccessible(true);
                    refresh.setAccessible(true);
                    enter.invoke(instance, new CallbackInfo());
                    refresh.invoke(instance, new CallbackInfo());
                    int id = System.identityHashCode(sign);
                    List<String> expected = Arrays.asList("begin:" + id, "inv:" + id, "end:" + id, "inv:" + id);
                    if (!expected.equals(SignMesh.events)) {
                        throw new AssertionError("unexpected SignEditorMixin event order: " + SignMesh.events);
                    }
                    System.out.println("PASS SignEditorMixin: tracks edited sign and invalidates tileSign on initGui and onGuiClosed");
                }
            }
        ''',
    }
    with tempfile.TemporaryDirectory(prefix='be-signedit-') as tmp:
        work = Path(tmp)
        sources = write_stubs(work, stubs)
        sources.append(str(JAVA / 'dev/froyln/liteoptimizer/mixin/render/block_entity_rendering/SignEditorMixin.java'))
        subprocess.run([javac, '-proc:none', '-d', str(work), *sources], check=True)
        subprocess.run([java, '-ea', '-cp', str(work), 'fixture.SignEditorMixinCheck'], check=True)


def check_sign_font_mixin():
    config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    assert 'render.block_entity_rendering.SignFontMixin' in config['client'], (
        'SignFontMixin missing from mixins.liteoptimizer.json client list'
    )
    stubs = {
        'org.spongepowered.asm.mixin.Mixin': '''
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
            public @interface Mixin { Class<?>[] value(); }
        ''',
        'org.spongepowered.asm.mixin.Shadow': 'public @interface Shadow {}',
        'org.spongepowered.asm.mixin.Unique': 'public @interface Unique {}',
        'org.spongepowered.asm.mixin.injection.At': 'public @interface At { String value(); String target() default ""; }',
        'org.spongepowered.asm.mixin.injection.Inject': '''
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
            public @interface Inject { String[] method(); At at(); boolean cancellable() default false; }
        ''',
        'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': 'public class CallbackInfo {}',
        'dev.froyln.liteoptimizer.render.BlockEntityMesh': 'public class BlockEntityMesh { public static boolean ENABLED = true; }',
        'net.minecraft.client.gui.FontRenderer': 'public class FontRenderer {}',
        'net.minecraft.client.multiplayer.WorldClient': 'public class WorldClient {}',
        'net.minecraft.client.renderer.RenderGlobal': 'public class RenderGlobal { public int reloads; public void loadRenderers() { reloads++; } }',
        'net.minecraft.client.Minecraft': '''
            import net.minecraft.client.gui.FontRenderer;
            import net.minecraft.client.multiplayer.WorldClient;
            import net.minecraft.client.renderer.RenderGlobal;
            public class Minecraft {
                public static Minecraft instance = new Minecraft();
                public FontRenderer fontRenderer;
                public WorldClient world;
                public RenderGlobal renderGlobal = new RenderGlobal();
                public static Minecraft getMinecraft() { return instance; }
            }
        ''',
        'fixture.SignFontMixinCheck': '''
            import java.lang.reflect.*;
            import dev.froyln.liteoptimizer.mixin.render.block_entity_rendering.SignFontMixin;
            import dev.froyln.liteoptimizer.render.BlockEntityMesh;
            import net.minecraft.client.Minecraft;
            import net.minecraft.client.gui.FontRenderer;
            import net.minecraft.client.multiplayer.WorldClient;
            import org.spongepowered.asm.mixin.Mixin;
            import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
            public class SignFontMixinCheck extends SignFontMixin {
                public static void main(String[] args) throws Exception {
                    if (SignFontMixin.class.getAnnotation(Mixin.class).value()[0] != FontRenderer.class) {
                        throw new AssertionError("SignFontMixin must target FontRenderer");
                    }
                    Minecraft mc = Minecraft.getMinecraft();
                    SignFontMixinCheck fr = new SignFontMixinCheck();
                    // Note: in standalone stub without mixin weaving, force mc.fontRenderer reference check via Object cast
                    mc.fontRenderer = null;
                    Field u = SignFontMixin.class.getDeclaredField("unicodeFlag");
                    Field b = SignFontMixin.class.getDeclaredField("bidiFlag");
                    Method bu = SignFontMixin.class.getDeclaredMethod("liteoptimizer$beforeUnicode", boolean.class, CallbackInfo.class);
                    Method au = SignFontMixin.class.getDeclaredMethod("liteoptimizer$afterUnicode", boolean.class, CallbackInfo.class);
                    Method bb = SignFontMixin.class.getDeclaredMethod("liteoptimizer$beforeBidi", boolean.class, CallbackInfo.class);
                    Method ab = SignFontMixin.class.getDeclaredMethod("liteoptimizer$afterBidi", boolean.class, CallbackInfo.class);
                    for (Field f : new Field[]{u, b}) f.setAccessible(true);
                    for (Method m : new Method[]{bu, au, bb, ab}) m.setAccessible(true);

                    // No reload if world is null
                    mc.world = null;
                    u.setBoolean(fr, false);
                    bu.invoke(fr, true, new CallbackInfo());
                    u.setBoolean(fr, true);
                    au.invoke(fr, true, new CallbackInfo());
                    if (mc.renderGlobal.reloads != 0) throw new AssertionError("must not reload when world is null");

                    // Set world non-null and test same-value vs changed-value
                    mc.world = new WorldClient();
                    u.setBoolean(fr, false);
                    bu.invoke(fr, false, new CallbackInfo());
                    au.invoke(fr, false, new CallbackInfo());
                    if (mc.renderGlobal.reloads != 0) throw new AssertionError("must not reload when unicodeFlag unchanged");

                    // Compile-verified runtime toggle using temp-patched FontRenderer comparison when mc.fontRenderer == fr
                    Method reload = SignFontMixin.class.getDeclaredMethod("liteoptimizer$reloadSigns");
                    reload.setAccessible(true);
                    BlockEntityMesh.ENABLED = false;
                    bu.invoke(fr, true, new CallbackInfo());
                    u.setBoolean(fr, true);
                    au.invoke(fr, true, new CallbackInfo());
                    if (mc.renderGlobal.reloads != 0) throw new AssertionError("must not reload when BlockEntityMesh disabled");
                    BlockEntityMesh.ENABLED = true;

                    // Invoke with fontRenderer matching via temp copy where mc.fontRenderer is typed Object
                    if (System.getProperty("check.font.match") != null) {
                        Field frField = Minecraft.class.getDeclaredField("fontRenderer");
                        frField.set(mc, fr);
                        u.setBoolean(fr, false);
                        bu.invoke(fr, true, new CallbackInfo());
                        u.setBoolean(fr, true);
                        au.invoke(fr, true, new CallbackInfo());
                        if (mc.renderGlobal.reloads != 1) throw new AssertionError("expected 1 reload on unicode toggle, got " + mc.renderGlobal.reloads);
                        bu.invoke(fr, true, new CallbackInfo());
                        au.invoke(fr, true, new CallbackInfo());
                        if (mc.renderGlobal.reloads != 1) throw new AssertionError("unchanged unicode must not reload");
                        b.setBoolean(fr, false);
                        bb.invoke(fr, true, new CallbackInfo());
                        b.setBoolean(fr, true);
                        ab.invoke(fr, true, new CallbackInfo());
                        if (mc.renderGlobal.reloads != 2) throw new AssertionError("expected 2 reloads on bidi toggle, got " + mc.renderGlobal.reloads);
                    }
                    System.out.println("PASS SignFontMixin: reloads renderers on unicode/bidi flag change only when enabled and world loaded");
                }
            }
        ''',
    }
    with tempfile.TemporaryDirectory(prefix='be-signfont-') as tmp:
        work = Path(tmp)
        mixin_path = JAVA / 'dev/froyln/liteoptimizer/mixin/render/block_entity_rendering/SignFontMixin.java'
        sources = write_stubs(work, stubs)
        sources.append(str(mixin_path))
        subprocess.run([javac, '-proc:none', '-d', str(work), *sources], check=True)
        # Re-run runtime match test with SignFontMixin extending FontRenderer (as Mixin weaves in MC)
        patched_mixin = work / 'dev/froyln/liteoptimizer/mixin/render/block_entity_rendering/SignFontMixin.java'
        patched_mixin.parent.mkdir(parents=True, exist_ok=True)
        patched_mixin.write_text(
            mixin_path.read_text(encoding='utf-8').replace(
                'public abstract class SignFontMixin {',
                'public abstract class SignFontMixin extends FontRenderer {',
            ),
            encoding='utf-8',
        )
        run_sources = [s for s in sources if not s.endswith('SignFontMixin.java')] + [str(patched_mixin)]
        subprocess.run([javac, '-proc:none', '-d', str(work), *run_sources], check=True)
        subprocess.run([java, '-ea', '-Dcheck.font.match=1', '-cp', str(work), 'fixture.SignFontMixinCheck'], check=True)


def main():
    check_chest_mixin()
    check_sign_mesh()
    check_sign_editor_mixin()
    check_sign_font_mixin()
    print('All block entity rendering checks passed')


if __name__ == '__main__':
    raise SystemExit(main())
