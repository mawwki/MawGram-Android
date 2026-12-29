package com.exteragram.messenger.maw;

import android.os.Bundle;
import android.util.SparseArray;
import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ArchiveSettingsActivity;
import org.telegram.ui.AudioRecorderSettingsActivity;
import org.telegram.ui.CacheControlActivity;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.DataAutoDownloadActivity;
import org.telegram.ui.DataSettingsActivity;
import org.telegram.ui.FiltersSetupActivity;
import org.telegram.ui.HeaderSettingsActivity;
import org.telegram.ui.LiteModeSettingsActivity;
import org.telegram.ui.NotificationsCustomSettingsActivity;
import org.telegram.ui.NotificationsSettingsActivity;
import org.telegram.ui.PrivacySettingsActivity;
import org.telegram.ui.ProxyListActivity;
import org.telegram.ui.RoundVideoSettingsActivity;
import org.telegram.ui.SaveToGallerySettingsActivity;
import org.telegram.ui.SessionsActivity;
import org.telegram.ui.StickersActivity;
import org.telegram.ui.ThemeActivity;
import org.telegram.ui.UserInfoActivity;

import java.util.ArrayList;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Destinations in Telegram's RecyclerView settings. Each screen supplies the small list of
 * stable keys it owns. Resolve positions against the current adapter at the time of the
 * gesture, since availability and ordering change with device, account and server state.
 * A link may only create a screen and highlight a row. Never simulate a click, open a
 * user-specific record or interpret part of the URL as a class, a field or an action.
 */
public enum MawNativeSettings {
    ACCOUNT("account", UserInfoActivity::new),
    ALERTS("alerts", NotificationsSettingsActivity::new),
    PRIVATE("alerts-private", () -> notifications(NotificationsController.TYPE_PRIVATE)),
    GROUPS("alerts-groups", () -> notifications(NotificationsController.TYPE_GROUP)),
    CHANNELS("alerts-channels", () -> notifications(NotificationsController.TYPE_CHANNEL)),
    STORIES("alerts-stories", () -> notifications(NotificationsController.TYPE_STORIES)),
    REACTIONS("alerts-reactions", () -> notifications(NotificationsController.TYPE_REACTIONS_MESSAGES)),
    PRIVACY("privacy", PrivacySettingsActivity::new),
    DATA("data", DataSettingsActivity::new),
    MOBILE("mobile", () -> new DataAutoDownloadActivity(0)),
    WIFI("wifi", () -> new DataAutoDownloadActivity(1)),
    ROAMING("roaming", () -> new DataAutoDownloadActivity(2)),
    GALLERY_CHATS("gallery-chats", () -> gallery(SharedConfig.SAVE_TO_GALLERY_FLAG_PEER)),
    GALLERY_GROUPS("gallery-groups", () -> gallery(SharedConfig.SAVE_TO_GALLERY_FLAG_GROUP)),
    GALLERY_CHANNELS("gallery-channels", () -> gallery(SharedConfig.SAVE_TO_GALLERY_FLAG_CHANNELS)),
    STORAGE("storage", CacheControlActivity::new),
    PROXY("proxy", ProxyListActivity::new),
    STICKERS("stickers", () -> new StickersActivity(MediaDataController.TYPE_IMAGE, null)),
    EMOJI("emoji", () -> new StickersActivity(MediaDataController.TYPE_EMOJIPACKS, null)),
    MASKS("masks", () -> new StickersActivity(MediaDataController.TYPE_MASK, null)),
    CHATS("chats", () -> new ThemeActivity(ThemeActivity.THEME_TYPE_BASIC)),
    NIGHT("night", () -> new ThemeActivity(ThemeActivity.THEME_TYPE_NIGHT)),
    THEMES("themes", () -> new ThemeActivity(ThemeActivity.THEME_TYPE_THEMES_BROWSER)),
    FOLDERS("folders", FiltersSetupActivity::new),
    DEVICES("devices", () -> new SessionsActivity(0)),
    WEBSITES("websites", () -> new SessionsActivity(1)),
    ARCHIVE("archive", ArchiveSettingsActivity::new),
    POWER("power", LiteModeSettingsActivity::new),
    ROUND_VIDEO("round-video", RoundVideoSettingsActivity::new),
    AUDIO("audio", AudioRecorderSettingsActivity::new),
    HEADER("header", HeaderSettingsActivity::new);

    private final String section;
    private final Supplier<BaseFragment> factory;
    private static final WeakHashMap<BaseFragment, String> pending = new WeakHashMap<>();

    MawNativeSettings(String section, Supplier<BaseFragment> factory) {
        this.section = section;
        this.factory = factory;
    }

    private static NotificationsCustomSettingsActivity notifications(int type) {
        return new NotificationsCustomSettingsActivity(type, new ArrayList<>(), new ArrayList<>(), true);
    }

    private static SaveToGallerySettingsActivity gallery(int type) {
        Bundle args = new Bundle();
        args.putInt("type", type);
        return new SaveToGallerySettingsActivity(args);
    }

    public static MawNativeSettings find(String section) {
        for (MawNativeSettings page : values()) if (page.section.equals(section)) return page;
        return null;
    }

    public BaseFragment open(String key) {
        BaseFragment screen = factory.get();
        if (screen instanceof NotificationsCustomSettingsActivity alerts) {
            alerts.expanded = "light".equals(key) || "vibrate".equals(key) || "popup".equals(key) || "importance".equals(key);
        }
        pending.put(screen, key);
        return screen;
    }

    public static String target(BaseFragment screen) {
        return pending.getOrDefault(screen, "");
    }

    public String url(String key) {
        return "https://t.me/" + MawSetupLinks.CHANNEL_USERNAME + "/setup/telegram/" + section + "/" + key;
    }

    public static final class Rows {
        private final SparseArray<String> keys = new SparseArray<>();
        public void add(int position, String key) {
            if (position >= 0) keys.put(position, key);
        }

        private int indexOf(String key) {
            for (int i = 0; i < keys.size(); i++) {
                if (key.equals(keys.valueAt(i))) return keys.keyAt(i);
            }
            return RecyclerListView.NO_POSITION;
        }
    }

    public void bind(BaseFragment host, RecyclerListView list, Consumer<Rows> entries) {
        list.setOnItemLongClickListener(attach(host, list, entries));
    }

    // Screens with their own long-press actions keep their listener and delegate only static settings.
    public Binding attach(BaseFragment host, RecyclerListView list, Consumer<Rows> entries) {
        Binding binding = new Binding(host, list, entries);
        String key = pending.remove(host);
        if (key != null) list.post(() -> binding.locate(key, 0));
        return binding;
    }

    public final class Binding implements RecyclerListView.OnItemLongClickListener {
        private final BaseFragment host;
        private final RecyclerListView list;
        private final RecyclerListView.Adapter<?> adapter;
        private final Consumer<Rows> entries;

        Binding(BaseFragment host, RecyclerListView list, Consumer<Rows> entries) {
            this.host = host;
            this.list = list;
            this.adapter = list.getAdapter();
            this.entries = entries;
        }

        private Rows rows() {
            Rows rows = new Rows();
            if (adapter != null && adapter == list.getAdapter()) entries.accept(rows);
            return rows;
        }

        @Override
        public boolean onItemClick(View view, int position) {
            if (position < 0 || position != list.getChildAdapterPosition(view)) return false;
            String key = rows().keys.get(position);
            if (key == null) return false;
            addLinkOption(ItemOptions.makeOptions(host, view), key)
                .setScrimViewBackground(list.getClipBackground(view)).show();
            return true;
        }

        public ItemOptions addLinkOption(ItemOptions options, String key) {
            return options.add(R.drawable.msg_link2, LocaleController.getString(R.string.CopyLink), () -> {
                if (AndroidUtilities.addToClipboard(url(key))) {
                    BulletinFactory.of(host).createCopyLinkBulletin().show();
                }
            });
        }

        private void locate(String key, int retry) {
            if (!list.isAttachedToWindow() || adapter == null || adapter != list.getAdapter()
                    || list.getScrollState() != RecyclerListView.SCROLL_STATE_IDLE) return;
            int position = rows().indexOf(key);
            if (position < 0 || position >= adapter.getItemCount()) {
                // Some rows (e.g. devices) arrive after the initial layout.
                if (retry < 4) list.postDelayed(() -> locate(key, retry + 1), 250L << retry);
                else BulletinFactory.of(host).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.NoSuchSetting)).show();
                return;
            }
            if (list.getLayoutManager() instanceof LinearLayoutManager manager) {
                manager.scrollToPositionWithOffset(position, AndroidUtilities.dp(64));
            } else {
                list.scrollToPosition(position);
            }
            list.highlightRow(() -> rows().indexOf(key), 1800);
        }
    }
}
