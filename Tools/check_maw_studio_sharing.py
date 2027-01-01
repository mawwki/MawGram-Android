#!/usr/bin/env python3
"""Exercise the production EGL stream ownership decision with window/preview consumers."""
from pathlib import Path
import subprocess,tempfile
root=Path(__file__).resolve().parents[1]
s=(root/'TMessagesProj/src/main/java/com/exteragram/messenger/maw/MawStudioGl.kt').read_text()
a=s.index('        val s = if (view == null)') if '        val s = if (view == null)' in s else s.index('        val s = if (owner == null)')
b=s.index('}[stream]',a)+len('}[stream]')
body=s[a:b]
if 'val s = if (owner' in body:
 start=s.rfind('        val owner =',0,a);body=s[start:b]
stubs='''
class View(val window:View?=null){val rootView:View get()=window?:this;fun addOnAttachStateChangeListener(listener:Any){}}
class Stream
val streams=Array(3){Stream()}
val owners=java.util.WeakHashMap<View,Array<Stream>>()
val ownerLifecycle=Any()
const val WALLPAPER=0
fun pick(view:View?,stream:Int):Stream {
'''
tests='''
return s
}
fun main(){
 val window=View();val a=View(window);val b=View(window)
 check(pick(a,0)===pick(b,0)){"Two consumers in the same window create duplicate EGL readbacks"}
 check(pick(a,1)!==pick(b,1)){"Independent previews share a stream"}
 check(pick(a,0)!==pick(View(View()),0)){"Different windows overwrite one another"}
 check(pick(null,0)===streams[0])
 println("PASS one wallpaper stream per window; independent previews, windows and offscreen stream")
}
'''
build=Path.home()/'.local/share/mawgram-build';lib=build/'tools/gradle-9.4.1/lib';stdlib=lib/'kotlin-stdlib-2.3.0.jar'
with tempfile.TemporaryDirectory() as d:
 p=Path(d)/'Check.kt';p.write_text(stubs+body+tests)
 subprocess.run(['java','-Xmx240m','-XX:ActiveProcessorCount=1','-cp',str(lib/'*'),'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect','-classpath',str(stdlib),str(p),'-d',d+'/out'],check=True)
 subprocess.run(['java','-cp',d+'/out:'+str(stdlib),'CheckKt'],check=True)
