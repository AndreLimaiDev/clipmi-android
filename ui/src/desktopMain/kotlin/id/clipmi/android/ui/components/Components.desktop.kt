package id.clipmi.android.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import id.clipmi.android.ui.theme.ClipMi
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

// Padanan desktop (Windows/Mac) bagian Components yang bergantung platform.

/** Desktop: navigasi utama di samping (seperti tablet Android), bukan bilah tab di bawah. */
actual val BottomTabsAlways: Boolean = false

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun isWideScreen(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    return with(LocalDensity.current) { size.width.toDp().value } >= 600
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun isSideBySide(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val width = with(density) { size.width.toDp().value }
    val height = with(density) { size.height.toDp().value }
    return width >= 600 && width > height
}

/** Desktop: tidak ada bilah status. */
@Composable
actual fun LightStatusIcons() {}

/**
 * Desktop: panel bawah HP menjadi dialog di tengah jendela (lebih wajar di PC, dan klik di dalamnya selalu tertangkap;
 * panel bawah Material di desktop bisa menelan klik).
 */
@Composable
actual fun ClipMiSheet(onDismiss: () -> Unit, title: String?, subtitle: String?, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.widthIn(max = 620.dp).fillMaxWidth(0.92f).heightIn(max = 760.dp)
                .clip(RoundedCornerShape(28.dp)).background(ClipMi.colors.card),
        ) {
            SheetBody(title, subtitle, Modifier.padding(top = 16.dp), content)
        }
    }
}

@Composable
actual fun ConfirmDialog(title: String, body: String, confirmLabel: String, onConfirm: () -> Unit, onDismiss: () -> Unit, danger: Boolean) =
    MaterialConfirmDialog(title, body, confirmLabel, onConfirm, onDismiss, danger)
