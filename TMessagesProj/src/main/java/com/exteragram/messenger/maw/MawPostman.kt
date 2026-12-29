package com.exteragram.messenger.maw

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.SystemClock
import androidx.core.app.NotificationManagerCompat
import com.exteragram.messenger.notifications.AccountNotifications
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.Bulletin
import org.telegram.ui.LaunchActivity

/** A single foreground hint per batch. No message or peer data crosses the UI queue. */
object MawPostman {
    private var nextAllowed = 0L

    @JvmStatic
    fun enabled() = MawConfig.boolValue("cat_notify") || MawConfig.boolValue("maw_md3_popup")

    @JvmStatic
    fun show(account: Int) {
        if (!enabled() || ApplicationLoader.mainInterfacePaused || !ApplicationLoader.isScreenOn ||
            account != UserConfig.selectedAccount || !AccountNotifications.shouldShow(account) ||
            !UserConfig.getInstance(account).isClientActivated || AndroidUtilities.needShowPasscode() ||
            SharedConfig.isWaitingForPasscodeEnter || MawStreamer.active() ||
            !MessagesController.getNotificationsSettings(account).getBoolean("EnableInAppPopup", true)
        ) return
        val now = SystemClock.elapsedRealtime()
        if (now < nextAllowed || Bulletin.getVisibleBulletin() != null) return
        val fragment = LaunchActivity.getSafeLastFragment() ?: return
        if (fragment.currentAccount != account || fragment.isPaused) return
        val context = fragment.parentActivity ?: return
        if (!context.hasWindowFocus() || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return

        val palette = MawPalette.current(Theme.isCurrentThemeDark())
        val layout = Bulletin.SimpleLayout(context, fragment.resourceProvider)
        layout.setBackground(palette.primaryContainer, 24)
        layout.textView.setTextColor(palette.onPrimaryContainer)
        layout.textView.text = LocaleController.getString(R.string.MawNewMail)
        val cat = MawConfig.boolValue("cat_notify")
        layout.imageView.apply {
            clearColorFilter()
            setImageDrawable(Envelope(cat, palette.onPrimaryContainer))
            if (cat && MawMotion.enabled() && !MawMotion.systemReducedMotion()) {
                rotation = -18f
                animate().rotation(0f).setDuration(420).setInterpolator(android.view.animation.OvershootInterpolator()).start()
            }
        }
        nextAllowed = now + 5000L
        Bulletin.make(fragment, layout, Bulletin.DURATION_SHORT).show()
    }

    private class Envelope(private val cat: Boolean, color: Int) : Drawable() {
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 1.7f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val outline = Path().apply {
            if (cat) {
                moveTo(4f, 11f)
                lineTo(4f, 2f)
                lineTo(9f, 5f)
                quadTo(12f, 4f, 15f, 5f)
                lineTo(20f, 2f)
                lineTo(20f, 11f)
                moveTo(9f, 8f)
                lineTo(9f, 8.5f)
                moveTo(15f, 8f)
                lineTo(15f, 8.5f)
            }
            val y = if (cat) 11f else 5f
            addRoundRect(2f, y, 22f, if (cat) 22f else 19f, 2f, 2f, Path.Direction.CW)
            moveTo(3f, y + 1f)
            lineTo(12f, y + 7f)
            lineTo(21f, y + 1f)
        }

        override fun draw(canvas: Canvas) {
            canvas.save()
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
            canvas.drawPath(outline, pen)
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) { pen.alpha = alpha }
        override fun setColorFilter(filter: ColorFilter?) { pen.colorFilter = filter }
        @Deprecated("Deprecated in Android")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
