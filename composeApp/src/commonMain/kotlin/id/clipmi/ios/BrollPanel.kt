package id.clipmi.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.clipmi.android.ui.components.ActionChip
import id.clipmi.android.ui.components.ChipRow
import id.clipmi.android.ui.components.ClipMiSheet
import id.clipmi.android.ui.components.Field
import id.clipmi.android.ui.components.FilterPill
import id.clipmi.android.ui.components.GhostButton
import id.clipmi.android.ui.components.PrimaryButton
import id.clipmi.android.ui.components.SearchField
import id.clipmi.android.ui.theme.ClipMi
import id.clipmi.android.ui.theme.ClipMiIcons
import id.clipmi.core.broll.AyahCard
import id.clipmi.core.broll.AyahRef
import id.clipmi.core.broll.BrollPlan
import id.clipmi.core.broll.BrollScene
import id.clipmi.core.broll.BrollSchedule
import id.clipmi.core.broll.BrollSettings
import id.clipmi.core.broll.QuranText
import id.clipmi.core.broll.Surahs
import id.clipmi.core.render.ClipCuts
import id.clipmi.core.render.ClipSpec
import id.clipmi.core.transcript.Timecode
import kotlin.math.abs
import kotlin.math.roundToInt

/** Lama bawaan adegan baru (detik), dimulai dari posisi putar. */
private const val NEW_SCENE_SECONDS = 6.0

/** Jarak terjauh ke awal/akhir kata untuk dipaskan (detik). */
private const val SNAP_SECONDS = 1.5

/**
 * Panel B-roll iPhone/iPad/desktop, padanan `BrollPanel` Android (Tahap 1: kartu ayat manual). Tema dan cakupan klip
 * ini, daftar adegan urut waktu (ketuk = pilih dan lompat ke awalnya), aksi adegan terpilih, dan tambah kartu ayat.
 * Semua perubahan masuk riwayat urungkan.
 */
@Composable
internal fun BrollPanel(state: EditorState, position: Double, seek: (Double) -> Unit) {
    val c = ClipMi.colors
    val plan = BrollPlan.parse(state.snapshot.broll)
    val spec = state.spec()
    val quran = state.quran
    var selected by remember(state.entity.id) { mutableStateOf<Int?>(null) }
    // null = tertutup; -1 = adegan baru; selain itu indeks adegan yang diganti ayatnya.
    var picking by remember { mutableStateOf<Int?>(null) }
    if (selected != null && selected !in plan.scenes.indices) selected = null

    fun update(change: (BrollPlan) -> BrollPlan?): Boolean =
        state.apply { s -> change(BrollPlan.parse(s.broll))?.let { s.copy(broll = BrollPlan.encode(it)) } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PanelTitle("B-roll", if (plan.scenes.isEmpty()) "Belum ada adegan" else "${plan.scenes.size} adegan")
            if (quran == null) {
                Text("Data ayat tidak bisa dibaca. Pasang ulang aplikasi.", style = MaterialTheme.typography.bodySmall, color = c.warn)
            }
            val cover = coverage(spec, plan, quran)
            if (cover > BrollSettings.MAX_COVER) {
                Text(
                    "B-roll menutup ${(cover * 100).roundToInt()}% klip (saran paling banyak ${(BrollSettings.MAX_COVER * 100).roundToInt()}%). " +
                        "Penonton perlu melihat penceramah.",
                    style = MaterialTheme.typography.bodySmall, color = c.warn,
                )
            }
        }

        Text("Tema klip ini", style = MaterialTheme.typography.labelMedium, color = c.textBody, modifier = Modifier.padding(horizontal = 16.dp))
        ChipRow(gutter = 16.dp) {
            FilterPill("Ikut pengaturan", plan.theme == null, { update { it.copy(theme = null) } }, height = 34.dp)
            BrollSettings.THEME_LABELS.forEach { (value, label) -> FilterPill(label, plan.theme == value, { update { it.copy(theme = value) } }, height = 34.dp) }
        }
        Text("Cakupan", style = MaterialTheme.typography.labelMedium, color = c.textBody, modifier = Modifier.padding(horizontal = 16.dp))
        ChipRow(gutter = 16.dp) {
            FilterPill("Ikut pengaturan", plan.coverage == null, { update { it.copy(coverage = null) } }, height = 34.dp)
            BrollSettings.COVERAGE_LABELS.forEach { (value, label) -> FilterPill(label, plan.coverage == value, { update { it.copy(coverage = value) } }, height = 34.dp) }
        }

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            plan.scenes.forEachIndexed { i, scene ->
                SceneRow(
                    scene = scene,
                    spec = spec,
                    shown = BrollSchedule.timed(spec, BrollPlan(scenes = listOf(scene)), quran).isNotEmpty(),
                    selected = selected == i,
                    onClick = {
                        selected = i
                        seek(scene.start + 0.05)
                    },
                )
                if (selected == i) {
                    ChipRow(gutter = 0.dp) {
                        ActionChip("Mulai di sini", onClick = {
                            val t = snap(state, position, end = false)
                            update { p -> p.withScene(i) { s -> if (s.end - t < BrollSchedule.MIN_SCENE) null else s.copy(start = t) } }
                        })
                        ActionChip("Selesai di sini", onClick = {
                            val t = snap(state, position, end = true)
                            update { p -> p.withScene(i) { s -> if (t - s.start < BrollSchedule.MIN_SCENE) null else s.copy(end = t) } }
                        })
                        ActionChip("Ganti ayat", onClick = { picking = i })
                        ActionChip("Hapus", icon = ClipMiIcons.Trash, onClick = {
                            update { p -> p.copy(scenes = p.scenes.filterIndexed { j, _ -> j != i }) }
                            selected = null
                        })
                    }
                }
            }
            ActionChip("Tambah kartu ayat", icon = ClipMiIcons.Plus, primary = true, enabled = quran != null, onClick = { picking = -1 })
            Text(
                "Kartu mulai di posisi video sekarang selama ${NEW_SCENE_SECONDS.roundToInt()} detik. Pilih adegan untuk menggeser awal dan akhirnya.",
                style = MaterialTheme.typography.bodySmall, color = c.textMuted,
            )
        }
    }

    val index = picking
    if (index != null && quran != null) {
        val current = plan.scenes.getOrNull(index)?.let { AyahRef.parse(it.ref) }
        AyahSheet(
            quran = quran,
            fontsDir = state.renderer.fontsDir,
            initial = current,
            onDismiss = { picking = null },
            onSave = { ref ->
                picking = null
                if (index >= 0) {
                    update { p -> p.withScene(index) { it.copy(ref = ref.toString()) } }
                } else {
                    val clip = state.snapshot.clip
                    val start = snap(state, position, end = false).coerceIn(clip.startTime, clip.endTime)
                    val end = minOf(start + NEW_SCENE_SECONDS, clip.endTime)
                    val scene = BrollScene(BrollScene.AYAH, round(start), round(end), ref.toString())
                    if (end - start >= BrollSchedule.MIN_SCENE && update { p -> p.copy(scenes = p.scenes + scene).sorted() }) {
                        selected = BrollPlan.parse(state.snapshot.broll).scenes.indexOf(scene).takeIf { it >= 0 }
                    }
                }
            },
        )
    }
}

/** Mengganti adegan ke-[index]; null dari [change] = perubahan ditolak. Hasil diurutkan lagi menurut waktu. */
private fun BrollPlan.withScene(index: Int, change: (BrollScene) -> BrollScene?): BrollPlan? {
    val scene = scenes.getOrNull(index) ?: return null
    val next = change(scene) ?: return null
    return copy(scenes = scenes.toMutableList().also { it[index] = next }).sorted()
}

private fun round(t: Double) = (t * 100).roundToInt() / 100.0

/** Posisi putar dipaskan ke awal (atau akhir) kata terdekat di dalam klip, bila cukup dekat. */
private fun snap(state: EditorState, t: Double, end: Boolean): Double {
    val clip = state.snapshot.clip
    val inside = t.coerceIn(clip.startTime, clip.endTime)
    val best = state.segments.asSequence()
        .filter { it.end >= clip.startTime && it.start <= clip.endTime }
        .flatMap { it.words.orEmpty() }
        .map { if (end) it.end else it.start }
        .filter { it in clip.startTime..clip.endTime }
        .minByOrNull { abs(it - inside) }
    return round(if (best != null && abs(best - inside) <= SNAP_SECONDS) best else inside)
}

/** Bagian klip hasil yang tertutup B-roll (0–1). */
private fun coverage(spec: ClipSpec, plan: BrollPlan, quran: QuranText?): Double {
    val length = spec.outputDuration()
    if (length <= 0) return 0.0
    return BrollSchedule.timed(spec, plan, quran).sumOf { it.end - it.start } / length
}

@Composable
private fun SceneRow(scene: BrollScene, spec: ClipSpec, shown: Boolean, selected: Boolean, onClick: () -> Unit) {
    val c = ClipMi.colors
    val cuts = spec.cutRanges()
    fun out(t: Double) = ClipCuts.map(cuts, spec.startTime, t.coerceIn(spec.startTime, spec.endTime))
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(EDITOR_CARD)
            .then(if (selected) Modifier.border(1.5.dp, c.accent, shape) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                AyahRef.parse(scene.ref)?.label() ?: "Kartu ayat",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = c.text,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (shown) "${Timecode.format(out(scene.start))}–${Timecode.format(out(scene.end))} · ${(out(scene.end) - out(scene.start)).roundToInt()} dtk"
                else "Tidak tampil: di luar klip atau di bagian yang dibuang",
                style = MaterialTheme.typography.bodySmall, color = if (shown) c.textMuted else c.warn,
            )
        }
    }
}

/**
 * Memilih ayat: cari surah (nama atau nomor), isi ayat awal dan akhir, lihat teks Arab dan terjemahannya. Rujukan
 * yang tidak ada atau terlalu panjang untuk satu kartu tidak bisa disimpan.
 */
@Composable
private fun AyahSheet(quran: QuranText, fontsDir: String, initial: AyahRef?, onDismiss: () -> Unit, onSave: (AyahRef) -> Unit) {
    val c = ClipMi.colors
    var surah by remember { mutableStateOf(initial?.surah) }
    var query by remember { mutableStateOf("") }
    var from by remember { mutableStateOf(initial?.from?.toString() ?: "1") }
    var to by remember { mutableStateOf(initial?.takeIf { it.to != it.from }?.to?.toString() ?: "") }
    // Font Arab bawaan render (ikut folder font gabungan), dibaca sebagai bytes supaya sama di iOS dan desktop.
    val arabicFont = remember(fontsDir) {
        runCatching { FontFamily(Font("amiri-quran", readBytes("$fontsDir/AmiriQuran.ttf") ?: error("font"))) }.getOrNull()
    }

    ClipMiSheet(onDismiss, title = if (initial == null) "Tambah kartu ayat" else "Ganti ayat", subtitle = "Teks Al-Qur'an dan terjemahan Kemenag (Tanzil)") {
        val chosen = surah
        if (chosen == null) {
            SearchField(query, { query = it }, placeholder = "Cari surah: nama atau nomor", onClear = { query = "" })
            val results = Surahs.search(query)
            if (results.isEmpty()) Text("Surah tidak ditemukan.", style = MaterialTheme.typography.bodyMedium, color = c.textMuted)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                results.forEach { n ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { surah = n; from = "1"; to = "" }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("$n", style = MaterialTheme.typography.labelMedium, color = c.textMuted, modifier = Modifier.padding(end = 12.dp))
                        Text(Surahs.name(n), style = MaterialTheme.typography.bodyLarge, color = c.text, modifier = Modifier.weight(1f))
                        Text("${quran.ayahCount(n)} ayat", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${Surahs.name(chosen)} [$chosen]", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = c.text)
                    Text("${quran.ayahCount(chosen)} ayat", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
                }
                ActionChip("Ganti surah", onClick = { surah = null; query = "" })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val number = KeyboardOptions(keyboardType = KeyboardType.Number)
                Field(from, { from = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f), label = "Ayat", singleLine = true, keyboardOptions = number)
                Field(to, { to = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f), label = "Sampai ayat", placeholder = "opsional", singleLine = true, keyboardOptions = number)
            }
            val start = from.toIntOrNull()
            val ref = start?.let { AyahRef(chosen, it, to.toIntOrNull() ?: it) }
            val error = when {
                ref == null -> "Isi nomor ayat."
                !quran.isValid(ref) -> "Surah ini punya ${quran.ayahCount(chosen)} ayat; periksa nomornya."
                AyahCard.tooLong(ref, quran) -> "Terlalu panjang untuk satu kartu. Pilih lebih sedikit ayat."
                else -> null
            }
            if (error != null) {
                Text(error, style = MaterialTheme.typography.bodySmall, color = c.warn)
            } else if (ref != null) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.panel).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        AyahCard.arabic(ref, quran),
                        style = TextStyle(fontFamily = arabicFont ?: FontFamily.Serif, fontSize = 22.sp, lineHeight = 40.sp, textDirection = TextDirection.Rtl),
                        color = c.text, textAlign = TextAlign.Start, modifier = Modifier.fillMaxWidth(),
                    )
                    Text(AyahCard.translation(ref, quran), style = MaterialTheme.typography.bodyMedium, color = c.textBody)
                    Text(ref.label(), style = MaterialTheme.typography.labelMedium, color = c.textMuted)
                }
            }
            PrimaryButton("Simpan", modifier = Modifier.fillMaxWidth(), enabled = error == null, onClick = { ref?.let(onSave) })
        }
        GhostButton("Batal", onDismiss)
    }
}
