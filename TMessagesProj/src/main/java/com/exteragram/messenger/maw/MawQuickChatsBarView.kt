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
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.exteragram.messenger.hideArchiveFolder
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BackupImageView
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RecyclerListView

/** Account-bound quick chats. Only visible rows create avatar views, including in the picker. */
class MawQuickChatsBarView @JvmOverloads constructor(
    context: Context,
    private val onOpenPeer: (Long) -> Unit,
    private val onAddClicked: (() -> Unit)? = null,
    private val onVisibilityChangedCb: ((Boolean) -> Unit)? = null,
    private val currentAccount: Int = UserConfig.selectedAccount
) : FrameLayout(context), NotificationCenter.NotificationCenterDelegate {

    constructor(
        context: Context,
        currentAccount: Int,
        onOpenPeer: Utilities.Callback<Long>,
        onVisChanged: Utilities.Callback<Boolean>?
    ) : this(
        context,
        { id -> onOpenPeer.run(id) },
        null,
        if (onVisChanged != null) { v -> onVisChanged.run(v) } else null,
        currentAccount
    )

    private val messages = MessagesController.getInstance(currentAccount)
    private val order = MawQuickChatOrder()
    private val barAdapter = ChatAdapter(picker = false)
    private var pickerAdapter: ChatAdapter? = null
    private var pickerDialog: AlertDialog? = null
    private var observers: NotificationCenter.ObserversGroup? = null
    private var pinned = emptyList<Long>()
    private var pending = false
    private var rebind = false
    private val panelRect = RectF()

    private val row = RecyclerListView(context).apply {
        layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, false)
        adapter = barAdapter
        itemAnimator = null
        setInstantClick(true)
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        setPadding(dp(4f), dp(7f), dp(6f), dp(7f))
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(14f))
        setOnItemClickListener { view, _ ->
            MawBassSounds.play(MawBassSounds.Sound.CLICK)
            onOpenPeer(view.tag as Long)
        }
        setOnItemLongClickListener { view, _ ->
            showChipOptionsDialog(view.tag as Long)
            true
        }
    }

    private val hint = TextView(context).apply {
        text = getString(R.string.MawQuickChatsHint)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        setPadding(dp(8f), 0, dp(8f), 0)
        gravity = Gravity.CENTER_VERTICAL
        setOnClickListener { showPickChatDialog() }
    }

    private val addBtn = TextView(context).apply {
        text = "+"
        contentDescription = getString(R.string.MawQuickChatsChoose)
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
        typeface = Typeface.DEFAULT_BOLD
        setOnClickListener {
            MawBassSounds.play(MawBassSounds.Sound.CLICK)
            if (onAddClicked != null) onAddClicked.invoke() else showPickChatDialog()
        }
    }

    private val refresh = Runnable {
        pending = false
        if (isAttachedToWindow && visibility == VISIBLE) updateChats()
    }
    private val configRefresh = Runnable { if (isAttachedToWindow) rebuild() }
    private val listener = MawConfig.ChangeListener { key ->
        if (key.startsWith("maw_quick_bar_") || key.startsWith("maw_glass") ||
            key == "maw_accent_color" || key == "maw_avatar_shape" || key.startsWith("maw_video_bg_") ||
            key.startsWith("streamer_") || key == "hide_archive"
        ) {
            removeCallbacks(configRefresh)
            post(configRefresh)
        }
    }

    init {
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width > 0 && view.height > 0) {
                    outline.setRoundRect(0, 0, view.width, view.height, minOf(view.height * 0.5f, dpf2(24f)))
                }
            }
        }
        for (view in listOf(row, hint)) {
            addView(view, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat(), Gravity.LEFT or Gravity.CENTER_VERTICAL, 6f, 0f, 48f, 0f))
        }
        addView(addBtn, LayoutHelper.createFrame(34, 34f, Gravity.RIGHT or Gravity.CENTER_VERTICAL, 0f, 0f, 8f, 0f))
        visibility = if (isEnabledConfig()) VISIBLE else GONE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        MawConfig.addListener(listener)
        rebuild()
    }

    override fun onDetachedFromWindow() {
        MawConfig.removeListener(listener)
        removeCallbacks(configRefresh)
        stopUpdates()
        super.onDetachedFromWindow()
    }

    private fun stopUpdates() {
        observers?.removeAllObservers()
        observers = null
        removeCallbacks(refresh)
        pending = false
        pickerDialog?.dismiss()
    }

    override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
        if (currentAccount != account || visibility != VISIBLE) return
        when (id) {
            NotificationCenter.didReceiveNewMessages -> {
                if (args.getOrNull(2) == true) return // scheduled
                (args.firstOrNull() as? Long)?.let(order::onMessage)
            }
            NotificationCenter.updateInterfaces -> {
                val mask = args.firstOrNull() as? Int ?: MessagesController.UPDATE_MASK_ALL
                val identity = MessagesController.UPDATE_MASK_AVATAR or MessagesController.UPDATE_MASK_CHAT_AVATAR or
                    MessagesController.UPDATE_MASK_NAME or MessagesController.UPDATE_MASK_CHAT_NAME or MessagesController.UPDATE_MASK_CHAT
                val activity = MessagesController.UPDATE_MASK_READ_DIALOG_MESSAGE or MessagesController.UPDATE_MASK_NEW_MESSAGE or
                    MessagesController.UPDATE_MASK_REORDER or MessagesController.UPDATE_MASK_SEND_STATE
                if (mask and (identity or activity) == 0) return
                if (mask and identity != 0) rebind = true
            }
            NotificationCenter.contactsDidLoad, NotificationCenter.encryptedChatUpdated -> rebind = true
        }
        // didReceiveNewMessages is posted before MessagesController updates allDialogs.
        // Read the completed batch once on the next UI frame, including newly created chats.
        if (!pending) {
            pending = true
            postOnAnimation(refresh)
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (visibility != VISIBLE || width <= 0 || height <= 0) return
        panelRect.set(0f, 0f, width.toFloat(), height.toFloat())
        val r = minOf(height * 0.5f, dpf2(24f))
        MawGlass.paintGlassPanel(canvas, this, panelRect, r)
        super.onDraw(canvas)
    }

    fun rebuild() {
        val enabled = isEnabledConfig()
        val wasVisible = visibility == VISIBLE
        visibility = if (enabled) VISIBLE else GONE
        if (wasVisible != enabled) onVisibilityChangedCb?.invoke(enabled)
        if (!enabled || !isAttachedToWindow) {
            stopUpdates()
            return
        }
        if (observers == null) {
            observers = NotificationCenter.getInstance(currentAccount).createObserversGroup(this)
                .add(NotificationCenter.dialogsNeedReload)
                .add(NotificationCenter.didReceiveNewMessages)
                .add(NotificationCenter.updateInterfaces)
                .add(NotificationCenter.dialogsUnreadCounterChanged)
                .add(NotificationCenter.newDraftReceived)
                .add(NotificationCenter.contactsDidLoad)
                .add(NotificationCenter.encryptedChatUpdated)
        }
        hint.setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        addBtn.setTextColor(if (MawGlass.enabled()) Theme.getColor(Theme.key_windowBackgroundWhiteBlackText) else Color.WHITE)
        addBtn.background = if (MawGlass.enabled()) GlassControlDrawable(true) else GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(MawGlass.withAlpha(MawGlass.accentColor(), if (MawGlass.isDarkTheme()) 195 else 215))
        }
        pinned = peerIds(currentAccount)
        rebind = true
        updateChats()
        invalidate()
    }

    private fun updateChats() {
        val media = MediaDataController.getInstance(currentAccount)
        val hideArchive = hideArchiveFolder
        val chats = messages.allDialogs.mapNotNull { dialog ->
            if (dialog !is TLRPC.TL_dialog || dialog.id == 0L || DialogObject.isFolderDialogId(dialog.id) ||
                (hideArchive && dialog.folder_id == 1)
            ) return@mapNotNull null
            val date = DialogObject.getLastMessageOrDraftDate(dialog, media.getDraft(dialog.id, 0))
            MawQuickChat(dialog.id, date, dialog.unread_count)
        }
        val snapshot = order.snapshot(chats, pinned)
        barAdapter.submit(snapshot.bar)
        pickerAdapter?.submit(snapshot.picker)
        hint.visibility = if (snapshot.bar.isEmpty()) VISIBLE else GONE
        rebind = false
    }

    private inner class ChatAdapter(private val picker: Boolean) : RecyclerListView.SelectionAdapter() {
        private var chats = emptyList<MawQuickChat>()

        init {
            setHasStableIds(true)
        }

        fun submit(items: List<MawQuickChat>) {
            if (!rebind && chats == items) return
            chats = items
            notifyDataSetChanged()
        }

        override fun getItemCount() = chats.size
        override fun getItemId(position: Int) = chats[position].id
        override fun isEnabled(holder: RecyclerView.ViewHolder) = true
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = RecyclerListView.Holder(ChatCell(picker))
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            (holder.itemView as ChatCell).bind(chats[position])
        }
    }

    private inner class ChatCell(private val picker: Boolean) : LinearLayout(this@MawQuickChatsBarView.context) {
        private val avatar = BackupImageView(context).apply {
            imageReceiver.setCurrentAccount(currentAccount)
            setRoundRadius(dp(14f))
        }
        private val badge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(4f), 0, dp(4f), 0)
        }
        private val name = MawGiftLabel(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (picker) 16f else 13f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            if (!picker) maxWidth = dp(92f)
            setPadding(dp(6f), 0, 0, 0)
        }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = if (picker) {
                RecyclerView.LayoutParams(LayoutHelper.MATCH_PARENT, dp(48f))
            } else {
                RecyclerView.LayoutParams(LayoutHelper.WRAP_CONTENT, dp(36f)).apply { rightMargin = dp(6f) }
            }
            val wrap = FrameLayout(context)
            wrap.addView(avatar, LayoutHelper.createFrame(28, 28, Gravity.CENTER))
            wrap.addView(badge, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 14, Gravity.LEFT or Gravity.TOP))
            addView(wrap, LayoutHelper.createLinear(30, 30))
            addView(name)
        }

        fun bind(chat: MawQuickChat) {
            val id = chat.id
            tag = id
            val secret = DialogObject.isEncryptedDialog(id)
            val peer = if (secret) {
                messages.getEncryptedChat(DialogObject.getEncryptedChatId(id))?.takeIf { it.user_id != 0L }?.let { messages.getUser(it.user_id) }
            } else messages.getUserOrChat(id)
            val type = when {
                peer is TLRPC.Chat && ChatObject.isChannelAndNotMegaGroup(peer) -> MawStreamer.ChatType.CHANNEL
                peer is TLRPC.Chat -> MawStreamer.ChatType.GROUP
                peer is TLRPC.User && peer.bot -> MawStreamer.ChatType.BOT
                else -> MawStreamer.ChatType.PRIVATE
            }
            val hide = MawStreamer.forPeer(id, type)
            val self = peer is TLRPC.User && peer.self
            val label = when {
                hide.name || (self && MawStreamer.hideSelfName()) -> getString(R.string.MawQuickChatsHidden)
                else -> DialogObject.getDialogTitle(peer).orEmpty().ifEmpty { getString(R.string.MawQuickChatsUnknown) }
            }
            val hideAvatar = hide.avatar || (self && MawStreamer.hideSelfAvatar())
            avatar.imageReceiver.setAllowCustomAvatarShape(peer != null && !hideAvatar)
            if (peer == null || hideAvatar) {
                avatar.avatarDrawable.setInfo(0L, "?", null)
                avatar.setImageDrawable(avatar.avatarDrawable)
            } else {
                avatar.avatarDrawable.setInfo(currentAccount, peer)
                avatar.setForUserOrChat(peer, avatar.avatarDrawable)
            }
            val title = if (secret) "🔒 $label" else label
            val isPinned = id in pinned
            contentDescription = title
            name.text = if (picker && isPinned) "✓ $title" else title
            val showName = picker || showNamesConfig()
            name.bindGift(currentAccount, if (showName && !hide.name && !self && peer is TLRPC.User) peer.id else 0L,
                dp(if (picker) 17f else 14f))
            name.visibility = if (showName) VISIBLE else GONE
            name.setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            val side = if (picker) dp(20f) else dp(6f)
            setPadding(side, 0, if (picker || !showName) side else dp(10f), 0)
            if (!picker) {
                background = if (MawGlass.enabled()) GlassControlDrawable(radius = dpf2(16f)) else GradientDrawable().apply {
                    cornerRadius = dpf2(16f)
                    setColor(Color.argb(if (MawGlass.isDarkTheme()) 40 else 110, 255, 255, 255))
                }
            }
            badge.visibility = if (chat.unread > 0 && !hide.text) VISIBLE else GONE
            if (badge.visibility == VISIBLE) {
                badge.text = if (chat.unread > 99) "99+" else chat.unread.toString()
                badge.background = GradientDrawable().apply {
                    cornerRadius = dpf2(7f)
                    setColor(MawGlass.blendColors(MawGlass.accentColor(), Color.rgb(34, 28, 44), 0.18))
                }
            }
        }
    }

    private fun showChipOptionsDialog(peerId: Long) {
        val actions = if (peerId in pinned) {
            listOf(R.string.MawQuickChatsLeft, R.string.MawQuickChatsRight, R.string.DialogUnpin)
        } else listOf(R.string.DialogPin)
        AlertDialog.Builder(context)
            .setTitle(getString(R.string.MawQuickChats))
            .setItems(actions.map { getString(it) }.toTypedArray()) { _, which ->
                when (actions[which]) {
                    R.string.MawQuickChatsLeft -> movePeer(peerId, -1, currentAccount)
                    R.string.MawQuickChatsRight -> movePeer(peerId, 1, currentAccount)
                    R.string.DialogUnpin -> removePeer(peerId, currentAccount)
                    R.string.DialogPin -> addPeer(peerId, currentAccount)
                }
            }
            .show()
    }

    fun showPickChatDialog() {
        if (pickerDialog != null || !isAttachedToWindow || visibility != VISIBLE) return
        val choices = ChatAdapter(picker = true)
        pickerAdapter = choices
        updateChats()
        val list = RecyclerListView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = choices
            itemAnimator = null
            setInstantClick(true)
            setDisallowInterceptTouchEvents(true)
            setOnItemClickListener { view, _ ->
                togglePeer(view.tag as Long, currentAccount)
                pickerDialog?.dismiss()
            }
        }
        pickerDialog = AlertDialog.Builder(context)
            .setTitle(getString(R.string.MawQuickChatsChoose))
            .setView(list, 288)
            .setNegativeButton(getString(R.string.Close), null)
            .setOnDismissListener {
                pickerAdapter = null
                pickerDialog = null
            }
            .show()
    }

    companion object {
        @JvmStatic fun isEnabledConfig(): Boolean = MawConfig.boolValue("maw_quick_bar_enabled")
        @JvmStatic fun showNamesConfig(): Boolean = MawConfig.boolValue("maw_quick_bar_show_names")

        private const val PEERS = "maw_quick_bar_peers"

        @Synchronized
        private fun peers(account: Int, edit: (MutableList<Long>) -> Unit = {}): MutableList<Long> {
            val owner = UserConfig.getInstance(account).getClientUserId()
            if (owner == 0L) return mutableListOf()
            // The old CSV did not record its owner. Assign it just once to the active user.
            val active = UserConfig.getInstance(UserConfig.selectedAccount).getClientUserId()
            val store = MawQuickChatPins(MawConfig.stringValue(PEERS).trim(), if (active != 0L) active else owner)
            val ids = store.read(owner)
            val before = ids.toList()
            edit(ids)
            if (ids != before || store.migrated) {
                store.write(owner, ids)
                MawConfig.setString(PEERS, store.toString())
            }
            return ids
        }

        @JvmStatic @JvmOverloads
        fun peerIds(account: Int = UserConfig.selectedAccount) = peers(account)

        @JvmStatic @JvmOverloads
        fun contains(peerId: Long, account: Int = UserConfig.selectedAccount) = peerId in peers(account)

        @JvmStatic @JvmOverloads
        fun addPeer(peerId: Long, account: Int = UserConfig.selectedAccount) {
            if (peerId != 0L) peers(account) { if (peerId !in it) it.add(peerId) }
        }

        @JvmStatic @JvmOverloads
        fun removePeer(peerId: Long, account: Int = UserConfig.selectedAccount) {
            peers(account) { it.remove(peerId) }
        }

        @JvmStatic @JvmOverloads
        fun togglePeer(peerId: Long, account: Int = UserConfig.selectedAccount) {
            if (peerId != 0L) peers(account) { if (!it.remove(peerId)) it.add(peerId) }
        }

        @JvmStatic @JvmOverloads
        fun movePeer(peerId: Long, delta: Int, account: Int = UserConfig.selectedAccount) {
            peers(account) { ids ->
                val index = ids.indexOf(peerId)
                if (index < 0) return@peers
                val target = (index + delta).coerceIn(0, ids.lastIndex)
                if (index != target) ids.add(target, ids.removeAt(index))
            }
        }
    }
}
