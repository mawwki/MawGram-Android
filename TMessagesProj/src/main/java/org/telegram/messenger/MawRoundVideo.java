package org.telegram.messenger;

import android.graphics.Bitmap;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;

/** A gallery video explicitly selected for conversion into a video message. */
public final class MawRoundVideo extends VideoEditedInfo {
    public static final long MAX_BYTES = 256L << 20;
    public static final int MAX_SECONDS = 60;
    private static final int SIDE = 400;
    private static final int THUMB_SIDE = 320;
    private final long sourceSize;
    private final long sourceModified;

    private MawRoundVideo(long size, long modified) {
        sourceSize = size;
        sourceModified = modified;
    }

    public static boolean isLocalMp4(String path) {
        return path != null && path.startsWith("/") && path.toLowerCase(Locale.ROOT).endsWith(".mp4");
    }

    public boolean isUnchanged() {
        File file = new File(originalPath);
        return file.length() == sourceSize && file.lastModified() == sourceModified;
    }

    static MawRoundVideo settings(int account, String path, int width, int height, int rotation, long durationUs, long size, long modified) {
        int shortSide = Math.min(width, height);
        int longSide = Math.max(width, height);
        if (!isLocalMp4(path) || size <= 0 || size > MAX_BYTES || durationUs < 1_000_000L || durationUs > MAX_SECONDS * 1_000_000L
                || shortSide < 128 || longSide > 4096 || (long) width * height > 4096L * 2160 || longSide > 4 * shortSide
                || rotation < 0 || rotation >= 360 || rotation % 90 != 0) {
            return null;
        }
        MawRoundVideo info = new MawRoundVideo(size, modified);
        info.account = account;
        info.originalPath = path;
        info.roundVideo = true;
        info.originalDuration = durationUs;
        info.startTime = -1;
        info.endTime = durationUs;
        info.estimatedDuration = (durationUs + 999) / 1000;
        info.bitrate = 1536 * 1024;
        info.framerate = 30;
        info.estimatedSize = info.estimatedDuration * (info.bitrate + 128000L) / 8000;
        info.originalWidth = width;
        info.originalHeight = height;
        info.rotationValue = rotation;

        // MediaController rotates the scaled frame before the renderer applies cropState.
        // Keep a crop even on square inputs to always encode a fresh file in the cache.
        info.resultWidth = Math.round(SIDE * 0.5f * width / shortSide) * 2;
        info.resultHeight = Math.round(SIDE * 0.5f * height / shortSide) * 2;
        boolean swap = rotation == 90 || rotation == 270;
        info.cropState = new MediaController.CropState();
        info.cropState.cropPw = (float) SIDE / (swap ? info.resultHeight : info.resultWidth);
        info.cropState.cropPh = (float) SIDE / (swap ? info.resultWidth : info.resultHeight);
        info.cropState.transformWidth = info.cropState.transformHeight = SIDE;
        return info;
    }

    /** Read only a local file descriptor, on a worker queue. Never start conversion or an upload here. */
    public static MawRoundVideo inspect(int account, String path) {
        if (!isLocalMp4(path)) {
            return null;
        }
        File file = new File(path);
        long size = file.length(), modified = file.lastModified();
        if (size <= 0 || size > MAX_BYTES || !file.isFile() || !file.canRead() || AndroidUtilities.isInternalUri(Uri.fromFile(file))) {
            return null;
        }
        try (FileInputStream stream = new FileInputStream(file)) {
            MediaExtractor extractor = new MediaExtractor();
            MediaFormat video = null;
            try {
                extractor.setDataSource(stream.getFD());
                for (int i = 0; i < extractor.getTrackCount(); i++) {
                    MediaFormat format = extractor.getTrackFormat(i);
                    if (format.containsKey(MediaFormat.KEY_DURATION) && format.getLong(MediaFormat.KEY_DURATION) > MAX_SECONDS * 1_000_000L) {
                        return null;
                    }
                    String mime = format.getString(MediaFormat.KEY_MIME);
                    if (mime != null && mime.startsWith("video/")) {
                        if (video != null || !("video/avc".equals(mime) || "video/hevc".equals(mime))) {
                            return null;
                        }
                        video = format;
                    }
                }
            } finally {
                extractor.release();
            }
            if (video == null || !video.containsKey(MediaFormat.KEY_DURATION)) {
                return null;
            }
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(stream.getFD());
                String rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
                String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (duration == null || Long.parseLong(duration) > MAX_SECONDS * 1000L) {
                    return null;
                }
                MawRoundVideo info = settings(account, path, video.getInteger(MediaFormat.KEY_WIDTH), video.getInteger(MediaFormat.KEY_HEIGHT),
                        rotation == null ? 0 : Integer.parseInt(rotation), video.getLong(MediaFormat.KEY_DURATION), size, modified);
                if (info == null) {
                    return null;
                }
                Bitmap frame = Build.VERSION.SDK_INT >= 27
                        ? retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, THUMB_SIDE * 4, THUMB_SIDE * 4)
                        : retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (frame == null) {
                    return null;
                }
                info.thumb = ThumbnailUtils.extractThumbnail(frame, THUMB_SIDE, THUMB_SIDE, ThumbnailUtils.OPTIONS_RECYCLE_INPUT);
                return info.thumb != null && info.isUnchanged() ? info : null;
            } finally {
                retriever.release();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
