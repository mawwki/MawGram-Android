package com.exteragram.messenger.maw;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.SystemClock;
import android.util.AtomicFile;
import android.util.LruCache;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.UserConfig;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.WeakHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Profile and list requests share a disk record, a single refresh and independent image sizes. */
final class MawBannerStore {
    private static final long FRESH = 10 * 60_000L, RETRY = 45_000L;
    private static final int MAX_PARALLEL = 3;
    private static final int MB = 1024 * 1024;
    private static final long LOCAL = -2, MISSING = -1;
    private static final ThreadPoolExecutor disk = executor("MawBannerDisk", 1);
    private static final ThreadPoolExecutor network = executor("MawBannerFetch", MAX_PARALLEL);

    private static ThreadPoolExecutor executor(String name, int count) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(count, count, 30L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), r -> new Thread(r, name));
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    interface Target {
        boolean header();
        boolean visible();
        void showBanner(Bitmap bitmap);
        void recheck(long delay);
        default void refreshResult(boolean success, boolean empty) {}
    }

    static final class Key {
        final int account;
        final long owner, peer;
        Key(int account, long owner, long peer) {
            this.account = account;
            this.owner = owner;
            this.peer = peer;
        }
        boolean active() {
            return owner > 0 && peer > 0 && owner == UserConfig.getInstance(account).getClientUserId();
        }
        @Override public int hashCode() {
            return (account * 31 + Long.hashCode(owner)) * 31 + Long.hashCode(peer);
        }
        @Override public boolean equals(Object obj) {
            if (!(obj instanceof Key)) return false;
            Key other = (Key) obj;
            return account == other.account && owner == other.owner && peer == other.peer;
        }
    }

    private static final class Entry {
        final Bitmap image;
        final long due;
        Entry(Bitmap image, long due) {
            this.image = image;
            this.due = due;
        }
    }

    private static LruCache<Key, Entry> cache(int bytes) {
        return new LruCache<Key, Entry>(bytes) {
            @Override protected int sizeOf(Key key, Entry value) {
                return value.image == null ? 4096 : Math.max(4096, value.image.getAllocationByteCount());
            }
        };
    }

    // UI thread only. Views are never captured by the worker queues.
    private static final WeakHashMap<Target, Key> bound = new WeakHashMap<>();
    private static final HashMap<Key, Request> pending = new HashMap<>();
    private static final ArrayDeque<Request> waiting = new ArrayDeque<>();
    private static final LruCache<Key, Entry> thumbs = cache(8 * MB);
    private static final LruCache<Key, Entry> headers = cache(8 * MB);
    private static int running;

    static void bind(Target target, Key key) {
        if (!key.active()) return;
        bound.put(target, key);
        Entry entry = (target.header() ? headers : thumbs).get(key);
        if (entry != null) {
            target.showBanner(entry.image);
            long remaining = entry.due - SystemClock.elapsedRealtime();
            if (remaining > 0) {
                if (entry.due != Long.MAX_VALUE) target.recheck(remaining);
                return;
            }
        } else if (target.header()) {
            Entry preview = thumbs.get(key);
            if (preview != null && preview.image != null) target.showBanner(preview.image);
        }
        Request active = pending.get(key);
        if (active != null) {
            if (target.header()) {
                if (waiting.remove(active)) waiting.addFirst(active);
                if (entry == null) active.restoreHeader();
            }
            return;
        }
        begin(key, false);
    }

    static void detach(Target target) {
        Key key = bound.remove(target);
        if (key == null || bound.containsValue(key)) return;
        Request request = pending.get(key);
        // Let an in-flight fetch populate disk even if the user just scrolled past the row.
        if (request != null && !request.inFlight) cancel(key);
    }

    static void refresh(Key key) {
        if (!key.active()) return;
        cancel(key);
        begin(key, true);
    }

    private static void begin(Key key, boolean force) {
        Request request = new Request(key, force);
        pending.put(key, request);
        disk.execute(request::read);
    }

    private static void cancel(Key key) {
        Request request = pending.remove(key);
        if (request != null) {
            request.cancelled = true;
            waiting.remove(request);
        }
    }

    private static boolean interested(Key key, boolean header) {
        for (Target target : bound.keySet()) {
            if (key.equals(bound.get(target)) && (!header || target.header()) && target.visible()) return true;
        }
        return false;
    }

    private static void dispatch() {
        while (running < MAX_PARALLEL && !waiting.isEmpty()) {
            Request next = waiting.removeFirst();
            if (!next.valid() || !interested(next.key, false)) {
                if (pending.get(next.key) == next) {
                    pending.remove(next.key);
                    if (next.valid()) recheck(next.key, 0);
                }
                continue;
            }
            next.inFlight = true;
            running++;
            network.execute(next::fetch);
        }
    }

    private static void recheck(Key key, long delay) {
        for (Target target : bound.keySet()) {
            if (key.equals(bound.get(target))) target.recheck(delay);
        }
    }

    private static void deliver(Key key, Bitmap full, Bitmap thumbnail, long due) {
        thumbs.put(key, new Entry(thumbnail, due));
        if (interested(key, true)) headers.put(key, new Entry(full, due));
        else headers.remove(key);
        for (Target target : bound.keySet()) {
            if (key.equals(bound.get(target))) target.showBanner(target.header() ? full : thumbnail);
        }
    }

    private static void extend(LruCache<Key, Entry> cache, Key key, long due) {
        Entry entry = cache.get(key);
        if (entry != null) cache.put(key, new Entry(entry.image, due));
    }

    private static final class Request {
        final Key key;
        final boolean force;
        volatile boolean cancelled;
        boolean inFlight;
        long version = MISSING;

        Request(Key key, boolean force) {
            this.key = key;
            this.force = force;
        }

        boolean removedLocal;
        long diskDue;
        // UI thread only. A profile may appear after a row has displayed an expired
        // thumbnail but before the shared HTTP refresh has finished.
        long displayedVersion;
        boolean decodingHeader;

        void restoreHeader() {
            if (displayedVersion <= 0 || decodingHeader) return;
            Entry row = thumbs.get(key);
            if (row == null || row.image == null) return;
            long revision = displayedVersion;
            decodingHeader = true;
            disk.execute(() -> {
                if (!valid()) return;
                AtomicFile file = migrate(key, publicFile(key));
                Bitmap restored = null;
                try (DataInputStream in = new DataInputStream(file.openRead())) {
                    if (in.readLong() == revision) restored = BitmapFactory.decodeStream(in);
                } catch (IOException | RuntimeException ignored) {
                    // Keep the existing thumbnail on a read failure.
                }
                Bitmap full = restored;
                AndroidUtilities.runOnUIThread(() -> {
                    decodingHeader = false;
                    Entry current = thumbs.get(key);
                    // A newer revision, removal or local override wins over this decode.
                    if (full == null || !valid() || current == null || current.image != row.image ||
                            !interested(key, true)) return;
                    headers.put(key, new Entry(full, current.due));
                    for (Target target : bound.keySet()) {
                        if (target.header() && key.equals(bound.get(target))) target.showBanner(full);
                    }
                });
            });
        }

        boolean valid() {
            return !cancelled && key.active();
        }

        void read() {
            if (!valid()) { done(false); return; }
            Bitmap image = null;
            long ttl = 0;
            AtomicFile override = local(key);
            if (exists(override)) try (InputStream in = override.openRead()) {
                image = BitmapFactory.decodeStream(in);
                if (image != null) {
                    version = LOCAL;
                    ttl = Long.MAX_VALUE;
                }
            } catch (IOException | RuntimeException ignored) {
                // A damaged local override must not prevent loading the public version.
            }
            if (image == null) {
                AtomicFile file = migrate(key, publicFile(key));
                if (exists(file)) try (DataInputStream in = new DataInputStream(file.openRead())) {
                    long stored = in.readLong();
                    if (stored > 0) image = BitmapFactory.decodeStream(in);
                    if (stored == 0 || stored > 0 && image != null) {
                        version = stored;
                        long age = System.currentTimeMillis() - file.getBaseFile().lastModified();
                        if (!force && age >= 0 && age < FRESH) ttl = SystemClock.elapsedRealtime() + FRESH - age;
                    }
                } catch (IOException | RuntimeException ignored) {
                    // A partial/corrupt record is never treated as a confirmed empty profile.
                }
            }
            if (!valid()) { done(false); return; }
            long due = diskDue = ttl;
            Bitmap full = image, preview = thumbnail(image);
            AndroidUtilities.runOnUIThread(() -> {
                if (pending.get(key) != this) return;
                if (!valid()) {
                    pending.remove(key);
                    return;
                }
                displayedVersion = version;
                if (version != MISSING || removedLocal) deliver(key, full, preview, due);
                if (due != 0) {
                    finish(true);
                } else {
                    if (interested(key, true)) waiting.addFirst(this);
                    else waiting.addLast(this);
                    dispatch();
                }
            });
        }

        void fetch() {
            try {
                if (!valid() || key.account != UserConfig.selectedAccount || ApplicationLoader.mainInterfaceStopped
                        || !ApplicationLoader.isScreenOn || !ApplicationLoader.isNetworkOnlineFast()) {
                    done(false);
                    return;
                }
                byte[] bytes = MawProfileBanner.fetch(MawProfileBanner.API + key.peer, 65536);
                JSONObject profile = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                if (profile.has("error") || profile.has("ok") && !profile.optBoolean("ok")) throw new IOException();
                long next = Long.parseLong(profile.get("banner").toString());
                if (next < 0 || !valid()) throw new IOException();
                Bitmap image = next == 0 || next == version ? null : MawProfileBanner.decodePublic(
                        MawProfileBanner.fetch(MawProfileBanner.API + "banner/" + key.peer + "?v=" + next, 8 * MB));
                if (!valid()) throw new IOException();
                Bitmap preview = thumbnail(image);
                disk.execute(() -> {
                    if (!valid()) {
                        done(false);
                        return;
                    }
                    boolean changed = version != next;
                    AtomicFile file = publicFile(key);
                    if (changed) {
                        try {
                            save(file, next, image);
                        } catch (IOException | RuntimeException ignored) {
                            // The downloaded image can still be shown if storage is temporarily full.
                        }
                    } else {
                        file.getBaseFile().setLastModified(System.currentTimeMillis());
                    }
                    version = next;
                    AndroidUtilities.runOnUIThread(() -> {
                        if (valid() && changed) deliver(key, image, preview, SystemClock.elapsedRealtime() + FRESH);
                        finish(true);
                    });
                });
            } catch (Exception ignored) {
                done(false);
            }
        }

        void done(boolean success) {
            AndroidUtilities.runOnUIThread(() -> finish(success));
        }

        void finish(boolean success) {
            if (inFlight) running--;
            if (pending.get(key) == this) {
                pending.remove(key);
                if (valid()) {
                    if (inFlight) {
                        long due = SystemClock.elapsedRealtime() + (success ? FRESH : RETRY);
                        extend(thumbs, key, due);
                        extend(headers, key, due);
                        recheck(key, success ? FRESH : RETRY);
                    } else if (diskDue != Long.MAX_VALUE) {
                        recheck(key, success ? Math.max(1, diskDue - SystemClock.elapsedRealtime()) : RETRY);
                    }
                    if (force) {
                        for (Target target : bound.keySet()) {
                            if (key.equals(bound.get(target))) target.refreshResult(success, version == 0);
                        }
                    }
                }
            }
            dispatch();
        }
    }

    static void editLocal(Key key, Uri uri) {
        cancel(key);
        disk.execute(() -> {
            if (!key.active()) return;
            AtomicFile file = local(key);
            try {
                if (uri == null) {
                    file.delete();
                } else {
                    Bitmap bitmap = ImageLoader.loadBitmap(null, uri, 1440, 960, true);
                    if (bitmap == null || !key.active()) throw new IOException();
                    save(file, LOCAL, bitmap);
                }
                AndroidUtilities.runOnUIThread(() -> {
                    if (!key.active()) return;
                    cancel(key);
                    thumbs.remove(key);
                    headers.remove(key);
                    if (bound.containsValue(key)) {
                        Request next = new Request(key, false);
                        next.removedLocal = uri == null;
                        pending.put(key, next);
                        disk.execute(next::read);
                    }
                });
            } catch (IOException | RuntimeException e) {
                AndroidUtilities.runOnUIThread(() -> {
                    for (Target target : bound.keySet()) {
                        if (key.equals(bound.get(target))) target.refreshResult(false, false);
                    }
                });
            }
        });
    }

    static void trimMemory(boolean severe) {
        thumbs.trimToSize(severe ? 0 : 4 * MB);
        headers.trimToSize(severe ? 0 : 2 * MB);
    }

    static void clearAccount(int account, long owner) {
        for (Key key : new ArrayList<>(pending.keySet())) {
            if (key.account == account && key.owner == owner) cancel(key);
        }
        for (Target target : new ArrayList<>(bound.keySet())) {
            Key key = bound.get(target);
            if (key != null && key.account == account && key.owner == owner) {
                bound.remove(target);
                target.showBanner(null);
            }
        }
        for (LruCache<Key, Entry> cache : java.util.Arrays.asList(thumbs, headers)) {
            for (Key key : cache.snapshot().keySet()) {
                if (key.account == account && key.owner == owner) cache.remove(key);
            }
        }
        disk.execute(() -> {
            deleteDirectory(MawProfileBanner.directory(account, owner));
            deleteDirectory(directory(account, owner, false));
            deleteDirectory(directory(account, owner, true));
        });
    }

    private static void deleteDirectory(File dir) {
        File[] files = dir.listFiles();
        if (files != null) for (File file : files) file.delete();
        dir.delete();
    }

    private static AtomicFile local(Key key) {
        return new AtomicFile(new File(MawProfileBanner.directory(key.account, key.owner), key.peer + ".jpg"));
    }

    private static File directory(int account, long owner, boolean legacy) {
        android.content.Context context = ApplicationLoader.applicationContext;
        return new File(legacy ? context.getCacheDir() : context.getNoBackupFilesDir(),
                "maw_public_" + account + "_" + owner);
    }

    private static AtomicFile publicFile(Key key) {
        return new AtomicFile(new File(directory(key.account, key.owner, false), key.peer + ".banner"));
    }

    private static boolean exists(AtomicFile record) {
        File path = record.getBaseFile();
        return path.isFile() || new File(path.getPath() + ".bak").isFile();
    }

    private static AtomicFile migrate(Key key, AtomicFile target) {
        File file = target.getBaseFile();
        if (exists(target)) return target;
        File old = new File(directory(key.account, key.owner, true), file.getName());
        if (!old.isFile()) return target;
        File parent = file.getParentFile();
        if (parent != null && (parent.isDirectory() || parent.mkdirs()) && old.renameTo(file)) return target;
        // Cross-volume migration can fail. Keep the old copy readable until a full atomic copy exists.
        AtomicFile legacy = new AtomicFile(old);
        FileOutputStream out = null;
        try (InputStream input = legacy.openRead()) {
            out = target.startWrite();
            byte[] buffer = new byte[16384];
            for (int n; (n = input.read(buffer)) != -1;) out.write(buffer, 0, n);
            target.finishWrite(out);
            out = null;
            if (file.isFile() && file.length() == old.length()) {
                file.setLastModified(old.lastModified());
                legacy.delete();
                return target;
            }
        } catch (IOException | RuntimeException e) {
            if (out != null) target.failWrite(out);
        }
        return legacy;
    }

    // One atomic record pairs a server revision with the pixels. A zero revision means
    // the owner explicitly removed their banner. Time limits only control revalidation.
    private static void save(AtomicFile file, long version, Bitmap bitmap) throws IOException {
        FileOutputStream out = file.startWrite();
        try {
            if (version >= 0) new DataOutputStream(out).writeLong(version);
            if (bitmap != null && !bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)) throw new IOException();
            file.finishWrite(out);
        } catch (IOException | RuntimeException e) {
            file.failWrite(out);
            throw e;
        }
    }

    private static Bitmap thumbnail(Bitmap image) {
        if (image == null) return null;
        int width = image.getWidth(), height = Math.min(image.getHeight(), Math.max(1, width / 2));
        float scale = Math.min(1f, 768f / width);
        Matrix transform = new Matrix();
        transform.setScale(scale, scale);
        return Bitmap.createBitmap(image, 0, (image.getHeight() - height) / 2, width, height, transform, true);
    }
}
