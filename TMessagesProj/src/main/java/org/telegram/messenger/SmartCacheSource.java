package org.telegram.messenger;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteDatabase;
import org.telegram.SQLite.SQLiteException;

import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Keeps each SQLite operation on the queue that owns its connection. Only the cleaner
 * waits. Short batches give message loading and file transfers a chance to run between
 * reads. Blob decoding and all filesystem work run outside the storage queues.
 */
final class SmartCacheSource {
    private final DispatchQueue2 queue;
    private final Supplier<SQLiteDatabase> connection;
    private final Callable<SQLiteDatabase> openExisting;
    private SQLiteDatabase initial, temporary;
    private int changes, version;

    SmartCacheSource(DispatchQueue2 queue, Supplier<SQLiteDatabase> connection) {
        this(queue, connection, null);
    }

    SmartCacheSource(DispatchQueue2 queue, Supplier<SQLiteDatabase> connection, Callable<SQLiteDatabase> openExisting) {
        this.queue = queue;
        this.connection = connection;
        this.openExisting = openExisting;
    }

    // An active secondary account may not have requested any files in this process yet.
    // A normal FileLoader connection taking over during the scan invalidates its snapshot.
    private SQLiteDatabase current() throws Exception {
        SQLiteDatabase live = connection.get();
        if (live != null) return live;
        if (temporary == null && initial == null && openExisting != null) temporary = openExisting.call();
        return temporary;
    }

    void release() {
        if (openExisting == null) return;
        queue.postRunnable(() -> {
            if (temporary != null) {
                temporary.close();
                temporary = null;
            }
            initial = null;
        });
    }

    static <T> T waitFor(FutureTask<T> task) throws Exception {
        try {
            return task.get(12, TimeUnit.SECONDS);
        } finally {
            task.cancel(false);
        }
    }

    private <T> T onQueue(Callable<T> operation) throws Exception {
        if (Thread.currentThread() == queue) throw new IllegalStateException("Cannot wait on storage queue");
        FutureTask<T> task = new FutureTask<>(operation);
        if (!queue.postRunnable(task)) throw new IllegalStateException("Storage queue closed");
        return waitFor(task);
    }

    void checkpoint() throws Exception {
        onQueue(() -> {
            SQLiteDatabase db = current();
            if (db == null) throw new IllegalStateException("Storage unavailable");
            int count = db.executeInt("SELECT total_changes()");
            int dataVersion = db.executeInt("PRAGMA data_version");
            if (initial != null && (initial != db || count != changes || dataVersion != version)) {
                throw new IllegalStateException("Storage changed during scan");
            }
            initial = db;
            changes = count;
            version = dataVersion;
            return null;
        });
    }

    interface Copy<T> {
        T from(SQLiteCursor cursor) throws SQLiteException;
    }

    interface Visit<T> {
        void visit(T row) throws Exception;
    }

    static final class Blob {
        final long uid;
        final int mid;
        final byte[] data;

        Blob(SQLiteCursor cursor) throws SQLiteException {
            uid = cursor.longValue(0);
            mid = cursor.intValue(1);
            data = cursor.isNull(2) ? null : cursor.byteArrayValue(2);
            if (data == null || data.length < 4) throw new IllegalStateException("Missing Telegram record");
        }
    }

    <T> void read(String sql, Object[] args, Copy<T> copy, Visit<T> visit, Runnable check) throws Exception {
        final SQLiteCursor[] reader = new SQLiteCursor[1];
        try {
            boolean more;
            do {
                check.run();
                ArrayList<T> rows = new ArrayList<>(64);
                more = onQueue(() -> {
                    if (initial == null || initial != current()) throw new IllegalStateException("Connection closed");
                    if (reader[0] == null) reader[0] = initial.queryFinalized(sql, args);
                    int bytes = 0;
                    while (rows.size() < 64 && bytes < 512 * 1024) {
                        if (!reader[0].next()) {
                            reader[0].dispose();
                            reader[0] = null;
                            return false;
                        }
                        T row = copy.from(reader[0]);
                        rows.add(row);
                        if (row instanceof Blob) bytes += ((Blob) row).data.length;
                    }
                    return true;
                });
                for (T row : rows) visit.visit(row);
            } while (more);
        } finally {
            // Also covers timeouts. A pending copy must finish before its cursor is disposed.
            queue.postRunnable(() -> {
                if (reader[0] != null) reader[0].dispose();
            });
        }
    }
}
