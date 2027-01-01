/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.os.Debug;
import android.util.Log;

import org.telegram.messenger.time.FastDateFormat;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.LaunchActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public class FileLog {
    public static boolean databaseIsMalformed;
    private static final String TAG = "tmessages";
    private static final String LOG_PREFIX = "maw_debug_";
    private static final int MAX_PENDING_PROTOCOL_DUMPS = 8;
    private static final AtomicInteger pendingProtocolDumps = new AtomicInteger();

    private static final FileLog INSTANCE = new FileLog();
    private DispatchQueue2 logQueue;
    private FastDateFormat dateFormat;
    private OutputStreamWriter streamWriter;
    private File currentFile;

    private FileLog() {
    }

    public static FileLog getInstance() {
        return INSTANCE;
    }

    private static boolean enabled() {
        // Release builds must stay silent even if a previous install enabled logs.
        return BuildConfig.DEBUG_VERSION && BuildVars.LOGS_ENABLED;
    }

    public static void dumpResponseAndRequest(int account, TLObject request, TLObject response, TLRPC.TL_error error, long requestMsgId, long startRequestTimeInMillis, int requestToken) {
        if (!enabled() || !BuildVars.DEBUG_PRIVATE_VERSION || request == null) {
            return;
        }
        String name = request.getClass().getSimpleName();
        if (error == null && ("TL_upload_getFile".equals(name) || "TL_upload_getWebFile".equals(name))) {
            return;
        }
        long elapsed = System.currentTimeMillis() - startRequestTimeInMillis;
        String result = error != null ? "error" : response == null ? "empty" : response.getClass().getSimpleName();
        postProtocolDump(error != null ? Log.ERROR : Log.DEBUG, name + " -> " + result + " elapsedMs=" + elapsed);
    }

    public static void dumpUnparsedMessage(TLObject message, long messageId, int account) {
        if (enabled() && BuildVars.DEBUG_PRIVATE_VERSION && message != null) {
            postProtocolDump(Log.DEBUG, "receive " + message.getClass().getSimpleName());
        }
    }

    private static void postProtocolDump(int priority, String record) {
        // Never retain a mutable TLObject or its payload in the logging queue.
        if (pendingProtocolDumps.incrementAndGet() > MAX_PENDING_PROTOCOL_DUMPS) {
            pendingProtocolDumps.decrementAndGet();
            return;
        }
        boolean posted = false;
        try {
            posted = getInstance().queue().postRunnable(() -> {
                try {
                    if (enabled()) {
                        Log.println(priority, "MTProto", record);
                        getInstance().write(priority == Log.ERROR ? "E" : "D", record);
                    }
                } finally {
                    pendingProtocolDumps.decrementAndGet();
                }
            });
        } finally {
            if (!posted) {
                pendingProtocolDumps.decrementAndGet();
            }
        }
    }

    private synchronized DispatchQueue2 queue() {
        if (logQueue == null) {
            logQueue = new DispatchQueue2("logQueue");
        }
        return logQueue;
    }

    // Only logQueue owns the writer, including file creation and opt-out cleanup.
    private void open() throws IOException {
        if (streamWriter != null || !enabled()) {
            return;
        }
        File dir = AndroidUtilities.getLogsDir();
        if (dir == null) {
            return;
        }
        dateFormat = FastDateFormat.getInstance("dd_MM_yyyy_HH_mm_ss.SSS", Locale.US);
        String date = dateFormat.format(System.currentTimeMillis());
        currentFile = new File(dir, LOG_PREFIX + date + ".txt");
        streamWriter = new OutputStreamWriter(new FileOutputStream(currentFile));
        streamWriter.write("-----start log " + date + "-----\n");
        streamWriter.flush();
    }

    private void write(String level, String record) {
        try {
            open();
            if (enabled() && streamWriter != null && record != null) {
                streamWriter.write(dateFormat.format(System.currentTimeMillis()) + " " + level + "/" + TAG + ": " + record + "\n");
                streamWriter.flush();
            }
        } catch (Exception e) {
            PrivateLog.e(e);
            if (AndroidUtilities.isENOSPC(e)) {
                LaunchActivity.checkFreeDiscSpaceStatic(1);
            }
        }
    }

    public static void ensureInitied() {
        if (enabled()) {
            INSTANCE.queue().postRunnable(() -> INSTANCE.write(null, null));
        }
    }

    // These native writers bypass the Java record formatter.
    public static String getNetworkLogPath() {
        return "";
    }

    public static String getTonlibLogPath() {
        return "";
    }

    private static void emit(int priority, String level, String record, boolean terminate) {
        Log.println(priority, TAG, record);
        boolean posted = INSTANCE.queue().postRunnable(() -> {
            try {
                INSTANCE.write(level, record);
            } finally {
                if (terminate) {
                    System.exit(2);
                }
            }
        });
        if (terminate && !posted) {
            System.exit(2);
        }
    }

    // Retain the public API, but never give a free-form string or throwable to a sink.
    public static void e(String message, Throwable exception) {
        if (enabled()) {
            emit(Log.ERROR, "E", PrivateLog.describe(exception), false);
        }
    }

    public static void e(String message) {
        if (enabled()) {
            emit(Log.ERROR, "E", PrivateLog.caller(), false);
        }
    }

    public static void e(Throwable e) {
        if (!enabled()) {
            return;
        }
        if (e != null && !databaseIsMalformed && e.getMessage() != null && e.getMessage().contains("disk image is malformed")) {
            databaseIsMalformed = true;
            File filesDir = new File(ApplicationLoader.getFilesDirFixed(), "malformed_database/");
            filesDir.mkdirs();
            for (File file : MessagesStorage.getInstance(UserConfig.selectedAccount).getDatabaseFiles()) {
                try {
                    AndroidUtilities.copyFile(file, new File(filesDir, file.getName()));
                } catch (IOException ex) {
                    FileLog.e(ex);
                }
            }
        }
        emit(Log.ERROR, "E", PrivateLog.describe(e), false);
    }

    public static void fatal(Throwable e) {
        fatal(e, true);
    }

    public static void fatal(Throwable e, boolean logToAppCenter) {
        if (enabled()) {
            if (e instanceof OutOfMemoryError) {
                getInstance().dumpMemory(false);
            }
            emit(Log.ERROR, "FATAL", PrivateLog.describe(e), BuildVars.DEBUG_PRIVATE_VERSION);
        }
    }

    public void dumpMemory(boolean force) {
        if (!BuildConfig.DEBUG_VERSION) {
            return;
        }
        if (force) {
            // Explicit developer action only. Never include heap data in shareable logs.
            try {
                File target = new File(ApplicationLoader.getFilesDirFixed(), "debug_heap.hprof");
                Debug.dumpHprofData(target.getAbsolutePath());
            } catch (Exception e) {
                PrivateLog.e(e);
            }
        } else if (enabled()) {
            Runtime runtime = Runtime.getRuntime();
            emit(Log.ERROR, "E", "heap used=" + (runtime.totalMemory() - runtime.freeMemory())
                    + " max=" + runtime.maxMemory(), false);
        }
    }

    public static void dumpANR() {
        if (!enabled()) {
            return;
        }
        StringBuilder out = new StringBuilder("ANR");
        for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
            out.append("\nThread #").append(entry.getKey().getId()).append(' ').append(entry.getKey().getState());
            PrivateLog.appendFrames(out, entry.getValue());
        }
        emit(Log.ERROR, "E", out.toString(), false);
        getInstance().dumpMemory(false);
    }

    public static void d(String message) {
        if (enabled()) {
            emit(Log.DEBUG, "D", PrivateLog.caller(), false);
        }
    }

    public static void w(String message) {
        if (enabled()) {
            emit(Log.WARN, "W", PrivateLog.caller(), false);
        }
    }

    /** Only share diagnostics created by this formatter. Old logs, heap snapshots,
     * network traces and databases can contain account credentials. */
    public static File[] getExportableLogs(File dir) {
        if (enabled() && dir != null) {
            File[] files = dir.listFiles(file -> file.isFile() && file.getName().startsWith(LOG_PREFIX)
                    && file.getName().endsWith(".txt"));
            if (files != null) {
                return files;
            }
        }
        return new File[0];
    }

    public static String getLogDirSize() {
        File sdCard = ApplicationLoader.applicationContext.getExternalFilesDir(null);
        if (sdCard == null) {
            return "N/A";
        }
        File dir = new File(sdCard, "logs");
        return AndroidUtilities.formatFileSize(Utilities.getDirSize(dir.getAbsolutePath(), 5, false), true, true);
    }

    public static void cleanupLogs() {
        boolean close = !enabled();
        INSTANCE.queue().postRunnable(() -> {
            if (close && INSTANCE.streamWriter != null) {
                try {
                    INSTANCE.streamWriter.close();
                } catch (IOException ignored) {
                }
                INSTANCE.streamWriter = null;
                INSTANCE.currentFile = null;
            }
            File dir = AndroidUtilities.getLogsDir();
            File[] files = dir != null ? dir.listFiles() : null;
            if (files != null) {
                for (File file : files) {
                    if (!file.equals(INSTANCE.currentFile)) {
                        file.delete();
                    }
                }
            }
        });
    }

    public static class IgnoreSentException extends Exception {
        public IgnoreSentException(String e) {
            super(e);
        }
    }
}
