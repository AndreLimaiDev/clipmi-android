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
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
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
        // Sisi kanan menu sejajar dengan sisi kanan tombol ⋯ (posisi dihitung sebagai kanan-ke-kiri, isi tetap
        // kiri-ke-kanan): di desktop tombol ⋯ biasanya di tepi kanan kartu, dan ruang di kanannya tidak selalu cukup.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            DropdownMenu(open, onDismissRequest = { open = false }, containerColor = ClipMi.colors.card) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    MenuItems(items) { open = false }
                }
            }
        }
    }
}

/** Isi menu desktop (menu ⋯ dan menu konteks klik kanan). */
@Composable
private fun MenuItems(items: List<NativeMenuItem>, close: () -> Unit) {
    items.forEach { item ->
        DropdownMenuItem(
            text = { Text(item.title, color = if (item.destructive) ClipMi.colors.bad else ClipMi.colors.text) },
            enabled = item.enabled,
            trailingIcon = if (item.checked) ({ Text("✓", color = ClipMi.colors.accent) }) else null,
            onClick = { close(); item.onClick() },
        )
    }
}

/** Menu konteks: klik kanan membuka menu di posisi kursor (sudut kiri atas menu di kursor, seperti Explorer). */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun RightClickMenu(items: () -> List<NativeMenuItem>, modifier: Modifier, content: @Composable () -> Unit) {
    var at by remember { mutableStateOf<Offset?>(null) }
    var shown by remember { mutableStateOf(emptyList<NativeMenuItem>()) }
    val latest by rememberUpdatedState(items)
    Box(
        modifier.onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { event ->
            if (event.buttons.isSecondaryPressed) {
                shown = latest()
                if (shown.isNotEmpty()) at = event.changes.first().position
                event.changes.forEach { it.consume() }
            }
        },
    ) {
        content()
        at?.let { point ->
            Box(Modifier.offset { IntOffset(point.x.roundToInt(), point.y.roundToInt()) }.size(0.dp)) {
                DropdownMenu(true, onDismissRequest = { at = null }, containerColor = ClipMi.colors.card) {
                    MenuItems(shown) { at = null }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
actual fun Modifier.onRightClick(onClick: () -> Unit): Modifier =
    onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { event ->
        if (event.buttons.isSecondaryPressed) {
            event.changes.forEach { it.consume() }
            onClick()
        }
    }

@OptIn(ExperimentalComposeUiApi::class)
actual fun Modifier.onShiftClick(onClick: () -> Unit): Modifier =
    onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) { event ->
        if (event.buttons.isPrimaryPressed && event.keyboardModifiers.isShiftPressed) {
            event.changes.forEach { it.consume() }
            onClick()
        }
    }

actual val tapVerb: String = "Klik"
actual val holdVerb: String = "klik kanan"

/** Desktop: dialog dan lembar memakai versi Compose (Material) dari modul :ui. */
actual fun installNativeUi(engine: MediaEngine) = Unit
