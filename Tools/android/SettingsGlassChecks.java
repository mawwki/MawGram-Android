package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.LinearLayout;

import com.exteragram.messenger.maw.MawConfig;
import com.exteragram.messenger.maw.MawGlass;
import com.exteragram.messenger.maw.ui.MawGlassCards;

import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Components.SectionsScrollView;

/** Pixel samples on a transparent target separate tint opacity from the opaque window underneath. */
public final class SettingsGlassChecks {
    private SettingsGlassChecks() {}

    public static void run(Instrumentation test, Activity activity) {
        Throwable[] failure = {null};
        test.runOnMainSync(() -> {
            boolean glass = MawConfig.boolValue("maw_glass");
            boolean unified = MawConfig.boolValue("maw_glass_unified_bg");
            boolean border = MawConfig.boolValue("maw_glass_border");
            int opacity = MawConfig.intValue("maw_glass_opacity");
            Bitmap image = Bitmap.createBitmap(480, 200, Bitmap.Config.ARGB_8888);
            try {
                MawConfig.setBool("maw_glass", true);
                MawConfig.setBool("maw_glass_unified_bg", false);
                MawConfig.setBool("maw_glass_border", true);
                MawConfig.setInt("maw_glass_opacity", 15);
                MawGlass.refreshFastCache();
                View host = new View(activity);
                Drawable[] cards = {
                        MawGlassCards.INSTANCE.groupedDrawable(MawGlassCards.POS_SINGLE),
                        MawGlassCards.INSTANCE.groupedDrawable(MawGlassCards.POS_TOP),
                        MawGlassCards.INSTANCE.groupedDrawable(MawGlassCards.POS_BOTTOM),
                        MawGlassCards.INSTANCE.searchPillDrawable()
                };
                for (Drawable card : cards) sample(image, host, card, 36, true);
                // Existing views must respond to preference changes even when no new drawable is installed.
                MawConfig.setBool("maw_glass_border", false);
                MawConfig.setInt("maw_glass_opacity", 85);
                MawGlass.refreshFastCache();
                for (Drawable card : cards) sample(image, host, card, 81, false);
                checkRowBinding(activity);
            } catch (Throwable error) {
                failure[0] = error;
            } finally {
                image.recycle();
                MawConfig.setBool("maw_glass", glass);
                MawConfig.setBool("maw_glass_unified_bg", unified);
                MawConfig.setBool("maw_glass_border", border);
                MawConfig.setInt("maw_glass_opacity", opacity);
                MawGlass.refreshFastCache();
            }
        });
        if (failure[0] != null) throw new AssertionError(failure[0]);
    }

    private static void sample(Bitmap image, View host, Drawable card, int expected, boolean rim) {
        host.setBackground(card);
        card.setBounds(0, 0, image.getWidth(), image.getHeight());
        image.eraseColor(Color.TRANSPARENT);
        card.draw(new Canvas(image));
        int centre = Color.alpha(image.getPixel(240, 100));
        int top = Color.alpha(image.getPixel(240, 0));
        int bottom = Color.alpha(image.getPixel(240, 199));
        if (Math.abs(centre - expected) > 1 || (rim ? top <= bottom || bottom <= centre : top != centre || bottom != centre)) {
            throw new AssertionError("settings card alpha top=" + top + " centre=" + centre + " bottom=" + bottom);
        }
    }

    private static void checkRowBinding(Activity activity) {
        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        View row = new View(activity);
        ThemeBind.backgroundColor(row, Theme.key_windowBackgroundWhite);
        int original = ((ColorDrawable) row.getBackground()).getColor();
        if (Color.alpha(original) != 255) throw new AssertionError("window colour must stay opaque");
        column.addView(row, -1, 100);
        SectionsScrollView scroll = new SectionsScrollView(activity, column, null);
        scroll.addView(column, -1, -2);
        scroll.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY));
        scroll.layout(0, 0, 480, 300);
        if (((ColorDrawable) row.getBackground()).getColor() != Color.TRANSPARENT)
            throw new AssertionError("row covered the section drawn by its parent");
        MawConfig.setBool("maw_glass", false);
        MawGlass.refreshFastCache();
        ThemeBind.update(row);
        if (Color.alpha(((ColorDrawable) row.getBackground()).getColor()) != 255)
            throw new AssertionError("regular style row did not regain its surface");
    }
}
