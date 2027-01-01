#!/usr/bin/env python3
"""Run production frame eligibility with actual ancestor/opaque-sibling cases (host Kotlin)."""
from pathlib import Path
import subprocess,tempfile,os
root=Path(__file__).resolve().parents[1]
s=(root/'TMessagesProj/src/main/java/com/exteragram/messenger/maw/MawFrameClock.kt').read_text()
a=s.index('    fun canRender(view: View): Boolean {');b=s.index('\n    // A single outstanding',a)
focus=s[s.index("    private fun sceneHasFocus"):s.index("    // Surface lifetimes")]
body=(focus+s[a:b]).replace("android.view.ViewGroup", "ViewGroup")
stubs='''
open class View {
 var isAttachedToWindow=true; var isShown=true; var windowVisibility=0
 var alpha=1f; var z=0f; var isOpaque=false; var display:Display?=Display()
 var rotation=0f;var rotationX=0f;var rotationY=0f;var clipToOutline=false
 var parent:View?=null; var rect=Rect(0,0,100,100)
 var rootView:View get()=parent?.rootView?:this; set(v){}
 var focus=true
 fun hasWindowFocus()=rootView.focus
 fun getGlobalVisibleRect(out:Rect):Boolean {out.set(rect);return isShown}
 companion object {const val VISIBLE=0}
}
open class ViewGroup:View(){val children=ArrayList<View>(); val childCount get()=children.size
 fun add(v:View){children.add(v);v.parent=this};fun getChildAt(i:Int)=children[i]
 fun indexOfChild(v:View)=children.indexOf(v)
}
class MawStudioBackdrop:View(){var studioPaused=false}
class Display{val state=2;companion object{const val STATE_ON=2}}
object ApplicationLoader{var isScreenOn=true}
class Rect(var left:Int=0,var top:Int=0,var right:Int=0,var bottom:Int=0){
 fun set(r:Rect){left=r.left;top=r.top;right=r.right;bottom=r.bottom}
 fun contains(r:Rect)=left<=r.left&&top<=r.top&&right>=r.right&&bottom>=r.bottom
}
object Clock{val visibleRect=Rect();val coveringRect=Rect()
 val backdropWindows=java.util.WeakHashMap<View,java.util.WeakHashMap<View,Boolean>>()
'''
tests='''
}
fun main(){
 val window=ViewGroup();val page=ViewGroup();val renderer=View();page.add(renderer);window.add(page)
 val cover=View();window.add(cover)
 check(Clock.canRender(renderer)){"Transparent sibling stopped Studio"}
 cover.isOpaque=true
 check(!Clock.canRender(renderer)){"Covered Studio keeps submitting frames"}
 cover.rotation=45f;check(Clock.canRender(renderer)){"Rotated bounds treated as full coverage"};cover.rotation=0f
 cover.clipToOutline=true;check(Clock.canRender(renderer)){"Rounded corners treated as full coverage"};cover.clipToOutline=false
 cover.alpha=.5f;check(Clock.canRender(renderer)){"Transition cannot animate"}
 cover.alpha=1f;cover.rect=Rect(0,0,50,100);check(Clock.canRender(renderer)){"Partial overlay stopped visible wallpaper"}
 cover.isShown=false;check(Clock.canRender(renderer))
 page.alpha=0f;check(!Clock.canRender(renderer));page.alpha=1f
 window.focus=false;check(!Clock.canRender(renderer)){"Unfocused scene has no consumer"}
 val popup=View();Clock.backdropWindows[window]=java.util.WeakHashMap<View,Boolean>().apply{put(popup,true)}
 check(Clock.canRender(renderer)){"Own focused glass window stopped its visible source"}
 popup.focus=false;check(!Clock.canRender(renderer)){"Background application kept rendering"};popup.focus=true
 popup.isShown=false;check(!Clock.canRender(renderer)){"Hidden consumer retained the scene"};popup.isShown=true
 popup.isAttachedToWindow=false;check(!Clock.canRender(renderer)){"Detached consumer retained the scene"};popup.isAttachedToWindow=true
 Clock.backdropWindows.clear();window.focus=true
 ApplicationLoader.isScreenOn=false;check(!Clock.canRender(renderer))
 println("PASS opaque/full/partial/translucent/hidden coverage and screen/focus/consumer lifecycle")
}
'''
build=Path.home()/'.local/share/mawgram-build'
gradle_lib=build/'tools/gradle-9.4.1/lib'
stdlib=gradle_lib/'kotlin-stdlib-2.3.0.jar'
with tempfile.TemporaryDirectory() as d:
    p=Path(d)/'Check.kt';p.write_text(stubs+body+tests)
    subprocess.run(['java','-Xmx300m','-XX:ActiveProcessorCount=1','-cp',str(gradle_lib/'*'),
                    'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler','-no-stdlib','-no-reflect',
                    '-classpath',str(stdlib),str(p),'-d',d+'/out'],check=True)
    subprocess.run(['java','-cp',d+'/out:'+str(stdlib),'CheckKt'],check=True)
