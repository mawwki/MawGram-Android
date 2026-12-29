package com.exteragram.messenger.maw;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.StyleSpan;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.StaticLayoutEx;
import org.telegram.utils.code.highlight.CodeHighlighting;

import java.io.File;

import static org.telegram.messenger.AndroidUtilities.dp;

/** An excerpt lives only as long as the visible document cell that requested it. */
public final class MawDocumentPreview implements MawConfig.ChangeListener {
    private static final String KEY = "maw_document_preview";
    private final Runnable onChanged;
    private MessageObject bound;
    private int width;
    private Request request;
    private StaticLayout layout;
    private Paint background;

    public MawDocumentPreview(Runnable onChanged) {
        this.onChanged = onChanged;
        MawConfig.addListener(this);
    }

    public static boolean supports(TLRPC.Document document) {
        return document instanceof TLRPC.TL_document && document.id != 0 && document.dc_id > 0
                && document.size > 0 && document.size <= MawPreviewText.MAX_BYTES && document.key == null
                && MawPreviewText.extension(FileLoader.getDocumentFileName(document), document.mime_type) != null;
    }

    private static boolean enabled() {
        return MawConfig.boolValue(KEY) && !MawStreamer.active();
    }

    private static CharSequence styledExcerpt(String text, String extension) {
        // Reuse the theme colors only. The full syntax engine keeps a shared cache of source text.
        SpannableString styled = new SpannableString(text);
        MawPreviewStyles.apply(text, extension, (kind, start, end) -> {
            Object span;
            switch (kind) {
                case BOLD: span = new StyleSpan(Typeface.BOLD); break;
                case ITALIC: span = new StyleSpan(Typeface.ITALIC); break;
                case CODE:
                case STRING: span = new CodeHighlighting.ColorSpan(CodeHighlighting.MATCH_STRING); break;
                case KEYWORD: span = new CodeHighlighting.ColorSpan(CodeHighlighting.MATCH_KEYWORD); break;
                case NUMBER: span = new CodeHighlighting.ColorSpan(CodeHighlighting.MATCH_NUMBER); break;
                case COMMENT: span = new CodeHighlighting.ColorSpan(CodeHighlighting.MATCH_COMMENT); break;
                default: return;
            }
            styled.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        });
        return styled;
    }

    private static boolean allowed(MessageObject object) {
        if (object == null || !enabled() || !object.mediaExists || object.deleted || object.preview
                || object.isRepostPreview || object.isRestrictedMessage || object.type != MessageObject.TYPE_FILE) {
            return false;
        }
        TLRPC.Message message = object.messageOwner;
        if (message == null || message.getClass() != TLRPC.TL_message.class || message.id <= 0
                || message.peer_id == null || message.noforwards || message.ttl != 0 || message.ttl_period != 0
                || message.expire_date != 0 || message.destroyTime != 0 || message.destroyTimeMillis != 0
                || message.send_state != 0 || !message.restriction_reason.isEmpty()
                || !(message.media instanceof TLRPC.TL_messageMediaDocument) || message.media.ttl_seconds != 0
                || message.media.spoiler || object.hasMediaSpoilers() || object.isSensitive()
                || object.isSecretMedia() || object.isEphemeral() || object.isSponsored()) {
            return false;
        }
        for (TLRPC.MessageEntity entity : message.entities) {
            if (entity instanceof TLRPC.TL_messageEntitySpoiler) return false;
        }
        long dialog = object.getDialogId();
        long owner = UserConfig.getInstance(object.currentAccount).getClientUserId();
        if (owner <= 0 || DialogObject.isEncryptedDialog(dialog)) return false;
        // Check raw flags even if a forwarding menu preference is active.
        MessagesController controller = MessagesController.getInstance(object.currentAccount);
        if (DialogObject.isUserDialog(dialog)) {
            if (dialog == owner) return true;
            TLRPC.UserFull user = controller.getUserFull(dialog);
            return user != null && user.id == dialog && user.ttl_period == 0
                    && !user.noforwards_peer_enabled && !user.noforwards_my_enabled;
        }
        if (!DialogObject.isChatDialog(dialog)) return false;
        TLRPC.Chat chat = controller.getChat(-dialog);
        TLRPC.ChatFull full = controller.getChatFull(-dialog);
        return (chat instanceof TLRPC.TL_channel || chat instanceof TLRPC.TL_chat) && chat.id == -dialog
                && !chat.min && !chat.noforwards && !chat.left && !chat.kicked && !chat.deactivated
                && !chat.restricted && chat.restriction_reason.isEmpty() && chat.migrated_to == null
                && (full == null || full.ttl_period == 0);
    }

    public void bind(MessageObject message, int availableWidth) {
        bound = message;
        width = availableWidth;
        if (!allowed(message) || width < dp(80) || !supports(message.messageOwner.media.document)) {
            clear();
            return;
        }
        if (request != null && request.matches(message) && request.layoutWidth == width) {
            return;
        }
        clear();
        request = new Request(message);
        // A fling normally detaches the cell before any disk work starts.
        Utilities.globalQueue.postRunnable(request, 120);
    }

    public void dispose() {
        MawConfig.removeListener(this);
        bound = null;
        clear();
    }

    private void clear() {
        if (request != null) {
            request.cancelled = true;
            Utilities.globalQueue.cancelRunnable(request);
            request = null;
        }
        layout = null;
    }

    @Override
    public void onConfigChanged(String key) {
        if (KEY.equals(key) || "streamer_mode".equals(key)) {
            AndroidUtilities.runOnUIThread(() -> {
                if (bound != null) {
                    bind(bound, width);
                    onChanged.run();
                }
            });
        }
    }

    private final class Request implements Runnable {
        final MessageObject object;
        final TLRPC.Document document;
        final int account, id, dc, layoutWidth;
        final long owner, dialog, documentId, size;
        final String cacheName, extension;
        volatile boolean cancelled;

        Request(MessageObject object) {
            this.object = object;
            account = object.currentAccount;
            owner = UserConfig.getInstance(account).getClientUserId();
            dialog = object.getDialogId();
            id = object.getId();
            document = object.messageOwner.media.document;
            dc = document.dc_id;
            documentId = document.id;
            size = document.size;
            cacheName = FileLoader.getAttachFileName(document);
            extension = MawPreviewText.extension(FileLoader.getDocumentFileName(document), document.mime_type);
            layoutWidth = width;
        }

        boolean matches(MessageObject message) {
            return object == message && account == object.currentAccount && id == object.getId()
                    && owner == UserConfig.getInstance(account).getClientUserId() && dialog == object.getDialogId()
                    && object.messageOwner.media.document == document && dc == document.dc_id
                    && documentId == document.id && size == document.size;
        }

        @Override
        public void run() {
            if (cancelled || !enabled()) return;
            String text = readCache();
            if (cancelled || text == null) return;
            CharSequence excerpt = styledExcerpt(text, extension);
            if (cancelled) return;
            AndroidUtilities.runOnUIThread(() -> {
                if (request != this || !allowed(bound) || !matches(bound)) return;
                TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                paint.setTypeface(Typeface.MONOSPACE);
                paint.setTextSize(dp(13));
                int inner = layoutWidth - dp(16);
                layout = StaticLayoutEx.createStaticLayout2(excerpt, paint, inner, Layout.Alignment.ALIGN_NORMAL,
                        1f, dp(1), false, TextUtils.TruncateAt.END, inner, MawPreviewText.MAX_LINES);
                if (layout != null) {
                    background = new Paint(Paint.ANTI_ALIAS_FLAG);
                    onChanged.run();
                }
            });
        }

        private String readCache() {
            // Named downloads use FilePathDatabase. Other documents use dc_id + document_id.
            // Never open user-provided attachPath, localPath, URIs or arbitrary indexed paths.
            String indexed = FileLoader.getInstance(account).getFileDatabase()
                    .getPath(documentId, dc, FileLoader.MEDIA_DIR_DOCUMENT, true);
            if (cancelled || !enabled()) return null;
            if (indexed != null) {
                File file = new File(indexed);
                File parent = file.getParentFile();
                if (parent == null || !parent.equals(FileLoader.checkDirectory(FileLoader.MEDIA_DIR_FILES))
                        && !parent.equals(FileLoader.checkDirectory(FileLoader.MEDIA_DIR_DOCUMENT))
                        && !parent.equals(FileLoader.checkDirectory(FileLoader.MEDIA_DIR_CACHE))) return null;
                return MawPreviewText.read(parent, file, size, extension);
            }
            File dir = FileLoader.checkDirectory(FileLoader.MEDIA_DIR_DOCUMENT);
            String text = dir == null ? null : MawPreviewText.read(dir, new File(dir, cacheName), size, extension);
            if (text != null || cancelled) return text;
            dir = FileLoader.checkDirectory(FileLoader.MEDIA_DIR_CACHE);
            return dir == null ? null : MawPreviewText.read(dir, new File(dir, cacheName), size, extension);
        }
    }

    public int height() {
        return layout == null ? 0 : layout.getHeight() + dp(24);
    }

    public void draw(Canvas canvas, MessageObject message, float x, float y, int color) {
        if (layout == null || !allowed(message) || !request.matches(message)) return;
        layout.getPaint().setColor(color);
        background.setColor((color & 0x00ffffff) | 0x14000000);
        float bottom = y + layout.getHeight() + dp(12);
        canvas.drawRoundRect(x, y, x + width, bottom, dp(7), dp(7), background);
        canvas.save();
        canvas.clipRect(x, y, x + width, bottom);
        canvas.translate(x + dp(8), y + dp(6));
        layout.draw(canvas);
        canvas.restore();
    }
}
