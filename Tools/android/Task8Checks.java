package local.mawgram.glass;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import com.exteragram.messenger.maw.MawFrameClock;
import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.style.StyleSelection;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Offline architecture checks against the installed Full APK, on API 31 and 35. */
public final class Task8Checks extends Instrumentation {
    private final Bundle result = new Bundle();
    private Activity activity;
    private FrameLayout host;
    private String step = "launch";
    private String qa;
    private boolean landscape;
    private int previousOrientation=Integer.MIN_VALUE;
    private final String root = "com.exteragram.messenger.maw.";
    private interface Job { void run() throws Exception; }
    private void ui(Job job) throws Exception {
        Throwable[] failure = {null};
        runOnMainSync(() -> { try {job.run();} catch (Throwable t) {failure[0] = t;} });
        if (failure[0] != null) throw new Exception(step, failure[0]);
    }
    private void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(step + ": " + detail);
    }
    private Class<?> type(String name) throws Exception {return getTargetContext().getClassLoader().loadClass(name);}
    private Object call(Object owner, String method) throws Exception {return owner.getClass().getMethod(method).invoke(owner);}
    private int dp(float value) {return Math.round(value * activity.getResources().getDisplayMetrics().density);}
    @Override public void onCreate(Bundle args) {qa=args==null?null:args.getString("qa");landscape=args!=null&&"1".equals(args.getString("landscape"));super.onCreate(args); start();}
    private FrameLayout.LayoutParams params(int width, int height, int left, int top) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(width,height);p.leftMargin=left;p.topMargin=top;return p;
    }
    private void styles() throws Exception {
        step = "independent providers";
        int previous = MawGlass.currentStyleMode();
        StyleSelection[] snapshots = new StyleSelection[4];
        String[][] tables = new String[4][2];
        try {
            for (int mode=0;mode<4;mode++) {
                final int m=mode;
                ui(() -> {
                    MawGlass.setStyleMode(m);
                    StyleSelection s=MawGlass.styleSelection(); snapshots[m]=s;
                    check(s.getEngine().getId()==m,"provider id");
                    for(int d=0;d<2;d++) tables[m][d]=s.getEngine().colors(s.getSettings(),d==1).toString();
                    if(m==3) check(s.getEngine().colors(s.getSettings(),false).size()==0,"stock palette must remain owned by Telegram");
                    Bitmap custom=Bitmap.createBitmap(80,80,Bitmap.Config.ARGB_8888);
                    org.telegram.ui.ActionBar.Theme.ResourcesProvider provider=key -> 0xff127f69;
                    type("org.telegram.ui.Components.RecyclerListView").getMethod("drawBackgroundRect",Canvas.class,RectF.class,float.class,float.class,float.class,org.telegram.ui.ActionBar.Theme.ResourcesProvider.class)
                        .invoke(null,new Canvas(custom),new RectF(0,0,80,80),12f,12f,1f,provider);
                    check(custom.getPixel(40,40)==0xff127f69,"global material replaced caller palette in mode "+m);
                    custom.recycle();
                });
            }
            ui(() -> {
                for(int m=0;m<4;m++) for(int d=0;d<2;d++) {
                    StyleSelection s=snapshots[m];
                    check(tables[m][d].equals(s.getEngine().colors(s.getSettings(),d==1).toString()),"snapshot changed after switching mode "+m);
                }
                for(int a=0;a<4;a++) for(int b=a+1;b<4;b++) check(snapshots[a].getEngine()!=snapshots[b].getEngine(),"shared strategy");
            });
            result.putString("providers","4 distinct strategies; immutable light/dark inputs survive mode switches; stock and explicit caller palettes preserved");
        } finally {ui(() -> MawGlass.setStyleMode(previous));}
    }
    private Object geometry(View view) throws Exception {
        Class<?> c=type(root+"MawBackdropAnchor");
        return c.getMethod("of",View.class).invoke(c.getField("INSTANCE").get(null),view);
    }
    private void coordinates() throws Exception {
        step="window matrices and subpixel sampling";
        ui(() -> {
            FrameLayout parent=new FrameLayout(activity);
            host.addView(parent,params(dp(180),dp(190),dp(23),dp(35)));
            View child=new View(activity);
            parent.addView(child,params(dp(96),dp(99),dp(17),dp(29)));
            host.measure(View.MeasureSpec.makeMeasureSpec(host.getWidth(),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(host.getHeight(),View.MeasureSpec.EXACTLY));
            host.layout(host.getLeft(),host.getTop(),host.getRight(),host.getBottom());
            parent.setPivotX(0);parent.setPivotY(0);parent.setScaleX(.91f);parent.setScaleY(1.04f);parent.setRotation(7f);
            parent.setTranslationX(.375f);parent.setTranslationY(-.625f);parent.scrollTo(3,7);
            child.setTranslationX(.6875f);child.setTranslationY(.3125f);
            try {
                Object g=geometry(child);
                Matrix to=new Matrix((Matrix)call(g,"getToWindow"));
                Matrix from=new Matrix((Matrix)call(g,"getFromWindow"));
                float[] local={0,0,11.25f,23.5f,71.125f,44.75f};
                float[] actual=local.clone();to.mapPoints(actual);
                float[] expected=local.clone();
                View current=child;
                while(current!=current.getRootView()) {
                    current.getMatrix().mapPoints(expected);
                    View p=(View)current.getParent();
                    for(int i=0;i<expected.length;i+=2) {expected[i]+=current.getLeft()-p.getScrollX();expected[i+1]+=current.getTop()-p.getScrollY();}
                    current=p;
                }
                for(int i=0;i<actual.length;i++)check(Math.abs(expected[i]-actual[i])<.02f,"matrix coordinate "+i+" expected="+expected[i]+" actual="+actual[i]);
                from.mapPoints(actual);
                for(int i=0;i<actual.length;i++)check(Math.abs(local[i]-actual[i])<.02f,"inverse coordinate "+i);
                int w=(int)call(g,"getWidth"),h=(int)call(g,"getHeight");
                RectF safe=(RectF)call(g,"getSafe");
                check(w==host.getRootView().getWidth() && h>=host.getRootView().getHeight(),"wrong window dimensions");
                check(safe.left>=0 && safe.top>=0 && safe.right<=w && safe.bottom<=h && !safe.isEmpty(),"unsafe insets");
                Bitmap source=Bitmap.createBitmap(73,149,Bitmap.Config.ARGB_8888);
                for(int y=0;y<149;y++)for(int x=0;x<73;x++)source.setPixel(x,y,Color.rgb(x*255/72,y*255/148,90));
                Bitmap reference=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
                float scale=Math.max(w/73f,h/149f);
                RectF dst=new RectF((w-73*scale)/2,(h-149*scale)/2,(w+73*scale)/2,(h+149*scale)/2);
                new Canvas(reference).drawBitmap(source,null,dst,paint);
                Bitmap output=Bitmap.createBitmap(child.getWidth(),child.getHeight(),Bitmap.Config.ARGB_8888);
                Class<?> c=type(root+"MawBackdropAnchor");
                c.getMethod("draw",Canvas.class,Bitmap.class,Rect.class,g.getClass(),Paint.class)
                    .invoke(c.getField("INSTANCE").get(null),new Canvas(output),source,new Rect(0,0,output.getWidth(),output.getHeight()),g,paint);
                int samples=0;
                for(int y=5;y<output.getHeight()-5;y+=7)for(int x=5;x<output.getWidth()-5;x+=7) {
                    float[] point={x+.5f,y+.5f};to.mapPoints(point);
                    int px=(int)point[0],py=(int)point[1];
                    if(px<0||py<0||px>=w||py>=h)continue;
                    int a=output.getPixel(x,y),b=reference.getPixel(px,py);
                    check(Math.abs(Color.red(a)-Color.red(b))<=3 && Math.abs(Color.green(a)-Color.green(b))<=3 && Color.alpha(a)==255,"seam/stretch at "+x+","+y);
                    samples++;
                }
                check(samples>50,"too few crop samples");
                result.putString("anchors",w+"x"+h+" density="+activity.getResources().getDisplayMetrics().density+" safe="+safe+"; scaled/rotated/scrolled child; "+samples+" subpixel crop samples");
                source.recycle();reference.recycle();output.recycle();
            } finally {host.removeView(parent);}
        });
    }
    private final class Preview extends View {
        int accent; int draws; final Method paint; final Object studio;
        Preview(int color) throws Exception {
            super(activity);accent=color;
            Class<?> c=type(root+"MawStudio");studio=c.getField("INSTANCE").get(null);
            paint=c.getMethod("paintPreview",Canvas.class,float.class,float.class,int.class,boolean.class,int.class,float.class,View.class);
        }
        @Override protected void onDraw(Canvas c) {
            try {paint.invoke(studio,c,(float)getWidth(),(float)getHeight(),accent,true,5,.731f,this);draws++;}
            catch(Exception e) {throw new RuntimeException(e);}
        }
    }
    private Bitmap capture(View view) throws Exception {
        Rect[] bounds={null};
        ui(() -> {int[] xy=new int[2];view.getLocationInWindow(xy);bounds[0]=new Rect(xy[0],xy[1],xy[0]+view.getWidth(),xy[1]+view.getHeight());});
        Bitmap output=Bitmap.createBitmap(bounds[0].width(),bounds[0].height(),Bitmap.Config.ARGB_8888);
        CountDownLatch latch=new CountDownLatch(1);int[] status={-1};
        PixelCopy.request(activity.getWindow(),bounds[0],output,r->{status[0]=r;latch.countDown();},new Handler(Looper.getMainLooper()));
        check(latch.await(5,TimeUnit.SECONDS)&&status[0]==PixelCopy.SUCCESS,"PixelCopy="+status[0]);return output;
    }
    private void shaders() throws Exception {
        step="concurrent shader owners";
        Class<?> config=type(root+"MawConfig");
        Method value=config.getMethod("stringValue",String.class),set=config.getMethod("setString",String.class,String.class);
        String old=value.invoke(null,"maw_studio_bg_accent").toString();
        int theme=(int)config.getMethod("intValue",String.class).invoke(null,"maw_studio_bg_theme");
        Preview[] views=new Preview[2];
        try {
            ui(() -> {
                set.invoke(null,"maw_studio_bg_accent","");config.getMethod("setInt",String.class,int.class).invoke(null,"maw_studio_bg_theme",0);
                views[0]=new Preview(0xffe86a8b);views[1]=new Preview(0xff4fc6e8);
                int w=Math.min(dp(180),(host.getWidth()-dp(36))/2),h=dp(160);
                host.addView(views[0],params(w,h,dp(12),dp(40)));
                host.addView(views[1],params(w,h,w+dp(24),dp(40)));
            });
            SystemClock.sleep(1600);
            Bitmap a=capture(views[0]),b=capture(views[1]);
            Set<Integer> ca=new HashSet<>(),cb=new HashSet<>();int different=0;
            for(int y=3;y<a.getHeight()-3;y+=5)for(int x=3;x<a.getWidth()-3;x+=5) {
                ca.add(a.getPixel(x,y));cb.add(b.getPixel(x,y));if(a.getPixel(x,y)!=b.getPixel(x,y))different++;
            }
            check(ca.size()>30&&cb.size()>30&&different>50,"missing independent rendered palettes: "+ca.size()+"/"+cb.size()+" delta="+different);
            for(int i=0;i<8;i++) {
                final int n=i;
                ui(() -> {views[1].accent=n%2==0?0xffa6d948:0xffb78bf4;views[1].getLayoutParams().width=views[0].getWidth()-n-1;views[1].requestLayout();views[1].invalidate();views[0].invalidate();});
                SystemClock.sleep(110);
                Bitmap next=capture(views[0]);
                if (!a.sameAs(next)) {
                    int changed=0,max=0;
                    for(int y=0;y<a.getHeight();y++)for(int x=0;x<a.getWidth();x++) {
                        int pa=a.getPixel(x,y),pn=next.getPixel(x,y);
                        if(pa!=pn)changed++;
                        max=Math.max(max,Math.abs(Color.red(pa)-Color.red(pn)));
                    }
                    result.putString("shader-diagnostic","pass="+i+" changedPixels="+changed+" maxRed="+max+" draws="+views[0].draws+"/"+views[1].draws);
                }
                check(a.sameAs(next),"another owner's palette/resize modified the first recording at pass "+i);next.recycle();
            }
            result.putString("shader-owners","two hardware previews, distinct palettes, 8 peer resizes, unchanged first output; API "+Build.VERSION.SDK_INT+" ("+(Build.VERSION.SDK_INT>=33?"AGSL":"EGL")+")");
            java.io.File folder=new java.io.File(getTargetContext().getExternalFilesDir(null),"task8");folder.mkdirs();
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(folder,"shader-a.png"))){a.compress(Bitmap.CompressFormat.PNG,100,out);}
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(folder,"shader-b.png"))){b.compress(Bitmap.CompressFormat.PNG,100,out);}
            a.recycle();b.recycle();
        } finally {
            ui(() -> {for(Preview v:views)if(v!=null)host.removeView(v);set.invoke(null,"maw_studio_bg_accent",old);config.getMethod("setInt",String.class,int.class).invoke(null,"maw_studio_bg_theme",theme);});
        }
    }
    private final class Frames extends View implements MawFrameClock.Renderer {
        final ArrayList<Long> times=new ArrayList<>();
        CountDownLatch nextFrames;
        Frames(){super(activity);}
        @Override protected void onDraw(Canvas c){c.drawColor(0xff5588aa);MawFrameClock.request(this);}
        @Override public void renderFrame(long nanos){
            check(MawFrameClock.nowNanos()==nanos,"frame timestamp lost");
            times.add(nanos);if(nextFrames!=null)nextFrames.countDown();MawFrameClock.request(this);
        }
    }
    private void hooks() throws Exception {
        step="concurrent hook registry";
        Class<?> c=type("com.exteragram.messenger.plugins.PluginsController"),config=type("com.exteragram.messenger.ExteraConfig");
        Object controller=c.getMethod("getInstance").invoke(null);
        boolean enabled=(boolean)config.getMethod("getPluginsEngine").invoke(null);
        Method add=c.getMethod("addEventHook",String.class,String.class,boolean.class,int.class);
        Method remove=c.getMethod("removeEventHook",String.class,String.class);
        String owner="task8_isolated_registry";
        List<Throwable> failures=Collections.synchronizedList(new ArrayList<>());
        try {
            config.getMethod("setPluginsEngine",boolean.class).invoke(null,true);
            ArrayList<Thread> threads=new ArrayList<>();
            for(int t=0;t<4;t++) {
                final int id=t;
                Thread thread=new Thread(() -> {
                    try {
                        for(int i=0;i<200;i++) {
                            String event="task8_"+id+"_"+i;
                            add.invoke(controller,owner,event,false,i);
                            if(i%2==0)remove.invoke(controller,owner,event);
                        }
                    } catch(Throwable error){failures.add(error);}
                });
                threads.add(thread);thread.start();
            }
            for(Thread thread:threads){thread.join(15000);check(!thread.isAlive(),"registry deadlock");}
            check(failures.isEmpty(),"registry exception "+failures);
            java.lang.reflect.Field f=c.getDeclaredField("hooks");f.setAccessible(true);
            Map<?,?> records=(Map<?,?>)f.get(controller);
            check(records.get(owner) instanceof Set && ((Set<?>)records.get(owner)).size()==400,"lost concurrent registration");
            c.getMethod("hasXposedHook",String.class,Class[].class).invoke(controller,"task8_dummy",new Class<?>[]{Activity.class});
            f=c.getDeclaredField("exactMatchEventHooksCache");f.setAccessible(true);Map<?,?> cache=(Map<?,?>)f.get(controller);
            for(int t=0;t<4;t++)for(int i=0;i<200;i++)check(cache.containsKey("task8_"+t+"_"+i)==(i%2==1),"stale hook cache");
            result.putString("hooks","800 real controller registrations + 400 concurrent removals; 400 surviving hooks; derived cache agrees");
        } finally {
            c.getMethod("removeHooksByPluginId",String.class).invoke(controller,owner);
            config.getMethod("setPluginsEngine",boolean.class).invoke(null,enabled);
        }
    }
    private void frames() throws Exception {
        step="vsync lifecycle";
        Frames[] v={null};
        CountDownLatch initialFrames=new CountDownLatch(6);
        ui(() -> {
            v[0]=new Frames();
            v[0].nextFrames=initialFrames;
            host.addView(v[0],params(dp(60),dp(60),dp(12),dp(220)));
        });
        try {
            check(initialFrames.await(10,TimeUnit.SECONDS),"missing vsync callbacks: "+initialFrames.getCount());
            ui(() -> {check(v[0].times.size()>5,"no vsync callbacks");v[0].setVisibility(View.INVISIBLE);});
            SystemClock.sleep(250);int[] hidden={0};ui(() -> hidden[0]=v[0].times.size());
            CountDownLatch visibleFrames=new CountDownLatch(3);
            SystemClock.sleep(250);ui(() -> {check(v[0].times.size()==hidden[0],"hidden frame loop");v[0].nextFrames=visibleFrames;v[0].setVisibility(View.VISIBLE);});
            check(visibleFrames.await(5,TimeUnit.SECONDS),"no visibility wake");
            ui(() -> check(v[0].times.size()>hidden[0]+2,"no visibility wake"));
            Dialog[] box={null};ui(() -> {box[0]=new Dialog(activity);box[0].setContentView(new TextView(activity));box[0].show();});
            SystemClock.sleep(250);int[] unfocused={0};ui(() -> unfocused[0]=v[0].times.size());
            CountDownLatch focusedFrames=new CountDownLatch(3);
            SystemClock.sleep(250);ui(() -> {check(v[0].times.size()==unfocused[0],"unfocused frame loop");v[0].nextFrames=focusedFrames;box[0].dismiss();});
            check(focusedFrames.await(5,TimeUnit.SECONDS),"no focus wake");
            ui(() -> {
                check(v[0].times.size()>unfocused[0]+2,"no focus wake: frames="+v[0].times.size()+" paused="+unfocused[0]+" focus="+v[0].hasWindowFocus()+" canRender="+MawFrameClock.INSTANCE.canRender(v[0])+" display="+v[0].getDisplay().getState());
                for(int i=1;i<v[0].times.size();i++)check(v[0].times.get(i)>v[0].times.get(i-1),"duplicate or reversed vsync");
                WindowManager.LayoutParams p=activity.getWindow().getAttributes();
                p.preferredRefreshRate=90;p.preferredDisplayModeId=1;activity.getWindow().setAttributes(p);
                type(root+"MawMotion").getMethod("applyPreferredRefreshRate",Window.class).invoke(null,activity.getWindow());
                p=activity.getWindow().getAttributes();check(p.preferredDisplayModeId==0&&p.preferredRefreshRate==0,"display mode pinned");
                result.putString("vsync",v[0].times.size()+" monotonic callbacks at display "+MawFrameClock.refreshRate(v[0])+"Hz; hidden/focus pause and wake; automatic display policy");
            });
        } finally {ui(() -> host.removeView(v[0]));}
    }
    private Object field(Object target, String name) throws Exception {
        java.lang.reflect.Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(target);
    }
    private void assign(Object target,String name,Object value) throws Exception {
        java.lang.reflect.Field f=target.getClass().getDeclaredField(name);f.setAccessible(true);f.set(target,value);
    }
    private void indicators() throws Exception {
        step="indicator vsync and cancellation";
        String[] names={"ScrollSlidingTextTabStrip","FilterTabsView","ViewPagerFixed$TabsView"};
        for(int kind=0;kind<3;kind++) {
            final int k=kind;
            Class<?> c=type("org.telegram.ui.Components."+names[k]);View[] v={null};
            ArrayList<Float> progress=new ArrayList<>();
            try {
                ui(() -> {
                    v[0]=(View)(k==0?c.getConstructor(android.content.Context.class).newInstance(activity):
                        k==1?c.getConstructor(android.content.Context.class,org.telegram.ui.ActionBar.Theme.ResourcesProvider.class).newInstance(activity,null):
                        c.getConstructor(android.content.Context.class,boolean.class,int.class,org.telegram.ui.ActionBar.Theme.ResourcesProvider.class).newInstance(activity,true,0,null));
                    Class<?> delegate=type(c.getName()+"$"+(k==0?"ScrollSlidingTabStripDelegate":k==1?"FilterTabsViewDelegate":"TabsViewDelegate"));
                    Object proxy=java.lang.reflect.Proxy.newProxyInstance(delegate.getClassLoader(),new Class<?>[]{delegate},(p,m,args)->{
                        if(m.getName().equals("onPageScrolled")) progress.add((float)args[0]);
                        if(m.getReturnType()==boolean.class)return true;
                        if(m.getReturnType()==int.class)return 0;
                        return null;
                    });
                    c.getMethod("setDelegate",delegate).invoke(v[0],proxy);
                    for(int id=0;id<2;id++) {
                        if(k==0)c.getMethod("addTextTab",int.class,CharSequence.class).invoke(v[0],id,"Tab "+id);
                        else if(k==1)c.getMethod("addTab",int.class,int.class,CharSequence.class,int.class).invoke(v[0],id,id,"Tab "+id,0);
                        else c.getMethod("addTab",int.class,CharSequence.class).invoke(v[0],id,"Tab "+id);
                    }
                    if(k==1)c.getMethod("finishAddingTabs",boolean.class).invoke(v[0],false);
                    else c.getMethod("finishAddingTabs").invoke(v[0]);
                    host.addView(v[0],params(Math.min(host.getWidth()-dp(24),dp(400)),dp(54),dp(12),dp(70)));
                });
                SystemClock.sleep(250);
                Job start=()->{
                    progress.clear();
                    if(k==0)c.getMethod("scrollTo",int.class).invoke(v[0],1);
                    else if(k==1)c.getMethod("scrollToTab",type(c.getName()+"$Tab"),int.class).invoke(v[0],c.getMethod("getTab",int.class).invoke(v[0],1),1);
                    else c.getMethod("scrollToTab",int.class,int.class).invoke(v[0],1,1);
                };
                ui(start);
                // A deliberately missed frame must not turn a 200–320ms route into a
                // frame-count animation. This delay belongs only to the test harness.
                ui(()->SystemClock.sleep(120));
                boolean[] running={true};
                for(int n=0;n<25&&running[0];n++){SystemClock.sleep(50);ui(()->running[0]=(boolean)c.getMethod("isAnimatingIndicator").invoke(v[0]));}
                ui(()->{
                    check(!running[0]&&v[0].isEnabled(),names[k]+" did not complete");
                    check(!progress.isEmpty()&&progress.get(progress.size()-1)==1f,names[k]+" final progress");
                    check(progress.size()<90,names[k]+" busy loop: "+progress.size());
                    for(float f:progress)check(f>=0f&&f<=1f,names[k]+" out-of-range progress");
                    if(k==0)c.getMethod("scrollTo",int.class).invoke(v[0],0);
                    else if(k==1)c.getMethod("scrollToTab",type(c.getName()+"$Tab"),int.class).invoke(v[0],c.getMethod("getTab",int.class).invoke(v[0],0),0);
                    else c.getMethod("scrollToTab",int.class,int.class).invoke(v[0],0,0);
                    v[0].layout(v[0].getLeft(),v[0].getTop(),v[0].getRight()-7,v[0].getBottom());
                    check(!(boolean)c.getMethod("isAnimatingIndicator").invoke(v[0])&&v[0].isEnabled(),names[k]+" resize did not settle");
                    check(field(v[0],k==2?"tabsAnimator":"indicatorAnimator")==null,names[k]+" stale resize animator");
                    start.run();host.removeView(v[0]);
                    check(field(v[0],k==2?"tabsAnimator":"indicatorAnimator")==null,names[k]+" stale detach animator");
                });
                int count=progress.size();SystemClock.sleep(150);
                ui(()->check(progress.size()==count,names[k]+" callbacks after detach"));
            } finally {ui(()->{if(v[0]!=null)host.removeView(v[0]);});}
        }
        result.putString("indicators","3 tab implementations: elapsed-time completion after 120ms jank, resize settling, detach cancellation, no callbacks after detach");
    }
    @SuppressWarnings({"unchecked","rawtypes"})
    private void routes() throws Exception {
        step="route lifecycle";
        Class<?> config=type("com.exteragram.messenger.ExteraConfig"),mode=type("com.exteragram.messenger.TransitionAnimation");
        Object previous=config.getMethod("getTransitionAnimation").invoke(null);
        Method set=config.getMethod("setTransitionAnimation",mode);
        Class<?> c=type("org.telegram.ui.ActionBar.ActionBarLayout");
        Method start=c.getDeclaredMethod("startLayoutAnimation",boolean.class,boolean.class);start.setAccessible(true);
        Object[] route={null};int[] completions={0};
        try {
            for(String name:new String[]{"DEFAULT","AOSP","SPRING"}) for(boolean preview:new boolean[]{false,true}) {
                final boolean p=preview;
                ui(()->{
                    set.invoke(null,Enum.valueOf((Class)mode,name));
                    route[0]=c.getConstructor(android.content.Context.class,boolean.class).newInstance(activity,false);
                    c.getMethod("setFragmentStack",java.util.List.class).invoke(route[0],new ArrayList<>());
                    assign(route[0],"previewBackgroundDrawable",new android.graphics.drawable.ColorDrawable(Color.BLACK));
                    assign(route[0],"materialDuration",0L);
                    host.addView((View)route[0],params(dp(160),dp(160),dp(12),dp(100)));
                    assign(route[0],"transitionAnimationInProgress",true);
                    assign(route[0],"onOpenAnimationEndRunnable",(Runnable)()->completions[0]++);
                    start.invoke(route[0],true,p);
                    check(field(route[0],name.equals("SPRING")?"currentSpringAnimation":"currentAnimation")!=null,"route has no owned animator "+name+" preview="+p);
                });
                ui(()->SystemClock.sleep(120));
                boolean[] running={true};
                for(int n=0;n<50&&running[0];n++){SystemClock.sleep(50);ui(()->running[0]=(boolean)field(route[0],"transitionAnimationInProgress"));}
                ui(()->{
                    check(!running[0],"route did not finish "+name+" preview="+p);
                    assign(route[0],"transitionAnimationInProgress",true);
                    assign(route[0],"onOpenAnimationEndRunnable",(Runnable)()->completions[0]++);
                    start.invoke(route[0],true,p);
                    host.removeView((View)route[0]);
                    check(!(boolean)field(route[0],"transitionAnimationInProgress"),"route alive after detach");
                    check(field(route[0],"currentAnimation")==null&&field(route[0],"currentSpringAnimation")==null,"animator alive after detach");
                    route[0]=null;
                });
            }
            check(completions[0]==12,"route completion count "+completions[0]);
            result.putString("routes","DEFAULT/AOSP/SPRING × normal/preview; elapsed-time finish and detach cancellation; exactly 12 completion callbacks");
        } finally {ui(()->{if(route[0]!=null)host.removeView((View)route[0]);set.invoke(null,previous);});}
    }
    private void keyboard() throws Exception {
        step="IME window anchoring";
        Dialog[] box={null};EditText[] edit={null};int[] original={0};
        try {
            ui(() -> {
                box[0]=new Dialog(activity);edit[0]=new EditText(activity);edit[0].setSingleLine(true);
                edit[0].setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI|android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN);
                edit[0].setText("Anchor test");box[0].setContentView(edit[0]);
                box[0].getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
                box[0].show();box[0].getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT,WindowManager.LayoutParams.MATCH_PARENT);
            });
            ui(() -> edit[0].requestFocus());
            InputMethodManager ime=(InputMethodManager)activity.getSystemService(Activity.INPUT_METHOD_SERVICE);
            boolean[] served={false};
            for(int n=0;n<50&&!served[0];n++) {
                SystemClock.sleep(100);
                ui(() -> served[0]=edit[0].hasWindowFocus()&&ime.isActive(edit[0]));
            }
            ui(() -> {
                check(served[0],"editor not served: windowFocus="+edit[0].hasWindowFocus()+" focused="+edit[0].hasFocus()+" active="+ime.isActive(edit[0]));
                original[0]=(int)call(geometry(edit[0]),"getHeight");
                check(ime.showSoftInput(edit[0],InputMethodManager.SHOW_IMPLICIT),"IME rejected served editor");
            });
            boolean[] visible={false};
            for(int n=0;n<30&&!visible[0];n++){SystemClock.sleep(100);ui(() -> visible[0]=edit[0].getRootWindowInsets().isVisible(WindowInsets.Type.ime()));}
            ui(() -> {
                check(visible[0],"keyboard did not become visible");
                int actual=(int)call(geometry(edit[0]),"getHeight");
                check(Math.abs(actual-original[0])<=1,"backdrop height changed on IME: "+original[0]+" -> "+actual);
                result.putString("IME","real keyboard visible; pre-IME window height retained at "+actual+"px");
                ((InputMethodManager)activity.getSystemService(Activity.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(edit[0].getWindowToken(),0);
            });
        } finally {ui(() -> {if(box[0]!=null)box[0].dismiss();});}
    }
    @Override public void onStart() {
        try {
            Class<?> launch=type("org.telegram.ui.LaunchActivity");
            getTargetContext().startActivity(new Intent(Intent.ACTION_MAIN).setClass(getTargetContext(),launch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            for(int i=0;i<100&&activity==null;i++){SystemClock.sleep(150);ui(() -> {Activity a=(Activity)launch.getField("instance").get(null);if(a!=null&&a.hasWindowFocus())activity=a;});}
            check(activity!=null,"no focused activity");
            if(landscape) {
                ui(() -> {previousOrientation=activity.getRequestedOrientation();activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);});
                boolean[] wide={false};
                for(int i=0;i<40&&!wide[0];i++){SystemClock.sleep(100);ui(() -> {View decor=activity.getWindow().getDecorView();wide[0]=decor.getWidth()>decor.getHeight();});}
                check(wide[0],"activity did not enter landscape");
            }
            ui(() -> {host=new FrameLayout(activity);host.setBackgroundColor(Color.BLACK);((ViewGroup)activity.getWindow().getDecorView()).addView(host,new ViewGroup.LayoutParams(-1,-1));});
            SystemClock.sleep(200);
            if ("shaders".equals(qa)) shaders();
            else {styles();coordinates();frames();keyboard();hooks();indicators();routes();shaders();}
            result.putString("platform","API "+Build.VERSION.SDK_INT);result.putString("status","OK");
        } catch(Throwable t) {
            android.util.Log.e("MawTask8",step,t);StringBuilder error=new StringBuilder(step);
            while(t!=null){error.append(" | ").append(t.toString());if(t.getStackTrace().length>0)error.append(" @ ").append(t.getStackTrace()[0]);t=t.getCause();}
            result.putString("failed",error.toString());
        } finally {
            try {ui(() -> {if(host!=null&&host.getParent() instanceof ViewGroup)((ViewGroup)host.getParent()).removeView(host);if(activity!=null&&previousOrientation!=Integer.MIN_VALUE)activity.setRequestedOrientation(previousOrientation);});}
            catch(Exception error){result.remove("status");result.putString("failed","fixture cleanup: "+error);}
        }
        finish("OK".equals(result.getString("status"))?-1:0,result);
    }
}
