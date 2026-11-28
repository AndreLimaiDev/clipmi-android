package id.clipmi.ios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import id.clipmi.android.ui.components.EmptyState
import id.clipmi.android.ui.components.IconCircle
import id.clipmi.android.ui.components.SubScreenHeader
import id.clipmi.android.ui.theme.ClipMi
import id.clipmi.android.ui.theme.ClipMiIcons

/** Desktop: tombol ⋯ dengan menu Compose (pengganti UIMenu iOS). */
@Composable
actual fun NativeMenuButton(items: List<NativeMenuItem>, background: Color, modifier: Modifier, fill: Color, symbol: String, tint: Color, size: Dp) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconCircle(ClipMiIcons.More, "Aksi", { open = true }, size = size, background = fill, border = false, tint = tint)
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = ClipMi.colors.card) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item.title, color = if (item.destructive) ClipMi.colors.bad else ClipMi.colors.text) },
                    enabled = item.enabled,
                    trailingIcon = if (item.checked) ({ Text("✓", color = ClipMi.colors.accent) }) else null,
                    onClick = { open = false; item.onClick() },
                )
            }
        }
    }
}

/** Desktop: dialog dan lembar memakai versi Compose (Material) dari modul :ui. */
actual fun installNativeUi(engine: MediaEngine) = Unit
