package com.exteragram.messenger.maw;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;

/**
 * IDs only. Telegram's updateDeleteMessages shares a single message-ID namespace
 * between private chats and basic groups. Each channel has its own namespace.
 */
public final class MawDeletedMarkers {
    private static final int FORMAT = 0x4D444D02;
    private static final int PRIVATE_LIMIT = 4000;
    private static final int TOTAL_LIMIT = 8000;
    private final LinkedHashSet<Marker> ordinary = new LinkedHashSet<>();
    private final LinkedHashSet<Marker> channels = new LinkedHashSet<>();

    private static final class Marker {
        final long ownerId, channelDialogId;
        final int messageId;

        Marker(long ownerId, long channelDialogId, int messageId) {
            this.ownerId = ownerId;
            this.channelDialogId = channelDialogId;
            this.messageId = messageId;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Marker)) {
                return false;
            }
            Marker mark = (Marker) other;
            return ownerId == mark.ownerId && channelDialogId == mark.channelDialogId && messageId == mark.messageId;
        }

        @Override
        public int hashCode() {
            return (Long.hashCode(ownerId) * 31 + Long.hashCode(channelDialogId)) * 31 + messageId;
        }
    }

    public synchronized boolean contains(long ownerId, long dialogId, long channelId, int messageId) {
        if (ownerId <= 0 || dialogId == 0 || messageId <= 0) {
            return false;
        }
        if (channelId != 0) {
            return channelId > 0 && dialogId == -channelId &&
                    channels.contains(new Marker(ownerId, dialogId, messageId));
        }
        return ordinary.contains(new Marker(ownerId, 0, messageId));
    }

    public synchronized boolean add(long ownerId, long channelDialogId, int messageId) {
        if (ownerId <= 0 || channelDialogId > 0 || messageId <= 0) {
            return false;
        }
        LinkedHashSet<Marker> target = channelDialogId == 0 ? ordinary : channels;
        if (!target.add(new Marker(ownerId, channelDialogId, messageId))) {
            return false;
        }
        if (ordinary.size() > PRIVATE_LIMIT) {
            ordinary.remove(ordinary.iterator().next());
        }
        if (ordinary.size() + channels.size() > TOTAL_LIMIT) {
            channels.remove(channels.iterator().next());
        }
        return true;
    }

    public synchronized boolean removeOwner(long ownerId) {
        boolean removed = ordinary.removeIf(marker -> marker.ownerId == ownerId);
        return channels.removeIf(marker -> marker.ownerId == ownerId) || removed;
    }

    public void writeTo(OutputStream stream) throws IOException {
        ArrayList<Marker> snapshot;
        synchronized (this) {
            snapshot = new ArrayList<>(ordinary.size() + channels.size());
            snapshot.addAll(ordinary);
            snapshot.addAll(channels);
        }
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(stream));
        out.writeInt(FORMAT);
        out.writeInt(snapshot.size());
        for (Marker marker : snapshot) {
            out.writeLong(marker.ownerId);
            out.writeLong(marker.channelDialogId);
            out.writeInt(marker.messageId);
        }
        out.flush();
    }

    public static MawDeletedMarkers readFrom(InputStream stream) throws IOException {
        DataInputStream input = new DataInputStream(new BufferedInputStream(stream));
        int format = input.readInt();
        int count = input.readInt();
        if (format != FORMAT || count < 0 || count > TOTAL_LIMIT) {
            throw new IOException("Invalid marker format");
        }
        MawDeletedMarkers result = new MawDeletedMarkers();
        for (int i = 0; i < count; i++) {
            if (!result.add(input.readLong(), input.readLong(), input.readInt())) {
                throw new IOException("Invalid marker");
            }
        }
        return result;
    }
}
