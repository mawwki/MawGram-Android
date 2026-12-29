package com.exteragram.messenger.maw;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;

import androidx.annotation.MainThread;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;

/** A single, on-demand local sound, shared by the name badge and the release notes. */
public final class MawDogSound {
    private static MediaPlayer player;
    private static boolean ready;

    private MawDogSound() {}

    @MainThread
    public static void play() {
        Context context = ApplicationLoader.applicationContext;
        if (context == null || ApplicationLoader.mainInterfacePaused) return;
        try {
            if (player != null) {
                // Coalesce taps during asynchronous preparation. Later taps restart the same stream.
                if (ready) {
                    player.seekTo(0);
                    player.start();
                }
                return;
            }
            MediaPlayer next = new MediaPlayer();
            player = next;
            next.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            next.setOnPreparedListener(prepared -> {
                if (player != prepared) return;
                if (ApplicationLoader.mainInterfacePaused) {
                    release();
                    return;
                }
                try {
                    ready = true;
                    prepared.start();
                } catch (RuntimeException e) {
                    release();
                    FileLog.e(e);
                }
            });
            next.setOnCompletionListener(finished -> {
                if (finished == player) release();
            });
            next.setOnErrorListener((failed, what, extra) -> {
                if (failed == player) release();
                return true;
            });
            try (AssetFileDescriptor fd = context.getResources().openRawResourceFd(R.raw.maw_dog_tap)) {
                if (fd == null) {
                    release();
                    return;
                }
                next.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
            }
            next.prepareAsync();
        } catch (Exception e) {
            release();
            FileLog.e(e);
        }
    }

    @MainThread
    public static void release() {
        MediaPlayer current = player;
        player = null;
        ready = false;
        if (current != null) current.release();
    }
}
