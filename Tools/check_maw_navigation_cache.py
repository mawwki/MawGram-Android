#!/usr/bin/env python3
"""Run the production memory coordinator and LRU with deterministic UI turns."""
import re
import subprocess
import tempfile
from pathlib import Path

java = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java"
memory = java / "com/exteragram/messenger/maw/MawMemoryCache.java"
lru = java / "org/telegram/messenger/LruCache.java"
source = """
import java.util.*;
import org.telegram.messenger.LruCache;

class Handler {
    static final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    Handler(Looper looper) {}
    void post(Runnable r) { queue.addLast(r); }
    void postDelayed(Runnable r, long delay) { post(r); }
    void removeCallbacks(Runnable r) { queue.removeIf(job -> job == r); }
    static void drain() { while (!queue.isEmpty()) queue.remove().run(); }
}
class Looper { static Looper getMainLooper() { return null; } }
class ComponentCallbacks2 {
    static final int TRIM_MEMORY_UI_HIDDEN=20, TRIM_MEMORY_RUNNING_MODERATE=5,
            TRIM_MEMORY_BACKGROUND=40, TRIM_MEMORY_RUNNING_CRITICAL=15;
}
class View {
    interface OnAttachStateChangeListener {
        void onViewAttachedToWindow(View v);
        void onViewDetachedFromWindow(View v);
    }
    boolean isAttachedToWindow() { return false; }
    void addOnAttachStateChangeListener(OnAttachStateChangeListener listener) {}
    void removeOnAttachStateChangeListener(OnAttachStateChangeListener listener) {}
}
class ViewGroup extends View {
    final List<View> cells = new ArrayList<>();
    int getChildCount() { return cells.size(); }
    View getChildAt(int i) { return cells.get(i); }
}
class BaseFragment { boolean isFinished; View getFragmentView() { return null; } }
class ImageReceiver {
    final String key;
    ImageReceiver(String key) { this.key = key; }
    String getThumbKey() { return key + "-thumb"; }
    String getImageKey() { return key; }
}
class ChatMessageCell extends View {
    final String key;
    ChatMessageCell(String key) { this.key = key; }
    ImageReceiver getPhotoImage() { return new ImageReceiver(key); }
    ImageReceiver getAvatarImage() { return new ImageReceiver(key + "-avatar"); }
}
class ImageLoader {
    static final LruCache<String> cache = new LruCache<>(100);
    static boolean trimUnusedImages(int percent, Set<String> warm) {
        return cache.trimUnused(percent, 16, (key, image) -> warm.contains(key));
    }
}
class MawConfig { static boolean smartCacheEnabled() { return true; } }
class ForegroundDetector {
    static ForegroundDetector getInstance() { return null; }
    boolean isBackground() { return true; }
}
class AnimatedEmojiDrawable { static void trimDetached() {} }
class MawGlass { static void trimInactiveLayers(boolean hidden) {} static void prewarmBackdrop() {} }
class MawRowBanner { static void trimMemory(boolean full) {} }

class Check {
    static void fill(String prefix, int count) {
        for (int i=0; i<count; i++) ImageLoader.cache.put(prefix + i, "image");
    }
    public static void main(String[] args) {
        LruCache<String> cache = ImageLoader.cache;
        fill("old", 16);
        cache.put("photo", "image");
        fill("other", 45);
        MawMemoryCache.onNavigation();
        Handler.queue.remove().run();
        assert cache.size() == 46 && cache.contains("photo");
        // Close another chat while the first pass is waiting to resume.
        ViewGroup chat = new ViewGroup();
        chat.cells.add(new ChatMessageCell("photo"));
        MawMemoryCache.remember(0, 101, chat);
        MawMemoryCache.onNavigation();
        Handler.drain();
        boolean survived = cache.contains("photo");
        assert cache.size() == 45;

        cache.evictAll();
        ViewGroup album = new ViewGroup();
        for (int i=0; i<4; i++) {
            String key = "p" + i;
            album.cells.add(new ChatMessageCell(key));
            for (String suffix : new String[]{"", "-thumb", "-avatar"}) cache.put(key + suffix, "image");
        }
        fill("other", 45);
        MawMemoryCache.remember(0, 102, album);
        MawMemoryCache.onNavigation();
        Handler.drain();
        int retained = 0;
        for (int i=0; i<4; i++) {
            for (String suffix : new String[]{"", "-thumb", "-avatar"})
                if (cache.contains("p" + i + suffix)) retained++;
        }
        System.out.println("Recent photo survived overlapping trims: " + survived +
                ", images retained per album: " + retained);
        assert survived && retained == 8;
        assert cache.contains("p3") && cache.contains("p2") && !cache.contains("p0");

        cache.evictAll();
        cache.put("photo", "image");
        cache.put("p3", "image");
        cache.put("third", "image");
        fill("other", 45);
        ViewGroup third = new ViewGroup();
        third.cells.add(new ChatMessageCell("third"));
        MawMemoryCache.remember(1, 101, third);
        MawMemoryCache.onNavigation();
        Handler.drain();
        assert !cache.contains("photo") && cache.contains("p3") && cache.contains("third");
        System.out.println("Only the two latest conversations stayed warm across accounts");

        cache.evictAll();
        fill("old", 16);
        cache.put("photo", "image");
        MawMemoryCache.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
        MawMemoryCache.remember(0, 101, chat);
        Handler.drain();
        assert cache.size() == 0;
        System.out.println("Critical pressure released all inactive images");
    }
}
"""

with tempfile.TemporaryDirectory() as directory:
    path = Path(directory) / "MawMemoryCache.java"
    path.write_text(source + re.sub(r"^(package|import) .*?;", "", memory.read_text(), flags=re.M))
    subprocess.run(["javac", "-d", directory, str(path), str(lru)], check=True)
    subprocess.run(["java", "-ea", "-cp", directory, "Check"], check=True)
