package local.mawgram.glass;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Spanned;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Exercises the real pane-recreation pause, composer and local draft store without logging in. */
public final class ChatReparentChecks {
    private static final long SELF = 8015999501L, PEER = 8015999502L;
    private ChatReparentChecks() {}

    public static void run(Instrumentation test, Activity activity, FrameLayout unused) throws Exception {
        Context context = test.getTargetContext();
        check(Settings.Global.getInt(context.getContentResolver(), "airplane_mode_on", 0) == 1,
                "draft fixture must run offline");
        Throwable[] failure = {null};
        test.runOnMainSync(() -> {
            try { runOnMain(context, activity); }
            catch (Throwable error) { failure[0] = error; }
        });
        if (failure[0] instanceof Exception) throw (Exception) failure[0];
        if (failure[0] instanceof Error) throw (Error) failure[0];
        if (failure[0] != null) throw new Exception(failure[0]);
    }

    private static void runOnMain(Context context, Activity activity) throws Exception {
        ClassLoader loader = context.getClassLoader();
        Class<?> uc = loader.loadClass("org.telegram.messenger.UserConfig");
        int slot = uc.getField("selectedAccount").getInt(null);
        Object account = uc.getMethod("getInstance", int.class).invoke(null, slot);
        check(get(account, "currentUser") == null && ((Long) get(account, "clientUserId")) == 0L,
                "refusing to use an authenticated account");
        Class<?> mawConfig = loader.loadClass("com.exteragram.messenger.maw.MawConfig");
        boolean markup = (boolean) mawConfig.getMethod("boolValue", String.class)
                .invoke(null, "margy_markup");
        Class<?> mediaClass = loader.loadClass("org.telegram.messenger.MediaDataController");
        Object media = mediaClass.getMethod("getInstance", int.class).invoke(null, slot);
        Method getDraft = mediaClass.getMethod("getDraft", long.class, long.class);
        // An interrupted instrumentation process can leave this fixture's old draft on disk.
        // Never overwrite a pre-existing entry or delete it when cleaning up this run.
        long thread = 79123L;
        while (getDraft.invoke(media, PEER, thread) != null) thread++;
        Class<?> draftClass = loader.loadClass("org.telegram.tgnet.TLRPC$DraftMessage");
        Class<?> messageClass = loader.loadClass("org.telegram.tgnet.TLRPC$Message");
        Method storeDraft = mediaClass.getMethod("saveDraft", long.class, long.class,
                draftClass, messageClass, boolean.class);
        Object composer = null;
        try {
            Object owner = loader.loadClass("org.telegram.tgnet.TLRPC$TL_user")
                    .getConstructor().newInstance();
            set(owner, "id", SELF);
            set(owner, "first_name", "Offline draft fixture");
            set(account, "currentUser", owner);
            set(account, "clientUserId", SELF);
            mawConfig.getMethod("setBool", String.class, boolean.class)
                    .invoke(null, "margy_markup", true);

            Class<?> chatClass = loader.loadClass("org.telegram.ui.ChatActivity");
            Object chat = chatClass.getConstructor(Bundle.class).newInstance(new Bundle());
            set(chat, "dialog_id", PEER);
            // A nonforum thread avoids the network-save branch in MediaDataController.
            // The fixture never invokes onFragmentCreate or loads any Telegram messages.
            set(chat, "threadMessageId", thread);
            check((Integer) get(chat, "chatMode") == 0, "fixture does not use ordinary draft path");
            check(get(chat, "chatAttachAlert") == null, "attachment alert unexpectedly exists");

            Class<?> sizeClass = loader.loadClass("org.telegram.ui.Components.SizeNotifierFrameLayout");
            Object parent = sizeClass.getConstructor(Context.class).newInstance(activity);
            Class<?> composerClass = loader.loadClass("org.telegram.ui.Components.ChatActivityEnterView");
            composer = composerClass.getConstructor(Activity.class, sizeClass, chatClass, boolean.class)
                    .newInstance(activity, parent, null, false);
            set(chat, "chatActivityEnterView", composer);

            Class<?> provider = loader.loadClass("org.telegram.ui.ActionBar.Theme$ResourcesProvider");
            Class<?> color = loader.loadClass("org.telegram.ui.Components.blur3.drawable.color.BlurredBackgroundColorProvider");
            Class<?> factory = loader.loadClass("org.telegram.ui.Components.blur3.BlurredBackgroundDrawableViewFactory");
            Class<?> buttonsClass = loader.loadClass("org.telegram.ui.Components.chat.layouts.ChatActivityChannelButtonsLayout");
            View buttons = (View) buttonsClass.getConstructor(Context.class, provider, color, factory)
                    .newInstance(activity, null, null, null);
            buttons.setVisibility(View.GONE);
            set(chat, "bottomChannelButtonsLayout", buttons);

            EditText editor = (EditText) composerClass.getMethod("getEditField").invoke(composer);
            check(editor != null, "real composer has no editor");
            editor.setText("[size=157%][rainbow]Draft after pane move[/rainbow][/size]");
            check("Draft after pane move".contentEquals(editor.getText()), "composer did not parse markup");

            // First prove this actual composer and synthetic thread can save a formatted draft.
            chatClass.getMethod("saveDraft").invoke(chat);
            Object before = getDraft.invoke(media, PEER, thread);
            verifyFormatted(loader, before, "ordinary save");
            String wire = (String) get(before, "message");

            Method ignore = chatClass.getDeclaredMethod("setIgnoreAttachOnPause", boolean.class);
            ignore.setAccessible(true);
            ignore.invoke(chat, true);
            chatClass.getMethod("onPause").invoke(chat);

            Object after = getDraft.invoke(media, PEER, thread);
            boolean retained = after != null && wire.equals(get(after, "message"));
            boolean leaked = (Boolean) get(chat, "ignoreAttachOnPause");
            check(retained && !leaked,
                    "pane pause with no attachment alert: draftRetained=" + retained
                            + ", ignoreAttachOnPauseLeaked=" + leaked);
            verifyFormatted(loader, after, "pane pause");
        } finally {
            try {
                try {
                    if (composer != null) composer.getClass().getMethod("onDestroy").invoke(composer);
                } finally {
                    Object empty = loader.loadClass("org.telegram.tgnet.TLRPC$TL_draftMessageEmpty")
                            .getConstructor().newInstance();
                    storeDraft.invoke(media, PEER, thread, empty, null, false);
                    check(getDraft.invoke(media, PEER, thread) == null, "draft cleanup failed");
                }
            } finally {
                set(account, "currentUser", null);
                set(account, "clientUserId", 0L);
                mawConfig.getMethod("setBool", String.class, boolean.class)
                        .invoke(null, "margy_markup", markup);
            }
        }
    }

    private static void verifyFormatted(ClassLoader loader, Object draft, String stage) throws Exception {
        check(draft != null, stage + ": draft missing");
        String wire = (String) get(draft, "message");
        Class<?> margy = loader.loadClass("com.exteragram.messenger.maw.MawMargy");
        CharSequence restored = (CharSequence) margy.getMethod("restore", CharSequence.class)
                .invoke(null, wire);
        check("Draft after pane move".contentEquals(restored), stage + ": draft text changed");
        check((Boolean) margy.getMethod("animated", CharSequence.class).invoke(null, restored),
                stage + ": rainbow lost");
        check((Integer) margy.getMethod("percentage", Spanned.class, int.class, int.class)
                        .invoke(null, restored, 0, restored.length()) == 157,
                stage + ": text size lost");
    }

    private static Object get(Object object, String name) throws Exception {
        return field(object.getClass(), name).get(object);
    }
    private static void set(Object object, String name, Object value) throws Exception {
        field(object.getClass(), name).set(object, value);
    }
    private static Field field(Class<?> type, String name) throws Exception {
        for (Class<?> cls = type; cls != null; cls = cls.getSuperclass()) {
            try { Field field = cls.getDeclaredField(name); field.setAccessible(true); return field; }
            catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
