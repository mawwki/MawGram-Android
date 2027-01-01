package com.exteragram.messenger.maw;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.Shader;
import android.net.Uri;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;
import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.ImageLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;

import static org.telegram.messenger.LocaleController.getString;

/** Profile actions and drawing. The shared store handles both profile and list images. */
public final class MawProfileBanner implements MawBannerStore.Target {
    public static final int PICK = 0x4d42;
    public static final int PICK_PUBLIC = 0x4d43;
    private static final String BOT = "margy_robot";
    static final String API = "https://margy.narez.xyz/api/gram/";
    private static final String OTHER = "https://othergram-backend.othergram.workers.dev/v1/profiles?ids=";
    private final WeakReference<View> target;
    private final int account;
    private final long owner, peer;
    private final Rect from = new Rect(), to = new Rect();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private Bitmap image;
    private final AsyncRenderEngine.Frames<Bitmap> softFrames = new AsyncRenderEngine.Frames<>();
    private final Paint featherPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint softPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix imageMatrix = new Matrix(), featherMatrix = new Matrix(), softMatrix = new Matrix();
    private final Shader feather = new LinearGradient(0, 0, 0, 1,
            new int[]{0xff000000, 0xf0000000, 0x80000000, 0}, new float[]{0, .3f, .7f, 1}, Shader.TileMode.CLAMP);
    private final Shader softMask = new LinearGradient(0, 0, 0, 1,
            new int[]{0, 0x60000000, 0x60000000, 0}, new float[]{0, .4f, .7f, 1}, Shader.TileMode.CLAMP);
    private BitmapShader imageShader, softShader;
    private Bitmap softImage;
    private final MawBannerStore.Key key;
    private boolean resumed;
    private final Runnable refreshVisible = this::reloadVisible;

    private void reloadVisible() {
        if (visible()) MawBannerStore.bind(this, key);
    }

    @Override public void recheck(long delay) {
        AndroidUtilities.cancelRunOnUIThread(refreshVisible);
        if (resumed && delay > 0) AndroidUtilities.runOnUIThread(refreshVisible, delay);
    }
    private volatile int badgeRequest;
    private int publishRequest;
    private int pendingPicker;
    private Runnable cancelResolve;

    public MawProfileBanner(View header, int account, long peer) {
        target = new WeakReference<>(header);
        this.account = account;
        this.peer = peer;
        owner = UserConfig.getInstance(account).getClientUserId();
        key = new MawBannerStore.Key(account, owner, peer);
    }

    public static boolean enabled() {
        return !BuildVars.IS_LITE_VERSION;
    }

    static File directory(int account, long owner) {
        return new File(ApplicationLoader.applicationContext.getNoBackupFilesDir(), "maw_banners_" + account + "_" + owner);
    }

    public static void clearAccount(int account, long owner) {
        if (BuildVars.IS_LITE_VERSION || owner <= 0) return;
        AndroidUtilities.runOnUIThread(() -> MawBannerStore.clearAccount(account, owner));
    }

    private boolean current() {
        return enabled() && key.active() && target.get() != null && !MawStreamer.active();
    }

    public void resume() {
        resumed = true;
        if (current()) MawBannerStore.bind(this, key);
        View view = target.get();
        if (view != null) view.invalidate();
    }

    public void pause() {
        resumed = false;
        AndroidUtilities.cancelRunOnUIThread(refreshVisible);
        MawBannerStore.detach(this);
    }

    @Override public boolean header() { return true; }
    @Override public boolean visible() { return resumed && current(); }

    @Override public void showBanner(Bitmap next) {
        if (image == next) return;
        softFrames.clear();
        softImage = null;
        softShader = null;
        image = next;
        imageShader = next == null ? null : new BitmapShader(next, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        featherPaint.setShader(imageShader == null ? null : new ComposeShader(imageShader, feather, PorterDuff.Mode.DST_IN));
        if (next != null) {
            // Store bitmaps are immutable, borrowed read-only. All scaling and blur
            // run once per image on the existing worker, never in the draw path.
            softFrames.submitJava(() -> {
                Bitmap source = OffscreenBlurWorker.softwareInput(next);
                if (source == null) return null;
                float scale = Math.min(1f, 256f / Math.max(source.getWidth(), source.getHeight()));
                Bitmap small = Bitmap.createScaledBitmap(source, Math.max(1, Math.round(source.getWidth() * scale)),
                        Math.max(1, Math.round(source.getHeight() * scale)), true);
                return OffscreenBlurWorker.blurBackdrop(small, 2);
            }, blurred -> {
                softImage = blurred;
                if (blurred != null) {
                    softShader = new BitmapShader(blurred, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    softPaint.setShader(new ComposeShader(softShader, softMask, PorterDuff.Mode.DST_IN));
                }
                View ownerView = target.get();
                if (ownerView != null) ownerView.invalidate();
            });
        }
        View view = target.get();
        if (view != null) view.invalidate();
    }

    @Override public void refreshResult(boolean success, boolean empty) {
        if (!visible()) return;
        if (!success) error();
        else if (empty) Toast.makeText(ApplicationLoader.applicationContext,
                getString(R.string.MawMargyEmpty), Toast.LENGTH_SHORT).show();
    }

    public void dispose() {
        pause();
        badgeRequest++;
        publishRequest++;
        if (cancelResolve != null) cancelResolve.run();
        cancelResolve = null;
        target.clear();
        image = null;
        softFrames.clear();
        imageShader = softShader = null;
        softImage = null;
        featherPaint.setShader(null);
        softPaint.setShader(null);
    }

    public void choose(BaseFragment fragment) {
        if (!current() || fragment.getContext() == null || peer <= 0) return;
        CharSequence[] options = {
                owner == peer ? getString(R.string.MawMargyPublish) : null,
                owner == peer ? getString(R.string.MawMargyUnpublish) : null,
                getString(R.string.MawMargyBannerFetch), getString(R.string.MawMargyBannerPick),
                getString(R.string.MawMargyLocalRemove), getString(R.string.MawBadgeTitle)};
        fragment.showDialog(new AlertDialog.Builder(fragment.getContext())
                .setTitle(getString(R.string.MawMargyBanner))
                .setMessage(getString(R.string.MawMargyBannerHelp))
                .setItems(options, (dialog, item) -> {
                    if (!current()) return;
                    if (item == 0 || item == 3) {
                        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*")
                                .addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        try {
                            pendingPicker = item == 0 ? PICK_PUBLIC : PICK;
                            fragment.startActivityForResult(pick, pendingPicker);
                        } catch (RuntimeException e) {
                            pendingPicker = 0;
                            error();
                        }
                    } else if (item == 1) {
                        confirmPublic(fragment, null, null);
                    } else if (item == 2) {
                        MawBannerStore.refresh(key);
                    } else if (item == 4) {
                        MawBannerStore.editLocal(key, null);
                    } else if (item == 5) {
                        confirmBadges(fragment);
                    }
                }).setNegativeButton(getString(R.string.Cancel), null).create());
    }

    private boolean canPublish(BaseFragment fragment) {
        return current() && owner == peer && UserConfig.selectedAccount == account
                && fragment.getCurrentAccount() == account && fragment.getContext() != null;
    }

    private void confirmPublic(BaseFragment fragment, Uri photo, Bitmap preview) {
        if (!canPublish(fragment)) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(fragment.getContext())
                .setTitle(getString(photo == null ? R.string.MawMargyUnpublish : R.string.MawMargyPublish))
                .setMessage(getString(photo == null ? R.string.MawMargyRemoveConfirm : R.string.MawMargySendConfirm))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Send), (d, which) -> publish(fragment, photo));
        if (photo != null) {
            ImageView view = new ImageView(fragment.getContext());
            view.setImageBitmap(preview);
            view.setScaleType(ImageView.ScaleType.FIT_CENTER);
            // AlertDialog passes this height to LayoutHelper in dp.
            builder.setView(view, 164);
        }
        fragment.showDialog(builder.create());
    }

    private void publish(BaseFragment fragment, Uri photo) {
        if (!canPublish(fragment)) return;
        int ticket = ++publishRequest;
        AccountInstance a = AccountInstance.getInstance(account);
        cancelResolve = a.getMessagesController().getUserNameResolver().resolve(BOT, null, true, id -> {
            if (ticket != publishRequest || !canPublish(fragment) || fragment.isPaused()) return;
            TLRPC.User bot = id == null || id <= 0 ? null : a.getMessagesController().getUser(id);
            if (bot == null || !bot.bot || bot.deleted || !UserObject.hasPublicUsername(bot, BOT)) {
                error();
                return;
            }
            try {
                if (photo != null) {
                    SendMessagesHelper.prepareSendingPhoto(a, null, photo, id, null, null, null,
                            "/gram_banner", null, null, null, 0, null, false, 0, 0, null);
                } else {
                    SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of("/gram_banner_off", id);
                    params.notify = false;
                    a.getSendMessagesHelper().sendMessage(params);
                }
                // The bot updates the profile asynchronously. Keep the prior banner until
                // the server has reported a new revision, including a confirmed removal.
                AndroidUtilities.runOnUIThread(() -> {
                    if (ticket == publishRequest && visible()) MawBannerStore.refresh(key);
                }, 5000);
                Toast.makeText(fragment.getContext(), getString(R.string.MawMargyQueued), Toast.LENGTH_LONG).show();
            } catch (RuntimeException e) {
                error();
            }
        });
    }

    private void confirmBadges(BaseFragment fragment) {
        if (fragment.getContext() == null || MawStreamer.active() || !enabled()) return;
        fragment.showDialog(new AlertDialog.Builder(fragment.getContext())
                .setTitle(getString(R.string.MawBadgeTitle))
                .setMessage(LocaleController.formatString(R.string.MawBadgeConsent, Long.toString(peer)))
                .setItems(new CharSequence[]{"MargyGram", "MargyGram + OtherGram"},
                        (dialog, item) -> requestBadges(fragment, item == 1))
                .setNegativeButton(getString(R.string.Cancel), null).create());
    }

    private boolean badgeActive(int ticket) {
        return ticket == badgeRequest && owner == UserConfig.getInstance(account).getClientUserId()
                && enabled() && !MawStreamer.active() && target.get() != null;
    }

    private void requestBadges(BaseFragment fragment, boolean includeOther) {
        int ticket = ++badgeRequest;
        if (!badgeActive(ticket) || fragment.isPaused() || fragment.getContext() == null) return;
        AlertDialog progress = new AlertDialog(fragment.getContext(), AlertDialog.ALERT_TYPE_SPINNER);
        if (fragment.showDialog(progress, d -> {
            if (ticket == badgeRequest) badgeRequest++;
        }) == null) return;
        WeakReference<BaseFragment> host = new WeakReference<>(fragment);
        WeakReference<AlertDialog> pending = new WeakReference<>(progress);
        boolean ru = "ru".equals(LocaleController.getInstance().getCurrentLocale().getLanguage());
        Utilities.externalNetworkQueue.postRunnable(() -> {
            ArrayList<MawBadges.Badge> response = null;
            try {
                if (badgeActive(ticket)) {
                    byte[] catalog = fetch(API + "badges", MawBadges.MAX_BYTES);
                    byte[] other = includeOther && badgeActive(ticket) ? fetch(OTHER + peer, MawBadges.MAX_BYTES) : null;
                    response = MawBadges.parse(peer, ru, catalog, other);
                }
            } catch (Exception ignored) {
                // No remote metadata in logs. A failed request differs from a profile without badges.
            }
            ArrayList<MawBadges.Badge> result = response;
            AndroidUtilities.runOnUIThread(() -> {
                BaseFragment screen = host.get();
                AlertDialog spinner = pending.get();
                if (screen == null || spinner == null || !spinner.isShowing()) return;
                boolean show = badgeActive(ticket) && !screen.isPaused() && screen.getContext() != null;
                spinner.dismiss();
                if (!show) return;
                SpannableStringBuilder message = new SpannableStringBuilder();
                if (result == null) message.append(getString(R.string.MawBadgeError));
                else if (result.isEmpty()) message.append(getString(R.string.MawBadgeEmpty));
                else for (MawBadges.Badge badge : result) {
                    if (message.length() > 0) message.append("\n\n");
                    int start = message.length();
                    message.append("● ").append(badge.source).append(" · ").append(badge.title);
                    message.setSpan(new ForegroundColorSpan(badge.color), start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    if (!badge.about.isEmpty()) message.append('\n').append(badge.about);
                }
                screen.showDialog(new AlertDialog.Builder(screen.getContext())
                        .setTitle(getString(R.string.MawBadgeTitle)).setMessage(message)
                        .setPositiveButton(getString(R.string.OK), null).create());
            });
        });
    }

    public void picked(BaseFragment fragment, int requestCode, int resultCode, Intent data) {
        if (pendingPicker != requestCode) return;
        pendingPicker = 0;
        if (!current() || resultCode != Activity.RESULT_OK) return;
        Uri uri = data == null ? null : data.getData();
        if (uri == null || !"content".equals(uri.getScheme()) || AndroidUtilities.isInternalUri(uri)) {
            error();
            return;
        }
        if (requestCode == PICK_PUBLIC) {
            if (!canPublish(fragment)) return;
            int ticket = ++publishRequest;
            Utilities.themeQueue.postRunnable(() -> {
                Bitmap preview = ImageLoader.loadBitmap(null, uri, 1024, 720, true);
                AndroidUtilities.runOnUIThread(() -> {
                    if (ticket != publishRequest || !canPublish(fragment)) return;
                    if (preview == null) error();
                    else confirmPublic(fragment, uri, preview);
                });
            });
        } else {
            MawBannerStore.editLocal(key, uri);
        }
    }

    private void error() {
        Toast.makeText(ApplicationLoader.applicationContext, getString(R.string.MawMargyBannerError), Toast.LENGTH_SHORT).show();
    }

    static Bitmap decodePublic(byte[] bytes) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0 ||
                options.outWidth > 32768 || options.outHeight > 32768) throw new IOException();
        options.inSampleSize = 1;
        while (options.outWidth / options.inSampleSize > 1600 || options.outHeight / options.inSampleSize > 1200) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (bitmap == null) throw new IOException();
        return bitmap;
    }

    static byte[] fetch(String endpoint, int limit) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(8000);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", "MawGram/MargyCompat");
            if (connection.getResponseCode() != 200 || connection.getContentLengthLong() > limit) throw new IOException();
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[16384];
                int n;
                while ((n = input.read(buffer)) != -1) {
                    if (output.size() + n > limit) throw new IOException();
                    output.write(buffer, 0, n);
                }
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    public void draw(Canvas canvas, int width, int height, float progress) {
        if (image == null || !current() || progress <= 0 || width <= 0 || height <= 0) return;
        int w = image.getWidth(), h = image.getHeight();
        float scale = Math.max((float) width / w, (float) height / h);
        int dx = (int) ((w - width / scale) * 0.5f);
        int dy = (int) ((h - height / scale) * 0.5f);
        from.set(dx, dy, w - dx, h - dy);
        to.set(0, 0, width, height);
        paint.setAlpha((int) (120 * Math.min(progress, 1f)));
        if (MawGlass.enabled() && imageShader != null) {
            float band = Math.min(height / 3f, AndroidUtilities.dp(64));
            featherMatrix.setScale(1, band);
            featherMatrix.postTranslate(0, height - band);
            feather.setLocalMatrix(featherMatrix);
            softMask.setLocalMatrix(featherMatrix);
            imageMatrix.setScale(scale, scale);
            imageMatrix.postTranslate((width - w * scale) * .5f, (height - h * scale) * .5f);
            imageShader.setLocalMatrix(imageMatrix);
            featherPaint.setAlpha(paint.getAlpha());
            canvas.drawRect(0, 0, width, height, featherPaint);
            if (softShader != null && softImage != null) {
                softMatrix.setScale(scale * w / softImage.getWidth(), scale * h / softImage.getHeight());
                softMatrix.postTranslate((width - w * scale) * .5f, (height - h * scale) * .5f);
                softShader.setLocalMatrix(softMatrix);
                softPaint.setAlpha(paint.getAlpha());
                canvas.drawRect(0, height - band, width, height, softPaint);
            }
        } else {
            canvas.drawBitmap(image, from, to, paint);
        }
    }
}
