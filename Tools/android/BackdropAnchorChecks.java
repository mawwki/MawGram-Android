package local.mawgram.glass;

import android.app.Activity;
import android.graphics.Insets;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

import com.exteragram.messenger.maw.MawBackdropAnchor;

/** Repeat the accesses made by multiple cards during a single window traversal. */
final class BackdropAnchorChecks {
    private static final class Root extends View {
        long frame = 100;
        int reads;
        WindowInsets insets;

        Root(Activity activity) {
            super(activity);
            layout(0, 0, 1080, 2200);
        }

        @Override public long getDrawingTime() { return frame; }
        @Override public WindowInsets getRootWindowInsets() { reads++; return insets; }
    }

    static void run(Activity activity) {
        if (Build.VERSION.SDK_INT < 30) return;
        Root window = new Root(activity);
        MawBackdropAnchor anchor = MawBackdropAnchor.INSTANCE;
        window.insets = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 72, 0, 0))
                .setVisible(WindowInsets.Type.ime(), false).build();
        for (int i = 0; i < 12; ++i) {
            if (anchor.of(window).getSafe().top != 72) throw new AssertionError("status bar");
        }
        if (window.reads != 1) throw new AssertionError("insets reads per traversal: " + window.reads);

        // Intermediate resize before the drawing timestamp advances.
        window.insets = new WindowInsets.Builder(window.insets).setVisible(WindowInsets.Type.ime(), true).build();
        window.layout(0, 0, 1080, 1400);
        if (anchor.of(window).getHeight() != 2200) throw new AssertionError("IME changed crop");
        Root other = new Root(activity);
        other.layout(0, 0, 1080, 1000);
        if (anchor.of(other).getHeight() != 1000 || anchor.of(other).getSafe().top != 0)
            throw new AssertionError("insets leaked between windows");

        window.frame++;
        window.insets = new WindowInsets.Builder().setVisible(WindowInsets.Type.ime(), false).build();
        if (anchor.of(window).getHeight() != 1400 || anchor.of(window).getSafe().top != 0)
            throw new AssertionError("stale insets after IME dismissal");
        if (window.reads != 3) throw new AssertionError("insets not refreshed on resize and next frame");
    }
}
