#!/usr/bin/env python3
"""Compile the production folder-swipe callback and check adjacency in both directions."""
from pathlib import Path
import subprocess,tempfile
root=Path(__file__).resolve().parents[1]
source=(root/'TMessagesProj/src/main/java/org/telegram/ui/DialogsActivity.java').read_text()
start=source.index('public void onPageScrolled(float progress) {')
a=source.index('{',start);depth=1;b=a+1
while depth:
    depth+=(source[b]=='{')-(source[b]=='}');b+=1
method=source[start:b]
stubs='''
public class FolderCheck {
 static class View { static final int VISIBLE=0,GONE=8; }
 static class Adapter { void resume(){} void pause(){} }
 static class ViewPage { int w,visibility;float x;Adapter dialogsAdapter=new Adapter();
 int getVisibility(){return visibility;} void setVisibility(int v){visibility=v;}
 int getMeasuredWidth(){return w;} void setTranslationX(float t){x=t;}}
 static class Tabs { void stopAnimatingIndicator(){} }
 ViewPage[] viewPages={new ViewPage(),new ViewPage()};boolean searching,animatingForward;
 Tabs filterTabsView=new Tabs();
 void showScrollbars(boolean b){}void updateCounters(boolean b){}void checkListLoad(ViewPage p){}void updateFloatingButtonVisibility(boolean b){}
'''
test='''
 public static void main(String[] args){
 for(int width:new int[]{1,319,320,411,720,1080,2160}) for(boolean forward:new boolean[]{false,true}){
  FolderCheck c=new FolderCheck();c.animatingForward=forward;
  for(ViewPage page:c.viewPages)page.w=width;
  for(int i=0;i<1000;i++){
   float p=i/1000f;c.onPageScrolled(p);
   ViewPage left=c.viewPages[forward?0:1],right=c.viewPages[forward?1:0];
   if(Math.abs(left.x+width-right.x)>.001f)throw new AssertionError("Folder gap at "+p+" width="+width);
   if(left.x>0||right.x+width<width)throw new AssertionError("Viewport exposed at "+p);
  }
  c.onPageScrolled(1);if(c.viewPages[0].x!=0||c.viewPages[1].visibility!=View.GONE)throw new AssertionError("Unsettled folder");
 }
 System.out.println("PASS 14,000 folder positions, 7 widths, both directions and settled ownership");
 }
}
'''
with tempfile.TemporaryDirectory() as d:
 p=Path(d)/'FolderCheck.java';p.write_text(stubs+method+test)
 subprocess.run(['javac','-d',d,str(p)],check=True)
 subprocess.run(['java','-ea','-cp',d,'FolderCheck'],check=True)
