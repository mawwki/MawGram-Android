package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import com.exteragram.messenger.maw.*;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.*;
import org.telegram.utils.glass.*;
import org.telegram.utils.glass.source.*;
import org.telegram.ui.Components.blur3.capture.IBlur3Capture;
import java.lang.reflect.*;

/** Reproductions from the profile screenshots and the complete 429-frame recording. */
public final class Task13Checks {
    /** Same-window consumers as during navigation; sample both revisions with the same harness. */
    public static String producerMetrics(Instrumentation test, Activity activity) throws Exception {
        ViewGroup root=(ViewGroup)activity.getWindow().getDecorView();
        View[] underlays=new View[2];
        try {
            Task12Checks.ui(test,()->{
                for(int i=0;i<underlays.length;i++){
                    underlays[i]=new View(activity){
                        @Override protected void onDraw(Canvas canvas){
                            MawGlass.paintUnifiedWindowBackground(canvas,this);
                            postInvalidateOnAnimation();
                        }
                    };
                    root.addView(underlays[i],new FrameLayout.LayoutParams(-1,-1));
                }
            });
            return "3 wallpaper consumers; "+GlassFrameMetrics.runLens(test,activity);
        } finally {
            Task12Checks.ui(test,()->{for(View view:underlays)if(view!=null)root.removeView(view);});
        }
    }
    static Field field(Class<?> type,String name)throws Exception {
        for(Class<?> c=type;c!=null;c=c.getSuperclass())try{Field f=c.getDeclaredField(name);f.setAccessible(true);return f;}catch(NoSuchFieldException ignored){}
        throw new NoSuchFieldException(name);
    }
    public static void run(Instrumentation t,Activity a,String scenario)throws Exception {
        if(scenario.equals("wallpaper13")){wallpaper(t,a);return;}
        if(scenario.equals("scene13")){for(int design=1;design<=6;design++)wallpaper(t,a,design);return;}
        if(scenario.equals("sharing13") && android.os.Build.VERSION.SDK_INT>=33)MawStudio.INSTANCE.prepare(5);
        Task12Checks.ui(t,()->{
            int mode=MawGlass.currentStyleMode();
            try {
                MawGlass.setStyleMode(0);
                switch(scenario){
                    case "buttons13": buttons(a);break;
                    case "banner13": banner(a);break;
                    case "header13": header(a);break;
                    case "rounding13": rounding(a);break;
                    case "sharing13": sharing(a);break;
                    case "edge13": edge(a);break;
                    case "motion13": motion();break;
                    case "projection13": projection(a);break;
                    default: throw new IllegalArgumentException(scenario);
                }
            } finally{MawGlass.setStyleMode(mode);}
        });
    }
    /** Ancestor property animations must refresh window sampling without an idle redraw loop. */
    static void projection(Activity activity) {
        class Probe extends View {
            int invalidations;
            Probe(){super(activity);}
            @Override public void invalidate(){invalidations++;super.invalidate();}
        }
        ViewGroup root=(ViewGroup)activity.getWindow().getDecorView();
        FrameLayout parent=new FrameLayout(activity);
        Probe sample=new Probe();
        parent.addView(sample,new FrameLayout.LayoutParams(320,480));
        root.addView(parent,new FrameLayout.LayoutParams(320,480));
        try {
            parent.layout(0,0,320,480);sample.layout(0,0,320,480);
            com.exteragram.messenger.maw.MawBackdropAnchor.INSTANCE.of(sample);
            sample.invalidations=0;
            root.getViewTreeObserver().dispatchOnPreDraw();
            if(sample.invalidations!=0)throw new AssertionError("Stable wallpaper projection invalidates every traversal");
            parent.setScaleX(.98f);parent.setScaleY(.98f);
            sample.invalidations=0;
            root.getViewTreeObserver().dispatchOnPreDraw();
            if(sample.invalidations==0)throw new AssertionError("Retained wallpaper ignores ancestor scale");
            com.exteragram.messenger.maw.MawBackdropAnchor.INSTANCE.of(sample);
            sample.invalidations=0;
            root.getViewTreeObserver().dispatchOnPreDraw();
            if(sample.invalidations!=0)throw new AssertionError("Settled projection keeps invalidating");
            parent.setTranslationX(17f);sample.invalidations=0;
            root.getViewTreeObserver().dispatchOnPreDraw();
            if(sample.invalidations==0)throw new AssertionError("Retained wallpaper ignores ancestor translation");
            root.removeView(parent);sample.invalidations=0;
            root.getViewTreeObserver().dispatchOnPreDraw();
            if(sample.invalidations!=0)throw new AssertionError("Detached wallpaper remains an active projection consumer");
        } finally {root.removeView(parent);}
    }
    static void motion() {
        java.util.HashMap<String,Object> saved=new java.util.HashMap<>();Object owner=new Object();
        try{
            for(String key:new String[]{"maw_anim_enabled","maw_opt_static_md3e"})saved.put(key,MawConfig.boolValue(key));
            for(String key:new String[]{"maw_anim_intensity","maw_studio_bg_style","maw_studio_bg_speed"})saved.put(key,MawConfig.intValue(key));
            MawConfig.setBool("maw_anim_enabled",true);MawConfig.setBool("maw_opt_static_md3e",false);MawConfig.setInt("maw_anim_intensity",2);MawConfig.setInt("maw_studio_bg_style",5);MawConfig.setInt("maw_studio_bg_speed",100);
            long now=System.nanoTime();MawStudio.INSTANCE.onResume();MawStudio.INSTANCE.onFrame(now);
            float before=MawStudio.INSTANCE.phase();MawStudio.beginTransition(owner);
            MawStudio.INSTANCE.onFrame(now+16_000_000L);float first=MawStudio.INSTANCE.phase();
            if(first==before)throw new AssertionError("Navigation freezes the animated wallpaper timeline");
            MawStudio.INSTANCE.onFrame(now+32_000_000L);float second=MawStudio.INSTANCE.phase();MawStudio.endTransition(owner);MawStudio.INSTANCE.onFrame(now+48_000_000L);float third=MawStudio.INSTANCE.phase();
            if(Math.abs((third-second)-(second-first))>1e-5)throw new AssertionError("Navigation changes wallpaper phase increment");
        } finally{MawStudio.endTransition(owner);MawConfig.setValues(saved);MawStudio.INSTANCE.onResume();}
    }
    static void edge(Activity a)throws Exception {
        boolean unified=MawConfig.boolValue("maw_glass_unified_bg");
        try {
            MawConfig.setBool("maw_glass_unified_bg",false);
            org.telegram.ui.ProfileActivity profile=new org.telegram.ui.ProfileActivity(new android.os.Bundle());
            ActionBar bar=new ActionBar(a);field(profile.getClass(),"actionBar").set(profile,bar);
            field(profile.getClass(),"extraHeight").setFloat(profile,1000f);
            Class<?> type=Class.forName("org.telegram.ui.ProfileActivity$TopView");
            Constructor<?> ctor=type.getDeclaredConstructor(profile.getClass(),Context.class);ctor.setAccessible(true);
            View top=(View)ctor.newInstance(profile,a);top.setBackgroundColor(Color.RED);
            int height=1000+ActionBar.getCurrentActionBarHeight()+(bar.getOccupyStatusBar()?AndroidUtilities.statusBarHeight:0);
            top.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
            top.layout(0,0,320,height);
            Bitmap pixels=Bitmap.createBitmap(320,height,Bitmap.Config.ARGB_8888);top.draw(new Canvas(pixels));
            if(Color.alpha(pixels.getPixel(160,100))==0)throw new AssertionError("Empty header fixture");
            int alpha=Color.alpha(pixels.getPixel(160,height-1));
            if(alpha<250)throw new AssertionError("Header material still has a hard cut after the photo feather: bottom alpha="+alpha);
            save(a,pixels,"profile-footer");pixels.recycle();
        } finally{MawConfig.setBool("maw_glass_unified_bg",unified);}
    }
    static void sharing(Activity a)throws Exception {
        if(android.os.Build.VERSION.SDK_INT<33)return;
        ViewGroup root=(ViewGroup)a.getWindow().getDecorView();FrameLayout host=new FrameLayout(a);View first=new View(a),second=new View(a);
        host.addView(first);host.addView(second);root.addView(host,new FrameLayout.LayoutParams(320,480));
        int style=MawConfig.intValue("maw_studio_bg_style");
        try {
            MawConfig.setInt("maw_studio_bg_style",5);
            android.graphics.RenderNode recording=new android.graphics.RenderNode("WallpaperOwnershipCheck");recording.setPosition(0,0,320,480);
            Canvas c=recording.beginRecording();MawStudio.INSTANCE.paint(c,320,480,Color.RED,true,first);MawStudio.INSTANCE.paint(c,320,480,Color.RED,true,second);recording.endRecording();
            Class<?> shader=Class.forName("com.exteragram.messenger.maw.MawStudio$CanvasShader");
            java.util.Map<?,?> layers=(java.util.Map<?,?>)field(shader,"layers").get(null);
            if(layers.containsKey(first)||layers.containsKey(second)||!layers.containsKey(root))throw new AssertionError("Each wallpaper consumer creates its own full-screen AGSL render target");
            Object window=layers.get(root);
            c=recording.beginRecording();MawStudio.INSTANCE.paintPreview(c,160,240,Color.RED,true,5,0f,first);recording.endRecording();
            if(layers.get(root)!=window)throw new AssertionError("Preview replaced window producer");
            recording.discardDisplayList();
        } finally{root.removeView(host);MawConfig.setInt("maw_studio_bg_style",style);}
    }
    static void commit(Instrumentation t,View root,Runnable change)throws Exception {
        java.util.concurrent.CountDownLatch done=new java.util.concurrent.CountDownLatch(1);
        t.runOnMainSync(()->{root.getViewTreeObserver().registerFrameCommitCallback(done::countDown);change.run();root.invalidate();});
        if(!done.await(10,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("Missing committed frame");
    }
    static void wallpaper(Instrumentation t,Activity a)throws Exception {
        wallpaper(t,a,5);
    }
    static void wallpaper(Instrumentation t,Activity a,int design)throws Exception {
        if(android.os.Build.VERSION.SDK_INT<29)return;
        java.util.HashMap<String,Object> saved=new java.util.HashMap<>();
        ViewGroup root=(ViewGroup)a.getWindow().getDecorView();FrameLayout[] host={null};
        org.telegram.ui.Components.SizeNotifierFrameLayout[] chat={null};
        View[] marker={null};int[] xy=new int[2];
        Bitmap before=null;
        java.util.concurrent.CountDownLatch warm=new java.util.concurrent.CountDownLatch(1);
        try {
            Task12Checks.ui(t,()->{
                for(String key:new String[]{"maw_glass","maw_glass_unified_bg","maw_video_bg_enabled"})saved.put(key,MawConfig.boolValue(key));
                for(String key:new String[]{"maw_studio_bg_style","maw_studio_bg_speed","maw_studio_bg_theme"})saved.put(key,MawConfig.intValue(key));
                saved.put("maw_base_md3",MawConfig.boolValue("maw_base_md3"));saved.put("md3",MawConfig.boolValue("md3"));saved.put("md3_expressive",MawConfig.boolValue("md3_expressive"));
                MawGlass.setStyleMode(0);MawConfig.setBool("maw_glass_unified_bg",true);MawConfig.setBool("maw_video_bg_enabled",false);
                MawConfig.setInt("maw_studio_bg_style",design);MawConfig.setInt("maw_studio_bg_speed",0);MawConfig.setInt("maw_studio_bg_theme",1);
                host[0]=new FrameLayout(a);
                host[0].addView(new View(a){protected void onDraw(Canvas c){MawGlass.paintUnifiedWindowBackground(c,this);if(MawStudio.INSTANCE.prepareFrame(this))warm.countDown();}},new FrameLayout.LayoutParams(-1,-1));
                marker[0]=new View(a);marker[0].setBackgroundColor(Color.GREEN);FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(32,32,Gravity.BOTTOM|Gravity.LEFT);host[0].addView(marker[0],lp);
                root.addView(host[0],new FrameLayout.LayoutParams(-1,-1));
            });
            MawStudio.INSTANCE.prepare(design);
            if(!warm.await(15,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("Initial window producer not ready");
            commit(t,root,()->host[0].getChildAt(0).invalidate());
            Task12Checks.ui(t,()->marker[0].getLocationOnScreen(xy));
            before=screen(t,xy,Color.GREEN);
            save(a,before,"wallpaper-"+design+"-before");
            java.util.concurrent.CountDownLatch ready=new java.util.concurrent.CountDownLatch(1);
            Task12Checks.ui(t,()->{
                chat[0]=new org.telegram.ui.Components.SizeNotifierFrameLayout(a);chat[0].setBackgroundImage(null,false);
                host[0].addView(chat[0],1,new FrameLayout.LayoutParams(-1,-1));
                MawStudioBackdrop bg=(MawStudioBackdrop)field(chat[0].getClass(),"backgroundView").get(chat[0]);
                if(!bg.awaitStudioFrame(ready::countDown))ready.countDown();
                if(bg.getChildCount()!=0)throw new AssertionError("Chat owns an independent asynchronous EGL queue");
            });
            if(!ready.await(15,java.util.concurrent.TimeUnit.SECONDS)){
                Task12Checks.ui(t,()->{
                    ViewGroup bg=(ViewGroup)field(chat[0].getClass(),"backgroundView").get(chat[0]);
                    View layer=bg.getChildAt(0);
                    if(layer==null){android.util.Log.i("MawChecks","Common producer prepared="+MawStudio.INSTANCE.prepared(design));return;}
                    for(String key:new String[]{"targetWidth","targetHeight","bufferWidth","bufferHeight","frontStyle","window","surface"})android.util.Log.i("MawChecks","Producer "+key+"="+field(layer.getClass(),key).get(layer));
                    Object output=field(layer.getClass(),"window").get(layer);android.util.Log.i("MawChecks","Producer request="+field(output.getClass(),"requested").get(output));
                    android.util.Log.i("MawChecks","Producer bounds="+layer.getWidth()+"x"+layer.getHeight()+" attached="+layer.isAttachedToWindow()+" available="+((TextureView)layer).isAvailable()+" texture="+((TextureView)layer).getSurfaceTexture());
                });
                throw new AssertionError("Wallpaper producer not ready");
            }
            double worst=0;
            for(int step=0;step<5;step++){
                final int stage=step;int color=new int[]{Color.BLUE,Color.RED,Color.YELLOW,Color.CYAN,Color.GREEN}[step];
                commit(t,root,()->{
                    chat[0].setAlpha(stage==1||stage==3?.5f:1f);chat[0].setScaleX(stage==2||stage==3?.98f:1f);chat[0].setScaleY(stage==2||stage==3?.98f:1f);
                    marker[0].setBackgroundColor(color);
                });
                Bitmap after=screen(t,xy,color);long sum=0;int n=0;
                for(int y=100;y<before.getHeight()-150;y+=5)for(int x=30;x<before.getWidth()-30;x+=5){int b=before.getPixel(x,y),c=after.getPixel(x,y);sum+=Math.abs(Color.red(b)-Color.red(c))+Math.abs(Color.green(b)-Color.green(c))+Math.abs(Color.blue(b)-Color.blue(c));n+=3;}
                save(a,after,"wallpaper-"+design+"-stage-"+step);after.recycle();double error=sum/(double)n;android.util.Log.i("MawChecks","Wallpaper style="+design+" handoff stage="+step+" RGB MAE="+error);worst=Math.max(worst,error);
            }
            if(worst>5)throw new AssertionError("Wallpaper changes crop/brightness at handoff RGB MAE="+worst);
        } finally {
            if(before!=null)before.recycle();
            Task12Checks.ui(t,()->{if(host[0]!=null)root.removeView(host[0]);MawConfig.setValues(saved);MawGlass.invalidateCache();});
        }
    }
    static void save(Activity a,Bitmap image,String name)throws Exception {
        java.io.File dir=new java.io.File(a.getExternalFilesDir(null),"task13");dir.mkdirs();
        try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(dir,name+".png"))){image.compress(Bitmap.CompressFormat.PNG,100,out);}
    }
    static Bitmap screen(Instrumentation t,int[] marker,int color)throws Exception {
        long until=android.os.SystemClock.elapsedRealtime()+10000;
        do{Bitmap b=t.getUiAutomation().takeScreenshot();int c=b.getPixel(marker[0]+12,marker[1]+12);if(c==color)return b;b.recycle();}while(android.os.SystemClock.elapsedRealtime()<until);
        throw new AssertionError("Compositor marker not presented");
    }
    static void buttons(Activity a)throws Exception {
        for(int mode:new int[]{0,1,2,3}) {
            MawGlass.setStyleMode(mode);
            SimpleActionBar bar=new SimpleActionBar(a,null);
            SimpleActionBarMenu menu=bar.createMenu();
            View search=menu.addItem(1,0);
            View more=menu.addItem(2,0);
            int w=AndroidUtilities.dp(360),h=AndroidUtilities.dp(56);
            menu.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.AT_MOST),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
            menu.layout(0,0,menu.getMeasuredWidth(),h);
            float distance=Math.abs(more.getX()+more.getWidth()/2f-search.getX()-search.getWidth()/2f);
            if(mode==0 && distance<AndroidUtilities.dp(46))throw new AssertionError("Glass circles overlap: centre spacing="+distance+", diameter="+AndroidUtilities.dp(42));
            if(mode!=0 && Math.abs(distance-(AndroidUtilities.dp(48)-2*AndroidUtilities.dp(5)))>1)throw new AssertionError("Neighbour style menu spacing changed");
        }
        // Cached tabs can acquire a new style without reconstructing their menu items.
        for(int initial:new int[]{0,3})for(int target:new int[]{0,1,2,3}) {
            MawGlass.setStyleMode(initial);
            SimpleActionBar bar=new SimpleActionBar(a,null);
            SimpleActionBarMenu menu=bar.createMenu();
            View first=menu.addItem(1,0),second=menu.addItem(2,0);
            int w=AndroidUtilities.dp(360),h=AndroidUtilities.dp(56);
            menu.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.AT_MOST),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
            menu.layout(0,0,menu.getMeasuredWidth(),h);
            MawGlass.setStyleMode(target);bar.updateColors();
            menu.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.AT_MOST),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
            menu.layout(0,0,menu.getMeasuredWidth(),h);
            float distance=Math.abs(second.getX()-first.getX());
            int expected=AndroidUtilities.dp(48)-(target==0?0:2*AndroidUtilities.dp(5));
            if(Math.abs(distance-expected)>1)throw new AssertionError("Cached menu keeps spacing from style "+initial+" after changing to "+target+": "+distance+" != "+expected);
        }
    }
    static void banner(Activity a)throws Exception {
        UserConfig config=UserConfig.getInstance(UserConfig.selectedAccount);
        Field client=field(UserConfig.class,"clientUserId");long saved=client.getLong(config);
        Field currentUser=field(UserConfig.class,"currentUser");Object savedUser=currentUser.get(config);
        if(saved!=0||savedUser!=null)throw new AssertionError("Synthetic account required");
        Bitmap image=Bitmap.createBitmap(320,480,Bitmap.Config.ARGB_8888);image.eraseColor(Color.RED);
        MawProfileBanner banner=null;View owner=new View(a);ViewGroup root=(ViewGroup)a.getWindow().getDecorView();
        try {
            client.setLong(config,8015999520L);
            org.telegram.tgnet.TLRPC.TL_user user=new org.telegram.tgnet.TLRPC.TL_user();user.id=8015999520L;currentUser.set(config,user);
            root.addView(owner,new FrameLayout.LayoutParams(320,480));owner.layout(0,0,320,480);
            banner=new MawProfileBanner(owner,UserConfig.selectedAccount,8015999520L);banner.showBanner(image);
            Bitmap pixels=Bitmap.createBitmap(320,480,Bitmap.Config.ARGB_8888);
            banner.draw(new Canvas(pixels),320,480,1f);
            int middle=Color.alpha(pixels.getPixel(160,200)),bottom=Color.alpha(pixels.getPixel(160,479));
            if(middle==0){
                Method current=MawProfileBanner.class.getDeclaredMethod("current");current.setAccessible(true);
                android.util.Log.i("MawChecks","Banner current="+current.invoke(banner)+" image="+field(banner.getClass(),"image").get(banner)+" shader="+field(banner.getClass(),"imageShader").get(banner));
                Paint p=(Paint)field(banner.getClass(),"featherPaint").get(banner);
                new Canvas(pixels).drawRect(0,0,320,480,p);android.util.Log.i("MawChecks","Banner direct shader alpha="+Color.alpha(pixels.getPixel(160,200))+" paintAlpha="+p.getAlpha());
                Paint mask=new Paint();mask.setShader((Shader)field(banner.getClass(),"feather").get(banner));
                new Canvas(pixels).drawColor(Color.TRANSPARENT,PorterDuff.Mode.CLEAR);new Canvas(pixels).drawRect(0,0,320,480,mask);android.util.Log.i("MawChecks","Banner mask alpha="+Color.alpha(pixels.getPixel(160,200)));
            }
            if(middle<110 || bottom>3)throw new AssertionError("Banner ends with a hard edge: alpha middle="+middle+", bottom="+bottom);
            int previous=middle;
            for(int y=300;y<480;y++){int next=Color.alpha(pixels.getPixel(160,y));if(Math.abs(next-previous)>5)throw new AssertionError("Discontinuous banner feather");previous=next;}
            pixels.recycle();
        } finally{if(banner!=null)banner.dispose();root.removeView(owner);currentUser.set(config,savedUser);client.setLong(config,saved);}
    }
    static void header(Activity a)throws Exception {
        BaseFragmentSimpleGlass glass=new BaseFragmentSimpleGlass(new GlassEngine(),()->Color.BLACK);
        FrameLayout host=new FrameLayout(a);host.layout(0,0,320,480);glass.setViews(host,(View)null,null);
        glass.setCapture((c,p)->{}); // transparent gaps around scrolled profile rows / gift cards
        IBlur3Capture capture=(IBlur3Capture)field(BaseFragmentSimpleGlass.class,"capture").get(glass);
        Bitmap pixels=Bitmap.createBitmap(320,120,Bitmap.Config.ARGB_8888);
        capture.capture(new Canvas(pixels),new RectF(0,0,320,120));
        if(Color.alpha(pixels.getPixel(160,50))!=255)throw new AssertionError("Header capture lacks wallpaper floor; sharp scrolled content bleeds through its blur");
        pixels.recycle();
        for(int mode:new int[]{1,2,3}){
            MawGlass.setStyleMode(mode);glass.setCapture((c,p)->{});
            capture=(IBlur3Capture)field(BaseFragmentSimpleGlass.class,"capture").get(glass);
            pixels=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888);capture.capture(new Canvas(pixels),new RectF(0,0,32,32));
            if(Color.alpha(pixels.getPixel(16,16))!=0)throw new AssertionError("Other style capture changed");pixels.recycle();
        }
    }
    static void rounding(Activity a)throws Exception {
        org.telegram.ui.DialogsActivity dialogs=new org.telegram.ui.DialogsActivity(null);
        Class<?> type=Class.forName("org.telegram.ui.DialogsActivity$ContentView");
        Constructor<?> ctor=type.getDeclaredConstructor(org.telegram.ui.DialogsActivity.class,Context.class);ctor.setAccessible(true);
        View view=(View)ctor.newInstance(dialogs,a);view.layout(0,0,320,480);
        field(dialogs.getClass(),"panelSource").set(dialogs,new org.telegram.ui.MawGlassSource(()->view,new GlassSourceColor()));
        Paint tint=new Paint();tint.setColor(0x40000000);
        Method draw=type.getMethod("drawBlurRect",Canvas.class,float.class,Rect.class,Paint.class,boolean.class);draw.setAccessible(true);
        Bitmap pixels=Bitmap.createBitmap(320,480,Bitmap.Config.ARGB_8888);
        draw.invoke(view,new Canvas(pixels),0f,new Rect(0,0,320,240),tint,true);
        if(Color.alpha(pixels.getPixel(0,239))!=0 || Color.alpha(pixels.getPixel(160,239))==0)throw new AssertionError("Dialogs header has square lower corners");
        pixels.recycle();
    }
}
