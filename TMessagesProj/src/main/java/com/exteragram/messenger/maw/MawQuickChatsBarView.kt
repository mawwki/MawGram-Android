package com.exteragram.messenger.maw

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.ContactsController
import org.telegram.messenger.DialogObject
import org.telegram.messenger.ImageLocation
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.AvatarDrawable
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.LayoutHelper

/**
 * Floating frosted Liquid Glass Quick Chats capsule bar (1:1 feature parity with Desktop MawGram).
 * - Strictly clipped to the 24dp rounded pill outline so chat chips NEVER overflow past the pill edges
 * - Dedicated non-overlapping right-hand slot for the "+" button + horizontal fading edge on scrollView
 * - Shape-matched mini avatars (28dp) + crisp high-contrast unread badges + chat names
 * - Notifies DialogsActivity when visibility changes so the compose FAB lifts cleanly above it!
 */
class MawQuickChatsBarView @JvmOverloads constructor(
    context: Context,
    private val onOpenPeer: (Long) -> Unit,
    private val onAddClicked: (() -> Unit)? = null,
    private val onVisibilityChangedCb: ((Boolean) -> Unit)? = null
) : FrameLayout(context) {

    constructor(
        context: Context,
        onOpenPeer: org.telegram.messenger.Utilities.Callback<Long>,
        onVisChanged: org.telegram.messenger.Utilities.Callback<Boolean>?
    ) : this(
        context,
        { id -> onOpenPeer.run(id) },
        null,
        if (onVisChanged != null) { v -> onVisChanged.run(v) } else null
    )

    private val scrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        clipToPadding = true
        clipChildren = true
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(14f))
    }
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4f), dp(4f), dp(6f), dp(4f))
    }
    private val addBtn = TextView(context).apply {
        text = "+"
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
        typeface = Typeface.DEFAULT_BOLD
        setOnClickListener {
            MawBassSounds.play(MawBassSounds.Sound.CLICK)
            if (onAddClicked != null) {
                onAddClicked.invoke()
            } else {
                showPickChatDialog()
            }
        }
    }

    private val panelRect = RectF()

    private val listener = MawConfig.ChangeListener { key ->
        if (key.startsWith("maw_quick_bar_") || key.startsWith("maw_glass") || key == "maw_accent_color" || key == "maw_avatar_shape" || key.startsWith("maw_video_bg_")) {
            post { rebuild() }
        }
    }

    init {
        setWillNotDraw(false)
        clipToPadding = true
        clipChildren = true
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width > 0 && view.height > 0) {
                    val r = minOf(view.height * 0.5f, dpf2(24f))
                    outline.setRoundRect(0, 0, view.width, view.height, r)
                }
            }
        }
        scrollView.addView(row, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.MATCH_PARENT.toFloat()))
        // Keep scrollView strictly inside [6dp .. width - 48dp] so chips NEVER touch or bleed under "+"
        addView(scrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat(), Gravity.LEFT or Gravity.CENTER_VERTICAL, 6f, 0f, 48f, 0f))
        addView(addBtn, LayoutHelper.createFrame(34, 34f, Gravity.RIGHT or Gravity.CENTER_VERTICAL, 0f, 0f, 8f, 0f))
        rebuild()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        MawConfig.addListener(listener)
        rebuild()
    }

    override fun onDetachedFromWindow() {
        MawConfig.removeListener(listener)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (visibility != VISIBLE || width <= 0 || height <= 0) return
        panelRect.set(0f, 0f, width.toFloat(), height.toFloat())
        val r = minOf(height * 0.5f, dpf2(24f))
        MawGlass.paintGlassPanel(canvas, this, panelRect, r, tintOpacity = 0.54f, tintOverride = 0, withBorder = true)
        super.onDraw(canvas)
    }

    fun rebuild() {
        val enabled = isEnabledConfig()
        val wasVisible = visibility == VISIBLE
        visibility = if (enabled) VISIBLE else GONE
        if (wasVisible != enabled) {
            onVisibilityChangedCb?.invoke(enabled)
        }
        if (!enabled) return

        val dark = MawGlass.isDarkTheme()
        val fg = if (dark) Color.rgb(242, 240, 248) else Color.rgb(26, 24, 34)
        val accent = MawGlass.accentColor()
        addBtn.setTextColor(Color.WHITE)
        addBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(MawGlass.withAlpha(accent, if (dark) 195 else 215))
        }

        row.removeAllViews()
        val peers = peerIds()
        val showNames = showNamesConfig()
        val account = UserConfig.selectedAccount
        val mc = MessagesController.getInstance(account)

        if (peers.isEmpty()) {
            val hint = TextView(context).apply {
                text = "Нажмите + чтобы закрепить чаты"
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                setTextColor(MawGlass.withAlpha(fg, 185))
                setPadding(dp(8f), 0, dp(8f), 0)
                setOnClickListener {
                    MawBassSounds.play(MawBassSounds.Sound.CLICK)
                    showPickChatDialog()
                }
            }
            row.addView(hint, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
            invalidate()
            return
        }

        for (peerId in peers) {
            val chip = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6f), dp(3f), if (showNames) dp(10f) else dp(6f), dp(3f))
                background = GradientDrawable().apply {
                    cornerRadius = dpf2(16f)
                    setColor(if (dark) Color.argb(40, 255, 255, 255) else Color.argb(110, 255, 255, 255))
                }
                setOnClickListener {
                    MawBassSounds.play(MawBassSounds.Sound.CLICK)
                    onOpenPeer(peerId)
                }
                setOnLongClickListener {
                    showChipOptionsDialog(peerId)
                    true
                }
            }

            val avWrap = FrameLayout(context)
            val avatarView = BackupImageView(context).apply {
                setRoundRadius(dp(14f))
            }
            val avatarDrawable = AvatarDrawable()
            var label = "Chat"
            if (peerId > 0L) {
                val user = mc.getUser(peerId)
                if (user != null) {
                    avatarDrawable.setInfo(account, user)
                    avatarView.setForUserOrChat(user, avatarDrawable)
                    label = ContactsController.formatName(user.first_name, user.last_name).trim().ifEmpty { user.username ?: "User" }
                } else {
                    avatarDrawable.setInfo(peerId, "U", null)
                    avatarView.setImage(null as ImageLocation?, null, avatarDrawable, null)
                }
            } else {
                val chat = mc.getChat(-peerId)
                if (chat != null) {
                    avatarDrawable.setInfo(account, chat)
                    avatarView.setForUserOrChat(chat, avatarDrawable)
                    label = chat.title ?: "Chat"
                } else {
                    avatarDrawable.setInfo(-peerId, "C", null)
                    avatarView.setImage(null as ImageLocation?, null, avatarDrawable, null)
                }
            }
            avWrap.addView(avatarView, LayoutHelper.createFrame(28, 28, Gravity.CENTER))

            val dialog = mc.dialogs_dict.get(peerId)
            val unread = dialog?.unread_count ?: 0
            if (unread > 0) {
                val badge = TextView(context).apply {
                    text = if (unread > 99) "99+" else unread.toString()
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.5f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setPadding(dp(4f), 0, dp(4f), 0)
                    background = GradientDrawable().apply {
                        cornerRadius = dpf2(7f)
                        setColor(MawGlass.blendColors(accent, Color.rgb(34, 28, 44), 0.18))
                    }
                }
                avWrap.addView(badge, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 14, Gravity.LEFT or Gravity.TOP))
            }

            chip.addView(avWrap, LayoutHelper.createLinear(30, 30))

            if (showNames) {
                val nameTv = TextView(context).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                    setTextColor(fg)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    maxWidth = dp(92f)
                    setPadding(dp(6f), 0, 0, 0)
                }
                chip.addView(nameTv)
            }
            row.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 6f, 0f))
        }
        invalidate()
    }

    private fun showChipOptionsDialog(peerId: Long) {
        AlertDialog.Builder(context)
            .setTitle("Быстрый чат")
            .setItems(arrayOf("Сдвинуть влево", "Сдвинуть вправо", "Удалить с панели")) { _, which ->
                when (which) {
                    0 -> movePeer(peerId, -1)
                    1 -> movePeer(peerId, 1)
                    2 -> removePeer(peerId)
                }
                rebuild()
            }
            .show()
    }

    fun showPickChatDialog() {
        val account = UserConfig.selectedAccount
        val mc = MessagesController.getInstance(account)
        val dialogs = mc.getAllDialogs() ?: return
        val existing = peerIds().toHashSet()
        val ids = ArrayList<Long>()
        val titles = ArrayList<String>()

        for (i in 0 until minOf(dialogs.size, 40)) {
            val d = dialogs[i] ?: continue
            val id = d.id
            if (id == 0L || DialogObject.isEncryptedDialog(id)) continue
            val name = if (id > 0L) {
                val u = mc.getUser(id)
                if (u != null) ContactsController.formatName(u.first_name, u.last_name).trim().ifEmpty { u.username ?: "User $id" }
                else "User $id"
            } else {
                mc.getChat(-id)?.title ?: "Chat ${-id}"
            }
            val mark = if (existing.contains(id)) "✓ " else "   "
            ids.add(id)
            titles.add("$mark$name")
        }

        if (ids.isEmpty()) return
        AlertDialog.Builder(context)
            .setTitle("Закрепить в быстрых чатах")
            .setItems(titles.toTypedArray()) { _, which ->
                togglePeer(ids[which])
                rebuild()
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    companion object {
        @JvmStatic fun isEnabledConfig(): Boolean = MawConfig.boolValue("maw_quick_bar_enabled")
        @JvmStatic fun showNamesConfig(): Boolean = MawConfig.boolValue("maw_quick_bar_show_names")

        @JvmStatic
        fun peerIds(): MutableList<Long> {
            val raw = MawConfig.stringValue("maw_quick_bar_peers").trim()
            if (raw.isEmpty()) return mutableListOf()
            return raw.split(',')
                .mapNotNull { it.trim().toLongOrNull() }
                .filter { it != 0L }
                .distinct()
                .toMutableList()
        }

        @JvmStatic fun contains(peerId: Long): Boolean = peerIds().contains(peerId)

        @JvmStatic
        fun addPeer(peerId: Long) {
            if (peerId == 0L) return
            val cur = peerIds()
            if (!cur.contains(peerId)) {
                cur.add(peerId)
                MawConfig.setString("maw_quick_bar_peers", cur.joinToString(","))
            }
        }

        @JvmStatic
        fun removePeer(peerId: Long) {
            val cur = peerIds()
            if (cur.remove(peerId)) {
                MawConfig.setString("maw_quick_bar_peers", cur.joinToString(","))
            }
        }

        @JvmStatic
        fun togglePeer(peerId: Long) {
            if (contains(peerId)) removePeer(peerId) else addPeer(peerId)
        }

        @JvmStatic
        fun movePeer(peerId: Long, delta: Int) {
            val cur = peerIds()
            val idx = cur.indexOf(peerId)
            val target = (idx + delta).coerceIn(0, cur.lastIndex)
            if (idx >= 0 && target != idx) {
                cur.removeAt(idx)
                cur.add(target, peerId)
                MawConfig.setString("maw_quick_bar_peers", cur.joinToString(","))
            }
        }
    }
}
