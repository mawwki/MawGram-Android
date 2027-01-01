package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawDialogSurface;
import com.exteragram.messenger.maw.MawGlass;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;

/** Sample the actual list material and panel colours, including a live change of the opacity slider. */
public final class DialogGlassChecks {
    private DialogGlassChecks() {}

    public static void run(Instrumentation test, Activity activity) {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> {
            boolean glass = MawConfig.boolValue("maw_glass");
            boolean unified = MawConfig.boolValue("maw_glass_unified_bg");
            int opacity = MawConfig.intValue("maw_glass_opacity");
            Bitmap image = Bitmap.createBitmap(720, 300, Bitmap.Config.ARGB_8888);
            try {
                MawConfig.setBool("maw_glass", true);
                MawConfig.setBool("maw_glass_unified_bg", true);
                int previous = 0;
                for (int setting : new int[]{15, 50, 85}) {
                    MawConfig.setInt("maw_glass_opacity", setting);
                    MawGlass.refreshFastCache();
                    int alpha = sample(image);
                    if (alpha <= previous) throw new AssertionError("stale row opacity at " + setting);
                    previous = alpha;
                }
            } catch (Throwable error) {
                failure[0] = error;
            } finally {
                image.recycle();
                MawConfig.setBool("maw_glass", glass);
                MawConfig.setBool("maw_glass_unified_bg", unified);
                MawConfig.setInt("maw_glass_opacity", opacity);
                MawGlass.refreshFastCache();
            }
        });
        if (failure[0] != null) throw new AssertionError(failure[0]);
    }

    private static void check(String label, int alpha) {
        if (alpha < 36 || alpha > 81) throw new AssertionError(label + " alpha=" + alpha + "/255");
    }

    private static void checkContrast(String label, MawDialogSurface surface, int color) {
        double back = Color.luminance(color) + .05;
        for (int original : new int[]{Color.BLACK, Color.WHITE, 0xff777777, 0xff0066ff}) {
            double ink = Color.luminance(surface.ink(original)) + .05;
            double ratio = Math.max(back, ink) / Math.min(back, ink);
            if (ratio < 4.5) throw new AssertionError(label + " contrast=" + ratio);
        }
    }

    private static int composite(int tint, int background) {
        int a = Color.alpha(tint), b = 255 - a;
        return Color.rgb((Color.red(tint) * a + Color.red(background) * b + 127) / 255,
                (Color.green(tint) * a + Color.green(background) * b + 127) / 255,
                (Color.blue(tint) * a + Color.blue(background) * b + 127) / 255);
    }

    private static void checkSource(String label, int shown, int tint, int background) {
        int expected = composite(tint, background);
        int delta = Math.abs(Color.red(shown) - Color.red(expected))
                + Math.abs(Color.green(shown) - Color.green(expected))
                + Math.abs(Color.blue(shown) - Color.blue(expected));
        if (delta > 3) throw new AssertionError(label + " changed the source tone: " + delta);
    }

    static int sample(Bitmap image) {
        Canvas canvas = new Canvas(image);
        Paint bannerImage = new Paint();
        boolean night = Theme.isCurrentThemeDark();
        Theme.ResourcesProvider preview = new Theme.ResourcesProvider() {
            @Override public int getColor(int key) { return night ? Color.WHITE : Color.BLACK; }
            @Override public boolean isDark() { return !night; }
        };
        int regular = 0;
        for (boolean selected : new boolean[]{false, true}) {
            MawDialogSurface row = MawDialogSurface.current(null, selected);
            if (row == null) throw new AssertionError("missing unified list material");
            image.eraseColor(Color.TRANSPARENT);
            row.draw(canvas, 720, 300f, 0f, 1f);
            int alpha = Color.alpha(image.getPixel(360, 150));
            check("row selected=" + selected, alpha);
            if (!selected) regular = alpha;
            if (image.getPixel(0, 0) != Color.TRANSPARENT) throw new AssertionError("card corner");
            image.eraseColor(Color.TRANSPARENT);
            row.draw(canvas, 720, 300f, 0f, .5f);
            if (Math.abs(2 * Color.alpha(image.getPixel(360, 150)) - alpha) > 1)
                throw new AssertionError("sliding row opacity");
            image.eraseColor(Color.TRANSPARENT);
            // A local preview must share the raw window source. Text contrast is checked
            // on its matching theme; arbitrary photos are not forced into a tone curve.
            if (MawGlass.blurStrength() > 0) {
                MawDialogSurface previewRow = MawDialogSurface.current(preview, selected);
                previewRow.draw(canvas, 720, 300f, 0f, 1f);
                int previewTint = image.getPixel(360, 150);
                image.eraseColor(Color.TRANSPARENT);
                bannerImage.setColor(night ? Color.WHITE : Color.BLACK);
                bannerImage.setColorFilter(MawGlass.glassBackdropFilter(night));
                canvas.drawRoundRect(new RectF(0, 0, 720, 300), 0, 0, bannerImage);
                bannerImage.setColorFilter(null);
                previewRow.draw(canvas, 720, 300f, 0f, 1f);
                checkSource("preview", image.getPixel(360, 150), previewTint, night ? Color.WHITE : Color.BLACK);
                checkContrast("preview matching theme", previewRow,
                        composite(previewTint, night ? Color.BLACK : Color.WHITE));
                image.eraseColor(Color.TRANSPARENT);
            }
            MawDialogSurface banner = MawDialogSurface.banner(null, selected);
            bannerImage.setColor(Color.TRANSPARENT);
            banner.drawBanner(canvas, bannerImage, 720, 0f, 300f, 1f);
            int bannerTint = image.getPixel(360, 150);
            check("banner selected=" + selected, Color.alpha(bannerTint));
            checkContrast("banner matching theme", banner,
                    composite(bannerTint, night ? Color.BLACK : Color.WHITE));
            for (int background : new int[]{Color.BLACK, Color.WHITE, 0xffe02d66}) {
                bannerImage.setColor(background);
                banner.drawBanner(canvas, bannerImage, 720, 0f, 300f, 1f);
                if (bannerImage.getColorFilter() != null) throw new AssertionError("banner filter leaked");
                checkSource("banner", image.getPixel(360, 150), bannerTint, background);
            }
        }
        // No fixed ink can guarantee 4.5:1 on both black and white photographs
        // through a 14-32% tint without an additional contrast treatment.
        check("folder/search", Color.alpha(BlurredBackgroundProviderImpl.mawTopPanel(null).getBackgroundColor()));
        check("navigation", Color.alpha(BlurredBackgroundProviderImpl.mawMainTabs(null).getBackgroundColor()));
        check("header", Color.alpha(BlurredBackgroundProviderImpl.simpleActionBar(null).getBackgroundColor()));
        check("composer", Color.alpha(BlurredBackgroundProviderImpl.bottomPanelChatActivity(null).getBackgroundColor()));
        return regular;
    }
}
