package id.clipmi.android.ui.sync

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.clipmi.android.data.nowMillis
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import id.clipmi.android.data.sync.FoundHub
import id.clipmi.android.data.sync.PairingCode
import id.clipmi.android.data.sync.SyncException
import io.github.alexzhirkevich.qrose.rememberQrCodePainter
import id.clipmi.android.data.sync.SyncReport
import id.clipmi.android.data.sync.SyncRole
import id.clipmi.android.data.sync.SyncSettings
import id.clipmi.android.ui.components.ClipMiCard
import id.clipmi.android.ui.components.ConfirmDialog
import id.clipmi.android.ui.components.Field
import id.clipmi.android.ui.components.GhostButton
import id.clipmi.android.ui.components.GroupDivider
import id.clipmi.android.ui.components.LocalNotifier
import id.clipmi.android.ui.components.OptionList
import id.clipmi.android.ui.components.PrimaryButton
import id.clipmi.android.ui.components.ScreenGutter
import id.clipmi.android.ui.components.SecondaryButton
import id.clipmi.android.ui.components.SectionLabel
import id.clipmi.android.ui.components.SettingsGroup
import id.clipmi.android.ui.components.SettingsRow
import id.clipmi.android.ui.components.SubScreenHeader
import id.clipmi.android.ui.theme.ClipMi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Penghubung layar Sinkron perangkat dengan platform (server perangkat utama, kirim permintaan pengikut). */
interface DeviceSyncController {
    val settings: SyncSettings

    /** Perangkat ini bisa menjadi perangkat utama (menjalankan server sinkron). */
    val canHost: Boolean

    /** Perangkat ini bisa ikut perangkat utama. */
    val canFollow: Boolean

    /** Alamat perangkat ini di jaringan (host:port), untuk diketik di perangkat pengikut. */
    fun hubAddresses(): List<String>
    fun becomeHub()
    fun startPairing(): String
    fun stopPairing()
    suspend fun pair(address: String, code: String)
    suspend fun syncNow(): SyncReport
    fun leave()

    /** Pengikut: isi QR baru untuk dipindai perangkat utama. */
    fun startQr(): String = throw SyncException("Perangkat ini belum bisa ikut perangkat lain.")

    /** Pengikut: perangkat utama ClipMI di jaringan yang sama dengan perangkat ini. */
    suspend fun findHubs(): List<FoundHub> = emptyList()

    /** Pengikut: tersambung bila QR sudah dipindai di perangkat utama [address] (false = belum). */
    suspend fun pairWithQr(address: String): Boolean = false

    /** Perangkat utama: QR dari perangkat lain dipindai; pesan galat atau null bila diterima. */
    fun acceptQr(text: String): String? = "Perangkat ini bukan perangkat utama."
}

/** Pengaturan › Sinkron perangkat (sama di Android, iPhone, dan desktop). Lihat docs/rancangan-sinkron.md. */
@Composable
fun DeviceSyncScreen(
    controller: DeviceSyncController,
    onBack: () -> Unit,
    /** Pemindai QR kamera (perangkat utama di HP); null = tidak ada kamera. */
    scanner: (@Composable (onResult: (String) -> Unit, onClose: () -> Unit) -> Unit)? = null,
) {
    val c = ClipMi.colors
    val scope = rememberCoroutineScope()
    val notifier = LocalNotifier.current
    val settings = controller.settings
    // Pengaturan disimpan di luar Compose: [version] memaksa baca ulang setelah berubah.
    var version by remember { mutableIntStateOf(0) }
    var choosing by remember { mutableStateOf<SyncRole?>(null) }
    var confirm by remember { mutableStateOf<SyncRole?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    val role = remember(version) { settings.role }
    val shown = choosing ?: role
    var scanning by remember { mutableStateOf(false) }

    if (scanning && scanner != null) {
        scanner({ text ->
            scanning = false
            val problem = controller.acceptQr(text)
            notifier.show(problem ?: "QR terbaca. Perangkat itu tersambung dalam beberapa detik.")
            version++
        }, { scanning = false })
        return
    }

    // Pengikut yang baru dipasangkan lewat QR: sinkron pertama, lalu tampilkan statusnya.
    val afterPaired: () -> Unit = {
        scope.launch {
            busy = "Sinkron pertama…"
            runCatching { controller.syncNow() }
                .onSuccess { notifier.show("Terpasang. " + it.summary()) }
                .onFailure { notifier.show("Terpasang, tetapi sinkron pertama gagal: ${it.message}") }
            busy = null
            choosing = null
            version++
        }
    }

    LaunchedEffect(Unit) {
        // Status "terakhir sinkron" dan daftar pengikut ikut diperbarui selama layar terbuka.
        while (true) {
            delay(5_000)
            version++
        }
    }

    confirm?.let { target ->
        ConfirmDialog(
            title = when (target) {
                SyncRole.Hub -> "Jadikan perangkat utama?"
                else -> "Putuskan sinkron?"
            },
            body = when (target) {
                SyncRole.Hub -> if (role == SyncRole.Hub) "Kunci grup baru dibuat. Semua perangkat yang sudah terpasang harus dipasangkan ulang." else
                    "Perangkat ini memegang data induk. Perangkat lain (laptop, HP kedua) dipasangkan ke sini dengan kode."
                else -> "Perangkat ini kembali Mandiri. Project dan klip yang sudah ada tetap tersimpan di sini; perubahan berikutnya tidak lagi disinkronkan."
            },
            confirmLabel = if (target == SyncRole.Hub) "Jadikan utama" else "Putuskan",
            danger = target != SyncRole.Hub,
            onConfirm = {
                confirm = null
                if (target == SyncRole.Hub) controller.becomeHub() else controller.leave()
                choosing = null
                version++
            },
            onDismiss = { confirm = null },
        )
    }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        SubScreenHeader("Sinkron perangkat", onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = ScreenGutter, end = ScreenGutter, top = 8.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "Samakan project milikmu di HP, laptop, dan perangkat lain lewat Wi-Fi atau hotspot yang sama. Tanpa server dan tanpa akun; video sumber tidak ikut (unduh ulang sendiri di tiap perangkat).",
                style = MaterialTheme.typography.bodySmall, color = c.textMuted,
            )

            val roles = buildList {
                add(SyncRole.Standalone)
                if (controller.canHost || role == SyncRole.Hub) add(SyncRole.Hub)
                if (controller.canFollow || role == SyncRole.Follower) add(SyncRole.Follower)
            }
            OptionList("Peran perangkat ini", roles, shown, label = { it.label() }) { target ->
                when {
                    target == role -> choosing = null
                    target == SyncRole.Hub -> confirm = SyncRole.Hub
                    target == SyncRole.Standalone -> if (role == SyncRole.Standalone) choosing = null else confirm = SyncRole.Standalone
                    else -> choosing = SyncRole.Follower
                }
            }

            when {
                role == SyncRole.Hub && shown == SyncRole.Hub -> HubSection(controller, version, onScan = if (scanner != null) ({ scanning = true }) else null, onRegenerate = { confirm = SyncRole.Hub })
                role == SyncRole.Follower && shown == SyncRole.Follower -> FollowerSection(controller, version, busy, onSync = {
                    if (busy == null) scope.launch {
                        busy = "Menyinkronkan…"
                        runCatching { controller.syncNow() }
                            .onSuccess { notifier.show(it.summary()) }
                            .onFailure { notifier.show(it.message ?: "Sinkron gagal.") }
                        busy = null
                        version++
                    }
                }, onLeave = { confirm = SyncRole.Standalone }, onAddress = { controller.settings.setHubAddress(it); version++ })
                shown == SyncRole.Follower && busy == null -> QrPairSection(controller, onPaired = { afterPaired() }, manual = { busy2 -> PairForm(busy2) { address, code ->
                    scope.launch {
                        busy = "Memasangkan…"
                        runCatching {
                            controller.pair(address, code)
                            busy = "Sinkron pertama…"
                            controller.syncNow()
                        }
                            .onSuccess { notifier.show("Terpasang. " + it.summary()) }
                            .onFailure { notifier.show(it.message ?: "Gagal memasangkan.") }
                        busy = null
                        choosing = null
                        version++
                    }
                } })
                shown == SyncRole.Follower -> ClipMiCard { Text(busy ?: "", style = MaterialTheme.typography.bodyMedium, color = c.accent) }
                else -> Unit
            }
        }
    }
}

@Composable
private fun HubSection(controller: DeviceSyncController, version: Int, onScan: (() -> Unit)?, onRegenerate: () -> Unit) {
    val c = ClipMi.colors
    var code by remember { mutableStateOf(controller.startPairing()) }
    var issuedAt by remember { mutableStateOf(nowMillis()) }
    LaunchedEffect(Unit) {
        // Kode berlaku 10 menit; diperbarui otomatis selama layar terbuka.
        while (true) {
            delay(9 * 60_000L)
            code = controller.startPairing()
            issuedAt = nowMillis()
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { controller.stopPairing() } }
    val addresses = remember(version) { controller.hubAddresses() }
    val peers = remember(version) { controller.settings.peers() }

    var manual by remember { mutableStateOf(onScan == null) }
    SectionLabel("Pasangkan perangkat lain")
    if (onScan != null) {
        ClipMiCard(spacing = 12.dp) {
            Text(
                "Di laptop/HP lain buka Pengaturan › Sinkron perangkat › Ikut perangkat utama. QR tampil di sana; pindai dari HP ini (seperti WhatsApp Web).",
                style = MaterialTheme.typography.bodySmall, color = c.textMuted,
            )
            PrimaryButton("Pindai QR", onClick = onScan, modifier = Modifier.fillMaxWidth())
            if (addresses.isEmpty()) Text("HP ini belum tersambung ke Wi-Fi atau hotspot.", style = MaterialTheme.typography.bodySmall, color = c.warn)
        }
        if (!manual) GhostButton("Pakai alamat dan kode", onClick = { manual = true })
    }
    if (manual) ClipMiCard(spacing = 12.dp) {
        Text("Di laptop/HP lain: Pengaturan › Sinkron perangkat › Ikut perangkat utama › Isi alamat dan kode, lalu isi:", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Alamat", style = MaterialTheme.typography.labelMedium, color = c.textMuted)
            if (addresses.isEmpty()) {
                Text("Belum tersambung ke Wi-Fi atau hotspot.", style = MaterialTheme.typography.bodyMedium, color = c.warn)
            } else {
                addresses.forEach { Text(it, style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold), color = c.text) }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Kode pemasangan", style = MaterialTheme.typography.labelMedium, color = c.textMuted)
            Text(PairingCode.format(code), style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.ExtraBold, fontSize = 30.sp, letterSpacing = 2.sp), color = c.accent)
            Text("Sekali pakai, berlaku selama layar ini terbuka.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        }
        Text(
            "Biarkan ClipMI terbuka di perangkat ini saat perangkat lain menyinkronkan. Laptop yang memakai hotspot HP ini juga bisa.",
            style = MaterialTheme.typography.bodySmall, color = c.textMuted,
        )
    }

    SettingsGroup("Perangkat terpasang") {
        if (peers.isEmpty()) {
            SettingsRow("Belum ada", "Pasangkan dengan alamat dan kode di atas")
        } else {
            peers.forEachIndexed { i, peer ->
                if (i > 0) GroupDivider()
                var revoke by remember { mutableStateOf(false) }
                if (revoke) ConfirmDialog(
                    "Cabut ${peer.name}?", "Perangkat itu tidak bisa sinkron lagi sampai dipasangkan ulang. Datanya di sana tetap ada.", "Cabut",
                    onConfirm = { revoke = false; controller.settings.removePeer(peer.device) }, onDismiss = { revoke = false }, danger = true,
                )
                SettingsRow(peer.name, peer.lastSeen?.let { "Sinkron ${relativeTime(it)}" } ?: "Belum pernah sinkron", trailing = {
                    GhostButton("Cabut", onClick = { revoke = true }, danger = true)
                })
            }
        }
    }
    GhostButton("Buat kunci grup baru", onClick = onRegenerate)
}

@Composable
private fun FollowerSection(controller: DeviceSyncController, version: Int, busy: String?, onSync: () -> Unit, onLeave: () -> Unit, onAddress: (String) -> Unit) {
    val c = ClipMi.colors
    val settings = controller.settings
    val name = remember(version) { settings.hubName ?: "Perangkat utama" }
    val address = remember(version) { settings.hubAddress.orEmpty() }
    val last = remember(version) { settings.lastSync }
    val error = remember(version) { settings.lastError }
    var editing by remember { mutableStateOf(false) }
    var draft by remember(address) { mutableStateOf(address) }

    ClipMiCard(spacing = 10.dp) {
        Text(name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = c.text)
        Text(address, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = c.textMuted)
        Text(
            busy ?: last?.let { "Tersinkron ${relativeTime(it)}" } ?: "Belum pernah sinkron",
            style = MaterialTheme.typography.bodyMedium, color = if (busy != null) c.accent else c.textBody,
        )
        if (error != null && busy == null) Text(error, style = MaterialTheme.typography.bodySmall, color = c.warn)
        PrimaryButton(if (busy != null) "Menyinkronkan…" else "Sinkronkan sekarang", onClick = onSync, enabled = busy == null, modifier = Modifier.fillMaxWidth())
        Text("Sinkron otomatis saat ClipMI dibuka dan tiap beberapa menit selama perangkat utama terlihat di jaringan.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
    }
    if (editing) {
        Field(draft, { draft = it }, label = "Alamat perangkat utama", placeholder = "192.168.43.1:47800", singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Batal", onClick = { editing = false; draft = address }, modifier = Modifier.weight(1f))
            PrimaryButton("Simpan", onClick = { onAddress(draft.trim()); editing = false }, enabled = draft.isNotBlank(), modifier = Modifier.weight(1f))
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("Ubah alamat", onClick = { editing = true })
            GhostButton("Putuskan sinkron", onClick = onLeave, danger = true)
        }
    }
}

@Composable
private fun QrPairSection(controller: DeviceSyncController, onPaired: () -> Unit, manual: @Composable (String?) -> Unit) {
    val c = ClipMi.colors
    var showManual by remember { mutableStateOf(false) }
    if (showManual) {
        manual(null)
        GhostButton("Kembali ke QR", onClick = { showManual = false })
        return
    }
    val qr = remember { runCatching { controller.startQr() }.getOrNull() }
    var status by remember { mutableStateOf("Mencari perangkat utama di jaringan ini…") }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(qr) {
        if (qr == null) return@LaunchedEffect
        var hubs = emptyList<FoundHub>()
        var scannedAt = 0L
        while (true) {
            if (hubs.isEmpty() && nowMillis() - scannedAt > 6_000 || nowMillis() - scannedAt > 30_000) {
                hubs = runCatching { controller.findHubs() }.getOrDefault(emptyList())
                scannedAt = nowMillis()
                status = hubs.firstOrNull()?.let { "Ditemukan ${it.name}. Di HP itu: Pengaturan › Sinkron perangkat › Pindai QR, lalu arahkan kamera ke QR ini." }
                    ?: "Belum menemukan perangkat utama. Pastikan HP satu Wi-Fi/hotspot dengan perangkat ini, dan ClipMI di HP terbuka sebagai Perangkat utama."
            }
            for (hub in hubs) {
                val paired = try {
                    controller.pairWithQr(hub.address)
                } catch (e: Exception) {
                    problem = e.message
                    false
                }
                if (paired) {
                    onPaired()
                    return@LaunchedEffect
                }
            }
            delay(2_000)
        }
    }
    ClipMiCard(spacing = 12.dp) {
        Text("Pindai QR ini dari HP utama", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = c.text)
        if (qr != null) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                // Latar putih selalu (juga di tema gelap) supaya kamera mudah membaca.
                Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Color.White).padding(14.dp)) {
                    Image(rememberQrCodePainter(qr), contentDescription = "QR sinkron perangkat", modifier = Modifier.size(220.dp))
                }
            }
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = c.textBody)
        problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.warn) }
        Text("Project yang sudah ada di perangkat ini ikut digabung ke perangkat utama.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
    }
    GhostButton("Isi alamat dan kode manual", onClick = { showManual = true })
}

@Composable
private fun PairForm(busy: String?, onPair: (String, String) -> Unit) {
    val c = ClipMi.colors
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    ClipMiCard(spacing = 12.dp) {
        Text("Di perangkat utama (biasanya HP): Pengaturan › Sinkron perangkat › Perangkat utama. Ketik alamat dan kode yang tampil di sana.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        Field(address, { address = it }, label = "Alamat", placeholder = "192.168.43.1:47800", singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        Field(code, { code = it }, label = "Kode pemasangan", placeholder = "ABCD-EFGH", singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
        Text("Project yang sudah ada di perangkat ini ikut digabung ke perangkat utama.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        PrimaryButton(
            busy ?: "Pasangkan",
            onClick = { onPair(address.trim(), code) },
            enabled = busy == null && address.isNotBlank() && PairingCode.normalize(code).length == 8,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun SyncRole.label() = when (this) {
    SyncRole.Standalone -> "Mandiri"
    SyncRole.Hub -> "Perangkat utama"
    SyncRole.Follower -> "Ikut perangkat utama"
}

private fun SyncReport.summary(): String {
    val parts = buildList {
        if (sent > 0) add("$sent perubahan terkirim")
        if (received > 0) add("$received perubahan diterima")
        if (files > 0) add("$files berkas")
    }
    val base = if (parts.isEmpty()) "Sudah sama, tidak ada perubahan." else parts.joinToString(", ").replaceFirstChar { it.uppercase() } + "."
    val clock = if (kotlin.math.abs(clockSkewMs) > 2 * 60_000L) " Jam perangkat berselisih ${kotlin.math.abs(clockSkewMs) / 60_000} menit: nyalakan \"Atur waktu otomatis\"." else ""
    val issues = if (problems.isNotEmpty()) " ${problems.size} baris dilewati." else ""
    return base + clock + issues
}

/** "baru saja", "5 menit lalu", "3 jam lalu", "2 hari lalu". */
internal fun relativeTime(at: Long): String {
    val minutes = (nowMillis() - at) / 60_000
    return when {
        minutes < 1 -> "baru saja"
        minutes < 60 -> "$minutes menit lalu"
        minutes < 24 * 60 -> "${minutes / 60} jam lalu"
        else -> "${minutes / (24 * 60)} hari lalu"
    }
}
