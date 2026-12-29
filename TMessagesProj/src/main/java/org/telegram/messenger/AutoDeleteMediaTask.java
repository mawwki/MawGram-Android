package org.telegram.messenger;

import java.io.File;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Shared locks for in-use media. Automatic removal is exclusively handled by SmartCacheCleaner. */
public final class AutoDeleteMediaTask {
    private AutoDeleteMediaTask() {}

    public static final Set<String> usingFilePaths = Collections.newSetFromMap(new ConcurrentHashMap<>());

    public static void lockFile(File file) {
        if (file == null) {
            return;
        }
        lockFile(file.getAbsolutePath());
    }

    public static void unlockFile(File file) {
        if (file == null) {
            return;
        }
        unlockFile(file.getAbsolutePath());
    }

    public static void lockFile(String file) {
        if (file == null) {
            return;
        }
        usingFilePaths.add(file);
    }

    public static void unlockFile(String file) {
        if (file == null) {
            return;
        }
        usingFilePaths.remove(file);
    }

}
