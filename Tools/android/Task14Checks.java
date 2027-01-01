package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.*;
import android.media.Image;
import android.media.ImageReader;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.view.*;
import android.widget.*;
import com.exteragram.messenger.maw.*;
import org.telegram.ui.ActionBar.ActionBarPopupWindow.ActionBarPopupWindowLayout;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Real GPU regressions: first popup frame, live retained optics, focus ownership. */
public final class Task14Checks {
    static void await(Instrumentation t, String name, BooleanSupplier condition) throws Exception {
        CountDownLatch done=new CountDownLatch(1);
        Throwable[] error={null};
        Choreographer.FrameCallback callback=new Choreographer.FrameCallback(){
            public void doFrame(long time){
                try {if(!condition.getAsBoolean()){Choreographer.getInstance().postFrameCallback(this);return;}}
                catch(Throwable e){error[0]=e;}
                done.countDown();
            }
        };
        Task12Checks.ui(t,()->Choreographer.getInstance().postFrameCallback(callback));
        try {
            if(!done.await(15,TimeUnit.SECONDS))throw new AssertionError(name);
            if(error[0]!=null)throw new AssertionError(name,error[0]);
        } finally {Task12Checks.ui(t,()->Choreographer.getInstance().removeFrameCallback(callback));}
    }
    static final IdentityHashMap<RenderNode,Gpu> outputs=new IdentityHashMap<>();
    static final class Gpu implements AutoCloseable {
        final ImageReader reader;
        final android.graphics.HardwareRenderer renderer=new android.graphics.HardwareRenderer();
        Gpu(RenderNode node,int w,int h){
            reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,2,HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE|HardwareBuffer.USAGE_GPU_COLOR_OUTPUT);
            renderer.setSurface(reader.getSurface());renderer.setContentRoot(node);
        }
        Bitmap read(){
            int result=renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
            if(result!=0)throw new AssertionError("Hardware render status "+result);
            Image image=reader.acquireLatestImage();
            if(image==null)throw new AssertionError("Missing GPU image");
            try {
                HardwareBuffer buffer=image.getHardwareBuffer();
                try {
                    Bitmap hw=Bitmap.wrapHardwareBuffer(buffer,ColorSpace.get(ColorSpace.Named.SRGB));
                    try{return hw.copy(Bitmap.Config.ARGB_8888,false);}finally{hw.recycle();}
                }finally{buffer.close();}
            }finally{image.close();}
        }
        public void close(){renderer.destroy();reader.close();}
    }
    static Bitmap render(RenderNode node,int w,int h)throws Exception {
        Gpu output=outputs.get(node);
        if(output==null){output=new Gpu(node,w,h);outputs.put(node,output);}
        return output.read();
    }
    static LinkedHashMap<String,Object> setup() {
        LinkedHashMap<String,Object> saved=new LinkedHashMap<>(), options=new LinkedHashMap<>();
        options.put("maw_glass",true);options.put("maw_base_md3",false);options.put("md3",true);
        options.put("maw_glass_unified_bg",true);options.put("maw_video_bg_enabled",false);
        options.put("maw_anim_enabled",true);options.put("maw_opt_static_md3e",false);
        options.put("maw_studio_bg_speed",0);options.put("maw_studio_bg_style",5);
        options.put("maw_studio_bg_theme",2);options.put("maw_glass_blur",24);
        options.forEach((key,value)->saved.put(key,value instanceof Boolean?MawConfig.boolValue(key):MawConfig.intValue(key)));
        MawConfig.setValues(options);return saved;
    }
    public static void run(Instrumentation t,Activity a,String qa)throws Exception {
        if(Build.VERSION.SDK_INT<31)return;
        if(Build.VERSION.SDK_INT<33&&(qa.equals("liveedge14")||qa.equals("liveglass14")||qa.equals("trim14")||qa.equals("nativeglass14")))return;
        LinkedHashMap<String,Object>[] saved=new LinkedHashMap[]{null};
        Task12Checks.ui(t,()->saved[0]=setup());
        try {
            if(qa.equals("popup14")||qa.equals("heldmenu14"))popup(t,a,qa.equals("popup14"));
            else if(qa.equals("liveglass14")||qa.equals("nativeglass14"))live(t,a,qa.equals("nativeglass14"));
            else if(qa.equals("liveedge14"))edge(t,a);
            else if(qa.equals("trim14"))trim(t,a);
            else if(qa.equals("focus14"))focus(t,a);
            else throw new IllegalArgumentException(qa);
        }finally{for(Gpu output:outputs.values())output.close();outputs.clear();Task12Checks.ui(t,()->{MawConfig.setValues(saved[0]);MawGlass.invalidateCache();});}
    }
    static void popup(Instrumentation t,Activity a,boolean firstFrame)throws Exception {
        ViewGroup decor=(ViewGroup)a.getWindow().getDecorView();View[] source={null};PopupWindow[] popup={null};
        ActionBarPopupWindowLayout[] menu={null};
        RenderNode first=new RenderNode("PopupFirstFrame");first.setPosition(0,0,320,320);
        CountDownLatch attached=new CountDownLatch(1);
        try {
            Task12Checks.ui(t,()->{source[0]=new View(a);source[0].setBackgroundColor(Color.RED);decor.addView(source[0],new FrameLayout.LayoutParams(-1,-1));});
            Task13Checks.commit(t,decor,()->source[0].invalidate());
            Task12Checks.ui(t,()->{
                ActionBarPopupWindowLayout panel=menu[0]=new ActionBarPopupWindowLayout(a);
                panel.setBackgroundColor(Color.WHITE);
                panel.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
                    public void onViewDetachedFromWindow(View v){}
                    public void onViewAttachedToWindow(View v){
                        // Runs after the material attaches, before queued PixelCopy callbacks.
                        android.graphics.drawable.Drawable material=panel.getBackgroundDrawable();
                        material.setBounds(0,0,320,320);
                        Canvas c=first.beginRecording();try{material.draw(c);}finally{first.endRecording();}
                        attached.countDown();
                    }
                });
                popup[0]=new PopupWindow(panel,320,320,true);popup[0].setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                popup[0].showAtLocation(source[0],Gravity.CENTER,0,0);
            });
            if(!attached.await(10,TimeUnit.SECONDS))throw new AssertionError("Menu attachment");
            Bitmap image=render(first,320,320);
            try {
                Task13Checks.save(a,image,"popup-first-task14");
                int color=image.getPixel(160,160);
                android.util.Log.i("MawChecks","First popup source pixel="+Integer.toHexString(color));
                if(firstFrame&&(Color.red(color)-Color.blue(color)<120||Color.alpha(color)<245))throw new AssertionError("First menu frame replaces visible red profile with unrelated/dark wallpaper: "+Integer.toHexString(color));
            }finally{image.recycle();}
            long warmDeadline=android.os.SystemClock.elapsedRealtime()+10000;
            boolean warm=false;
            while(!warm&&android.os.SystemClock.elapsedRealtime()<warmDeadline){
                Task12Checks.ui(t,()->{
                    android.graphics.drawable.Drawable material=menu[0].getBackgroundDrawable();material.setBounds(0,0,320,320);
                    Canvas c=first.beginRecording();try{material.draw(c);}finally{first.endRecording();}
                });
                Bitmap current=render(first,320,320);
                try{int c=current.getPixel(160,160);warm=Color.red(c)-Color.blue(c)>120;}finally{current.recycle();}
            }
            if(!warm)throw new AssertionError("Menu never acquired visible source");
            // Keep the context menu open. Every committed source frame must be
            // sampled directly, including while worker readback would be delayed.
            for(int stage=0;stage<12;stage++){
                final int color=stage%2==0?Color.BLUE:Color.RED;
                Task13Checks.commit(t,decor,()->source[0].setBackgroundColor(color));
                Task12Checks.ui(t,()->{
                    android.graphics.drawable.Drawable material=menu[0].getBackgroundDrawable();
                    material.setBounds(0,0,320,320);
                    Canvas c=first.beginRecording();try{material.draw(c);}finally{first.endRecording();}
                });
                Bitmap held=render(first,320,320);
                try{
                    int pixel=held.getPixel(160,160);
                    int contrast=Color.red(pixel)-Color.blue(pixel);
                    if((color==Color.RED?contrast:-contrast)<120)throw new AssertionError("Open context menu shows an old/dark source at stage "+stage+": "+Integer.toHexString(pixel));
                }finally{held.recycle();}
            }
        }finally{Task12Checks.ui(t,()->{if(popup[0]!=null)popup[0].dismiss();if(source[0]!=null)decor.removeView(source[0]);first.discardDisplayList();});}
    }
    static void focus(Instrumentation t,Activity a)throws Exception {
        ViewGroup decor=(ViewGroup)a.getWindow().getDecorView();View[] source={null};PopupWindow[] popup={null};
        float[] start={0};
        try {
            Task12Checks.ui(t,()->{
                MawConfig.setInt("maw_studio_bg_speed",100);
                source[0]=new View(a){protected void onDraw(Canvas c){MawGlass.paintUnifiedWindowBackground(c,this);MawGlass.scheduleBackdrop(this);}};
                decor.addView(source[0],new FrameLayout.LayoutParams(-1,-1));
            });
            await(t,"Initial Studio did not advance",()->MawStudio.INSTANCE.phase()>.01f);
            Task12Checks.ui(t,()->{
                ActionBarPopupWindowLayout panel=new ActionBarPopupWindowLayout(a);
                popup[0]=new PopupWindow(panel,320,320,true);popup[0].setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                popup[0].showAtLocation(source[0],Gravity.CENTER,0,0);
            });
            await(t,"Popup never acquired focus",()->popup[0].getContentView().hasWindowFocus()&&!source[0].hasWindowFocus());
            Task12Checks.ui(t,()->{
                if(!MawFrameClock.INSTANCE.canRender(source[0]))throw new AssertionError("Visible Studio is stopped by its own translucent context menu");
                start[0]=MawStudio.INSTANCE.phase();
            });
            await(t,"Studio remains static under menu",()->MawStudio.INSTANCE.phase()>start[0]+.06f);
            Task12Checks.ui(t,()->{
                View cover=new View(a);cover.setBackgroundColor(Color.BLACK);decor.addView(cover,new FrameLayout.LayoutParams(-1,-1));cover.layout(0,0,decor.getWidth(),decor.getHeight());
                try{if(MawFrameClock.INSTANCE.canRender(source[0]))throw new AssertionError("Opaque screen keeps Studio rendering");}finally{decor.removeView(cover);}
            });
        }finally{Task12Checks.ui(t,()->{if(popup[0]!=null)popup[0].dismiss();if(source[0]!=null)decor.removeView(source[0]);});}
    }
    static void trim(Instrumentation t,Activity a)throws Exception {
        class Probe extends View {int invalidations;Probe(){super(a);}@Override public void invalidate(){invalidations++;super.invalidate();}}
        ViewGroup decor=(ViewGroup)a.getWindow().getDecorView();Probe[] owner={null};
        RenderNode retained=new RenderNode("TrimLens14");retained.setPosition(0,0,320,480);
        try{
            Task12Checks.ui(t,()->{owner[0]=new Probe();decor.addView(owner[0],new FrameLayout.LayoutParams(320,480));});
            await(t,"Trim fixture layout",()->owner[0].isLaidOut());
            MawStudio.INSTANCE.prepare(5);
            Class<?> optics=Class.forName("com.exteragram.messenger.maw.style.GlassLens");optics.getMethod("prepare").invoke(null);
            await(t,"Trim fixture optics",()->{try{return (Boolean)optics.getMethod("ready").invoke(null);}catch(Exception e){throw new RuntimeException(e);}});
            Task12Checks.ui(t,()->{
                RectF rect=new RectF(8,8,312,472);Path path=new Path();path.addRoundRect(rect,24,24,Path.Direction.CW);
                Canvas c=retained.beginRecording();try{MawGlass.paintBubbleBackdrop(c,owner[0],path,rect,24,24,24,24,1,true);}finally{retained.endRecording();}
                owner[0].invalidations=0;MawGlass.trimMemory(false);
                if(owner[0].invalidations==0)throw new AssertionError("Visible retained lens loses its source on trim without requesting a new display list");
            });
        }finally{Task12Checks.ui(t,()->{if(owner[0]!=null)decor.removeView(owner[0]);retained.discardDisplayList();});}
    }
    static void edge(Instrumentation t,Activity a)throws Exception {
        ViewGroup decor=(ViewGroup)a.getWindow().getDecorView();View[] owner={null};
        RenderNode source=new RenderNode("CheckerSource14"),lens=new RenderNode("LiveEdge14"),direct=new RenderNode("FlatReference14");
        source.setPosition(0,0,256,256);lens.setPosition(0,0,320,480);direct.setPosition(0,0,320,480);
        Bitmap pattern=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888);
        for(int y=0;y<256;y++)for(int x=0;x<256;x++)pattern.setPixel(x,y,Color.rgb(x, y, ((x/3+y/3)%2)*180+40));
        RectF body=new RectF(24,24,296,456);Path path=new Path();path.addRoundRect(body,new float[]{48,48,12,12,12,12,48,48},Path.Direction.CW);
        Class<?> optics=Class.forName("com.exteragram.messenger.maw.style.GlassLens");optics.getMethod("prepare").invoke(null);
        await(t,"Live optics compile",()->{try{return (Boolean)optics.getMethod("ready").invoke(null);}catch(Exception e){throw new RuntimeException(e);}});
        Bitmap pixels=null,flat=null;
        try{
            Task12Checks.ui(t,()->{owner[0]=new View(a);decor.addView(owner[0],new FrameLayout.LayoutParams(320,480));});
            await(t,"Live edge layout",()->owner[0].isLaidOut());
            Task12Checks.ui(t,()->{
                MawBackdropAnchor.Geometry anchor=MawBackdropAnchor.INSTANCE.of(owner[0]);
                Canvas c=source.beginRecording();try{c.drawBitmap(pattern,0,0,new Paint(3));}finally{source.endRecording();}
                c=direct.beginRecording();try{c.clipPath(path);c.concat(anchor.getFromWindow());c.scale(anchor.getWidth()/256f,anchor.getHeight()/256f);c.drawRenderNode(source);}finally{direct.endRecording();}
                c=lens.beginRecording();try{
                    java.lang.reflect.Method draw=optics.getMethod("drawLive",Canvas.class,View.class,RenderNode.class,MawBackdropAnchor.Geometry.class,Path.class,RectF.class,float.class,float.class,float.class,float.class,float.class);
                    if(!(Boolean)draw.invoke(optics.getField("INSTANCE").get(null),c,owner[0],source,anchor,path,body,48f,12f,12f,48f,1f))throw new AssertionError("No live optics");
                }finally{lens.endRecording();}
            });
            pixels=render(lens,320,480);flat=render(direct,320,480);
            long edge=0,centre=0;int en=0,cn=0;
            for(int y=80;y<400;y++)for(int x=27;x<290;x++){
                int p=pixels.getPixel(x,y),q=flat.getPixel(x,y);if(Color.alpha(p)<250||Color.alpha(q)<250)continue;
                int delta=Math.abs(Color.blue(p)-Color.blue(q));
                if(x<48||x>272){edge+=delta;en++;}else if(x>90&&x<230){centre+=delta;cn++;}
            }
            android.util.Log.i("MawChecks","Live SDF edge deviation="+edge/(double)en+", centre deviation="+centre/(double)cn);
            Task13Checks.save(a,pixels,"live-edge-task14");Task13Checks.save(a,flat,"flat-reference-task14");
            if(edge/(double)en<3)throw new AssertionError("Live lens lost refraction");
            if(centre/(double)cn>3)throw new AssertionError("Live lens distorts the flat centre");
            if(Color.alpha(pixels.getPixel(0,0))!=0||Color.alpha(pixels.getPixel(160,240))<250)throw new AssertionError("Live lens lost path/opacity");
        }finally{
            if(pixels!=null)pixels.recycle();if(flat!=null)flat.recycle();pattern.recycle();
            Task12Checks.ui(t,()->{if(owner[0]!=null)decor.removeView(owner[0]);source.discardDisplayList();lens.discardDisplayList();direct.discardDisplayList();});
        }
    }
    static void phase(float p)throws Exception {
        Object clock=Task13Checks.field(MawStudio.class,"clock").get(null);
        Task13Checks.field(clock.getClass(),"phase").setFloat(clock,p);
    }
    static void live(Instrumentation t,Activity a,boolean nativeSource)throws Exception {
        ViewGroup decor=(ViewGroup)a.getWindow().getDecorView();View[] owner={null};
        RenderNode lens=new RenderNode("RetainedLens14"),reference=new RenderNode("ReferenceBlur14");
        lens.setPosition(0,0,320,480);reference.setPosition(0,0,320,480);
        RectF rect=new RectF(8,8,312,472);Path path=new Path();path.addRoundRect(rect,24,24,Path.Direction.CW);
        Bitmap before=null,after=null,ref=null;
        try {
            Task12Checks.ui(t,()->{phase(0f);owner[0]=nativeSource?new org.telegram.ui.Components.SizeNotifierFrameLayout(a):new View(a);decor.addView(owner[0],new FrameLayout.LayoutParams(320,480));});
            await(t,"Fixture layout",()->owner[0].isLaidOut());
            MawStudio.INSTANCE.prepare(5);
            Class<?> optics=Class.forName("com.exteragram.messenger.maw.style.GlassLens");optics.getMethod("prepare").invoke(null);
            await(t,"Lens precompile/source",()->{
                try{return (Boolean)optics.getMethod("ready").invoke(null)&&MawGlass.getCachedWallpaperOrSchedule(decor.getWidth(),decor.getHeight(),true,null,owner[0],false)!=null;}
                catch(Exception e){throw new RuntimeException(e);}
            });
            Task12Checks.ui(t,()->{
                Canvas c=lens.beginRecording();try{
                    if(nativeSource){
                        org.telegram.utils.glass.source.GlassSource source=new org.telegram.ui.Components.chat.WallpaperBitmapProvider().updateChatSource(null,(org.telegram.ui.Components.SizeNotifierFrameLayout)owner[0]);
                        if(source instanceof org.telegram.utils.glass.source.GlassSourceBitmap)((org.telegram.utils.glass.source.GlassSourceBitmap)source).setParentSize(decor.getWidth(),decor.getHeight(),0);
                        source.draw(c,8,8,312,472);
                    }else if(!MawGlass.paintBubbleBackdrop(c,owner[0],path,rect,24,24,24,24,1,true))throw new AssertionError("No lens");
                }finally{lens.endRecording();}
            });
            before=render(lens,320,480);
            Task12Checks.ui(t,()->{
                phase(2f);MawGlass.updateGlassBackdrop(owner[0]);
                Canvas c=reference.beginRecording();try{MawGlass.paintGlassBackdrop(c,owner[0],rect,24,1,true);}finally{reference.endRecording();}
            });
            after=render(lens,320,480);ref=render(reference,320,480);
            long delta=0,error=0;int n=0;
            for(int y=60;y<420;y+=4)for(int x=60;x<260;x+=4){int b=before.getPixel(x,y),v=after.getPixel(x,y),r=ref.getPixel(x,y);for(int s:new int[]{0,8,16}){delta+=Math.abs((b>>s&255)-(v>>s&255));error+=Math.abs((v>>s&255)-(r>>s&255));n++;}}
            android.util.Log.i("MawChecks","Retained lens animation delta="+delta/(double)n+", phase mismatch="+error/(double)n);
            Task13Checks.save(a,before,"retained-before-task14");Task13Checks.save(a,after,"retained-after-task14");Task13Checks.save(a,ref,"retained-reference-task14");
            if(delta/(double)n<3)throw new AssertionError((nativeSource?"Native chat glass retains a static wallpaper bitmap":"Liquid glass retains a static wallpaper impression without cell redraw"));
            if(error/(double)n>3)throw new AssertionError("Glass and Studio use different animation frames: "+error/(double)n);
        }finally{
            if(before!=null)before.recycle();if(after!=null)after.recycle();if(ref!=null)ref.recycle();
            Task12Checks.ui(t,()->{if(owner[0]!=null)decor.removeView(owner[0]);lens.discardDisplayList();reference.discardDisplayList();});
        }
    }
}
