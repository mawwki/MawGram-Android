package org.telegram.messenger;

import android.util.Log;

/**
 * Free-form messages, tags, thread names and Throwable text may all contain account
 * data. Build records from code locations instead of trying to recognize secrets.
 * This path also runs in the isolated widget process, before app preferences exist.
 */
public final class PrivateLog {
    private static final String TAG = "tmessages";
    private static final int MAX_FRAMES = 16;

    private PrivateLog() {
    }

    static String caller() {
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            String owner = frame.getClassName();
            if (owner.equals(PrivateLog.class.getName()) || owner.equals(FileLog.class.getName())
                    || owner.equals("com.exteragram.messenger.utils.AppUtils")) {
                continue;
            }
            StringBuilder out = new StringBuilder();
            appendFrame(out, frame);
            return out.toString();
        }
        return "unknown caller";
    }

    private static void appendFrame(StringBuilder out, StackTraceElement frame) {
        String owner = frame.getClassName();
        if (owner.startsWith("org.telegram.") || owner.startsWith("com.exteragram.")
                || owner.startsWith("android.") || owner.startsWith("androidx.")
                || owner.startsWith("java.") || owner.startsWith("kotlin.")) {
            out.append(owner).append('.').append(frame.getMethodName()).append(':').append(frame.getLineNumber());
        } else {
            out.append("<external>");
        }
    }

    static void appendFrames(StringBuilder out, StackTraceElement[] frames) {
        for (int i = 0; i < Math.min(MAX_FRAMES, frames.length); i++) {
            out.append("\n  at ");
            appendFrame(out, frames[i]);
        }
    }

    static String describe(Throwable error) {
        if (error == null) {
            return caller();
        }
        StringBuilder out = new StringBuilder();
        for (int depth = 0; error != null && depth < 4; depth++) {
            if (depth > 0) {
                out.append("\nCaused by ");
            }
            out.append(error.getClass().getName());
            appendFrames(out, error.getStackTrace());
            error = error.getCause();
        }
        return out.toString();
    }

    public static void d() {
        if (BuildConfig.DEBUG_VERSION) Log.d(TAG, caller());
    }

    public static void w(Throwable error) {
        if (BuildConfig.DEBUG_VERSION) Log.w(TAG, describe(error));
    }

    public static void e(Throwable error) {
        if (BuildConfig.DEBUG_VERSION) Log.e(TAG, describe(error));
    }
}
