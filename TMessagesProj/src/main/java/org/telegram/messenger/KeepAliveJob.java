/*
 * This is the source code of Telegram for Android v. 5.x.x.
 * It is licensed under GNU GPL v. 2 or later.
 * You should have received a copy of the license in this archive (see LICENSE).
 *
 * Copyright Nikolai Kudashov, 2013-2018.
 */

package org.telegram.messenger;

import android.content.Intent;

import org.telegram.messenger.support.JobIntentService;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class KeepAliveJob extends JobIntentService {

    private static final int TIMEOUT_SECONDS = 60;
    private static final Runnable timeout = KeepAliveJob::finishJobInternal;
    // Only globalQueue changes this value. A worker waits on its own snapshot.
    private static volatile CountDownLatch pendingJob;

    public static void startJob() {
        Utilities.globalQueue.postRunnable(() -> {
            if (pendingJob != null) {
                return;
            }
            pendingJob = new CountDownLatch(1);
            try {
                // JobScheduler can reject or defer the work without throwing.
                Utilities.globalQueue.postRunnable(timeout, TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));
                enqueueWork(ApplicationLoader.applicationContext, KeepAliveJob.class, 1000, new Intent());
            } catch (Exception e) {
                finishJobInternal();
                FileLog.e(e);
            }
        });
    }

    private static void finishJobInternal() {
        if (pendingJob != null) {
            Utilities.globalQueue.cancelRunnable(timeout);
            pendingJob.countDown();
            pendingJob = null;
        }
    }

    public static void finishJob() {
        Utilities.globalQueue.postRunnable(KeepAliveJob::finishJobInternal);
    }

    @Override
    protected void onHandleWork(Intent intent) {
        CountDownLatch job = pendingJob;
        if (job == null) {
            return;
        }
        try {
            job.await(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            Utilities.globalQueue.postRunnable(() -> {
                if (pendingJob == job) {
                    finishJobInternal();
                }
            });
        }
    }
}
