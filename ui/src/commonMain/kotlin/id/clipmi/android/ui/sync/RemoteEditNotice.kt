package id.clipmi.android.ui.sync

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import id.clipmi.android.data.sync.SyncEvents
import id.clipmi.android.ui.components.GhostButton
import id.clipmi.android.ui.components.PrimaryButton

/**
 * Pemberitahuan di editor bila klip yang sedang dibuka baru diubah dari perangkat lain (sinkron langsung), supaya
 * editan tidak saling timpa diam-diam: tutup lalu buka lagi untuk versi terbaru, atau lanjut (yang disimpan terakhir menang).
 */
@Composable
fun RemoteEditNotice(clipId: Long, onClose: () -> Unit, modifier: Modifier = Modifier) {
    var changed by remember(clipId) { mutableStateOf(false) }
    LaunchedEffect(clipId) {
        SyncEvents.remoteClipChanges.collect { ids -> if (clipId in ids) changed = true }
    }
    if (!changed) return
    Column(
        modifier.statusBarsPadding().padding(12.dp).widthIn(max = 520.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(Color(0xF0202523)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Klip ini baru diubah di perangkat lain", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = Color.White)
        Text(
            "Tutup editor lalu buka lagi untuk melihat versi terbaru. Bila tetap mengedit di sini, yang disimpan terakhir yang dipakai.",
            style = MaterialTheme.typography.bodySmall, color = Color(0xFFCFD8D3),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("Tutup editor", onClick = onClose, height = 40.dp)
            GhostButton("Lanjut mengedit", onClick = { changed = false })
        }
    }
}
