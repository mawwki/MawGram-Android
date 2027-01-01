package local.mawgram.glass;

import android.animation.AnimatorSet;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.FrameLayout;
import com.exteragram.messenger.maw.MawGlass;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.ViewPagerActivity;
import java.lang.reflect.*;
import java.util.*;

/** Regression checks for overlapping navigation surfaces, using the real navigation owners. */
public final class NavigationChecks extends Instrumentation {
    private Activity activity;
    private FrameLayout host;
    private final Bundle result = new Bundle();
    private String only;
    private interface Job { void run() throws Exception; }
    private void ui(Job job) throws Exception {
        Throwable[] failure={null};
        runOnMainSync(()->{try{job.run();}catch(Throwable t){failure[0]=t;}});
        if(failure[0]!=null)throw new Exception(failure[0]);
    }
    static Object field(Object owner,String name) throws Exception {
        Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }
    static void assign(Object owner,String name,Object value) throws Exception {
        Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);f.set(owner,value);
    }
    static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private void invoke(Object owner,String name,Class<?>[] types,Object...args)throws Exception{
        Method m=owner.getClass().getDeclaredMethod(name,types);m.setAccessible(true);m.invoke(owner,args);
    }
    static class Page extends BaseFragment {
        final boolean outgoing;
        boolean inverted;
        Page(boolean outgoing){this.outgoing=outgoing;hasOwnBackground=true;}
        void invert(boolean value) {
            inverted = value;
            if (fragmentView != null) fragmentView.invalidate();
        }
        @Override public ActionBar createActionBar(Context context){return null;}
        @Override public View createView(Context context){
            return fragmentView=new View(context){
                final Paint paint=new Paint();
                @Override protected void onDraw(Canvas c){
                    // The markers have transparent surroundings. Inverting just their colors
                    // measures the contribution from each page independently of the wallpaper.
                    paint.setColor(outgoing!=inverted?Color.GREEN:Color.RED);
                    c.drawRect(outgoing?20:180,50,outgoing?100:260,110,paint);
                    c.drawRect(0,125,getWidth(),165,paint);
                }
            };
        }
    }
    private final class Pager extends ViewPagerActivity {
        @Override protected int getStartPosition(){return 0;}
        @Override protected int getFragmentsCount(){return 2;}
        @Override protected BaseFragment createBaseFragmentAt(int p){return new Page(p==0);}
        void hidePages(){viewPager.setVisibility(View.INVISIBLE);}
    }
    private ActionBarLayout route() {
        ActionBarLayout r=new ActionBarLayout(activity,false);
        r.setFragmentStack(new ArrayList<>());
        host.addView(r,new FrameLayout.LayoutParams(320,320));
        layout(r);return r;
    }
    private void layout(View v){v.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY));v.layout(0,0,320,320);}
    private void finish(ActionBarLayout r)throws Exception{invoke(r,"onAnimationEndCheck",new Class[]{boolean.class},true);}
    private Bitmap draw(View v){Bitmap b=Bitmap.createBitmap(320,320,Bitmap.Config.ARGB_8888);v.draw(new Canvas(b));return b;}
    private void save(Bitmap b,String name)throws Exception{
        java.io.File dir=new java.io.File(getTargetContext().getExternalFilesDir(null),"navigation");dir.mkdirs();
        try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(dir,name+".png"))){b.compress(Bitmap.CompressFormat.PNG,100,out);}
    }
    // The original fade-through lost all content at .32 on push and .68 on pop.
    static final float[] SAMPLES = {.32f, .68f, 0f, .15f, .5f, .85f, .98f, 1f};

    static void checkLayers(ActionBarLayout route, float progress, String label) {
        View incoming = route.containerView, outgoing = route.containerViewBack;
        check(outgoing.getAlpha() == 1f && outgoing.getVisibility() == View.VISIBLE,
                label + " outgoing page lost coverage, alpha=" + outgoing.getAlpha());
        check(Math.abs(incoming.getAlpha() - progress) < .001f && incoming.getVisibility() == View.VISIBLE,
                label + " incoming alpha=" + incoming.getAlpha());
        check(route.indexOfChild(incoming) > route.indexOfChild(outgoing)
                        && route.indexOfChild(route.sheetContainer) > route.indexOfChild(incoming),
                label + " incorrect page or sheet stacking order");
        check(Math.abs(incoming.getScaleX() - (.98f + .02f * progress)) < .001f
                        && incoming.getScaleX() == incoming.getScaleY(),
                label + " incoming scale=" + incoming.getScaleX());
        check(Math.abs(outgoing.getScaleX() - (1f - .02f * progress)) < .001f
                        && outgoing.getScaleX() == outgoing.getScaleY(),
                label + " outgoing scale=" + outgoing.getScaleX());
    }

    static void checkCoverage(Bitmap frame, float redFraction, String label) {
        // Both pages have an opaque stripe. Content must remain covered in the
        // centre; the navigation owner's opaque floor surrounds the receding page.
        int center = frame.getPixel(160, 145);
        check(Math.abs(Color.red(center) - redFraction * 255) <= 4
                        && Math.abs(Color.green(center) - (1f - redFraction) * 255) <= 4,
                label + " incorrect page weights, center=" + Integer.toHexString(center));
        for (int x : new int[]{0, 1, 160, 318, 319}) {
            int c = frame.getPixel(x, 145);
            check(Color.alpha(c) == 255,
                    label + " transparent navigation floor at x=" + x + " color=" + Integer.toHexString(c));
        }
    }

    private void composition() throws Exception {
        ui(() -> {
            for (boolean open : new boolean[]{true, false}) {
                ActionBarLayout r = route();
                try {
                    Page first = new Page(true), last = new Page(false);
                    check(r.addFragmentToStack(first), "first page rejected");
                    check(r.presentFragment(new INavigationLayout.NavigationParams(last)
                            .setNoAnimation(!open)), "second page rejected");
                    if (!open) r.closeLastFragment(true);
                    AnimatorSet a = (AnimatorSet) field(r, "currentAnimation");
                    check(a != null, "material animation missing");
                    a.pause();
                    layout(r);
                    for (float p : SAMPLES) {
                        invoke(r, "applyMaterialTransition", new Class[]{boolean.class, float.class}, open, p);
                        String label = "composition-" + (open ? "open-" : "close-") + p;
                        float red = open ? p : 1f - p;
                        first.invert(false);
                        last.invert(false);
                        Bitmap frame = draw(r);
                        first.invert(true);
                        last.invert(true);
                        Bitmap inverted = draw(r);
                        try {
                            save(frame, label);
                            checkCoverage(frame, red, label);
                            checkLayers(r, p, label);
                            int greenWeight = Color.green(frame.getPixel(60, 80))
                                    - Color.green(inverted.getPixel(60, 80));
                            int redWeight = Color.red(frame.getPixel(220, 80))
                                    - Color.red(inverted.getPixel(220, 80));
                            check(Math.abs(greenWeight - (1f - red) * 255) <= 5
                                            && Math.abs(redWeight - red * 255) <= 5,
                                    label + " transparent areas mixed both contents at full weight, green="
                                            + greenWeight + " red=" + redWeight);
                        } finally {
                            frame.recycle();
                            inverted.recycle();
                        }
                    }
                } finally {
                    finish(r);
                    r.removeAllFragments();
                    host.removeView(r);
                }
            }
        });
    }
    private void background()throws Exception{
        ui(()->{
            ActionBarLayout r=route();
            try{
                Pager pager=new Pager();check(r.addFragmentToStack(pager),"pager rejected");layout(r);pager.hidePages();
                Bitmap b=draw(pager.getFragmentView());int c=b.getPixel(160,160);save(b,"pager-background");b.recycle();
                check(Color.alpha(c)==255,"page host has no opaque backdrop during fade: alpha="+Color.alpha(c));
            }finally{r.removeAllFragments();host.removeView(r);}
        });
    }
    private void restore()throws Exception{
        ui(()->{
            ActionBarLayout r=route();
            try{
                Page first=new Page(true),last=new Page(false);
                r.addFragmentToStack(first);r.addFragmentToStack(last);
                r.setFragmentStack(r.getFragmentStack());r.showLastFragment();layout(r);
                check(last.getFragmentView().getParent()==field(r,"containerView"),"restored root remains in retired container");
                r.addFragmentToStack(new Page(true),INavigationLayout.FORCE_ATTACH_VIEW_AS_FIRST);
                r.showLastFragment();
                for(BaseFragment f:r.getFragmentStack())if(f!=last)check(f.getFragmentView()==null||f.getFragmentView().getParent()==null,"covered fragment still attached after restore");
            }finally{r.removeAllFragments();host.removeView(r);}
        });
    }
    private void interruption()throws Exception{
        ui(()->{
            for(boolean closing:new boolean[]{false,true})for(boolean resize:new boolean[]{false,true}){
                ActionBarLayout r=route();
                try{
                    Page first=new Page(true),last=new Page(false);r.addFragmentToStack(first);
                    r.presentFragment(new INavigationLayout.NavigationParams(last).setNoAnimation(closing));
                    if(closing)r.closeLastFragment(true);
                    check(r.isTransitionAnimationInProgress(),"transition missing");
                    if(resize){r.measure(View.MeasureSpec.makeMeasureSpec(280,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(230,View.MeasureSpec.EXACTLY));r.layout(0,0,280,230);}else r.onPause();
                    check(!r.isTransitionAnimationInProgress(),"transition survived "+(resize?"viewport resize":"Home/pause")+" closing="+closing);
                    View front=(View)field(r,"containerView");
                    check(front.getAlpha()==1&&front.getScaleX()==1&&front.getTranslationX()==0,"fractional transform retained");
                    check(front.getLayerType()==View.LAYER_TYPE_NONE,"hardware layer retained");
                    check(field(r,"currentAnimation")==null,"animator retained");
                    check(r.getLastFragment()==(closing?first:last),"wrong committed fragment");
                    Page hidden=closing?last:first;
                    check(hidden.getFragmentView()==null||hidden.getFragmentView().getParent()==null,"hidden page still attached");
                    r.onResume();
                }finally{finish(r);r.removeAllFragments();host.removeView(r);}
            }
        });
    }
    /** A fragment may navigate again from onBecomeFullyVisible in the completion callback. */
    private void ownership() throws Exception {
        ui(() -> {
            for (boolean closing : new boolean[]{false, true}) for (boolean forced : new boolean[]{false, true}) {
                ActionBarLayout r = route();
                boolean[] chained = {false};
                Page destination = new Page(false);
                try {
                    Runnable next = () -> {
                        if (chained[0]) {
                            chained[0] = false;
                            check(r.presentFragment(destination), "chained page rejected");
                        }
                    };
                    Page first = new Page(true) {
                        @Override public void onBecomeFullyVisible() {
                            super.onBecomeFullyVisible();
                            if (closing) next.run();
                        }
                    };
                    Page last = new Page(false) {
                        @Override public void onBecomeFullyVisible() {
                            super.onBecomeFullyVisible();
                            if (!closing) next.run();
                        }
                    };
                    r.addFragmentToStack(first);
                    r.presentFragment(new INavigationLayout.NavigationParams(last).setNoAnimation(closing));
                    if (closing) r.closeLastFragment(true);
                    AnimatorSet old = (AnimatorSet) field(r, "currentAnimation");
                    check(old != null, "initial animator missing");
                    chained[0] = true;
                    if (forced) finish(r); else old.end();
                    AnimatorSet current = (AnimatorSet) field(r, "currentAnimation");
                    check(r.getLastFragment() == destination, "chained destination lost");
                    check(current != null && current != old && r.isTransitionAnimationInProgress(),
                            "previous completion retired the chained animator close=" + closing + " forced=" + forced);
                    check(field(r, "materialForeground") == r.containerView,
                            "previous completion retired the chained foreground");
                    current.pause();
                    layout(r);
                    invoke(r, "applyMaterialTransition", new Class[]{boolean.class, float.class}, true, .25f);
                    checkLayers(r, .25f, "chained completion");
                    finish(r);
                    check(r.getLastFragment() == destination && !r.isTransitionAnimationInProgress(),
                            "chained transition did not complete");
                } finally {
                    chained[0] = false;
                    finish(r);
                    r.removeAllFragments();
                    host.removeView(r);
                }
            }
        });
    }
    private void run(String name,Job test){
        if(only!=null&&!only.equals(name))return;
        try{test.run();result.putString(name,"PASS");}
        catch(Throwable t){StringBuilder s=new StringBuilder();while(t!=null){s.append(t).append(" | ");t=t.getCause();}result.putString(name,"FAIL: "+s);}
    }
    @Override public void onCreate(Bundle args){only=args==null?null:args.getString("case");super.onCreate(args);start();}
    @Override public void onStart(){
        int previous=MawGlass.currentStyleMode();
        try{
            getTargetContext().startActivity(new Intent(Intent.ACTION_MAIN).setClassName(getTargetContext(),"org.telegram.ui.LaunchActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            for(int i=0;i<100&&activity==null;i++){SystemClock.sleep(100);ui(()->{Activity a=(Activity)getTargetContext().getClassLoader().loadClass("org.telegram.ui.LaunchActivity").getField("instance").get(null);if(a!=null&&a.hasWindowFocus())activity=a;});}
            check(activity!=null,"no focused activity");
            ui(()->{MawGlass.setStyleMode(0);host=new FrameLayout(activity);host.setBackgroundColor(Color.BLACK);((ViewGroup)activity.getWindow().getDecorView()).addView(host,new ViewGroup.LayoutParams(-1,-1));});
            run("ownership",this::ownership);run("composition",this::composition);run("background",this::background);run("restore",this::restore);run("interruption",this::interruption);
            // SlidingChecks is loaded reflectively so this fixture can also run independently.
            run("sliding-lifecycle",()->Class.forName("local.mawgram.glass.SlidingChecks").getMethod("runLifecycle",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("edges",()->Class.forName("local.mawgram.glass.NavigationEdgeChecks").getMethod("run",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("spring-navigation",()->Class.forName("local.mawgram.glass.NavigationSpringChecks").getMethod("run",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("spring-layers",()->Class.forName("local.mawgram.glass.NavigationSpringChecks").getMethod("runLayers",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("first-frame",()->Class.forName("local.mawgram.glass.FirstFrameChecks").getMethod("run",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("hardware",()->Class.forName("local.mawgram.glass.NavigationHardwareChecks").getMethod("run",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("transfer-lifecycle",()->Class.forName("local.mawgram.glass.StackTransferChecks").getMethod("runLifecycle",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("restore-lifecycle",()->Class.forName("local.mawgram.glass.StackTransferChecks").getMethod("runRestore",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("paused-transfer",()->Class.forName("local.mawgram.glass.StackTransferChecks").getMethod("runPausedTransfer",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("reparent-draft",()->Class.forName("local.mawgram.glass.ChatReparentChecks").getMethod("run",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("transfer",()->Class.forName("local.mawgram.glass.StackTransferChecks").getMethod("run",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
            run("sliding",()->Class.forName("local.mawgram.glass.SlidingChecks").getMethod("run",Instrumentation.class,Activity.class,FrameLayout.class).invoke(null,this,activity,host));
        }catch(Throwable t){result.putString("setup","FAIL: "+t);}
        finally{try{ui(()->{MawGlass.setStyleMode(previous);if(host!=null)((ViewGroup)host.getParent()).removeView(host);});}catch(Exception e){result.putString("cleanup","FAIL: "+e);}}
        boolean ok=true;for(String key:result.keySet())if(result.getString(key).startsWith("FAIL"))ok=false;
        result.putString("status",ok?"OK":"FAILED");finish(ok?-1:0,result);
    }
}
