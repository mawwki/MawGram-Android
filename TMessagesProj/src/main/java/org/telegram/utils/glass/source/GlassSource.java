package org.telegram.utils.glass.source;

import android.graphics.Canvas;

import androidx.annotation.NonNull;

public interface GlassSource {
    void draw(@NonNull Canvas canvas, float left, float top, float right, float bottom);

    /** Mutable optical composition belongs to one drawable; immutable captures may be shared. */
    default GlassSource forDrawable() {
        return this;
    }

    default long getGenerationId() {
        return 0;
    }

    /**
     * Nothing is captured behind the glass of this source: the glass would be its tint alone, with no blur of what is
     * under it, so the content would read sharply through it. A glass over such a source must be solid instead.
     */
    default boolean hasNoContent() {
        return false;
    }
}
