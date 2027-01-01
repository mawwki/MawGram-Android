package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;

import org.telegram.ui.ActionBar.MessageDrawable;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.MotionBackgroundDrawable;
import org.telegram.ui.Components.SizeNotifierFrameLayout;
import org.telegram.ui.Components.blur3.BlurredBackgroundWithFadeDrawable;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider;
import org.telegram.ui.iv.RichEditor;
import org.telegram.utils.glass.source.GlassSourceColor;

import java.util.LinkedHashMap;

/** Measure the actual tint in the absence of a captured backdrop, including a per-chat theme. */
public final class ChatGlassChecks {
    private ChatGlassChecks() {}

    private static final class ChatTheme implements Theme.ResourcesProvider {
        boolean dark, compact;
        @Override public boolean isCompactMode() { return compact; }
        @Override public boolean isDark() { return dark; }
        @Override public int getColor(int key) {
            if (key == Theme.key_chat_outBubbleGradient1) return 0xffe04e52;
            if (key == Theme.key_chat_outBubbleGradient2 || key == Theme.key_chat_outBubbleGradient3
                    || key == Theme.key_chat_outBubbleGradientAnimated) return 0;
            return dark ? 0xff332233 : 0xffeef0ff;
        }
    }

    private static int alpha(Bitmap bitmap) {
        return Color.alpha(bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 2));
    }

    public static void run(Instrumentation test, Activity activity) throws Exception {
        Throwable[] failure = new Throwable[1];
        test.runOnMainSync(() -> {
            try { verify(activity); } catch (Throwable e) { failure[0] = e; }
        });
        if (failure[0] != null) throw new Exception("Chat glass", failure[0]);
    }

    /** Called with a warm wallpaper by GlassBackdropChecks. Only the dialog mode changes. */
    static void verifyBackdrop(View anchor) {
        Bitmap bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        Bitmap raw = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            ChatTheme theme = new ChatTheme();
            MessageDrawable bubble = new MessageDrawable(MessageDrawable.TYPE_MEDIA, false, false, theme);
            MessageDrawable.PathDrawParams cache = new MessageDrawable.PathDrawParams();
            bubble.setBounds(0, 0, 128, 128);
            int[] levels = new int[2];
            for (int i = 0; i < 2; ++i) {
                theme.dark = i == 0;
                bitmap.eraseColor(0);
                bubble.setTop(0, 128, 512, false, false);
                bubble.drawCached(canvas, cache, false, anchor);
                int center = bitmap.getPixel(64, 64);
                if (Color.alpha(center) != 255) throw new AssertionError("Missing wallpaper in dialog bubble");
                levels[i] = (Color.red(center) + Color.green(center) + Color.blue(center)) / 3;
                raw.eraseColor(0);
                if (!MawGlass.paintGlassBackdrop(new Canvas(raw), anchor, new RectF(0,0,128,128), 0f, 1f, theme.dark))
                    throw new AssertionError("Missing raw wallpaper");
                Paint tint=new Paint(); tint.setColor(MawGlass.glassBubbleColor(theme.dark,false,false));
                new Canvas(raw).drawRect(0,0,128,128,tint);
                int expected=raw.getPixel(64,64);
                int error=Math.abs(Color.red(center)-Color.red(expected))+Math.abs(Color.green(center)-Color.green(expected))+
                        Math.abs(Color.blue(center)-Color.blue(expected));
                if(error>6) throw new AssertionError("Dialog applies more than its local tint: "+error);
            }
            // Local themes own the tint, while sharing the same unmodified source.
            if (levels[1] <= levels[0] || levels[1] - levels[0] > 82) {
                throw new AssertionError("Dialog backdrop does not follow local mode " + levels[0] + " -> " + levels[1]);
            }
        } finally {
            bitmap.recycle();
            raw.recycle();
        }
    }

    private static void verifyWallpaperOwnership(Activity activity, Canvas canvas) {
        ViewGroup host = activity.findViewById(android.R.id.content);
        ColorDrawable loaded = new ColorDrawable(0xffaabbcc);
        SizeNotifierFrameLayout content = new SizeNotifierFrameLayout(activity) {
            @Override protected Drawable getNewDrawable() { return loaded; }
            @Override protected boolean getNewDrawableMotion() { return false; }
        };
        MotionBackgroundDrawable first = new MotionBackgroundDrawable();
        MotionBackgroundDrawable second = new MotionBackgroundDrawable();
        host.addView(content, 1, 1);
        try {
            content.setBackgroundImage(first, false);
            content.setBackgroundImage(first, false);
            if (!first.isAttached) throw new AssertionError("Initial wallpaper detached");
            content.setBackgroundImage(second, false);
            if (first.isAttached || !second.isAttached) throw new AssertionError("Wallpaper ownership after replacement");
            content.setBackgroundImage(null, false);
            if (second.isAttached) throw new AssertionError("Wallpaper still attached after clearing");
            // The delayed wallpaper is also adopted by onDraw when the theme changes.
            content.setBackgroundImage(first, false);
            content.backgroundView.layout(0, 0, 180, 180);
            content.backgroundView.draw(canvas);
            if (content.getBackgroundImage() != loaded || first.isAttached) {
                throw new AssertionError("Wallpaper ownership after asynchronous replacement");
            }
            content.setBackgroundImage(first, false);
        } finally {
            host.removeView(content);
        }
        if (first.isAttached) throw new AssertionError("Wallpaper still attached after removal");
    }

    private static void verify(Activity activity) {
        LinkedHashMap<String, Object> saved = new LinkedHashMap<>();
        for (String key : new String[]{"maw_glass", "maw_base_md3", "md3"}) {
            saved.put(key, MawConfig.boolValue(key));
        }
        Bitmap bitmap = Bitmap.createBitmap(480, 300, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        StringBuilder failures = new StringBuilder();
        ChatTheme theme = new ChatTheme();
        GlassSourceColor source = new GlassSourceColor();
        BlurredBackgroundWithFadeDrawable header = new BlurredBackgroundWithFadeDrawable(new BlurredBackgroundDrawable(source));
        header.setBounds(0, 0, 480, 300);
        header.setOverrideFadeColor(0xff222233);
        RichEditor.Button formatting = new RichEditor.Button(activity, 0, theme);
        formatting.setBackgroundColorKey(Theme.key_glass_targetMainTabs);
        BlurredBackgroundDrawable panel = new BlurredBackgroundDrawable(source).setRadius(48);
        panel.setBounds(0, 0, 480, 300);
        panel.setColorProvider(new BlurredBackgroundColorProvider() {
            @Override public int getBackgroundColor() { return 0xd8eeeeee; }
            @Override public int getShadowColor() { return 0; }
            @Override public int getStrokeColorTop() { return 0; }
            @Override public int getStrokeColorBottom() { return 0; }
        });
        try {
            for (int style = 0; style <= 3; ++style) {
                MawConfig.setBool("maw_glass", style == 0);
                MawConfig.setBool("maw_base_md3", style == 2);
                MawConfig.setBool("md3", style != 3);
                MawGlass.refreshFastCache();
                if (MawGlass.currentStyleMode() != style) throw new AssertionError("Wrong style fixture " + style);
                bitmap.eraseColor(0);
                header.draw(canvas);
                int top = Color.alpha(bitmap.getPixel(240, 5));
                if (style == 0 ? top < 32 || top > 81 : top < 230) failures.append(" header alpha=").append(top);
                formatting.updateColors();
                bitmap.eraseColor(0);
                formatting.getBackground().setBounds(0, 0, 480, 300);
                formatting.getBackground().draw(canvas);
                if (style == 0 ? alpha(bitmap) > 81 : alpha(bitmap) != 255) {
                    failures.append(" formatting button alpha=").append(alpha(bitmap));
                }
                panel.updateColors();
                panel.setShadowParams(2, 0, 0);
                for (int background : new int[]{Color.TRANSPARENT, Color.BLACK}) {
                    source.setColor(background);
                    bitmap.eraseColor(0);
                    panel.draw(canvas);
                    int a = alpha(bitmap);
                    if (style == 0 ? a < 36 || a > 81 : a != (background == 0 ? 249 : 255)) {
                        failures.append(" panel(style=").append(style).append(",fallback=").append(background)
                                .append(") alpha=").append(a);
                    }
                }
                for (boolean out : new boolean[]{false, true}) {
                    for (boolean selected : new boolean[]{false, true}) {
                        theme.dark = selected;
                        MessageDrawable bubble = new MessageDrawable(selected ? MessageDrawable.TYPE_MEDIA :
                                MessageDrawable.TYPE_TEXT, out, selected, theme);
                        MessageDrawable.PathDrawParams cache = new MessageDrawable.PathDrawParams();
                        bubble.setBounds(0, 0, 480, 300);
                        bubble.setTop(0, 480, 600, selected, selected);
                        bitmap.eraseColor(0);
                        bubble.setAlpha(255);
                        bubble.drawCached(canvas, cache, selected);
                        int a = alpha(bitmap);
                        if (style == 0 ? a < 36 || a > 81 : a != 255) {
                            failures.append(" bubble(style=").append(style).append(",out=").append(out)
                                    .append(",selected=").append(selected).append(") alpha=").append(a);
                        }
                        if (style != 0) continue;
                        bubble.setTopBottomNear(!selected, !selected);
                        bubble.setBotButtonsBottom(true);
                        bitmap.eraseColor(0);
                        bubble.drawCached(canvas, cache, selected);
                        Bitmap fresh = Bitmap.createBitmap(480, 300, Bitmap.Config.ARGB_8888);
                        bubble.drawCached(new Canvas(fresh), new MessageDrawable.PathDrawParams(), selected);
                        if (!bitmap.sameAs(fresh)) failures.append(" stale pinned path");
                        fresh.recycle();
                        bitmap.eraseColor(0);
                        bubble.setAlpha(128);
                        bubble.drawCached(canvas, cache, selected);
                        if (Math.abs(alpha(bitmap) * 2 - a) > 2) failures.append(" animation alpha ").append(alpha(bitmap));
                        Paint mask = new Paint();
                        mask.setColor(0x6a7723ff);
                        bitmap.eraseColor(0);
                        bubble.drawCached(canvas, cache, mask, selected);
                        if (alpha(bitmap) != 106) failures.append(" selection mask");
                        theme.compact = true;
                        bitmap.eraseColor(0);
                        bubble.setTop(0, 480, 600, false, false);
                        bubble.setAlpha(255);
                        bubble.drawCached(canvas, cache, true);
                        if (alpha(bitmap) != (out ? 255 : 0)) failures.append(" compact layout");
                        theme.compact = false;
                    }
                }
            }
            // The last style is Telegram, whose own wallpaper participates in draw-time changes.
            try {
                verifyWallpaperOwnership(activity, canvas);
            } catch (AssertionError ownerFailure) {
                failures.append(" ").append(ownerFailure.getMessage());
            }
        } finally {
            bitmap.recycle();
            MawConfig.setValues(saved);
            MawGlass.refreshFastCache();
        }
        if (failures.length() != 0) throw new AssertionError(failures.toString());
    }
}
