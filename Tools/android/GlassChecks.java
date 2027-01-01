package local.mawgram.glass;

import android.app.Instrumentation;
import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.os.*;
import android.text.Spanned;
import android.text.style.MetricAffectingSpan;
import android.view.*;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.exteragram.messenger.maw.MawFrameClock;

public final class GlassChecks extends Instrumentation {
    private static final String ROOT = "com.exteragram.messenger.maw.";
    private final Bundle result = new Bundle();
    private String step = "launch";
    private Activity activity;
    private Class<?> type(String name) throws Exception {
        return getTargetContext().getClassLoader().loadClass(name);
    }
    private String qa;
    @Override public void onCreate(Bundle args) {
        qa = args == null ? null : args.getString("qa");
        super.onCreate(args);
        start();
    }
    private interface Task { void run() throws Exception; }
    private void ui(Task job) throws Exception {
        Throwable[] error = {null};
        runOnMainSync(() -> {
            try { job.run(); } catch(Throwable t) { error[0] = t; }
        });
        if (error[0] != null) throw new Exception(error[0]);
    }
    private void check(boolean b) {
        if (!b) throw new AssertionError(step);
    }
    private View find(View v, String kind) {
        if (!v.isShown()) return null;
        if (v.getClass().getName().equals(kind)) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); ++i) {
                View child = find(group.getChildAt(i),kind);
                if (child != null) return child;
            }
        }
        return null;
    }
    private void testMarkup() throws Exception {
        Class<?> config = type(ROOT+"MawConfig"), bridge = type(ROOT+"MawMargy");
        String option = "margy_markup";
        boolean initial = (boolean)config.getMethod("boolValue",String.class).invoke(null,option);
        Method toggle = config.getMethod("setBool", String.class, boolean.class);
        try {
            toggle.invoke(null,option,true);
            String test = "[rainbow][size=9]Rainbow[/size][/rainbow] [outline]OK[/outline] [dim=7]dim[/dim]";
            CharSequence text = (CharSequence)bridge.getMethod("encode",CharSequence.class,ArrayList.class)
                    .invoke(null,test,new ArrayList<>());
            check(!text.toString().contains("[") && text.toString().contains("Rainbow"));
            Spanned rendered = (Spanned)bridge.getMethod("render",CharSequence.class).invoke(null,text);
            MetricAffectingSpan[] spans=rendered.getSpans(0,rendered.length(),MetricAffectingSpan.class);
            check(spans.length==4);
            int start=text.toString().indexOf("Rainbow");
            android.text.TextPaint paint=new android.text.TextPaint();
            paint.setTextSize(36);
            for(MetricAffectingSpan effect:rendered.getSpans(start,start+1,MetricAffectingSpan.class)) effect.updateDrawState(paint);
            check(paint.getTextSize()>36);
            check(paint.getShader() instanceof LinearGradient);
            step="editor";
            Class<?> editor=type("org.telegram.ui.Components.EditTextCaption");
            Class<?> provider=type("org.telegram.ui.ActionBar.Theme$ResourcesProvider");
            android.widget.EditText field=(android.widget.EditText)editor.getConstructor(android.content.Context.class,provider).newInstance(activity,null);
            field.setText("Prefix [size=157%][rainbow]Rainbow[/rainbow][/size]");
            android.text.Editable live=field.getText();
            check(live.toString().equals("Prefix Rainbow"));
            Method size=bridge.getMethod("percentage",Spanned.class,int.class,int.class);
            Method animated=bridge.getMethod("animated",CharSequence.class);
            check((int)size.invoke(null,live,7,14)==157 && (boolean)animated.invoke(null,live));
            Method style=bridge.getMethod("style",android.text.Editable.class,int.class,int.class,int.class,int.class);
            style.invoke(null,live,0,6,0,1);
            style.invoke(null,live,3,11,5,0);
            live.append(" [dim]tail[/dim]");
            check(live.toString().equals("Prefix Rainbow tail"));
            check((int)size.invoke(null,live,0,1)==1);
            step="draft";
            Class<?> data=type("org.telegram.messenger.MediaDataController");
            Object controller=data.getMethod("getInstance",int.class).invoke(null,type("org.telegram.messenger.UserConfig").getField("selectedAccount").getInt(null));
            for (boolean send:new boolean[]{false,true}) {
                CharSequence[] draft={live};
                data.getMethod("getEntities",CharSequence[].class,boolean.class,boolean.class).invoke(controller,draft,true,send);
                check(!draft[0].toString().contains("[") && draft[0].length()>live.length());
                Spanned restored=(Spanned)bridge.getMethod("restore",CharSequence.class).invoke(null,draft[0].toString());
                check(restored.toString().equals(live.toString()) && (boolean)animated.invoke(null,restored));
                check((int)size.invoke(null,restored,0,1)==1 && (int)size.invoke(null,restored,12,14)==157);
                check(restored.getSpans(5,6,MetricAffectingSpan.class).length>=2);
            }
            style.invoke(null,live,0,live.length(),-1,0);
            check(!(boolean)animated.invoke(null,live));
            check((int)size.invoke(null,live,0,1)==100);
            result.putString("markup","EditTextCaption typed tags, crossing spans, 1%, 157%, draft and send entity paths, clear");
            step="gradients";
            field.setText("[gradient][size=200%]Color[/size][/gradient]");
            live=field.getText();
            check("Color".contentEquals(live) && !(boolean)animated.invoke(null,live));
            check((int)size.invoke(null,live,0,5)==200);
            Method snapshot=bridge.getMethod("snapshot",CharSequence.class);
            String wire=snapshot.invoke(null,live).toString();
            check(!wire.contains("[") && wire.length()>live.length());
            for(CharSequence candidate:new CharSequence[]{live,
                    (CharSequence)bridge.getMethod("restore",CharSequence.class).invoke(null,wire),
                    (CharSequence)bridge.getMethod("render",CharSequence.class).invoke(null,wire)}) {
                check(!(boolean)animated.invoke(null,candidate));
                int first=candidate.toString().indexOf("Color");
                android.text.TextPaint p=new android.text.TextPaint();
                p.setTextSize(32);
                for(MetricAffectingSpan e:((Spanned)candidate).getSpans(first,first+1,MetricAffectingSpan.class)) e.updateDrawState(p);
                check(p.getShader() instanceof LinearGradient && Math.abs(p.getTextSize()-64)<.001);
            }
            step="paste";
            field.setText("[rainbow]A[/rainbow] ");
            field.getText().append(wire);
            check("A Color".contentEquals(field.getText()) && (boolean)animated.invoke(null,field.getText()));
            check((int)size.invoke(null,field.getText(),2,7)==200);
            field.setText((CharSequence)bridge.getMethod("render",CharSequence.class).invoke(null,wire));
            check("Color".contentEquals(field.getText()) && snapshot.invoke(null,field.getText()).toString().equals(wire));
            step="draft-stability";
            for (String source:new String[]{"[gradient][size=200%]Color[/size][/gradient]",
                    "[size=200%][gradient]Color[/gradient][/size]",
                    "[rainbow][size=1%][outline]Пример[/outline][/size][/rainbow]",
                    "[size=71%][dim=4]Лёд 🙂[/dim][/size]"}) {
                field.setText(source);
                String first=field.getText().toString();
                String encoded=snapshot.invoke(null,field.getText()).toString();
                check(!first.contains("[") && encoded.length()>first.length());
                if (first.equals("Color")) check(encoded.equals(wire));
                for (int cycle=0; cycle<10; cycle++) {
                    CharSequence round=(CharSequence)bridge.getMethod(cycle%2==0?"restore":"render",CharSequence.class)
                            .invoke(null,encoded);
                    field.setText(round);
                    check(first.contentEquals(field.getText()));
                    check(encoded.equals(snapshot.invoke(null,field.getText()).toString()));
                }
            }
            result.putString("draft-stability","4 inputs incl. reverse order and Unicode, 10 lossless restore/render cycles each");
            field.setText(wire);
            step="edit";
            style.invoke(null,field.getText(),1,4,2,0);
            check((boolean)animated.invoke(null,field.getText()));
            style.invoke(null,field.getText(),1,4,2,1);
            check(!(boolean)animated.invoke(null,field.getText()));
            field.setText("[button=https://example.org]Go[/button] [emoji=123]🙂[/emoji]");
            check("Go 🙂".contentEquals(field.getText()));
            String links=snapshot.invoke(null,field.getText()).toString();
            field.setText(links);
            check("Go 🙂".contentEquals(field.getText()) && links.equals(snapshot.invoke(null,field.getText()).toString()));
            result.putString("editor-extras","200%, static gradient vs. moving rainbow, editing and pasting formatted text, button and emoji round trips");
        } finally {
            toggle.invoke(null,option,initial);
        }
    }
    /** The production clock intentionally keeps one phase throughout a main-thread frame. */
    private final class RainbowProbe extends View implements MawFrameClock.Renderer {
        final Spanned text;
        final int contentStart;
        final CountDownLatch frames=new CountDownLatch(4);
        final ArrayList<Long> times=new ArrayList<>();
        final ArrayList<Float> translations=new ArrayList<>();
        final android.text.TextPaint paint=new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        Throwable failure;
        boolean stopped;
        RainbowProbe(Spanned text){
            super(activity);this.text=text;contentStart=text.toString().indexOf("Rainbow");
            check(contentStart>=0 && text.getSpans(contentStart,contentStart+1,MetricAffectingSpan.class).length>0);
            setBackgroundColor(Color.BLACK);
        }
        private float sample() {
            paint.setTextSize(36);
            for(MetricAffectingSpan effect:text.getSpans(contentStart,contentStart+1,MetricAffectingSpan.class)) effect.updateDrawState(paint);
            check(paint.getShader() instanceof LinearGradient);
            Matrix matrix=new Matrix();paint.getShader().getLocalMatrix(matrix);
            float[] values=new float[9];matrix.getValues(values);
            check(Float.isFinite(values[Matrix.MTRANS_X]));
            return values[Matrix.MTRANS_X];
        }
        @Override protected void onDraw(Canvas canvas) {
            try {
                sample();
                canvas.drawText(text.toString(),contentStart,contentStart+7,0,42,paint);
                if(!stopped)MawFrameClock.request(this);
            }catch(Throwable error){fail(error);}
        }
        private void fail(Throwable error){failure=error;stopped=true;while(frames.getCount()>0)frames.countDown();}
        @Override public void renderFrame(long nanos) {
            if(stopped)return;
            try {
                check(MawFrameClock.nowNanos()==nanos);
                check(times.isEmpty()||nanos>times.get(times.size()-1));
                float first=sample(),second=sample();
                check(Float.compare(first,second)==0);
                times.add(nanos);translations.add(first);frames.countDown();
                stopped=frames.getCount()==0;
                invalidate();
                if(!stopped)MawFrameClock.request(this);
            }catch(Throwable error){fail(error);}
        }
    }
    private void testRainbowFrames() throws Exception {
        step="rainbow across display frames";
        Class<?> config=type(ROOT+"MawConfig"),bridge=type(ROOT+"MawMargy");
        boolean initial=(boolean)config.getMethod("boolValue",String.class).invoke(null,"margy_markup");
        Method toggle=config.getMethod("setBool",String.class,boolean.class);
        RainbowProbe[] probe={null};
        try {
            ui(()->{
                check(!((boolean)type(ROOT+"MawMotion").getMethod("systemReducedMotion").invoke(null)));
                toggle.invoke(null,"margy_markup",true);
                CharSequence wire=(CharSequence)bridge.getMethod("encode",CharSequence.class,ArrayList.class)
                        .invoke(null,"[rainbow]Rainbow[/rainbow]",new ArrayList<>());
                Spanned text=(Spanned)bridge.getMethod("render",CharSequence.class).invoke(null,wire);
                probe[0]=new RainbowProbe(text);
                ((ViewGroup)activity.getWindow().getDecorView()).addView(probe[0],new ViewGroup.LayoutParams(320,80));
            });
            check(probe[0].frames.await(5,TimeUnit.SECONDS));
            ui(()->{
                if(probe[0].failure!=null)throw new Exception("rainbow frame callback",probe[0].failure);
                check(probe[0].times.size()==4);
                boolean moved=false;
                for(int i=1;i<probe[0].translations.size();i++)
                    moved|=Float.compare(probe[0].translations.get(0),probe[0].translations.get(i))!=0;
                check(moved);
            });
            result.putString("rainbow","continuous LinearGradient moved across 4 real Choreographer frames; one stable phase within each frame");
        }finally{
            ui(()->{
                try {
                    if(probe[0]!=null){probe[0].stopped=true;((ViewGroup)activity.getWindow().getDecorView()).removeView(probe[0]);}
                }finally{toggle.invoke(null,"margy_markup",initial);}
            });
        }
    }
    private Bitmap studioFrame;
    private void testStudio() throws Exception {
        Class<?> gpu = type(ROOT+"MawStudioGl");
        Method render = gpu.getMethod("snapshot",int.class,int.class,int.class,int.class,boolean.class,float.class);
        for(int i=1;i<=6;i++) {
            Bitmap b=(Bitmap)render.invoke(gpu.getField("INSTANCE").get(null),216,480,i,0xff7cc6e8,true,1.24f);
            check(b!=null && b.getWidth()==216 && b.getHeight()==480);
            HashSet<Integer> distinct = new HashSet<>();
            for (int y=2;y<b.getHeight();y+=8) for(int x=2;x<b.getWidth();x+=8) distinct.add(b.getPixel(x,y));
            check(distinct.size()>10);
            if (i==3) studioFrame=b.copy(Bitmap.Config.ARGB_8888,false);
            b.recycle();
        }
        result.putString("wallpapers","6/6 GLES2 frames at 216 x 480");
    }
    private static boolean tapAt(View view,int action,float x,float y) {
        long now=SystemClock.uptimeMillis();
        MotionEvent e=MotionEvent.obtain(now,now,action,x,y,0);
        try { return view.dispatchTouchEvent(e); } finally { e.recycle(); }
    }
    private void testGifts() throws Exception {
        step="supporter button clearance";
        Method visibility=type("org.telegram.ui.Gifts.ProfileGiftsContainer").getDeclaredMethod("supporterButtonFactor",float.class,float.class);
        visibility.setAccessible(true);
        for(int h:new int[]{180,245,320,560,920}) {
            float buttonY=dp(h);
            check((float)visibility.invoke(null,0f,buttonY)==1f);
            float previous=1f;
            for(int delta=-35;delta<=80;delta++) {
                float factor=(float)visibility.invoke(null,buttonY+delta*activity.getResources().getDisplayMetrics().density,buttonY);
                check(factor>=0 && factor<=previous && (delta<0 || factor==0) && (delta>-24 || factor==1));
                previous=factor;
            }
        }
        result.putString("supporter-clearance","5 viewport positions x 116 scroll offsets, fully hidden at contact, visible after scroll");
        Class<?> gift=type(ROOT+"MawSupporterGift"), model=type(ROOT+"MawProfileGift");
        Class<?> cell=type("org.telegram.ui.Gifts.MawSupporterGiftCard");
        Class<?> dialog=type("org.telegram.ui.Gifts.MawSupporterGiftDialog");
        Class<?> store=type(ROOT+"MawGiftStore"),badge=type(ROOT+"MawGiftBadgeDrawable");
        Class<?> provider=type("org.telegram.ui.ActionBar.Theme$ResourcesProvider");
        Method load=store.getDeclaredMethod("loadArtwork",String.class);
        load.setAccessible(true);
        int slot=type("org.telegram.messenger.UserConfig").getField("selectedAccount").getInt(null);
        HashSet<Integer> colors=new HashSet<>();
        for(String tier: new String[]{"silver","gold","diamond"}) {
            step="Komaru "+tier+" image";
            load.invoke(store.getField("INSTANCE").get(null),tier);
            Bitmap art=(Bitmap)store.getMethod("artwork",String.class).invoke(null,tier);
            check(art!=null && art.getWidth()>0 && !art.isRecycled());
            Object fixture=gift.getConstructor(int.class,long.class,long.class,String.class,String.class,long.class,int.class)
                    .newInstance(17,9000000001L,9000000002L,tier,"Sample",1710000000L,1);
            Object item=model.getConstructor(long.class,String.class,int.class,String.class,gift,String.class)
                    .newInstance(9000000001L,tier,17,"Sample",fixture,"");
            android.app.Dialog[] popup={null}; View[] lens={null}; boolean[] active={false};
            try {
                ui(()->{
                    step="Komaru "+tier+" card";
                    View box=(View)cell.getConstructor(android.content.Context.class).newInstance(activity);
                    cell.getMethod("set",model).invoke(box,item);
                    check(box.getContentDescription().toString().contains("#0017"));
                    for(int width:new int[]{280,360,468}) {
                        layout(box,dp(width),dp(130));
                        Bitmap image=pixels(box);
                        check(image.getWidth()==dp(width)&&image.getHeight()==dp(130));
                        int color=image.getPixel(dp(width/2),dp(25));
                        check(Color.alpha(color)>100);
                        if(width==360) colors.add(color);
                        save(image,"komaru-"+tier+"-"+width);
                    }
                    step="Komaru "+tier+" small badge";
                    android.graphics.drawable.Drawable d=(android.graphics.drawable.Drawable)badge.getConstructor(Bitmap.class,int.class,String.class).newInstance(art,dp(20),tier);
                    Bitmap icon=Bitmap.createBitmap(dp(56),dp(56),Bitmap.Config.ARGB_8888);
                    d.setBounds(0,0,icon.getWidth(),icon.getHeight()); d.draw(new Canvas(icon));
                    check(Color.alpha(icon.getPixel(0,0))==0 && Color.alpha(icon.getPixel(dp(28),dp(28)))>150);
                    save(icon,"komaru-"+tier+"-badge");
                    step="Komaru "+tier+" window";
                    popup[0]=(android.app.Dialog)dialog.getMethod("show",android.content.Context.class,int.class,gift,provider)
                            .invoke(null,activity,slot,fixture,null);
                    check(popup[0]!=null && popup[0].isShowing());
                });
                SystemClock.sleep(530);
                ui(()->{
                    View root=popup[0].getWindow().getDecorView();
                    lens[0]=find(root,"org.telegram.ui.Gifts.MawGiftMedallion");
                    check(lens[0]!=null && lens[0].getHeight()>0);
                    save(pixels(root),"komaru-"+tier+"-popup");
                    step="Komaru "+tier+" pointer";
                    View v=lens[0]; active[0]=(boolean)field(v,"animating");
                    check(tapAt(v,MotionEvent.ACTION_DOWN,v.getWidth()*.5f+dp(40),v.getHeight()*.5f)==active[0]);
                    if(active[0]) check(Math.abs((float)field(v,"targetY"))>0);
                });
                SystemClock.sleep(220);
                ui(()->{
                    View v=lens[0];
                    if(active[0]) {
                        check(Math.abs((float)field(v,"tiltY"))>.1f);
                        check(tapAt(v,MotionEvent.ACTION_UP,v.getWidth()*.5f+dp(40),v.getHeight()*.5f));
                        check((float)field(v,"targetY")==0);
                    }
                    v.setVisibility(View.INVISIBLE);
                    check(!(boolean)field(v,"animating")&&(float)field(v,"tiltY")==0);
                });
            } finally { ui(()->{if(popup[0]!=null)popup[0].dismiss();}); }
            SystemClock.sleep(280);
            result.putString("tilt-"+tier,active[0]?"touch and release OK":"motion disabled");
        }
        check(colors.size()==3);
        result.putString("gifts","3 Komaru tiers, 3 card widths, distinct palette, serial, clipping, popup, hidden pause");
    }
    private void testSurface() throws Exception {
        StudioSurfaceChecks.run(this, activity, result);
    }
    private void testControls() throws Exception {
        for (String kind:new String[]{"Switch","SeekBarView","MawMd3SliderView","SeekBar"}) {
            boolean toggle=kind.equals("Switch");
            boolean platform=kind.equals("SeekBar");
            boolean maw=kind.equals("MawMd3SliderView");
            Class<?> control=platform?android.widget.SeekBar.class:
                type((maw?ROOT+"ui.":"org.telegram.ui.Components.")+kind);
            View v=(View)control.getConstructor(android.content.Context.class).newInstance(activity);
            if(platform) {
                android.widget.SeekBar sb=(android.widget.SeekBar)v;
                sb.setMax(199);
                check(sb.getThumb()!=null && sb.getMax()==199);
            }
            layout(v,dp(toggle?66:264),dp(48));
            int w=v.getMeasuredWidth(), h=v.getMeasuredHeight();
            check(w>0 && h>0);
            Bitmap start=null;
            for (float value:new float[]{0,.5f,1}) {
                step="control "+kind+" "+value;
                if(platform) {
                    android.widget.SeekBar sb=(android.widget.SeekBar)v;
                    sb.setPressed(value==.5f);
                    sb.setProgress(Math.round(value*199));
                    check(sb.getProgress()==Math.round(value*199));
                } else if (maw) {
                    assign(v,"dragging",value==.5f);
                    control.getMethod("setRangeAndValue",int.class,int.class,int.class).invoke(v,0,100,Math.round(value*100));
                } else {
                    if(toggle) control.getMethod("setChecked",boolean.class,boolean.class).invoke(v,value>0,false);
                    else assign(v,"pressed",value==.5f);
                    control.getMethod("setProgress",float.class).invoke(v,value);
                }
                RenderNode node=new RenderNode(kind);
                v.draw(node.beginRecording(w,h));
                node.endRecording();
                check(node.hasDisplayList());
                Bitmap pixels=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                v.draw(new Canvas(pixels));
                int drawn=0;
                for(int y=0;y<h;y+=2) for(int x=0;x<w;x+=2)
                    if(Color.alpha(pixels.getPixel(x,y))>0) drawn++;
                check(drawn>10);
                if (value==0) start=pixels;
                else {
                    if (value==1) check(!pixels.sameAs(start));
                    pixels.recycle();
                }
            }
            start.recycle();
        }
        result.putString("controls","Switch, SeekBarView, MawMd3SliderView, native SeekBar at 0/50/100%, distinct endpoints on canvas, RenderNode recording");
    }
    private final java.util.TreeSet<String> paths = new java.util.TreeSet<>();
    private boolean hasRoute(View v,java.util.Map<View,String> mapped, String route) {
        if (route.equals(mapped.get(v))) return v.isLongClickable();
        if (v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for (int i=0;i<g.getChildCount();i++) if(hasRoute(g.getChildAt(i),mapped,route))return true;
        }
        return false;
    }
    private void scan(View view,java.util.Map<View,String> mapped,Method normalize) throws Exception {
        String route=mapped.get(view);
        if (route!=null) {
            step="link "+route;
            check(view.isLongClickable() && route.equals(normalize.invoke(null,route)));
            paths.add(route);
        }
        if (view instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)view;
            for (int i=0;i<g.getChildCount();i++) scan(g.getChildAt(i),mapped,normalize);
        }
    }
    @SuppressWarnings("unchecked")
    private void testRows() throws Exception {
        Class<?> links=type(ROOT+"MawSetupLinks");
        java.lang.reflect.Field routes=links.getDeclaredField("routes");
        routes.setAccessible(true);
        java.util.Map<View,String> bound=(java.util.Map<View,String>)routes.get(null);
        Method normalize=links.getMethod("normalize",String.class);
        Class<?> parent=type("org.telegram.ui.ActionBar.INavigationLayout");
        Object nav=type("org.telegram.ui.LaunchActivity").getMethod("getActionBarLayout").invoke(activity);
        for(int i=0;i<20;i++) {
            step="screen "+i;
            String suffix=i<13?"CategoryPreferences":new String[]{"MainPreferences","GlassPreferences","CustomizationPreferences","MediaEffectsPreferences","ConfigBackup","GiftPreferences","PresetsStore"}[i-13];
            Class<?> screen=type(ROOT+(i==19?"Maw":"ui.Maw")+suffix+"Activity");
            Object host=i<13?screen.getConstructor(int.class,int.class).newInstance(i,0):screen.getConstructor().newInstance();
            screen.getMethod("setParentLayout",parent).invoke(host,nav);
            try {
                Method create=screen.getDeclaredMethod("createView",android.content.Context.class); create.setAccessible(true);
                View root=(View)create.invoke(host,activity);
                scan(root,bound,normalize);
                if (i==12) {
                    step="optimization snapshot";
                    layout(root,dp(375),dp(744));
                    Bitmap image=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
                    Canvas canvas=new Canvas(image);
                    canvas.drawColor(0xfff3f4ff);
                    root.draw(canvas);
                    save(image,"optimization");
                    android.content.ClipboardManager clipboard=activity.getSystemService(android.content.ClipboardManager.class);
                    int copied=0;
                    for(java.util.Map.Entry<View,String> pair:new java.util.ArrayList<>(bound.entrySet())) {
                        String route=pair.getValue();
                        if(!route.startsWith("optimization/")) continue;
                        View row=pair.getKey();
                        View ancestor=row;
                        while(ancestor!=null && ancestor!=root) ancestor=ancestor.getParent() instanceof View?(View)ancestor.getParent():null;
                        if(ancestor!=root) continue;
                        step="long press "+route;
                        check(row.performLongClick());
                        android.content.ClipData clip=clipboard.getPrimaryClip();
                        check(clip!=null && ("https://t.me/MawGram-Android/setup/"+route).contentEquals(clip.getItemAt(0).getText()));
                        if(route.equals("optimization/maw_smart_cache_enabled")) {
                            try {
                                check(com.exteragram.messenger.maw.MawConfig.smartCacheEnabled());
                                check(row.performClick() && !com.exteragram.messenger.maw.MawConfig.smartCacheEnabled());
                                check(row.performClick() && com.exteragram.messenger.maw.MawConfig.smartCacheEnabled());
                            } finally {
                                com.exteragram.messenger.maw.MawConfig.setBool("maw_smart_cache_enabled",true);
                            }
                            result.putString("toggle","actual optimization switch off and on, stored settings verified");
                        }
                        copied++;
                    }
                    check(copied==5);
                    result.putString("clipboard","all 5 optimization rows copied the matching deep link on long press");
                }
                if (i==13) {
                    Method rebuild=screen.getDeclaredMethod("rebuildGrid",android.content.Context.class,String.class);
                    rebuild.setAccessible(true);
                    for (String[] query:new String[][]{{"жидкое стекло",""},
                            {"real liquid glass",""},{"радуга","input/margy_markup"},
                            {"font",""},{"presets store","presets"},{"живые обои","visual/MawStudio"},
                            {"ram cache","optimization/maw_smart_cache_enabled"},
                            {"диск cache","optimization/disk-limit"},
                            {"clear cache now","optimization/clean"},{"срок","optimization/retention"}}) {
                        step="search "+query[0];
                        rebuild.invoke(host,activity,query[0]);
                        if (query[1].isEmpty()) check(!hasRoute(root,bound,"glass/real-liquid"));
                        else check(hasRoute(root,bound,query[1]));
                    }
                    result.putString("search","Removed style absent in RU and EN. Rainbow, presets, studio and smart cache present");
                }
            } finally {
                screen.getMethod("onFragmentDestroy").invoke(host);
            }
        }
        step="paths";
        for(String path:new String[]{"presets","presets/export","presets/import","presets/restore","input/margy_markup","network/battery","transfer/restore","optimization","optimization/MawPerformance","glass/maw_anim_fps",
                "optimization/maw_smart_cache_enabled","optimization/disk-limit","optimization/retention","optimization/clean"})
            check(paths.contains(path));
        check(paths.size()>=100 && !paths.contains("glass/real-liquid"));
        result.putString("rows", paths.size()+" unique long-press routes on 20 settings pages");
        result.putString("routes",String.join(" ",paths));
    }
    private Object field(Object host,String name) throws Exception {
        Class<?> c=host.getClass();
        while(c!=null) {
            try {
                java.lang.reflect.Field f=c.getDeclaredField(name);f.setAccessible(true);return f.get(host);
            } catch(NoSuchFieldException e){c=c.getSuperclass();}
        }
        throw new NoSuchFieldException(name);
    }
    private void assign(Object host,String name,Object value) throws Exception {
        Class<?> c=host.getClass();
        while(c!=null) {
            try {
                java.lang.reflect.Field f=c.getDeclaredField(name);f.setAccessible(true);f.set(host,value);return;
            } catch(NoSuchFieldException e){c=c.getSuperclass();}
        }
        throw new NoSuchFieldException(name);
    }
    private Object call(Object host,String name) throws Exception {
        Class<?> c=host.getClass();
        while(c!=null) {
            try {Method m=c.getDeclaredMethod(name);m.setAccessible(true);return m.invoke(host);}
            catch(NoSuchMethodException e){c=c.getSuperclass();}
        }
        throw new NoSuchMethodException(name);
    }
    private int dp(float n) {
        return (int)Math.ceil(activity.getResources().getDisplayMetrics().density*n);
    }
    private void layout(View v,int w,int h) {
        v.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        v.layout(0,0,v.getMeasuredWidth(),v.getMeasuredHeight());
    }
    private Object fixtureDialogs;
    private View header() throws Exception {
        for (Object fragment:(java.util.List<?>)field(activity,"mainFragmentsStack")) {
            if (type("org.telegram.ui.MainTabsActivity").isInstance(fragment)) fragment=call(fragment,"getDialogsActivity");
            if (type("org.telegram.ui.DialogsActivity").isInstance(fragment)) {
                View header=(View)field(fragment,"mawHeaderButtons");
                if(header!=null) return header;
            }
        }
        if (fixtureDialogs==null) {
            step="offline dialogs";
            Class<?> screen=type("org.telegram.ui.DialogsActivity");
            Object nav=type("org.telegram.ui.LaunchActivity").getMethod("getActionBarLayout").invoke(activity);
            fixtureDialogs=screen.getConstructor(Bundle.class).newInstance(new Bundle());
            screen.getMethod("setParentLayout",type("org.telegram.ui.ActionBar.INavigationLayout")).invoke(fixtureDialogs,nav);
            View root=(View)screen.getMethod("createView",android.content.Context.class).invoke(fixtureDialogs,activity);
            View decor=activity.getWindow().getDecorView();
            layout(root,decor.getWidth(),decor.getHeight());
        }
        View result=(View)field(fixtureDialogs,"mawHeaderButtons");
        check(result!=null);
        return result;
    }
    private void save(Bitmap image,String name) throws Exception {
        java.io.File out=new java.io.File(getTargetContext().getExternalFilesDir(null),"maw-"+name+".png");
        try(java.io.FileOutputStream f=new java.io.FileOutputStream(out)) {
            check(image.compress(Bitmap.CompressFormat.PNG,100,f));
        }
        image.recycle();
    }
    private void testHeader(Object host) throws Exception {
        step="slide-header";
        View actions=header();
        Object dialogs=field(actions,"hostFragment"), slider=field(dialogs,"rightSlidingDialogContainer");
        View incoming=(View)call(host,"getActionBar"), outgoing=(View)call(dialogs,"getActionBar");
        Object oldHost=field(slider,"currentFragment");
        check(oldHost==null);
        float oldProgress=(float)field(slider,"openedProgress");
        check(oldProgress==0f);
        int original=actions.getVisibility();
        try {
            assign(slider,"currentFragment",host);
            for(int i=0;i<=40;i++) {
                float progress=1f-Math.abs(i-20)/20f;
                assign(slider,"openedProgress",progress);
                call(slider,"updateOpenAnimationProgress");
                check(outgoing.getAlpha()*incoming.getAlpha()==0f);
                if(progress>=.32f) check(actions.getVisibility()==View.GONE && actions.getAlpha()==0);
                if(i==20) {
                    check(incoming.getAlpha()==1f && outgoing.getAlpha()==0f);
                    call(actions,"rebuild");
                    check(actions.getVisibility()==View.GONE);
                }
                if(progress==0) check(actions.getVisibility()==original && outgoing.getAlpha()==1f);
            }
        } finally {
            assign(slider,"openedProgress",oldProgress);
            assign(slider,"currentFragment",oldHost);
            call(dialogs,"checkUi_menuItems");
            call(dialogs,"checkUi_searchFieldVisibility");
            host.getClass().getMethod("setPreviewOpenedProgress",float.class).invoke(host,1f);
        }
        result.putString("slide","41 positions opening and reversing, no simultaneous ActionBars, actions stay hidden on rebuild");
        step="replace-header";
        Class<?> base=type("org.telegram.ui.ActionBar.BaseFragment");
        Method replace=type("org.telegram.ui.RightSlidingDialogContainer").getDeclaredMethod("setReplaceProgress",base,base,float.class);
        replace.setAccessible(true);
        Class<?> navClass=type("org.telegram.ui.ActionBar.INavigationLayout");
        Object nav=type("org.telegram.ui.LaunchActivity").getMethod("getActionBarLayout").invoke(activity);
        Bundle args=new Bundle(); args.putLong("chat_id",9000000101L);
        Object next=host.getClass().getConstructor(Bundle.class).newInstance(args);
        next.getClass().getMethod("setInPreviewMode",boolean.class).invoke(next,true);
        next.getClass().getMethod("setParentDialogsActivity",type("org.telegram.ui.DialogsActivity")).invoke(next,dialogs);
        next.getClass().getMethod("setParentLayout",navClass).invoke(next,nav);
        next.getClass().getMethod("createView",android.content.Context.class).invoke(next,activity);
        View newBar=(View)call(next,"getActionBar");
        try {
            for(int i=0;i<=20;i++) {
                replace.invoke(slider,host,next,i/20f);
                check(incoming.getAlpha()*newBar.getAlpha()==0);
            }
            check(newBar.getAlpha()==1f && incoming.getAlpha()==0f);
        } finally {
            next.getClass().getMethod("onFragmentDestroy").invoke(next);
            host.getClass().getMethod("setPreviewOpenedProgress",float.class).invoke(host,1f);
            View root=(View)call(host,"getFragmentView");
            root.setTranslationX(0);root.setAlpha(1f);
        }
        result.putString("replace","21 positions replacing topics, no simultaneous ActionBars");
    }
    private void testChatPanels(Bundle args, int account, long id) throws Exception {
        step="chat-tabs";
        Class<?> base=type("org.telegram.ui.ActionBar.BaseFragment");
        Class<?> screen=type("org.telegram.ui.ChatActivity");
        Object host=screen.getConstructor(Bundle.class).newInstance(args);
        Class<?> provider=type("org.telegram.ui.ActionBar.Theme$ResourcesProvider");
        Class<?> tabsType=type("org.telegram.ui.Components.TopicsTabsView");
        Class<?> ctx=android.content.Context.class;
        View tabs=(View)tabsType.getConstructor(ctx,base,int.class,long.class,boolean.class,provider).newInstance(activity,host,account,-id,true,null);
        assign(host,"topicsTabs",tabs);
        View bar=(View)field(tabs,"topTabsContainer");
        ViewGroup panel=(ViewGroup)type("org.telegram.ui.Components.ChatActivityTopPanelLayout").getConstructor(ctx).newInstance(activity);
        panel.setPadding(dp(7),dp(7),dp(7),dp(7));
        View pinned=new View(activity);
        panel.addView(pinned,new android.widget.LinearLayout.LayoutParams(-1,dp(48)));
        panel.getClass().getMethod("setViewVisible",View.class,boolean.class,boolean.class).invoke(panel,pinned,true,false);
        assign(host,"topPanelLayout",panel);
        View tags=(View)type("org.telegram.ui.Components.ChatSearchTabs").getConstructor(ctx).newInstance(activity);
        assign(host,"hashtagSearchTabs",tags);
        Object listVisibility=field(host,"animatorSearchResultAsListVisibility");
        Method setResults=listVisibility.getClass().getMethod("changeValueSilently",float.class);
        Method setSearch=tags.getClass().getMethod("setShown",float.class);
        View side=(View)field(tabs,"sideTabsContainer");
        int count=0;
        for(int width:new int[]{dp(320),dp(385),dp(700)}) {
            layout(panel,width,dp(62));
            layout(tags,width,dp(50));
            for(int position=0;position<3;position++) {
                setResults.invoke(listVisibility,0f);
                assign(tabs,"topicBottom",position==2);
                assign(tabs,"sidemenuT",position==1?1f:0f);
                call(tabs,"updateSidemenuPosition");
                call(host,"checkUi_topPanelPositions");
                layout(tabs,width,dp(560));
                check(pinned.getHeight()>0 && (position==1 ? side : bar).getVisibility()==View.VISIBLE);
                for(float pan:new float[]{0f,dp(17)}) {
                    assign(host,"contentPanTranslation",pan);
                    for (int n=0;n<=40;++n) {
                        float search=1f-Math.abs(n-20)/20f;
                        setSearch.invoke(tags,search);
                        for(float results:new float[]{0f,.25f,.6f,.95f,1f}) {
                            setResults.invoke(listVisibility,results);
                            call(host,"checkUi_topPanelPositions");
                            call(host,"checkUi_topPanelLayoutWidth");
                            float top=bar.getY()-dp(5);
                            float pin=panel.getTranslationY()+panel.getPaddingTop();
                            float endOfFilters=tags.getTranslationY()-dp(5)+dp(7)+(tags.getHeight()-dp(7))*search;
                            step="chat-tabs pos="+position+" search="+search+" results="+results+" top="+top+" pin="+pin+" filters="+endOfFilters;
                            check(pin>=pan && endOfFilters<=pin+2);
                            if (results==1f) {
                                check(bar.getVisibility()==View.GONE && side.getVisibility()==View.GONE);
                            } else if (position==0) {
                                check(bar.getVisibility()==View.VISIBLE && bar.getHeight()>0);
                                check(top+bar.getHeight()<=pin+1);
                                float viewport=(float)field(tabs,"sideMenuBackgroundMarginTop")-dp(5)+dp(7);
                                check(Math.max(top,viewport)>=endOfFilters-1);
                            } else if (position==1) {
                                check(side.getVisibility()==View.VISIBLE && side.getWidth()>0);
                                check(side.getY()-dp(5)>=endOfFilters-1);
                                check(side.getX()+side.getWidth()<=panel.getPaddingLeft()+1);
                            } else {
                                check(bar.getVisibility()==View.VISIBLE && bar.getHeight()>0);
                                check(top>=pin+pinned.getHeight()-1);
                            }
                            count++;
                        }
                    }
                }
            }
        }
        result.putString("chat-tabs",count+" positions for top/side/bottom topics, 48dp pinned panel, filters, results and pan at widths 320/385/700dp");
    }
    private void testRowContrast() throws Exception {
        step="row-contrast";
        Class<?> surface=type(ROOT+"MawDialogSurface");
        java.lang.reflect.Constructor<?> ctor=surface.getDeclaredConstructor(int.class,int.class,boolean.class);
        ctor.setAccessible(true);
        Method draw=surface.getMethod("draw",Canvas.class,int.class,float.class,float.class,float.class);
        java.lang.reflect.Constructor<?> bannerCtor=surface.getDeclaredConstructor(int.class,int.class,boolean.class,boolean.class);
        bannerCtor.setAccessible(true);
        Method drawBanner=surface.getMethod("drawBanner",Canvas.class,Paint.class,int.class,float.class,float.class,float.class);
        Paint backdrop=new Paint();
        Method ink=surface.getMethod("ink",int.class);
        Class<?> theme=type("org.telegram.ui.ActionBar.Theme");
        int[] colors={0xff111111,0xff949494,0xffffffff,0xffe3e5ec,0x55aaaaaa,0xff004abc,0xff0055ff,0xfffe2e3a,0xff5ffc5f,0,0,0,0};
        int pos=9;
        for(String key:new String[]{"key_chats_name","key_chats_message","key_chats_message_threeLines","key_chats_date"})
            colors[pos++]=(int)theme.getMethod("getColor",int.class).invoke(null,theme.getField(key).getInt(null));
        Bitmap b=Bitmap.createBitmap(360,180,Bitmap.Config.ARGB_8888);
        Canvas canvas=new Canvas(b);
        double worst=99,bannerWorst=99;
        int count=0;
        for(int base:new int[]{0xff080811,0xff16171c,0xff1a3945,0xff757575,0xff797979,0xffb1c1d1,0xffeceeff,0xffffffff}) {
            for(int accent:new int[]{0xff000000,0xffffffff,0xff2774ed,0xffeb2991}) {
                for(boolean selection:new boolean[]{false,true}) {
                    Object frame=ctor.newInstance(base,accent,selection);
                    Object banner=bannerCtor.newInstance(base,accent,selection,true);
                    for(int wall:new int[]{Color.BLACK,Color.WHITE,Color.RED,0xff5ad1ec,0xff90099a}) {
                        b.eraseColor(wall);
                        draw.invoke(frame,canvas,360,180f,0f,1f);
                        int bg=b.getPixel(180,90);
                        check(b.getPixel(1,1)==wall);
                        backdrop.setColor(wall);
                        drawBanner.invoke(banner,canvas,backdrop,360,0f,180f,1f);
                        int bannerBg=b.getPixel(330,90);
                        for(int color:colors) {
                            int bannerLabel=(int)ink.invoke(banner,color);
                            double b1=Color.luminance(bannerLabel)+.05,b2=Color.luminance(bannerBg)+.05;
                            bannerWorst=Math.min(bannerWorst,Math.max(b1,b2)/Math.min(b1,b2));
                            int label=(int)ink.invoke(frame,color);
                            double l1=Color.luminance(label)+.05,l2=Color.luminance(bg)+.05;
                            worst=Math.min(worst,Math.max(l1,l2)/Math.min(l1,l2));
                            count++;
                        }
                    }
                }
            }
        }
        b.recycle();
        result.putString("row-colors",String.format(java.util.Locale.US,"%d samples, normal/selected, black/white and color backgrounds, min %.3f:1",count,worst));
        result.putString("banner-colors",String.format(java.util.Locale.US,"%d samples, normal/selected, 5 image colors, min %.3f:1",count,bannerWorst));
        check(worst>=4.5 && bannerWorst>=4.5);
    }
    private void testRowView() throws Exception {
        step="row-states";
        Class<?> ctx=android.content.Context.class, dialogsType=type("org.telegram.ui.DialogsActivity");
        Object dialogs=field(header(),"hostFragment");
        Class<?> model=type("org.telegram.ui.Cells.DialogCell$CustomDialog");
        Class<?> cell=type("org.telegram.ui.Cells.DialogCell"), glass=type(ROOT+"MawGlass");
        Class<?> config=type(ROOT+"MawConfig"), surface=type(ROOT+"MawDialogSurface");
        Method current=surface.getMethod("current",type("org.telegram.ui.ActionBar.Theme$ResourcesProvider"),boolean.class);
        Method refresh=glass.getMethod("refreshFastCache");
        Method toggle=config.getMethod("setBool",String.class,boolean.class);
        Method put=config.getMethod("setInt",String.class,int.class);
        String bg="maw_studio_bg_style", unified="maw_glass_unified_bg";
        int studio=(int)config.getMethod("intValue",String.class).invoke(null,bg);
        boolean shared=(boolean)config.getMethod("boolValue",String.class).invoke(null,unified);
        try {
            toggle.invoke(null,unified,false);
            put.invoke(null,bg,0);
            refresh.invoke(null);
            check(current.invoke(null,null,false)==null);
            toggle.invoke(null,unified,true);refresh.invoke(null);
            check(current.invoke(null,null,false)!=null);
            toggle.invoke(null,unified,false);refresh.invoke(null);
            put.invoke(null,bg,1);refresh.invoke(null);
            check(current.invoke(null,null,false)==null);
            toggle.invoke(null,unified,true);refresh.invoke(null);
            check(current.invoke(null,null,false)!=null);
            Class<?> provider=type("org.telegram.ui.ActionBar.Theme$ResourcesProvider");
            Class<?> theme=type("org.telegram.ui.ActionBar.Theme");
            int account=type("org.telegram.messenger.UserConfig").getField("selectedAccount").getInt(null);
            Method defaultColor=theme.getMethod("getDefaultColor",int.class);
            Object light=java.lang.reflect.Proxy.newProxyInstance(provider.getClassLoader(),new Class<?>[]{provider},(proxy,m,a)->{
                if(m.getReturnType()==int.class && a!=null && a[0] instanceof Integer) return defaultColor.invoke(null,a[0]);
                if(m.getReturnType()==boolean.class) return false;
                if(m.getName().equals("getPaint")) return theme.getMethod("getThemePaint",String.class).invoke(null,a[0]);
                if(m.getName().equals("hashCode")) return System.identityHashCode(proxy);
                return null;
            });
            ViewGroup decor=(ViewGroup)activity.getWindow().getDecorView();
            for(int themeIndex=0;themeIndex<3;themeIndex++) {
            int width=dp(385), height=dp(350);
            Bitmap image=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(image);
            Paint bgPaint=new Paint();
            bgPaint.setShader(new LinearGradient(0,0,width,height,new int[]{0xff060735,0xff409dcb,0xfff7c99b,0xffe55798,0xff100c2d},null,Shader.TileMode.CLAMP));
            canvas.drawRect(0,0,width,height,bgPaint);
            if (themeIndex!=0) {
                check(studioFrame!=null && !studioFrame.isRecycled());
                canvas.drawBitmap(studioFrame,null,new Rect(0,-height/2,width,width*480/216-height/2),new Paint(Paint.FILTER_BITMAP_FLAG));
            }
            int y=dp(5);
            for(int i=0;i<4;i++) {
                step="row "+i;
                View v=(View)cell.getConstructor(dialogsType,ctx,boolean.class,boolean.class,int.class,provider)
                        .newInstance(dialogs,activity,false,i==1,account,themeIndex==2?light:null);
                decor.addView(v,new ViewGroup.LayoutParams(width,dp(72)));
                try {
                Object item=model.getConstructor().newInstance();
                assign(item,"id",990000+i);
                assign(item,"name",new String[]{"Путешествия","Оформление","Музыка","Избранное"}[i]);
                assign(item,"message",new String[]{"Встретимся у набережной","Светлая и тёмная темы","Список на выходные","Заметки и идеи"}[i]);
                assign(item,"date",(int)(System.currentTimeMillis()/1000)-i*360);
                assign(item,"unread_count",i==0?1:i==1?24:0);
                assign(item,"muted",i==1);
                cell.getMethod("setDialog",model).invoke(v,item);
                layout(v,width,dp(72));
                call(v,"buildLayout");
                if(i==2) cell.getMethod("setDialogSelected",boolean.class).invoke(v,true);
                if(i==3) v.setTranslationX(-dp(68));
                check(v.getHeight()>0 && field(v,"nameLayout")!=null && field(v,"messageLayout")!=null);
                int border=image.getPixel(1,y+1), center=image.getPixel(dp(170),y+dp(8));
                canvas.save();
                canvas.translate(0,y);
                v.draw(canvas);
                canvas.restore();
                if(i<3) check(image.getPixel(1,y+1)==border && image.getPixel(dp(170),y+dp(8))!=center);
                if(i==3) v.setTranslationX(0);
                y+=v.getHeight();
                } finally {decor.removeView(v);}
            }
            save(Bitmap.createBitmap(image,0,0,width,Math.min(y+dp(5),height)),new String[]{"rows","rows-studio","rows-light"}[themeIndex]);
            image.recycle();
            }
            studioFrame.recycle();
            studioFrame=null;
            result.putString("row-view","synthetic DialogCell with default and light resources, Studio GLES2 and multicolor backgrounds, unread 1/24, three lines, selection, swipe, disabled on plain surface");
        } finally {
            put.invoke(null,bg,studio);toggle.invoke(null,unified,shared);refresh.invoke(null);
        }
    }
    private void testForum() throws Exception {
        int account=type("org.telegram.messenger.UserConfig").getField("selectedAccount").getInt(null);
        Object controller=type("org.telegram.messenger.MessagesController").getMethod("getInstance",int.class).invoke(null,account);
        Object topics=controller.getClass().getMethod("getTopicsController").invoke(controller);
        Object cache=field(topics,"topicsByChatId");
        Class<?> chatType=type("org.telegram.tgnet.TLRPC$Chat");
        Object chat=type("org.telegram.tgnet.TLRPC$TL_channel").getConstructor().newInstance();
        long id=9000000101L;
        Object loading=field(topics,"topicsIsLoading");
        Object chats=field(controller,"chats");
        check(!((java.util.Map<?, ?>) chats).containsKey(id));
        loading.getClass().getMethod("put",long.class,int.class).invoke(loading,id,1);
        chatType.getField("id").setLong(chat,id);
        chatType.getField("title").set(chat,"Forum preview");
        chatType.getField("megagroup").setBoolean(chat,true);
        chatType.getField("forum").setBoolean(chat,true);
        controller.getClass().getMethod("putChat",chatType,boolean.class).invoke(controller,chat,false);
        Class<?> topicType=type("org.telegram.tgnet.TLRPC$TL_forumTopic");
        ArrayList<Object> list=new ArrayList<>();
        for(int i=1;i<=4;i++) {
            Object topic=topicType.getConstructor().newInstance();
            topicType.getField("id").setInt(topic,i);
            topicType.getField("title").set(topic,new String[]{"General","Notes","Questions","Updates"}[i-1]);
            topicType.getField("icon_color").setInt(topic,0xff6c93ea);
            Object msg=type("org.telegram.tgnet.TLRPC$TL_message").getConstructor().newInstance();
            Object peer=type("org.telegram.tgnet.TLRPC$TL_peerChannel").getConstructor().newInstance();
            assign(peer,"channel_id",id);
            assign(msg,"peer_id",peer); assign(msg,"from_id",peer);
            assign(msg,"id",i+5); assign(msg,"dialog_id",-id);
            assign(msg,"date",(int)(System.currentTimeMillis()/1000)-i*300);
            assign(msg,"message",new String[]{"Welcome","Ideas","Help","New version"}[i-1]);
            assign(topic,"topMessage",msg);
            assign(topic,"top_message",i+5);
            assign(topic,"from_id",peer);
            list.add(topic);
        }
        cache.getClass().getMethod("put",long.class,Object.class).invoke(cache,id,list);
        Bundle args=new Bundle();args.putLong("chat_id",id);
        Class<?> base=type("org.telegram.ui.ActionBar.BaseFragment");
        Class<?> navClass=type("org.telegram.ui.ActionBar.INavigationLayout");
        Object nav=type("org.telegram.ui.LaunchActivity").getMethod("getActionBarLayout").invoke(activity);
        Class<?> screen=type("org.telegram.ui.TopicsFragment");
        Object host=screen.getConstructor(Bundle.class).newInstance(args);
        screen.getMethod("setParentLayout",navClass).invoke(host,nav);
        View root=(View)screen.getMethod("createView",android.content.Context.class).invoke(host,activity);
        Method update=screen.getDeclaredMethod("updateTopicsList",boolean.class,boolean.class);update.setAccessible(true);
        update.invoke(host,false,false);
        ViewGroup decor=(ViewGroup)activity.getWindow().getDecorView();
        decor.addView(root,new ViewGroup.LayoutParams(decor.getWidth(),decor.getHeight()));
        try {
            int w=View.MeasureSpec.makeMeasureSpec(decor.getWidth(),View.MeasureSpec.EXACTLY);
            int h=View.MeasureSpec.makeMeasureSpec(decor.getHeight(),View.MeasureSpec.EXACTLY);
            root.measure(w,h);root.layout(0,0,decor.getWidth(),decor.getHeight());
            View bar=(View)screen.getMethod("getActionBar").invoke(host);
            ViewGroup rows=(ViewGroup)field(host,"recyclerListView");
            check(rows.getChildCount()>0);
            float first=rows.getY()+rows.getChildAt(0).getY();
            check(first>=bar.getBottom()-1);
            result.putString("forum-list","synthetic forum, first topic below action bar");
            Bitmap b=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
            root.draw(new Canvas(b));
            try(java.io.FileOutputStream f=new java.io.FileOutputStream(new java.io.File(getTargetContext().getExternalFilesDir(null),"maw-forum.png"))) {
                b.compress(Bitmap.CompressFormat.PNG,100,f);
            }
            b.recycle();
            testHeader(host);
            testChatPanels(args,account,id);
        } finally {
            decor.removeView(root);
            screen.getMethod("onFragmentDestroy").invoke(host);
            cache.getClass().getMethod("remove",long.class).invoke(cache,id);
            loading.getClass().getMethod("delete",long.class).invoke(loading,id);
            ((java.util.Map<?, ?>) chats).remove(id);
        }
    }
    private void testRegistry() throws Exception {
        step="settings-index";
        Class<?> links=type(ROOT+"MawSetupLinks");
        Method normalize=links.getMethod("normalize",String.class);
        Class<?> registry=type("com.exteragram.messenger.preferences.utils.SettingsRegistry");
        Object holder=registry.getMethod("getInstance").invoke(null);
        call(holder,"createEntriesIfNeeded");
        java.util.Map<?,?> entries=(java.util.Map<?,?>)field(holder,"preparedEntries");
        java.util.Map<?,?> aliases=(java.util.Map<?,?>)field(holder,"entriesStringAlias");
        Class<?> item=type("org.telegram.ui.Components.UItem");
        Method get=registry.getMethod("getFirstSettingLink",Class.class,item);
        java.util.TreeSet<String> routes=new java.util.TreeSet<>();
        final String base="https://t.me/MawGram-Android/setup/";
        for(Object e:entries.values()) {
            Class<?> screen=(Class<?>)field(e,"fragmentClass");
            int id=(int)field(e,"itemId");
            Object row=item.getConstructor(int.class).newInstance(1);
            assign(row,"id",id);
            String route=(String)get.invoke(holder,screen,row);
            step="registered row "+screen.getSimpleName()+" id "+id;
            check(route!=null && route.startsWith(base+"setting/"));
            String key=route.substring(base.length());
            check(key.equals(normalize.invoke(null,key)) && routes.add(key));
            String alias=key.substring("setting/".length());
            Object target=aliases.get(alias);
            if(target!=null) check(screen==field(target,"fragmentClass") && id==(int)field(target,"itemId"));
            else check(alias.equals("row-"+screen.getSimpleName()+"-"+id));
        }
        check(routes.size()>30);
        step="settings search links";
        Class<?> adapterType=type("org.telegram.ui.ProfileActivity$SearchAdapter");
        Object last=type("org.telegram.ui.LaunchActivity").getMethod("getLastFragment").invoke(null);
        Object adapter=adapterType.getConstructor(type("org.telegram.ui.ActionBar.BaseFragment"),android.content.Context.class).newInstance(last,activity);
        Object[] searchItems=(Object[])registry.getMethod("getSearchResults",adapterType).invoke(holder,adapter);
        java.util.TreeSet<String> searchPaths=new java.util.TreeSet<>();
        for(Object entry:searchItems) {
            String url=(String)field(entry,"link");
            check(url!=null && url.startsWith(base) && searchPaths.add(url.substring(base.length())));
        }
        check(routes.equals(searchPaths));
        int extra=0;
        for(Object entry:(Object[])field(adapter,"searchArray")) {
            String url=(String)field(entry,"link");
            if(url!=null && url.startsWith(base+"telegram/")) {
                String path=url.substring(base.length());
                check(path.equals(normalize.invoke(null,path)));
                extra++;
            }
        }
        check(extra>=35);
        result.putString("search-index",routes.size()+" searchable settings with exact URL match, "+extra+" additional nested search results");
        result.putString("registry",routes.size()+" indexed settings verified, each maps back to the matching screen and item");
        result.putString("registry-routes",String.join(" ",routes));
        routes.clear();
        for(int id=-1;id<=27;id++) {
            String url=(String)links.getMethod("settingsUrl",int.class).invoke(null,id);
            if(id==0 || id==4 || id==14) {check(url==null);continue;}
            check(url!=null && url.startsWith(base));
            String key=url.substring(base.length());
            check(key.equals(normalize.invoke(null,key)) && routes.add(key));
        }
        result.putString("telegram",routes.size()+" top-level settings URLs");
        result.putString("telegram-routes",String.join(" ",routes));
        Method match=links.getMethod("matchPath",java.util.List.class);
        for(String conditional:new String[]{"setting/row-OtherPreferencesActivity-8","setting/row-OtherPreferencesActivity-9","telegram/emoji/show-more"}) {
            check(conditional.equals(normalize.invoke(null,conditional)));
            check(conditional.equals(match.invoke(null,java.util.Arrays.asList(("MawGram-Android/setup/"+conditional).split("/")))));
        }
        result.putString("conditional","3 conditional paths accepted by normalize and matchPath, rows depend on optional data");
    }
    private void testNativeSettings() throws Exception {
        Class<?> destinations=type(ROOT+"MawNativeSettings"), links=type(ROOT+"MawSetupLinks");
        Method normalize=links.getMethod("normalize",String.class);
        Method match=links.getMethod("matchPath",java.util.List.class);
        Class<?> parent=type("org.telegram.ui.ActionBar.INavigationLayout");
        Method count=type("androidx.recyclerview.widget.RecyclerView$Adapter").getMethod("getItemCount");
        java.util.TreeSet<String> all=new java.util.TreeSet<>();
        String urlBase="https://t.me/MawGram-Android/setup/";
        Object[] pages=destinations.getEnumConstants();
        int[] present={0};
        for (Object page:pages) {
            String name=(String)field(page,"section");
            String key=name.equals("power")?"chat-topics":"vibrate";
            step="native "+name;
            ui(() -> {
                org.telegram.messenger.UserConfig config=org.telegram.messenger.UserConfig.getInstance(org.telegram.messenger.UserConfig.selectedAccount);
                check(!config.isClientActivated());
                if (name.equals("account")) {
                    org.telegram.tgnet.TLRPC.TL_user synthetic=new org.telegram.tgnet.TLRPC.TL_user();
                    synthetic.id=89999101L;
                    synthetic.first_name="Саша";
                    synthetic.self=true;
                    synthetic.phone="";
                    assign(config,"currentUser",synthetic);
                }
                try {
                Object nav=type("org.telegram.ui.LaunchActivity").getMethod("getActionBarLayout").invoke(activity);
                Object host=destinations.getMethod("open",String.class).invoke(page,key);
                Class<?> screen=host.getClass();
                check(key.equals(destinations.getMethod("target",type("org.telegram.ui.ActionBar.BaseFragment")).invoke(null,host)));
                screen.getMethod("setParentLayout",parent).invoke(host,nav);
                check((boolean)call(host,"onFragmentCreate"));
                try {
                    screen.getMethod("createView",android.content.Context.class).invoke(host,activity);
                    Object list=field(host,name.startsWith("gallery-")?"recyclerListView":"listView");
                    Object binding;
                    try { binding=field(host,"settingLinks"); }
                    catch(NoSuchFieldException e) { binding=field(list,"onItemLongClickListener"); }
                    check(binding!=null);
                    check("".equals(destinations.getMethod("target",type("org.telegram.ui.ActionBar.BaseFragment")).invoke(null,host)));
                    if (name.equals("power")) {
                        boolean[] expanded=(boolean[])field(host,"expanded");
                        check(expanded[2]);
                        java.util.Arrays.fill(expanded,true);
                        call(host,"updateItems");
                    }
                    Object rows=call(binding,"rows");
                    Method indexOf=rows.getClass().getDeclaredMethod("indexOf",String.class);
                    indexOf.setAccessible(true);
                    android.util.SparseArray<?> keys=(android.util.SparseArray<?>)field(rows,"keys");
                    int length=(int)count.invoke(call(list,"getAdapter"));
                    if (keys.size()>0) present[0]++;
                    else check(name.equals("websites") || name.equals("masks"));
                    for(int i=0;i<keys.size();i++) {
                        String label=(String)keys.valueAt(i);
                        int index=keys.keyAt(i);
                        String path="telegram/"+name+"/"+label;
                        step="native "+path+" "+index+" of "+length;
                        check(index>=0 && index<length && index==(int)indexOf.invoke(rows,label));
                        check(all.add(path));
                        check((urlBase+path).equals(destinations.getMethod("url",String.class).invoke(page,label)));
                        check(page==destinations.getMethod("find",String.class).invoke(null,name));
                        check(path.equals(normalize.invoke(null,path)));
                        check(path.equals(match.invoke(null,java.util.Arrays.asList("MawGram-Android","setup","telegram",name,label))));
                    }
                } finally {
                    // Never let an off-screen, read-only profile test submit a form on destruction.
                    if (name.equals("account")) assign(host,"wasSaved",true);
                    call(host,"onFragmentDestroy");
                    call(host,"clearViews");
                }
                } finally {
                    if (name.equals("account")) assign(config,"currentUser",null);
                }
            });
        }
        step="native paths";
        for (String path:new String[]{"alerts/repeat","alerts-private/vibrate","alerts-groups/sound",
                "power/chat-topics","power/emoji-keyboard","data/calls","chats/send-enter","account/username",
                "storage/groups","gallery-groups/photos","stickers/quick-reaction","proxy/add","header/icon"}) {
            step="required path "+path;
            check(all.contains("telegram/"+path));
        }
        check(all.size()>=150);
        result.putString("native-index",all.size()+" unique canonical links, "+present[0]+" populated sections, "+pages.length+" factories tested");
        StringBuilder chunk=new StringBuilder();
        int n=0;
        for(String path:all) {
            if (chunk.length()>3200) {
                result.putString("native-"+n+++"-routes",chunk.toString());
                chunk.setLength(0);
            }
            if (chunk.length()!=0) chunk.append(' ');
            chunk.append(path);
        }
        if (chunk.length()>0) result.putString("native-"+n+"-routes",chunk.toString());
    }
    private void testLinks() throws Exception {
        Class<?> links=type(ROOT+"MawSetupLinks");
        Method normalize=links.getMethod("normalize",String.class);
        for(String key:new String[]{"presets","input/margy_markup","navigation/maw_rail_header","network/battery","setting/aiTemperature","transfer/restore","telegram/alerts/repeat","telegram/power/chat-topics"})
            check(key.equals(normalize.invoke(null,key)));
        for(String key:new String[]{"x","bad/glass","updates/a/b","network/..","main/https:","telegram/bad/fake","telegram/chats/..","telegram/chats/%2f","telegram/chats/send-enter/extra"}) check(normalize.invoke(null,key)==null);
        Method color=type("org.telegram.ui.Cells.DialogCell").getMethod("counterInk",int.class);
        for(int r=0;r<=255;r+=17) for(int g=0;g<=255;g+=17) for(int b=0;b<=255;b+=17) {
            int fill=Color.rgb(r,g,b);
            int ink=(int)color.invoke(null,fill);
            double l=Color.luminance(fill)+.05;
            check((ink==Color.WHITE ? 1.05/l : l/.05)>=4.5);
        }
        result.putString("settings","9 valid and 9 invalid paths, 4096 badge colors >= 4.5:1");
    }
    private void testStyles() throws Exception {
        Class<?> glass=type(ROOT+"MawGlass"), config=type(ROOT+"MawConfig");
        Method mode=glass.getMethod("currentStyleMode"), set=glass.getMethod("setStyleMode",int.class);
        Method get=config.getMethod("boolValue",String.class), put=config.getMethod("setBool",String.class,boolean.class);
        String[] prefs={"maw_glass","maw_base_md3","md3","md3_rounded_selection","md3_floating_field","md3_expressive"};
        boolean[] values=new boolean[prefs.length];
        for(int j=0;j<prefs.length;j++) values[j]=(boolean)get.invoke(null,prefs[j]);
        int initial=(int)mode.invoke(null);
        try {
            ui(() -> {
                set.invoke(null,4);
                step="retired mode maps to Glass + MD3E";
                check((int)mode.invoke(null)==0);
            });
            for(int i=0;i<4;i++) {
                final int index=(initial+i+1)%4;
                ui(() -> {
                    set.invoke(null,index);
                    check((int)mode.invoke(null)==index);
                    boolean expressive=(boolean)glass.getMethod("expressivePanels").invoke(null);
                    check(expressive==(index<=1));
                    if (index==0) {
                        testControls();
                        testRowView();
                    }
                    if(index==1) {
                        String bg="maw_studio_bg_style";
                        int studio=(int)config.getMethod("intValue",String.class).invoke(null,bg);
                        Method value=config.getMethod("setInt",String.class,int.class);
                        Method row=type(ROOT+"MawDialogSurface").getMethod("current",type("org.telegram.ui.ActionBar.Theme$ResourcesProvider"),boolean.class);
                        try {
                            value.invoke(null,bg,0);check(row.invoke(null,null,false)==null);
                            for(int wallpaper=1;wallpaper<=6;wallpaper++) {
                                value.invoke(null,bg,wallpaper);check(row.invoke(null,null,false)!=null);
                            }
                            result.putString("studio-rows","6/6 Studio styles enabled in MD3E, off on plain surface");
                        } finally {value.invoke(null,bg,studio);}
                    }
                    int tint=(int)glass.getMethod("accentSurfaceColor",boolean.class).invoke(null,true);
                    check((tint==0)==(index==3));
                    result.putString("mode"+index,"dark chrome #"+Integer.toHexString(tint));
                });
                SystemClock.sleep(550);
            }
        } finally {
            ui(() -> {
                set.invoke(null,initial);
                for(int j=0;j<prefs.length;j++) if((boolean)get.invoke(null,prefs[j])!=values[j]) put.invoke(null,prefs[j],values[j]);
                glass.getMethod("syncMd3Palette").invoke(null);
            });
        }
    }
    private void testDefaults() throws Exception {
        Class<?> config=type(ROOT+"MawConfig");
        check((boolean)config.getMethod("smartCacheEnabled").invoke(null));
        check((int)config.getMethod("smartCacheLimitMb").invoke(null)==1024);
        check((int)config.getMethod("smartCacheDays").invoke(null)==3);
        Method set = config.getMethod("setInt",String.class,int.class);
        try {
            for (int limit : new int[]{512,1024,2048,4096,-1}) {
                set.invoke(null,"maw_smart_cache_limit_mb",limit);
                check((int)config.getMethod("smartCacheLimitMb").invoke(null)==(limit<0?1024:limit));
            }
            for (int days : new int[]{1,3,7,0}) {
                set.invoke(null,"maw_smart_cache_days",days);
                check((int)config.getMethod("smartCacheDays").invoke(null)==(days==0?3:days));
            }
        } finally {
            set.invoke(null,"maw_smart_cache_limit_mb",1024);
            set.invoke(null,"maw_smart_cache_days",3);
        }
        Method normalize=type(ROOT+"MawSetupLinks").getMethod("normalize",String.class);
        check("optimization/MawPerformance".equals(normalize.invoke(null,"network/MawPerformance")));
        result.putString("options","enabled, 1024 MiB, 3 days. All disk limits and durations, invalid preferences and previous performance URL checked");
    }

    private View locateSticker(View v,String label) {
        if (v instanceof android.widget.ImageView && label.contentEquals(String.valueOf(v.getContentDescription()))) return v;
        if (v instanceof ViewGroup) {
            ViewGroup parent=(ViewGroup)v;
            for(int i=0;i<parent.getChildCount();i++) {
                View r=locateSticker(parent.getChildAt(i),label);
                if(r!=null) return r;
            }
        }
        return null;
    }

    private void testUpdateSticker() throws Exception {
        step="update status";
        Class<?> update=type(ROOT+"MawUpdater"), model=type(ROOT+"MawUpdater$ReleaseInfo");
        java.lang.reflect.Constructor<?> ctor=model.getConstructor(String.class,String.class,String.class,String.class,String.class,boolean.class,boolean.class);
        Method show=update.getDeclaredMethod("showCurrentVersion",Activity.class,model,boolean.class);
        show.setAccessible(true);
        Object updater=update.getField("INSTANCE").get(null);
        String label=org.telegram.messenger.LocaleController.getString(activity.getResources().getIdentifier("MawUpdateDog","string",activity.getPackageName()));
        String tag=(String)update.getMethod("currentTag").invoke(null);
        Method newer=update.getDeclaredMethod("isNewerThanInstalled",String.class,String.class);
        newer.setAccessible(true);
        check(!tag.isEmpty() && !(boolean)newer.invoke(updater,tag,""));
        check((boolean)newer.invoke(updater,"v9999.0.0",""));
        for(int variant=0;variant<4;variant++) {
            final int index=variant;
            step="sticker "+variant;
            String remote=index==0?"v9999.0.0":tag;
            String notes=index==3?String.join("\n",java.util.Collections.nCopies(60,"Дополнительная строка описания.")):
                    index==2?"Улучшена работа с кэшем и баннерами.":"";
            Object release=ctor.newInstance(remote,notes,null,null,null,false,newer.invoke(updater,remote,""));
            View[] tapped={null};int[] windowCount={0};
            ui(()->show.invoke(updater,activity,release,index!=1));
            SystemClock.sleep(650);
            ui(()->{
                int count=0;
                for(View window:android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                    View sticker=locateSticker(window,label);
                    if(sticker==null) continue;
                    count++;
                    android.widget.ImageView image=(android.widget.ImageView)sticker;
                    check(image.isShown() && image.getHeight()>0 && image.getWidth()>0);
                    check(image.getScaleType()==android.widget.ImageView.ScaleType.FIT_CENTER);
                    check(image.getDrawable().getIntrinsicWidth()==512 && image.getDrawable().getIntrinsicHeight()==512);
                    ViewGroup parent=(ViewGroup)sticker.getParent();
                    int pos=parent.indexOfChild(sticker);
                    check(pos>0 && parent.getChildAt(pos-1).getBottom()<=sticker.getTop());
                    android.widget.TextView text=(android.widget.TextView)parent.getChildAt(pos-1);
                    check(index==1?text.getText().toString().contains(tag):text.getText().toString().equals(notes));
                    if(index==3) {
                        View scroll=(View)parent.getParent();
                        check(scroll.canScrollVertically(1));
                        scroll.scrollTo(0,parent.getHeight());
                        check(scroll.getScrollY()>0);
                    }
                    Rect visibleSticker=new Rect();
                    check(sticker.getLocalVisibleRect(visibleSticker) && visibleSticker.height()==sticker.getHeight());
                    Bitmap screenshot=Bitmap.createBitmap(window.getWidth(),window.getHeight(),Bitmap.Config.ARGB_8888);
                    Canvas canvas=new Canvas(screenshot);
                    canvas.drawColor(0xffe1e6f0);
                    window.draw(canvas);
                    save(screenshot,"update-"+index);
                    View close=window.findViewWithTag(android.app.Dialog.BUTTON_POSITIVE);
                    if(index==2 || index==3) {
                        windowCount[0]=android.view.inspector.WindowInspector.getGlobalWindowViews().size();
                        check(sticker.isClickable() && sticker.performClick());
                        tapped[0]=sticker;
                    } else check(close!=null && close.performClick());
                }
                if(count!=(index==0?0:1)) throw new AssertionError("unexpected update dialog count "+count+" label "+label);
            });
            if(tapped[0]!=null) {
                checkDogSound("changelog-"+index,tapped[0],windowCount[0],false);
                ui(()->{
                    View close=tapped[0].getRootView().findViewWithTag(android.app.Dialog.BUTTON_POSITIVE);
                    check(close!=null && close.performClick());
                });
            }
            SystemClock.sleep(350);
        }
        result.putString("updater","512x512 WebP below status and release notes for installed tag "+tag+", FIT_CENTER. A newer release has no sticker. Long release notes scroll to reveal the complete dog");
    }

    private void testMemory() throws Exception {
        step="memory";
        Class<?> loader=type("org.telegram.messenger.ImageLoader");
        Object cache=loader.getMethod("getInstance").invoke(null);
        Method insert=loader.getMethod("putImageToCache",android.graphics.drawable.BitmapDrawable.class,String.class,boolean.class);
        Method exists=loader.getMethod("isInMemCache",String.class,boolean.class);
        Method count=loader.getMethod("incrementUseCount",String.class);
        Method release=loader.getMethod("decrementUseCount",String.class);
        Method remove=loader.getMethod("removeImage",String.class);
        final String active="qa-active@1_1", spare="qa-spare@1_1", unused="qa-cold@1_1";
        Bitmap[] bitmaps=new Bitmap[3];
        ui(()->{
            int i=0;
            for(String key:new String[]{active,spare,unused}) {
                Bitmap bitmap=Bitmap.createBitmap(80,80,Bitmap.Config.ARGB_8888);
                bitmaps[i++]=bitmap;
                insert.invoke(cache,new android.graphics.drawable.BitmapDrawable(activity.getResources(),bitmap),key,key==unused);
                check((boolean)exists.invoke(cache,key,false));
            }
            count.invoke(cache,active);
            type(ROOT+"MawMemoryCache").getMethod("onTrimMemory",int.class).invoke(null,15);
        });
        SystemClock.sleep(1400);
        ui(()->{
            check((boolean)exists.invoke(cache,active,false));
            check(!(boolean)exists.invoke(cache,spare,false) && !(boolean)exists.invoke(cache,unused,false));
            check(!bitmaps[0].isRecycled() && !bitmaps[1].isRecycled() && !bitmaps[2].isRecycled());
            release.invoke(cache,active);
            type(ROOT+"MawMemoryCache").getMethod("onLowMemory").invoke(null);
        });
        SystemClock.sleep(900);
        ui(()->{
            check(!(boolean)exists.invoke(cache,active,false));
            for(String key:new String[]{active,spare,unused}) remove.invoke(cache,key);
            type(ROOT+"MawMemoryCache").getMethod("onForeground").invoke(null);
        });
        result.putString("memory","critical RAM callback evicted unused full and small images only. Live reference survived, then evicted after release. No premature Bitmap.recycle");
    }

    private void testBanner() throws Exception {
        step="banner fixture";
        Class<?> config=type(ROOT+"MawConfig"), userConfig=type("org.telegram.messenger.UserConfig");
        int account=userConfig.getField("selectedAccount").getInt(null);
        Object accountData=userConfig.getMethod("getInstance",int.class).invoke(null,account);
        // Synthetic accounts are only installed in memory on a clean, offline emulator.
        check(field(accountData,"currentUser")==null);
        Class<?> users=type("org.telegram.tgnet.TLRPC$TL_user");
        Object owner=users.getConstructor().newInstance(), member=users.getConstructor().newInstance();
        long self=89999101L,peer=89999102L;
        assign(owner,"id",self);assign(owner,"first_name","Test");
        assign(member,"id",peer);assign(member,"first_name","Саша");
        final Class<?> glass=type(ROOT+"MawGlass");
        final int previous=(int)glass.getMethod("currentStyleMode").invoke(null);
        Class<?> row=type(ROOT+"MawRowBanner"), profile=type(ROOT+"MawProfileBanner");
        Method path=profile.getDeclaredMethod("directory",int.class,long.class); path.setAccessible(true);
        java.io.File dir=(java.io.File)path.invoke(null,account,self);
        check(dir.mkdir());
        java.io.File file=new java.io.File(dir,peer+".jpg");
        Bitmap photo=Bitmap.createBitmap(768,512,Bitmap.Config.ARGB_8888);
        Canvas gc=new Canvas(photo);
        gc.drawColor(Color.RED);
        Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0,0,768,0,new int[]{0xff0d1a71,0xff00a4c1,0xffffcd83,0xfffc5181,0xff601090},null,Shader.TileMode.CLAMP));
        gc.drawRect(0,120,768,392,p);
        p.setShader(null);
        p.setColor(0xfffdf3d0);gc.drawCircle(569,237,43,p);
        for (int i=0;i<3;i++) {
            Path ridge=new Path();
            ridge.moveTo(0,310);
            for(int x=0;x<=768;x+=24) ridge.lineTo(x, (float)(270+i*28+Math.sin(x*.016+i)*20+Math.cos(x*.036+i)*10));
            ridge.lineTo(768,392);ridge.lineTo(0,392);ridge.close();
            p.setColor(new int[]{0xff746aa6,0xff463e88,0xff251f67}[i]);gc.drawPath(ridge,p);
        }
        try(java.io.FileOutputStream out=new java.io.FileOutputStream(file)) {
            check(photo.compress(Bitmap.CompressFormat.JPEG,95,out));
        }
        photo.recycle();
        Object[] banners=new Object[3];
        View[] views=new View[3];
        int width=dp(360);
        ViewGroup decor=(ViewGroup)activity.getWindow().getDecorView();
        Class<?> userCell=type("org.telegram.ui.Cells.UserCell"), manage=type("org.telegram.ui.Cells.ManageChatUserCell");
        Class<?> cell=type("org.telegram.ui.Cells.DialogCell"), dialogsType=type("org.telegram.ui.DialogsActivity");
        Class<?> ctx=android.content.Context.class;
        try {
            ui(()->{
                assign(accountData,"currentUser",owner);
                check((boolean)profile.getMethod("enabled").invoke(null));
                Object host=dialogsType.getConstructor(Bundle.class).newInstance(new Bundle());
                views[0]=(View)cell.getConstructor(dialogsType,ctx,boolean.class,boolean.class).newInstance(host,activity,false,false);
                views[1]=(View)userCell.getConstructor(ctx,int.class,int.class,boolean.class).newInstance(activity,0,0,false);
                views[2]=(View)manage.getConstructor(ctx,int.class,int.class,boolean.class).newInstance(activity,0,0,false);
                for (int i=0;i<views.length;i++) {
                    View view=views[i];
                    decor.addView(view,new ViewGroup.LayoutParams(width,dp(i==0?72:64)));
                    if (i==0) {
                        Class<?> model=type("org.telegram.ui.Cells.DialogCell$CustomDialog");
                        Object custom=model.getConstructor().newInstance();
                        assign(custom,"id",89999102);
                        assign(custom,"name","Саша");
                        assign(custom,"message","Встретимся на набережной");
                        assign(custom,"date",(int)(System.currentTimeMillis()/1000)-180);
                        assign(custom,"unread_count",3);
                        cell.getMethod("setDialog",model).invoke(view,custom);
                        layout(view,width,dp(72));
                        call(view,"buildLayout");
                        Method bind=cell.getDeclaredMethod("bindBanner",long.class);bind.setAccessible(true);bind.invoke(view,peer);
                        banners[i]=field(view,"mawBanner");
                    } else {
                        view.getClass().getMethod("setMemberBanners",int.class,boolean.class).invoke(view,account,true);
                        if(i==1) userCell.getMethod("setData",Object.class,CharSequence.class,CharSequence.class,int.class)
                                .invoke(view,member,"Саша","В сети",0);
                        else manage.getMethod("setData",Object.class,CharSequence.class,CharSequence.class,boolean.class)
                                .invoke(view,member,"Саша","Администратор",false);
                        layout(view,width,dp(64));
                        banners[i]=field(view,"memberBanner");
                    }
                    check((long)field(banners[i],"peer")==peer);
                    view.setVisibility(View.INVISIBLE);
                }
            });
            SystemClock.sleep(360);
            ui(()->{
                for (View view:views) {
                    view.setVisibility(View.VISIBLE);
                    view.invalidate();
                }
            });
            SystemClock.sleep(1200);
            ui(()->{
                for(int i=0;i<3;i++) {
                    step="banner loaded "+i;
                    check(field(banners[i],"image")!=null);
                }
                check(field(banners[1],"image")==field(banners[2],"image"));
                for(int mode=0;mode<4;mode++) {
                    step="banner style "+mode;
                    glass.getMethod("setStyleMode",int.class).invoke(null,mode);
                    int height=dp(12);
                    for(View view:views) height+=view.getHeight();
                    Bitmap bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
                    Canvas canvas=new Canvas(bitmap);
                    canvas.drawColor(0xffdfe2ee);
                    int y=0;
                    for(int i=0;i<3;i++) {
                        View view=views[i];
                        canvas.save();canvas.translate(0,y);
                        view.draw(canvas);canvas.restore();
                        float[] values=new float[9];
                        ((Matrix)field(banners[i],"matrix")).getValues(values);
                        Bitmap picture=(Bitmap)field(banners[i],"image");
                        check(Math.abs(values[0]-values[4])<.0001f);
                        float density=view.getResources().getDisplayMetrics().density;
                        float inset=i==0 ? 6f*density : 0f;
                        float expectedWidth=view.getWidth()-2*inset;
                        step="banner style "+mode+" row "+i+" width="+values[0]*picture.getWidth()+" expected="+expectedWidth;
                        check(Math.abs(values[0]*picture.getWidth()-expectedWidth)<.1f);
                        check(Math.abs(values[2]-inset)<.1f);
                        check(Math.abs(values[5]*2+picture.getHeight()*values[4]-view.getHeight())<1.1f);
                        int mid=y+view.getHeight()/2;
                        check((bitmap.getPixel(1,mid)==0xffdfe2ee)==(i==0));
                        check((bitmap.getPixel(view.getWidth()-2,mid)==0xffdfe2ee)==(i==0));
                        if(i==0) {
                            int center=view.getWidth()/2;
                            check(bitmap.getPixel(center,y+1)==0xffdfe2ee);
                            check(bitmap.getPixel(center,y+view.getHeight()-2)==0xffdfe2ee);
                            check(bitmap.getPixel(dp(8),mid)!=0xffdfe2ee);
                            check(bitmap.getPixel(view.getWidth()-dp(8),mid)!=0xffdfe2ee);
                            check(bitmap.getPixel(center,y+dp(5))!=0xffdfe2ee);
                            check(bitmap.getPixel(dp(8),y+dp(5))==0xffdfe2ee);
                        }
                        y+=view.getHeight()+dp(6);
                    }
                    save(bitmap,"banners-"+mode);
                }
                step="banner recycled";
                for(Object banner:banners) {
                    row.getMethod("bind",long.class).invoke(banner,0L);
                    check(field(banner,"image")==null && field(banner,"key")==null);
                }
                result.putString("banners","3 cell classes x 4 styles. Inset dialog card, full-width member rows, symmetric vertical crop, uniform scale, delayed visibility, duplicate rows and rebinding. No public requests");
            });
        } finally {
            ui(()->{
                for(View view:views) if(view!=null && view.getParent()==decor) decor.removeView(view);
                assign(accountData,"currentUser",null);
                glass.getMethod("setStyleMode",int.class).invoke(null,previous);
            });
            file.delete();dir.delete();
        }
    }
    private static final class CountFrames extends org.telegram.messenger.ImageReceiver.Decorator {
        volatile int count;
        @Override public void onDraw(Canvas canvas, org.telegram.messenger.ImageReceiver receiver) {
            if (canvas.isHardwareAccelerated()) count++;
        }
    }
    private Bitmap pixels(View view) {
        Bitmap b=Bitmap.createBitmap(view.getWidth(),view.getHeight(),Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(b));
        return b;
    }
    private int different(Bitmap a,Bitmap b,int x1,int y1,int x2,int y2) {
        int n=0;
        for (int y=y1;y<y2;y++) for(int x=x1;x<x2;x++) if (a.getPixel(x,y)!=b.getPixel(x,y)) n++;
        return n;
    }
    private void testAvatars(boolean baseline) throws Exception {
        step="avatar fixture";
        Class<?> config=type(ROOT+"MawConfig"), glass=type(ROOT+"MawGlass");
        Method shape=config.getMethod("setInt",String.class,int.class);
        Method rotate=config.getMethod("setBool",String.class,boolean.class);
        Method refresh=glass.getMethod("refreshFastCache");
        int oldShape=(int)config.getMethod("intValue",String.class).invoke(null,"maw_avatar_shape");
        boolean oldRotation=(boolean)config.getMethod("boolValue",String.class).invoke(null,"maw_avatar_rotate");
        ViewGroup decor=(ViewGroup)activity.getWindow().getDecorView();
        android.widget.FrameLayout host=new android.widget.FrameLayout(activity);
        Class<?> ctx=android.content.Context.class;
        Class<?> cell=type("org.telegram.ui.Cells.DialogCell"), dialogs=type("org.telegram.ui.DialogsActivity");
        Class<?> image=type("org.telegram.ui.Components.BackupImageView");
        View[] rows=new View[2], pin=new View[2];
        Bitmap[] ref=new Bitmap[2], snap=new Bitmap[4], next=new Bitmap[4];
        CountFrames[] counters={new CountFrames(),new CountFrames(),new CountFrames(),new CountFrames()};
        try {
            ui(()->{
                step="pinned rows";
                shape.invoke(null,"maw_avatar_shape",0);
                rotate.invoke(null,"maw_avatar_rotate",false);refresh.invoke(null);
                Class<?> chat=type("org.telegram.ui.ChatActivity");
                Bundle data=new Bundle(); data.putLong("user_id",99888771L);
                Object screen=chat.getConstructor(Bundle.class).newInstance(data);
                Object nav=type("org.telegram.ui.LaunchActivity").getMethod("getActionBarLayout").invoke(activity);
                chat.getMethod("setParentLayout",type("org.telegram.ui.ActionBar.INavigationLayout")).invoke(screen,nav);
                ViewGroup panel=(ViewGroup)type("org.telegram.ui.Components.ChatActivityTopPanelLayout").getConstructor(ctx).newInstance(activity);
                assign(screen,"topPanelLayout",panel);call(screen,"createPinnedMessageView");
                Object[] real=(Object[])field(screen,"pinnedMessageImageView");
                Object list=dialogs.getConstructor(Bundle.class).newInstance(new Bundle());
                host.setBackgroundColor(0xfffafafa);
                decor.addView(host,new ViewGroup.LayoutParams(dp(330),dp(208)));
                for(int i=0;i<2;i++) {
                    Bitmap photo=Bitmap.createBitmap(160,160,Bitmap.Config.ARGB_8888);
                    Paint p=new Paint();
                    Canvas c=new Canvas(photo);
                    p.setShader(new LinearGradient(0,0,142,130,0xffff4646,0xff244488,Shader.TileMode.CLAMP));c.drawPaint(p);
                    p.setShader(null);p.setColor(0xffffeeef);c.drawCircle(53,56,25,p);
                    pin[i]=(View)real[i]; ((ViewGroup)pin[i].getParent()).removeView(pin[i]);
                    pin[i].setVisibility(View.VISIBLE);
                    if(i==1) image.getMethod("setRoundRadius",int.class).invoke(pin[i],dp(16));
                    android.widget.FrameLayout.LayoutParams lp=new android.widget.FrameLayout.LayoutParams(dp(32),dp(32));
                    lp.topMargin=dp(159);lp.leftMargin=dp(15+i*52);
                    host.addView(pin[i],lp);
                    image.getMethod("setImageBitmap",Bitmap.class).invoke(pin[i],photo);
                    layout(pin[i],dp(32),dp(32));
                    ((org.telegram.messenger.ImageReceiver)field(pin[i],"imageReceiver")).addDecorator(counters[2+i]);
                    ref[i]=pixels(pin[i]);check(Color.alpha(ref[i].getPixel(dp(16),dp(16)))>230);
                    step="dialog row "+i;
                    rows[i]=(View)cell.getConstructor(dialogs,ctx,boolean.class,boolean.class).newInstance(list,activity,false,false);
                    lp=new android.widget.FrameLayout.LayoutParams(dp(330),dp(72));lp.topMargin=dp(i*72);
                    host.addView(rows[i],lp);
                    Class<?> model=type("org.telegram.ui.Cells.DialogCell$CustomDialog");
                    Object custom=model.getConstructor().newInstance();
                    assign(custom,"id",99888771+i);assign(custom,"name",i==0?"Анна":"Денис");
                    assign(custom,"message",i==0?"Снимок":"Аватар с инициалами");
                    assign(custom,"date",(int)(System.currentTimeMillis()/1000)-120);
                    cell.getMethod("setDialog",model).invoke(rows[i],custom);
                    layout(rows[i],dp(330),dp(72));
                    call(rows[i],"buildLayout");
                    org.telegram.messenger.ImageReceiver receiver=(org.telegram.messenger.ImageReceiver)field(rows[i],"avatarImage");
                    if(i==0) receiver.setImageBitmap(photo);
                    receiver.addDecorator(counters[i]);
                }
                shape.invoke(null,"maw_avatar_shape",4);rotate.invoke(null,"maw_avatar_rotate",true);refresh.invoke(null);
                for(View v:rows)v.invalidate();
                for(View v:pin)v.invalidate();
            });
            SystemClock.sleep(900);
            ui(()->{
                for(int i=0;i<2;i++) {snap[i]=pixels(rows[i]);snap[2+i]=pixels(pin[i]);}
                for (CountFrames c:counters) c.count=0;
            });
            long started=SystemClock.uptimeMillis();
            SystemClock.sleep(895);
            ui(()->{
                long elapsed=SystemClock.uptimeMillis()-started;
                int[] counts={counters[0].count,counters[1].count,counters[2].count,counters[3].count};
                boolean pass=true;
                StringBuilder metrics=new StringBuilder();
                for(int i=0;i<2;i++) {
                    next[i]=pixels(rows[i]);next[i+2]=pixels(pin[i]);
                    int row=different(snap[i],next[i],0,0,dp(68),snap[i].getHeight());
                    int applied=different(ref[i],snap[i+2],0,0,ref[i].getWidth(),ref[i].getHeight());
                    int moved=different(snap[i+2],next[i+2],0,0,ref[i].getWidth(),ref[i].getHeight());
                    metrics.append("row").append(i).append(" frames=").append(counts[i]).append(" pixels=").append(row)
                        .append(" pin").append(i).append(" frames=").append(counts[2+i]).append(" mask=").append(applied).append(" pixels=").append(moved).append(" ");
                    pass&=row>40 && counts[i]>=5 && counts[i]<=elapsed*.065+2 && counts[i+2]<3 && applied==0 && moved==0;
                }
                String msg=elapsed+" ms "+metrics;
                step="avatar motion "+msg;
                result.putString("avatar-motion",msg);
                Bitmap sample=Bitmap.createBitmap(dp(660),dp(192),Bitmap.Config.ARGB_8888);
                Canvas c=new Canvas(sample);c.drawColor(0xfff1eff9);
                for(int i=0;i<2;i++)for(int j=0;j<2;j++) {
                    Bitmap[] frame=j==0?snap:next;
                    c.drawBitmap(frame[i],j*dp(330),i*dp(72),null);
                    c.drawBitmap(frame[i+2],j*dp(330)+dp(15+i*52),dp(152),null);
                }
                save(sample,baseline?"avatar-before":"avatar-after");
                if(!baseline) check(pass);
                host.setVisibility(View.INVISIBLE);
            });
            SystemClock.sleep(240);
            ui(()->{
                step="hidden avatar counter";
                for(CountFrames c:counters)c.count=0;
            });
            SystemClock.sleep(290);
            ui(()->{
                for(CountFrames c:counters)check(c.count==0);
                host.setVisibility(View.VISIBLE);
            });
            SystemClock.sleep(510);
            ui(()->{
                step="resume avatar rotation";
                if(!baseline) {
                    check(counters[0].count>=4 && counters[1].count>=4);
                    type(ROOT+"MawAvatarFrames").getMethod("setBackground",boolean.class).invoke(null,true);
                }
            });
            if(!baseline) {
                SystemClock.sleep(185);
                ui(()->{for(CountFrames c:counters)c.count=0;});
                SystemClock.sleep(220);
                ui(()->{
                    step="background avatar loop";
                    for(CountFrames c:counters)check(c.count==0);
                    type(ROOT+"MawAvatarFrames").getMethod("setBackground",boolean.class).invoke(null,false);
                });
                SystemClock.sleep(390);
            }
            ui(()->{
                step="foreground avatar loop";
                if(!baseline) check(counters[0].count>=3 && counters[1].count>=3);
                for(int j=1;j<=8;j++) {
                    shape.invoke(null,"maw_avatar_shape",j);refresh.invoke(null);
                    for(int i=0;i<2;i++) {
                        Bitmap actual=pixels(pin[i]);
                        if(!baseline)check(actual.sameAs(ref[i]));
                        actual.recycle();
                    }
                }
                rotate.invoke(null,"maw_avatar_rotate",false);
                refresh.invoke(null);
            });
            SystemClock.sleep(460);
            ui(()->{for(CountFrames c:counters)c.count=0;});
            SystemClock.sleep(450);
            ui(()->{
                step="rotation disabled";
                for(CountFrames c:counters) check(c.count<=2);
                result.putString("avatar-idle","Hidden, background and disabled loops stopped. Visible rows resumed. Both pinned previews unchanged with all 8 shapes");
            });
        } finally {
            ui(()->{
                if(host.getParent()!=null) decor.removeView(host);
                shape.invoke(null,"maw_avatar_shape",oldShape);rotate.invoke(null,"maw_avatar_rotate",oldRotation);refresh.invoke(null);
            });
        }
    }
    private static final String PLUGINS="com.exteragram.messenger.plugins.";
    private Object pyBuiltins,pyGlobals,pyEngine;
    private Object attr(Object host,String method,Object... args) throws Exception {
        return type("com.chaquo.python.PyObject").getMethod("callAttr",String.class,Object[].class).invoke(host,method,args);
    }
    private Object py(String expr) throws Exception {
        return attr(pyBuiltins,"eval",expr,pyGlobals);
    }
    private Object pyAs(String expr,Class<?> cls) throws Exception {
        return type("com.chaquo.python.PyObject").getMethod("toJava",Class.class).invoke(py(expr),cls);
    }
    private void preparePluginFixture() throws Exception {
        // API 31's x86 ARM bridge aborts in ML Kit FPCR, before UI assertions.
        // Seed only this synthetic plugin's language. Production detection is unchanged.
        if (Build.VERSION.SDK_INT == 31 && Build.SUPPORTED_ABIS[0].equals("x86_64")) {
            ui(() -> {
                Object translation=type(PLUGINS+"ui.PluginSettingsTranslation")
                        .getMethod("of",String.class).invoke(null,"offline_maw_checks");
                assign(translation,"detectedLanguage","ru");
            });
            result.putString("emulator-mlkit","API31 x86 ARM bridge: synthetic plugin language seeded ru; native language detection not tested");
        }
        step="initialize embedded Python SDK on empty offline AVD";
        pyEngine=type(PLUGINS+"PythonPluginsEngine").getConstructor().newInstance();
        Object interpreter=call(pyEngine,"getPython");
        check(interpreter!=null);
        // Exercise the packaged UI modules independently. No plugin is registered or hooked.
        step="packaged SDK UI";
        java.io.File zip=new java.io.File(getTargetContext().getCodeCacheDir(),"fixture-sdk.zip");
        try(java.io.InputStream in=getTargetContext().getAssets().open("plugins_pysdk/sdk-arm64-v8a.zip")) {
            java.nio.file.Files.copy(in,zip.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        pyBuiltins=interpreter.getClass().getMethod("getModule",String.class).invoke(interpreter,"builtins");
        pyGlobals=attr(pyBuiltins,"dict");
        attr(pyGlobals,"__setitem__","asset",zip.getAbsolutePath());
        attr(pyBuiltins,"exec","import sys\nsys.path.insert(0,str(asset))\nimport _sdk_version\nfrom org.telegram.messenger import BuildVars\n_sdk_version.X.BUILD_VERSION=BuildVars.BUILD_VERSION",pyGlobals);
        step="import plugin SDK";
        attr(pyBuiltins,"exec",
            "from ui.settings import Header, Switch, Selector, Input, EditText, Text, Divider, Custom\n"+
            "from ui.alert import AlertDialogBuilder\nfrom ui.bulletin import BulletinHelper\n"+
            "from base_plugin import MenuItemData, MenuItemType\n"+
            "from org.telegram.ui.Components import UItem\n"+
            "def create_settings():\n"+
            "    return [Header('Настройки'), Switch('enabled','Диалоги',True,'Также показывать в личных сообщениях и группах'), "+
            "Selector('notify','Уведомления',1,['Никогда', 'Только при упоминании']), Input('title','Подпись','Проверка'), "+
            "EditText('comment','Комментарий','Черновик',True,80), Text('Подробности','Длинное описание настройки, которое должно помещаться целиком даже на узком экране.',icon='msg_settings'), "+
            "Divider('Внешний вид'), Custom(view=custom,link_alias='sample'), Custom(item=UItem.asCustom(fixed, 42)), "+
            "Text('Повтор'), Text('Повтор'), Divider(), Divider()]\n"+
            "def make_menu(i):\n"+
            "    m=MenuItemData(MenuItemType.MESSAGE_CONTEXT_MENU, 'Команда '+str(i+1),lambda ctx:None,subtext=('Описание' if i%2==0 else None))\n"+
            "    return dict(vars(m),menu_type=m.menu_type.value)\n",pyGlobals);
        result.putString("plugin-sdk","Chaquopy + embedded SDK. create_settings, MenuItemData, AlertDialogBuilder and BulletinHelper imported.");
    }
    private View fixtureView(String name) throws Exception {
        android.widget.TextView custom=new android.widget.TextView(activity);
        custom.setText("  "+name);
        custom.setGravity(Gravity.CENTER_VERTICAL);
        custom.setTextSize(14);
        custom.setTextColor(Color.WHITE);
        custom.setBackgroundColor(0xff503f9a);
        custom.setPadding(dp(6),dp(2),dp(4),dp(3));
        android.widget.FrameLayout.LayoutParams lp=new android.widget.FrameLayout.LayoutParams(dp(188),dp(53),Gravity.END|Gravity.TOP);
        lp.setMargins(dp(9),dp(7),dp(14),dp(4));
        custom.setLayoutParams(lp);
        attr(pyGlobals,"__setitem__",name,custom);
        return custom;
    }
    private boolean paramsOk(View v,int height) {
        if (!(v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return false;
        ViewGroup.MarginLayoutParams lp=(ViewGroup.MarginLayoutParams)v.getLayoutParams();
        return v.getBackground()!=null && v.getPaddingLeft()==dp(6) && lp.leftMargin==dp(9)
            && lp.rightMargin==dp(14) && lp.topMargin>=dp(7) && lp.bottomMargin==dp(4)
            && lp.height==dp(height) && lp.width==dp(188) && v.getMeasuredWidth()==dp(188) && v.getMeasuredHeight()==dp(height);
    }
    private ArrayList<Integer> pluginIds(Object adapter,int n) throws Exception {
        ArrayList<Integer> ids=new ArrayList<>();
        Method get=adapter.getClass().getMethod("getItem",int.class);
        for(int i=0;i<n;i++) ids.add((Integer)field(get.invoke(adapter,i),"id"));
        return ids;
    }
    private void pluginPage(int style,boolean before) throws Exception {
        step="SDK definitions "+style;
        View custom=fixtureView("custom"),fixed=fixtureView("fixed");
        java.util.List<?> definitions=(java.util.List<?>)call(py("create_settings()"),"asList");
        check(definitions.size()==13);
        java.util.List<?> settings=(java.util.List<?>)pyEngine.getClass().getMethod("parsePySettingDefinitions",java.util.List.class).invoke(pyEngine,definitions);
        step="native parsing "+settings.size();check(settings.size()==definitions.size());
        Object plugin=type(PLUGINS+"Plugin").getConstructor(String.class,String.class).newInstance("offline_maw_checks","Параметры");
        Class<?> screen=type(PLUGINS+"ui.PluginSettingsActivity");
        Object host=screen.getConstructor(plugin.getClass(),String.class,java.util.List.class,type("com.chaquo.python.PyObject")).newInstance(plugin,"Параметры",settings,null);
        Object nav=type("org.telegram.ui.LaunchActivity").getMethod("getActionBarLayout").invoke(activity);
        screen.getMethod("setParentLayout",type("org.telegram.ui.ActionBar.INavigationLayout")).invoke(host,nav);
        try {
            step="plugin settings onCreate "+style;
            check((boolean)call(host,"onFragmentCreate"));
            step="plugin settings view "+style;
            Method create=screen.getDeclaredMethod("createView",android.content.Context.class);
            create.setAccessible(true);
            View root=(View)create.invoke(host,activity);
            ViewGroup list=(ViewGroup)field(host,"listView");
            Object adapter=call(list,"getAdapter");
            int w=dp(320),h=dp(1060);
            layout(root,w,h);
            int size=(int)call(adapter,"getItemCount");
            step="plugin size "+size;
            check(size>=13 && custom.getParent()!=null && fixed.getParent()!=null);
            ArrayList<Integer> first=pluginIds(adapter,size);
            adapter.getClass().getMethod("update",boolean.class).invoke(adapter,false);
            layout(root,w,h);
            ArrayList<Integer> next=pluginIds(adapter,size);
            boolean stable=first.equals(next), unique=new HashSet<Integer>(next).size()==size;
            boolean raw=paramsOk(custom,53), explicit=paramsOk(fixed,42);
            boolean disjoint=true;
            StringBuilder bounds=new StringBuilder();
            int bottom=0;
            for(int i=0;i<list.getChildCount();i++) {
                View v=list.getChildAt(i);
                disjoint&=v.getTop()>=bottom && v.getBottom()>=v.getTop();
                bottom=v.getBottom();
                bounds.append(v.getClass().getSimpleName()).append("/").append(v.getHeight()).append(' ');
            }
            step="settings "+style+" raw="+raw+" explicit="+explicit+" unique="+unique+" stable="+stable+" layout="+disjoint+" "+bounds;
            result.putString("plugin-rows-"+style,step);
            save(pixels(root),(before?"plugin-before-":"plugin-")+style);
            if(!before)check(raw && explicit && unique && stable && disjoint);
        } finally {
            call(host,"onFragmentDestroy");
        }
    }
    private void pluginMenu(int style,boolean before) throws Exception {
        step="plugin menu "+style;
        Class<?> parent=type("org.telegram.ui.Components.PopupSwipeBackLayout"),provider=type("org.telegram.ui.ActionBar.Theme$ResourcesProvider");
        Object swipe=parent.getConstructor(android.content.Context.class,provider).newInstance(activity,null);
        Class<?> menu=type(PLUGINS+"ui.components.PluginsMenuWrapper");
        ArrayList<Object> entries=new ArrayList<>();
        for(int i=0;i<12;i++)entries.add(type(PLUGINS+"hooks.MenuItemRecord").getConstructor(String.class,type("com.chaquo.python.PyObject")).newInstance("offline_maw_checks",py("make_menu("+i+")")));
        Object wrapper=menu.getConstructor(parent,java.util.List.class,String.class,java.util.Map.class,provider).newInstance(swipe,entries,"MESSAGE_CONTEXT_MENU",new java.util.HashMap<>(),null);
        ViewGroup page=(ViewGroup)call(wrapper,"getSwipeBack");
        ViewGroup list=(ViewGroup)call(wrapper,"getMenuItemsContainer");
        View scroll=(View)list.getParent();
        int w=dp(286);
        page.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.UNSPECIFIED);
        page.layout(0,0,w,page.getMeasuredHeight());
        int big=scroll.getHeight();boolean canScroll=scroll.canScrollVertically(1);
        save(pixels(page),(before?"menu-before-":"menu-")+style);
        check(list.getChildCount()==entries.size()+1);
        menu.getMethod("rebuildMenu",java.util.List.class).invoke(wrapper,entries.subList(0,2));
        page.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.UNSPECIFIED);
        page.layout(0,0,w,page.getMeasuredHeight());
        int small=scroll.getHeight();
        step="menu "+style+" cap="+dp(436)+"px actual="+big+"px scroll="+canScroll+" reduced="+small+"px";
        result.putString("plugin-menu-"+style,step);
        if(!before)check(canScroll && big<=dp(436) && small>0 && small<big && !scroll.canScrollVertically(1));
    }
    private void testPlugins(boolean before) throws Exception {
        preparePluginFixture();
        Class<?> glass=type(ROOT+"MawGlass");
        Method mode=glass.getMethod("currentStyleMode"), set=glass.getMethod("setStyleMode",int.class);
        int previous=(int)mode.invoke(null);
        try {
            for(int i=0;i<(before?1:4);i++) {
                final int style=i;
                ui(()->set.invoke(null,style));
                SystemClock.sleep(320);
                ui(()->pluginPage(style,before));
                ui(()->pluginMenu(style,before));
                pluginWindows(style,before);
            }
        } finally {
            ui(()->set.invoke(null,previous));
        }
    }
    private void awaitPluginWindowFrame(String phase,java.util.concurrent.Callable<Boolean> ready) throws Exception {
        step=phase;
        CountDownLatch finished=new CountDownLatch(1);
        Throwable[] failure={null};
        Choreographer.FrameCallback callback=new Choreographer.FrameCallback() {
            @Override public void doFrame(long frameTimeNanos) {
                try {
                    if(!ready.call()) {
                        Choreographer.getInstance().postFrameCallback(this);
                        return;
                    }
                } catch(Throwable t) {
                    failure[0]=t;
                }
                finished.countDown();
            }
        };
        ui(()->Choreographer.getInstance().postFrameCallback(callback));
        try {
            // Only the instrumentation thread waits. The next ui() runs after traversal.
            check(finished.await(5,TimeUnit.SECONDS));
            if(failure[0]!=null)throw new Exception(phase,failure[0]);
        } finally {
            ui(()->Choreographer.getInstance().removeFrameCallback(callback));
        }
    }
    private void pluginWindows(int style,boolean before) throws Exception {
        Class<?> base=type("org.telegram.ui.ActionBar.BaseFragment");
        Object[] window=new Object[2];
        ui(()->{
            step="resolve plugin window owner";
            Object fragment=type("org.telegram.ui.LaunchActivity").getMethod("getSafeLastFragment").invoke(null);
            if(fragment==null) {
                // On tablets the welcome screen lives in the layers pane with an empty main stack.
                Object layers=call(activity,"getLayersActionBarLayout");
                if(layers!=null)fragment=type("org.telegram.ui.ActionBar.INavigationLayout")
                        .getMethod("getSafeLastFragment").invoke(layers);
            }
            check(fragment!=null);
            window[0]=fragment;
            window[1]=call(fragment,"getVisibleDialog");
        });
        final Object owner=window[0],old=window[1];
        Method visible=base.getMethod("setVisibleDialog",android.app.Dialog.class);
        for(boolean sheet:new boolean[]{false,true}) {
            String label=sheet?"sheet":"alert";
            android.app.Dialog[] dialog=new android.app.Dialog[1];
            View[] view=new View[1];
            Object[] bulletin=new Object[1];
            try {
                ui(()->{
                    step="show "+label;
                    view[0]=fixtureView("content");
                    attr(pyGlobals,"__setitem__","context",activity);
                    attr(pyGlobals,"__setitem__","owner",owner);
                    if(!sheet) {
                        attr(pyBuiltins,"exec","box=AlertDialogBuilder(context).set_title('Параметры').set_view(content).show()",pyGlobals);
                        dialog[0]=(android.app.Dialog)pyAs("box.get_dialog()",android.app.Dialog.class);
                    } else {
                        Object builder=type("org.telegram.ui.ActionBar.BottomSheet$Builder").getConstructor(android.content.Context.class).newInstance(activity);
                        builder.getClass().getMethod("setCustomView",View.class).invoke(builder,view[0]);
                        dialog[0]=(android.app.Dialog)call(builder,"show");
                        visible.invoke(owner,dialog[0]);
                    }
                });
                awaitPluginWindowFrame(label+" "+style+" opening",()->
                        view[0].isAttachedToWindow() && view[0].isLaidOut() && !view[0].isLayoutRequested() &&
                        (!sheet || (field(dialog[0],"startAnimationRunnable")==null &&
                                field(dialog[0],"currentSheetAnimation")==null)));
                ui(()->{
                    step="layout "+label;
                    check(dialog[0].isShowing() && view[0].isAttachedToWindow());
                    View decor=dialog[0].getWindow().getDecorView();
                    boolean raw=paramsOk(view[0],53),route=false,global=false;
                    try {
                        Object factory=pyAs("BulletinHelper._get_factory_and_provider(owner)[0]",type("org.telegram.ui.Components.BulletinFactory"));
                        View container=(View)field(factory,"containerLayout");
                        route=container!=null && container.getRootView()==decor;
                        Object implicit=pyAs("BulletinHelper._get_factory_and_provider()[0]",type("org.telegram.ui.Components.BulletinFactory"));
                        View target=(View)field(implicit,"containerLayout");
                        global=target!=null && target.getRootView()==decor;
                        if(route) {
                            int icon=type("org.telegram.messenger.R$raw").getField("info").getInt(null);
                            bulletin[0]=factory.getClass().getMethod("createSimpleBulletin",int.class,CharSequence.class).invoke(factory,icon,"Сохранено");
                            call(bulletin[0],"show");
                        }
                    } catch(Exception e) {
                        if(!before)throw e;
                        android.util.Log.i("MawChecks","Baseline routing exception",e);
                    }
                    step=label+" "+style+" raw="+raw+" explicit="+route+" implicit="+global+" size="+view[0].getWidth()+"x"+view[0].getHeight();
                    result.putString("plugin-"+label+"-"+style,step);
                    if(!before)check(raw && route && global);
                });
                // show() sets showing before layout. The entry spring starts one full
                // notice height offscreen, so positive dimensions alone are insufficient.
                if(bulletin[0]!=null)awaitPluginWindowFrame(label+" "+style+" bulletin entry",()->{
                    View notice=(View)call(bulletin[0],"getLayout");
                    return notice.isLaidOut() && !notice.isLayoutRequested() &&
                            !(boolean)call(notice,"isTransitionRunning");
                });
                ui(()->{
                    View decor=dialog[0].getWindow().getDecorView();
                    if(!before) {
                        step=label+" "+style+" bulletin after entry";
                        check((boolean)call(bulletin[0],"isShowing"));
                        View notice=(View)call(bulletin[0],"getLayout");
                        check(notice.isShown() && notice.getRootView()==decor && notice.getWidth()>0 && notice.getHeight()>0);
                        android.graphics.Rect contentBounds=new android.graphics.Rect(), noticeBounds=new android.graphics.Rect();
                        boolean contentVisible=view[0].getGlobalVisibleRect(contentBounds);
                        boolean noticeVisible=notice.getGlobalVisibleRect(noticeBounds);
                        step=label+" "+style+" content="+contentBounds+" notice="+noticeBounds;
                        check(contentVisible && noticeVisible);
                        check(!android.graphics.Rect.intersects(contentBounds,noticeBounds));
                    }
                    save(pixels(decor),(before?"plugin-before-":"plugin-")+label+"-"+style);
                });
            } finally {
                String previousStep=step;
                ui(()->{
                    if(bulletin[0]!=null)call(bulletin[0],"hide");
                    visible.invoke(owner,old);
                    if(dialog[0]!=null)dialog[0].dismiss();
                    if (!before && dialog[0]!=null) {
                        step=label+" dismissed window must immediately stop receiving plugin bulletins";
                        Object factory=pyAs("BulletinHelper._get_factory_and_provider(owner)[0]",type("org.telegram.ui.Components.BulletinFactory"));
                        View target=(View)field(factory,"containerLayout");
                        check(target==null || target.getRootView()!=dialog[0].getWindow().getDecorView());
                        result.putString("plugin-dismiss-"+label+"-"+style,"logical dismissal excluded before exit animation");
                    }
                });
                if(dialog[0]!=null)awaitPluginWindowFrame(label+" "+style+" dismissal",()->
                        !dialog[0].getWindow().getDecorView().isAttachedToWindow());
                if (!before && dialog[0]!=null) ui(()->{
                    Object factory=pyAs("BulletinHelper._get_factory_and_provider(owner)[0]",type("org.telegram.ui.Components.BulletinFactory"));
                    View host=(View)field(factory,"containerLayout");
                    check(host==null || host.getRootView()!=dialog[0].getWindow().getDecorView());
                });
                step=previousStep;
            }
        }
    }
    private void testConfig(boolean before) throws Exception {
        Class<?> config=type(ROOT+"MawConfig"),sync=type(ROOT+"MawSettingsSync"),backup=type(ROOT+"MawConfigBackup");
        Method encode=sync.getMethod("encodeQzBase64V1",byte[].class),decode=sync.getMethod("decodeQzBase64V1",String.class);
        step="settings interop";
        byte[] bytes="{\"settings\":{\"maw_avatar_shape\":5}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String encoded=(String)encode.invoke(null,(Object)bytes);
        check(java.util.Arrays.equals(bytes,(byte[])decode.invoke(null,encoded)));
        byte[] raw=android.util.Base64.decode(encoded,android.util.Base64.NO_WRAP);
        boolean truncated=decode.invoke(null,android.util.Base64.encodeToString(java.util.Arrays.copyOf(raw,raw.length-2),android.util.Base64.NO_WRAP))==null;
        raw[3]--;
        boolean wrongSize=decode.invoke(null,android.util.Base64.encodeToString(raw,android.util.Base64.NO_WRAP))==null;
        Method isSecret=sync.getMethod("isSecretKey",String.class);
        boolean prefsOk=!(boolean)isSecret.invoke(null,"exd_keyword_radar") && !(boolean)isSecret.invoke(null,"maw_secret_typing_hint") &&
            !(boolean)isSecret.invoke(null,"sbx_leak_tokens") && (boolean)isSecret.invoke(null,"ai_chat_llm_key");
        String local="maw_protect_screen";
        Method get=config.getMethod("boolValue",String.class),put=config.getMethod("setBool",String.class,boolean.class);
        boolean old=(boolean)get.invoke(null,local);
        int shape=(int)config.getMethod("intValue",String.class).invoke(null,"maw_avatar_shape");
        boolean[] preserved={false};
        try {
            step="restore keeps local choice";
            ui(()->{
                put.invoke(null,local,true);
                check((boolean)backup.getMethod("importText",String.class,boolean.class).invoke(null,encoded,true));
                preserved[0]=(boolean)get.invoke(null,local);
                check((int)config.getMethod("intValue",String.class).invoke(null,"maw_avatar_shape")==5);
            });
            boolean[] malformed={false};
            ui(()->{
                Method restore=backup.getMethod("importText",String.class,boolean.class);
                malformed[0]=!(boolean)restore.invoke(null,"{\"settings\":{\"maw_avatar_shape\":\"broken\"}}",true) &&
                    !(boolean)restore.invoke(null,"{\"presets\":{\"example\":7}}",true) &&
                    !(boolean)restore.invoke(null,"{\"unrelated\":1}",true) &&
                    (int)config.getMethod("intValue",String.class).invoke(null,"maw_avatar_shape")==5;
                if(!malformed[0])config.getMethod("setInt",String.class,int.class).invoke(null,"maw_avatar_shape",5);
            });
            step="concurrent local saves";
            java.util.concurrent.atomic.AtomicInteger failed=new java.util.concurrent.atomic.AtomicInteger();
            Thread[] writes=new Thread[4];
            for(int i=0;i<writes.length;i++) {
                writes[i]=new Thread(()->{
                    try {
                        for(int j=0;j<6;j++) {
                            config.getMethod("saveNow").invoke(null);
                            java.io.File f=new java.io.File(getTargetContext().getFilesDir(),"mawgram_config.json");
                            org.json.JSONObject data=new org.json.JSONObject(new String(java.nio.file.Files.readAllBytes(f.toPath()),java.nio.charset.StandardCharsets.UTF_8));
                            if(data.getInt("maw_avatar_shape")!=5)failed.incrementAndGet();
                        }
                    } catch(Exception e) { failed.incrementAndGet(); }
                });
                writes[i].start();
            }
            for(Thread t:writes)t.join(6000L);
            for(Thread t:writes)check(!t.isAlive());
            step="config truncated-rejected="+truncated+" length-rejected="+wrongSize+" local-preserved="+preserved[0]+" ordinary-options="+prefsOk+" invalid-rejected="+malformed[0]+" concurrent-save-failures="+failed;
            result.putString("config",step);
            if(!before)check(truncated && wrongSize && preserved[0] && prefsOk && malformed[0] && failed.get()==0);
        } finally {
            ui(()->{
                put.invoke(null,local,old);
                config.getMethod("setInt",String.class,int.class).invoke(null,"maw_avatar_shape",shape);
            });
            config.getMethod("saveNow").invoke(null);
        }
    }
    private void testPublicProfile(boolean before) throws Exception {
        testPublicProfile(before,false);
    }
    private void testPublicProfile(boolean before,boolean developer) throws Exception {
        step="isolated public profile";
        android.content.Context ctx=getTargetContext();
        check(android.provider.Settings.Global.getInt(ctx.getContentResolver(),"airplane_mode_on",0)==1);
        Class<?> config=type(ROOT+"MawConfig"), uc=type("org.telegram.messenger.UserConfig");
        int slot=uc.getField("selectedAccount").getInt(null);
        Object account=uc.getMethod("getInstance",int.class).invoke(null,slot);
        check(field(account,"currentUser")==null);
        long self=8015999001L;
        final long peer=developer ? 8366342187L:8015999002L;
        if(developer && peer<=0) return;
        final long unrelated=8900190401000L;
        Object owner=type("org.telegram.tgnet.TLRPC$TL_user").getConstructor().newInstance();
        assign(owner,"id",self);assign(owner,"first_name","Offline");
        Class<?> banner=type(ROOT+"MawProfileBanner"), row=type(ROOT+"MawRowBanner");
        Class<?> gifts=type(ROOT+"MawGiftStore"), models=type(ROOT+"MawProfileGift");
        String key="maw_public_"+slot+"_"+self;
        java.io.File legacy=new java.io.File(ctx.getCacheDir(),key);
        java.io.File persistent=new java.io.File(ctx.getNoBackupFilesDir(),key);
        check(legacy.mkdirs()||legacy.isDirectory());
        java.io.File old=new java.io.File(legacy,peer+".banner");
        java.io.File current=new java.io.File(persistent,peer+".banner");
        for(java.io.File tmp:new java.io.File[]{old,current}) if(tmp.exists()) check(tmp.delete());
        Bitmap picture=Bitmap.createBitmap(560,320,Bitmap.Config.ARGB_8888);
        picture.eraseColor(0xff21a477);
        try(java.io.DataOutputStream out=new java.io.DataOutputStream(new java.io.FileOutputStream(old))) {
            out.writeLong(17900);
            check(picture.compress(Bitmap.CompressFormat.JPEG,91,out));
        }
        picture.recycle();
        check(old.setLastModified(System.currentTimeMillis()-35L*86400000L));
        String giftKey="gift_"+self+"_"+peer;
        String payload="{\"number\":35,\"recipient_id\":"+peer+",\"art_key\":\"gold\",\"issued_at\":1700000000,\"issuer_id\":8015999010,\"message\":\"Test\"}";
        android.content.SharedPreferences pref=ctx.getSharedPreferences("mawgift_prefs",0);
        check(pref.edit().putBoolean("desktop_"+self,false).putString(giftKey,payload).commit());
        boolean prev=(boolean)config.getMethod("boolValue",String.class).invoke(null,"maw_lite_hide_gifts");
        Method toggle=config.getMethod("setBool",String.class,boolean.class);
        ViewGroup decor=(ViewGroup)activity.getWindow().getDecorView();
        View[] anchor={null};
        Object[] clients=new Object[2];
        try {
            ui(()->{
                assign(account,"currentUser",owner);assign(account,"clientUserId",self);
                toggle.invoke(null,"maw_lite_hide_gifts",true);
                anchor[0]=new View(activity);
                decor.addView(anchor[0],new ViewGroup.LayoutParams(dp(320),dp(96)));
                clients[0]=banner.getConstructor(View.class,int.class,long.class).newInstance(anchor[0],slot,peer);
                clients[1]=row.getConstructors()[0].newInstance(anchor[0],slot,null,null);
                row.getMethod("bind",long.class).invoke(clients[1],peer);
                call(clients[0],"resume");
                gifts.getMethod("ensureGift",int.class,long.class).invoke(null,slot,peer);
                gifts.getMethod("refreshProfile",int.class,long.class).invoke(null,slot,peer);
            });
            SystemClock.sleep(1150);
            ui(()->{
                step="cache migration, automatic display with old switches off";
                boolean header=field(clients[0],"image")!=null;
                boolean thumb=field(clients[1],"image")!=null;
                boolean gift=(boolean)models.getMethod("hasGift",int.class,long.class).invoke(null,slot,peer);
                boolean badge=gifts.getMethod("badgeDrawable",int.class,long.class,int.class).invoke(null,slot,peer,48)!=null;
                result.putString("profile-cache","35-day banner: header="+header+" row="+thumb+" persistent="+current.isFile()+" Komaru="+gift+" badge="+badge);
                if(gift) {
                    Object m=((java.util.List<?>)models.getMethod("forUser",int.class,long.class).invoke(null,slot,peer)).get(0);
                    Object item=type("org.telegram.ui.Gifts.MawGiftCell$Factory").getMethod("asMawGift",models).invoke(null,m);
                    int span=(int)field(item,"spanCount");
                    int fullSpan=type("org.telegram.ui.Components.UItem").getField("MAX_SPAN_COUNT").getInt(null);
                    result.putString("supporter-width","span="+span+" full="+fullSpan+" fullWidth="+(span==fullSpan));
                    if(!before) check(span==fullSpan);
                }
                if(before) return;
                check(header && thumb && current.isFile() && gift && badge);
                check(((java.util.List<?>)models.getMethod("forUser",int.class,long.class).invoke(null,slot,peer)).size()==1);
                check(!((boolean)models.getMethod("hasGift",int.class,long.class).invoke(null,slot,unrelated)));
                testBadgeNames(slot,peer,developer);
                step="rebind, transition, trim";
                row.getMethod("bind",long.class).invoke(clients[1],unrelated);
                check(field(clients[1],"image")==null);
                row.getMethod("bind",long.class).invoke(clients[1],peer);
                check(field(clients[1],"image")!=null);
                row.getMethod("trimMemory",boolean.class).invoke(null,true);
                check(field(clients[1],"image")!=null);
                call(clients[0],"dispose");
                row.getMethod("bind",long.class).invoke(clients[1],0L);
                clients[0]=banner.getConstructor(View.class,int.class,long.class).newInstance(anchor[0],slot,peer);
                call(clients[0],"resume");
                row.getMethod("bind",long.class).invoke(clients[1],peer);
            });
            if (!before) {
                SystemClock.sleep(650);
                ui(()->{
                    step="offline re-open after severe trim";
                    check(field(clients[0],"image")!=null && field(clients[1],"image")!=null && current.isFile());
                    result.putString("profile-reopen","same peer ready, other peer blank, visible survives severe trim, offline reload from persistent public store");
                });
            }
        } finally {
            ui(()->{
                if(clients[0]!=null) call(clients[0],"dispose");
                if(anchor[0]!=null) decor.removeView(anchor[0]);
                toggle.invoke(null,"maw_lite_hide_gifts",prev);
                assign(account,"currentUser",null);assign(account,"clientUserId",0L);
            });
            if("rebind-before".equals(qa) || "logout".equals(qa) || "full".equals(qa) || "standard".equals(qa)) {
                String other="gift_"+(self+100L)+"_"+peer;
                check(pref.edit().putString(other,"other").commit());
                try {
                    step="logout removes only this viewer's local public cache";
                    try {gifts.getMethod("clearAccount",int.class,long.class).invoke(null,slot,self);}
                    catch(NoSuchMethodException e){if(!"rebind-before".equals(qa)) throw e;}
                    for(int i=0;i<20 && pref.contains(giftKey);i++)SystemClock.sleep(40);
                    result.putString("gift-logout","prior owner remains="+pref.contains(giftKey)+" unrelated untouched="+pref.contains(other));
                    if(!"rebind-before".equals(qa))check(!pref.contains(giftKey) && "other".equals(pref.getString(other,null)));
                }finally{pref.edit().remove(other).commit();}
            }
            pref.edit().remove(giftKey).remove("desktop_"+self).commit();
            old.delete();current.delete();legacy.delete();persistent.delete();
        }
    }
    private View sampleName(long peer,int slot,boolean longLabel,boolean rtl) throws Exception {
        org.telegram.ui.ActionBar.SimpleTextView name=new org.telegram.ui.ActionBar.SimpleTextView(activity);
        name.setTextSize(17);
        name.setTextColor(0xfff7f7f7);
        name.setBackgroundColor(0xff201215);
        name.setGravity((rtl?Gravity.RIGHT:Gravity.LEFT)|Gravity.CENTER_VERTICAL);
        name.setText(longLabel?(rtl?"اسم طويل جداً جداً لقياس مكان الأيقونات":"Длинное имя с длинной фамилией и эмодзи"):"MawGram");
        name.setMawGift(slot,peer,dp(20));
        if(longLabel) {
            for(int i=0;i<2;i++) {
                android.graphics.drawable.ShapeDrawable d=new android.graphics.drawable.ShapeDrawable(new android.graphics.drawable.shapes.OvalShape());
                d.setIntrinsicWidth(dp(17)); d.setIntrinsicHeight(dp(17));d.getPaint().setColor(i==0?0xff21a477:0xffefab35);
                if(i==0) name.setRightDrawable(d); else name.setRightDrawable2(d);
            }
        }
        layout(name,dp(229),dp(42));
        return name;
    }
    private void testBadgeNames(int slot,long peer,boolean developer) throws Exception {
        String prefix=developer?"combined-":"name-";
        step=prefix+"profile name medal";
        type("org.telegram.ui.ActionBar.Theme").getMethod("createChatResources",android.content.Context.class,boolean.class).invoke(null,activity,false);
        for(boolean rtl:new boolean[]{false,true}) for(boolean longer:new boolean[]{false,true}) {
            View name=sampleName(peer,slot,longer,rtl);
            save(pixels(name),prefix+longer+"-"+rtl);
            Object binding=field(name,"mawGift");
            android.graphics.drawable.Drawable badge=(android.graphics.drawable.Drawable)call(binding,"drawable");
            check(badge!=null && badge.getBounds().width()>0 && badge.getBounds().right<=name.getWidth());
            if(developer) checkBadges(binding,name);
            if(longer) {
                android.graphics.drawable.Drawable r=(android.graphics.drawable.Drawable)field(name,"rightDrawable");
                android.graphics.drawable.Drawable r2=(android.graphics.drawable.Drawable)field(name,"rightDrawable2");
                if (r.getBounds().left<badge.getBounds().right || r2.getBounds().left<r.getBounds().right || r2.getBounds().right>name.getWidth()) {
                    step="name width="+name.getWidth()+" medal="+badge.getBounds()+" right="+r.getBounds()+" right2="+r2.getBounds();
                    check(false);
                }
            }
            name.getClass().getMethod("setMawGift",int.class,long.class,int.class).invoke(name,slot,8900190401000L,dp(20));
            check(call(binding,"drawable")==null);
        }
        step="other cells";
        org.telegram.tgnet.TLRPC.TL_user user=new org.telegram.tgnet.TLRPC.TL_user();
        user.id=peer; user.first_name="Komaru"; user.last_name="Maw";
        org.telegram.messenger.MessagesController mc=org.telegram.messenger.MessagesController.getInstance(slot);
        check(mc.getUsers().putIfAbsent(peer,user)==null);
        ViewGroup host=(ViewGroup)activity.getWindow().getDecorView();
        try {
            for(String name:new String[]{"UserCell","ManageChatUserCell","ProfileSearchCell","DialogCell","ChatMessageCell"}) {
                step="badge in "+name;
                Class<?> kind=type("org.telegram.ui.Cells."+name);
                View cell;
                if(name.equals("UserCell")||name.equals("ManageChatUserCell")) {
                    cell=(View)kind.getConstructor(android.content.Context.class,int.class,int.class,boolean.class).newInstance(activity,0,0,false);
                } else if(name.equals("ProfileSearchCell")) cell=(View)kind.getConstructor(android.content.Context.class).newInstance(activity);
                else if(name.equals("DialogCell")) cell=(View)kind.getConstructor(type("org.telegram.ui.DialogsActivity"),android.content.Context.class,boolean.class,boolean.class).newInstance(null,activity,false,false);
                else cell=(View)kind.getConstructor(android.content.Context.class,int.class).newInstance(activity,slot);
                host.addView(cell,new ViewGroup.LayoutParams(dp(340),dp(120)));
                try {
                    Object source=cell;
                    if(name.equals("DialogCell")) {
                        kind.getMethod("setDialog",long.class,org.telegram.messenger.MessageObject.class,int.class,boolean.class,boolean.class)
                                 .invoke(cell,peer,null,1700000000,false,false);
                    } else if(name.equals("ProfileSearchCell")) {
                        kind.getMethod("setData",Object.class,org.telegram.tgnet.TLRPC.EncryptedChat.class,CharSequence.class,CharSequence.class,boolean.class,boolean.class)
                                 .invoke(cell,user,null,null,"Test",false,false);
                    } else if(name.equals("ChatMessageCell")) {
                        assign(cell,"isChat",true);
                        org.telegram.tgnet.TLRPC.TL_message m=new org.telegram.tgnet.TLRPC.TL_message();
                        m.id=91783; m.message="Test"; m.date=1700000000; m.flags=256;
                        m.from_id=new org.telegram.tgnet.TLRPC.TL_peerUser(); m.from_id.user_id=peer;
                        m.peer_id=new org.telegram.tgnet.TLRPC.TL_peerChat(); m.peer_id.chat_id=800000021L;
                        org.telegram.messenger.MessageObject obj=new org.telegram.messenger.MessageObject(slot,m,true,false);
                        obj.forceAvatar=true;
                        kind.getMethod("setMessageObject",org.telegram.messenger.MessageObject.class,org.telegram.messenger.MessageObject.GroupedMessages.class,boolean.class,boolean.class,boolean.class)
                              .invoke(cell,obj,null,false,false,false);
                    } else {
                        boolean normal=name.equals("UserCell");
                        if(normal) kind.getMethod("setData",Object.class,CharSequence.class,CharSequence.class,int.class).invoke(cell,user,null,"Test",0);
                        else kind.getMethod("setData",Object.class,CharSequence.class,CharSequence.class,boolean.class).invoke(cell,user,null,"Test",false);
                        source=field(cell,"nameTextView");
                    }
                    layout(cell,dp(340),dp(120));
                    save(pixels(cell),prefix+name);
                    boolean message=name.equals("ChatMessageCell");
                    Object target=field(source,message?"authorGift":"mawGift");
                    check(target!=null && call(target,"drawable")!=null);
                    if(developer) checkBadges(target,(View)source);
                    if(message) {
                        android.text.Layout header=(android.text.Layout)field(cell,"nameLayout");
                        check(header!=null && header.getText() instanceof Spanned);
                        Spanned text=(Spanned)header.getText();
                        check(text.getSpans(0,text.length(),type(ROOT+"MawGiftNameSpan")).length>0);
                        step="same author re-layout";
                        Object icon=call(target,"drawable");
                        int copies=0;
                        for(int repeat=0;repeat<6;repeat++) {
                            call(cell,"forceResetMessageObject");
                            layout(cell,dp(340),dp(120));
                            Object now=call(field(cell,"authorGift"),"drawable");
                            check(now!=null);
                            if(now!=icon) copies++;
                            icon=now;
                        }
                        result.putString(prefix+"rebind","drawable changes after 6 layouts of same author="+copies);
                        if(!"rebind-before".equals(qa))check(copies==0);
                    }
                } finally {host.removeView(cell);}
            }
            result.putString(prefix+"badges","header, LTR, RTL, 2 status icons, recycled name, users, members, search, dialog and group message");
        } finally {mc.getUsers().remove(peer,user);}
    }

    private void checkBadges(Object binding, View view) throws Exception {
        Object dev=field(binding,"developer"); check(dev!=null);
        android.graphics.drawable.Drawable start=(android.graphics.drawable.Drawable)call(binding,"leading");
        android.graphics.drawable.Drawable end=(android.graphics.drawable.Drawable)call(binding,"drawable");
        android.graphics.drawable.Drawable medal=(android.graphics.drawable.Drawable)call(binding,"medal");
        Rect left=new Rect(start.getBounds()),right=new Rect(((android.graphics.drawable.Drawable)field(dev,"check")).getBounds()),gift=new Rect(medal.getBounds());
        int ox=(int)field(dev,"checkX"),oy=(int)field(dev,"checkY");
        left.offset((int)field(dev,"leadingX"),(int)field(dev,"leadingY"));right.offset(ox,oy);gift.offset(ox,oy);
        step="developer with medal "+view.getClass().getSimpleName()+" left="+left+" right="+right+" medal="+gift+" width="+view.getWidth();
        check(!left.isEmpty() && !right.isEmpty() && !gift.isEmpty() && left.left>=0 && left.right<right.left && right.right<gift.left && gift.right<=view.getWidth());
        Rect dog=new Rect(((android.graphics.drawable.Drawable)field(dev,"decoration")).getBounds());
        dog.offset(ox,oy);
        check(right.right<dog.left && dog.right<gift.left && dog.height()==gift.height());
        Method hit=binding.getClass().getMethod("hitsBadge",float.class,float.class);
        check((boolean)hit.invoke(binding,left.exactCenterX(),left.exactCenterY()));
        check((boolean)hit.invoke(binding,right.exactCenterX(),right.exactCenterY()));
        check(!(boolean)hit.invoke(binding,gift.exactCenterX(),gift.exactCenterY()));
    }
    private View labelIn(View window,String label) {
        if(window instanceof android.widget.TextView && label.contentEquals(((android.widget.TextView)window).getText())) return window;
        if(window instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)window;
            for(int i=0;i<g.getChildCount();i++) {
                View match=labelIn(g.getChildAt(i),label);
                if(match!=null)return match;
            }
        }
        return null;
    }
    private String localized(String name) {
        return org.telegram.messenger.LocaleController.getString(activity.getResources().getIdentifier(name,"string",activity.getPackageName()));
    }
    private long rosterId(String platform) throws Exception {
        java.lang.reflect.Field roster=type(ROOT+"MawDevelopers").getDeclaredField("PEOPLE");
        roster.setAccessible(true);
        for(Object person:(Object[])roster.get(null)) {
            if(platform.equals(field(person,"platform").toString()))return (long)field(person,"id");
        }
        return 0;
    }
    private void checkDeveloperWindow(String kind) throws Exception {
        SystemClock.sleep(590);
        step="centered developer window "+kind;
        ui(()->{
            String label=localized("MawDeveloper"+kind+"Title");
            for(View window:android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                View t=labelIn(window,label);
                if(t==null) continue;
                save(pixels(window),"developer-"+(kind.isEmpty()?"check":kind)+"-popup");
                View body=labelIn(window,localized("MawDeveloper"+kind+"Info"));
                check(t.isShown() && body!=null && body.isShown());
                ViewGroup group=(ViewGroup)t.getParent();
                android.widget.ImageView image=(android.widget.ImageView)group.getChildAt(0);
                check(image.getDrawable()!=null && image.getBottom()<=t.getTop() && t.getBottom()<=body.getTop());
                int[] loc=new int[2]; image.getLocationOnScreen(loc);
                int[] box=new int[2]; group.getLocationOnScreen(box);
                View screen=activity.getWindow().getDecorView();
                check(Math.abs(loc[0]+image.getWidth()/2-screen.getWidth()/2)<dp(10));
                check(Math.abs(box[1]+group.getHeight()/2-screen.getHeight()/2)<dp(88));
                if(kind.isEmpty()) check(image.getDrawable() instanceof android.graphics.drawable.BitmapDrawable);
                return;
            }
            check(false);
        });
        sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        SystemClock.sleep(420);
    }
    private android.media.MediaPlayer dogPlayer() throws Exception {
        java.lang.reflect.Field p=type(ROOT+"MawDogSound").getDeclaredField("player");
        p.setAccessible(true); return (android.media.MediaPlayer)p.get(null);
    }
    private void checkDogSound(String key, View source, int windowCount, boolean replay) throws Exception {
        step="dog sound "+key;
        android.media.MediaPlayer[] observed={null};
        for(int tick=0;tick<45 && observed[0]==null;tick++) {
            SystemClock.sleep(50);
            ui(()->{
                android.media.MediaPlayer p=dogPlayer();
                if(p!=null && p.isPlaying() && p.getCurrentPosition()>40)observed[0]=p;
            });
        }
        check(observed[0]!=null);
        ui(()->{
            int duration=observed[0].getDuration();
            check(duration>=1100 && duration<=1400);
            check(source.isShown() && windowCount==android.view.inspector.WindowInspector.getGlobalWindowViews().size());
            if(replay) {
                Object dev=field(field(source,"mawGift"),"developer");
                Rect box=((android.graphics.drawable.Drawable)field(dev,"decoration")).getBounds();
                for(int i=0;i<3;i++){
                    check(tapAt(source,MotionEvent.ACTION_DOWN,box.exactCenterX(),box.exactCenterY()));
                    check(tapAt(source,MotionEvent.ACTION_UP,box.exactCenterX(),box.exactCenterY()));
                    check(dogPlayer()==observed[0]);
                }
            }
        });
        if(replay){
            SystemClock.sleep(250);
            ui(()->check(dogPlayer()==observed[0] && observed[0].isPlaying()));
        }
        for(int tick=0;tick<55;tick++){
            boolean[] done={false};
            SystemClock.sleep(55);
            ui(()->done[0]=dogPlayer()==null);
            if(done[0])break;
        }
        ui(()->check(dogPlayer()==null && source.isShown() && windowCount==android.view.inspector.WindowInspector.getGlobalWindowViews().size()));
        result.putString("sound-"+key,"playback verified, no window created or closed, released"+(replay?", one player on rapid taps":""));
    }

    private void testPersonalDog() throws Exception {
        step="dog for 1250802128 without developer credits";
        int slot=type("org.telegram.messenger.UserConfig").getField("selectedAccount").getInt(null);
        ViewGroup decor=(ViewGroup)activity.getWindow().getDecorView();
        View[] label={null};int[] taps={0},windows={0};
        try {
            ui(()->{
                View name=label[0]=sampleName(1250802128L,slot,false,false);
                Object binding=field(name,"mawGift");
                check(call(binding,"drawable")!=null);
                check(call(binding,"leading")==null && (int)call(binding,"leadingWidth")==0);
                Object badge=field(binding,"developer");
                check(field(badge,"check")==null);
                name.setOnClickListener(v->taps[0]++);
                decor.addView(name,new ViewGroup.LayoutParams(dp(229),dp(42)));
                layout(name,dp(229),dp(42));pixels(name).recycle();
                android.graphics.drawable.Drawable dog=(android.graphics.drawable.Drawable)field(badge,"decoration");
                check(dog instanceof android.graphics.drawable.BitmapDrawable && dog.getColorFilter()==null);
                Rect box=dog.getBounds();check(box.width()==dp(20) && box.left>=0 && box.right<=name.getWidth());
                save(pixels(name),"personal-dog-1250802128");
                windows[0]=android.view.inspector.WindowInspector.getGlobalWindowViews().size();
                check(tapAt(name,MotionEvent.ACTION_DOWN,box.exactCenterX(),box.exactCenterY()));
                check(tapAt(name,MotionEvent.ACTION_UP,box.exactCenterX(),box.exactCenterY()));
            });
            checkDogSound("1250802128",label[0],windows[0],true);
            ui(()->{
                check(taps[0]==0);
                label[0].getClass().getMethod("setMawGift",int.class,long.class,int.class).invoke(label[0],slot,1250802129L,dp(20));
                Object binding=field(label[0],"mawGift");
                check(call(binding,"drawable")==null && call(binding,"leading")==null && field(binding,"developer")==null);
            });
        }finally{ui(()->{if(label[0]!=null)decor.removeView(label[0]);});}
        result.putString("personal-dog-1250802128","original art + sound, no developer credits, recycled binding cleared");
    }

    private void testDevelopers() throws Exception {
        step="local developer badge pair";
        int slot=type("org.telegram.messenger.UserConfig").getField("selectedAccount").getInt(null);
        ViewGroup decor=(ViewGroup)activity.getWindow().getDecorView();
        Method role=type(ROOT+"MawDevelopers").getDeclaredMethod("forUser",long.class);role.setAccessible(true);
        java.lang.reflect.Field people=type(ROOT+"MawDevelopers").getDeclaredField("PEOPLE");
        people.setAccessible(true);
        check(((Object[])people.get(null)).length==3);
        for(long id:new long[]{5592511182L,1312687739L,8366342187L}) {
            check((id==5592511182L?"WINDOWS":"ANDROID").equals(String.valueOf(field(role.invoke(null,id),"platform"))));
            ui(()->{
                View name=sampleName(id,slot,false,false);
                save(pixels(name),id==8366342187L?"dog-name":id==5592511182L?"windows-name":"android-name");
                Object target=field(name,"mawGift");
                check(call(target,"leading")!=null && call(target,"drawable")!=null);
                Object developer=field(target,"developer");
                check((field(developer,"decoration")!=null)==(id==8366342187L));
                name.getClass().getMethod("setMawGift",int.class,long.class,int.class).invoke(name,slot,5026834657L,dp(20));
                check(call(target,"leading")==null && call(target,"drawable")==null);
            });
        }
        for(long unknown:new long[]{5026834657L,0,-5592511182L,5592511182L+(1L<<32),8366342187L-(1L<<32)}) check(role.invoke(null,unknown)==null);
        result.putString("developer-roster","exact three entries, two Android, one Windows, old and truncated IDs cleared");
        step="dog badge playback";
        View[] dogLabel={null};int[] nameTaps={0};int[] windows={0};
        try {
            ui(()->{
                View v=dogLabel[0]=sampleName(8366342187L,slot,false,false);
                v.setOnClickListener(ignored->nameTaps[0]++);
                decor.addView(v,new ViewGroup.LayoutParams(dp(229),dp(42)));
                layout(v,dp(229),dp(42));pixels(v).recycle();
                Object dev=field(field(v,"mawGift"),"developer");
                android.graphics.drawable.Drawable dog=(android.graphics.drawable.Drawable)field(dev,"decoration");
                Rect d=dog.getBounds();
                Rect checkMark=((android.graphics.drawable.Drawable)field(dev,"check")).getBounds();
                check(dog instanceof android.graphics.drawable.BitmapDrawable && dog.getColorFilter()==null);
                check(d.left>checkMark.right && d.right<=v.getWidth() && d.width()==checkMark.width());
                windows[0]=android.view.inspector.WindowInspector.getGlobalWindowViews().size();
                check(tapAt(v,MotionEvent.ACTION_DOWN,d.exactCenterX(),d.exactCenterY()));
                check(tapAt(v,MotionEvent.ACTION_UP,d.exactCenterX(),d.exactCenterY()));
            });
            checkDogSound("profile",dogLabel[0],windows[0],true);
            ui(()->{
                check(nameTaps[0]==0);
                for(View window:android.view.inspector.WindowInspector.getGlobalWindowViews())
                    for(String kind:new String[]{"","Android","Windows"})
                        check(labelIn(window,localized("MawDeveloper"+kind+"Title"))==null);
            });
        }finally{ui(()->{if(dogLabel[0]!=null)decor.removeView(dogLabel[0]);});}
        result.putString("personal-dog","original bitmap only for requested Android user, tap consumed without opening any window or name");
        boolean checked=false;
        for(String kind:new String[]{"Android","Windows"}) {
            long peer=rosterId(kind.toUpperCase(java.util.Locale.ROOT));
            if(peer==0) continue;
            View[] attached={null};
            try {
                ui(()->{
                    for(boolean rtl:new boolean[]{false,true}) for(boolean longer:new boolean[]{false,true}) {
                        View name=sampleName(peer,slot,longer,rtl);
                        save(pixels(name),"developer-"+kind+"-"+longer+"-"+rtl);
                        Object target=field(name,"mawGift");
                        android.graphics.drawable.Drawable leading=(android.graphics.drawable.Drawable)call(target,"leading");
                        android.graphics.drawable.Drawable end=(android.graphics.drawable.Drawable)call(target,"drawable");
                        check(leading!=null && end!=null);
                        Rect l=leading.getBounds(),r=end.getBounds();
                        check(l.left>=0 && l.right<r.left && r.right<=name.getWidth() && l.height()>0 && r.height()>0);
                        if(longer) {
                            android.graphics.drawable.Drawable a=(android.graphics.drawable.Drawable)field(name,"rightDrawable");
                            android.graphics.drawable.Drawable b=(android.graphics.drawable.Drawable)field(name,"rightDrawable2");
                            check(r.right<=a.getBounds().left && a.getBounds().right<=b.getBounds().left && b.getBounds().right<=name.getWidth());
                        }
                        name.getClass().getMethod("setMawGift",int.class,long.class,int.class).invoke(name,slot,0L,0);
                        check(call(target,"leading")==null && call(target,"drawable")==null);
                    }
                    View name=attached[0]=sampleName(peer,slot,false,false);
                    decor.addView(name,new ViewGroup.LayoutParams(dp(229),dp(42)));
                    layout(name,dp(229),dp(42));pixels(name).recycle();
                });
                SystemClock.sleep(150);
                for(boolean check:new boolean[]{false,true}) {
                    if (check && checked) continue;
                    step="tap "+kind+" on "+(check?"MawGram":"platform");
                    ui(()->{
                        View name=attached[0];
                        Object target=field(name,"mawGift");
                        Rect l=((android.graphics.drawable.Drawable)call(target,"leading")).getBounds();
                        Rect r=((android.graphics.drawable.Drawable)field(field(target,"developer"),"check")).getBounds();
                        Rect pos=check?r:l;
                        Method hit=name.getClass().getMethod("hasClickableNodeAt",float.class,float.class);
                        check(!(boolean)hit.invoke(name,(l.right+r.left)*.5f,r.exactCenterY()));
                        check((boolean)hit.invoke(name,pos.exactCenterX(),pos.exactCenterY()));
                        check(tapAt(name,MotionEvent.ACTION_DOWN,pos.exactCenterX(),pos.exactCenterY()));
                        check(tapAt(name,MotionEvent.ACTION_CANCEL,pos.exactCenterX(),pos.exactCenterY()));
                        check(tapAt(name,MotionEvent.ACTION_DOWN,pos.exactCenterX(),pos.exactCenterY()));
                        check(tapAt(name,MotionEvent.ACTION_UP,pos.exactCenterX(),pos.exactCenterY()));
                    });
                    checkDeveloperWindow(check?"":kind);
                }
                checked=true;
                result.putString("developer-"+kind,"real badge taps, centered text, logo, RTL, two statuses, normal name tap, cancel, clear");
            } finally {
                ui(()->{if(attached[0]!=null)decor.removeView(attached[0]);});
            }
        }
        check(checked);
    }
    private void testPreviews(boolean before) throws Exception {
        step="settings preview lifecycle";
        String pkg="com.exteragram.messenger.preferences.";
        ViewGroup decor=(ViewGroup)activity.getWindow().getDecorView();
        View[] row={null};
        ui(()->{
            for(String kind:new String[]{"chats.components.StickerShapeCell","chats.components.DoubleTapCell","appearance.components.AvatarCornersPreviewCell"}) {
                Class<?> clazz=type(pkg+kind);
                if(!kind.contains("DoubleTapCell")) continue;
                View v=(View)clazz.getConstructor(android.content.Context.class).newInstance(activity);
                row[0]=v;
                decor.addView(v,new ViewGroup.LayoutParams(dp(340),dp(170)));
                layout(v,dp(340),dp(170));
                save(pixels(v),"preview-taps");
                Method update=clazz.getMethod("updateIcons",int.class,boolean.class);
                for(int n=0;n<6;n++)update.invoke(v,n%3,true);
            }
        });
        SystemClock.sleep(270);
        ui(()->{
            View v=row[0];
            save(pixels(v),"preview-animated");
            decor.removeView(v);
            int count=0;
            for(String fieldName:new String[]{"animator","circleAnimator","circleSizeAnimator"}) {
                try {
                    for(android.animation.ValueAnimator a:(android.animation.ValueAnimator[])field(v,fieldName))
                        if(a!=null && a.isStarted())count++;
                } catch(NoSuchFieldException ignored) {}
            }
            result.putString("preview-animations","active on detach="+count);
            if(!before)check(count==0);
        });
    }
    private void testStickerPacks(boolean baseline) throws Exception {
        step="sticker and emoji tab fixtures";
        Class<?> config=type(ROOT+"MawConfig"), glass=type(ROOT+"MawGlass");
        Method shape=config.getMethod("setInt",String.class,int.class);
        Method rotate=config.getMethod("setBool",String.class,boolean.class);
        Method refresh=glass.getMethod("refreshFastCache");
        int oldShape=(int)config.getMethod("intValue",String.class).invoke(null,"maw_avatar_shape");
        boolean oldRotation=(boolean)config.getMethod("boolValue",String.class).invoke(null,"maw_avatar_rotate");
        ViewGroup decor=(ViewGroup)activity.getWindow().getDecorView();
        android.widget.FrameLayout host=new android.widget.FrameLayout(activity);
        Class<?> ctx=android.content.Context.class, rp=type("org.telegram.ui.ActionBar.Theme$ResourcesProvider");
        Class<?> tab=type("org.telegram.ui.Components.StickerTabView");
        Class<?> image=type("org.telegram.ui.Components.BackupImageView");
        String[] places={"sticker","emoji","group","StickerSetCell","ArchivedStickerSetCell","FeaturedStickerSetCell","FeaturedStickerSetCell2"};
        int n=places.length;
        View[] icons=new View[n]; CountFrames[] counters=new CountFrames[n];
        Bitmap[] ref=new Bitmap[n], snap=new Bitmap[n];
        int side=dp(40);
        try{
            ui(()->{
                shape.invoke(null,"maw_avatar_shape",0);rotate.invoke(null,"maw_avatar_rotate",false);refresh.invoke(null);
                host.setBackgroundColor(0xfff4f4f4);decor.addView(host,new ViewGroup.LayoutParams(dp(325),dp(57)));
                Bitmap photo=Bitmap.createBitmap(160,160,Bitmap.Config.ARGB_8888);
                Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);Canvas canvas=new Canvas(photo);
                p.setShader(new LinearGradient(0,0,160,150,0xff08d1a3,0xff5159bc,Shader.TileMode.CLAMP));canvas.drawPaint(p);
                p.setShader(null);p.setColor(Color.WHITE);canvas.drawCircle(60,58,34,p);canvas.drawCircle(103,105,23,p);
                for(int i=0;i<n;i++) {
                    step="pack "+places[i];
                    Object item;
                    if(i<2) item=tab.getConstructor(ctx,int.class).newInstance(activity,i==0?0:2);
                    else if(i==2){
                        Class<?> strip=type("org.telegram.ui.Components.ScrollSlidingTabStrip"), chat=type("org.telegram.tgnet.TLRPC$Chat");
                        Object tabs=strip.getConstructor(ctx,rp,boolean.class).newInstance(activity,null,true);
                        Object group=type("org.telegram.tgnet.TLRPC$TL_chat").getConstructor().newInstance();
                        assign(group,"id",928334L);assign(group,"title","Набор");
                        strip.getMethod("addStickerTab",chat).invoke(tabs,group);
                        item=((ViewGroup)field(tabs,"tabsContainer")).getChildAt(0);
                    }else{
                        Class<?> cell=type("org.telegram.ui.Cells."+places[i]);
                        if(i==3)item=cell.getConstructor(ctx,int.class).newInstance(activity,0);
                        else if(i==4)item=cell.getConstructor(ctx,boolean.class).newInstance(activity,false);
                        else if(i==5)item=cell.getConstructor(ctx).newInstance(activity);
                        else item=cell.getConstructor(ctx,rp).newInstance(activity,null);
                    }
                    View icon=icons[i]=(View)field(item,"imageView");
                    ((ViewGroup)icon.getParent()).removeView(icon);
                    icon.setVisibility(View.VISIBLE);
                    android.widget.FrameLayout.LayoutParams lp=new android.widget.FrameLayout.LayoutParams(side,side);
                    lp.leftMargin=dp(i*46+4);lp.topMargin=dp(8);host.addView(icon,lp);
                    image.getMethod("setImageBitmap",Bitmap.class).invoke(icon,photo);
                    layout(icon,side,side);
                    org.telegram.messenger.ImageReceiver receiver=(org.telegram.messenger.ImageReceiver)field(icon,"imageReceiver");
                    counters[i]=new CountFrames(); receiver.addDecorator(counters[i]);
                    ref[i]=pixels(icon);check(Color.alpha(ref[i].getPixel(side/2,side/2))>220);
                }
                shape.invoke(null,"maw_avatar_shape",4);rotate.invoke(null,"maw_avatar_rotate",true);refresh.invoke(null);
                for(View icon:icons)icon.invalidate();
            });
            SystemClock.sleep(600);
            ui(()->{for(int i=0;i<n;i++){snap[i]=pixels(icons[i]);counters[i].count=0;}});
            SystemClock.sleep(885);
            ui(()->{
                StringBuilder metrics=new StringBuilder();
                Bitmap sample=Bitmap.createBitmap(dp(325),dp(168),Bitmap.Config.ARGB_8888);
                Canvas c=new Canvas(sample);c.drawColor(0xfff4f4f4);
                boolean ok=true;
                for(int i=0;i<n;i++){
                    int draws=counters[i].count;
                    Bitmap next=pixels(icons[i]);
                    int applied=different(ref[i],snap[i],0,0,side,side), moved=different(snap[i],next,0,0,side,side);
                    metrics.append(places[i]).append("=").append(draws).append("/").append(applied).append("/").append(moved).append(" ");
                    ok&=applied==0 && moved==0 && draws<3;
                    for(int row=0;row<3;row++)c.drawBitmap(row==0?ref[i]:row==1?snap[i]:next,dp(4+i*46),dp(8+row*56),null);
                    next.recycle();snap[i].recycle();
                }
                result.putString("pack-frames-mask-motion",metrics.toString());
                save(sample,baseline?"packs-before":"packs");
                if(!baseline){
                    step="sticker pack motion "+metrics; check(ok);
                    for(int mask=1;mask<=8;mask++){
                        shape.invoke(null,"maw_avatar_shape",mask);refresh.invoke(null);
                        for(int i=0;i<n;i++){Bitmap next=pixels(icons[i]);step="pack "+places[i]+" mask="+mask;
                            check(different(ref[i],next,0,0,side,side)==0);next.recycle();}
                    }
                    result.putString("pack-shapes","8 masks x 7 static cover types OK");
                }
                for(Bitmap bitmap:ref)bitmap.recycle();
            });
        }finally{
            ui(()->{decor.removeView(host);shape.invoke(null,"maw_avatar_shape",oldShape);rotate.invoke(null,"maw_avatar_rotate",oldRotation);refresh.invoke(null);});
        }
    }
    private Bitmap volumeSample(Method shade,boolean dark,float strength) throws Exception {
        Bitmap image=Bitmap.createBitmap(dp(210),dp(86),Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(image);
        shade.invoke(null,c,new RectF(dp(5),dp(5),dp(205),dp(81)),(float)dp(21),dark,strength);
        return image;
    }
    private void testVolume(boolean before) throws Exception {
        ui(()->{
            step="repeatable volume shading";
            Class<?> g=type(ROOT+"MawGlass");
            Method shade=g.getMethod("paintVolumeShading",Canvas.class,RectF.class,float.class,boolean.class,float.class);
            int previous=(int)g.getMethod("currentStyleMode").invoke(null);
            g.getMethod("setStyleMode",int.class).invoke(null,0);
            ArrayList<Paint> paints=new ArrayList<>(),saved=new ArrayList<>();
            for(java.lang.reflect.Field f:g.getDeclaredFields()) if(f.getType()==Paint.class) {
                f.setAccessible(true);Paint paint=(Paint)f.get(null);paints.add(paint);saved.add(new Paint(paint));
            }
            try{
                int diff=0;
                for(boolean dark:new boolean[]{false,true}) {
                    for(Paint paint:paints)paint.setAlpha(255);
                    Bitmap reference=volumeSample(shade,dark,.9f);
                    int visible=0;
                    for(int y=0;y<reference.getHeight();y+=3)for(int x=0;x<reference.getWidth();x+=3)
                        if(Color.alpha(reference.getPixel(x,y))>0)visible++;
                    check(visible>100);
                    volumeSample(shade,dark,.6f).recycle();
                    for(Paint paint:paints)paint.setAlpha(17);
                    Bitmap tinted=volumeSample(shade,dark,.9f);
                    diff+=different(reference,tinted,0,0,reference.getWidth(),reference.getHeight());
                    reference.recycle();tinted.recycle();
                }
                result.putString("glass-alpha","contaminated pixels="+diff+"; nonempty light/dark shading independent of facade paints");
                if(!before)check(diff==0);
            }finally{
                for(int i=0;i<paints.size();i++)paints.get(i).set(saved.get(i));
                g.getMethod("setStyleMode",int.class).invoke(null,previous);
            }
        });
    }
    // Simulate the window between loading an expired row from disk and its HTTP revalidation.
    // No HTTP requests run, even when this test is run on an offline system image.
    private void testLateHeader(boolean before) throws Exception {
        android.content.Context context=getTargetContext();
        check(android.provider.Settings.Global.getInt(context.getContentResolver(),"airplane_mode_on",0)==1);
        Class<?> uc=type("org.telegram.messenger.UserConfig");
        int slot=uc.getField("selectedAccount").getInt(null);
        Object account=uc.getMethod("getInstance",int.class).invoke(null,slot);
        check(field(account,"currentUser")==null);
        long self=8015999401L, peer=8015999402L;
        Object owner=type("org.telegram.tgnet.TLRPC$TL_user").getConstructor().newInstance();
        assign(owner,"id",self);
        Class<?> api=type(ROOT+"MawBannerStore"), header=type(ROOT+"MawProfileBanner"), row=type(ROOT+"MawRowBanner");
        java.lang.reflect.Field running=api.getDeclaredField("running");
        running.setAccessible(true);
        java.io.File folder=new java.io.File(context.getNoBackupFilesDir(),"maw_public_"+slot+"_"+self);
        check(folder.isDirectory()||folder.mkdirs());
        java.io.File file=new java.io.File(folder,peer+".banner");
        Bitmap fixture=Bitmap.createBitmap(1440,820,Bitmap.Config.ARGB_8888);
        fixture.eraseColor(0xff119955);
        try(java.io.DataOutputStream out=new java.io.DataOutputStream(new java.io.FileOutputStream(file))) {
            out.writeLong(345);
            check(fixture.compress(Bitmap.CompressFormat.JPEG,92,out));
        }
        fixture.recycle();
        check(file.setLastModified(System.currentTimeMillis()-4L*86400000L));
        ViewGroup root=(ViewGroup)activity.getWindow().getDecorView();
        View[] holder={null};
        Object[] views=new Object[2];
        int[] widths={0,0};
        boolean[] blocked={false};
        try {
            step="stale row";
            ui(()->{
                check(running.getInt(null)==0);
                running.setInt(null,3);
                blocked[0]=true;
                assign(account,"currentUser",owner);
                assign(account,"clientUserId",self);
                holder[0]=new View(activity);
                root.addView(holder[0],new ViewGroup.LayoutParams(dp(310),dp(87)));
                views[0]=row.getConstructors()[0].newInstance(holder[0],slot,null,null);
                row.getMethod("bind",long.class).invoke(views[0],peer);
            });
            for(int i=0;i<32 && widths[0]==0;i++) {
                SystemClock.sleep(80);
                ui(()->{Bitmap b=(Bitmap)field(views[0],"image"); if(b!=null) widths[0]=b.getWidth();});
            }
            check(widths[0]==768);
            step="profile opened during blocked refresh";
            ui(()->{
                views[1]=header.getConstructor(View.class,int.class,long.class).newInstance(holder[0],slot,peer);
                call(views[1],"resume");
            });
            for(int i=0;i<18 && widths[1]!=1440;i++) {
                SystemClock.sleep(70);
                ui(()->{Bitmap b=(Bitmap)field(views[1],"image"); if(b!=null) widths[1]=b.getWidth();});
            }
            result.putString("banner-promotion","row="+widths[0]+" header="+widths[1]+" offline with HTTP revalidation blocked");
            if(!before) check(widths[1]==1440);
        } finally {
            ui(()->{
                if(views[1]!=null) call(views[1],"dispose");
                if(holder[0]!=null) root.removeView(holder[0]);
                if(blocked[0]) running.setInt(null,0);
                assign(account,"currentUser",null);assign(account,"clientUserId",0L);
                row.getMethod("trimMemory",boolean.class).invoke(null,true);
            });
            file.delete();folder.delete();
        }
    }
    @Override public void onStart() {
        try {
            Class<?> launch = type("org.telegram.ui.LaunchActivity");
            getTargetContext().startActivity(new Intent(Intent.ACTION_MAIN).setClass(getTargetContext(),launch).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            for(int i=0;i<125 && activity==null;i++) {
                SystemClock.sleep(200);
                ui(() -> {
                    Activity a = (Activity)launch.getField("instance").get(null);
                    if (a!=null && a.hasWindowFocus()) activity=a;
                });
            }
            check(activity!=null);
            SystemClock.sleep(2200);
            result.putString("platform","Android "+Build.VERSION.RELEASE+" API "+Build.VERSION.SDK_INT);
            if (qa != null && (qa.endsWith("10") || qa.endsWith("11") || qa.endsWith("12") || qa.endsWith("13") || qa.endsWith("14") || qa.endsWith("15") || qa.endsWith("16") || qa.endsWith("17"))) {
                step = qa;
                switch (qa) {
                    case "shortcuts17": Task17Checks.run(this, activity); break;
                    case "sections16": Task16Checks.sections(this, activity); break;
                    case "menu16": Task16Checks.menu(this, activity); break;
                    case "palette16": Task16Checks.palette(this, activity); break;
                    case "hub16": Task16Checks.hub(this, activity); break;
                    case "unifiedprofile15": Task15Checks.real(this, activity, true, true); break;
                    case "realprofile15": Task15Checks.real(this, activity); break;
                    case "staticprofile15": Task15Checks.real(this, activity, false); break;
                    case "cleanprofile15": Task15Checks.cleanup(this); break;
                    case "ownership15": Task15Checks.ownership(this, activity); break;
                    case "crossfade15": Task15Checks.crossfade(this, activity); break;
                    case "popup14": case "heldmenu14": case "focus14": case "liveglass14": case "liveedge14": case "trim14": case "nativeglass14": Task14Checks.run(this, activity, qa); break;
                    case "buttons13": case "banner13": case "header13": case "rounding13": case "wallpaper13": case "sharing13": case "edge13": case "motion13": case "scene13": case "projection13": Task13Checks.run(this, activity, qa); break;
                    case "tabs12": case "lens12": case "topics12": case "surface12": case "profile12": case "gifts12": case "fade12": case "coverage12": case "topicrows12": case "neutral12": case "shared12": Task12Checks.run(this, activity, qa); break;
                    case "bot10": ui(() -> BotGlassChecks.run(activity)); break;
                    case "brightness11": case "attach11": case "empty11": case "alpha11":
                        Task11MaterialChecks.run(this, activity, qa); break;
                    case "transition11": Task10IntegrationChecks.runFrozen(this, activity); break;
                    case "metrics10": result.putString("frame-budgets", GlassFrameMetrics.run(this, activity)); break;
                    case "lensmetrics12": result.putString("frame-budgets", GlassFrameMetrics.runLens(this, activity)); break;
                    case "producermetrics13": result.putString("frame-budgets", Task13Checks.producerMetrics(this, activity)); break;
                    case "backdrop10": GlassBackdropChecks.run(this, activity); break;
                    case "controls10": GlassMaterialChecks.controls(this, activity); break;
                    case "settings10": SettingsGlassChecks.run(this, activity); break;
                    case "style10": Style10Checks.run(this, activity); break;
                    case "material10": GlassMaterialChecks.run(); break;
                    case "dialog10": DialogGlassChecks.run(this, activity); break;
                    case "chat10": ChatGlassChecks.run(this, activity); break;
                    case "window10": WindowGlassChecks.run(this, activity); break;
                    case "custom10": Task10IntegrationChecks.runCustom(this, activity); break;
                    case "integration10": Task10IntegrationChecks.run(this, activity); break;
                    case "tabs10": TabTransitionChecks.run(this, activity); break;
                    case "phase10": StudioPhaseChecks.run(this, activity); break;
                    default: throw new IllegalArgumentException("Unknown test " + qa);
                }
                result.putString("status", "OK");
                finish(-1, result);
                return;
            }
            if ("policy9".equals(qa)) {
                step = "Release app flags";
                int flags = getTargetContext().getApplicationInfo().flags;
                check((flags & (android.content.pm.ApplicationInfo.FLAG_ALLOW_BACKUP
                        | android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)) == 0);
                step = "Release HTTP policy";
                android.security.NetworkSecurityPolicy policy = android.security.NetworkSecurityPolicy.getInstance();
                for (String host : new String[]{"localhost", "127.0.0.1"}) {
                    check(policy.isCleartextTrafficPermitted(host));
                }
                for (String host : new String[]{"example.com", "sub.localhost", "127.0.0.2", "192.168.1.1", "::1"}) {
                    check(!policy.isCleartextTrafficPermitted(host));
                }
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("send9".equals(qa)) {
                step = "MawGram send icon";
                ui(() -> SendBrandChecks.run(activity));
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("login9".equals(qa)) {
                step = "MawGram phone login";
                ui(() -> LoginBrandChecks.run(activity));
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("egl".equals(qa)) {
                step = "EGL lifecycle";
                MawEglChecks.run(this);
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("surface-window".equals(qa)) {
                step = "Studio SurfaceView and Window";
                StudioSurfaceChecks.runWindow(this, activity, result);
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("egl-readback".equals(qa)) {
                step = "EGL ImageReader interoperability";
                EglReadbackChecks.run(result);
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("integration9".equals(qa)) {
                step = "wallpaper composition";
                Task9IntegrationChecks.run(this, activity);
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("banners".equals(qa)) {
                testBanner();result.putString("status","OK");finish(-1,result);return;
            }
            if ("surface".equals(qa)) {
                step = "studio surface";
                testSurface();result.putString("status","OK");finish(-1,result);return;
            }
            if ("settings".equals(qa)) {
                ui(this::testRows);ui(this::testRegistry);
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("before".equals(qa) || "avatars".equals(qa)) {
                testAvatars("before".equals(qa));
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("packs".equals(qa) || "packs-before".equals(qa)) {
                testStickerPacks("packs-before".equals(qa));result.putString("status","OK");finish(-1,result);return;
            }
            if ("late".equals(qa) || "late-before".equals(qa)) {
                testLateHeader("late-before".equals(qa));result.putString("status","OK");finish(-1,result);return;
            }
            if ("volume".equals(qa) || "volume-before".equals(qa)) {
                testVolume("volume-before".equals(qa));result.putString("status","OK");finish(-1,result);return;
            }
            if ("preview".equals(qa) || "preview-before".equals(qa)) {
                testPreviews("preview-before".equals(qa));result.putString("status","OK");finish(-1,result);return;
            }
            if ("personaldog".equals(qa)) {
                testPersonalDog();result.putString("status","OK");finish(-1,result);return;
            }
            if ("dog".equals(qa)) {
                testDevelopers();testUpdateSticker();
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("developers".equals(qa)) {
            ui(()->{
                org.telegram.messenger.LocaleController locale=org.telegram.messenger.LocaleController.getInstance();
                org.telegram.messenger.LocaleController.LocaleInfo ru=locale.getLanguageFromDict("ru");
                if(ru!=null) locale.applyLanguage(ru,false,true,org.telegram.messenger.UserConfig.selectedAccount);
            });
                testDevelopers();result.putString("status","OK"); finish(-1,result); return;
            }
            if ("gifts".equals(qa)) {
                testGifts();result.putString("status","OK"); finish(-1,result); return;
            }
            if ("config".equals(qa) || "config-before".equals(qa)) {
                testConfig("config-before".equals(qa));
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("public-dev".equals(qa) || "rebind-before".equals(qa) || "logout".equals(qa)) {
                testPublicProfile(false,true);result.putString("status","OK");finish(-1,result);return;
            }
            if ("public".equals(qa)||"public-before".equals(qa)) {
                testPublicProfile("public-before".equals(qa));
                result.putString("status","OK"); finish(-1,result); return;
            }
            if ("plugins".equals(qa) || "plugins-before".equals(qa)) {
                testPlugins("plugins-before".equals(qa));
                result.putString("status","OK");finish(-1,result);return;
            }
            if ("full".equals(qa) || "standard".equals(qa)) testConfig(false);
            step="offline cache fixtures";
            if (!"ui".equals(qa)) org.telegram.messenger.SmartChecks.run(getTargetContext(),result);
            if ("scheduler".equals(qa) || "standard".equals(qa) || "full".equals(qa)) {
                step="isolated cleaner";
                org.telegram.messenger.SmartChecks.scheduler(getTargetContext(),result);
            }
            if ("disk".equals(qa) || "scheduler".equals(qa)) {
                result.putString("status","OK");
                finish(-1,result);
                return;
            }
            step="default settings";
            ui(this::testDefaults);
            ui(()->{
                org.telegram.messenger.LocaleController locale=org.telegram.messenger.LocaleController.getInstance();
                org.telegram.messenger.LocaleController.LocaleInfo ru=locale.getLanguageFromDict("ru");
                if(ru!=null) locale.applyLanguage(ru,false,true,org.telegram.messenger.UserConfig.selectedAccount);
            });
            testAvatars(false);
            testStickerPacks(false);
            testPreviews(false);
            testVolume(false);
            testLateHeader(false);
            testUpdateSticker();
            testBanner();
            testPublicProfile(false);
            testPublicProfile(false,true);
            testGifts();
            testDevelopers();
            testMemory();
            testPlugins(false);
            if (Build.VERSION.SDK_INT<33) {
                step="links";
                ui(this::testLinks);
                step="markup";
                ui(this::testMarkup);
                testRainbowFrames();
                step="contrast";
                ui(this::testRowContrast);
                step="wallpapers";
                testStudio();
                studioFrame.recycle();
                ui(() -> {
                    Class<?> glass=type(ROOT+"MawGlass");
                    Method set=glass.getMethod("setStyleMode",int.class);
                    int initial=(int)glass.getMethod("currentStyleMode").invoke(null);
                    try {
                        set.invoke(null,4);
                        check((int)glass.getMethod("currentStyleMode").invoke(null)==0);
                        testControls();
                    } finally { set.invoke(null,initial); }
                });
                result.putString("status","OK");
                finish(-1,result);
                return;
            }
            if (!"full".equals(qa)) {
                step="links";
                ui(this::testLinks);
                step="rows";
                ui(this::testRows);
                step="markup";
                ui(this::testMarkup);
                testRainbowFrames();
                step="contrast";
                ui(this::testRowContrast);
                step="forum";
                ui(this::testForum);
                result.putString("status","OK");
                finish(-1,result);
                return;
            }
            step="navigation";
            ui(() -> {
                View tabs=find(activity.getWindow().getDecorView(),"org.telegram.ui.MainTabsLayout");
                if (tabs!=null) {
                    int[] loc=new int[2];
                    tabs.getLocationOnScreen(loc);
                    float density=tabs.getResources().getDisplayMetrics().density;
                    result.putString("tabs","width dp "+Math.round(tabs.getWidth()/density)+", wrapper left dp "+Math.round(loc[0]/density));
                }
            });
            step="links";
            ui(this::testLinks);
            step="markup";
            ui(this::testMarkup);
            testRainbowFrames();
            step="contrast";
            ui(this::testRowContrast);
            step="forum";
            ui(this::testForum);
            step="rows";
            ui(this::testRows);
            ui(this::testRegistry);
            step="native settings";
            testNativeSettings();
            step="studio";
            testStudio();
            step="gifts";
            step="modes";
            testStyles();
            step="surface";
            testSurface();
            SystemClock.sleep(500);
            if(fixtureDialogs!=null) ui(()->call(fixtureDialogs,"onFragmentDestroy"));
            result.putString("status","OK");
            finish(-1,result);
        } catch(Throwable error) {
            String desc=step;
            android.util.Log.e("MawChecks", step, error);
            while(error!=null) {
                desc+=" "+error.getClass().getSimpleName();
                if(error.getStackTrace().length>0) desc+=":"+error.getStackTrace()[0].getLineNumber();
                error=error.getCause();
            }
            result.putString("failed",desc);
            finish(0,result);
        }
    }
}
