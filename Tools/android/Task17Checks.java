package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.*;
import android.widget.*;
import com.exteragram.messenger.components.ActionRow;
import com.exteragram.messenger.maw.*;
import com.exteragram.messenger.utils.chats.GlassMenuHelper;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.Components.*;
import org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory;
import java.util.*;

/** A detached message shortcut row must inherit its popup's fill, rounded contour and rim. */
public final class Task17Checks {
    public static void run(Instrumentation t, Activity a) throws Exception {
        LinkedHashMap<String,Object>[] saved=new LinkedHashMap[]{null};
        Theme.ThemeInfo oldTheme=Theme.getCurrentTheme();
        try {
            Task12Checks.ui(t,()->{
                saved[0]=Task14Checks.setup();
                saved[0].put("maw_glass_border",MawConfig.boolValue("maw_glass_border"));
                MawConfig.setBool("maw_glass_border",true);
            });
            for(String theme:new String[]{"Dark Blue","Blue"}) {
                Task12Checks.ui(t,()->Theme.applyTheme(Theme.getTheme(theme),false,false));
                for(boolean blur:new boolean[]{false,true}) check(t,a,blur,theme);
            }
            Task12Checks.ui(t,()->MawConfig.setBool("maw_glass",false));
            check(t,a,false,"Blue-base");
        } finally {
            Task12Checks.ui(t,()->{Theme.applyTheme(oldTheme,false,false);if(saved[0]!=null)MawConfig.setValues(saved[0]);MawGlass.invalidateCache();});
        }
    }
    static Bitmap pixels(Drawable drawable,int w,int h) {
        Bitmap image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        drawable.setBounds(0,0,w,h);drawable.draw(new Canvas(image));return image;
    }
    static void check(Instrumentation t,Activity a,boolean blur,String theme)throws Exception {
        Task12Checks.ui(t,()->{
            int panelRes=a.getResources().getIdentifier("popup_fixed_alert4","drawable",a.getPackageName());
            ActionBarPopupWindow.ActionBarPopupWindowLayout upper=new ActionBarPopupWindow.ActionBarPopupWindowLayout(a,panelRes,null);
            if(blur) GlassMenuHelper.applyToPopup(new BlurredBackgroundDrawableViewFactory(new Task15Checks.Translucent(0)),null,upper);
            else upper.setBackgroundColor(Theme.getColor(Theme.key_actionBarDefaultSubmenuBackground));
            ChatScrimPopupContainerLayout container=new ChatScrimPopupContainerLayout(a);
            container.addView(upper,new LinearLayout.LayoutParams(320,180));container.setPopupWindowLayout(upper);
            FrameLayout lower=new FrameLayout(a);
            // Existing ChatActivity fallback before registration with its owning popup.
            Drawable legacy=a.getDrawable(panelRes).mutate();
            legacy.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_actionBarDefaultSubmenuBackground),PorterDuff.Mode.MULTIPLY));
            lower.setBackground(blur?GlassMenuHelper.createPanelBackground(upper.getGlassBackgroundFactory(),null,lower):legacy);
            List<ActionRow.ActionItem> actions=new ArrayList<>();
            int[] clicks={0};
            for(String name:new String[]{"msg_reply_small","msg_delete","msg_copy_filled","msg_forward","msg_pin"})actions.add(new ActionRow.ActionItem(a.getResources().getIdentifier(name,"drawable",a.getPackageName()),true,v->clicks[0]++));
            ActionRow actionRow=new ActionRow(a,null,actions,true);
            lower.addView(actionRow,new FrameLayout.LayoutParams(-1,org.telegram.messenger.AndroidUtilities.dp(56)));
            container.addView(lower,new LinearLayout.LayoutParams(320,-2));container.applyViewBottom(lower);
            Bitmap top=pixels(upper.getBackgroundDrawable(),320,180),bottom=pixels(lower.getBackground(),320,180);
            try {
                Task13Checks.save(a,bottom,"shortcut17-"+theme+"-"+blur);
                if(!blur) {
                    double difference=0;int count=0;
                    for(int y=0;y<180;y++)for(int x=0;x<320;x++) {
                        int first=top.getPixel(x,y),second=bottom.getPixel(x,y);
                        for(int shift:new int[]{0,8,16,24}){difference+=Math.abs(((first>>>shift)&255)-((second>>>shift)&255));count++;}
                    }
                    difference/=count;
                    if(difference>1)throw new AssertionError("Detached shortcuts do not share popup material/rounded rim: theme="+theme+", RGBA difference="+difference);
                } else {
                    int inset=org.telegram.messenger.AndroidUtilities.dp(8),center=160;
                    int fill=bottom.getPixel(center,90),rim=bottom.getPixel(center,inset);
                    int delta=Math.abs(Color.alpha(fill)-Color.alpha(rim))+Math.abs(Color.red(fill)-Color.red(rim))+Math.abs(Color.green(fill)-Color.green(rim))+Math.abs(Color.blue(fill)-Color.blue(rim));
                    if(delta<12)throw new AssertionError("Detached glass actions have no visible rim: "+theme+", delta="+delta);
                    if(Color.alpha(fill)<190)throw new AssertionError("Detached actions lost their readable background");
                }
                int width=org.telegram.messenger.AndroidUtilities.dp(320);
                lower.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(org.telegram.messenger.AndroidUtilities.dp(120),View.MeasureSpec.AT_MOST));
                lower.layout(0,0,width,lower.getMeasuredHeight());
                ViewGroup buttons=(ViewGroup)actionRow.getChildAt(0);
                if(buttons.getChildCount()!=5)throw new AssertionError("Shortcut actions disappeared");
                int previousRight=0;
                for(int i=0;i<buttons.getChildCount();i++) {
                    View button=buttons.getChildAt(i);
                    if(button.getWidth()<org.telegram.messenger.AndroidUtilities.dp(48)||button.getLeft()<previousRight||button.getRight()>buttons.getWidth()||button.getTop()<0||button.getBottom()>buttons.getHeight())
                        throw new AssertionError("Shortcut touch target clipped or overlapping: "+i);
                    previousRight=button.getRight();
                    if(!button.performClick())throw new AssertionError("Shortcut lost click handler: "+i);
                    // Snapshot the settled state; this detached fixture does not run entrance animations.
                    button.animate().cancel();button.setAlpha(1f);button.setTranslationX(0);
                }
                if(clicks[0]!=5)throw new AssertionError("Shortcut callbacks changed");
                Bitmap row=Bitmap.createBitmap(width,lower.getMeasuredHeight(),Bitmap.Config.ARGB_8888);
                try {lower.draw(new Canvas(row));Task13Checks.save(a,row,"shortcutrow17-"+theme+"-"+blur);}
                finally {row.recycle();}
                android.util.Log.i("MawChecks","Shortcut panel matches: theme="+theme+" blur="+blur);
            } finally {top.recycle();bottom.recycle();}
        });
    }
}
