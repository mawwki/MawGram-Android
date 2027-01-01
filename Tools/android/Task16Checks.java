package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import org.telegram.ui.ActionBar.*;
import org.telegram.ui.Components.ColorPicker;
import com.exteragram.messenger.maw.*;
import java.util.*;
import java.lang.reflect.*;

/** Real settings screens, native color controls, saved routes and detached menu material. */
public final class Task16Checks {
    static final class Fixture {
        final Activity activity; final BaseFragment screen; final ActionBarLayout layout;
        Fixture(Activity a, BaseFragment s) {
            activity=a;screen=s;layout=new ActionBarLayout(a,false);layout.setFragmentStack(new ArrayList<>());
        }
        void close(Instrumentation t)throws Exception {
            Task12Checks.ui(t,()->{if(screen.getVisibleDialog()!=null)screen.getVisibleDialog().dismiss();layout.removeAllFragments();((ViewGroup)activity.getWindow().getDecorView()).removeView(layout);});
        }
    }
    static Fixture open(Instrumentation t,Activity a,BaseFragment s)throws Exception {
        Fixture[] holder={null};
        Task12Checks.ui(t,()->{
            Fixture f=holder[0]=new Fixture(a,s);
            ((ViewGroup)a.getWindow().getDecorView()).addView(f.layout,new FrameLayout.LayoutParams(-1,-1));
            if(!f.layout.presentFragment(new INavigationLayout.NavigationParams(s).setNoAnimation(true)))throw new AssertionError("Settings rejected");
        });
        Task14Checks.await(t,"Settings not ready",()->s.getFragmentView()!=null&&s.getFragmentView().isLaidOut()&&!holder[0].layout.isTransitionAnimationInProgress());
        return holder[0];
    }
    static <T> T find(View root,Class<T> type) {
        if(type.isInstance(root))return type.cast(root);
        if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++){
            T result=find(((ViewGroup)root).getChildAt(i),type);if(result!=null)return result;
        }
        return null;
    }
    static View swatch(View root,String hex) {
        if(hex.contentEquals(root.getContentDescription()==null?"":root.getContentDescription())&&root instanceof FrameLayout&&root.isClickable())return root;
        if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++){
            View result=swatch(((ViewGroup)root).getChildAt(i),hex);if(result!=null)return result;
        }
        return null;
    }
    static void invoke(Object target,String name,Class<?>[] types,Object... args)throws Exception {
        Method method=target.getClass().getDeclaredMethod(name,types);method.setAccessible(true);method.invoke(target,args);
    }
    public static void hub(Instrumentation t,Activity a)throws Exception {
        try(FixtureClose f=new FixtureClose(t,open(t,a,new com.exteragram.messenger.maw.ui.MawMainPreferencesActivity()))){
            BaseFragment screen=f.fixture.screen;
            Task12Checks.ui(t,()->{
                List<?> tiles=(List<?>)Task13Checks.field(screen.getClass(),"allTiles").get(screen);
                List<String> actual=new ArrayList<>();
                for(Object tile:tiles)actual.add((String)Task13Checks.field(tile.getClass(),"route").get(tile));
                List<String> expected=Arrays.asList("visual","messages","translate","privacy","network","guard","updates","effects");
                if(!actual.equals(expected))throw new AssertionError("Desktop categories/order: expected "+expected+", got "+actual);
                View other=(View)Task13Checks.field(screen.getClass(),"otherRow").get(screen);
                LinearLayout grid=(LinearLayout)Task13Checks.field(screen.getClass(),"gridContainer").get(screen);
                if(other.getVisibility()!=View.VISIBLE||grid.getChildCount()!=4)throw new AssertionError("Expected 2x4 grid and ninth Other row");
                EditText search=find(screen.getFragmentView(),EditText.class);search.setText("quick bar");
                if(grid.getChildCount()==0)throw new AssertionError("Moved quick bar settings disappeared from search");
                search.setText("");
            });
            Task13Checks.commit(t,f.fixture.layout,f.fixture.layout::invalidate);
            Task13Checks.save(a,t.getUiAutomation().takeScreenshot(),"settings-hub16");
        }
    }
    static final class FixtureClose implements AutoCloseable {
        final Instrumentation t;final Fixture fixture;
        FixtureClose(Instrumentation t,Fixture f){this.t=t;fixture=f;}
        public void close()throws Exception{fixture.close(t);}
    }
    public static void menu(Instrumentation t,Activity a)throws Exception {
        Task12Checks.ui(t,()->{
            LinkedHashMap<String,Object> saved=Task14Checks.setup();
            try{
                for(boolean dark:new boolean[]{true,false}){
                    Theme.ResourcesProvider provider=new Theme.ResourcesProvider(){
                        public int getColor(int key){return Theme.getColor(key);}
                        public boolean isDark(){return dark;}
                    };
                    org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory factory=new org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory(new Task15Checks.Translucent(0));
                    org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable panel=com.exteragram.messenger.utils.chats.GlassMenuHelper.createPanelBackground(factory,provider,new View(a));
                    org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable fill=com.exteragram.messenger.utils.chats.GlassMenuHelper.createFill(factory,provider,new View(a));
                    int pc=Task13Checks.field(panel.getClass(),"backgroundColor").getInt(panel);
                    int fc=Task13Checks.field(fill.getClass(),"backgroundColor").getInt(fill);
                    if(Color.alpha(pc)<196||pc!=fc)throw new AssertionError("Unreadable detached menu actions: dark="+dark+", panel="+Integer.toHexString(pc)+", fill="+Integer.toHexString(fc));
                    if(Color.alpha(pc)==255)throw new AssertionError("Glass became fully opaque");
                    MawConfig.setBool("maw_glass",false);
                    if(com.exteragram.messenger.utils.chats.GlassMenuHelper.scrimMenuBackground(provider).getGlassTintOpacity()!=-1f)throw new AssertionError("Menu tint overrides non-glass theme");
                    MawConfig.setBool("maw_glass",true);
                }
            }finally{MawConfig.setValues(saved);}
        });
    }
    public static void palette(Instrumentation t,Activity a)throws Exception {
        testPicker(t,a,new com.exteragram.messenger.maw.ui.MawCustomizationPreferencesActivity(),"maw_bg_gradient_start","gradient",screen->{
            invoke(screen,"showColorDialog",new Class[]{android.content.Context.class,String.class,int.class},a,"maw_bg_gradient_start",Color.RED);
        });
        testPicker(t,a,new com.exteragram.messenger.maw.ui.MawCustomizationPreferencesActivity(),"maw_bg_gradient_end","gradient-end",screen->{
            invoke(screen,"showColorDialog",new Class[]{android.content.Context.class,String.class,int.class},a,"maw_bg_gradient_end",Color.BLUE);
        });
        testPicker(t,a,new com.exteragram.messenger.maw.ui.MawGlassPreferencesActivity(),"maw_accent_color","accent",screen->{
            invoke(screen,"showCustomColorDialog",new Class[]{android.content.Context.class},a);
        });
        testPicker(t,a,new com.exteragram.messenger.maw.ui.MawCategoryPreferencesActivity(5,0),"maw_studio_bg_accent","studio",screen->{
            Class<?> type=a.getClassLoader().loadClass("com.exteragram.messenger.maw.ui.MawStudioOptions");
            invoke(type.getField("INSTANCE").get(null),"showAccent",new Class[]{BaseFragment.class,android.content.Context.class},screen,a);
        });
    }
    interface Show {void run(BaseFragment screen)throws Exception;}
    static void testPicker(Instrumentation t,Activity a,BaseFragment screen,String key,String label,Show show)throws Exception {
        String before=MawConfig.stringValue(key);
        try(FixtureClose f=new FixtureClose(t,open(t,a,screen))){
            Task12Checks.ui(t,()->show.run(screen));
            // The old gradient dialog was unowned; inspect all windows for the red baseline.
            Task12Checks.ui(t,()->{
                ColorPicker picker=null;
                for(View window:android.view.inspector.WindowInspector.getGlobalWindowViews()){
                    picker=find(window,ColorPicker.class);if(picker!=null)break;
                }
                if(picker==null)throw new AssertionError(label+" still opens only a HEX input");
                View add=(View)Task13Checks.field(ColorPicker.class,"addButton").get(picker);
                View clear=(View)Task13Checks.field(ColorPicker.class,"clearButton").get(picker);
                if(add.getVisibility()!=View.GONE||clear.getVisibility()!=View.GONE)
                    throw new AssertionError(label+" exposes multiple-color controls in a single-color dialog");
                if(!before.equals(MawConfig.stringValue(key)))throw new AssertionError("Opening palette changed saved color");
                AlertDialog dialog=(AlertDialog)screen.getVisibleDialog();
                View target=swatch(dialog.getWindow().getDecorView(),"#4CC9F0");
                if(target==null)throw new AssertionError("Visual preset missing");target.performClick();
                if(!before.equals(MawConfig.stringValue(key)))throw new AssertionError("Draft saved before Apply");
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            });
            Task12Checks.ui(t,()->{
                if(!before.equals(MawConfig.stringValue(key)))throw new AssertionError("Cancel saved draft");
                show.run(screen);
                AlertDialog dialog=(AlertDialog)screen.getVisibleDialog();
                swatch(dialog.getWindow().getDecorView(),"#4CC9F0").performClick();
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                if(!"#4CC9F0".equals(MawConfig.stringValue(key)))throw new AssertionError("Preset not applied: "+key);
            });
            Task12Checks.ui(t,()->{
                show.run(screen);
                AlertDialog dialog=(AlertDialog)screen.getVisibleDialog();
                ColorPicker picker=find(dialog.getWindow().getDecorView(),ColorPicker.class);
                EditText[] fields=(EditText[])Task13Checks.field(ColorPicker.class,"colorEditText").get(picker);
                fields[1].setText("12AB34");
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                if(!"#12AB34".equals(MawConfig.stringValue(key)))throw new AssertionError("HEX not synchronized with visual selection");
                show.run(screen);
                dialog=(AlertDialog)screen.getVisibleDialog();
                if(label.equals("studio")){
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
                    if(!MawConfig.stringValue(key).isEmpty())throw new AssertionError("Studio automatic color reset broken");
                }
            });
            Task13Checks.commit(t,f.fixture.layout,f.fixture.layout::invalidate);
            if(label.equals("gradient"))Task13Checks.save(a,t.getUiAutomation().takeScreenshot(),"color-palette16");
        }finally{Task12Checks.ui(t,()->{MawConfig.setString(key,before);MawGlass.syncMd3Palette();MawGlass.notifyStyleChanged();});}
    }
    public static void sections(Instrumentation t,Activity a)throws Exception {
        Task12Checks.ui(t,()->{
            Class<?> type=com.exteragram.messenger.preferences.GeneralPreferencesActivity.class;
            Class<?> section=Class.forName(type.getName()+"$Section");
            Set<Integer> all=new HashSet<>(),union=new HashSet<>();
            for(Object value:section.getEnumConstants()){
                BaseFragment screen=(BaseFragment)type.getConstructor(section).newInstance(value);
                screen.createActionBar(a);
                invoke(screen,"initializeOptionStrings",new Class[0]);
                ArrayList<org.telegram.ui.Components.UItem> items=new ArrayList<>();
                org.telegram.ui.Components.UniversalAdapter adapter=new org.telegram.ui.Components.UniversalAdapter(
                    new org.telegram.ui.Components.RecyclerListView(a),a,screen.getCurrentAccount(),screen.getClassGuid(),(rows,owner)->{},null);
                invoke(screen,"fillItems",new Class[]{ArrayList.class,org.telegram.ui.Components.UniversalAdapter.class},items,adapter);
                Set<Integer> ids=new HashSet<>();for(org.telegram.ui.Components.UItem item:items)if(item.id>0)ids.add(item.id);
                String name=value.toString();
                if(name.equals("ALL"))all.addAll(ids);
                else{
                    for(int id:ids)if(!union.add(id))throw new AssertionError("Setting duplicated across semantic sections: "+id);
                    if(name.equals("TRANSLATION")&&(ids.size()!=5||Collections.max(ids)>5))throw new AssertionError("Translation contains unrelated controls: "+ids);
                }
                screen.onFragmentDestroy();
            }
            if(!all.equals(union))throw new AssertionError("General settings lost during redistribution: "+all+" vs "+union);
            String[][] aliases={{"input/maw_quick_bar_enabled","navigation/maw_quick_bar_enabled"},{"other/maw_lite_hide_wallet","navigation/maw_lite_hide_wallet"},{"network/fast_start","optimization/fast_start"}};
            for(String[] alias:aliases)if(!alias[1].equals(MawSetupLinks.normalize(alias[0])))throw new AssertionError("Saved route broken: "+alias[0]);
        });
    }
}
