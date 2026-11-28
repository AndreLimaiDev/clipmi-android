package id.clipmi.ios

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import id.clipmi.android.data.RenderStatus
import id.clipmi.core.analysis.ClipText
import id.clipmi.core.analysis.Keywords
import id.clipmi.core.render.ClipCuts
import id.clipmi.core.render.ClipEditor
import id.clipmi.core.render.ClipSpec
import id.clipmi.core.render.Composition
import id.clipmi.core.render.CoverTitle
import id.clipmi.core.render.CoverTitleLayout
import id.clipmi.core.render.EditorWord
import id.clipmi.core.render.HookLayout
import id.clipmi.core.render.Pause
import id.clipmi.core.render.Range
import id.clipmi.core.render.SpeakerTrack
import id.clipmi.core.transcript.Timecode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Pratinjau editor bersama iOS dan desktop: komposisi layar, crop, logo, template, latar. Bagian platform
// (pemutar video, lapisan subtitle libass, dekode gambar) ada di iosMain dan desktopMain.

/** Pemutar video pratinjau (iOS: AVPlayer; desktop: FFmpeg + Java Sound). Posisi dalam detik video sumber. */
internal expect class PreviewPlayer(path: String) {
    val playing: Boolean
    fun seconds(): Double
    fun seek(seconds: Double)
    fun settling(now: Double): Boolean
    fun play()
    fun pause()
    fun release()
}

internal expect fun decodeImage(path: String?): ImageBitmap?

/** Video di area [Composition.Video.rect] (cover/contain, zoom, posisi crop). */
@Composable
internal expect fun VideoLayer(composition: Composition, sourceSize: Pair<Int, Int>?, scale: Float, preview: PreviewPlayer, clipStart: Double)

/** Subtitle dan hook dari ASS pratinjau, digambar libass setiap frame. */
@Composable
internal expect fun AssOverlay(state: EditorState, composition: Composition, preview: PreviewPlayer, hookTime: Double?)

internal val Danger = Color(0xFFE5484D)
internal val Warn = Color(0xFFF5A524)

/**
 * Isian teks yang belum tersimpan (judul, hook, teks sampul): tersimpan sendiri 0,8 detik setelah berhenti mengetik,
 * atau langsung saat Render ditekan.
 */
internal class PendingText {
    private val commits = LinkedHashMap<String, () -> Unit>()

    fun set(key: String, commit: (() -> Unit)?) {
        if (commit == null) commits.remove(key) else commits[key] = commit
    }

    fun commit(key: String) {
        commits.remove(key)?.invoke()
    }

    fun commitAll() {
        val all = commits.values.toList()
        commits.clear()
        all.forEach { it() }
    }
}

/** Waktu di video sumber untuk detik ke-[output] di video hasil (bagian yang dibuang dilewati). */
internal fun sourceTime(cuts: List<Range>, start: Double, end: Double, output: Double): Double {
    var left = output
    for ((from, to) in ClipCuts.kept(cuts, start, end)) {
        val length = to - from
        if (left <= length) return from + left
        left -= length
    }
    return end
}

internal fun parse(hex: String?): Color? =
    hex?.trimStart('#')?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }

internal enum class PreviewMode { None, Crop, Hook }

/**
 * Pratinjau sebesar layar hasil: latar, video sesuai [Composition], lalu subtitle dan hook dari libass. Di tab Crop,
 * geser dan cubit mengatur posisi dan zoom video; di tab Hook, hook selalu terlihat (saat video berhenti) dan bisa
 * diseret ke posisi baru (titik tengahnya, persen layar).
 */
@Composable
internal fun Preview(state: EditorState, composition: Composition, preview: PreviewPlayer, mode: PreviewMode) {
    val layout = if (mode == PreviewMode.Hook) state.hookLayout() else null
    val lead = if (mode == PreviewMode.Hook) state.spec().leadSeconds() else 0.0
    val hookTime = if (layout != null && !preview.playing) layout.start + lead + minOf(0.6, (layout.end - layout.start) / 2) else null
    val gesture = when (mode) {
        PreviewMode.Hook -> Modifier.pointerInput(mode) {
            fun move(at: Offset) {
                val x = (at.x / size.width * 100).roundToInt().coerceIn(0, 100)
                val y = (at.y / size.height * 100).roundToInt().coerceIn(0, 100)
                state.drag { it.copy(hookLayout = HookLayout.merge(it.hookLayout, JsonObject(mapOf("x" to JsonPrimitive(x), "y" to JsonPrimitive(y))))) }
            }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                move(down.position)
                do {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.pressed }
                    if (change != null) {
                        move(change.position)
                        change.consume()
                    }
                } while (event.changes.any { it.pressed })
                state.endDrag()
            }
        }
        PreviewMode.Crop -> Modifier.pointerInput(mode) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var pan = Offset.Zero
                var zoom = 1f
                do {
                    val event = awaitPointerEvent()
                    pan += event.calculatePan()
                    zoom *= event.calculateZoom()
                    if (event.changes.any { it.pressed }) {
                        crop(state, pan.x / size.width, pan.y / size.height, zoom, overflow(state.composition, state.sourceSize), preview.seconds())
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } while (event.changes.any { it.pressed })
                state.endDrag()
            }
        }
        PreviewMode.None -> Modifier
    }
    BoxWithConstraints(Modifier.fillMaxSize().then(gesture)) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val scale = widthPx / composition.canvas.width
        Background(state, composition)
        VideoLayer(composition, state.sourceSize, scale, preview, state.snapshot.clip.startTime)
        // Gambar template dan logo gaya bingkai, sama urutannya dengan render: video, template, logo, lalu subtitle.
        val frame = state.frameStyle()
        if (composition.template) FrameImage(state, frame.templatePath, ContentScale.FillBounds)
        LogoLayer(state, frame.logoPath, composition, scale)
        AssOverlay(state, composition, preview, hookTime)
    }
}

/** Gambar gaya bingkai (template atau latar) selebar layar hasil; dibaca di luar thread UI. */
@Composable
internal fun FrameImage(state: EditorState, relative: String?, contentScale: ContentScale) {
    val image by produceState<ImageBitmap?>(null, relative) {
        value = relative?.let { path -> withContext(Dispatchers.Default) { decodeImage(state.absolute(path)) } }
    }
    image?.let { Image(it, contentDescription = null, contentScale = contentScale, modifier = Modifier.fillMaxSize()) }
}

/** Logo gaya bingkai di posisi yang sama dengan render (`anchorExpression`), sama dengan pratinjau Android. */
@Composable
private fun LogoLayer(state: EditorState, relative: String?, composition: Composition, scale: Float) {
    val image by produceState<ImageBitmap?>(null, relative) {
        value = relative?.let { path -> withContext(Dispatchers.Default) { decodeImage(state.absolute(path)) } }
    }
    val bitmap = image ?: return
    val density = LocalDensity.current
    val logo = composition.logo
    val area = composition.anchorArea
    val canvas = composition.canvas
    val height = logo.width.toFloat() * bitmap.height / maxOf(1, bitmap.width)
    val left = area.left + (canvas.width - logo.width - area.left - area.right) * logo.x.toFloat()
    val top = area.top + (canvas.height - height - area.top - area.bottom) * logo.y.toFloat()
    Image(
        bitmap, contentDescription = null, alpha = logo.opacity.toFloat(), contentScale = ContentScale.FillBounds,
        modifier = Modifier
            .offset { IntOffset((left * scale).roundToInt(), (top * scale).roundToInt()) }
            .requiredSize(with(density) { (logo.width * scale).toDp() }, with(density) { (height * scale).toDp() }),
    )
}

/** Bagian video yang tidak muat di areanya, sebagai pecahan lebar/tinggi layar hasil (dasar geser crop). */
internal fun overflow(composition: Composition, sourceSize: Pair<Int, Int>?): Offset {
    val (sw, sh) = sourceSize ?: return Offset.Zero
    val rect = composition.video.rect ?: return Offset.Zero
    val video = composition.video
    val areaW = rect.width.toFloat()
    val areaH = rect.height.toFloat()
    val fit = if (video.fill == "cover") max(areaW / sw, areaH / sh) else min(areaW / sw, areaH / sh)
    val shown = fit * video.zoom.toFloat()
    return Offset(
        max(0f, sw * shown - areaW) / composition.canvas.width,
        max(0f, sh * shown - areaH) / composition.canvas.height,
    )
}

/**
 * Geser dan cubit di tab Crop (sama dengan Android): posisi 0–100 dan zoom 100–250%. Saat mengikuti pembicara, geser
 * kiri–kanan mengatur posisi manual adegan yang sedang tampil (adegan lain tetap otomatis).
 */
internal fun crop(state: EditorState, dx: Float, dy: Float, zoom: Float, overflow: Offset, position: Double) {
    state.drag { _ ->
        // Dihitung dari keadaan awal gerakan, jadi geser pelan pun terhitung (tidak hilang oleh pembulatan).
        val base = state.gestureBase
        val spec = state.spec(base)
        val baseZoom = base.cropZoom ?: (spec.frame.zoomFactor() * 100).roundToInt()
        fun move(start: Int, delta: Float, rest: Float) = (start - delta / rest * 100).roundToInt().coerceIn(0, 100)
        val track = if (state.followsSpeaker(base)) state.speakerTrack(base) else null
        val time = position - base.clip.startTime
        val shot = track?.shotAt(time)
        var manual = base.speakerManual
        if (track != null && shot != null && dx != 0f && overflow.x > 0f) {
            val composition = state.composition
            val area = (composition.video.rect?.width ?: composition.canvas.width).toFloat() / composition.canvas.width
            val videoWidth = overflow.x + area
            val half = area / 2 / videoWidth
            val start = shot.manual ?: track.keyframes.takeIf { it.isNotEmpty() }?.let { SpeakerTrack.positionAt(it, time) } ?: (spec.effectiveCropPosition() / 100.0)
            val visible = start.coerceIn(half.toDouble(), 1.0 - half)
            manual = track.withManual(shot, (visible - dx / videoWidth).coerceIn(half.toDouble(), 1.0 - half)).manual
        }
        base.copy(
            cropPosition = if (shot == null && dx != 0f && overflow.x > 0f) move(spec.effectiveCropPosition(), dx, overflow.x) else base.cropPosition,
            cropY = if (dy != 0f && overflow.y > 0f) move(spec.effectiveCropY(), dy, overflow.y) else base.cropY,
            cropZoom = if (zoom != 1f) (baseZoom * zoom).roundToInt().coerceIn(ClipSpec.ZOOM_RANGE.first, ClipSpec.ZOOM_RANGE.last) else base.cropZoom,
            speakerManual = manual,
        )
    }
}

/** Latar: blur dari frame video (diperbesar dan dikaburkan), warna, atau gradasi; crop penuh tanpa latar. */
@Composable
internal fun Background(state: EditorState, composition: Composition) {
    val background = composition.background
    val color = parse(background?.color) ?: Color.Black
    when (background?.kind) {
        "blur" -> {
            val thumbnail = remember(state.thumbnail) { decodeImage(state.thumbnail) }
            Box(Modifier.fillMaxSize().background(color)) {
                thumbnail?.let {
                    Image(
                        it, null, contentScale = ContentScale.Crop, alpha = 0.95f,
                        modifier = Modifier.fillMaxSize().blur(18.dp, BlurredEdgeTreatment.Rectangle),
                    )
                }
            }
        }
        "gradient" -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(color, parse(background.color2) ?: Color.Black))))
        "image" -> Box(Modifier.fillMaxSize().background(color)) { FrameImage(state, state.frameStyle().backgroundPath, ContentScale.Crop) }
        else -> Box(Modifier.fillMaxSize().background(color))
    }
}

/**
 * Posisi crop tetap (0–100) yang menampilkan bagian video yang sama dengan jalur pembicara saat ini, supaya mematikan
 * "Ikuti pembicara" tidak membuat crop meloncat.
 */
internal fun fixedPosition(state: EditorState, position: Double): Int {
    val spec = state.spec()
    val keyframes = spec.speakerKeyframes ?: return spec.effectiveCropPosition()
    val center = SpeakerTrack.positionAt(keyframes, position - state.snapshot.clip.startTime)
    val (sw, sh) = state.sourceSize ?: return (center * 100).roundToInt().coerceIn(0, 100)
    val composition = state.composition
    val rect = composition.video.rect ?: return (center * 100).roundToInt().coerceIn(0, 100)
    val shown = maxOf(rect.width.toDouble() / sw, rect.height.toDouble() / sh) * composition.video.zoom
    val dw = sw * shown
    if (dw <= rect.width) return 50
    return ((center * dw - rect.width / 2.0) / (dw - rect.width) * 100).roundToInt().coerceIn(0, 100)
}
