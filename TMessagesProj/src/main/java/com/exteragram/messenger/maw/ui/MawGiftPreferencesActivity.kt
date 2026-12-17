package com.exteragram.messenger.maw.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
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
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper

/**
 * Read-only status for the single official MawGift API.
 *
 * Address, proxy and issuer token come only from the build configuration (ignored API_KEYS).
 * A regular user cannot edit them. Issuer actions are shown only when the server expressly
 * allows them via /api/v1/capabilities/{user_id} and the build contains a token.
 */
class MawGiftPreferencesActivity : BaseFragment() {

    private var actionsContainer: LinearLayout? = null
    private var issuerChecked = false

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

        addSection(col, "Официальный API")
        val infoCard = createCard(context)
        addInfoRow(infoCard, "Контракт", "MawGift API v1.0")
        addInfoRow(infoCard, "Адрес, прокси, токен", "заданы сборкой, пользователю недоступны")
        addInfoRow(
            infoCard,
            "Прокси",
            if (MawGiftPrefs.isProxyConfigured()) "постоянный, из сборки" else "не задан — API отключён"
        )
        addInfoRow(
            infoCard,
            "Токен издателя",
            if (MawGiftPrefs.token().isEmpty()) "не задан в сборке" else "задан в сборке"
        )
        addInfoRow(
            infoCard,
            "Сеть",
            when {
                MawGiftApi.isNetworkEnabled() -> "запросы идут только через прокси"
                MawGiftPrefs.isProxyConfigured() -> "отключена: адрес сервера — заглушка сборки"
                else -> "полностью отключена (fail-closed)"
            }
        )
        addCard(col, infoCard)

        val safetyCard = createCard(context)
        addInfoRow(
            safetyCard,
            "Безопасность",
            "Ответы проверяются по схеме; сервер не может выполнять команды на устройстве."
        )
        addCard(col, safetyCard)

        addSection(col, "Права издателя")
        val actions = createCard(context)
        addInfoRow(actions, "Права", "проверяются сервером через capabilities")
        actionsContainer = actions
        addCard(col, actions)

        fragmentView = rootFrame
        checkIssuerRights(context)
        return rootFrame
    }

    private fun checkIssuerRights(context: Context) {
        if (issuerChecked) return
        issuerChecked = true
        val issuerId = currentIssuerId()
        if (issuerId <= 0L) {
            addInfoRow(actionsContainer ?: return, "Аккаунт", "не авторизован")
            return
        }
        MawGiftManager.checkCapabilities(issuerId) { caps, error ->
            val container = actionsContainer ?: return@checkCapabilities
            if (fragmentView == null) return@checkCapabilities
            container.removeAllViews()
            if (caps == null) {
                addInfoRow(container, "Права", error ?: "не удалось проверить")
                return@checkCapabilities
            }
            val tokenReady = MawGiftPrefs.token().isNotEmpty()
            if (!tokenReady) {
                addInfoRow(container, "Права", "в сборке нет токена издателя")
                return@checkCapabilities
            }
            if (!caps.canIssue && !caps.canRevoke) {
                addInfoRow(container, "Права", "только чтение; выдача и модерация недоступны")
                return@checkCapabilities
            }
            if (caps.canIssue) {
                addActionRow(container, "Выдать подарок пользователю", { "по ID получателя" }) {
                    showIssueDialog(context)
                }
            }
            if (caps.canIssue || caps.canRevoke) {
                addActionRow(container, "Забанить в клиенте MawGram", { "по ID пользователя" }) {
                    showModerationDialog(context, ban = true)
                }
                addActionRow(container, "Разбанить в клиенте MawGram", { "по ID пользователя" }) {
                    showModerationDialog(context, ban = false)
                }
            }
        }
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

    private fun addInfoRow(parent: LinearLayout, title: String, value: String) {
        addRow(parent, title, value, null)
    }

    private fun addActionRow(parent: LinearLayout, title: String, value: () -> String, onClick: () -> Unit) {
        addRow(parent, title, value(), onClick)
    }

    private fun addRow(parent: LinearLayout, title: String, value: String, onClick: (() -> Unit)?) {
        val ctx = parent.context
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            if (onClick != null) setOnClickListener { onClick() }
            isClickable = onClick != null
            isFocusable = onClick != null
        }
        val tv = TextView(ctx).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        }
        val valTv = TextView(ctx).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10f), 0, 0, 0)
        }
        row.addView(tv, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f))
        row.addView(valTv, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
        parent.addView(row)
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
            Toast.makeText(ctx, "В сборке нет токена издателя", Toast.LENGTH_SHORT).show()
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
                MawGiftManager.issueGift(issuerId, recipientId, tier, message) { ok, info ->
                    val act = parentActivity ?: ctx
                    val text = when {
                        ok && info.isNullOrEmpty() -> "Подарок выдан"
                        ok -> info
                        else -> "Ошибка выдачи: ${info ?: "неизвестно"}"
                    }
                    Toast.makeText(act, text, Toast.LENGTH_LONG).show()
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
            Toast.makeText(ctx, "В сборке нет токена издателя", Toast.LENGTH_SHORT).show()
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
