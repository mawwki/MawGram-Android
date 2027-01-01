#!/usr/bin/env python3
"""Run ActionBarLayout completion against navigation started by its own callback.

Only Android view/animator operations are substituted. Lifecycle and completion
methods are compiled from production sources, including cancellation reentry.
Pass a source-tree path to check a saved pre-fix snapshot.
"""
from pathlib import Path
import subprocess,tempfile
import sys
root = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else Path(__file__).resolve().parents[1]
s=(root/'TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ActionBarLayout.java').read_text()
def method(name):
    import re
    match=re.search(r'    (?:private|public) (?:void|boolean) '+name+r'\([^\n]*\) \{',s)
    if match is None: raise ValueError(name)
    start=match.start(); pos=s.index('{',start); depth=1; end=pos+1
    while depth:
        if s[end]=='{':depth+=1
        elif s[end]=='}':depth-=1
        end+=1
    return s[start:end]
java='''
class View {
    float alpha=1, sx=1, sy=1, tx,ty;
    void invalidate(){} void setAlpha(float v){alpha=v;} void setScaleX(float v){sx=v;}
    void setScaleY(float v){sy=v;} void setTranslationX(float v){tx=v;} void setTranslationY(float v){ty=v;}
}
class LayoutContainer extends View {}
class AnimatorSet { Runnable cancelCallback; int cancels; void cancel(){cancels++;if(cancelCallback!=null)cancelCallback.run();} }
class SpringAnimation extends AnimatorSet {}
class BaseFragment {Runnable finish; void finishCustomOpenAnimation(){if(finish!=null)finish.run();} }
class WallpaperOpen {void cancel(){} }
class Extension {void release(){} }
class AndroidUtilities {static void cancelRunOnUIThread(Runnable r){} }
class MawStudio {
    static final java.util.IdentityHashMap<Object,Boolean> owners=new java.util.IdentityHashMap<>();
    static void beginTransition(Object owner){owners.put(owner,true);}
    static void endTransition(Object owner){owners.remove(owner);}
}
public class Check extends View {
    LayoutContainer materialForeground,containerView=new LayoutContainer(),containerViewBack=new LayoutContainer();
    long materialDuration=320,transitionAnimationStartTime;
    AnimatorSet currentAnimation; SpringAnimation currentSpringAnimation;
    boolean transitionAnimationInProgress=true,transitionAnimationPreviewMode,previewFinishInProgress,useAlphaAnimations;
    Object layoutToIgnore,springRouteBackgroundDrawable,aospTransitionBackgroundDrawable;
    Extension aospEdgeExtension,aospEdgeExtensionBack;
    Runnable delayedOpenAnimationRunnable,waitingForKeyboardCloseRunnable,onCloseAnimationEndRunnable,onOpenAnimationEndRunnable,onOpenAnimationStartRunnable;
    WallpaperOpen pendingWallpaperOpen;
    BaseFragment oldFragment,newFragment;
    void checkNeedRebuild(){}
''' + '\n'.join(method(n) for n in ['onAnimationEndCheck','onCloseAnimationEnd','onOpenAnimationEnd','dispatchOpenStart','resetViewProperties']) + '''
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    static void chained(boolean closing,boolean byCheck,boolean material) {
        Check owner=new Check(); owner.materialDuration=material?320:-1;
        AnimatorSet next=new AnimatorSet(); Runnable delayed=()->{}; Runnable keyboard=()->{};
        AnimatorSet previous=new AnimatorSet(); owner.currentAnimation=previous;
        previous.cancelCallback=()->owner.onAnimationEndCheck(false);
        int[] completions={0};
        Runnable complete=()->{
            MawStudio.beginTransition(owner);
            completions[0]++;
            owner.transitionAnimationInProgress=true;
            owner.currentAnimation=next;
            owner.delayedOpenAnimationRunnable=delayed;
            owner.waitingForKeyboardCloseRunnable=keyboard;
            owner.materialForeground=owner.containerView;
            // A chained transition owns a fresh completion of the other direction too.
            if(closing)owner.onOpenAnimationEndRunnable=()->{};
            else owner.onCloseAnimationEndRunnable=()->{};
            owner.containerView.setAlpha(0.25f); owner.containerView.setScaleX(0.985f);
        };
        if(closing)owner.onCloseAnimationEndRunnable=complete;else owner.onOpenAnimationEndRunnable=complete;
        MawStudio.beginTransition(owner);
        owner.onAnimationEndCheck(byCheck);
        check(completions[0]==1,"completion must run exactly once");
        check(owner.currentAnimation==next,"chained navigation lost its animator");
        check(owner.transitionAnimationInProgress,"chained navigation lost its lifecycle");
        check(owner.materialForeground==owner.containerView,"chained navigation lost its foreground");
        check(next.cancels==0,"chained navigation animator was cancelled");
        check(owner.delayedOpenAnimationRunnable==delayed,"chained navigation lost data callback");
        check(owner.waitingForKeyboardCloseRunnable==keyboard,"chained navigation lost keyboard callback");
        check(owner.containerView.alpha==0.25f&&owner.containerView.sx==0.985f,"chained navigation transform was reset");
        check(MawStudio.owners.containsKey(owner),"old navigation released the next wallpaper scope");
        MawStudio.endTransition(owner);
    }
    public static void main(String[] args) {
        int failures=0;
        for(boolean closing:new boolean[]{false,true})for(boolean byCheck:new boolean[]{false,true})for(boolean material:new boolean[]{false,true}){
            String name="close="+closing+", forced="+byCheck+", material="+material;
            try{chained(closing,byCheck,material);System.out.println("PASS "+name);}
            catch(AssertionError e){failures++;System.out.println("FAIL "+name+" "+e.getMessage());}
        }
        if(failures>0)throw new AssertionError(failures+" ownership regressions");
    }
}
'''
with tempfile.TemporaryDirectory(prefix='maw-actionbar-owner-') as d:
    p=Path(d)/'Check.java';p.write_text(java)
    subprocess.run(['javac','-d',d,str(p)],check=True)
    subprocess.run(['java','-ea','-cp',d,'Check'],check=True)
