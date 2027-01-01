package local.mawgram.glass;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;

/** Renders the actual phone form offline, without entering or submitting a number. */
public final class LoginBrandChecks {
    private LoginBrandChecks() {}

    public static void run(Activity activity) throws Exception {
        check(Settings.Global.getInt(activity.getContentResolver(), "airplane_mode_on", 0) == 1,
                "login fixture must run offline");
        ClassLoader loader = activity.getClassLoader();
        Class<?> users = loader.loadClass("org.telegram.messenger.UserConfig");
        Object account = users.getMethod("getInstance", int.class)
                .invoke(null, users.getField("selectedAccount").getInt(null));
        check(!(boolean) users.getMethod("isClientActivated").invoke(account), "expected empty account");
        Class<?> login = loader.loadClass("org.telegram.ui.LoginActivity");
        Class<?> phone = loader.loadClass("org.telegram.ui.LoginActivity$PhoneView");
        for (boolean changeNumber : new boolean[]{true, false}) {
            Object owner = login.getConstructor().newInstance();
            if (changeNumber) login.getMethod("changePhoneNumber").invoke(owner);
            java.lang.reflect.Field keyboard = login.getDeclaredField("keyboardView");
            keyboard.setAccessible(true);
            keyboard.set(owner, keyboard.getType().getConstructor(Context.class).newInstance(activity));
            ViewGroup page = (ViewGroup) phone.getConstructor(login, Context.class).newInstance(owner, activity);
            try {
                phone.getMethod("updateColors").invoke(page);
                if (changeNumber) {
                    check(page.getChildAt(0) instanceof TextView, "change-number header was replaced");
                    continue;
                }
                render(activity, page, 340, 500);
                render(activity, page, 268, 340);
            } finally {
                phone.getMethod("onDestroyActivity").invoke(page);
            }
        }
    }

    private static void render(Activity activity, ViewGroup page, int widthDp, int heightDp) throws Exception {
        float density = activity.getResources().getDisplayMetrics().density;
        int w = Math.round(widthDp * density), h = Math.round(heightDp * density);
        page.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        page.layout(0, 0, w, h);
        Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            Class<?> theme = activity.getClassLoader().loadClass("org.telegram.ui.ActionBar.Theme");
            image.eraseColor((int) theme.getMethod("getColor", int.class)
                    .invoke(null, theme.getField("key_windowBackgroundWhite").getInt(null)));
            page.draw(new Canvas(image));
            File dir = new File(activity.getExternalFilesDir(null), "task9");
            check(dir.isDirectory() || dir.mkdirs(), "could not create screenshot folder");
            try (FileOutputStream out = new FileOutputStream(new File(dir, "login-" + widthDp + ".png"))) {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, out), "screenshot failed");
            }
        } finally {
            image.recycle();
        }
        check(page.getChildAt(0) instanceof ImageView, "missing MawGram logo above phone form");
        ImageView icon = (ImageView) page.getChildAt(0);
        int id = activity.getResources().getIdentifier("mawgram_logo_256", "drawable", activity.getPackageName());
        Bitmap logo = ((BitmapDrawable) activity.getDrawable(id)).getBitmap();
        check(icon.getDrawable() instanceof BitmapDrawable
                && logo.sameAs(((BitmapDrawable) icon.getDrawable()).getBitmap()), "wrong app icon");
        check(icon.getScaleType() == ImageView.ScaleType.FIT_CENTER && icon.getColorFilter() == null,
                "login icon cropped or tinted");
        check(icon.getTop() >= 0 && Math.abs(icon.getLeft() + icon.getRight() - w) <= 1
                && icon.getPaddingLeft() > 0 && icon.getPaddingTop() > 0
                && icon.getWidth() > icon.getPaddingLeft() + icon.getPaddingRight()
                && icon.getHeight() > icon.getPaddingTop() + icon.getPaddingBottom(),
                "login icon outside safe bounds on " + widthDp + "dp form");
        check(page.getChildAt(1) instanceof TextView && icon.getBottom() <= page.getChildAt(1).getTop(),
                "logo overlaps phone form title");
        java.lang.reflect.Field field = page.getClass().getDeclaredField("phoneOutlineView");
        field.setAccessible(true);
        View input = (View) field.get(page);
        check(input.getHeight() >= 48 * density && input.getBottom() <= h, "phone field clipped");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
