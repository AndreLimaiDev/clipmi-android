package id.clipmi.ios

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import java.util.Timer
import java.util.TimerTask

/**
 * Pengingat jadwal di desktop: notifikasi sistem (Windows: notifikasi di pojok layar; Mac: Pusat Notifikasi) lewat ikon
 * di system tray, selama ClipMI terbuka. Mengetuk notifikasi membuka jadwalnya, seperti di HP.
 */
object DesktopReminders {
    private data class Reminder(val id: String, val at: Long, val title: String, val body: String)

    private val timer = Timer("clipmi-reminders", true)
    private var tasks = emptyList<TimerTask>()
    private val shown = mutableSetOf<Pair<String, Long>>()
    private var lastShown: String? = null
    private var tapListener: ResultListener? = null
    private var pendingTap: String? = null

    /** Pengingat yang terlambat paling lama selama ini tetap ditampilkan (misalnya aplikasi baru dibuka). */
    private const val LATE_MS = 10 * 60_000L

    val supported: Boolean get() = runCatching { SystemTray.isSupported() }.getOrDefault(false)

    private val tray: TrayIcon? by lazy {
        if (!supported) return@lazy null
        runCatching {
            TrayIcon(icon(), "ClipMI").apply {
                isImageAutoSize = true
                // Klik pada notifikasi (atau ikon tray) membuka jadwal yang terakhir diingatkan.
                addActionListener { lastShown?.let(::tapped) }
                SystemTray.getSystemTray().add(this)
            }
        }.getOrNull()
    }

    @Synchronized
    fun schedule(json: String) {
        val reminders = runCatching {
            Json.parseToJsonElement(json).jsonArray.mapNotNull { element ->
                val o = element.jsonObject
                val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val at = o["at"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                Reminder(id, at, o["title"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["body"]?.jsonPrimitive?.contentOrNull.orEmpty())
            }
        }.getOrDefault(emptyList())
        tasks.forEach { it.cancel() }
        timer.purge()
        val now = System.currentTimeMillis()
        tasks = reminders.filter { it.at > now - LATE_MS && (it.id to it.at) !in shown }.map { reminder ->
            object : TimerTask() {
                override fun run() = show(reminder)
            }.also { timer.schedule(it, maxOf(0L, reminder.at - now)) }
        }
    }

    @Synchronized
    private fun show(reminder: Reminder) {
        if (!shown.add(reminder.id to reminder.at)) return
        val icon = tray ?: return
        lastShown = reminder.id
        icon.displayMessage(reminder.title.ifBlank { "ClipMI" }, reminder.body, TrayIcon.MessageType.INFO)
    }

    private fun tapped(id: String) = DesktopMediaEngine.onMain {
        val listener = tapListener
        if (listener != null) listener.finished(id) else pendingTap = id
    }

    fun onTapped(listener: ResultListener) {
        tapListener = listener
        pendingTap?.let { id -> pendingTap = null; DesktopMediaEngine.onMain { listener.finished(id) } }
    }

    /** Ikon tray sederhana: kotak membulat warna aksen ClipMI dengan huruf C. */
    private fun icon(): BufferedImage {
        val size = 64
        return BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).apply {
            val g = createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.color = Color(0x1F, 0x8A, 0x5B)
            g.fillRoundRect(0, 0, size, size, 20, 20)
            g.color = Color.WHITE
            g.font = Font(Font.SANS_SERIF, Font.BOLD, 42)
            val metrics = g.fontMetrics
            g.drawString("C", (size - metrics.stringWidth("C")) / 2, (size - metrics.height) / 2 + metrics.ascent)
            g.dispose()
        }
    }
}
