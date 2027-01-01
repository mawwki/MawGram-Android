package org.telegram.ui.ActionBar;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.view.View;
import android.view.ViewGroup;

import com.exteragram.messenger.maw.MawGlass;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;

/** Keeps existing hit targets, ripple feedback and blur sources when splitting a menu into circles. */
final class MawChrome {
    private MawChrome() {}

    static void button(Canvas canvas, View button, float dx, float dy, float alpha,
                       BlurredBackgroundDrawable blur, int padding) {
        if (button == null || button.getVisibility() != View.VISIBLE || button.getAlpha() <= 0) return;
        float x = dx + button.getX() + button.getWidth() * .5f;
        float y = dy + button.getY() + button.getHeight() * .5f;
        float diameter = Math.min(dp(42), Math.min(button.getWidth(), button.getHeight()));
        diameter *= Math.min(button.getScaleX(), button.getScaleY());
        alpha *= button.getAlpha();
        if (diameter < 1 || alpha <= 0) return;
        if (blur == null) {
            MawGlass.drawActionCircle(canvas, x, y, diameter, alpha);
        } else {
            int half = Math.round(diameter / 2) + padding;
            blur.setBounds(Math.round(x) - half, Math.round(y) - half, Math.round(x) + half, Math.round(y) + half);
            blur.setAlpha(Math.min(255, Math.round(255 * alpha)));
            blur.draw(canvas);
        }
    }

    static boolean menu(Canvas canvas, ViewGroup menu, BlurredBackgroundDrawable blur, int padding) {
        if (!MawGlass.enabled() || menu == null || menu.getVisibility() != View.VISIBLE || menu.getAlpha() <= 0) return false;
        boolean split = false;
        for (int i = 0; i < menu.getChildCount(); i++) {
            View v = menu.getChildAt(i);
            if (!(v instanceof ActionBarMenuItem) || v.getVisibility() != View.VISIBLE) continue;
            if (((ActionBarMenuItem) v).iconView == null || v.getWidth() > dp(64)) return false;
            split = true;
        }
        if (!split) return false;
        for (int i = 0; i < menu.getChildCount(); i++) {
            View v = menu.getChildAt(i);
            if (v instanceof ActionBarMenuItem) {
                button(canvas, v, menu.getX() - menu.getScrollX(), menu.getY(), menu.getAlpha(), blur, padding);
            }
        }
        return true;
    }

    /** Preserve nine-patch insets, alpha, and live theme filters even on devices without window blur. */
    static final class Panel extends DrawableWrapper implements View.OnAttachStateChangeListener {
        private final Rect inset = new Rect();
        private final RectF rect = new RectF();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean sheet;
        private final int radiusDp;
        private ColorFilter filter;
        private enum Material { THEME, CALLER, TRANSPARENT }
        private Material material = Material.THEME;

        private View owner;
        private Theme.ResourcesProvider resourcesProvider;
        private MawWindowBackdrop backdrop;

        void useCallerMaterial() { useCallerMaterial(Color.WHITE); }

        // A pager can deliberately give material ownership to its child sheets.
        void useCallerMaterial(int color) {
            material = Color.alpha(color) == 0 ? Material.TRANSPARENT : Material.CALLER;
            if (owner != null && owner.isAttachedToWindow()) {
                if (material == Material.TRANSPARENT) onViewDetachedFromWindow(owner);
                else onViewAttachedToWindow(owner);
            }
            invalidateSelf();
        }

        void bind(View view, Theme.ResourcesProvider provider) {
            resourcesProvider = provider;
            if (owner == view) return;
            if (owner != null) {
                owner.removeOnAttachStateChangeListener(this);
                onViewDetachedFromWindow(owner);
            }
            owner = view;
            if (view != null) {
                view.addOnAttachStateChangeListener(this);
                if (view.isAttachedToWindow()) onViewAttachedToWindow(view);
            }
        }

        @Override public void onViewAttachedToWindow(View view) {
            if (material != Material.TRANSPARENT && backdrop == null && MawGlass.enabled() && MawGlass.blurStrength() > 0) {
                backdrop = MawWindowBackdrop.attach(view);
            }
        }

        @Override public void onViewDetachedFromWindow(View view) {
            if (backdrop != null) {
                backdrop.detach(view);
                backdrop = null;
            }
        }

        Panel(Drawable original, int radiusDp, boolean sheet) {
            super(original);
            this.sheet = sheet;
            this.radiusDp = radiusDp;
            original.getPadding(inset);
        }

        @Override public void setColorFilter(ColorFilter filter) {
            this.filter = filter;
            super.setColorFilter(filter);
        }

        @Override public ColorFilter getColorFilter() {
            return filter;
        }

        @Override public void draw(Canvas canvas) {
            final boolean glass = MawGlass.enabled();
            if (material == Material.TRANSPARENT || !glass && (material == Material.CALLER || !MawGlass.expressivePanels() || filter == null)) {
                super.draw(canvas);
                return;
            }
            Rect b = getBounds();
            int r = dp(radiusDp);
            rect.set(b.left + inset.left, b.top + inset.top, b.right - inset.right,
                    sheet ? b.bottom + r : b.bottom - inset.bottom);
            if (rect.isEmpty()) return;
            if (sheet) {
                canvas.save();
                canvas.clipRect(b);
            }
            float alpha = getAlpha() / 255f;
            boolean dark = glass && MawGlass.isDarkTheme(resourcesProvider);
            if (glass && owner != null && owner.isAttachedToWindow() && MawGlass.blurStrength() > 0) {
                if (backdrop != null) {
                    backdrop.draw(canvas, owner, rect, r, alpha, dark);
                } else {
                    MawGlass.paintGlassBackdrop(canvas, owner, rect, r, alpha, dark);
                }
            }
            paint.setColorFilter(filter);
            paint.setColor(Color.WHITE);
            paint.setAlpha(glass ? Math.round(getAlpha() * MawGlass.glassPanelAlpha()) : getAlpha());
            canvas.drawRoundRect(rect, r, r, paint);
            if (glass) MawGlass.paintGlassRim(canvas, rect, r, alpha, dark);
            if (sheet) canvas.restore();
        }
    }
}
