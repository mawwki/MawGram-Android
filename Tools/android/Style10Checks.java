package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.Log;
import android.util.SparseIntArray;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.MawThemeOverlay;
import com.exteragram.messenger.maw.style.GlassStyleEngine;
import com.exteragram.messenger.maw.style.StyleEngine;
import com.exteragram.messenger.maw.style.StyleSettings;
import org.telegram.ui.ActionBar.Theme;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;

/** Pixel checks on the installed Full APK. PNGs are synthetic samples, with no account data. */
public final class Style10Checks {
    private static final String[] NAMES = {"Glass + MD3E", "MD3E", "baseMD3", "Telegram"};
    private static final String[] ROWS = {"Panel", "Tab", "Active tab", "Incoming", "Outgoing", "Selected", "Section"};
    private static final int W = 320, H = ROWS.length * 84 + 48;
    private static final StyleSettings DEFAULT = new StyleSettings(0xff9b72f2, 42, 54, true, true, 18, 30);
    private static final StyleSettings PLAIN = new StyleSettings(0xff9b72f2, 42, 54, false, true, 18, 30);
    private final ArrayList<String> errors = new ArrayList<>();
    private final Bitmap[] samples = new Bitmap[8];
    private double worst = Double.POSITIVE_INFINITY;
    private int minAlpha = 255, maxAlpha, contrasts;

    public static void run(Instrumentation test, Activity activity) throws Exception {
        Style10Checks checks = new Style10Checks();
        Throwable[] failure = {null};
        try {
            test.runOnMainSync(() -> {
                try { checks.exercise(activity.getResources().getDisplayMetrics().density); }
                catch (Throwable t) { failure[0] = t; }
            });
            if (failure[0] != null) throw new Exception("style samples", failure[0]);
            File directory = new File(activity.getExternalFilesDir(null), "task10");
            if (!directory.mkdirs() && !directory.isDirectory()) throw new IOException(directory.toString());
            for (int i = 0; i < checks.samples.length; i++) {
                Bitmap image = checks.samples[i];
                if (image == null) continue;
                File file = new File(directory, "style-" + i / 2 + (i % 2 == 0 ? "-light.png" : "-dark.png"));
                try (FileOutputStream out = new FileOutputStream(file)) {
                    if (!image.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException(file.toString());
                }
            }
            Log.i("MawChecks", String.format(Locale.US,
                    "Styles 10: Glass alpha %d..%d/255, %d text samples, min contrast %.2f:1, %d failures",
                    checks.minAlpha, checks.maxAlpha, checks.contrasts, checks.worst, checks.errors.size()));
            if (!checks.errors.isEmpty()) throw new AssertionError(String.join("\n", checks.errors));
        } finally {
            for (Bitmap bitmap : checks.samples) if (bitmap != null) bitmap.recycle();
        }
    }

    private void expect(boolean ok, String message) {
        if (!ok) errors.add(message);
    }

    private void exercise(float density) {
        HashMap<String, Object> saved = new HashMap<>();
        for (String key : new String[]{"maw_glass", "maw_base_md3", "md3", "md3_rounded_selection",
                "md3_floating_field", "md3_expressive"}) saved.put(key, MawConfig.boolValue(key));
        try {
            // Repeat each non-glass provider after Glass has drawn with both sets of border settings.
            for (int mode : new int[]{1, 2, 3, 0, 3, 2, 1}) {
                MawGlass.setStyleMode(mode);
                StyleEngine engine = MawGlass.styleSelection().getEngine();
                expect(engine.getId() == mode && engine.getGlass() == (mode == 0), "wrong provider " + mode);
                for (int i = 0; i < 2; i++) {
                    boolean dark = i == 1;
                    int slot = mode * 2 + i;
                    String label = NAMES[mode] + (dark ? " dark" : " light");
                    int overlay = MawThemeOverlay.resolveColorOrSentinel(Theme.key_actionBarDefault, dark);
                    if (mode == 3) {
                        expect(MawThemeOverlay.isSentinel(overlay) && engine.colors(DEFAULT, dark).size() == 0,
                                label + " changed the stock palette");
                        if (dark != MawGlass.isDarkTheme()) continue; // Telegram owns the active theme.
                    } else if (mode == 0) {
                        glassAlpha(label + " overlay", overlay);
                    } else {
                        expect(Color.alpha(overlay) == 255, label + " transparent action bar");
                    }
                    Bitmap image = render(mode, engine, dark, label, density);
                    if (samples[slot] == null) samples[slot] = image;
                    else {
                        expect(samples[slot].sameAs(image), label + " changed after visiting Glass");
                        image.recycle();
                    }
                }
            }
            for (int i = 0; i < 2; i++) {
                // Compare the middle of each fill away from sample captions.
                for (int y : new int[]{90, 90 + 4 * 84})
                    expect(samples[2 + i].getPixel(260, y) != samples[4 + i].getPixel(260, y),
                            "MD3E and baseMD3 rendered identically at y=" + y);
            }
        } finally {
            MawConfig.setValues(saved);
            MawGlass.syncMd3Palette();
            MawGlass.invalidateCache();
            MawGlass.notifyStyleChanged();
        }
    }

    private Bitmap render(int mode, StyleEngine engine, boolean dark, String label, float density) {
        SparseIntArray colors = engine.colors(DEFAULT, dark);
        if (mode == 0) {
            for (int key : new int[]{Theme.key_actionBarDefault, Theme.key_actionBarDefaultArchived,
                    Theme.key_actionBarDefaultSubmenuBackground, Theme.key_dialogTopBackground,
                    Theme.key_chat_messagePanelBackground, Theme.key_chat_inBubble, Theme.key_chat_inBubbleSelected,
                    Theme.key_chat_outBubble, Theme.key_chat_outBubbleSelected, Theme.key_chat_outBubbleGradient1,
                    Theme.key_chat_outBubbleGradient2, Theme.key_chat_outBubbleGradient3,
                    Theme.key_maw_searchRow, Theme.key_graySection}) {
                glassAlpha(label + " theme key " + key, colors.get(key));
            }
            for (int key : new int[]{Theme.key_windowBackgroundWhite, Theme.key_windowBackgroundGray, Theme.key_dialogBackground})
                expect(Color.alpha(colors.get(key)) == 255, label + " lost opaque window base " + key);
        }
        Bitmap image = engine.backdrop(W, H, DEFAULT.getAccent(), dark);
        Canvas preview = new Canvas(image);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(dark ? Color.WHITE : Color.BLACK);
        text.setTextSize(21);
        preview.drawText(label, 20, 30, text);
        Bitmap surface = Bitmap.createBitmap(W, 84, Bitmap.Config.ARGB_8888);
        Bitmap plain = Bitmap.createBitmap(W, 84, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(surface), noBorder = new Canvas(plain);
        for (int row = 0; row < ROWS.length; row++) {
            String name = label + " " + ROWS[row];
            int left = row == 4 || row == 5 ? 88 : 16;
            int right = row == 3 ? 232 : 304;
            RectF rect = new RectF(left, 10, right, 74);
            int x = (left + right) / 2;
            surface.eraseColor(0);
            plain.eraseColor(0);
            draw(engine, canvas, rect, DEFAULT, dark, row);
            draw(engine, noBorder, rect, PLAIN, dark, row);
            expect(surface.getPixel(left, 10) == 0, name + " square corner");
            int center = surface.getPixel(x, 42);
            if (mode == 0) {
                glassAlpha(name, center);
                checkRim(name, surface, plain, left, right, density);
                if (row == 6) {
                    plain.eraseColor(0);
                    GlassStyleEngine.INSTANCE.section(noBorder, rect, 24, 10, .5f, DEFAULT, dark);
                    expect(Math.abs(2 * alpha(plain, x, 42) - Color.alpha(center)) <= 2, name + " fade");
                    expect(alpha(surface, left + 4, 14) < alpha(surface, left + 4, 69), name + " swapped radii");
                }
            } else {
                expect(surface.sameAs(plain), name + " inherited glass border");
                if (row != 1 && row != 2) expect(Color.alpha(center) == 255, name + " lost solid fill");
                if (mode == 3 && row >= 3 && row <= 5) expect(center == 0xff5984a5, name + " changed caller color");
            }
            int top = 48 + row * 84;
            preview.drawBitmap(surface, 0, top, null);
            int inkKey = row == 0 ? Theme.key_actionBarDefaultTitle :
                    row == 4 ? Theme.key_chat_messageTextOut : Theme.key_windowBackgroundWhiteBlackText;
            int ink = colors.get(inkKey, dark ? Color.WHITE : Color.BLACK);
            if (mode == 0 && (row == 0 || row == 4 || row == 6)) {
                expect(colors.indexOfKey(inkKey) >= 0, name + " missing text color");
                contrast(name, ink, image.getPixel(x, top + 42));
                // Include the brightest dark and dimmest light backdrops after blur toning.
                for (int wall : dark ? new int[]{0xff11111b, 0xff293a58, 0xff492343, 0xff707070}
                        : new int[]{0xfffafafa, 0xffd1e8ff, 0xffffe0f0, 0xff8c8c8c}) {
                    plain.eraseColor(wall);
                    noBorder.drawBitmap(surface, 0, 0, null);
                    contrast(name, ink, plain.getPixel(x, 42));
                }
            }
            text.setColor(ink);
            preview.drawText(ROWS[row], left + 24, top + 49, text);
        }
        if (mode == 0) {
            surface.eraseColor(0);
            int radius = Math.min(20, (int) (21 * density));
            GlassStyleEngine.INSTANCE.actionCircle(canvas, 270, 42, radius * 2, 1, DEFAULT, dark);
            glassAlpha(label + " action", surface.getPixel(270, 42));
            expect(alpha(surface, 270 - radius, 42) > alpha(surface, 269 + radius, 42)
                    && alpha(surface, 270, 42 - radius) > alpha(surface, 270, 41 + radius), label + " action rim");
            preview.drawBitmap(surface, 0, 48 + 3 * 84, null);
        }
        surface.recycle();
        plain.recycle();
        return image;
    }

    private static void draw(StyleEngine engine, Canvas canvas, RectF rect, StyleSettings settings, boolean dark, int row) {
        if (row == 6 && engine.getGlass()) {
            GlassStyleEngine.INSTANCE.section(canvas, rect, 24, 10, 1, settings, dark);
        } else if (row == 0 || row == 6) {
            engine.panel(canvas, rect, 20, settings, dark, -1, 0, true);
        } else if (row < 3) {
            engine.pill(canvas, rect, 32, settings, dark, 0, 1, row == 2, true);
        } else {
            engine.bubble(canvas, rect, 22, 22, row == 3 ? 8 : 22, row == 3 ? 22 : 8,
                    settings, dark, row != 3, row == 5, 0xff5984a5);
        }
    }

    private void glassAlpha(String name, int color) {
        int a = Color.alpha(color);
        minAlpha = Math.min(minAlpha, a);
        maxAlpha = Math.max(maxAlpha, a);
        // Nearest 8-bit values of the two endpoints.
        expect(a >= 36 && a <= 82, name + " alpha " + a + "/255 outside 14-32%");
    }

    private static int alpha(Bitmap bitmap, int x, int y) {
        return Color.alpha(bitmap.getPixel(x, y));
    }

    private void checkRim(String name, Bitmap image, Bitmap plain, int left, int right, float density) {
        int x = (left + right) / 2;
        int l = alpha(image, left, 42), r = alpha(image, right - 1, 42);
        int t = alpha(image, x, 10), b = alpha(image, x, 73);
        expect(l > r && t > b, name + " rim L/R " + l + "/" + r + " T/B " + t + "/" + b);
        expect(l > alpha(plain, left, 42), name + " border toggle ignored");
        int inside = left + (int) Math.ceil(density) + 1;
        expect(Math.abs(alpha(image, inside, 42) - alpha(plain, inside, 42)) <= 1, name + " thick rim");
    }

    private void contrast(String name, int ink, int background) {
        double text = Color.luminance(ink) + .05, base = Color.luminance(background) + .05;
        double ratio = Math.max(text, base) / Math.min(text, base);
        worst = Math.min(worst, ratio);
        contrasts++;
        expect(Color.alpha(ink) == 255 && ratio >= 4.5, name + " contrast " + ratio + " on #" + Integer.toHexString(background));
    }
}
