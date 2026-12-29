package org.telegram.messenger;

import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Stable Telegram identities shared by originals, thumbnails and incomplete transfers. */
final class SmartCacheMedia {
    final Set<String> keys = new HashSet<>();
    final Set<Long> documents = new HashSet<>();
    final Set<Long> photos = new HashSet<>();
    boolean audio, local;
    private Set<String> candidates;

    // The main thread copies only references. TL traversal, MIME tests and key expansion
    // run on the cleaner queue, including very large music and voice-message playlists.
    static final class Playback {
        final ArrayList<Long> savedIds = new ArrayList<>();
        final ArrayList<TLRPC.Document> saved = new ArrayList<>();
        final ArrayList<MessageObject> playing = new ArrayList<>();

        SmartCacheMedia resolve(Runnable check) {
            SmartCacheMedia media = new SmartCacheMedia();
            media.documents.addAll(savedIds);
            for (TLRPC.Document document : saved) media.document(document);
            for (int i = 0; i < playing.size(); i++) {
                if ((i & 63) == 0) check.run();
                MessageObject item = playing.get(i);
                if (item == null || item.messageOwner == null) continue;
                media.message(item.messageOwner, true);
                media.document(item.getDocumentFast());
            }
            return media;
        }
    }

    // Keep document and photo IDs for cross-account aliases, but do not retain strings
    // for all resolutions of every thumbnail in a large Saved Messages history.
    void restrictKeys(Set<String> candidates) {
        this.candidates = candidates;
        keys.retainAll(candidates);
    }

    private void addKey(String key) {
        if (candidates == null || candidates.contains(key)) keys.add(key);
    }

    static boolean audio(TLRPC.Document document) {
        if (document == null) return false;
        if (document.mime_type != null && document.mime_type.toLowerCase(Locale.ROOT).startsWith("audio/")) return true;
        if (SmartCachePolicy.audioName(document.file_name)) return true;
        for (TLRPC.DocumentAttribute attribute : document.attributes) {
            // All music (voice == false) is protected, including tracks with no extension or MIME.
            // Voice documents are excluded as well, even if a temporary copy is outside Audio.
            if (attribute instanceof TLRPC.TL_documentAttributeAudio ||
                    SmartCachePolicy.audioName(attribute.file_name)) return true;
        }
        return false;
    }

    void path(String path) {
        if (path != null && !path.isEmpty()) addKey(SmartCachePolicy.stem(new File(path).getName()));
    }

    private void location(TLRPC.FileLocation location) {
        if (location != null) addKey(location.volume_id + "_" + location.local_id);
    }

    void photo(TLRPC.Photo photo) {
        if (photo == null) return;
        if (photo.id != 0) {
            photos.add(photo.id);
            addKey(photo.id + "_s");
            addKey(photo.id + "_b");
        }
        for (TLRPC.PhotoSize size : photo.sizes) location(size.location);
        for (TLRPC.VideoSize size : photo.video_sizes) location(size.location);
    }

    void avatar(TLRPC.ChatPhoto avatar) {
        if (avatar == null) return;
        if (avatar.photo_id != 0) {
            photos.add(avatar.photo_id);
            addKey(avatar.photo_id + "_s");
            addKey(avatar.photo_id + "_b");
        }
        location(avatar.photo_small);
        location(avatar.photo_big);
    }

    void document(TLRPC.Document document) {
        if (document == null) return;
        if (document.id != 0) {
            documents.add(document.id);
            addKey(document.dc_id + "_" + document.id);
        }
        if (document.localPath != null && !document.localPath.isEmpty()) {
            // Local paths are an exclusion, never positive evidence for a disposable copy.
            local = true;
            path(document.localPath);
        }
        audio |= audio(document);
        for (TLRPC.PhotoSize size : document.thumbs) location(size.location);
        for (TLRPC.VideoSize size : document.video_thumbs) location(size.location);
    }

    private void media(TLRPC.MessageMedia media, int depth, boolean protect) {
        if (media == null) return;
        if (depth > 12) throw new IllegalStateException("Media nesting");
        audio |= media.voice || media.audio_unused != null;
        if (protect) path(media.attachPath);
        else if (media.attachPath != null && !media.attachPath.isEmpty()) local = true;
        document(media.document);
        for (TLRPC.Document alternate : media.alt_documents) document(alternate);
        photo(media.photo);
        photo(media.video_cover);
        if (media.storyItem != null) media(media.storyItem.media, depth + 1, protect);
        if (media.game != null) {
            document(media.game.document);
            photo(media.game.photo);
        }
        TLRPC.WebPage page = media.webpage;
        if (page != null) {
            document(page.document);
            photo(page.photo);
            if (page.cached_page != null) {
                for (TLRPC.Document doc : page.cached_page.documents) document(doc);
                for (TLRPC.Photo item : page.cached_page.photos) photo(item);
            }
            for (TLRPC.WebPageAttribute attr : page.attributes) {
                if (attr instanceof TLRPC.TL_webPageAttributeStickerSet) {
                    for (TLRPC.Document sticker : ((TLRPC.TL_webPageAttributeStickerSet) attr).stickers) document(sticker);
                } else if (attr instanceof TLRPC.TL_webPageAttributeTheme) {
                    for (TLRPC.Document doc : ((TLRPC.TL_webPageAttributeTheme) attr).documents) document(doc);
                } else if (attr instanceof TLRPC.TL_webPageAttributeStory) {
                    TLRPC.TL_webPageAttributeStory story = (TLRPC.TL_webPageAttributeStory) attr;
                    if (story.storyItem != null) media(story.storyItem.media, depth + 1, protect);
                }
            }
        }
        for (TLRPC.MessageExtendedMedia extended : media.extended_media) {
            if (protect) path(extended.attachPath);
            if (extended instanceof TLRPC.TL_messageExtendedMedia) {
                media(((TLRPC.TL_messageExtendedMedia) extended).media, depth + 1, protect);
            } else if (extended instanceof TLRPC.TL_messageExtendedMediaPreview) {
                TLRPC.PhotoSize thumb = ((TLRPC.TL_messageExtendedMediaPreview) extended).thumb;
                if (thumb != null) location(thumb.location);
            }
        }
        if (media instanceof TLRPC.TL_messageMediaPoll) {
            TLRPC.TL_messageMediaPoll poll = (TLRPC.TL_messageMediaPoll) media;
            media(poll.attached_media, depth + 1, protect);
            if (poll.results != null) media(poll.results.solution_media, depth + 1, protect);
            if (poll.poll != null) {
                for (TLRPC.PollAnswer answer : poll.poll.answers) media(answer.media, depth + 1, protect);
            }
        }
    }

    void message(TLRPC.Message message, boolean protect) {
        if (message == null) throw new IllegalStateException("Missing media reference");
        if (protect) {
            path(message.attachPath);
            if (message.pollMediaAttachPaths != null) {
                for (int i = 0; i < message.pollMediaAttachPaths.size(); i++) path(message.pollMediaAttachPaths.valueAt(i));
            }
        } else if (message.attachPath != null && !message.attachPath.isEmpty()
                || message.pollMediaAttachPaths != null && message.pollMediaAttachPaths.size() > 0) {
            local = true;
        }
        media(message.media, 0, protect);
        if (message.rich_message != null) {
            for (TLRPC.Document doc : message.rich_message.documents) document(doc);
            for (TLRPC.Photo picture : message.rich_message.photos) photo(picture);
        }
        if (message.action != null) {
            photo(message.action.photo);
            if (message.action.wallpaper != null) document(message.action.wallpaper.document);
            if (message.action.newUserPhoto != null) {
                TLRPC.UserProfilePhoto avatar = message.action.newUserPhoto;
                if (avatar.photo_id != 0) photos.add(avatar.photo_id);
                location(avatar.photo_small);
                location(avatar.photo_big);
            }
        }
    }

    boolean containsKey(String key) {
        if (keys.contains(key)) return true;
        // A Telegram document is dc_id + id. Its thumbnails may instead use -id + local_id.
        // Avatar names also occur as photo_id + "s"/"b", with no DC.
        int sep = key.indexOf('_');
        if (sep < 1) return true;
        try {
            long first = Long.parseLong(key.substring(0, sep));
            if (first == Long.MIN_VALUE || photos.contains(Math.abs(first))
                    || first < 0 && documents.contains(-first)) return true;
            String suffix = key.substring(sep + 1);
            if ("s".equals(suffix) || "b".equals(suffix)) return false;
            return documents.contains(Long.parseLong(suffix));
        } catch (NumberFormatException invalidId) {
            return true;
        }
    }

    boolean intersects(SmartCacheMedia other) {
        for (Long document : documents) if (other.documents.contains(document)) return true;
        for (Long photo : photos) if (other.photos.contains(photo)) return true;
        return false;
    }
}
