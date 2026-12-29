package com.exteragram.messenger.maw;

import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

/** Never fold an unread message, mention, pinned post, album, reply or service row. */
public final class MawFloodRows extends MawFlood<MessageObject> {
    private final long dialogId;

    public MawFloodRows(long dialogId) {
        this.dialogId = dialogId;
    }

    @Override protected int id(MessageObject item) { return item.getId(); }
    @Override protected int date(MessageObject item) { return item.messageOwner.date; }
    @Override protected long sender(MessageObject item) { return item.getFromChatId(); }

    @Override protected boolean eligible(MessageObject item) {
        if (item == null || item.contentType != 0 || item.isDateObject || item.scheduled) return false;
        TLRPC.Message msg = item.messageOwner;
        if (!(msg instanceof TLRPC.TL_message) || msg.id <= 0 || msg.date <= 0 || msg.action != null ||
                msg.fwd_from != null || msg.reply_to != null || msg.reply_markup != null || msg.pinned ||
                msg.mentioned || msg.grouped_id != 0 || msg.rich_message != null || msg.guestchat_via_from != null ||
                msg.media_unread || msg.unread || !item.isSent() || item.isSponsored() || item.isEphemeral() ||
                item.getDialogId() != dialogId || item.getFromChatId() <= 0) return false;
        if (item.type == MessageObject.TYPE_STICKER || item.type == MessageObject.TYPE_ANIMATED_STICKER ||
                item.type == MessageObject.TYPE_GIF || item.type == MessageObject.TYPE_ROUND_VIDEO || item.isDice()) {
            return msg.message == null || msg.message.isEmpty();
        }
        return (item.type == MessageObject.TYPE_TEXT || item.type == MessageObject.TYPE_EMOJIS) &&
                item.isMediaEmpty(false) && shortText(msg.message);
    }
}
