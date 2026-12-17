package com.exteragram.messenger.maw.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.exteragram.messenger.maw.MawBassSounds
import com.exteragram.messenger.maw.MawConfig
import com.exteragram.messenger.maw.MawConfigBackup
import com.exteragram.messenger.maw.MawGlass
import org.telegram.messenger.AndroidUtilities.dp
import org.telegram.messenger.FileLog
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Сохранение конфигов" — explicit save, rolling backups, export/import and sharing of the MawGram config.
 * Reachable from Настройки MawGram → Обновления и синхронизация, and from t.me/MawGram-Android/setup/backup.
 */
class MawConfigBackupActivity : BaseFragment() {

    companion object {
        private const val REQ_IMPORT_FILE = 0x4d41
    }

    private lateinit var listContainer: LinearLayout
    private lateinit var statusView: TextView

    override fun onThemeColorsChanged() {
        super.onThemeColorsChanged()
        actionBar?.setBackgroundColor(MawGlassCards.headerColor())
    }

    override fun createView(context: Context): View {
        val barFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setTitle("Сохранение конфигов")
        actionBar.setAllowOverlayTitle(true)
        actionBar.setBackgroundColor(MawGlassCards.headerColor())
        // the white divider the container draws under the bar would cut a pale line through the accent header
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
            isVerticalScrollBarEnabled = false
        }
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), dp(8f), dp(12f), dp(90f))
        }
        scroll.addView(col, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        rootFrame.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT.toFloat()))

        statusView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            setPadding(dp(12f), dp(4f), dp(12f), dp(10f))
        }
        col.addView(statusView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        addSectionTitle(col, "Действия")
        MawSettingsUi.addActions(col, listOf(
            MawSettingsUi.Action(R.drawable.maw_ic_save, "Сохранить конфиг сейчас") {
                MawConfig.saveNow()
                Toast.makeText(context, "Конфиг записан в mawgram_config.json", Toast.LENGTH_SHORT).show()
                refreshStatus()
            },
            MawSettingsUi.Action(R.drawable.maw_ic_archive, "Создать резервную копию") {
                val file = MawConfigBackup.createBackup()
                if (file != null) {
                    Toast.makeText(context, "Копия создана: ${file.name}", Toast.LENGTH_LONG).show()
                    refreshList(context)
                    refreshStatus()
                } else {
                    Toast.makeText(context, "Не удалось создать копию", Toast.LENGTH_SHORT).show()
                }
            },
            MawSettingsUi.Action(R.drawable.maw_ic_share_2, "Поделиться файлом конфига") {
                if (MawConfigBackup.shareCurrent(parentActivity ?: return@Action) == null) {
                    Toast.makeText(context, "Не удалось подготовить файл", Toast.LENGTH_SHORT).show()
                }
            },
            MawSettingsUi.Action(R.drawable.maw_ic_folder_open, "Импортировать из файла") { pickImportFile() },
            MawSettingsUi.Action(R.drawable.maw_ic_clipboard_paste, "Импортировать из буфера обмена") { importFromClipboard(context) }
        ))

        addSectionTitle(col, "Резервные копии")
        listContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(listContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        refreshStatus()
        refreshList(context)

        fragmentView = rootFrame
        return rootFrame
    }

    override fun onResume() {
        super.onResume()
        if (::statusView.isInitialized) refreshStatus()
        if (::listContainer.isInitialized) refreshList(listContainer.context)
    }

    private fun refreshStatus() {
        val latest = MawConfigBackup.latestBackup()
        val latestText = if (latest == null) {
            "резервных копий ещё нет"
        } else {
            "последняя копия: ${formatTime(latest)} (${formatSize(latest.length())})"
        }
        statusView.text = "Живой конфиг: mawgram_config.json · сохраняется автоматически и при уходе в фон\n" +
            "Всего копий: ${MawConfigBackup.listBackups().size} · $latestText"
    }

    private fun refreshList(context: Context) {
        listContainer.removeAllViews()
        val backups = MawConfigBackup.listBackups()
        if (backups.isEmpty()) {
            val empty = TextView(context).apply {
                text = "Нажмите «Создать резервную копию», чтобы сохранить текущие настройки в файл. " +
                    "Копии хранятся в приватной папке приложения (до ${MawConfigBackup.MAX_BACKUPS} последних)."
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                setLineSpacing(dp(1f).toFloat(), 1.1f)
                setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
                background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
            }
            MawSettingsUi.addCard(listContainer, empty)
            return
        }
        backups.forEach { file ->
            val tv = TextView(context).apply {
                text = "${formatTime(file)}  ·  ${formatSize(file.length())}\n${file.name}"
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
                setLineSpacing(dp(1f).toFloat(), 1.1f)
                setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
                background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
                setOnClickListener {
                    MawBassSounds.play(MawBassSounds.Sound.CLICK)
                    showBackupActions(context, file)
                }
            }
            MawSettingsUi.addCard(listContainer, tv)
        }
    }

    private fun showBackupActions(context: Context, file: File) {
        AlertDialog.Builder(context)
            .setTitle(file.name)
            .setMessage("${formatTime(file)} · ${formatSize(file.length())}\n\nВосстановить настройки из этой копии?")
            .setPositiveButton("Восстановить") { _, _ ->
                if (MawConfigBackup.restore(file)) {
                    MawGlass.notifyStyleChanged()
                    Toast.makeText(context, "Настройки восстановлены", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Не удалось восстановить копию", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("Поделиться") { _, _ ->
                val act = parentActivity
                if (act == null || !MawConfigBackup.shareBackup(act, file)) {
                    Toast.makeText(context, "Не удалось поделиться файлом", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Удалить") { _, _ ->
                if (MawConfigBackup.deleteBackup(file)) {
                    Toast.makeText(context, "Копия удалена", Toast.LENGTH_SHORT).show()
                    refreshList(context)
                    refreshStatus()
                }
            }
            .show()
    }

    private fun pickImportFile() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "*/*"))
            }
            startActivityForResult(intent, REQ_IMPORT_FILE)
        } catch (t: Throwable) {
            FileLog.e("MawConfigBackupActivity: cannot open picker", t)
            Toast.makeText(parentActivity, "Не удалось открыть выбор файла", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResultFragment(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT_FILE) return
        val uri = data?.data ?: return
        val ctx = parentActivity ?: return
        val ok = MawConfigBackup.importFromUri(ctx, uri)
        if (ok) {
            MawGlass.notifyStyleChanged()
            Toast.makeText(ctx, "Конфиг импортирован из файла", Toast.LENGTH_SHORT).show()
            refreshStatus()
        } else {
            Toast.makeText(ctx, "Не удалось прочитать файл конфига", Toast.LENGTH_SHORT).show()
        }
    }

    private fun importFromClipboard(context: Context) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
            if (text.isNullOrBlank()) {
                Toast.makeText(context, "Буфер обмена пуст", Toast.LENGTH_SHORT).show()
                return
            }
            if (MawConfigBackup.importText(text)) {
                MawGlass.notifyStyleChanged()
                Toast.makeText(context, "Конфиг импортирован из буфера", Toast.LENGTH_SHORT).show()
                refreshStatus()
            } else {
                Toast.makeText(context, "В буфере нет корректного конфига MawGram", Toast.LENGTH_SHORT).show()
            }
        } catch (t: Throwable) {
            FileLog.e("MawConfigBackupActivity: clipboard import failed", t)
            Toast.makeText(context, "Не удалось прочитать буфер обмена", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun addSectionTitle(parent: LinearLayout, title: String) {
        parent.addView(MawSettingsUi.sectionTitle(parent.context, title))
    }

    private fun formatTime(file: File): String {
        return try {
            SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(Date(file.lastModified()))
        } catch (_: Throwable) {
            "—"
        }
    }

    private fun formatSize(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes Б"
            bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
            else -> String.format(Locale.US, "%.1f МБ", bytes / (1024.0 * 1024.0))
        }
    }
}
