package org.telegram.ui;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.view.View;

import androidx.annotation.NonNull;

import com.exteragram.messenger.maw.MawGlass;

import org.telegram.utils.glass.source.GlassSource;

import java.util.function.Supplier;

/** Wallpaper in the capture root's coordinates, under the live page capture. Never draws the page itself. */
public final class MawGlassSource implements GlassSource {
    private final Supplier<View> root;
    private final GlassSource fallback;
    private final RectF bounds = new RectF();

    public MawGlassSource(Supplier<View> root, GlassSource fallback) {
        this.root = root;
        this.fallback = fallback;
    }

    @Override
    public void draw(@NonNull Canvas canvas, float left, float top, float right, float bottom) {
        if (!MawGlass.enabled()) {
            fallback.draw(canvas, left, top, right, bottom);
            return;
        }
        // With unified wallpaper or blur disabled, the caller still paints the tint over the
        // live capture. Drawing the fallback colour here too would apply that tint twice.
        if (!MawGlass.unifiedBackground() || MawGlass.blurStrength() == 0) return;
        final View host = root.get();
        if (host != null) {
            bounds.set(left, top, right, bottom);
            MawGlass.paintGlassBackdrop(canvas, host, bounds, 0f);
        }
    }

    @Override
    public long getGenerationId() {
        return MawGlass.enabled() ? MawGlass.wallpaperGeneration() : fallback.getGenerationId();
    }
}
