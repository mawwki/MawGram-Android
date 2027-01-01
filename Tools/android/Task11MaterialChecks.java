package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.*;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.OffscreenBlurWorker;
import android.graphics.drawable.BitmapDrawable;
import org.telegram.ui.Components.glass.GlassTabView;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundProvider;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.utils.glass.source.GlassSourceColor;
import org.telegram.ui.ActionBar.Theme;
import java.lang.reflect.*;
import java.util.LinkedHashMap;
import java.util.concurrent.*;
import java.io.File;
import java.io.FileOutputStream;

/** Publication changes blur, never the source's tone curve. No account or network is needed. */
public final class Task11MaterialChecks {
    private interface Job { void run() throws Exception; }
    private static void ui(Instrumentation t, Job job) throws Exception {
        Throwable[] failure = {null};
        t.runOnMainSync(() -> { try { job.run(); } catch (Throwable e) { failure[0] = e; } });
        if (failure[0] != null) throw new Exception(failure[0]);
    }
    public static void run(Instrumentation test, Activity activity, String scenario) throws Exception {
        LinkedHashMap<String,Object> saved = new LinkedHashMap<>();
        ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();
        View[] owner = {null};
        CountDownLatch release = new CountDownLatch(1);
        try {
            ui(test, () -> {
                for (String key : new String[]{"maw_glass","maw_base_md3","md3","md3_expressive",
                        "maw_glass_unified_bg","maw_video_bg_enabled"}) saved.put(key,MawConfig.boolValue(key));
                for (String key : new String[]{"maw_studio_bg_style","maw_studio_bg_speed",
                        "maw_studio_bg_theme","maw_glass_blur"}) saved.put(key,MawConfig.intValue(key));
                MawGlass.setStyleMode(0);
                MawConfig.setBool("maw_glass_unified_bg",true);
                MawConfig.setBool("maw_video_bg_enabled",false);
                MawConfig.setInt("maw_studio_bg_style",2);
                MawConfig.setInt("maw_studio_bg_speed",0);
                MawConfig.setInt("maw_studio_bg_theme",2);
                MawConfig.setInt("maw_glass_blur",30);
                owner[0] = new View(activity);
                root.addView(owner[0],new FrameLayout.LayoutParams(-1,-1));
            });
            if (scenario.equals("empty11")) { ui(test, () -> empty(activity)); return; }
            if (scenario.equals("attach11")) { ui(test, Task11MaterialChecks::capsule); return; }
            if (scenario.equals("alpha11")) { alpha(test,activity); return; }
            Bitmap[] sample = {null};
            long deadline = android.os.SystemClock.elapsedRealtime()+10000;
            do {
                ui(test, () -> sample[0]=MawGlass.studioGlass(owner[0]));
                if (sample[0] != null) break;
                Thread.sleep(20);
            } while (android.os.SystemClock.elapsedRealtime()<deadline);
            if (sample[0] == null) throw new AssertionError("No worker sample");
            CountDownLatch occupied = new CountDownLatch(2);
            Method execute = Class.forName("com.exteragram.messenger.maw.AsyncRenderEngine")
                    .getMethod("execute",Runnable.class);
            for (int i=0;i<2;i++) execute.invoke(null,(Runnable) () -> {
                occupied.countDown();
                try { release.await(10,TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            if (!occupied.await(10,TimeUnit.SECONDS)) throw new AssertionError("Workers not occupied");
            Bitmap[] cold = {null}, warm = {null};
            ui(test, () -> {
                MawGlass.trimMemory();
                cold[0] = draw(owner[0],sample[0],false);
            });
            release.countDown();
            deadline=android.os.SystemClock.elapsedRealtime()+10000;
            boolean[] ready={false};
            do {
                ui(test, () -> ready[0]=MawGlass.studioGlass(owner[0])!=null);
                if (ready[0]) break;
                Thread.sleep(20);
            } while (android.os.SystemClock.elapsedRealtime()<deadline);
            if (!ready[0]) throw new AssertionError("No publication");
            ui(test, () -> warm[0]=draw(owner[0],sample[0],true));
            try {
                save(activity,"cold",cold[0]); save(activity,"warm",warm[0]);
                double delta=0; int n=0;
                for (int y=16;y<cold[0].getHeight()-16;y+=7) for (int x=16;x<cold[0].getWidth()-16;x+=7) {
                    int a=cold[0].getPixel(x,y), b=warm[0].getPixel(x,y);
                    delta+=Math.abs(Color.red(a)-Color.red(b))+Math.abs(Color.green(a)-Color.green(b))+
                            Math.abs(Color.blue(a)-Color.blue(b)); n+=3;
                }
                Log.i("MawChecks","Cold -> warm mean channel change: "+delta/n+" /255");
                if(delta/n>2) throw new AssertionError("Publication changed material brightness: "+delta/n);
            } finally { cold[0].recycle(); warm[0].recycle(); }
        } finally {
            release.countDown();
            ui(test, () -> { if(owner[0]!=null) root.removeView(owner[0]); MawConfig.setValues(saved); MawGlass.invalidateCache(); });
        }
    }
    private static Bitmap draw(View owner,Bitmap wallpaper,boolean ready) {
        Bitmap image=Bitmap.createBitmap(owner.getWidth(),owner.getHeight(),Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(image);
        canvas.drawBitmap(wallpaper,null,new Rect(0,0,image.getWidth(),image.getHeight()),new Paint(2));
        RectF rect=new RectF(0,0,image.getWidth(),image.getHeight());
        boolean drawn=MawGlass.paintGlassBackdrop(canvas,owner,rect,0f,1f,true);
        if(drawn!=ready) throw new AssertionError("Unexpected cache state "+drawn);
        Paint fill=new Paint(); fill.setColor(MawGlass.glassPanelColor(true));
        canvas.drawRect(0,0,image.getWidth()/2f,image.getHeight(),fill);
        fill.setColor(MawGlass.glassBubbleColor(true,false,false));
        canvas.drawRect(image.getWidth()/2f,0,image.getWidth(),image.getHeight(),fill);
        return image;
    }
    private static void alpha(Instrumentation test,Activity activity) throws Exception {
        OffscreenBlurWorker worker=new OffscreenBlurWorker();
        Bitmap source=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.argb(128,120,200,240));
        BitmapDrawable drawable=new BitmapDrawable(activity.getResources(),source);
        Bitmap[] result={null};
        StringBuilder errors=new StringBuilder();
        try {
          for(boolean tint:new boolean[]{false,true}) {
            CountDownLatch ready=new CountDownLatch(1);
            ui(test, () -> {
                worker.clear();
                if(worker.glass(drawable,tint,0xff9b72f2,false,ready::countDown)!=null) throw new AssertionError("Warm worker");
            });
            if(!ready.await(10,TimeUnit.SECONDS)) throw new AssertionError("No transparent front");
            ui(test, () -> result[0]=worker.glass(drawable,tint,0xff9b72f2,false,() -> {}));
            if(result[0]==null) throw new AssertionError("Missing alpha sample");
            int alpha=Color.alpha(result[0].getPixel(result[0].getWidth()/2,result[0].getHeight()/2));
            Log.i("MawChecks","Transparent source -> worker alpha: 128 -> "+alpha+", hasAlpha="+result[0].hasAlpha()+", tint="+tint);
            if(!result[0].hasAlpha()||Math.abs(alpha-128)>1) errors.append("Worker made the source opaque, tint=").append(tint).append("; ");
            if(!tint) {
                Bitmap composite=Bitmap.createBitmap(128,64,Bitmap.Config.ARGB_8888);
                try {
                    Canvas canvas=new Canvas(composite); canvas.drawColor(Color.WHITE);
                    canvas.drawBitmap(source,0,0,null);
                    canvas.drawBitmap(result[0],null,new Rect(64,0,128,64),null);
                    int a=composite.getPixel(32,32),b=composite.getPixel(96,32);
                    int delta=Math.abs(Color.red(a)-Color.red(b))+Math.abs(Color.green(a)-Color.green(b))+Math.abs(Color.blue(a)-Color.blue(b));
                    Log.i("MawChecks","Transparent source composite delta: "+delta+" /765");
                    if(delta>6) errors.append("Alpha composite changed by ").append(delta).append("; ");
                } finally { composite.recycle(); }
            }
          }
          if(errors.length()>0) throw new AssertionError(errors.toString());
        } finally { ui(test,worker::clear); source.recycle(); }
    }
    private static void capsule() throws Exception {
        BlurredBackgroundProvider provider;
        try { provider=(BlurredBackgroundProvider)BlurredBackgroundProviderImpl.class
                .getMethod("attachTabs",Theme.ResourcesProvider.class).invoke(null,new Object[]{null}); }
        catch(NoSuchMethodException e) { provider=BlurredBackgroundProviderImpl.mainTabs(null); }
        GlassSourceColor source=new GlassSourceColor(); source.setColor(Color.TRANSPARENT);
        BlurredBackgroundDrawable drawable=new BlurredBackgroundDrawable(source);
        drawable.setColorProvider(provider); drawable.updateColors();
        Field color=BlurredBackgroundDrawable.class.getDeclaredField("backgroundColor"); color.setAccessible(true);
        int alpha=Color.alpha(color.getInt(drawable));
        Log.i("MawChecks","Attachment capsule alpha: "+alpha+" /255");
        if(alpha<141||alpha>178) throw new AssertionError("Capsule density "+alpha+" /255");
        for (int mode : new int[]{1,2,3}) {
            MawGlass.setStyleMode(mode);
            drawable.updateColors();
            BlurredBackgroundDrawable other=new BlurredBackgroundDrawable(source);
            other.setColorProvider(BlurredBackgroundProviderImpl.mainTabs(null)); other.updateColors();
            if(color.getInt(drawable)!=color.getInt(other)) throw new AssertionError("Capsule changed style "+mode);
        }
    }
    private static void empty(Activity activity) {
        GlassTabView tab=GlassTabView.createAttachTab(activity,null);
        tab.setSelected(true,false);
        int w=160,h=112;
        tab.measure(View.MeasureSpec.makeMeasureSpec(w,1073741824),View.MeasureSpec.makeMeasureSpec(h,1073741824));
        tab.layout(0,0,tab.getMeasuredWidth(),h);
        Bitmap image=Bitmap.createBitmap(Math.max(w,tab.getMeasuredWidth()),h,Bitmap.Config.ARGB_8888);
        try {
            tab.draw(new Canvas(image));
            int count=0;
            for(int y=0;y<h;y++) for(int x=0;x<image.getWidth();x++) if(Color.alpha(image.getPixel(x,y))>0) count++;
            Log.i("MawChecks","Empty attachment tab painted pixels: "+count);
            if(count!=0) throw new AssertionError("Empty category paints a selector/rim: "+count+" pixels");
            tab.setText("Files"); tab.setTabAnimation(GlassTabView.TabAnimation.FILES);
            image.eraseColor(0); tab.draw(new Canvas(image));
            if(!hasPixels(image)) throw new AssertionError("Populated category lost content");
            tab.setVisibility(View.INVISIBLE);
            image.eraseColor(0); tab.draw(new Canvas(image));
            if(hasPixels(image)) throw new AssertionError("Hidden category paints a rim");
            tab.setVisibility(View.VISIBLE); tab.setPremiumBadge(true); tab.onPreBind();
            image.eraseColor(0); tab.draw(new Canvas(image));
            if(hasPixels(image)) throw new AssertionError("Recycled category retained content or badge");
        } finally { image.recycle(); }
    }
    private static boolean hasPixels(Bitmap image) {
        for(int y=0;y<image.getHeight();y++) for(int x=0;x<image.getWidth();x++)
            if(Color.alpha(image.getPixel(x,y))>0) return true;
        return false;
    }
    private static void save(Activity activity,String name,Bitmap image) throws Exception {
        File dir=new File(activity.getExternalFilesDir(null),"task11");
        if(!dir.mkdirs()&&!dir.isDirectory()) throw new AssertionError("No image directory");
        try(FileOutputStream out=new FileOutputStream(new File(dir,name+".png"))) {
            if(!image.compress(Bitmap.CompressFormat.PNG,100,out)) throw new AssertionError("PNG failed");
        }
    }
}
