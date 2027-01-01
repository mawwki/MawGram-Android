package local.mawgram.glass;

import android.app.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LiteMode;
import org.telegram.ui.ActionBar.*;
import org.telegram.utils.glass.*;
import com.exteragram.messenger.maw.*;
import java.util.*;
import java.util.concurrent.*;

/** The profile's real in-window menu, rather than a PopupWindow. */
public final class Task15Checks {
    static Bitmap crop(Instrumentation t,Activity a,View root,RectF bounds)throws Exception {
        int[] location=new int[2];Task12Checks.ui(t,()->root.getLocationInWindow(location));
        Rect area=new Rect((int)bounds.left+location[0],(int)bounds.top+location[1],(int)bounds.right+location[0],(int)bounds.bottom+location[1]);
        Bitmap image=Bitmap.createBitmap(480,240,Bitmap.Config.ARGB_8888);
        CountDownLatch done=new CountDownLatch(1);int[] status={-1};
        PixelCopy.request(a.getWindow(),area,image,r->{status[0]=r;done.countDown();},new Handler(Looper.getMainLooper()));
        if(!done.await(10,TimeUnit.SECONDS)||status[0]!=PixelCopy.SUCCESS)throw new AssertionError("Menu PixelCopy "+status[0]);
        return image;
    }
    static final class Translucent implements org.telegram.utils.glass.source.GlassSource, GlassFadeSource {
        final Paint paint=new Paint();
        Translucent(int color){paint.setColor(color);}
        public void draw(Canvas c,float l,float t,float r,float b){c.drawRect(l,t,r,b,paint);}
        public boolean isDownsampledSourceSupported(){return true;}
        public int getDownsample(){return 5;}
        public int getDownsampleOffsetX(){return 0;}
        public int getDownsampleOffsetY(){return 0;}
        public void drawDownsampled(Canvas c,RectF b,int sample,float x,float y){c.save();c.scale(1f/sample,1f/sample);c.translate(-x,-y);draw(c,b.left,b.top,b.right,b.bottom);c.restore();}
    }
    interface GlassFadeSource extends org.telegram.utils.glass.fade.GlassFadeBlurredDrawable.GlassFadeDownsampledSource {}
    public static void crossfade(Instrumentation t,Activity a)throws Exception {
        Task12Checks.ui(t,()->{
            org.telegram.utils.glass.source.GlassSourceCrossfade source=new org.telegram.utils.glass.source.GlassSourceCrossfade(new Translucent(0x80202020),new Translucent(0x404080c0));
            RectF bounds=new RectF(0,0,200,100);
            for(boolean gpu:new boolean[]{false,true})for(boolean downsampled:new boolean[]{false,true}) {
                RenderNode node=Build.VERSION.SDK_INT>=29?new RenderNode("CrossfadeContinuity"):null;
                if(node!=null)node.setPosition(0,0,200,100);
                Task14Checks.Gpu output=gpu?new Task14Checks.Gpu(node,200,100):null;
                int[] endpoints=new int[2];
                try {
                    for(int endpoint=0;endpoint<2;endpoint++){
                        source.setProgress(endpoint);Bitmap image=sample(source,bounds,node,output,downsampled);
                        endpoints[endpoint]=image.getPixel(20,10);image.recycle();
                    }
                    for(float progress:new float[]{.25f,.5f,.99f,1f,.999f,1f,.995f,1f}){
                        source.setProgress(progress);Bitmap image=sample(source,bounds,node,output,downsampled);
                        int actual=image.getPixel(20,10);image.recycle();int worst=0;
                        for(int shift:new int[]{0,8,16}){
                            int expected=Math.round(((endpoints[0]>>>shift)&255)*(1-progress)+((endpoints[1]>>>shift)&255)*progress);
                            worst=Math.max(worst,Math.abs(((actual>>>shift)&255)-expected));
                        }
                        android.util.Log.i("MawChecks","crossfade gpu="+gpu+" downsampled="+downsampled+" progress="+progress+" maxChannelError="+worst);
                        if(worst>2)throw new AssertionError("Translucent menu crossfade jumps: gpu="+gpu+" downsampled="+downsampled+" progress="+progress+" error="+worst);
                    }
                }finally{if(output!=null)output.close();}
            }
        });
    }
    static Bitmap sample(org.telegram.utils.glass.source.GlassSourceCrossfade source,RectF b,RenderNode node,Task14Checks.Gpu output,boolean downsampled){
        Bitmap image=output==null?Bitmap.createBitmap(200,100,Bitmap.Config.ARGB_8888):null;
        Canvas canvas=output==null?new Canvas(image):node.beginRecording();
        canvas.drawColor(0xffccbbdd);
        if(downsampled)source.drawDownsampled(canvas,b,5,0,0);else source.draw(canvas,b.left,b.top,b.right,b.bottom);
        if(output!=null){node.endRecording();image=output.read();}
        return image;
    }
    public static void ownership(Instrumentation t,Activity a)throws Exception {
        Task12Checks.ui(t,()->{
            org.telegram.utils.glass.source.GlassSourceCrossfade owner=new org.telegram.utils.glass.source.GlassSourceCrossfade(new Translucent(0x80202020),new Translucent(0x404080c0));
            owner.setProgress(.5f);
            org.telegram.utils.glass.source.GlassSource first=owner.forDrawable(),second=owner.forDrawable();
            RenderNode aNode=new RenderNode("FirstMenu"),bNode=new RenderNode("SecondMenu");
            aNode.setPosition(0,0,200,100);bNode.setPosition(0,0,25,15);
            Canvas c=aNode.beginRecording();c.drawColor(Color.WHITE);first.draw(c,0,0,200,100);aNode.endRecording();
            RenderNode root=new RenderNode("OwnershipOutput");root.setPosition(0,0,200,100);
            c=root.beginRecording();c.drawRenderNode(aNode);root.endRecording();
            try(Task14Checks.Gpu out=new Task14Checks.Gpu(root,200,100)){
                Bitmap before=out.read();
                c=bNode.beginRecording();second.draw(c,0,0,25,15);bNode.endRecording();
                c=root.beginRecording();c.drawRenderNode(aNode);root.endRecording();
                Bitmap after=out.read();
                try {if(!before.sameAs(after))throw new AssertionError("Second menu changed the first consumer's retained composition");}
                finally{before.recycle();after.recycle();}
            }
        });
    }
    public static void cleanup(Instrumentation t)throws Exception {
        Task12Checks.ui(t,()->{
            org.telegram.messenger.UserConfig config=org.telegram.messenger.UserConfig.getInstance(org.telegram.messenger.UserConfig.selectedAccount);
            long id=config.getClientUserId();
            if(id!=0 && id!=7771234567L)throw new AssertionError("QA emulator with reserved synthetic ID required");
            Task13Checks.field(config.getClass(),"currentUser").set(config,null);
            Task13Checks.field(config.getClass(),"clientUserId").setLong(config,0L);
            config.getPreferences().edit().remove("user").commit();
            config.saveConfig(true);
        });
    }
    public static void real(Instrumentation t,Activity a)throws Exception { real(t,a,true); }
    public static void real(Instrumentation t,Activity a,boolean blur)throws Exception { real(t,a,blur,false); }
    public static void real(Instrumentation t,Activity a,boolean blur,boolean unified)throws Exception {
        ViewGroup decor=(ViewGroup)a.getWindow().getDecorView();ActionBarLayout[] route={null};
        org.telegram.ui.ProfileActivity[] profile={null};
        org.telegram.messenger.UserConfig config=org.telegram.messenger.UserConfig.getInstance(org.telegram.messenger.UserConfig.selectedAccount);
        Object oldUser=Task13Checks.field(config.getClass(),"currentUser").get(config);
        long oldId=Task13Checks.field(config.getClass(),"clientUserId").getLong(config);
        String oldSerializedUser=config.getPreferences().getString("user",null);
        Theme.ThemeInfo oldTheme=Theme.getCurrentTheme();
        int flags=LiteMode.getValue(true);LinkedHashMap<String,Object>[] saved=new LinkedHashMap[]{null};
        try {
            Task12Checks.ui(t,()->{
                saved[0]=Task14Checks.setup();MawConfig.setBool("maw_glass_unified_bg",unified);LiteMode.toggleFlag(LiteMode.FLAG_CHAT_BLUR,blur);LiteMode.toggleFlag(LiteMode.FLAG_LIQUID_GLASS,true);
                Theme.applyTheme(Theme.getTheme("Dark Blue"),false,false);
                org.telegram.tgnet.TLRPC.TL_user user=new org.telegram.tgnet.TLRPC.TL_user();user.id=7771234567L;user.self=true;user.first_name="Profile QA";user.username="profile_qa";
                Task13Checks.field(config.getClass(),"currentUser").set(config,user);Task13Checks.field(config.getClass(),"clientUserId").setLong(config,user.id);
                org.telegram.messenger.MessagesController.getInstance(org.telegram.messenger.UserConfig.selectedAccount).putUser(user,false);
                route[0]=new ActionBarLayout(a,false);route[0].setFragmentStack(new ArrayList<>());decor.addView(route[0],new FrameLayout.LayoutParams(-1,-1));
                Bundle args=new Bundle();args.putLong("user_id",user.id);args.putBoolean("my_profile",true);args.putBoolean("hasMainTabs",true);
                profile[0]=new org.telegram.ui.ProfileActivity(args);
                if(!route[0].presentFragment(new INavigationLayout.NavigationParams(profile[0]).setNoAnimation(true)))throw new AssertionError("Real profile rejected");
            });
            Task14Checks.await(t,"Real profile layout",()->profile[0].getFragmentView()!=null&&profile[0].getFragmentView().isLaidOut());
            Task12Checks.ui(t,()->{
                Bitmap image=Bitmap.createBitmap(768,768,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(image);c.drawColor(Color.rgb(220,210,200));Paint p=new Paint();p.setColor(Color.rgb(40,50,60));for(int y=0;y<768;y+=48)for(int x=0;x<768;x+=48)if((x/48+y/48)%2==0)c.drawRect(x,y,x+48,y+48,p);
                MawProfileBanner banner=(MawProfileBanner)Task13Checks.field(profile[0].getClass(),"mawProfileBanner").get(profile[0]);banner.pause();banner.showBanner(image);
            });
            for(int frame=0;frame<5;frame++)Task13Checks.commit(t,route[0],()->route[0].invalidate());
            SimpleActionBarMenuOverlay[] overlays={null};ActionBarMenuItem[] items={null};
            Task12Checks.ui(t,()->{overlays[0]=profile[0].getSimpleMenuOverlay();items[0]=(ActionBarMenuItem)Task13Checks.field(profile[0].getClass(),"otherItem").get(profile[0]);});
            Task13Checks.save(a,t.getUiAutomation().takeScreenshot(),"real-profile15-full");
            SimpleActionBarMenuOverlay overlay=overlays[0];ActionBarMenuItem item=items[0];
            for(int cycle=0;cycle<2;cycle++){
                Task12Checks.ui(t,item::toggleSubMenu);
                Task13Checks.commit(t,route[0],()->route[0].invalidate());
                Task12Checks.ui(t,()->{
                    java.lang.reflect.Method stop=SimpleActionBarMenuOverlay.class.getDeclaredMethod("setAnimating",boolean.class);stop.setAccessible(true);stop.invoke(overlay,false);
                    Task13Checks.field(SimpleActionBarMenuOverlay.class,"menuW").setFloat(overlay,1f);
                    Task13Checks.field(SimpleActionBarMenuOverlay.class,"menuH").setFloat(overlay,1f);
                    overlay.invalidate();
                });
                for(int f=0;f<3;f++)Task13Checks.commit(t,route[0],overlay::invalidate);
                Bitmap reference=null;
                try {
                    for(float progress:new float[]{1f,.9999f,1f,.9995f,1f}){
                        Task13Checks.commit(t,route[0],()->{
                            try {
                                Task13Checks.field(SimpleActionBarMenuOverlay.class,"menuW").setFloat(overlay,progress);
                                Task13Checks.field(SimpleActionBarMenuOverlay.class,"menuH").setFloat(overlay,progress);overlay.invalidate();
                            } catch(Exception error) {throw new RuntimeException(error);}
                        });
                        RectF rect=new RectF();Task12Checks.ui(t,()->rect.set((RectF)Task13Checks.field(SimpleActionBarMenuOverlay.class,"shapeRect").get(overlay)));
                        Bitmap image=crop(t,a,overlay,rect);
                        Task13Checks.save(a,image,"profile15-held-"+unified+"-"+cycle+"-"+progress);
                        if(reference==null)reference=image;else {
                            double error=0;int count=0;
                            for(int y=40;y<200;y++)for(int x=400;x<450;x++){
                                int first=reference.getPixel(x,y),second=image.getPixel(x,y);
                                for(int shift:new int[]{0,8,16}){error+=Math.abs(((first>>>shift)&255)-((second>>>shift)&255));count++;}
                            }
                            image.recycle();error/=count;
                            android.util.Log.i("MawChecks","REAL profile translucent="+!unified+" progress="+progress+" RGB MAE="+error);
                            if(error>2)throw new AssertionError("Profile menu source opacity jumps while held open: "+error);
                        }
                    }
                }finally{if(reference!=null)reference.recycle();}
                Task12Checks.ui(t,()->overlay.close(false));
            }
        }finally{Task12Checks.ui(t,()->{if(route[0]!=null){route[0].finishNavigationTransition();route[0].removeAllFragments();decor.removeView(route[0]);}Task13Checks.field(config.getClass(),"currentUser").set(config,oldUser);Task13Checks.field(config.getClass(),"clientUserId").setLong(config,oldId);config.getPreferences().edit().putString("user",oldSerializedUser).commit();config.saveConfig(true);Theme.applyTheme(oldTheme,false,false);LiteMode.setAllFlags(flags);if(saved[0]!=null)MawConfig.setValues(saved[0]);MawGlass.invalidateCache();});}
    }
}
