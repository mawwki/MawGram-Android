package local.mawgram.glass;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;

/** Exercise the composer's actual resource selection and themed Android draw pass. */
public final class SendBrandChecks {
    private static final int GRAY = 0xff707070;

    private SendBrandChecks() {}

    public static void run(Activity activity) throws Exception {
        ClassLoader loader = activity.getClassLoader();
        Class<?> frame = loader.loadClass("org.telegram.ui.Components.SizeNotifierFrameLayout");
        Class<?> chat = loader.loadClass("org.telegram.ui.ChatActivity");
        Class<?> composer = loader.loadClass("org.telegram.ui.Components.ChatActivityEnterView");
        Object parent = frame.getConstructor(Context.class).newInstance(activity);
        Object editor = composer.getConstructor(Activity.class, frame, chat, boolean.class)
                .newInstance(activity, parent, null, false);
        try {
            verifyRecordButton(activity, (View) composer.getMethod("getAudioVideoButtonContainer").invoke(editor));
            View send = (View) composer.getMethod("getSendButtonInternal").invoke(editor);
            Class<?> type = loader.loadClass(composer.getName() + "$SendButton");
            Field drawable = type.getDeclaredField("drawable");
            drawable.setAccessible(true);
            int width = send.getLayoutParams().width, height = send.getLayoutParams().height;
            float density = activity.getResources().getDisplayMetrics().density;
            render(activity, send, drawable, width, height, "send-48");
            render(activity, send, drawable, width, Math.round(44 * density), "send-44");
            verifyLockedRecording(activity, composer, editor);

            // Supply different accent colors without changing the user's global theme.
            Class<?> provider = loader.loadClass("org.telegram.ui.ActionBar.Theme$ResourcesProvider");
            int icon = type.getField("resId").getInt(send);
            for (boolean dark : new boolean[]{false, true}) {
                Object theme = Proxy.newProxyInstance(loader, new Class<?>[]{provider}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isDark": case "isMonet": return dark;
                        case "isCompactMode": return false;
                        case "getColor": return dark ? 0xffff73aa : 0xff00a8ff;
                        default: throw new AssertionError("unexpected theme call " + method);
                    }
                });
                View themed = (View) type.getConstructor(Context.class, int.class, provider, boolean.class)
                        .newInstance(activity, icon, theme, true);
                render(activity, themed, drawable, width, height, dark ? "send-dark" : "send-light");
            }
        } finally {
            composer.getMethod("onDestroy").invoke(editor);
        }
    }

    private static void verifyRecordButton(Activity activity, View mic) {
        float density = activity.getResources().getDisplayMetrics().density;
        int size = Math.round(48 * density);
        int spec = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY);
        mic.measure(spec, spec);
        mic.layout(0, 0, size, size);
        Bitmap actual = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        LinkedHashMap<String, Object> saved = new LinkedHashMap<>();
        for (String key : new String[]{"maw_glass", "maw_base_md3", "md3", "md3_rounded_selection",
                "md3_floating_field", "md3_expressive"}) saved.put(key, MawConfig.boolValue(key));
        try {
            for (int style : new int[]{MawGlass.STYLE_TELEGRAM, MawGlass.STYLE_BASE_MD3,
                    MawGlass.STYLE_MD3E, MawGlass.STYLE_GLASS_MD3E}) {
                MawGlass.setStyleMode(style);
                actual.eraseColor(Color.TRANSPARENT);
                mic.draw(new Canvas(actual));
                // Sample the fill between the 24dp glyph and the 40dp circle's rim.
                int alpha = Color.alpha(actual.getPixel(size - Math.round(20 * density),
                        size / 2 - Math.round(15 * density)));
                check(style == MawGlass.STYLE_GLASS_MD3E ? alpha >= 35 && alpha <= 82 : alpha == 255,
                        "mic button style " + style + " fill alpha " + alpha);
            }
        } finally {
            actual.recycle();
            MawConfig.setValues(saved);
            MawGlass.syncMd3Palette();
            MawGlass.notifyStyleChanged();
        }
    }

    private static void verifyLockedRecording(Activity activity, Class<?> composer, Object editor) throws Exception {
        Class<?> type = activity.getClassLoader().loadClass(composer.getName() + "$RecordCircle");
        View circle = (View) type.getConstructor(composer, Context.class).newInstance(editor, activity);
        int micColor = (int) type.getMethod("getCircleColor").invoke(circle);
        // Use the existing locked-recording entry point without starting audio capture.
        type.getMethod("setLockTranslation", float.class).invoke(circle, 666f);
        type.getMethod("setScale", float.class).invoke(circle, 1f);
        float density = activity.getResources().getDisplayMetrics().density;
        int width = Math.round(240 * density);
        circle.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        circle.layout(0, 0, width, circle.getMeasuredHeight());
        Bitmap image = Bitmap.createBitmap(width, circle.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            circle.draw(new Canvas(image));
            int cx = Math.round(type.getField("drawingCx").getFloat(circle));
            int cy = Math.round(type.getField("drawingCy").getFloat(circle));
            check(image.getPixel(cx, cy - Math.round(18 * density)) == GRAY, "recording send fill");
            check(Color.luminance(image.getPixel(cx, cy)) > Color.luminance(GRAY), "recording send mark");
            verifyMark(image, cx, cy, density, "recording");
            type.getMethod("setLockTranslation", float.class).invoke(circle, 10000f);
            check((int) type.getMethod("getCircleColor").invoke(circle) == micColor, "mic color not restored");
        } finally {
            image.recycle();
        }
    }

    private static void render(Activity activity, View send, Field drawable, int width, int height,
                               String name) throws Exception {
        float density = activity.getResources().getDisplayMetrics().density;
        send.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        send.layout(0, 0, width, height);
        Bitmap actual = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            send.draw(new Canvas(actual));
            float radius = 22 * density;
            float cx = width - radius, cy = height / 2f;
            int fill = actual.getPixel((int) cx, (int) (cy - 16 * density));
            check(fill == GRAY, name + " expected gray send circle #ff707070, got #" + Integer.toHexString(fill));
            File dir = new File(activity.getExternalFilesDir(null), "task9");
            check(dir.isDirectory() || dir.mkdirs(), "could not create screenshot folder");
            try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) {
                check(actual.compress(Bitmap.CompressFormat.PNG, 100, out), "screenshot failed");
            }
            Rect circle = new Rect();
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    if (Color.alpha(actual.getPixel(x, y)) >= 128) circle.union(x, y, x + 1, y + 1);
                }
            }
            verifyMark(actual, circle.exactCenterX(), circle.exactCenterY(), density, name);
            check(Math.abs(circle.width() - 44 * density) <= 1 && Math.abs(circle.height() - 44 * density) <= 1,
                    name + " expected 44dp circle, got " + circle);
            RectF scrim = new RectF();
            drawable.getDeclaringClass().getMethod("getBounds", RectF.class).invoke(send, scrim);
            check(Math.abs(scrim.centerX() - cx) <= .5f && Math.abs(scrim.centerY() - cy) <= .5f
                            && Math.abs(send.getPivotX() - cx) <= .5f && Math.abs(send.getPivotY() - cy) <= .5f,
                    name + " scrim or animation pivot offset");
            Rect bounds = ((Drawable) drawable.get(send)).getBounds();
            check(bounds.width() == bounds.height() && Math.abs(bounds.width() - 22 * density) <= 1,
                    "send artwork must occupy a 22dp square");
            check(Math.abs(bounds.exactCenterX() - cx) <= 1 && Math.abs(bounds.exactCenterY() - cy) <= 1,
                    "send artwork off center");
            for (int x : new int[]{bounds.left, bounds.right}) {
                for (int y : new int[]{bounds.top, bounds.bottom}) {
                    check(Math.hypot(x - cx, y - cy) < radius, "send artwork outside circle");
                }
            }
            verifyColors(activity, actual, bounds, radius, name);
        } finally {
            actual.recycle();
        }
    }

    // Measure the visible M independently of the drawable's box and transparent margins.
    private static void verifyMark(Bitmap image, float cx, float cy, float density, String name) {
        Rect ink = new Rect();
        double weight = 0, mx = 0, my = 0;
        int pad = Math.round(14 * density);
        for (int y = Math.round(cy) - pad; y < cy + pad; y++) {
            for (int x = Math.round(cx) - pad; x < cx + pad; x++) {
                int pixel = image.getPixel(x, y);
                int contrast = Color.red(pixel) - Color.red(GRAY);
                if (contrast > 0 && Color.alpha(pixel) == 255) {
                    if (contrast >= 32) ink.union(x, y, x + 1, y + 1);
                    weight += contrast;
                    mx += contrast * (x + .5f - cx);
                    my += contrast * (y + .5f - cy);
                }
            }
        }
        check(!ink.isEmpty(), name + " missing visible mark");
        check(Math.abs(ink.exactCenterX() - cx) <= 1 && Math.abs(ink.exactCenterY() - cy) <= 1,
                name + " visible M off center, ink " + ink + ", circle center " + cx + "," + cy);
        // Allow half a pixel of raster rounding and the mark's original silver gradient.
        double tolerance = .5 + .3 * density;
        check(Math.abs(mx / weight) <= tolerance && Math.abs(my / weight) <= tolerance,
                name + " optical offset " + mx / weight + "," + my / weight);
    }

    private static void verifyColors(Activity activity, Bitmap actual, Rect bounds, float radius, String name) {
        int id = activity.getResources().getIdentifier("maw_send_mark", "drawable", activity.getPackageName());
        check(id != 0, "missing standalone MawGram send mark");
        Drawable logo = activity.getDrawable(id).mutate();
        // Skia's 8x8 dither pattern depends on device coordinates. Drawing at (0, 0)
        // changes RGB rounding, so compare the full button in its original position.
        int w = actual.getWidth(), h = actual.getHeight();
        Bitmap expected = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(expected);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(GRAY);
            canvas.drawRoundRect(w - radius * 2, h / 2f - radius, w, h / 2f + radius,
                    radius, radius, paint);
            logo.setBounds(bounds);
            logo.draw(canvas);
            int empty = 0, readable = 0;
            float minLuminance = 3f * (Color.luminance(GRAY) + 0.05f) - 0.05f;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int pixel = actual.getPixel(x, y);
                    if (Color.red(pixel) != Color.green(pixel) || Color.green(pixel) != Color.blue(pixel)) {
                        throw new AssertionError(name + " colored pixel at " + x + "," + y);
                    }
                    if (expected.getPixel(x, y) != pixel) {
                        throw new AssertionError(name + " wrong circle or logo pixel at " + x + "," + y);
                    }
                    if (bounds.contains(x, y)) {
                        if (pixel == GRAY) empty++;
                        if (Color.luminance(pixel) >= minLuminance) readable++;
                    }
                }
            }
            int area = bounds.width() * bounds.height();
            check(empty > area / 3, name + " square behind the send mark");
            check(readable >= area / 12, name + " too little of the mark reaches 3:1 contrast");
        } finally {
            expected.recycle();
        }
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
