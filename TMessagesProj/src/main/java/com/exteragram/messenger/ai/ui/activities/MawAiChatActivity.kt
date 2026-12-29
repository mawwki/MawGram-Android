package com.exteragram.messenger.ai.ui.activities

import android.content.Context
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.exteragram.messenger.ai.AiController
import com.exteragram.messenger.ai.data.MawAiTranscript
import com.exteragram.messenger.ai.data.MawAiTranscript.Turn
import com.exteragram.messenger.ai.data.Message
import com.exteragram.messenger.ai.network.Client
import com.exteragram.messenger.ai.network.GenerationCallback
import com.exteragram.messenger.ai.responseStreaming
import com.exteragram.messenger.ai.saveHistory
import com.exteragram.messenger.ai.ui.components.HistoryMessageCell
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.LayoutHelper.MATCH_PARENT
import org.telegram.ui.Components.LayoutHelper.WRAP_CONTENT
import org.telegram.ui.Components.RecyclerListView

class MawAiChatActivity(private var reviewDraft: String? = null) : BaseFragment() {
    private val reviewing = reviewDraft != null

    companion object {
        private const val SERVICES = 1
        private const val ROLES = 2
        private const val CLEAR = 3

        @JvmStatic
        fun clearAccount(owner: Long) {
            if (owner <= 0L) return
            Utilities.globalQueue.postRunnable {
                val edit = storage.edit()
                storage.all.keys.filter { it.startsWith("$owner.") }.forEach { edit.remove(it) }
                edit.apply()
            }
        }

        private val storage by lazy {
            ApplicationLoader.applicationContext.getSharedPreferences("maw_ai_dialogs", Context.MODE_PRIVATE)
        }
    }

    private data class Session(val key: String, val persist: Boolean)

    private val controller get() = AiController.getInstance()
    private var session: Session? = null
    private var ready = false
    private var turns = emptyList<Turn>()
    private val rows = ArrayList<Message>()
    private var client: Client? = null
    private var requestId: String? = null
    private lateinit var list: RecyclerListView
    private lateinit var notice: TextView
    private lateinit var input: EditText
    private lateinit var send: ImageButton

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle(getString(R.string.MawAiChat))
        actionBar.createMenu().addItem(0, R.drawable.ic_ab_other).apply {
            contentDescription = getString(R.string.Settings)
            addSubItem(SERVICES, R.drawable.msg_language, getString(R.string.Services))
            addSubItem(ROLES, R.drawable.msg_openprofile, getString(R.string.Roles))
            addSubItem(CLEAR, R.drawable.msg_delete, getString(R.string.ClearHistory))
        }
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> finishFragment()
                    SERVICES -> presentFragment(ServicesActivity())
                    ROLES -> presentFragment(RolesActivity())
                    CLEAR -> confirmClear()
                }
            }
        })

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourceProvider))
        }
        notice = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            gravity = Gravity.CENTER
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
            setOnClickListener { presentFragment(ServicesActivity()) }
        }
        root.addView(notice, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT))
        list = RecyclerListView(context).apply {
            layoutManager = LinearLayoutManager(context).apply { stackFromEnd = true }
            itemAnimator = null
            adapter = ChatAdapter()
            setOnItemLongClickListener { _, position ->
                val text = rows.getOrNull(position)?.content() ?: return@setOnItemLongClickListener false
                if (AndroidUtilities.addToClipboard(text)) {
                    BulletinFactory.of(this@MawAiChatActivity).createCopyBulletin(getString(R.string.TextCopied)).show()
                }
                true
            }
        }
        root.addView(list, LayoutHelper.createLinear(MATCH_PARENT, 0, 1f))
        val composer = LinearLayout(context).apply {
            gravity = Gravity.BOTTOM
            setPadding(dp(12f), dp(4f), dp(8f), dp(4f))
        }
        input = EditText(context).apply {
            background = null
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider))
            setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resourceProvider))
            hint = getString(R.string.Message)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minHeight = dp(48f)
            maxLines = 5
            filters = arrayOf(InputFilter.LengthFilter(8000))
            isSaveEnabled = false
        }
        composer.addView(input, LayoutHelper.createLinear(0, WRAP_CONTENT, 1f))
        send = ImageButton(context).apply {
            background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector, resourceProvider))
            setColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourceProvider))
            setOnClickListener { if (client != null) cancelRequest() else submit() }
        }
        input.doAfterTextChanged { updateSendState() }
        composer.addView(send, LayoutHelper.createLinear(48, 48))
        root.addView(composer, LayoutHelper.createLinear(MATCH_PARENT, WRAP_CONTENT))
        fragmentView = root
        refresh()
        reviewDraft?.let { draft ->
            input.setText(draft)
            input.setSelection(0)
            reviewDraft = null
        }
        return root
    }

    override fun onInsetsInternal(view: View, windowInsets: WindowInsetsCompat): WindowInsetsCompat {
        val insets = AndroidUtilities.getDefaultWindowInsets(windowInsets, true)
        view.setPadding(insets.left, 0, insets.right, insets.bottom)
        return super.onInsetsInternal(view, windowInsets)
    }

    override fun onResume() {
        super.onResume()
        if (::input.isInitialized) refresh()
    }

    override fun onPause() {
        cancelRequest()
        super.onPause()
    }

    override fun onFragmentDestroy() {
        session = null
        cancelRequest()
        super.onFragmentDestroy()
    }

    private fun currentSession(): Session? {
        val uid = UserConfig.getInstance(currentAccount).clientUserId
        val service = controller.selected
        val key = MawAiTranscript.key(uid, service.id, service.url, service.model) ?: return null
        return Session(key, !reviewing && saveHistory)
    }

    private fun refresh() {
        val next = currentSession()
        // A repeated onResume must not replace the two live rows while the model is streaming.
        if (client != null && session == next) return
        val configured = AiController.canUseAI()
        actionBar.setSubtitle(listOf(controller.selected.model, controller.selectedRole.name).joinToString(" · "))
        notice.text = getString(when {
            !configured -> R.string.MawAiChatSetup
            reviewing -> R.string.MawReviewNotice
            next?.persist == true -> R.string.MawAiChatNotice
            else -> R.string.MawAiChatTemporary
        })
        notice.setTextColor(Theme.getColor(if (configured) Theme.key_windowBackgroundWhiteGrayText2
            else Theme.key_windowBackgroundWhiteBlueHeader, resourceProvider))
        if (next == null || session != next) {
            cancelRequest()
            session = next
            input.text.clear()
            turns = emptyList()
            ready = next?.persist == false
            if (next?.persist == true) {
                Utilities.globalQueue.postRunnable {
                    val history = MawAiTranscript.decode(storage.getString(next.key, null))
                    AndroidUtilities.runOnUIThread {
                        if (session === next && next == currentSession()) {
                            ready = true
                            turns = history
                            render()
                        }
                    }
                }
            }
        }
        render()
    }

    private fun updateComposer() {
        val busy = client != null
        input.isEnabled = ready && !busy && AiController.canUseAI()
        send.contentDescription = getString(if (busy) R.string.Stop else R.string.Send)
        send.setImageResource(if (busy) R.drawable.msg_cancel else R.drawable.msg_send)
        updateSendState()
    }

    private fun updateSendState() {
        send.isEnabled = client != null || (input.isEnabled && input.text.isNotBlank())
        send.alpha = if (send.isEnabled) 1f else 0.4f
    }

    private fun render() {
        rows.clear()
        turns.forEach {
            rows.add(Message(Message.USER_ROLE, it.question))
            rows.add(Message(Message.ASSISTANT_ROLE, it.answer))
        }
        list.adapter?.notifyDataSetChanged()
        if (rows.isNotEmpty()) list.scrollToPosition(rows.lastIndex)
        updateComposer()
    }

    private fun submit(confirmed: Boolean = false) {
        val scope = session ?: return
        if (!ready || client != null || input.text.isBlank()) return
        if (scope != currentSession() || !AiController.canUseAI()) {
            refresh()
            return
        }
        val prompt = input.text.toString().trim()
        if (reviewing && !confirmed) {
            val service = controller.selected
            val local = service.isOnDevice
            val destination = if (local) getString(R.string.MawReviewLocal)
                else runCatching { java.net.URI(service.url).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: run {
                    BulletinFactory.of(this).createErrorBulletin(getString(R.string.MawAiChatSetup)).show()
                    return
                }
            showDialog(AlertDialog.Builder(parentActivity, resourceProvider)
                .setTitle(getString(R.string.MawReviewPlugin))
                .setMessage(org.telegram.messenger.LocaleController.formatString(R.string.MawReviewConfirm, destination))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Send)) { _, _ ->
                    if (scope === session && scope == currentSession() && local == controller.selected.isOnDevice &&
                        prompt == input.text.toString().trim() && !isPaused) submit(true)
                }.create())
            return
        }
        val active = Client.Builder().serviceOverride(controller.selected).roleOverride(controller.selectedRole).build()
        val history = if (scope.persist) rows.toList() else emptyList()
        client = active
        input.text.clear()
        updateComposer()
        rows.add(Message(Message.USER_ROLE, prompt))
        rows.add(Message(Message.ASSISTANT_ROLE, getString(R.string.Loading)))
        list.adapter?.notifyItemRangeInserted(rows.size - 2, 2)
        list.scrollToPosition(rows.lastIndex)
        requestId = active.getChatResponse(prompt, history, responseStreaming, object : GenerationCallback {
            override fun onChunk(string: String) {
                if (active !== client) return
                val follow = !list.canScrollVertically(1)
                rows[rows.lastIndex] = Message(Message.ASSISTANT_ROLE, string)
                list.adapter?.notifyItemChanged(rows.lastIndex)
                if (follow) list.scrollToPosition(rows.lastIndex)
            }

            override fun onResponse(finalResponse: String) {
                if (active !== client) return
                client = null
                requestId = null
                if (scope != currentSession()) {
                    refresh()
                    return
                }
                turns = MawAiTranscript.append(turns, prompt, finalResponse)
                if (scope.persist) {
                    val snapshot = turns
                    Utilities.globalQueue.postRunnable {
                        storage.edit().putString(scope.key, MawAiTranscript.encode(snapshot)).apply()
                    }
                }
                render()
            }

            override fun onError(errorCode: Int, errorMessage: String?) {
                if (active !== client) return
                cancelRequest()
                AiController.showErrorBulletin(this@MawAiChatActivity, errorCode)
            }
        })
    }

    private fun cancelRequest() {
        val active = client ?: return
        client = null
        active.stopRequest(requestId)
        requestId = null
        val prompt = rows[rows.size - 2].content()
        input.setText(prompt)
        input.setSelection(input.length())
        render()
    }

    private fun confirmClear() {
        val scope = session ?: return
        if (!ready) return
        showDialog(AlertDialog.Builder(parentActivity, resourceProvider)
            .setTitle(getString(R.string.ClearHistory))
            .setMessage(getString(R.string.MawAiChatClear))
            .setNegativeButton(getString(R.string.Cancel), null)
            .setPositiveButton(getString(R.string.ClearButton)) { _, _ ->
                if (session === scope && scope == currentSession()) {
                    cancelRequest()
                    input.text.clear()
                    turns = emptyList()
                    render()
                    if (scope.persist) Utilities.globalQueue.postRunnable { storage.edit().remove(scope.key).apply() }
                }
            }.create())
    }

    private inner class ChatAdapter : RecyclerListView.SelectionAdapter() {
        override fun getItemCount() = rows.size
        override fun isEnabled(holder: RecyclerView.ViewHolder) = true
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            RecyclerListView.Holder(HistoryMessageCell(parent.context, resourceProvider))

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val message = rows[position]
            (holder.itemView as HistoryMessageCell).set(message, message.content(), true, true)
        }
    }
}
