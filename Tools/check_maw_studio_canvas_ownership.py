#!/usr/bin/env python3
"""Compile and exercise the production AGSL render target ownership decision."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
source = (root / 'TMessagesProj/src/main/java/com/exteragram/messenger/maw/MawStudio.kt').read_text()
start = source.index('                val layer = view?.let') if '                val layer = view?.let' in source else source.index('                val owner = view?.let')
end = source.index('\n                val width =', start)
decision = source[start:end]
stubs = '''
class View(val window: View? = null) { val rootView: View get() = window ?: this }
class Layer
val layers = java.util.WeakHashMap<View, Layer>()
val previews = java.util.WeakHashMap<View, Layer>()
fun pick(view: View?, window: Boolean): Layer? {
'''
checks = '''
return layer
}
fun main() {
 val root = View(); val a = View(root); val b = View(root)
 check(pick(a, true) === pick(b, true)) { "A window renders duplicate full-screen AGSL targets" }
 check(pick(a, false) !== pick(b, false)) { "Independent previews overwrite one another" }
 check(pick(a, false) !== pick(a, true)) { "Preview resizes the wallpaper target" }
 check(pick(a, true) !== pick(View(View()), true)) { "Separate windows overwrite one another" }
 check(pick(null, true) == null)
 println("PASS one AGSL wallpaper target per window; independent previews, windows and recordings")
}
'''
lib = Path.home() / '.local/share/mawgram-build/tools/gradle-9.4.1/lib'
stdlib = lib / 'kotlin-stdlib-2.3.0.jar'
with tempfile.TemporaryDirectory() as directory:
    path = Path(directory) / 'Check.kt'
    path.write_text(stubs + decision + checks)
    subprocess.run(['java', '-Xmx240m', '-XX:ActiveProcessorCount=1', '-cp', str(lib / '*'),
                    'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler', '-no-stdlib', '-no-reflect',
                    '-classpath', str(stdlib), str(path), '-d', directory + '/out'], check=True)
    subprocess.run(['java', '-cp', directory + '/out:' + str(stdlib), 'CheckKt'], check=True)
