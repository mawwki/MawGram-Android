#!/usr/bin/env python3
"""Exercise SharedMediaLayout's real bottom-inset setter for gifts and media."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
source = (root / 'TMessagesProj/src/main/java/org/telegram/ui/Components/SharedMediaLayout.java').read_text()
start = source.index('    public void setPagesPaddingBottom(int pagesPaddingBottom) {')
end = source.index('\n    private int getPagePaddingBottom', start)
method = source[start:end]
fixture = '''
public class GiftInsetsCheck {
 int pagesPaddingBottom;
 static class Gifts {int padding;void setPaddingBottom(int value){padding=value;}}
 static class ListView {
  int topPadding, hintPaddingBottom, bottom;
  int getPaddingLeft(){return 0;}int getPaddingRight(){return 0;}
  void setPadding(int l,int t,int r,int b){bottom=b;}
 }
 static class MediaPage {ListView listView=new ListView();}
 Gifts giftsContainer=new Gifts();MediaPage[] mediaPages={new MediaPage(),null};
 boolean isStoriesView(){return false;}
 int getPagePaddingBottom(boolean stories){return pagesPaddingBottom+20;}
'''
checks = '''
 public static void main(String[] args){
  GiftInsetsCheck host=new GiftInsetsCheck();
  for(int inset:new int[]{100,60,60,0}){
   host.setPagesPaddingBottom(inset);
   if(host.giftsContainer.padding!=inset)throw new AssertionError("Gifts miss host inset "+inset);
   if(host.mediaPages[0].listView.bottom!=inset+20)throw new AssertionError("Media inset changed");
  }
  host.giftsContainer=null;host.mediaPages=null;host.setPagesPaddingBottom(40);
  System.out.println("PASS host inset changes reach gifts and media; replacement, zero and absent pages");
 }
}
'''
with tempfile.TemporaryDirectory() as temp:
    java = Path(temp) / 'GiftInsetsCheck.java'
    java.write_text(fixture + method + checks)
    subprocess.run(['javac', '-d', temp, str(java)], check=True)
    subprocess.run(['java', '-ea', '-cp', temp, 'GiftInsetsCheck'], check=True)
