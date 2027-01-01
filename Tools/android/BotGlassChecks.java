package local.mawgram.glass;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.tgnet.tl.TL_keyboard;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.Text;
import org.telegram.ui.bots.BotCommandsMenuView;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;

/** Isolate button tint from the underlying chat and exercise a per-chat service paint. */
final class BotGlassChecks {
    private static final class Provider implements Theme.ResourcesProvider {
        final Paint service = new Paint();
        Provider() { service.setColor(0xc8465566); }
        @Override public int getColor(int key) { return 0xff224466; }
        @Override public Paint getPaint(String name) { return service; }
    }

    static void run(Activity activity) throws Exception {
        LinkedHashMap<String,Object> saved = new LinkedHashMap<>();
        for (String key : new String[]{"maw_glass", "maw_base_md3", "md3", "maw_glass_unified_bg"})
            saved.put(key, MawConfig.boolValue(key));
        Bitmap pixels = Bitmap.createBitmap(640, 256, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(pixels);
        StringBuilder failures = new StringBuilder();
        try {
            Provider provider = new Provider();
            Class<?> type = Class.forName("org.telegram.ui.Cells.BotButton");
            Constructor<?> ctor = type.getDeclaredConstructor(Runnable.class);
            ctor.setAccessible(true);
            Object button = ctor.newInstance((Runnable) () -> {});
            Field title = type.getDeclaredField("title");
            title.setAccessible(true);
            title.set(button, new Text("OK", 12f));
            Field command = type.getDeclaredField("button");
            command.setAccessible(true);
            command.set(button, new TL_keyboard.TL_keyboardInlineButton());
            Method draw = type.getDeclaredMethod("draw", View.class, Canvas.class, RectF.class, boolean.class,
                    boolean.class, boolean.class, Theme.ResourcesProvider.class);
            draw.setAccessible(true);
            BotCommandsMenuView menu = new BotCommandsMenuView(activity);
            menu.measure(View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(256, View.MeasureSpec.AT_MOST));
            menu.layout(0, 0, menu.getMeasuredWidth(), menu.getMeasuredHeight());
            MawConfig.setBool("maw_glass_unified_bg", false);
            for (int style : new int[]{3, 0, 1, 2, 3}) {
                MawConfig.setBool("maw_glass", style == 0);
                MawConfig.setBool("maw_base_md3", style == 2);
                MawConfig.setBool("md3", style != 3);
                MawGlass.refreshFastCache();
                if (MawGlass.currentStyleMode() != style) throw new AssertionError("style " + style);
                menu.updateColors();
                pixels.eraseColor(0);
                menu.draw(canvas);
                int menuAlpha = Color.alpha(pixels.getPixel(AndroidUtilities.dp(6), menu.getHeight()/2));
                pixels.eraseColor(0);
                draw.invoke(button, menu, canvas, new RectF(0, 0, 640, 200), false, false, false, provider);
                int alpha = Color.alpha(pixels.getPixel(80, 100));
                if (style == 0 ? menuAlpha < 36 || menuAlpha > 81 : menuAlpha != Color.alpha(Theme.getColor(Theme.key_chat_messagePanelVoiceBackground)))
                    failures.append(" menu ").append(style).append(" alpha=").append(menuAlpha);
                if (style == 0 ? alpha < 36 || alpha > 81 : alpha != 200)
                    failures.append(" inline ").append(style).append(" alpha=").append(alpha);
                if (provider.service.getColor() != 0xc8465566) throw new AssertionError("mutated chat paint");
            }
        } finally {
            pixels.recycle();
            MawConfig.setValues(saved);
            MawGlass.refreshFastCache();
        }
        if (failures.length() > 0) throw new AssertionError(failures.toString());
    }
}
