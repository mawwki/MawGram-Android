package local.mawgram.glass;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.PopupWindow;
import android.graphics.drawable.Drawable;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;
import org.telegram.ui.ActionBar.ActionBarPopupWindow.ActionBarPopupWindowLayout;

import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BottomSheet;

import java.util.LinkedHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** The tint layer is independently measurable before the popup attaches to its source window. */
public final class WindowGlassChecks {
    private static final java.util.IdentityHashMap<View, GpuSample> samples = new java.util.IdentityHashMap<>();
    private static final class GpuSample implements AutoCloseable {
        final android.graphics.RenderNode node = new android.graphics.RenderNode("WindowMaterialCheck");
        final Task14Checks.Gpu output;
        GpuSample(int width, int height) {
            node.setPosition(0, 0, width, height);
            output = new Task14Checks.Gpu(node, width, height);
        }
        Bitmap read(View panel) {
            Canvas recording = node.beginRecording();
            try { panel.draw(recording); } finally { node.endRecording(); }
            return output.read();
        }
        @Override public void close() { output.close(); node.discardDisplayList(); }
    }
    private static void ui(Instrumentation test, Runnable action) throws Exception {
        Throwable[] failed = new Throwable[1];
        test.runOnMainSync(() -> {
            try { action.run(); } catch (Throwable t) { failed[0] = t; }
        });
        if (failed[0] != null) throw new Exception("Window material", failed[0]);
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }

    private static void checkPopup(Activity activity, int style, String name) {
        int id = activity.getResources().getIdentifier(name, "drawable", activity.getPackageName());
        check(id != 0, name);
        ActionBarPopupWindowLayout layout = new ActionBarPopupWindowLayout(activity, id, null);
        layout.setBackgroundColor(0xff29405c);
        Drawable panel = layout.getBackgroundDrawable();
        panel.setBounds(0, 0, 480, 384);
        Bitmap image = Bitmap.createBitmap(480, 384, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(image);
            panel.draw(canvas);
            int alpha = Color.alpha(image.getPixel(240, 192));
            String detail = name + " style=" + style + " tint alpha=" + alpha;
            check(style == MawGlass.STYLE_GLASS_MD3E ? alpha >= 36 && alpha <= 82 : alpha >= 245, detail);
            check(Color.alpha(image.getPixel(0, 0)) == 0, "Lost popup inset, " + detail);
            image.eraseColor(Color.TRANSPARENT);
            panel.setAlpha(127);
            panel.draw(canvas);
            int faded = Color.alpha(image.getPixel(240, 192));
            check(Math.abs(faded * 2 - alpha) <= 3, "Lost popup fade " + faded + ", " + detail);
        } finally {
            image.recycle();
        }
    }

    private static void await(Instrumentation test, String message, BooleanSupplier condition) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        Throwable[] failed = new Throwable[1];
        Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
            @Override public void doFrame(long time) {
                try {
                    if (!condition.getAsBoolean()) {
                        Choreographer.getInstance().postFrameCallback(this);
                        return;
                    }
                } catch (Throwable t) {
                    failed[0] = t;
                }
                done.countDown();
            }
        };
        ui(test, () -> Choreographer.getInstance().postFrameCallback(frame));
        try {
            check(done.await(5, TimeUnit.SECONDS), message);
            if (failed[0] != null) throw new Exception(message, failed[0]);
        } finally {
            ui(test, () -> Choreographer.getInstance().removeFrameCallback(frame));
        }
    }

    private static int redBlue(int color) {
        return Color.red(color) - Color.blue(color);
    }

    // An opaque plate loses the two colors, an unblurred copy retains a hard edge.
    private static boolean softened(View panel, int direction) {
        if (!panel.isShown() || panel.getWidth() < 100 || panel.getHeight() < 100) return false;
        int width = panel.getWidth();
        Bitmap scan;
        int row;
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            GpuSample sample = samples.get(panel);
            if (sample == null || sample.node.getWidth() != width || sample.node.getHeight() != panel.getHeight()) {
                if (sample != null) sample.close();
                sample = new GpuSample(width, panel.getHeight());
                samples.put(panel, sample);
            }
            scan = sample.read(panel);
            row = panel.getHeight() / 2;
        } else {
            scan = Bitmap.createBitmap(width, 1, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(scan);
            canvas.translate(0, -panel.getHeight() / 2);
            panel.draw(canvas);
            row = 0;
        }
        try {
            int a = width / 4, b = width * 3 / 4;
            int contrast = direction * (redBlue(scan.getPixel(a, row)) - redBlue(scan.getPixel(b, row)));
            if (contrast < 60) return false;
            for (int x = a; x < b; ++x) {
                if (Math.abs(redBlue(scan.getPixel(x, row)) - redBlue(scan.getPixel(x + 1, row))) > contrast / 3)
                    return false;
            }
            return true;
        } finally {
            scan.recycle();
        }
    }

    private static void checkWindow(Instrumentation test, Activity activity, String kind) throws Exception {
        Dialog[] dialog = new Dialog[1];
        PopupWindow[] popup = new PopupWindow[1];
        View[] panel = new View[1], source = new View[1];
        int[] direction = {1};
        try {
            ui(test, () -> {
                ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
                source[0] = new View(activity) {
                    final Paint fill = new Paint();
                    @Override protected void onDraw(Canvas canvas) {
                        canvas.drawColor(direction[0] > 0 ? Color.BLUE : Color.RED);
                        fill.setColor(direction[0] > 0 ? Color.RED : Color.BLUE);
                        canvas.drawRect(0, 0, getWidth() / 2, getHeight(), fill);
                    }
                };
                decor.addView(source[0], new ViewGroup.LayoutParams(-1, -1));
            });
            await(test, kind + " source", () -> source[0].isLaidOut());
            ui(test, () -> {
                View content = new View(activity);
                content.setMinimumHeight(320);
                if ("plugin".equals(kind)) {
                    AlertDialog alert = new AlertDialog.Builder(activity).forPlugin().setView(content).show();
                    dialog[0] = alert;
                    panel[0] = alert.getContainerView();
                } else if ("sheet".equals(kind)) {
                    BottomSheet sheet = new BottomSheet.Builder(activity).setCustomView(content).show();
                    dialog[0] = sheet;
                    panel[0] = sheet.getContainerView();
                } else {
                    panel[0] = new ActionBarPopupWindowLayout(activity);
                    popup[0] = new PopupWindow(panel[0], source[0].getWidth() * 3 / 4, 320, true);
                    popup[0].showAtLocation(source[0], Gravity.CENTER, 0, 0);
                }
            });
            await(test, kind + " did not blur the underlying split", () -> softened(panel[0], 1));
            ui(test, () -> {
                direction[0] = -1;
                source[0].invalidate();
            });
            await(test, kind + " retained stale content", () -> softened(panel[0], -1));
            if (dialog[0] instanceof BottomSheet) {
                ui(test, () -> {
                    // Nested sheet pagers supply their own shape and leave the outer sheet transparent.
                    BottomSheet sheet = (BottomSheet) dialog[0];
                    sheet.setBackgroundColor(Color.TRANSPARENT);
                    Bitmap sample = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
                    try {
                        Canvas canvas = new Canvas(sample);
                        canvas.translate(-panel[0].getWidth() / 2, -panel[0].getHeight() / 2);
                        panel[0].getBackground().draw(canvas);
                        check(Color.alpha(sample.getPixel(0, 0)) == 0, "Transparent host retained its own backdrop");
                    } finally {
                        sample.recycle();
                    }
                    sheet.setBackgroundColor(0xff29405c);
                });
                await(test, "sheet did not reacquire the backdrop", () -> softened(panel[0], -1));
            }
        } finally {
            ui(test, () -> {
                GpuSample sample = samples.remove(panel[0]);
                if (sample != null) sample.close();
                if (dialog[0] != null) dialog[0].dismiss();
                if (popup[0] != null) popup[0].dismiss();
                if (source[0] != null && source[0].getParent() != null)
                    ((ViewGroup) source[0].getParent()).removeView(source[0]);
            });
            if (panel[0] != null) await(test, kind + " dismissal", () -> !panel[0].isAttachedToWindow());
        }
    }

    public static void run(Instrumentation test, Activity activity) throws Exception {
        LinkedHashMap<String, Object> saved = new LinkedHashMap<>();
        try {
            ui(test, () -> {
                for (String key : new String[]{"maw_glass", "maw_base_md3", "md3", "md3_rounded_selection",
                        "md3_floating_field", "md3_expressive"}) saved.put(key, MawConfig.boolValue(key));
                saved.put("maw_glass_blur", MawConfig.intValue("maw_glass_blur"));
                MawConfig.setInt("maw_glass_blur", 36);
                for (int style : new int[]{1, 2, 3, 0}) {
                    MawGlass.setStyleMode(style);
                    for (String suffix : new String[]{"2", "4", "3", ""}) {
                        checkPopup(activity, style, "popup_fixed_alert" + suffix);
                    }
                }
            });
            for (String kind : new String[]{"popup", "plugin", "sheet"}) checkWindow(test, activity, kind);
        } finally {
            ui(test, () -> {
                MawConfig.setValues(saved);
                MawGlass.syncMd3Palette();
                MawGlass.notifyStyleChanged();
            });
        }
    }
}
