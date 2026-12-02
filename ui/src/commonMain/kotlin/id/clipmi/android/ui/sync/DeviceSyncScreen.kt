package id.clipmi.android.ui.sync

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.clipmi.android.data.nowMillis
import id.clipmi.android.data.sync.DeviceSyncService
import id.clipmi.android.data.sync.FoundHub
import id.clipmi.android.data.sync.PairingCode
import id.clipmi.android.data.sync.SyncReport
import id.clipmi.android.data.sync.SyncRole
import id.clipmi.android.ui.components.ClipMiCard
import id.clipmi.android.ui.components.ConfirmDialog
import id.clipmi.android.ui.components.Field
import id.clipmi.android.ui.components.GhostButton
import id.clipmi.android.ui.components.GroupDivider
import id.clipmi.android.ui.components.KeepScreenOn
import id.clipmi.android.ui.components.LocalNotifier
import id.clipmi.android.ui.components.OptionList
import id.clipmi.android.ui.components.PrimaryButton
import id.clipmi.android.ui.components.ScreenGutter
import id.clipmi.android.ui.components.SecondaryButton
import id.clipmi.android.ui.components.SectionLabel
import id.clipmi.android.ui.components.SettingsGroup
import id.clipmi.android.ui.components.SubScreenHeader
import id.clipmi.android.ui.theme.ClipMi
import io.github.alexzhirkevich.qrose.rememberQrCodePainter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pengaturan › Sinkron perangkat (sama di Android, iPhone/iPad, dan desktop). Lihat docs/rancangan-sinkron.md.
 * [scanner] = pemindai QR kamera (perangkat utama); null bila perangkat ini tidak memindai.
 */
@Composable
fun DeviceSyncScreen(
    service: DeviceSyncService,
    onBack: () -> Unit,
    scanner: (@Composable (onResult: (String) -> Unit, onClose: () -> Unit) -> Unit)? = null,
) {
    val c = ClipMi.colors
    val scope = rememberCoroutineScope()
    val notifier = LocalNotifier.current
    val settings = service.settings
    // Pengaturan disimpan di luar Compose: [version] memaksa baca ulang (juga tiap 3 detik untuk status perangkat).
    var version by remember { mutableIntStateOf(0) }
    var choosing by remember { mutableStateOf<SyncRole?>(null) }
    var confirm by remember { mutableStateOf<SyncRole?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val role = remember(version) { settings.role }
    val shown = choosing ?: role

    LaunchedEffect(Unit) {
        while (true) {
            delay(3_000)
            version++
        }
    }

    if (scanning && scanner != null) {
        scanner({ text ->
            scanning = false
            notifier.show(service.acceptQr(text) ?: "QR terbaca. Perangkat itu tersambung dalam beberapa detik.")
            version++
        }, { scanning = false })
        return
    }

    confirm?.let { target ->
        ConfirmDialog(
            title = if (target == SyncRole.Hub) "Jadikan perangkat utama?" else "Putuskan sinkron?",
            body = when {
                target == SyncRole.Hub && role == SyncRole.Hub -> "Kunci grup baru dibuat. Semua perangkat yang sudah terpasang harus dipasangkan ulang."
                target == SyncRole.Hub -> "Perangkat ini memegang data induk. Laptop dan perangkat lain dipasangkan ke sini dengan memindai QR di layarnya."
                else -> "Perangkat ini kembali Mandiri. Project dan klip yang sudah ada tetap tersimpan di sini; perubahan berikutnya tidak lagi disinkronkan."
            },
            confirmLabel = if (target == SyncRole.Hub) "Jadikan utama" else "Putuskan",
            danger = target != SyncRole.Hub,
            onConfirm = {
                confirm = null
                if (target == SyncRole.Hub) service.becomeHub() else service.leave()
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
                "Samakan project milikmu di HP, iPad, dan laptop lewat Wi-Fi atau hotspot yang sama. Tanpa server dan tanpa akun; video sumber tidak ikut (unduh ulang sendiri di tiap perangkat).",
                style = MaterialTheme.typography.bodySmall, color = c.textMuted,
            )

            val roles = buildList {
                add(SyncRole.Standalone)
                if (service.canHost || role == SyncRole.Hub) add(SyncRole.Hub)
                if (service.canFollow || role == SyncRole.Follower) add(SyncRole.Follower)
            }
            OptionList("Peran perangkat ini", roles, shown, label = { it.label() }) { target ->
                when {
                    target == role -> choosing = null
                    target == SyncRole.Hub -> confirm = SyncRole.Hub
                    target == SyncRole.Standalone -> if (role == SyncRole.Standalone) choosing = null else confirm = SyncRole.Standalone
                    else -> choosing = SyncRole.Follower
                }
            }
            if (!service.canHost && role != SyncRole.Hub) {
                Text("Perangkat utama hanya HP atau iPad (perlu kamera untuk memindai QR).", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
            }

            when {
                role == SyncRole.Hub && shown == SyncRole.Hub -> HubSection(service, version, onScan = if (scanner != null) ({ scanning = true }) else null, onRegenerate = { confirm = SyncRole.Hub })
                role == SyncRole.Follower && shown == SyncRole.Follower -> FollowerSection(
                    service, version,
                    onSync = {
                        scope.launch {
                            runCatching { service.syncNow() }
                                .onSuccess { notifier.show(it.summary()) }
                                .onFailure { notifier.show(it.message ?: "Sinkron gagal.") }
                            version++
                        }
                    },
                    onLeave = { confirm = SyncRole.Standalone },
                    onAddress = { service.settings.setHubAddress(it); version++ },
                )
                shown == SyncRole.Follower -> QrPairSection(service, onPaired = { choosing = null; version++ }, onManual = { address, code ->
                    service.pair(address, code)
                    choosing = null
                    version++
                })
                else -> Unit
            }
        }
    }
}

@Composable
private fun HubSection(service: DeviceSyncService, version: Int, onScan: (() -> Unit)?, onRegenerate: () -> Unit) {
    val c = ClipMi.colors
    // Perangkat utama melayani selama ClipMI terbuka: layar dijaga tetap menyala di halaman ini.
    KeepScreenOn()
    var manual by remember { mutableStateOf(onScan == null) }
    val addresses = remember(version) { service.hubAddresses() }
    val peers = remember(version) { service.settings.peers() }

    SectionLabel("Pasangkan perangkat lain")
    if (onScan != null) {
        ClipMiCard(spacing = 12.dp) {
            Text(
                "Di laptop/HP lain buka Pengaturan › Sinkron perangkat › Ikut perangkat utama. QR tampil di sana; pindai dari perangkat ini (seperti WhatsApp Web).",
                style = MaterialTheme.typography.bodySmall, color = c.textMuted,
            )
            PrimaryButton("Pindai QR", onClick = onScan, modifier = Modifier.fillMaxWidth())
            if (addresses.isEmpty()) Text("Perangkat ini belum tersambung ke Wi-Fi atau hotspot.", style = MaterialTheme.typography.bodySmall, color = c.warn)
        }
        if (!manual) GhostButton("Pakai alamat dan kode", onClick = { manual = true })
    }
    if (manual) ManualCode(service, addresses)

    SectionLabel("Perangkat terpasang")
    SettingsGroup(null) {
        if (peers.isEmpty()) {
            Column(Modifier.padding(16.dp)) {
                Text("Belum ada", style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text)
                Text("Pindai QR di layar laptop/HP lain untuk memasangkannya.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
            }
        } else {
            peers.forEachIndexed { i, peer ->
                if (i > 0) GroupDivider()
                var revoke by remember { mutableStateOf(false) }
                if (revoke) ConfirmDialog(
                    "Cabut ${peer.name}?", "Perangkat itu tidak bisa sinkron lagi sampai dipasangkan ulang. Datanya di sana tetap ada.", "Cabut",
                    onConfirm = { revoke = false; service.settings.removePeer(peer.device) }, onDismiss = { revoke = false }, danger = true,
                )
                val connected = service.isConnected(peer.device)
                PeerRow(
                    name = peer.name,
                    connected = connected,
                    detail = if (connected) "Terhubung · perubahan langsung terkirim" else peer.lastSeen?.let { "Tidak terhubung · sinkron ${relativeTime(it)}" } ?: "Tidak terhubung · belum pernah sinkron",
                    onRevoke = { revoke = true },
                )
            }
        }
    }
    Text(
        "Sinkron berjalan selama ClipMI terbuka di perangkat ini; layar dijaga menyala di halaman ini. Perubahan dari perangkat lain menunggu sampai ClipMI dibuka lagi.",
        style = MaterialTheme.typography.bodySmall, color = c.textMuted,
    )
    GhostButton("Buat kunci grup baru", onClick = onRegenerate)
}

/** Satu perangkat terpasang: titik hijau = tersambung sekarang, abu-abu = tidak. */
@Composable
private fun PeerRow(name: String, connected: Boolean, detail: String, onRevoke: () -> Unit) {
    val c = ClipMi.colors
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatusDot(connected)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = c.text)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = if (connected) c.accent else c.textMuted)
        }
        GhostButton("Cabut", onClick = onRevoke, danger = true)
    }
}

@Composable
private fun StatusDot(on: Boolean) {
    val c = ClipMi.colors
    Box(Modifier.size(10.dp).clip(CircleShape).background(if (on) c.accent else c.textMuted.copy(alpha = 0.45f)))
}

@Composable
private fun ManualCode(service: DeviceSyncService, addresses: List<String>) {
    val c = ClipMi.colors
    var code by remember { mutableStateOf(service.startPairing()) }
    LaunchedEffect(Unit) {
        // Kode berlaku 10 menit; diperbarui otomatis selama layar terbuka.
        while (true) {
            delay(9 * 60_000L)
            code = service.startPairing()
        }
    }
    DisposableEffect(Unit) { onDispose { service.stopPairing() } }
    ClipMiCard(spacing = 12.dp) {
        Text("Di laptop/HP lain: Ikut perangkat utama › Isi alamat dan kode manual, lalu isi:", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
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
    }
}

@Composable
private fun FollowerSection(service: DeviceSyncService, version: Int, onSync: () -> Unit, onLeave: () -> Unit, onAddress: (String) -> Unit) {
    val c = ClipMi.colors
    val settings = service.settings
    val status by service.syncStatus.collectAsState()
    val name = remember(version) { settings.hubName ?: "Perangkat utama" }
    val address = remember(version) { settings.hubAddress.orEmpty() }
    var editing by remember { mutableStateOf(false) }
    var draft by remember(address) { mutableStateOf(address) }
    val busy = status.phase

    ClipMiCard(spacing = 10.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusDot(status.connected)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = c.text)
                Text(address, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = c.textMuted)
            }
        }
        Text(
            when {
                busy != null -> busy
                status.connected -> "Terhubung · perubahan langsung terkirim" + (status.lastSync?.let { " · sinkron ${relativeTime(it)}" } ?: "")
                else -> "Tidak terhubung" + ((status.lastSync ?: settings.lastSync)?.let { " · terakhir sinkron ${relativeTime(it)}" } ?: "")
            },
            style = MaterialTheme.typography.bodyMedium, color = if (busy != null || status.connected) c.accent else c.textBody,
        )
        if (status.error != null && busy == null) {
            Text(
                status.error + "\nPastikan ClipMI terbuka di perangkat utama (layar menyala) dan keduanya di Wi-Fi/hotspot yang sama. ClipMI mencoba lagi sendiri.",
                style = MaterialTheme.typography.bodySmall, color = c.warn,
            )
        }
        PrimaryButton(if (busy != null) "Menyinkronkan…" else "Sinkronkan sekarang", onClick = onSync, enabled = busy == null, modifier = Modifier.fillMaxWidth())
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
private fun QrPairSection(service: DeviceSyncService, onPaired: () -> Unit, onManual: suspend (String, String) -> Unit) {
    val c = ClipMi.colors
    val scope = rememberCoroutineScope()
    val notifier = LocalNotifier.current
    var showManual by remember { mutableStateOf(false) }
    if (showManual) {
        var busy by remember { mutableStateOf(false) }
        PairForm(busy) { address, code ->
            scope.launch {
                busy = true
                runCatching { onManual(address, code) }
                    .onSuccess { notifier.show("Terpasang. Sinkron pertama berjalan.") }
                    .onFailure { notifier.show(it.message ?: "Gagal memasangkan.") }
                busy = false
            }
        }
        GhostButton("Kembali ke QR", onClick = { showManual = false })
        return
    }
    val qr = remember { runCatching { service.startQr() }.getOrNull() }
    var hubs by remember { mutableStateOf<List<FoundHub>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(qr) {
        if (qr == null) return@LaunchedEffect
        var scannedAt = 0L
        while (true) {
            val found = hubs.orEmpty()
            if (found.isEmpty() && nowMillis() - scannedAt > 6_000 || nowMillis() - scannedAt > 30_000) {
                hubs = runCatching { service.findHubs() }.getOrDefault(emptyList())
                scannedAt = nowMillis()
            }
            for (hub in hubs.orEmpty()) {
                val paired = try {
                    service.pairWithQr(hub.address)
                } catch (e: Exception) {
                    problem = e.message
                    false
                }
                if (paired) {
                    notifier.show("Terpasang ke ${hub.name}. Sinkron pertama berjalan.")
                    onPaired()
                    return@LaunchedEffect
                }
            }
            delay(2_000)
        }
    }
    ClipMiCard(spacing = 12.dp) {
        Text("Pindai QR ini dari HP/iPad utama", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = c.text)
        if (qr != null) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                // Latar putih selalu (juga di tema gelap) supaya kamera mudah membaca.
                Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Color.White).padding(14.dp)) {
                    Image(rememberQrCodePainter(qr), contentDescription = "QR sinkron perangkat", modifier = Modifier.size(220.dp))
                }
            }
        }
        val found = hubs
        Text(
            when {
                found == null -> "Mencari perangkat utama di jaringan ini…"
                found.isEmpty() -> "Belum menemukan perangkat utama. Pastikan HP/iPad satu Wi-Fi/hotspot dengan perangkat ini, dan ClipMI terbuka di sana sebagai Perangkat utama."
                found.size == 1 -> "Ditemukan ${found[0].name}. Di perangkat itu: Pengaturan › Sinkron perangkat › Pindai QR, lalu arahkan kamera ke QR ini."
                else -> "Ditemukan ${found.size} perangkat utama: ${found.joinToString { it.name }}. Pindai QR ini dari perangkat milikmu (Pengaturan › Sinkron perangkat › Pindai QR)."
            },
            style = MaterialTheme.typography.bodySmall, color = c.textBody,
        )
        problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.warn) }
        Text("Project yang sudah ada di perangkat ini ikut digabung ke perangkat utama.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
    }
    GhostButton("Isi alamat dan kode manual", onClick = { showManual = true })
}

@Composable
private fun PairForm(busy: Boolean, onPair: (String, String) -> Unit) {
    val c = ClipMi.colors
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    ClipMiCard(spacing = 12.dp) {
        Text("Di perangkat utama: Pengaturan › Sinkron perangkat › Pakai alamat dan kode. Ketik alamat dan kode yang tampil di sana.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
        Field(address, { address = it }, label = "Alamat", placeholder = "192.168.43.1:47800", singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        Field(code, { code = it }, label = "Kode pemasangan", placeholder = "ABCD-EFGH", singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
        PrimaryButton(
            if (busy) "Memasangkan…" else "Pasangkan",
            onClick = { onPair(address.trim(), code) },
            enabled = !busy && address.isNotBlank() && PairingCode.normalize(code).length == 8,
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
