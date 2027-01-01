package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.ViewGroup;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawHeaderButtonsView;
import com.exteragram.messenger.maw.MawQuickChatsBarView;
import com.exteragram.messenger.maw.style.GlassStyleEngine;
import com.exteragram.messenger.maw.style.StyleSettings;

import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.HashMap;

/** Old preference values must still give a usable slider across the frosted tint range. */
public final class GlassMaterialChecks {
    public static void run() {
        for (boolean dark : new boolean[]{false, true}) {
            GlassStyleEngine glass = GlassStyleEngine.INSTANCE;
            for (int bubble = 20; bubble <= 95; bubble++) {
                StyleSettings settings = new StyleSettings(0xffa6979c, 32, bubble, true, true, 18, 30);
                int incoming = Color.alpha(glass.bubbleColor(settings, dark, false, false));
                int shown = glass.tintPercent((bubble - 20) / 75f);
                if (shown != Math.round(incoming * 100f / 255f))
                    throw new AssertionError("Bubble text=" + shown + "% fill=" + incoming);
                for (boolean outgoing : new boolean[]{true, false}) {
                    for (boolean selected : new boolean[]{true, false}) {
                        int value = Color.alpha(glass.bubbleColor(settings, dark, outgoing, selected));
                        if (value < incoming || value > 81)
                            throw new AssertionError("Selected or outgoing fill=" + value + " base=" + incoming);
                    }
                }
            }
            for (boolean search : new boolean[]{false, true}) {
                int previous = -1;
                int levels = 0;
                for (int opacity = 15; opacity <= 85; ++opacity) {
                    StyleSettings settings = new StyleSettings(0xffa6979c, opacity, 54, true, true, 18, 30);
                    GlassStyleEngine engine = GlassStyleEngine.INSTANCE;
                    int alpha = (search ? engine.search(settings, dark) : engine.card(settings, dark)) >>> 24;
                    if (alpha < 36 || alpha > 81 || alpha < previous) {
                        throw new AssertionError("Glass " + (search ? "search" : "card")
                                + " dark=" + dark + " slider=" + opacity + " alpha=" + alpha);
                    }
                    int shown = engine.tintPercent((opacity - 15) / 70f);
                    if (shown != Math.round(alpha * 100f / 255f))
                        throw new AssertionError("Panel text=" + shown + "% fill=" + alpha);
                    if (alpha != previous) ++levels;
                    previous = alpha;
                }
                if (levels < 30) throw new AssertionError("Glass slider has only " + levels + " tint levels");
            }
        }
    }

    public static void controls(Instrumentation test, Activity activity) {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> {
            HashMap<String, Object> original = new HashMap<>();
            for (String key : new String[]{"maw_glass", "maw_glass_border", "maw_quick_bar_enabled", "maw_rail_header"})
                original.put(key, MawConfig.boolValue(key));
            original.put("maw_header_buttons", MawConfig.stringValue("maw_header_buttons"));
            ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();
            MawQuickChatsBarView quick = null;
            try {
                MawConfig.setBool("maw_glass", true);
                MawConfig.setBool("maw_glass_border", true);
                MawConfig.setBool("maw_rail_header", false);
                MawConfig.setBool("maw_quick_bar_enabled", true);
                MawConfig.setString("maw_header_buttons", "saved,quick_bar");
                MawHeaderButtonsView header = new MawHeaderButtonsView(activity, new BaseFragment() {});
                ViewGroup row = (ViewGroup) header.getChildAt(0);
                button("saved", row.getChildAt(0).getBackground());
                button("active quick bar", row.getChildAt(1).getBackground());
                quick = new MawQuickChatsBarView(activity, UserConfig.selectedAccount, id -> {}, null);
                root.addView(quick);
                button("add quick chat", quick.getChildAt(quick.getChildCount() - 1).getBackground());
            } catch (Throwable t) {
                failure[0] = t;
            } finally {
                if (quick != null) root.removeView(quick);
                MawConfig.setValues(original);
            }
        });
        if (failure[0] != null) throw new AssertionError("Glass controls", failure[0]);
    }

    private static void button(String label, Drawable background) {
        Bitmap image = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        try {
            background.setBounds(0, 0, 64, 64);
            background.draw(new Canvas(image));
            int alpha = Color.alpha(image.getPixel(32, 32));
            if (alpha < 36 || alpha > 81 || Color.alpha(image.getPixel(0, 32)) <= Color.alpha(image.getPixel(63, 32)))
                throw new AssertionError(label + " alpha=" + alpha + " or missing rim");
        } finally {
            image.recycle();
        }
    }
}
