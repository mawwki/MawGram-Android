#!/usr/bin/env python3
"""Exercise the actual chat wallpaper provider under deterministic UI/worker scheduling."""
from pathlib import Path
import re
import subprocess
import tempfile

java = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java"
maw = java / "com/exteragram/messenger/maw"
ui = java / "org/telegram/ui"
glass = (maw / "MawGlass.kt").read_text()
theme = (ui / "ActionBar/Theme.java").read_text()
gradient = (ui / "Components/BackgroundGradientDrawable.java").read_text()
worker = maw / "OffscreenBlurWorker.java"
checks = {
    "nonblocking photo lookup": "Theme.getCachedWallpaper()" not in glass,
    "one ready studio frame": "fun cachedStudioFrame(" in glass,
    "offscreen backdrop": "OffscreenBlurWorker" in glass and "Utilities.globalQueue" not in glass,
    "offscreen service shader": "checkBlur(drawable)" not in theme and "OffscreenBlurWorker" in theme,
    "worker-owned gradient": "Utilities.globalQueue" not in gradient and
        "createDitheredGradientBitmap(getOrientation()" not in gradient,
    "gradient owner receives new handle": "disposable = disposables.put" not in gradient,
}
for name, ok in checks.items():
    print("PASS" if ok else "FAIL", name, flush=True)

# Only Android dependencies and the dispatcher are fakes. UI-only callbacks, worker-only
# blur and stale results are asserted by draining the two queues separately.
def real(path):
    return re.sub(r"^(package|import) .*?;|\bpublic (?=(?:final )?class )", "", path.read_text(),
                  flags=re.M).replace("android.view.View", "View")

source = """
import java.util.*;
import java.lang.ref.WeakReference;
import java.util.function.Consumer;
import java.util.concurrent.*;
class Bitmap {
    int gen = 1;
    boolean recycled;
    final int width, height;
    Bitmap() { this(90,120); }
    Bitmap(int w, int h) { width=w; height=h; }
    int getGenerationId() { return gen; }
    boolean isMutable() { return false; }
    boolean isRecycled() { return recycled; }
    int getWidth() { return width; }
    int getHeight() { return height; }
    enum Config { ARGB_8888, HARDWARE }
    Config config=Config.ARGB_8888;
    Config getConfig() { return config; }
    boolean alpha = true;
    boolean hasAlpha() { return alpha; }
    void setHasAlpha(boolean alpha) { this.alpha = alpha; }
    Bitmap copy(Config c, boolean mutable) { return new Bitmap(); }
    static Bitmap createBitmap(int w,int h,Config c) { return new Bitmap(w,h); }
    static Bitmap createScaledBitmap(Bitmap src,int w,int h,boolean f) {
        return w==src.width && h==src.height ? src : new Bitmap(w,h);
    }
}
class Rect { Rect() {} Rect(Rect r) {} void set(Rect r) {} Rect(int a,int b,int c,int d) {} }
class Canvas {
    Canvas(Bitmap b) {}
    void drawBitmap(Bitmap b,Rect from,Rect to,Paint p) {
        if (b.getConfig() == Bitmap.Config.HARDWARE) throw new AssertionError("software Canvas received hardware bitmap");
    }
}
class Paint {
    static final int FILTER_BITMAP_FLAG = 1;
    Paint(int flags) {}
    void setColorFilter(ColorMatrixColorFilter c) {}
}
class ColorMatrix { void setSaturation(float f) {} }
class ColorMatrixColorFilter { ColorMatrixColorFilter(ColorMatrix m) {} }
class Color { static int BLACK = 0; }
class Build { static class VERSION { static int SDK_INT=33; } static class VERSION_CODES { static int O=26; } }
class Drawable {
    Rect getBounds() { return new Rect(); }
    void setBounds(Rect r) {}
    void setBounds(int a,int b,int c,int d) {}
    void draw(Canvas c) { Check.ui(); }
}
class BitmapDrawable extends Drawable {
    Bitmap bitmap = new Bitmap();
    Bitmap getBitmap() { Check.ui(); return bitmap; }
}
class ColorDrawable extends Drawable { int getColor() { return 7; } }
class MotionBackgroundDrawable extends BitmapDrawable { int getIntensity() { return 1; } }
class ChatBackgroundDrawable extends Drawable { Drawable getDrawable(boolean a) { return null; } }
class View { void invalidate() { Check.ui(); } }
class SizeNotifierFrameLayout extends View {
    Drawable image;
    GlassSource source;
    int changes;
    WallpaperBitmapProvider provider = new WallpaperBitmapProvider();
    Drawable getBackgroundImage() { Check.ui(); return image; }
    void onUpdateBackgroundDrawable(Drawable d) {
        Check.ui(); changes++; image=d; source=provider.updateChatSource(d, this);
    }
}
interface GlassSource {}
class GlassSourceWrapped implements GlassSource { GlassSource getSource() { return null; } }
class GlassSourceColor implements GlassSource {
    int c;
    void setColor(int c) { Check.ui(); this.c=c; }
    int getColor() { return c; }
}
class GlassSourceBitmap implements GlassSource {
    Bitmap b;
    void setBitmap(Bitmap b) { Check.ui(); this.b=b; }
    Bitmap getBitmap() { return b; }
    Canvas beginRecording(int w, int h) { return new Canvas(new Bitmap()); }
    void endRecording() {}
}
class AndroidUtilities {
    static int dp(int n) { return n; }
    static void multiplyBrightnessColorMatrix(ColorMatrix c,float f) {}
    static void runOnUIThread(Runnable r,long delay) { Check.main.add(r); }
    static void cancelRunOnUIThread(Runnable r) { Check.main.remove(r); }
}
class Utilities {
    static void stackBlurBitmap(Bitmap b,int n) { Check.blur(); }
    static void blurBitmap(Bitmap b,int n) { Check.blur(); }
    static Bitmap stackBlurBitmapWithScaleFactor(Bitmap b,float f) { Check.blur(); return new Bitmap(); }
    static int averageBitmapColor(Bitmap b,int a,int c,int d,int e) { return 0; }
}
class MawGlass {
    static boolean studioBackground() { return false; }
    static Bitmap studioGlass(View v) { return null; }
    static int accent=1;
    static int accentColor() { Check.ui(); return accent; }
    static boolean enabled() { return true; }
    static boolean bgAccentTint() { return true; }
    static boolean isDarkTheme() { Check.ui(); return false; }
    static void tintBitmapInPlace(Bitmap b,int a,boolean d) { b.gen=a; }
}
class AsyncRenderEngine {
    static void execute(Runnable r) { Check.jobs.add(r); }
    static class Frames<T> {
        int epoch;
        T front;
        boolean pending;
        T getFront() { return front; }
        boolean getPending() { return pending; }
        void clear() { epoch++; pending=false; front=null; }
        void submitJava(Callable<T> render,Consumer<T> present) {
            int token=epoch; pending=true;
            execute(() -> {
                if (token != epoch) return;
                try {
                    T b=render.call();
                    Check.main.add(() -> {
                        if (token != epoch) return;
                        pending=false;
                        if (b!=null) front=b;
                        present.accept(b);
                    });
                } catch(Exception e) { throw new RuntimeException(e); }
            });
        }
    }
}
class Check {
    static Queue<Runnable> jobs=new ArrayDeque<>(), main=new ArrayDeque<>();
    static int blurs;
    static boolean worker;
    static void ui() { if(worker) throw new AssertionError("worker touched UI"); }
    static void blur() { if(!worker) throw new AssertionError("blur ran on UI"); blurs++; }
    static void drain() {
        worker=true;
        while(!jobs.isEmpty()) jobs.remove().run();
        worker=false;
        while(!main.isEmpty()) main.remove().run();
    }
    public static void main(String[] args) {
        var owner=new SizeNotifierFrameLayout();
        var a=new BitmapDrawable();
        owner.onUpdateBackgroundDrawable(a);
        owner.onUpdateBackgroundDrawable(a);
        assert jobs.size()==1 : "duplicate jobs";
        drain();
        assert owner.changes==3 && owner.source instanceof GlassSourceBitmap;
        assert ((GlassSourceBitmap)owner.source).getBitmap().gen==1;
        owner.onUpdateBackgroundDrawable(a);
        assert jobs.isEmpty() : "missed cache hit";
        a.bitmap.gen++;
        owner.onUpdateBackgroundDrawable(a);
        assert jobs.size()==1 : "ignored new bitmap generation";
        worker=true; jobs.remove().run(); worker=false;
        owner.onUpdateBackgroundDrawable(new ColorDrawable());
        int changes=owner.changes;
        drain();
        assert changes==owner.changes && owner.source instanceof GlassSourceColor : "stale frame";
        owner.onUpdateBackgroundDrawable(a);
        MawGlass.accent=9;
        owner.onUpdateBackgroundDrawable(a);
        drain();
        assert ((GlassSourceBitmap)owner.source).getBitmap().gen==9 : "stale accent";
        owner.onUpdateBackgroundDrawable(new MotionBackgroundDrawable());
        assert jobs.isEmpty() : "live wallpaper was blurred";
        owner.onUpdateBackgroundDrawable(new Drawable());
        drain();
        assert jobs.isEmpty() : "drawable callback loop";
        assert blurs>=3;
        new GradientCheck().exercise();
        var service = new OffscreenBlurWorker();
        var hardware = new BitmapDrawable();
        hardware.bitmap.config=Bitmap.Config.HARDWARE;
        int[] callbacks = {0};
        assert service.service(hardware, () -> callbacks[0]++) == null;
        drain();
        assert callbacks[0]==1;
        assert service.service(hardware, () -> {}) != null;
        service.clear();
        service.service(a, () -> callbacks[0]++);
        service.clear();
        drain();
        assert callbacks[0]==1;
        worker=true;
        for (Bitmap original : new Bitmap[]{new Bitmap(90,400), new Bitmap(400,90), new Bitmap(32,32)}) {
            int before = blurs;
            assert OffscreenBlurWorker.blurBackdrop(original, 0)==original && blurs==before;
            Bitmap sample = OffscreenBlurWorker.blurBackdrop(original, 48);
            assert sample!=original : "in-place blur corrupted the sharp wallpaper";
            assert Math.abs(sample.width*original.height-sample.height*original.width)
                    <= Math.max(original.width, original.height) : "narrow wallpaper changed aspect ratio";
            assert blurs==before+1 : "redundant native blur pass on a live sample";
        }
        worker=false;
    }
}
"""
source += """
class GradientCheck {
    interface Disposable { void dispose(); }
    interface Listener {
        void onSizeReady(int width, int height);
        void onAllSizesReady();
    }
    record IntSize(int width, int height) {}
    enum Orientation { LEFT_RIGHT, TOP_BOTTOM }
    Orientation direction = Orientation.TOP_BOTTOM;
    Orientation getOrientation() { Check.ui(); return direction; }
    int[] colors = {5,7};
    Map<IntSize,Bitmap> bitmaps = new HashMap<>();
    Map<IntSize,Boolean> isForExactBounds = new HashMap<>();
    List<DitherBatch> batches = new ArrayList<>();
    static Bitmap createDitheredGradientBitmap(Orientation orientation,int[] palette,int w,int h) {
        if (!Check.worker) throw new AssertionError("gradient ran on UI");
        if (orientation != Orientation.TOP_BOTTOM || palette[0]!=5) throw new AssertionError("mutable gradient");
        return new Bitmap();
    }
    void exercise() {
        int[] done={0,0};
        Listener listener = new Listener() {
            public void onSizeReady(int w,int h) { Check.ui(); done[0]++; }
            public void onAllSizesReady() { Check.ui(); done[1]++; }
        };
        IntSize[] sizes={new IntSize(300,500),new IntSize(500,300)};
        var delayed = startDitheringInternal(sizes, listener, 50);
        delayed.dispose();
        Check.drain();
        assert Check.jobs.isEmpty() && done[0]==0;
        var cancelled = startDitheringInternal(sizes, listener, 0);
        Check.drain();
        Check.worker=true;
        while(!Check.jobs.isEmpty()) Check.jobs.remove().run();
        Check.worker=false;
        cancelled.dispose();
        Check.drain();
        assert done[0]==0 && bitmaps.isEmpty() : "gradient published after disposal";
        var both = startDitheringInternal(sizes, listener, 0);
        colors[0]=99; direction=Orientation.LEFT_RIGHT;
        Check.drain();
        assert Check.jobs.size()==1 : "both JNI scratch buffers pending at once";
        Check.drain();
        assert done[0]==1 && done[1]==0 && Check.jobs.size()==1;
        Check.drain();
        assert done[0]==2 && done[1]==1 && bitmaps.size()==2;
        both.dispose();
        assert bitmaps.isEmpty();
    }
""" + gradient[gradient.index("private Disposable startDitheringInternal"):gradient.index("    public void dispose() {\n        if (disposed)")] + "}"
source += real(ui / "Components/chat/WallpaperBitmapProvider.java")
for file in ("BitmapChangeTracker.java", "BitmapMemoizedMetadata.java"):
    source += real(ui / "Components/blur3/utils" / file)
if worker.exists():
    source += real(worker)
with tempfile.TemporaryDirectory() as temp:
    (Path(temp) / "Check.java").write_text(source)
    subprocess.run(["javac", "Check.java"], cwd=temp, check=True)
    subprocess.run(["java", "-ea", "Check"], cwd=temp, check=True)
assert all(checks.values())
print("PASS worker scheduling, cache hit, generation, stale result, tint, motion, dither cancellation and service shader")
