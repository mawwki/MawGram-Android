package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;

import com.exteragram.messenger.maw.MawConfig;

import org.telegram.messenger.SmartCacheFiles.Entry;
import org.telegram.messenger.SmartCacheIndex.Account;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicLong;

/** Serial, local-only cleaner. UI lifecycle callbacks never traverse a directory or wait on SQLite. */
public final class SmartCacheCleaner {
    private static final long BACKGROUND_DELAY_MS = 12_000;
    private static final long INTERVAL_MS = 6L * 60 * 60 * 1000;
    private static final AtomicLong generation = new AtomicLong();
    private static final AtomicLong visibility = new AtomicLong();
    private static volatile boolean background;
    private static final Runnable automatic = () -> run(null);

    private static final class Worker {
        static final DispatchQueue2 queue = new DispatchQueue2("MawSmartCache", true, Process.THREAD_PRIORITY_BACKGROUND);
    }

    private SmartCacheCleaner() {}

    public interface Callback {
        void onComplete(long bytes, boolean complete);
    }

    public static void onBackground() {
        background = true;
        visibility.incrementAndGet();
        if (!MawConfig.smartCacheEnabled()) return;
        Worker.queue.cancelRunnable(automatic);
        Worker.queue.postRunnable(automatic, BACKGROUND_DELAY_MS);
    }

    public static void onForeground() {
        boolean pending = background;
        background = false;
        visibility.incrementAndGet();
        if (pending) Worker.queue.cancelRunnable(automatic);
    }

    public static void onSettingsChanged() {
        invalidateScan();
        if (background) {
            Worker.queue.cancelRunnable(automatic);
            if (MawConfig.smartCacheEnabled()) Worker.queue.postRunnable(automatic, BACKGROUND_DELAY_MS);
        }
    }

    // Also called by storage writers, account changes and playlist edits. Never wait on a writer.
    static void invalidateScan() {
        generation.incrementAndGet();
    }

    public static void cleanNow(Callback callback) {
        if (callback == null) throw new IllegalArgumentException("A manual cleanup requires a result callback");
        Worker.queue.postRunnable(() -> run(callback));
    }

    private static long[] identities() {
        long[] ids = new long[UserConfig.MAX_ACCOUNT_COUNT];
        for (int i = 0; i < ids.length; i++) {
            UserConfig config = UserConfig.getInstance(i);
            if (!config.isConfigLoaded()) throw new CancellationException();
            ids[i] = config.getClientUserId();
            if (config.isClientActivated() != (ids[i] > 0)) throw new CancellationException();
        }
        return ids;
    }

    private static List<Account> stores(long[] ids) {
        List<Account> result = new ArrayList<>();
        SharedPreferences settings = SharedConfig.getPreferences();
        int[] retention = new int[3];
        for (int i = 0; i < retention.length; i++) {
            // Respect explicit Telegram choices without replacing MawGram defaults with implicit ones.
            retention[i] = settings.getInt("keep_media_type_" + i, -1);
        }
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] == 0) continue;
            FilePathDatabase paths = FileLoader.getInstance(i).getFileDatabase();
            MessagesStorage storage = MessagesStorage.getInstance(i);
            result.add(new Account(ids[i],
                    paths.cleanupSource(),
                    new SmartCacheSource(storage.getStorageQueue(), storage::getDatabase),
                    new CacheByChatsController(i).getKeepMediaExceptionsByDialogs(), retention));
        }
        return result;
    }

    private static SmartCacheMedia playlist(long[] ids, Runnable check) throws Exception {
        FutureTask<SmartCacheMedia.Playback> task = new FutureTask<>(() -> {
            SmartCacheMedia.Playback protectedMedia = new SmartCacheMedia.Playback();
            for (int i = 0; i < ids.length; i++) {
                if (ids[i] != 0) MessagesController.getInstance(i).collectSmartCacheMusic(protectedMedia);
            }
            MediaController.collectSmartCachePlaylist(protectedMedia);
            return protectedMedia;
        });
        AndroidUtilities.runOnUIThread(task);
        return SmartCacheSource.waitFor(task).resolve(check);
    }

    private static boolean due() {
        SharedPreferences prefs = ApplicationLoader.applicationContext.getSharedPreferences("maw_cache_schedule", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long last = prefs.getLong("last_attempt_ms", 0);
        if (last > 0 && now >= last && now - last < INTERVAL_MS) return false;
        // Persist the attempt, even if the app returns to the foreground halfway through.
        return prefs.edit().putLong("last_attempt_ms", now).commit();
    }

    private static void run(Callback callback) {
        boolean auto = callback == null;
        long visibleAtStart = visibility.get();
        long token = generation.get();
        final long[] freed = {0};
        boolean completed = false;
        List<Account> accounts = null;
        try {
            if (auto && (!background || !MawConfig.smartCacheEnabled() || !due())) return;
            long[] ids = identities();
            accounts = stores(ids);
            if (accounts.isEmpty()) return;
            Runnable check = () -> {
                if (token != generation.get() || auto && (!background || visibleAtStart != visibility.get())) {
                    throw new CancellationException();
                }
            };
            int days = MawConfig.smartCacheDays();
            long limit = MawConfig.smartCacheLimitMb() * 1024L * 1024L;
            List<File> roots = SmartCacheFiles.roots();
            if (roots.isEmpty()) return;
            List<Entry> entries = SmartCacheFiles.scan(roots, check);
            check.run();
            if (!entries.isEmpty()) {
                SmartCacheIndex index = new SmartCacheIndex(accounts, playlist(ids, check), check);
                index.verify(entries);
                int[] batch = {0};
                SmartCachePolicy.clean(entries, System.currentTimeMillis() / 1000L, days, limit, item -> {
                    Entry entry = (Entry) item;
                    check.run();
                    if (batch[0]++ % 32 == 0) index.checkpoint();
                    if (!Arrays.equals(ids, identities()) || !roots.equals(SmartCacheFiles.roots())) {
                        throw new CancellationException();
                    }
                    for (int i = 0; i < ids.length; i++) {
                        if (ids[i] == 0) continue;
                        FileLoader loader = FileLoader.getInstance(i);
                        if (loader.isCachePathBusy(entry.path, entry.key)
                                || !entry.canonical.equals(entry.path) && loader.isCachePathBusy(entry.canonical, entry.key)) return false;
                    }
                    check.run();
                    if (!entry.removeIfUnchanged()) return false;
                    freed[0] += entry.bytes;
                    return true;
                });
            }
            completed = true;
        } catch (CancellationException changed) {
            // Reassess on a later pass. Never follow through on a stale ownership snapshot.
        } catch (Exception error) {
            // A missing database, corrupt TL row, timeout or permission failure is not proof of ownership.
            if (BuildVars.LOGS_ENABLED) FileLog.d("MawGram cache scan stopped: " + error.getClass().getSimpleName());
        } finally {
            if (accounts != null) for (Account account : accounts) account.paths.release();
            if (!auto) {
                final boolean success = completed;
                AndroidUtilities.runOnUIThread(() -> callback.onComplete(freed[0], success));
            }
        }
    }
}
