#!/usr/bin/env python3
"""Check #42's language click and F3+T hooks headlessly with Java 8 and cached MCP bytecode."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
MOD = 'dev.froyln.liteoptimizer'
PACKAGE = 'boot.fast_language_reload'
CLIENT = 'net.minecraft.client'
RES = f'{CLIENT}.resources'
HOOKS = ('MinecraftFastLanguageMixin', 'LanguageManagerFastMixin', 'MinecraftSearchTreeAccessor')
SCENARIOS = ('setter-throws', 'abandoned', 'unrelated-open', 'click', 'click-throws',
             'search-throws', 'other-redirect', 'other-redirect-throws')
STUBS = {
    f'{CLIENT}.gui.GuiLanguage': 'public class GuiLanguage {}',
    f'{RES}.IResourceManager': 'public interface IResourceManager {}',
    f'{RES}.IReloadableResourceManager': 'public interface IReloadableResourceManager extends IResourceManager {}',
    f'{RES}.Language': '''
        public class Language {
            public String getLanguageCode() { return "fr_fr"; }
        }
    ''',
    f'{RES}.LanguageManager': '''
        import check.LanguageReloadCheck;
        public class LanguageManager {
            public String current = "en_us";
            public boolean failReload;
            public void setCurrentLanguage(Language language) {
                LanguageReloadCheck.beforeSetLanguage(language);
                current = language.getLanguageCode();
            }
            public void onResourceManagerReload(IResourceManager resources) {
                LanguageReloadCheck.record("language", resources);
                if (failReload) throw LanguageReloadCheck.FAILURE;
                LanguageReloadCheck.afterLanguageReload(resources);
            }
        }
    ''',
    f'{CLIENT}.util.SearchTreeManager': '''
        import check.LanguageReloadCheck;
        import net.minecraft.client.resources.IResourceManager;
        public class SearchTreeManager {
            public boolean failReload;
            public void onResourceManagerReload(IResourceManager resources) {
                LanguageReloadCheck.record("search", resources);
                if (failReload) throw LanguageReloadCheck.FAILURE;
            }
        }
    ''',
    f'{CLIENT}.Minecraft': '''
        import check.LanguageReloadCheck;
        import dev.froyln.liteoptimizer.mixin.boot.fast_language_reload.MinecraftSearchTreeAccessor;
        import net.minecraft.client.resources.*;
        import net.minecraft.client.util.SearchTreeManager;
        public class Minecraft implements MinecraftSearchTreeAccessor {
            private static final Minecraft INSTANCE = new Minecraft();
            public Object currentScreen;
            public final IReloadableResourceManager resources = new IReloadableResourceManager() {};
            public final LanguageManager languages = new LanguageManager();
            public final SearchTreeManager search = new SearchTreeManager();
            public static Minecraft getMinecraft() { return INSTANCE; }
            public IResourceManager getResourceManager() { return resources; }
            public LanguageManager getLanguageManager() { return languages; }
            public SearchTreeManager liteoptimizer$getSearchTreeManager() { return search; }
            public void refreshResources() {
                if (LanguageReloadCheck.beforeRefresh()) return;
                LanguageReloadCheck.record("full", resources);
                languages.onResourceManagerReload(resources);
                search.onResourceManagerReload(resources);
            }
            public void processKeyF3T() { refreshResources(); }
        }
    ''',
    f'{MOD}.config.Config': '''
        public class Config {
            public static final Config LOG = new Config();
            public void info(String message, Object value) {}
        }
    ''',
    'check.LanguageReloadCheck': '''
        import java.io.IOException;
        import java.lang.reflect.*;
        import java.util.*;
        import net.minecraft.client.Minecraft;
        import net.minecraft.client.gui.GuiLanguage;
        import net.minecraft.client.resources.*;
        import org.spongepowered.asm.lib.ClassReader;
        import org.spongepowered.asm.lib.tree.*;
        import org.spongepowered.asm.mixin.injection.*;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
        import dev.froyln.liteoptimizer.mixin.boot.fast_language_reload.*;

        public final class LanguageReloadCheck {
            static final Minecraft MC = Minecraft.getMinecraft();
            static final List<String> EVENTS = new ArrayList<>();
            public static final RuntimeException FAILURE = new IllegalStateException("fixture reload failure");
            static final Object MINECRAFT_HOOK = new MinecraftFastLanguageMixin() {};
            static final Object LANGUAGE_HOOK = new LanguageManagerFastMixin() {};
            static final Method MARK = inject(LANGUAGE_HOOK, "setCurrentLanguage", "HEAD", "", false);
            static final Method LANGUAGE_RETURN = inject(LANGUAGE_HOOK, "onResourceManagerReload", "RETURN", "", false);
            static final Method CANCEL = inject(MINECRAFT_HOOK, "refreshResources", "HEAD", "", true);
            static final String LIST = "net.minecraft.client.gui.GuiLanguage$List";
            static final Method CLICK = redirect();
            static final Method CLICK_LOADED = inject(LANGUAGE_HOOK, "elementClicked(IZII)V", "INVOKE",
                "Lnet/minecraft/client/resources/LanguageManager;isCurrentLocaleUnicode()Z", false);

            static Method inject(Object receiver, String target, String at, String call, boolean cancellable) {
                for (Method method : receiver.getClass().getSuperclass().getDeclaredMethods()) {
                    Inject hook = method.getAnnotation(Inject.class);
                    if (hook != null && Arrays.asList(hook.method()).contains(target)) {
                        expect(hook.at().length == 1 && hook.at()[0].value().equals(at)
                            && hook.at()[0].target().equals(call) && hook.cancellable() == cancellable,
                            "wrong injection for " + target);
                        method.setAccessible(true);
                        return method;
                    }
                }
                return null;
            }
            static Method redirect() {
                for (Method method : MinecraftFastLanguageMixin.class.getDeclaredMethods()) {
                    Redirect hook = method.getAnnotation(Redirect.class);
                    if (hook == null) continue;
                    expect(Arrays.equals(hook.method(), new String[]{"elementClicked(IZII)V"})
                        && hook.at().value().equals("INVOKE")
                        && hook.at().target().equals("Lnet/minecraft/client/Minecraft;refreshResources()V")
                        && hook.require() == 0 && hook.expect() == 0 && hook.allow() == 1,
                        "wrong optional language-click redirect");
                    method.setAccessible(true);
                    return method;
                }
                return null;
            }
            static void call(Method method, Object receiver, Object... args) {
                if (method == null) return;
                try {
                    method.invoke(receiver, args);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof RuntimeException) throw (RuntimeException) cause;
                    if (cause instanceof Error) throw (Error) cause;
                    throw new AssertionError(cause);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }
            static void shadow(String fieldName, Object from) throws ReflectiveOperationException {
                Field field = MinecraftFastLanguageMixin.class.getDeclaredField(fieldName);
                field.setAccessible(true);
                field.set(MINECRAFT_HOOK, from);
            }
            public static void beforeSetLanguage(Language language) {
                call(MARK, LANGUAGE_HOOK, language, new CallbackInfo("setCurrentLanguage", false));
            }
            public static void afterLanguageReload(IResourceManager resources) {
                call(LANGUAGE_RETURN, LANGUAGE_HOOK, resources, new CallbackInfo("onResourceManagerReload", false));
            }
            public static boolean beforeRefresh() {
                CallbackInfo ci = new CallbackInfo("refreshResources", true);
                call(CANCEL, MINECRAFT_HOOK, ci);
                return ci.isCancelled();
            }
            public static void record(String event, IResourceManager resources) {
                expect(resources == MC.resources, "wrong resource manager");
                EVENTS.add(event);
            }
            static void expect(boolean condition, String message) {
                if (!condition) throw new AssertionError(message);
            }
            static void expectEvents(String label, String... expected) {
                expect(EVENTS.equals(Arrays.asList(expected)), label + ": expected " + Arrays.toString(expected)
                    + ", got " + EVENTS);
                EVENTS.clear();
            }
            static void click(boolean otherRedirect) {
                MC.languages.setCurrentLanguage(new Language());
                if (otherRedirect) MC.languages.onResourceManagerReload(MC.resources);
                else if (CLICK == null) MC.refreshResources();
                else call(CLICK, MINECRAFT_HOOK, MC);
                // Vanilla still runs the font/UI updates following the reload call.
                call(CLICK_LOADED, LANGUAGE_HOOK, new CallbackInfo("elementClicked", false));
                EVENTS.add("ui");
            }
            static void failedClick(boolean otherRedirect, boolean failSearch) {
                MC.languages.failReload = !failSearch;
                MC.search.failReload = failSearch;
                try {
                    click(otherRedirect);
                    throw new AssertionError("expected click to fail");
                } catch (RuntimeException e) {
                    expect(e == FAILURE, "wrong click exception");
                }
                MC.languages.failReload = MC.search.failReload = false;
                expectEvents("failed click", failSearch ? new String[]{"language", "search"} : new String[]{"language"});
            }
            static Map<String, Object> mixinValues(Class<?> type) throws IOException {
                // @Mixin uses CLASS retention in Mixin 0.7.4.
                ClassNode node = new ClassNode();
                new ClassReader(type.getName()).accept(node, ClassReader.SKIP_CODE);
                for (AnnotationNode annotation : node.invisibleAnnotations) {
                    if (!annotation.desc.equals("Lorg/spongepowered/asm/mixin/Mixin;")) continue;
                    Map<String, Object> values = new HashMap<>();
                    for (int i = 0; i < annotation.values.size(); i += 2)
                        values.put((String) annotation.values.get(i), annotation.values.get(i + 1));
                    return values;
                }
                throw new AssertionError("missing @Mixin on " + type.getName());
            }
            public static void main(String[] args) throws ReflectiveOperationException, IOException {
                expect(System.getProperty("java.specification.version").equals("1.8"), "Java 8 required");
                if (CANCEL != null) { // Exercise the original injected HEAD when reproducing RED.
                    shadow("resourceManager", MC.resources);
                    shadow("languageManager", MC.languages);
                    shadow("searchTreeManager", MC.search);
                } else {
                    Map<String, Object> redirect = mixinValues(MinecraftFastLanguageMixin.class);
                    Map<String, Object> search = mixinValues(LanguageManagerFastMixin.class);
                    expect(CLICK != null && CLICK_LOADED != null && MARK == null && LANGUAGE_RETURN == null,
                        "expected only language-click hooks");
                    expect(Collections.singletonList(LIST).equals(redirect.get("targets"))
                        && (Integer) redirect.getOrDefault("priority", 1000) < 1000
                        && Collections.singletonList(LIST).equals(search.get("targets")), "wrong language-list mixin targets");
                }
                MC.currentScreen = new GuiLanguage();
                switch (args[0]) {
                    case "setter-throws":
                        try {
                            MC.languages.setCurrentLanguage(null);
                            throw new AssertionError("setter did not throw");
                        } catch (NullPointerException expected) {
                            expect(MC.languages.current.equals("en_us"), "null changed the active language");
                        }
                        expectEvents("failed setter before F3+T");
                        break;
                    case "abandoned":
                    case "unrelated-open":
                        MC.languages.setCurrentLanguage(new Language());
                        expectEvents("setter without click");
                        break;
                    case "click":
                    case "other-redirect":
                        click(args[0].equals("other-redirect"));
                        expectEvents("valid click", "language", "search", "ui");
                        break;
                    case "click-throws": failedClick(false, false); break;
                    case "search-throws": failedClick(false, true); break;
                    case "other-redirect-throws": failedClick(true, false); break;
                    default: throw new AssertionError(args[0]);
                }
                if (!args[0].equals("unrelated-open")) MC.currentScreen = null;
                MC.processKeyF3T();
                expectEvents("next F3+T", "full", "language", "search");
                expect(MC.languages.current.equals(args[0].equals("setter-throws") ? "en_us" : "fr_fr"),
                    "reload changed the selected language");
            }
        }
    ''',
}


def instructions(disassembly, signature):
    return re.search(r'^  [^\n]*' + re.escape(signature) + r';\n(.*?)(?=^  [^ ]|\Z)',
                     disassembly, flags=re.M | re.S).group(1)


def check_bytecode(java_bin, mapped):
    def javap(name):
        return subprocess.check_output([java_bin / 'javap', '-p', '-c', '-classpath', mapped, name],
                                       text=True, timeout=30)

    click = instructions(javap(f'{CLIENT}.gui.GuiLanguage$List'), 'elementClicked(int, boolean, int, int)')
    calls = ('LanguageManager.setCurrentLanguage:(Lnet/minecraft/client/resources/Language;)V',
             'GameSettings.language:Ljava/lang/String;', 'Minecraft.refreshResources:()V',
             'LanguageManager.isCurrentLocaleUnicode:()Z', 'FontRenderer.setUnicodeFlag:(Z)V',
             'GameSettings.saveOptions:()V')
    if any(click.count(call) != 1 for call in calls) or sorted(calls, key=click.index) != list(calls):
        raise SystemExit('Mapped GuiLanguage$List.elementClicked does not have the expected call order')
    f3 = instructions(javap(f'{CLIENT}.Minecraft'), 'processKeyF3(int)')
    t_branch = re.search(r'bipush\s+20\n\s*\d+: if_icmpne\s+(\d+)\n(.*?)^\s*\1:', f3, flags=re.M | re.S)
    if (t_branch is None or f3.count('Method refreshResources:()V') != 1
            or 'Method refreshResources:()V' not in t_branch.group(2)):
        raise SystemExit('Mapped Minecraft.processKeyF3 T does not call refreshResources')
    print('Mapped 1.12.2 bytecode: language click call order and F3+T refresh target verified', flush=True)


def check_notch_refmap(java_bin, mapped, mixin_jar, gradle, scratch, sources, config_stub):
    cache = gradle / 'caches/modules-2/files-2.1'
    srg = gradle / 'caches/minecraft/de/oceanlabs/mcp/mcp_stable/39/1.12.2/srgs/mcp-notch.srg'
    gson = next(cache.glob('com.google.code.gson/gson/2.8.0/*/gson-2.8.0.jar'), None)
    guava = next(cache.glob('com.google.guava/guava/21.0/*/guava-21.0.jar'), None)
    if not srg.is_file() or not (guava and gson):
        raise SystemExit('--check-notch needs cached stable_39 MCP-to-Notch SRG, Gson 2.8.0 and Guava 21.0')
    refmap = scratch / 'refmap.json'
    cp = os.pathsep.join(map(str, (mapped, mixin_jar, guava, gson)))
    subprocess.run([java_bin / 'javac', '-cp', cp, '-proc:only', '-d', scratch,
                    '-AdefaultObfuscationEnv=notch', '-AdisableTargetExport=true',
                    f'-AreobfNotchSrgFile={srg}', f'-AoutRefMapFile={refmap}', *sources, config_stub],
                   cwd=scratch, check=True, timeout=30)
    mappings = json.loads(refmap.read_text(encoding='utf-8'))['mappings']
    expected = ({'elementClicked(IZII)V': 'Lblc$a;a(IZII)V',
                 'Lnet/minecraft/client/Minecraft;refreshResources()V': 'Lbib;f()V'},
                {'elementClicked(IZII)V': 'Lblc$a;a(IZII)V',
                 'Lnet/minecraft/client/resources/LanguageManager;isCurrentLocaleUnicode()Z': 'Lcfa;a()Z'})
    for hook, targets in zip(HOOKS, expected):
        entry = mappings.get(f'{MOD}.mixin.{PACKAGE}.{hook}'.replace('.', '/'), {})
        for selector, expected_value in targets.items():
            if entry.get(selector) != expected_value:
                raise SystemExit(f'{hook}: expected Notch {selector} -> {expected_value}; got {entry}')
    print('Mixin annotation processor: both click hooks and invoke selectors mapped to Notch')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check-notch', action='store_true', help='also generate and verify a Notch refmap in scratch')
    args = parser.parse_args()
    java_bin = Path(os.environ.get('JAVA_HOME', '/usr/lib/jvm/java-8-openjdk')) / 'bin'
    mapped = Path(os.environ.get('MC_MAPPED_JAR', ROOT / 'build/tmp/deobfMcMCP/deobfed.jar')).resolve()
    gradle = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')).resolve()
    cache = gradle / 'caches/modules-2/files-2.1'
    mixin_jar = os.environ.get('MIXIN_JAR') or next(
        cache.glob('org.spongepowered/mixin/0.7.4-SNAPSHOT/*/mixin-0.7.4-SNAPSHOT.jar'), None)
    if not mapped.is_file() or not mixin_jar or not Path(mixin_jar).is_file():
        raise SystemExit('Set MC_MAPPED_JAR and MIXIN_JAR to cached Minecraft MCP and Mixin 0.7.4 jars.')
    mixin_jar = Path(mixin_jar).resolve()
    check_bytecode(java_bin, mapped)
    config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    for hook in HOOKS:
        if config['client'].count(f'{PACKAGE}.{hook}') != 1:
            raise SystemExit(f'Expected one client registration for {PACKAGE}.{hook}')
    names = (f'{MOD}.boot.FastLanguageReload', f'{MOD}.boot.FastLanguageBridge',
             *(f'{MOD}.mixin.{PACKAGE}.{hook}' for hook in HOOKS))
    sources = [ROOT / 'src/main/java' / (name.replace('.', '/') + '.java') for name in names]
    failures = []
    with tempfile.TemporaryDirectory(prefix='fast-language-reload-') as tmp:
        scratch = Path(tmp)
        actual_sources = sources[:]
        for name, declaration in STUBS.items():
            path = scratch / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}', encoding='utf-8')
            sources.append(path)
        subprocess.run([java_bin / 'javac', '-proc:none', '-cp', mixin_jar, '-d', scratch, *sources],
                       cwd=scratch, check=True, timeout=30)
        for scenario in SCENARIOS:
            result = subprocess.run([java_bin / 'java', '-cp', f'{scratch}{os.pathsep}{mixin_jar}',
                                     'check.LanguageReloadCheck', scenario], cwd=scratch, capture_output=True,
                                    text=True, timeout=30)
            if (result.returncode, result.stdout, result.stderr) != (0, '', ''):
                failures.append(f'{scenario}: JVM exit {result.returncode}, stdout={result.stdout!r}\n{result.stderr}')
        if args.check_notch and not failures:
            config_stub = scratch / (MOD.replace('.', '/') + '/config/Config.java')
            check_notch_refmap(java_bin, mapped, mixin_jar, gradle, scratch, actual_sources, config_stub)
    if failures:
        raise SystemExit('\n'.join(failures))
    print(f'Fast language reload: {len(SCENARIOS)} Java 8 checks passed (JVM exit 0, no stdout or stderr)')


if __name__ == '__main__':
    main()
