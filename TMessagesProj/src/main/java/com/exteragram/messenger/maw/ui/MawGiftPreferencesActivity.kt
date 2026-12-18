package com.exteragram.messenger.maw.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.exteragram.messenger.maw.MawGiftApi
import com.exteragram.messenger.maw.MawGiftPrefs
import com.exteragram.messenger.maw.MawGlass
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper

/**
 * Read-only status for the single official MawGift API.
 *
 * Address and proxy come only from the build configuration. No issuer token is
 * embedded in the APK anymore: issuing gifts and moderation happen exclusively
 * in the web panel, opened in the system browser, where the admin signs in with
 * their own account. This screen only displays public/read-only status.
 */
class MawGiftPreferencesActivity : BaseFragment() {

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
        addInfoRow(infoCard, "Адрес и прокси", "заданы сборкой, пользователю недоступны")
        addInfoRow(
            infoCard,
            "Прокси",
            if (MawGiftPrefs.isProxyConfigured()) "постоянный, из сборки" else "не задан — API отключён"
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

        addSection(col, "Управление подарками")
        val actions = createCard(context)
        addInfoRow(actions, "Токен в APK", "не хранится — только веб-логин")
        addActionRow(actions, "Открыть веб-панель MawGift", { "вход по логину и паролю" }) {
            openWebPanel(context)
        }
        addCard(col, actions)

        addSection(col, "Как это работает")
        val helpCard = createCard(context)
        addInfoRow(helpCard, "Выдача подарка", "войдите в веб-панель и выберите получателя")
        addInfoRow(helpCard, "Модерация", "бан и разбан выполняются в веб-панели")
        addInfoRow(helpCard, "Почему так", "токен больше не попадает в APK и его нельзя извлечь из приложения")
        addCard(col, helpCard)

        fragmentView = rootFrame
        return rootFrame
    }

    private fun openWebPanel(context: Context) {
        val url = MawGiftApi.webPanelUrl()
        if (url.isNullOrEmpty()) {
            Toast.makeText(context, "Веб-панель не настроена в этой сборке", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(context, "Не удалось открыть браузер", Toast.LENGTH_SHORT).show()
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
}
