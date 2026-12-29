package com.exteragram.messenger.maw;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;

import java.text.BreakIterator;
import java.util.Locale;

/** Selects a UTF-16 prefix for Telegram's native ReplyQuote. Zero means a normal reply. */
public final class MawAutoQuote {
    private static final int DESKTOP_LIMIT = 1024;

    private MawAutoQuote() {}

    public static int end(MessageObject object, int account, long dialogId, MessagesController controller) {
        return MawConfig.boolValue("quote_reply") && eligible(object, account, dialogId, controller)
                ? prefixEnd(object.messageOwner, controller.quoteLengthMax) : 0;
    }

    public static String shareText(MessageObject object, int account, long dialogId, MessagesController controller) {
        if (!MawConfig.boolValue("maw_share_other_account") || UserObject.isService(dialogId) ||
                dialogId == UserObject.VERIFY || !eligible(object, account, dialogId, controller) ||
                object.type != MessageObject.TYPE_TEXT || UserObject.isService(object.getSenderId()) ||
                object.isForwarded() || object.isEditing()) {
            return null;
        }
        return plainText(object.messageOwner);
    }

    static String plainText(TLRPC.Message message) {
        if (message.fwd_from != null || message.reply_markup != null || message.grouped_id != 0 ||
                message.message == null || message.message.length() > 4096 ||
                (message.media != null && !(message.media instanceof TLRPC.TL_messageMediaEmpty)) ||
                prefixEnd(message, DESKTOP_LIMIT) == 0) {
            return null;
        }
        for (TLRPC.MessageEntity entity : message.entities) {
            // An invisible link destination or referenced user would be lost in plain text.
            if (entity instanceof TLRPC.TL_messageEntityTextUrl || entity instanceof TLRPC.TL_messageEntityMentionName) {
                return null;
            }
        }
        return message.message;
    }

    private static boolean eligible(MessageObject object, int account, long dialogId, MessagesController controller) {
        if (MawStreamer.active() || object == null ||
                object.currentAccount != account || object.messageOwner == null || object.deleted ||
                object.scheduled || object.eventId != 0 || object.isQuickReply() || object.isEphemeral() ||
                object.isSponsored() || object.isSensitive() || object.isSecretMedia() ||
                object.getDialogId() != dialogId) {
            return false;
        }
        // Read the original peer flags irrespective of changes to the forwarding menu.
        if (DialogObject.isUserDialog(dialogId)) {
            if (dialogId != UserConfig.getInstance(account).getClientUserId()) {
                TLRPC.UserFull user = controller.getUserFull(dialogId);
                if (user == null || user.id != dialogId || user.ttl_period != 0 ||
                        user.noforwards_peer_enabled || user.noforwards_my_enabled) {
                    return false;
                }
            }
        } else if (DialogObject.isChatDialog(dialogId)) {
            TLRPC.Chat chat = controller.getChat(-dialogId);
            if (!(chat instanceof TLRPC.TL_channel || chat instanceof TLRPC.TL_chat) ||
                    chat.id != -dialogId || chat.min || chat.noforwards || chat.left || chat.kicked ||
                    chat.deactivated || chat.restricted || !chat.restriction_reason.isEmpty() || chat.migrated_to != null) {
                return false;
            }
        } else {
            return false;
        }
        return true;
    }

    static int prefixEnd(TLRPC.Message message, int limit) {
        if (limit <= 0 || message.getClass() != TLRPC.TL_message.class || message.id <= 0 ||
                message.send_state != 0 || message.action != null || message.rich_message != null ||
                message.noforwards || message.ttl != 0 || message.ttl_period != 0 || message.expire_date != 0 ||
                message.destroyTime != 0 || message.destroyTimeMillis != 0 || !message.restriction_reason.isEmpty()) {
            return 0;
        }
        TLRPC.MessageMedia media = message.media;
        if (media != null && (media.ttl_seconds != 0 || media.spoiler ||
                !(media instanceof TLRPC.TL_messageMediaEmpty || media instanceof TLRPC.TL_messageMediaWebPage ||
                  media instanceof TLRPC.TL_messageMediaPhoto || media instanceof TLRPC.TL_messageMediaDocument))) {
            return 0;
        }
        String text = message.message;
        if (text == null || text.isEmpty()) {
            return 0;
        }
        for (TLRPC.MessageEntity entity : message.entities) {
            if (entity == null || entity.offset < 0 || entity.length <= 0 ||
                    entity.offset > text.length() - entity.length || entity instanceof TLRPC.TL_messageEntitySpoiler ||
                    Character.isLowSurrogate(text.charAt(entity.offset)) ||
                    Character.isHighSurrogate(text.charAt(entity.offset + entity.length - 1)) ||
                    entity instanceof TLRPC.TL_messageEntityTextUrl link && link.url == null) {
                return 0;
            }
        }
        int end = Math.min(Math.min(limit, DESKTOP_LIMIT), text.length());
        if (end < text.length()) {
            BreakIterator characters = BreakIterator.getCharacterInstance(Locale.ROOT);
            characters.setText(text);
            int previous;
            do {
                previous = end;
                // Older ICU versions may treat the joiner as a boundary in a composite emoji.
                while (end > 0 && (!characters.isBoundary(end) || text.charAt(end) == '\u200D' ||
                        text.charAt(end - 1) == '\u200D' || isEmojiModifier(text.codePointAt(end)))) {
                    end = characters.preceding(end);
                }
                for (TLRPC.MessageEntity entity : message.entities) {
                    if (entity.offset < end && end < entity.offset + entity.length &&
                            !(entity instanceof TLRPC.TL_messageEntityBold || entity instanceof TLRPC.TL_messageEntityItalic ||
                              entity instanceof TLRPC.TL_messageEntityUnderline || entity instanceof TLRPC.TL_messageEntityStrike)) {
                        end = entity.offset;
                    }
                }
            } while (end > 0 && previous != end);
        }
        for (int index = 0; index < end; index++) {
            if (!Character.isWhitespace(text.charAt(index))) {
                return end;
            }
        }
        return 0;
    }

    private static boolean isEmojiModifier(int codePoint) {
        return codePoint >= 0x1F3FB && codePoint <= 0x1F3FF;
    }
}
