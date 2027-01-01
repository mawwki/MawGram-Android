package com.exteragram.messenger.maw;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

/** Owns one developer’s badges, including the optional dog sound. Their bounds never belong to another row. */
final class MawDeveloperBadges {
    private static final int PLATFORM = 1, CHECK = 2, DECORATION = 3;
    private final MawDevelopers.Platform platform;
    private final int side;
    final Drawable leading;
    private final Drawable check;
    private final Drawable decoration;
    private final int slop;
    private float startX, startY;
    private int pressed;
    private int leadingX, leadingY, checkX, checkY;

    MawDeveloperBadges(View host, MawDevelopers.Member person, int decorationRes, int side) {
        platform = person == null ? null : person.platform;
        this.side = side;
        this.slop = ViewConfiguration.get(host.getContext()).getScaledTouchSlop();
        leading = person == null ? null : new MawBadgeRowDrawable(icon(host, platformRes(), MawOfficialChannel.BADGE_COLOR), null, side);
        // Keep the original full-colour sticker. Only the check and platform are tinted.
        decoration = decorationRes == 0 ? null : ContextCompat.getDrawable(host.getContext(), decorationRes).mutate();
        if (decoration != null) decoration.setFilterBitmap(true);
        check = person == null ? null : new LayerDrawable(new Drawable[]{
                icon(host, R.drawable.verified_area, MawOfficialChannel.BADGE_COLOR),
                icon(host, R.drawable.verified_check, Color.WHITE)});
    }

    private static Drawable icon(View view, int resource, int color) {
        Drawable result = ContextCompat.getDrawable(view.getContext(), resource).mutate();
        result.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        return result;
    }

    private int platformRes() {
        return platform == MawDevelopers.Platform.ANDROID ? R.drawable.maw_ic_android : R.drawable.maw_ic_windows;
    }

    private int title(int which) {
        return which == CHECK ? R.string.MawDeveloperTitle : platform == MawDevelopers.Platform.ANDROID
                ? R.string.MawDeveloperAndroidTitle : R.string.MawDeveloperWindowsTitle;
    }

    private int description(int which) {
        return which == CHECK ? R.string.MawDeveloperInfo : platform == MawDevelopers.Platform.ANDROID
                ? R.string.MawDeveloperAndroidInfo : R.string.MawDeveloperWindowsInfo;
    }

    Drawable trailing(Drawable medal) {
        return new MawBadgeRowDrawable(check, medal, side, decoration);
    }

    // Layout spans and compound drawables use a translated origin, unlike cells drawn directly.
    void origins(int leftX, int leftY, int rightX, int rightY) {
        leadingX = leftX;
        leadingY = leftY;
        checkX = rightX;
        checkY = rightY;
    }

    private boolean inside(Rect box, float x, float y) {
        if (box.isEmpty()) return false;
        int px = dp(1), py = dp(5);
        return x >= box.left - px && x < box.right + px && y >= box.top - py && y < box.bottom + py;
    }

    int hit(float x, float y) {
        if (leading != null && inside(leading.getBounds(), x - leadingX, y - leadingY)) return PLATFORM;
        if (check != null && inside(check.getBounds(), x - checkX, y - checkY)) return CHECK;
        if (decoration != null && inside(decoration.getBounds(), x - checkX, y - checkY)) return DECORATION;
        return 0;
    }

    boolean touch(View view, MotionEvent event) {
        int action = event.getActionMasked();
        float x = event.getX(), y = event.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            pressed = hit(x, y);
            startX = x;
            startY = y;
            return pressed != 0;
        }
        if (pressed == 0) return false;
        int which = pressed;
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN ||
                Math.abs(x - startX) > slop || Math.abs(y - startY) > slop) {
            pressed = -1;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean select = action == MotionEvent.ACTION_UP && pressed > 0 && which == hit(x, y);
            pressed = 0;
            if (select) {
                if (which == DECORATION) MawDogSound.play();
                else show(view, which);
            }
        }
        return true;
    }

    void describe(AccessibilityNodeInfo info) {
        if (platform != null) {
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.maw_developer_platform, getString(title(PLATFORM))));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.maw_developer_check, getString(title(CHECK))));
        }
        if (decoration != null) {
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.maw_dog_play, getString(R.string.MawDogPlay)));
        }
    }

    boolean perform(View view, int action) {
        if (action == R.id.maw_dog_play && decoration != null) {
            MawDogSound.play();
            return true;
        }
        if (platform == null || action != R.id.maw_developer_platform && action != R.id.maw_developer_check) return false;
        show(view, action == R.id.maw_developer_platform ? PLATFORM : CHECK);
        return true;
    }

    private static void label(LinearLayout parent, int key, boolean header) {
        TextView text = new TextView(parent.getContext());
        text.setGravity(Gravity.CENTER);
        text.setText(getString(key));
        text.setTextSize(header ? 20 : 16);
        text.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        if (header) text.setTypeface(AndroidUtilities.bold());
        text.setPadding(0, dp(header ? 17 : 8), 0, 0);
        parent.addView(text, new LinearLayout.LayoutParams(-1, -2));
    }

    private void show(View host, int which) {
        Activity activity = AndroidUtilities.findActivity(host.getContext());
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || !host.isAttachedToWindow()) return;
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(20), dp(24), dp(20), dp(8));
        ImageView image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (which == CHECK) {
            image.setImageResource(R.drawable.mawgram_logo_256);
            image.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(22));
                }
            });
            image.setClipToOutline(true);
        } else {
            image.setImageDrawable(icon(host, platformRes(), MawOfficialChannel.BADGE_COLOR));
        }
        content.addView(image, new LinearLayout.LayoutParams(dp(82), dp(82)));
        label(content, title(which), true);
        label(content, description(which), false);
        new AlertDialog.Builder(activity).setView(content).setPositiveButton(getString(R.string.Done), null).show();
    }
}
