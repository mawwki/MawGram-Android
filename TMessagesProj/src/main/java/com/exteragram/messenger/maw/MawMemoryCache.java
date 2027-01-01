package com.exteragram.messenger.maw;

import android.content.ComponentCallbacks2;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.ImageReceiver;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Cells.ChatMessageCell;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.ForegroundDetector;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;

/** UI-thread ownership of memory caches. No database or file operations here. */
public final class MawMemoryCache {
    private static final int KEYS_PER_CHAT = 8;
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static final LinkedHashMap<String, Set<String>> recent = new LinkedHashMap<>(4, .75f, true);
    // Navigation eviction spans several UI turns. Even a pass already in progress
    // must protect keys remembered when a second chat closes between batches.
    private static final Set<String> navigationKeys = new HashSet<>();
    private static final Runnable navigate = () -> trim(45, false);
    private static final Runnable hide = () -> {
        ForegroundDetector detector = ForegroundDetector.getInstance();
        if (detector == null || detector.isBackground()) trimCaches(12, true);
    };
    private static int generation;
    private static boolean cold;

    private MawMemoryCache() {}

    public static void onBackground() {
        ui.removeCallbacks(navigate);
        ui.removeCallbacks(hide);
        trimLayers(true);
        if (MawConfig.smartCacheEnabled()) ui.postDelayed(hide, 1200);
    }

    public static void onForeground() {
        ui.removeCallbacks(hide);
        generation++;
        if (cold) {
            cold = false;
            MawGlass.prewarmBackdrop();
        }
    }

    @SuppressWarnings("deprecation")
    public static void onTrimMemory(int level) {
        if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            onBackground();
        } else if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            boolean hidden = level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND;
            trim(hidden || level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ? 0 : 12, hidden);
        }
    }

    public static void onLowMemory() {
        ForegroundDetector detector = ForegroundDetector.getInstance();
        trim(0, detector == null || detector.isBackground());
    }

    public static void onNavigation() {
        ui.removeCallbacks(navigate);
        if (MawConfig.smartCacheEnabled()) ui.postDelayed(navigate, 550);
    }

    // Keep only keys for at most two conversations. No fragment, message or bitmap is retained here.
    public static void remember(int account, long dialog, ViewGroup list) {
        if (list == null || dialog == 0 || !MawConfig.smartCacheEnabled()) return;
        HashSet<String> keys = new HashSet<>();
        for (int i = list.getChildCount() - 1; i >= 0 && keys.size() < KEYS_PER_CHAT; i--) {
            View child = list.getChildAt(i);
            if (!(child instanceof ChatMessageCell)) continue;
            ChatMessageCell cell = (ChatMessageCell) child;
            ImageReceiver photo = cell.getPhotoImage(), avatar = cell.getAvatarImage();
            if (avatar != null && avatar.getImageKey() != null) keys.add(avatar.getImageKey());
            if (keys.size() == KEYS_PER_CHAT) break;
            if (photo != null && photo.getThumbKey() != null) keys.add(photo.getThumbKey());
            if (keys.size() == KEYS_PER_CHAT) break;
            if (photo != null && photo.getImageKey() != null) keys.add(photo.getImageKey());
        }
        if (keys.isEmpty()) return;
        recent.put(account + ":" + dialog, keys);
        if (recent.size() > 2) recent.remove(recent.keySet().iterator().next());
        navigationKeys.clear();
        for (Set<String> group : recent.values()) navigationKeys.addAll(group);
    }

    /** Wait for the outgoing view to detach. A fragment reused by navigation keeps its data. */
    public static void closed(BaseFragment screen, Runnable release) {
        if (!MawConfig.smartCacheEnabled()) return;
        View view = screen.getFragmentView();
        Runnable cleanup = () -> {
            if (!screen.isFinished || view != null && view.isAttachedToWindow()) return;
            release.run();
            onNavigation();
        };
        if (view == null || !view.isAttachedToWindow()) {
            ui.post(cleanup);
        } else {
            view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) {}
                @Override public void onViewDetachedFromWindow(View v) {
                    v.removeOnAttachStateChangeListener(this);
                    ui.post(cleanup);
                }
            });
        }
    }

    private static void trim(int percent, boolean hidden) {
        ui.removeCallbacks(navigate);
        if (hidden || percent == 0) ui.removeCallbacks(hide);
        trimLayers(hidden);
        trimCaches(percent, hidden);
    }

    // EGL lifetimes follow the visible UI even when the optional image cache is off.
    private static void trimLayers(boolean hidden) {
        if (hidden) cold = true;
        MawGlass.trimInactiveLayers(hidden);
    }

    private static void trimCaches(int percent, boolean hidden) {
        if (!MawConfig.smartCacheEnabled()) return;
        if (percent < 45) {
            recent.clear();
            navigationKeys.clear();
        }
        MawRowBanner.trimMemory(percent == 0 || hidden);
        AnimatedEmojiDrawable.trimDetached();
        images(++generation, percent, percent < 45 ? Collections.emptySet() : navigationKeys);
    }

    private static void images(int token, int percent, Set<String> warm) {
        if (token != generation || !MawConfig.smartCacheEnabled()) return;
        if (ImageLoader.trimUnusedImages(percent, warm)) {
            ui.postDelayed(() -> images(token, percent, warm), 16);
        }
    }
}
