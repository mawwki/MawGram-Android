package local.mawgram.glass;

import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.Image;
import android.media.ImageReader;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

/** Checks the first GPU-produced buffer across EGL and ImageReader, without app rendering state. */
public final class EglReadbackChecks {
    private static final int WIDTH = 96;
    private static final int HEIGHT = 144;
    private static final int EGL_OPENGL_ES3_BIT_KHR = 0x40;
    // Canonical RGBA byte order, independent of the Java buffer's integer byte order.
    private static final int RED = 0xff0000ff;
    private static final int BLUE = 0x0000ffff;

    public static void run(Bundle result) throws Exception {
        check(Looper.myLooper() != Looper.getMainLooper(), "EGL probe must run off the UI thread");
        ArrayList<String> failures = new ArrayList<>();
        HandlerThread callbacks = new HandlerThread("EglReadbackImages");
        callbacks.start();
        try {
            Handler handler = new Handler(callbacks.getLooper());
            for (int version : new int[]{2, 3}) {
                for (boolean readBeforeSwap : new boolean[]{false, true}) {
                    String label = "ES" + version + (readBeforeSwap ? " GPU-reference" : " first-swap");
                    String key = "egl-readback-es" + version + (readBeforeSwap ? "-reference" : "-first");
                    try {
                        result.putString(key, probe(version, readBeforeSwap, label, handler, failures));
                    } catch (Exception | AssertionError error) {
                        String failure = label + ": " + error;
                        failures.add(failure);
                        result.putString(key, failure);
                        Log.e("MawChecks", "EGL readback " + label, error);
                    }
                }
            }
        } finally {
            callbacks.quitSafely();
            callbacks.join(5000);
        }
        check(failures.isEmpty(), "EGL/ImageReader interoperability: " + failures);
    }

    private static String probe(int version, boolean readBeforeSwap, String label, Handler handler,
                                ArrayList<String> failures) throws Exception {
        EGLDisplay display = EGL_NO_DISPLAY;
        EGLContext context = EGL_NO_CONTEXT;
        EGLSurface surface = EGL_NO_SURFACE;
        // Separate consumers keep every observation on a first buffer, without queue reuse.
        try (ImageReader reader = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 2)) {
            CountDownLatch available = new CountDownLatch(1);
            reader.setOnImageAvailableListener(ignored -> available.countDown(), handler);
            try {
                display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
                check(display != EGL_NO_DISPLAY, label + " eglGetDisplay");
                int[] eglVersion = new int[2];
                check(eglInitialize(display, eglVersion, 0, eglVersion, 1), label + " eglInitialize");
                int renderable = version == 3 ? EGL_OPENGL_ES3_BIT_KHR : EGL_OPENGL_ES2_BIT;
                int[] attributes = {EGL_RENDERABLE_TYPE, renderable, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE};
                EGLConfig[] configs = new EGLConfig[1];
                int[] count = new int[1];
                check(eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0)
                        && count[0] > 0 && configs[0] != null, label + " RGBA8888 window config");
                EGLConfig config = configs[0];
                context = eglCreateContext(display, config, EGL_NO_CONTEXT,
                        new int[]{EGL_CONTEXT_CLIENT_VERSION, version, EGL_NONE}, 0);
                check(context != EGL_NO_CONTEXT, label + " eglCreateContext");
                surface = eglCreateWindowSurface(display, config, reader.getSurface(),
                        new int[]{EGL_NONE}, 0);
                check(surface != EGL_NO_SURFACE, label + " eglCreateWindowSurface");
                check(eglMakeCurrent(display, surface, surface, context), label + " eglMakeCurrent");
                int[] extent = new int[2];
                check(eglQuerySurface(display, surface, EGL_WIDTH, extent, 0)
                        && eglQuerySurface(display, surface, EGL_HEIGHT, extent, 1), label + " extent query");
                int[] clientVersion = new int[1];
                check(eglQueryContext(display, context, EGL_CONTEXT_CLIENT_VERSION, clientVersion, 0),
                        label + " context version query");
                Log.i("MawChecks", "EGL readback " + label + " EGL=" + eglVersion[0] + "." + eglVersion[1]
                        + " vendor=" + eglQueryString(display, EGL_VENDOR)
                        + " version=" + eglQueryString(display, EGL_VERSION)
                        + " config=" + configDescription(display, config)
                        + " clientVersion=" + clientVersion[0] + " extent=" + extent[0] + "x" + extent[1]
                        + " GL vendor=" + glGetString(GL_VENDOR) + " renderer=" + glGetString(GL_RENDERER)
                        + " version=" + glGetString(GL_VERSION));
                check(extent[0] == WIDTH && extent[1] == HEIGHT, label + " unexpected EGL extent");

                // Clear two exact colors. No shader, viewport, matrix, or app callback can alter them.
                glDisable(GL_DITHER);
                glDisable(GL_SCISSOR_TEST);
                glClearColor(1f, 0f, 0f, 1f);
                glClear(GL_COLOR_BUFFER_BIT);
                glEnable(GL_SCISSOR_TEST);
                glScissor(WIDTH / 2, 0, WIDTH / 2, HEIGHT);
                glClearColor(0f, 0f, 1f, 1f);
                glClear(GL_COLOR_BUFFER_BIT);
                glDisable(GL_SCISSOR_TEST);
                check(glGetError() == GL_NO_ERROR, label + " clearing test pattern");

                int[] expected = expectedPixels();
                int[] gpu = null;
                String gpuState = "not read before swap";
                if (readBeforeSwap) {
                    ByteBuffer bytes = ByteBuffer.allocateDirect(WIDTH * HEIGHT * 4);
                    glReadPixels(0, 0, WIDTH, HEIGHT, GL_RGBA, GL_UNSIGNED_BYTE, bytes);
                    check(glGetError() == GL_NO_ERROR, label + " glReadPixels");
                    gpu = pixels(bytes, WIDTH * 4, 4);
                    String difference = difference(gpu, expected);
                    gpuState = describe(gpu) + " expected=" + difference;
                    Log.i("MawChecks", "EGL readback " + label + " GPU " + gpuState);
                    if (!"match".equals(difference)) failures.add(label + " GPU " + difference);
                }
                // The first-swap case deliberately has no glReadPixels/glFinish before enqueue.
                check(eglSwapBuffers(display, surface), label + " eglSwapBuffers");
                check(available.await(10, TimeUnit.SECONDS), label + " image-available callback timed out");
                try (Image image = reader.acquireNextImage()) {
                    check(image != null, label + " callback without an image");
                    check(image.getWidth() == WIDTH && image.getHeight() == HEIGHT
                            && image.getFormat() == PixelFormat.RGBA_8888
                            && image.getCropRect().equals(new Rect(0, 0, WIDTH, HEIGHT)),
                            label + " unexpected ImageReader dimensions, format, or crop");
                    Image.Plane plane = image.getPlanes()[0];
                    ByteBuffer bytes = plane.getBuffer();
                    int[] cpu = pixels(bytes, plane.getRowStride(), plane.getPixelStride());
                    String expectedDifference = difference(cpu, expected);
                    String gpuDifference = gpu == null ? "not sampled" : difference(cpu, gpu);
                    String cpuState = describe(cpu) + " expected=" + expectedDifference
                            + " GPU=" + gpuDifference + " timestamp=" + image.getTimestamp()
                            + " rowStride=" + plane.getRowStride() + " pixelStride=" + plane.getPixelStride()
                            + " position=" + bytes.position() + " limit=" + bytes.limit();
                    Log.i("MawChecks", "EGL readback " + label + " ImageReader " + cpuState);
                    if (!"match".equals(expectedDifference)) {
                        failures.add(label + " ImageReader " + expectedDifference);
                    }
                    if (gpu != null && !"match".equals(gpuDifference)) {
                        failures.add(label + " GPU/ImageReader " + gpuDifference);
                    }
                    return "GPU: " + gpuState + "; ImageReader: " + cpuState;
                }
            } finally {
                if (display != EGL_NO_DISPLAY) {
                    eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
                    if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface);
                    if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context);
                    eglTerminate(display);
                }
                eglReleaseThread();
            }
        }
    }

    private static String configDescription(EGLDisplay display, EGLConfig config) {
        int[] names = {EGL_CONFIG_ID, EGL_RED_SIZE, EGL_GREEN_SIZE, EGL_BLUE_SIZE, EGL_ALPHA_SIZE,
                EGL_RENDERABLE_TYPE, EGL_NATIVE_VISUAL_ID};
        String[] labels = {"id", "r", "g", "b", "a", "renderable", "visual"};
        StringBuilder description = new StringBuilder();
        int[] value = new int[1];
        for (int i = 0; i < names.length; i++) {
            check(eglGetConfigAttrib(display, config, names[i], value, 0), "EGL config attribute " + labels[i]);
            if (i > 0) description.append(',');
            description.append(labels[i]).append('=').append(value[0]);
        }
        return description.toString();
    }

    private static int[] expectedPixels() {
        int[] expected = new int[WIDTH * HEIGHT];
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) expected[y * WIDTH + x] = x < WIDTH / 2 ? RED : BLUE;
        }
        return expected;
    }

    private static int[] pixels(ByteBuffer bytes, int rowStride, int pixelStride) {
        check(pixelStride >= 4 && rowStride >= WIDTH * pixelStride, "Invalid RGBA strides");
        int origin = bytes.position();
        check((long) origin + (HEIGHT - 1L) * rowStride + (WIDTH - 1L) * pixelStride + 4 <= bytes.limit(),
                "RGBA plane smaller than its declared dimensions and strides");
        int[] pixels = new int[WIDTH * HEIGHT];
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                int index = origin + y * rowStride + x * pixelStride;
                pixels[y * WIDTH + x] = (bytes.get(index) & 255) << 24
                        | (bytes.get(index + 1) & 255) << 16
                        | (bytes.get(index + 2) & 255) << 8 | bytes.get(index + 3) & 255;
            }
        }
        return pixels;
    }

    private static String describe(int[] pixels) {
        HashSet<Integer> colors = new HashSet<>();
        for (int pixel : pixels) colors.add(pixel);
        StringBuilder samples = new StringBuilder();
        for (int y : new int[]{8, HEIGHT / 2, HEIGHT - 9}) {
            for (int x : new int[]{8, WIDTH - 9}) {
                if (samples.length() > 0) samples.append(',');
                samples.append(x).append('/').append(y).append('=').append(hex(pixels[y * WIDTH + x]));
            }
        }
        return "uniqueRGBA=" + colors.size() + " samples=" + samples;
    }

    private static String difference(int[] actual, int[] expected) {
        int count = 0, first = -1;
        for (int i = 0; i < actual.length; i++) {
            if (actual[i] != expected[i]) {
                if (first < 0) first = i;
                count++;
            }
        }
        return first < 0 ? "match" : count + "/" + actual.length + " mismatches, first="
                + first % WIDTH + "/" + first / WIDTH + " actual=" + hex(actual[first])
                + " expected=" + hex(expected[first]);
    }

    private static String hex(int rgba) {
        return String.format(Locale.ROOT, "%08x", rgba);
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
