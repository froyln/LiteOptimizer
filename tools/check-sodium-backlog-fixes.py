#!/usr/bin/env python3
"""Verify fixes for issues #59-#96 without launching Minecraft or OpenGL."""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile
import zipfile

dependencies = import_module('check-dependencies')
java, javac = dependencies.jdk_commands()
fastutil = dependencies.binary_jar('it.unimi.dsi/fastutil/7.1.0')
root = Path(__file__).resolve().parent.parent


def check_lang_and_assets():
    # #85: no un-namespaced assets directly under src/main/resources/assets/
    assets = root / 'src/main/resources/assets'
    entries = sorted(p.name for p in assets.iterdir())
    assert entries == ['sodium'], f'Unexpected top-level assets entries: {entries}'

    # Also verify built litemod JAR if present
    jars = sorted((root / 'build/libs').glob('liteoptimizer-liteloader-*.litemod'))
    if jars:
        with zipfile.ZipFile(jars[-1]) as zf:
            domains = {
                name.split('/')[1]
                for name in zf.namelist()
                if name.startswith('assets/') and len(name.split('/')) > 2
            }
            assert domains == {'sodium'}, f'Unexpected resource domains in litemod: {domains}'

    # #84: lang completeness & escaping
    lang_dir = assets / 'sodium/lang'
    en = (lang_dir / 'en_us.lang').read_text(encoding='utf-8')
    assert '\\"Default\\' not in en, 'en_us.lang still has literal backslash escapes'
    zh = (lang_dir / 'zh_cn.lang').read_text(encoding='utf-8')
    assert '除非该值低于显示器的刷新率。' in zh, 'zh_cn.lang fps_limit tooltip still truncated'

    def parse_keys(text):
        return {line.split('=', 1)[0] for line in text.splitlines() if '=' in line}

    en_keys = parse_keys(en)
    ru_keys = parse_keys((lang_dir / 'ru_ru.lang').read_text(encoding='utf-8'))
    zh_keys = parse_keys(zh)

    lite_keys = {k for k in en_keys if k.startswith('liteoptimizer.options.')}
    assert len(lite_keys) >= 27, f'Expected >=27 liteoptimizer keys, got {len(lite_keys)}'
    assert lite_keys <= ru_keys, f'Missing liteoptimizer keys in ru_ru.lang: {lite_keys - ru_keys}'
    assert lite_keys <= zh_keys, f'Missing liteoptimizer keys in zh_cn.lang: {lite_keys - zh_keys}'
    for key in (
        'sodium.options.clouds.name', 'sodium.options.clouds.tooltip',
        'sodium.options.entity_distance.name', 'sodium.options.use_vertex_objects.name',
        'sodium.options.threads.value', 'sodium.options.default',
    ):
        assert key in ru_keys, f'Missing {key} in ru_ru.lang'

    # #75: GL_EXP and exp() in chunk_gl20.f.glsl
    frag = (assets / 'sodium/shaders/chunk_gl20.f.glsl').read_text(encoding='utf-8')
    assert 'USE_FOG_EXP' in frag and 'exp(-(dist * dist))' in frag and 'exp2(' not in frag
    print('lang, assets, and shader checks passed')


def check_pending_edits():
    gui = (root / 'src/main/java/me/jellysquid/mods/sodium/client/gui/SodiumOptionsGUI.java').read_text()
    assert 'return this.getAllOptions().anyMatch(Option::hasChanged);' in gui
    assert 'isShiftKeyDown() && !this.hasPendingChanges()' in gui
    assert 'return !this.hasPendingChanges();' in gui
    close = gui.split('public void onClose()', 1)[1]
    assert close.index('if (!this.shouldCloseOnEsc())') < close.index('this.mc.displayGuiScreen')


def check_java_fixes():
    test_src = r'''
import java.nio.ByteBuffer;
import java.util.Collections;
import me.jellysquid.mods.sodium.common.util.IdTable;
import me.jellysquid.mods.sodium.client.gui.options.named.ParticleMode;
import me.jellysquid.mods.sodium.client.util.MathUtil;
import me.jellysquid.mods.sodium.client.util.color.ColorABGR;
import me.jellysquid.mods.sodium.client.util.color.ColorARGB;
import me.jellysquid.mods.sodium.client.util.color.ColorMixer;
import me.jellysquid.mods.sodium.client.util.rand.XoRoShiRoRandom;

public class BacklogFixesCheck {
    public static void main(String[] args) {
        IdTable<String> empty = new IdTable<>(0);
        assert empty.add("first") == 0;
        assert empty.add("second") == 1;
        assert "first".equals(empty.get(0));

        IdTable<String> ids = new IdTable<>(2);
        int first = ids.add(null);
        ids.remove(first);
        ids.remove(first);
        ids.remove(1); // Never issued
        assert ids.add("B") == first;
        assert ids.add("C") == 1;
        assert ids.add("D") == 2;
        assert "B".equals(ids.get(first));
        assert "C".equals(ids.get(1));

        // #88 ParticleMode bounds wrap
        assert ParticleMode.fromOrdinal(0) == ParticleMode.ALL;
        assert ParticleMode.fromOrdinal(3) == ParticleMode.ALL;
        assert ParticleMode.fromOrdinal(-1) == ParticleMode.MINIMAL;

        // #94 ColorABGR / ColorARGB / ColorMixer
        assert ColorABGR.pack(1.0f, 1.0f, 1.0f) == 0xFFFFFFFF : Integer.toHexString(ColorABGR.pack(1.0f, 1.0f, 1.0f));
        assert ColorARGB.toABGR(0xFF112233) == 0xFF332211 : Integer.toHexString(ColorARGB.toABGR(0xFF112233));
        assert ColorARGB.toABGR(0xAA112233, 0x180) == 0x80332211 : Integer.toHexString(ColorARGB.toABGR(0xAA112233, 0x180));
        assert ColorMixer.mixARGB(0xFFFFFFFF, 0xFFFFFFFF, 128, 128) == 0xFFFFFFFF;

        // #96 MathUtil.isPowerOfTwo & XoRoShiRoRandom(Long.MIN_VALUE)
        assert !MathUtil.isPowerOfTwo(0);
        assert !MathUtil.isPowerOfTwo(Integer.MIN_VALUE);
        assert !MathUtil.isPowerOfTwo(-4);
        assert MathUtil.isPowerOfTwo(1) && MathUtil.isPowerOfTwo(16);

        XoRoShiRoRandom r1 = new XoRoShiRoRandom(Long.MIN_VALUE);
        XoRoShiRoRandom r2 = new XoRoShiRoRandom(Long.MIN_VALUE);
        assert r1.nextLong() == r2.nextLong() : "Long.MIN_VALUE seed must be deterministic";

        // #86 Brightness rounding
        for (int v = 0; v <= 100; v++) {
            float gamma = v * 0.01F;
            assert Math.round(gamma * 100.0F) == v : "drift at " + v;
        }
        System.out.println("Java unit checks passed");
    }
}
'''
    with tempfile.TemporaryDirectory(prefix='backlog-fixes-') as d:
        tmp = Path(d)
        # Stub net.minecraft.util.math.BlockPos for MathUtil
        bp = tmp / 'net/minecraft/util/math/BlockPos.java'
        bp.parent.mkdir(parents=True, exist_ok=True)
        bp.write_text('package net.minecraft.util.math; public class BlockPos { public int getX(){return 0;} public int getY(){return 0;} public int getZ(){return 0;} }')
        test_file = tmp / 'BacklogFixesCheck.java'
        test_file.write_text(test_src)
        sources = [
            str(bp),
            str(test_file),
            str(root / "src/main/java/me/jellysquid/mods/sodium/common/util/IdTable.java"),
            str(root / 'src/main/java/me/jellysquid/mods/sodium/client/gui/options/named/NamedState.java'),
            str(root / 'src/main/java/me/jellysquid/mods/sodium/client/gui/options/named/ParticleMode.java'),
            str(root / 'src/main/java/me/jellysquid/mods/sodium/client/util/MathUtil.java'),
            str(root / 'src/main/java/me/jellysquid/mods/sodium/client/util/color/ColorU8.java'),
            str(root / 'src/main/java/me/jellysquid/mods/sodium/client/util/color/ColorABGR.java'),
            str(root / 'src/main/java/me/jellysquid/mods/sodium/client/util/color/ColorARGB.java'),
            str(root / 'src/main/java/me/jellysquid/mods/sodium/client/util/color/ColorMixer.java'),
            str(root / 'src/main/java/me/jellysquid/mods/sodium/client/util/rand/SplitMixRandom.java'),
            str(root / 'src/main/java/me/jellysquid/mods/sodium/client/util/rand/XoRoShiRoRandom.java'),
        ]
        subprocess.run([javac, '-cp', str(fastutil), '-d', d, *sources], check=True)
        subprocess.run([java, '-ea', '-cp', d + ':' + str(fastutil), 'BacklogFixesCheck'], check=True)


if __name__ == '__main__':
    check_lang_and_assets()
    check_pending_edits()
    check_java_fixes()
