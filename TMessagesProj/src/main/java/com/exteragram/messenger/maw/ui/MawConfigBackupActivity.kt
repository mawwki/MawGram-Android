package com.exteragram.messenger.maw.ui

import com.exteragram.messenger.maw.MawSetupLinks

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.exteragram.messenger.maw.MawBassSounds
import com.exteragram.messenger.maw.MawConfig
import com.exteragram.messenger.maw.MawConfigBackup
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
    private data class BackupRow(val file: File, val time: String, val size: String)
    private var generation = 0L
    private var loading = false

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
            MawSettingsUi.Action(R.drawable.maw_ic_save, "Сохранить конфиг сейчас", "backup/save") {
                backupTask({ MawConfig.saveBlocking() }) { ok ->
                    Toast.makeText(context, if (ok == true) "Конфиг записан в mawgram_config.json" else "Не удалось записать конфиг", Toast.LENGTH_SHORT).show()
                }
            },
            MawSettingsUi.Action(R.drawable.maw_ic_archive, "Создать резервную копию", "backup/create") {
                backupTask({ MawConfigBackup.createBackup() }) { file ->
                    if (file != null) {
                        Toast.makeText(context, "Копия создана: ${file.name}", Toast.LENGTH_LONG).show()
                        refreshHistory()
                    } else {
                        Toast.makeText(context, "Не удалось создать копию", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            MawSettingsUi.Action(R.drawable.maw_ic_share_2, "Поделиться файлом конфига", "backup/share") {
                backupTask({ MawConfigBackup.prepareShare() }) { file ->
                    if (file == null || parentActivity?.let { MawConfigBackup.shareBackup(it, file) } != true) {
                        Toast.makeText(context, "Не удалось подготовить файл", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            MawSettingsUi.Action(R.drawable.maw_ic_folder_open, "Импортировать из файла", "backup/file") { pickImportFile() },
            MawSettingsUi.Action(R.drawable.maw_ic_clipboard_paste, "Импортировать из буфера обмена", "backup/clipboard") { importFromClipboard(context) }
        ))

        addSectionTitle(col, "Резервные копии")
        listContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        MawSetupLinks.bind(listContainer, "backup/history")
        col.addView(listContainer, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        fragmentView = rootFrame
        refreshHistory()
        MawSetupLinks.locate(this, rootFrame)
        return rootFrame
    }

    override fun onResume() {
        super.onResume()
        if (::listContainer.isInitialized && !loading) refreshHistory()
    }

    private fun refreshHistory() {
        loading = true
        val request = ++generation
        backupTask({
            MawConfigBackup.listBackups().map { BackupRow(it, formatTime(it), formatSize(it.length())) }
        }) { rows ->
            if (request != generation) return@backupTask
            loading = false
            if (rows == null) {
                statusView.text = "Не удалось прочитать список резервных копий"
                return@backupTask
            }
            val latestText = rows.firstOrNull()?.let { "последняя копия: ${it.time} (${it.size})" }
                ?: "резервных копий ещё нет"
            statusView.text = "Живой конфиг: mawgram_config.json · сохраняется автоматически и при уходе в фон\n" +
                "Всего копий: ${rows.size} · $latestText"
            refreshList(listContainer.context, rows)
        }
    }

    private fun refreshList(context: Context, backups: List<BackupRow>) {
        listContainer.removeAllViews()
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
        backups.forEach { row ->
            val tv = TextView(context).apply {
                text = "${row.time}  ·  ${row.size}\n${row.file.name}"
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
                setLineSpacing(dp(1f).toFloat(), 1.1f)
                setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
                background = MawGlassCards.groupedDrawable(MawGlassCards.POS_SINGLE)
                setOnClickListener {
                    MawBassSounds.play(MawBassSounds.Sound.CLICK)
                    showBackupActions(context, row)
                }
            }
            MawSetupLinks.bind(tv, "backup/history")
            MawSettingsUi.addCard(listContainer, tv)
        }
    }

    private fun showBackupActions(context: Context, row: BackupRow) {
        val file = row.file
        AlertDialog.Builder(context)
            .setTitle(file.name)
            .setMessage("${row.time} · ${row.size}\n\nВосстановить настройки из этой копии?")
            .setPositiveButton("Восстановить") { _, _ ->
                importBackup("Настройки восстановлены", "Не удалось восстановить копию") {
                    MawConfigBackup.prepareRestore(file)
                }
            }
            .setNeutralButton("Поделиться") { _, _ ->
                val act = parentActivity
                if (act == null || !MawConfigBackup.shareBackup(act, file)) {
                    Toast.makeText(context, "Не удалось поделиться файлом", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Удалить") { _, _ ->
                backupTask({ MawConfigBackup.deleteBackup(file) }) { ok ->
                    Toast.makeText(context, if (ok == true) "Копия удалена" else "Не удалось удалить копию", Toast.LENGTH_SHORT).show()
                    refreshHistory()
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
        if (requestCode != REQ_IMPORT_FILE || resultCode != android.app.Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val ctx = parentActivity?.applicationContext ?: return
        importBackup("Конфиг импортирован из файла", "Не удалось прочитать файл конфига") {
            MawConfigBackup.prepareFromUri(ctx, uri)
        }
    }

    private fun importFromClipboard(context: Context) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val item = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
            if (item == null) {
                Toast.makeText(context, "Буфер обмена пуст", Toast.LENGTH_SHORT).show()
                return
            }
            val app = context.applicationContext
            importBackup("Конфиг импортирован из буфера", "В буфере нет корректного конфига MawGram") {
                MawConfigBackup.prepareImport(item.coerceToText(app)?.toString().orEmpty())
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
