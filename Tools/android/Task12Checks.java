package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.*;
import android.os.Build;
import android.util.Log;
import android.view.*;
import android.widget.*;
import java.lang.reflect.*;
import java.util.concurrent.*;
import org.telegram.ui.Components.ScrollSlidingTextTabStrip;

/** Exercises actual View measurement and GPU pixels; no Telegram account is required. */
public final class Task12Checks {
    interface Job { void run() throws Exception; }
    static void ui(Instrumentation t, Job j) throws Exception {
        Throwable[] error={null};
        t.runOnMainSync(()->{try{j.run();}catch(Throwable e){error[0]=e;}});
        if(error[0]!=null)throw new Exception(error[0]);
    }
    public static void run(Instrumentation t, Activity a, String scenario) throws Exception {
        if(scenario.equals("tabs12")){ui(t,()->tabs(a));return;}
        if(scenario.equals("lens12")){
            int mode=com.exteragram.messenger.maw.MawGlass.currentStyleMode();
            ui(t,()->com.exteragram.messenger.maw.MawGlass.setStyleMode(3));
            try{lens(t,a);}finally{ui(t,()->com.exteragram.messenger.maw.MawGlass.setStyleMode(mode));}
            return;
        }
        if(scenario.equals("topics12")){ui(t,()->topics(a));return;}
        if(scenario.equals("surface12")){ui(t,Task12Checks::surface);return;}
        if(scenario.equals("profile12")){ui(t,()->profile(a));return;}
        if(scenario.equals("gifts12")){ui(t,()->gifts(a));return;}
        if(scenario.equals("fade12")){ui(t,()->fade(a));return;}
        if(scenario.equals("coverage12")){coverage(t,a);return;}
        if(scenario.equals("topicrows12")){ui(t,()->topicRows(a));return;}
        if(scenario.equals("neutral12")){ui(t,Task12Checks::neutral);return;}
        if(scenario.equals("shared12")){ui(t,()->shared(a));return;}
        throw new IllegalArgumentException(scenario);
    }
    static void shared(Activity a)throws Exception {
        Class<?> gpu=Class.forName("com.exteragram.messenger.maw.MawStudioGl");Object engine=gpu.getField("INSTANCE").get(null);
        Class<?> quality=Class.forName("com.exteragram.messenger.maw.StudioResolution");
        Method draw=gpu.getMethod("draw",Canvas.class,float.class,float.class,int.class,boolean.class,int.class,float.class,View.class,int.class,quality,boolean.class);
        Field owners=gpu.getDeclaredField("owners");owners.setAccessible(true);
        ViewGroup root=(ViewGroup)a.getWindow().getDecorView();FrameLayout host=new FrameLayout(a);View first=new View(a),second=new View(a);host.addView(first);host.addView(second);root.addView(host,new FrameLayout.LayoutParams(120,240));
        try {
            Object q=quality.getConstructor().newInstance();
            draw.invoke(engine,null,120f,240f,0xff7cc6e8,true,1,0f,first,0,q,false);
            draw.invoke(engine,null,120f,240f,0xff7cc6e8,true,1,0f,second,0,q,false);
            java.util.Map<?,?> map=(java.util.Map<?,?>)owners.get(null);
            if(map.containsKey(first)||map.containsKey(second)||!map.containsKey(root))throw new AssertionError("Wallpaper consumers create separate EGL readback streams");
        } finally{root.removeView(host);}
    }
    static void neutral() {
        com.exteragram.messenger.maw.style.StyleSettings settings=new com.exteragram.messenger.maw.style.StyleSettings(0xffff0000,42,54,true,true,18,30);
        int c=com.exteragram.messenger.maw.style.GlassStyleEngine.INSTANCE.bubbleColor(settings,true,true,false);
        if(Color.red(c)-Color.green(c)>36)throw new AssertionError("Dark outgoing glass still has saturated burgundy tint: "+Integer.toHexString(c));
        if(Color.alpha(c)<36||Color.alpha(c)>81)throw new AssertionError("Neutral fill loses glass alpha");
    }
    static void topicRows(Activity a)throws Exception {
        int mode=com.exteragram.messenger.maw.MawGlass.currentStyleMode();
        boolean unified=com.exteragram.messenger.maw.MawConfig.boolValue("maw_glass_unified_bg");
        try {
            com.exteragram.messenger.maw.MawGlass.setStyleMode(0);
            com.exteragram.messenger.maw.MawConfig.setBool("maw_glass_unified_bg",true);
            org.telegram.ui.TopicsFragment topics=new org.telegram.ui.TopicsFragment(new android.os.Bundle());
            Class<?> type=Class.forName("org.telegram.ui.TopicsFragment$TopicDialogCell");
            Constructor<?> ctor=type.getDeclaredConstructor(org.telegram.ui.TopicsFragment.class,org.telegram.ui.DialogsActivity.class,android.content.Context.class,boolean.class,boolean.class);ctor.setAccessible(true);
            org.telegram.ui.Cells.DialogCell row=(org.telegram.ui.Cells.DialogCell)ctor.newInstance(topics,null,a,false,false);
            org.telegram.ui.Cells.DialogCell.CustomDialog data=new org.telegram.ui.Cells.DialogCell.CustomDialog();data.id=1;data.name="General";data.message="Synthetic topic";row.setDialog(data);
            Field topic=org.telegram.ui.Cells.DialogCell.class.getDeclaredField("isTopic");topic.setAccessible(true);topic.setBoolean(row,true);
            row.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(160,View.MeasureSpec.EXACTLY));row.layout(0,0,320,row.getMeasuredHeight());
            Bitmap pixels=Bitmap.createBitmap(320,row.getHeight(),Bitmap.Config.ARGB_8888);row.draw(new Canvas(pixels));
            try{if(Color.alpha(pixels.getPixel(1,row.getHeight()/2))!=0)throw new AssertionError("Opaque paint in topic card gutter");}finally{pixels.recycle();}
        } finally {
            com.exteragram.messenger.maw.MawGlass.setStyleMode(mode);
            com.exteragram.messenger.maw.MawConfig.setBool("maw_glass_unified_bg",unified);
        }
    }
    static void coverage(Instrumentation t,Activity a)throws Exception {
        ViewGroup root=(ViewGroup)a.getWindow().getDecorView();FrameLayout[] host={null};View[] target={null},cover={null};
        CountDownLatch layout=new CountDownLatch(1);
        try {
            ui(t,()->{
                host[0]=new FrameLayout(a);target[0]=new View(a);cover[0]=new View(a);
                target[0].addOnLayoutChangeListener((v,l,top,r,b,ol,ot,or,ob)->{if(r>l&&b>top)layout.countDown();});
                host[0].addView(target[0],new FrameLayout.LayoutParams(200,200));
                host[0].addView(cover[0],new FrameLayout.LayoutParams(200,200));
                root.addView(host[0],new FrameLayout.LayoutParams(200,200));
            });
            if(!layout.await(10,TimeUnit.SECONDS))throw new AssertionError("Coverage fixture not laid out");
            ui(t,()->{
                if(!com.exteragram.messenger.maw.MawFrameClock.INSTANCE.canRender(target[0]))throw new AssertionError("Transparent cover stops renderer");
                cover[0].setBackgroundColor(Color.BLACK);
                if(com.exteragram.messenger.maw.MawFrameClock.INSTANCE.canRender(target[0]))throw new AssertionError("Opaque cover keeps renderer active");
                cover[0].setAlpha(.5f);
                if(!com.exteragram.messenger.maw.MawFrameClock.INSTANCE.canRender(target[0]))throw new AssertionError("Transition stopped before cover opaque");
                cover[0].setAlpha(1f);cover[0].setTranslationX(30f);
                if(!com.exteragram.messenger.maw.MawFrameClock.INSTANCE.canRender(target[0]))throw new AssertionError("Partial cover stops renderer");
                cover[0].setTranslationX(0f);cover[0].setRotation(45f);
                if(!com.exteragram.messenger.maw.MawFrameClock.INSTANCE.canRender(target[0]))throw new AssertionError("Rotated bounding box stops renderer");
            });
        } finally{ui(t,()->{if(host[0]!=null)root.removeView(host[0]);});}
    }
    static final class RetainedTabs extends org.telegram.ui.MainTabsActivity {
        int dropped=-1;
        @Override protected void dropFragmentAtPosition(int p){dropped=p;}
        @Override public org.telegram.ui.ActionBar.BaseFragment getCurrentVisibleFragment(){return null;}
        void settle(Activity a){viewPager=new ViewPagerActivityPagerLayout(a);onViewPagerScrollEnd();}
    }
    static void profile(Activity a)throws Exception {
        RetainedTabs tabs=new RetainedTabs();tabs.settle(a);
        if(tabs.dropped!=-1)throw new AssertionError("Leaving profile destroys warm tab: "+tabs.dropped);
        Method inset=org.telegram.ui.Gifts.ProfileGiftsContainer.class.getMethod("setPaddingBottom",int.class);
        if(inset==null)throw new AssertionError("Gifts have no nested content inset");
    }
    static void gifts(Activity a)throws Exception {
        Class<?> type=org.telegram.ui.Gifts.ProfileGiftsContainer.class;
        Method inset=type.getMethod("setPaddingBottom",int.class);
        org.telegram.ui.Gifts.ProfileGiftsContainer gifts=new org.telegram.ui.Gifts.ProfileGiftsContainer(
            new org.telegram.ui.ActionBar.BaseFragment(){},a,org.telegram.messenger.UserConfig.selectedAccount,0,null,
            new org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory(new org.telegram.utils.glass.source.GlassSourceColor()));
        gifts.setOverscan(30,40);inset.invoke(gifts,100);
        org.telegram.ui.Gifts.ProfileGiftsContainer.Page page=new org.telegram.ui.Gifts.ProfileGiftsContainer.Page(gifts,org.telegram.messenger.UserConfig.selectedAccount,null);
        Field list=page.getClass().getDeclaredField("listView");list.setAccessible(true);View view=(View)list.get(page);
        int expected=40+100+org.telegram.messenger.AndroidUtilities.dp(86);
        if(view.getPaddingBottom()!=expected)throw new AssertionError("Nested gifts lose navigation inset "+view.getPaddingBottom()+" != "+expected);
        // Resize/inset changes must replace, not accumulate, the clearance.
        inset.invoke(gifts,60);Method update=page.getClass().getDeclaredMethod("updatePadding");update.setAccessible(true);update.invoke(page);
        if(view.getPaddingBottom()!=expected-40)throw new AssertionError("Gifts accumulate old navigation insets");
    }
    static void fade(Activity a)throws Exception {
        Class<?> type=com.exteragram.messenger.profilecolor.ProfilePhotoFade.class;
        Object fade=type.getConstructor().newInstance();
        Method draw=type.getMethod("drawBackdrop",Canvas.class,View.class,int.class,int.class,int.class,float.class);
        int height=org.telegram.messenger.AndroidUtilities.dp(240),top=height-org.telegram.messenger.AndroidUtilities.dp(96);
        Bitmap photo=Bitmap.createBitmap(320,height,Bitmap.Config.ARGB_8888);Canvas canvas=new Canvas(photo);canvas.drawColor(Color.RED);
        View owner=new View(a);owner.layout(0,0,320,height);
        draw.invoke(fade,canvas,owner,320,height,0,1f);
        if(photo.getPixel(160,top-4)!=Color.RED)throw new AssertionError("Avatar fade affects photo above boundary");
        if(photo.getPixel(160,height-2)==Color.RED)throw new AssertionError("Avatar has no backdrop fade");
        int a0=photo.getPixel(160,top),a1=photo.getPixel(160,top+1);
        if(Math.abs(Color.red(a0)-Color.red(a1))>8)throw new AssertionError("Hard avatar fade boundary");
        photo.recycle();
    }
    static void topics(Activity a) throws Exception {
        int mode=com.exteragram.messenger.config.BottomNavigationBar.getMode();
        try {
            com.exteragram.messenger.config.BottomNavigationBar.setMode(0);
            org.telegram.ui.DialogsActivity dialogs=new org.telegram.ui.DialogsActivity(new android.os.Bundle());
            org.telegram.ui.Components.FragmentFloatingButton fab=new org.telegram.ui.Components.FragmentFloatingButton(a,null);
            Field button=org.telegram.ui.DialogsActivity.class.getDeclaredField("floatingButton3");button.setAccessible(true);button.set(dialogs,fab);
            Method updateFab=org.telegram.ui.DialogsActivity.class.getDeclaredMethod("updateFloatingButtonVisibility",boolean.class);updateFab.setAccessible(true);
            org.telegram.ui.SlidingTestContainer pane=new org.telegram.ui.SlidingTestContainer(a);
            Field container=org.telegram.ui.DialogsActivity.class.getDeclaredField("rightSlidingDialogContainer");container.setAccessible(true);container.set(dialogs,pane);
            boolean[] visible={false};
            dialogs.setMainTabsActivityController(new org.telegram.ui.MainTabsActivityController(){
                public void setTabsVisible(boolean v){visible[0]=v;}
                public boolean openAccountSelector(View b,View r){return false;}
            });
            Method check=org.telegram.ui.DialogsActivity.class.getDeclaredMethod("checkUi_mainTabsVisible");check.setAccessible(true);
            check.invoke(dialogs);if(!visible[0])throw new AssertionError("Main tabs absent before topic open");
            Field current=org.telegram.ui.RightSlidingDialogContainer.class.getDeclaredField("currentFragment");current.setAccessible(true);
            current.set(pane,new org.telegram.ui.TopicsFragment(new android.os.Bundle()));
            check.invoke(dialogs);if(visible[0])throw new AssertionError("Inline topics retain main navigation");
            updateFab.invoke(dialogs,false);if(fab.getButtonVisible())throw new AssertionError("Inline topics retain main FAB");
            dialogs.setChildMainTabsVisible(true);if(visible[0])throw new AssertionError("Topic callback reopens main navigation");
            Method scrollFab=org.telegram.ui.DialogsActivity.class.getDeclaredMethod("hideFloatingButton",boolean.class);scrollFab.setAccessible(true);scrollFab.invoke(dialogs,false);
            current.set(pane,null);check.invoke(dialogs);if(!visible[0])throw new AssertionError("Main navigation not restored");
            Field hidden=org.telegram.ui.DialogsActivity.class.getDeclaredField("floatingButtonHidden");hidden.setAccessible(true);
            if(hidden.getBoolean(dialogs))throw new AssertionError("Inline topics leave sticky FAB scroll state");
        } finally {com.exteragram.messenger.config.BottomNavigationBar.setMode(mode);}
    }
    static void surface() throws Exception {
        java.util.HashMap<String,Object> saved=new java.util.HashMap<>();
        for(String k:new String[]{"maw_glass","maw_base_md3","md3","md3_expressive"})saved.put(k,com.exteragram.messenger.maw.MawConfig.boolValue(k));
        Method surface=org.telegram.ui.Components.SharedMediaLayout.class.getDeclaredMethod("sharedMediaSurface",int.class,org.telegram.ui.ActionBar.Theme.ResourcesProvider.class,boolean.class);surface.setAccessible(true);
        try {
            for(int mode:new int[]{0,1,2,3}) {
                com.exteragram.messenger.maw.MawGlass.setStyleMode(mode);
                int c=(Integer)surface.invoke(null,Color.GRAY,null,false);
                if(mode==0&&Color.alpha(c)>82)throw new AssertionError("Gift/media page still opaque: "+Color.alpha(c));
                if(mode!=0&&Color.alpha(c)!=255)throw new AssertionError("Neighbour style lost opacity "+mode);
            }
        } finally {com.exteragram.messenger.maw.MawConfig.setValues(saved);com.exteragram.messenger.maw.MawGlass.invalidateCache();}
    }
    static void tabs(Activity a) {
        ScrollSlidingTextTabStrip tabs=new ScrollSlidingTextTabStrip(a);
        tabs.setUseMinimalWidth(true);
        tabs.addTextTab(1,"Подарки");tabs.addTextTab(2,"Публикации");tabs.addTextTab(3,"Архив публикаций");
        // Rebinding reused labels / changing font size must invalidate intrinsic widths.
        TextView archive=(TextView)tabs.getTabsContainer().getChildAt(2);
        archive.setTextSize(24);archive.setText("Архив публикаций • 2026");
        tabs.measure(View.MeasureSpec.makeMeasureSpec(320,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(60,View.MeasureSpec.EXACTLY));
        tabs.layout(0,0,320,60);
        int required=(int)Math.ceil(android.text.Layout.getDesiredWidth(archive.getText(),archive.getPaint()))+archive.getPaddingLeft()+archive.getPaddingRight();
        Log.i("MawChecks","Archive width "+archive.getMeasuredWidth()+", required "+required+", strip "+tabs.getTabsContainer().getMeasuredWidth());
        if(archive.getMeasuredWidth()<required)throw new AssertionError("Archive label clipped after rebind/font change");
        tabs.fullScroll(View.FOCUS_RIGHT);
        if(tabs.getTabsContainer().getMeasuredWidth()<=tabs.getMeasuredWidth())throw new AssertionError("Long profile tabs do not scroll");
    }
    static void lens(Instrumentation t,Activity a)throws Exception {
        if(Build.VERSION.SDK_INT<33)return;
        Class<?> cls=Class.forName("com.exteragram.messenger.maw.style.GlassLens");
        Object instance=cls.getField("INSTANCE").get(null);
        Method prepare=cls.getMethod("prepare");prepare.invoke(instance);
        Method draw=cls.getMethod("draw",Canvas.class,Bitmap.class,Matrix.class,RectF.class,Path.class,float.class,float.class,float.class,float.class,float.class);
        Method ready=cls.getMethod("ready");
        long deadline=android.os.SystemClock.elapsedRealtime()+10000;
        while(!(Boolean)ready.invoke(instance)&&android.os.SystemClock.elapsedRealtime()<deadline)Thread.sleep(10);
        if(!(Boolean)ready.invoke(instance))throw new AssertionError("Lens precompile failed");
        Bitmap source=Bitmap.createBitmap(320,240,Bitmap.Config.ARGB_8888);
        for(int y=0;y<240;y++)for(int x=0;x<320;x++)source.setPixel(x,y,Color.rgb(x*255/319,y*255/239,((x/8+y/8)%2)*180+40));
        ui(t,()->cls.getMethod("updateSource",Bitmap.class).invoke(instance,source));
        ViewGroup root=(ViewGroup)a.getWindow().getDecorView();
        View[] panel={null};
        RectF rect=new RectF(24,24,296,216);Path path=new Path();path.addRoundRect(rect,new float[]{42,42,8,8,8,8,42,42},Path.Direction.CW);
        RectF secondRect=new RectF(44,34,276,206);Path secondPath=new Path();
        secondPath.addRoundRect(secondRect,new float[]{8,8,42,42,42,42,8,8},Path.Direction.CW);
        try{
            ui(t,()->{
                panel[0]=new View(a){
                    final Paint p=new Paint(2);final Matrix m=new Matrix();
                    @Override protected void onDraw(Canvas c){
                        c.drawColor(Color.MAGENTA);
                        try{
                            m.reset();
                            if(!(Boolean)draw.invoke(instance,c,source,m,rect,path,42f,8f,8f,42f,1f))throw new AssertionError("No GPU lens");
                            // Shared shader changes must be captured per draw, including the child sampler matrix.
                            int save=c.save();c.translate(0,240);m.setTranslate(12,16);
                            if(!(Boolean)draw.invoke(instance,c,source,m,secondRect,secondPath,8f,42f,42f,8f,1f))throw new AssertionError("No second GPU lens");
                            c.restoreToCount(save);
                        }
                        catch(Exception e){throw new RuntimeException(e);}
                    }
                };
                root.addView(panel[0],new FrameLayout.LayoutParams(320,480));
            });
            CountDownLatch frame=new CountDownLatch(1);
            ui(t,()->{root.getViewTreeObserver().registerFrameCommitCallback(frame::countDown);panel[0].invalidate();});
            if(!frame.await(10,TimeUnit.SECONDS))throw new AssertionError("No lens frame");
            Bitmap pixels=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
            CountDownLatch copied=new CountDownLatch(1);int[] status={-1};
            ui(t,()->PixelCopy.request(a.getWindow(),pixels,r->{status[0]=r;copied.countDown();},new android.os.Handler(android.os.Looper.getMainLooper())));
            if(!copied.await(10,TimeUnit.SECONDS)||status[0]!=0)throw new AssertionError("PixelCopy "+status[0]);
            int[] location=new int[2];ui(t,()->panel[0].getLocationInWindow(location));
            int center=pixels.getPixel(location[0]+160,location[1]+120),raw=source.getPixel(160,120);
            int error=Math.abs(Color.red(center)-Color.red(raw))+Math.abs(Color.green(center)-Color.green(raw));
            if(error>3)throw new AssertionError("Lens changes flat centre "+error);
            int transformed=pixels.getPixel(location[0]+160,location[1]+360),expected=source.getPixel(148,104);
            if(Math.abs(Color.red(transformed)-Color.red(expected))+Math.abs(Color.green(transformed)-Color.green(expected))>3)
                throw new AssertionError("Shared lens loses translated source coordinates");
            int edge=pixels.getPixel(location[0]+30,location[1]+120),old=source.getPixel(30,120);
            if(Math.abs(Color.red(edge)-Color.red(old))<2)throw new AssertionError("Lens does not refract edge");
            if(pixels.getPixel(location[0]+25,location[1]+25)!=Color.MAGENTA)throw new AssertionError("Lens leaks outside exact bubble path");
            Log.i("MawChecks","Lens centre error="+error+", edge red displacement="+(Color.red(edge)-Color.red(old)));
            java.io.File dir=new java.io.File(a.getExternalFilesDir(null),"task12");
            if(!dir.mkdirs()&&!dir.isDirectory())throw new java.io.IOException(dir.toString());
            Bitmap crop=Bitmap.createBitmap(pixels,location[0],location[1],320,480);
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(dir,"lens.png"))){crop.compress(Bitmap.CompressFormat.PNG,100,out);}finally{crop.recycle();}
            try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(dir,"source.png"))){source.compress(Bitmap.CompressFormat.PNG,100,out);}
            pixels.recycle();
        }finally{
            ui(t,()->{
                if(panel[0]!=null)root.removeView(panel[0]);
                Method trim=cls.getDeclaredMethod("trim");trim.invoke(instance);
                Field compiled=cls.getDeclaredField("compiled");compiled.setAccessible(true);Object optics=compiled.get(null);
                Field input=optics.getClass().getDeclaredField("source");input.setAccessible(true);
                if(input.get(optics)!=null)throw new AssertionError("Trim retains the source bitmap");
            });
            source.recycle();
        }
    }
}
