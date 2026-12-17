package com.exteragram.messenger.maw.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.exteragram.messenger.maw.MawGiftApi
import com.exteragram.messenger.maw.MawGiftManager
import com.exteragram.messenger.maw.MawGiftPrefs
import com.exteragram.messenger.maw.MawGlass
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.AndroidUtilities.dpf2
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper

/**
 * Settings for the MawGift API: dedicated proxy (required, fail-closed), issuer token and
 * explicit issuer actions (issue gift, ban/unban in the MawGram client).
 */
class MawGiftPreferencesActivity : BaseFragment() {

    private var statusView: TextView? = null

    override fun onThemeColorsChanged() {
        super.onThemeColorsChanged()
        actionBar?.setBackgroundColor(MawGlassCards.headerColor())
    }

    override fun createView(context: Context): View {
        val barFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle("MawGift API")
        actionBar.setAllowOverlayTitle(true)
        actionBar.setBackgroundColor(MawGlassCards.headerColor())
        actionBar.setCastShadows(false)
        actionBar.setTitleColor(barFg)
        actionBar.setItemsColor(barFg, false)
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) finishFragment()
            }
        })

        val rootFrame = MawGlassRootFrame(context)
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(90f))
        }
        scroll.addView(col, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        rootFrame.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        addSection(col, "Прокси для MawGift API (обязателен)")
        val status = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            setPadding(dp(16f), dp(4f), dp(16f), dp(10f))
            setLineSpacing(dp(1f).toFloat(), 1.1f)
        }
        statusView = status
        col.addView(status, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        refreshStatus()

        val proxyCard = createCard(context)
        addActionRow(proxyCard, "Тип прокси", { if (MawGiftPrefs.proxyType() == MawGiftPrefs.PROXY_TYPE_HTTP) "HTTP" else "SOCKS5" }) {
            MawGiftPrefs.setProxyType(
                if (MawGiftPrefs.proxyType() == MawGiftPrefs.PROXY_TYPE_HTTP) MawGiftPrefs.PROXY_TYPE_SOCKS5
                else MawGiftPrefs.PROXY_TYPE_HTTP
            )
            recreateScreen()
        }
        addActionRow(proxyCard, "Хост прокси", { MawGiftPrefs.proxyHost().ifEmpty { "не задан" } }) {
            editTextDialog("Хост прокси", "127.0.0.1", MawGiftPrefs.proxyHost(), false) { v ->
                MawGiftPrefs.setProxyHost(v)
                recreateScreen()
            }
        }
        addActionRow(proxyCard, "Порт прокси", { MawGiftPrefs.proxyPort().takeIf { it in 1..65535 }?.toString() ?: "не задан" }) {
            editTextDialog("Порт прокси", "8080", MawGiftPrefs.proxyPort().takeIf { it in 1..65535 }?.toString().orEmpty(), false) { v ->
                val port = v.trim().toIntOrNull()
                if (port == null || port !in 1..65535) {
                    Toast.makeText(context, "Некорректный порт", Toast.LENGTH_SHORT).show()
                } else {
                    MawGiftPrefs.setProxyPort(port)
                    recreateScreen()
                }
            }
        }
        addActionRow(proxyCard, "Логин прокси (HTTP)", { MawGiftPrefs.proxyUser().ifEmpty { "не задан" } }) {
            editTextDialog("Логин прокси (HTTP)", "необязательно", MawGiftPrefs.proxyUser(), false) { v ->
                MawGiftPrefs.setProxyUser(v)
                recreateScreen()
            }
        }
        addActionRow(proxyCard, "Пароль прокси (HTTP)", { if (MawGiftPrefs.proxyPass().isEmpty()) "не задан" else "••••••••" }) {
            editTextDialog("Пароль прокси (HTTP)", "необязательно", "", true) { v ->
                MawGiftPrefs.setProxyPass(v)
                recreateScreen()
            }
        }
        addActionRow(proxyCard, "Сбросить прокси", { "" }) {
            MawGiftPrefs.clearProxy()
            recreateScreen()
        }
        addCard(col, proxyCard)

        addSection(col, "Токен издателя")
        val tokenCard = createCard(context)
        addActionRow(tokenCard, "X-MawGift-Token", { if (MawGiftPrefs.token().isEmpty()) "не задан" else "задан" }) {
            editTextDialog("Токен издателя", "введите токен", "", true) { v ->
                MawGiftPrefs.setToken(v)
                recreateScreen()
            }
        }
        addCard(col, tokenCard)

        addSection(col, "Действия издателя")
        val actionsCard = createCard(context)
        addActionRow(actionsCard, "Выдать подарок пользователю", { "по ID получателя" }) {
            showIssueDialog(context)
        }
        addActionRow(actionsCard, "Забанить в клиенте MawGram", { "по ID пользователя" }) {
            showModerationDialog(context, ban = true)
        }
        addActionRow(actionsCard, "Разбанить в клиенте MawGram", { "по ID пользователя" }) {
            showModerationDialog(context, ban = false)
        }
        addCard(col, actionsCard)

        fragmentView = rootFrame
        return rootFrame
    }

    private fun recreateScreen() {
        refreshStatus()
        val parent = parentActivity
        if (parent != null) {
            presentFragment(MawGiftPreferencesActivity(), true)
        }
    }

    private fun refreshStatus() {
        val tv = statusView ?: return
        val proxyOk = MawGiftPrefs.isProxyConfigured()
        val netOk = MawGiftApi.isNetworkEnabled()
        val sb = StringBuilder()
        if (netOk) {
            sb.append("Прокси настроен — запросы к MawGift API идут только через него.")
        } else if (!proxyOk) {
            sb.append("Прокси не настроен — MawGift API полностью отключён (запросы не отправляются).")
        } else {
            sb.append("API отключён: в этой сборке адрес сервера является заглушкой example.com.")
        }
        sb.append("\nТокен издателя: ").append(if (MawGiftPrefs.token().isEmpty()) "не задан" else "задан")
        sb.append("\nВсе ответы сервера проверяются по схеме; сервер не может выполнять команды на устройстве.")
        tv.text = sb.toString()
    }

    private fun addSection(parent: LinearLayout, title: String) {
        val tv = TextView(parent.context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader))
            setPadding(dp(16f), dp(12f), dp(16f), dp(6f))
        }
        parent.addView(tv)
    }

    private fun createCard(context: Context): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
            background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
        }
    }

    private fun addCard(parent: LinearLayout, card: View) {
        val lp = LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT)
        lp.topMargin = dp(8f)
        parent.addView(card, lp)
    }

    private fun addActionRow(parent: LinearLayout, title: String, value: () -> String, onClick: () -> Unit) {
        val ctx = parent.context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        }
        val tv = TextView(ctx).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        }
        val valTv = TextView(ctx).apply {
            text = value()
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10f), 0, 0, 0)
        }
        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        row.addView(valTv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        row.setOnClickListener { onClick() }
        parent.addView(row)
    }

    private fun editTextDialog(
        title: String,
        hint: String,
        initial: String,
        password: Boolean,
        onSave: (String) -> Unit
    ) {
        val ctx = context ?: return
        val edit = EditText(ctx).apply {
            this.hint = hint
            setText(initial)
            isSingleLine = true
            inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        }
        val wrap = LinearLayout(ctx).apply {
            setPadding(dp(8f), dp(4f), dp(8f), 0)
            addView(edit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        }
        AlertDialog.Builder(ctx)
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("Сохранить") { _, _ -> onSave(edit.text?.toString().orEmpty()) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun currentIssuerId(): Long {
        return try {
            val cfg = UserConfig.getInstance(currentAccount)
            if (cfg != null && cfg.isClientActivated) cfg.clientUserId else 0L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun showIssueDialog(ctx: Context) {
        val issuerId = currentIssuerId()
        if (issuerId <= 0L) {
            Toast.makeText(ctx, "Аккаунт не авторизован", Toast.LENGTH_SHORT).show()
            return
        }
        if (MawGiftPrefs.token().isEmpty()) {
            Toast.makeText(ctx, "Сначала задайте токен издателя", Toast.LENGTH_SHORT).show()
            return
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(6f), dp(20f), 0)
        }
        fun field(hint: String): EditText = EditText(ctx).apply {
            this.hint = hint
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
        }
        val idEdit = field("ID получателя")
        idEdit.inputType = InputType.TYPE_CLASS_NUMBER
        val tierEdit = field("Тир: silver / gold / diamond")
        tierEdit.setText("gold")
        val msgEdit = field("Сообщение (до 200 символов)")
        box.addView(idEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 4f, 0f, 4f))
        box.addView(tierEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 4f, 0f, 4f))
        box.addView(msgEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 4f, 0f, 4f))
        AlertDialog.Builder(ctx)
            .setTitle("Выдать подарок")
            .setView(box)
            .setPositiveButton("Выдать") { _, _ ->
                val recipientId = idEdit.text?.toString()?.trim()?.toLongOrNull() ?: 0L
                val tier = tierEdit.text?.toString()?.trim()?.lowercase().orEmpty()
                val message = msgEdit.text?.toString()?.trim().orEmpty()
                if (recipientId !in 1L..9_999_999_999_999L) {
                    Toast.makeText(ctx, "Некорректный ID получателя", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (tier != "silver" && tier != "gold" && tier != "diamond") {
                    Toast.makeText(ctx, "Тир должен быть silver, gold или diamond", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (message.length > MawGiftApi.MAX_MESSAGE_LENGTH) {
                    Toast.makeText(ctx, "Сообщение длиннее 200 символов", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                MawGiftManager.issueGift(issuerId, recipientId, tier, message) { ok, err ->
                    val act = parentActivity ?: ctx
                    Toast.makeText(
                        act,
                        if (ok) "Подарок выдан" else "Ошибка выдачи: ${err ?: "неизвестно"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showModerationDialog(ctx: Context, ban: Boolean) {
        val issuerId = currentIssuerId()
        if (issuerId <= 0L) {
            Toast.makeText(ctx, "Аккаунт не авторизован", Toast.LENGTH_SHORT).show()
            return
        }
        if (MawGiftPrefs.token().isEmpty()) {
            Toast.makeText(ctx, "Сначала задайте токен издателя", Toast.LENGTH_SHORT).show()
            return
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(6f), dp(20f), 0)
        }
        fun field(hint: String): EditText = EditText(ctx).apply {
            this.hint = hint
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
        }
        val idEdit = field("ID пользователя").apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val reasonEdit = field("Причина (до 200 символов)")
        box.addView(idEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 4f, 0f, 4f))
        if (ban) box.addView(reasonEdit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 4f, 0f, 4f))
        AlertDialog.Builder(ctx)
            .setTitle(if (ban) "Забанить в клиенте MawGram" else "Разбанить в клиенте MawGram")
            .setView(box)
            .setPositiveButton(if (ban) "Забанить" else "Разбанить") { _, _ ->
                val userId = idEdit.text?.toString()?.trim()?.toLongOrNull() ?: 0L
                val reason = reasonEdit.text?.toString()?.trim().orEmpty()
                if (userId !in 1L..9_999_999_999_999L) {
                    Toast.makeText(ctx, "Некорректный ID пользователя", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (reason.length > MawGiftApi.MAX_MESSAGE_LENGTH) {
                    Toast.makeText(ctx, "Причина длиннее 200 символов", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                MawGiftManager.moderate(issuerId, userId, ban, reason) { ok, err ->
                    val act = parentActivity ?: ctx
                    Toast.makeText(
                        act,
                        if (ok) (if (ban) "Пользователь забанен в клиенте" else "Пользователь разбанен")
                        else "Ошибка: ${err ?: "неизвестно"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }
}
