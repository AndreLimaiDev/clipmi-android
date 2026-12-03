package id.clipmi.ios

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import id.clipmi.core.render.ClipCuts
import id.clipmi.core.render.Composition
import id.clipmi.core.render.SpeakerTrack
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.DataInputStream
import java.io.EOFException
import java.util.Locale
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.jetbrains.skia.Image as SkiaImage

// Pratinjau editor desktop: video didekode FFmpeg menjadi gambar kecil (digambar Compose, jadi subtitle, logo, dan
// template bisa ditumpuk di atasnya), audio lewat Java Sound sekaligus menjadi jam pemutar.

internal actual fun decodeImage(path: String?): ImageBitmap? =
    path?.let { readBytes(it) }?.let { bytes -> runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() }

/** Pemutar FFmpeg: [frame] = gambar video saat ini; posisi dalam detik video sumber. */
internal actual class PreviewPlayer actual constructor(private val path: String) {
    private var playingState by mutableStateOf(false)
    actual val playing: Boolean get() = playingState

    /** Gambar video yang sedang tampil, seukuran tampilannya di layar ([showAt]). */
    var frame by mutableStateOf<ImageBitmap?>(null)
        private set

    @Volatile private var base = 0.0
    @Volatile private var startedNanos = 0L
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var generation = 0
    private val processes = mutableListOf<Process>()

    private class Source(val width: Int, val height: Int, val fps: Double)

    /** Ukuran asli (setelah rotasi) dan fps video, dibaca sekali. */
    private val source: Source by lazy {
        val (code, out) = DesktopTools.run(
            listOf(
                DesktopTools.ffprobe, "-v", "error", "-select_streams", "v:0",
                "-show_entries", "stream=width,height,avg_frame_rate,r_frame_rate:stream_side_data=rotation", "-of", "json", path,
            ),
            timeoutSeconds = 30,
        )
        val stream = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(out).let { it as kotlinx.serialization.json.JsonObject }["streams"]
                .let { it as kotlinx.serialization.json.JsonArray }[0] as kotlinx.serialization.json.JsonObject
        }.getOrNull().takeIf { code == 0 }
        fun field(name: String) = (stream?.get(name) as? kotlinx.serialization.json.JsonPrimitive)?.content
        fun rate(text: String?): Double? = text?.split('/')?.let { p ->
            val a = p.getOrNull(0)?.toDoubleOrNull() ?: return@let null
            val b = p.getOrNull(1)?.toDoubleOrNull() ?: 1.0
            if (a > 0 && b > 0) a / b else null
        }
        var w = field("width")?.toIntOrNull() ?: 1280
        var h = field("height")?.toIntOrNull() ?: 720
        val rotation = Regex("\"rotation\"\\s*:\\s*(-?\\d+)").find(out)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        if (rotation % 180 != 0) w = h.also { h = w }
        // Gambar ditampilkan secepat video aslinya (maks. 30 fps): tidak ada gambar dobel yang membuat gerak tersendat.
        val fps = (rate(field("avg_frame_rate")) ?: rate(field("r_frame_rate")) ?: 30.0).coerceIn(10.0, 30.0)
        Source(w, h, fps)
    }

    /** Tinggi tampilan seluruh frame di layar (piksel); dekode tidak lebih besar dari ini. */
    @Volatile private var shownHeight = 720

    /** Ukuran dekode (genap): setinggi tampilan dibulatkan ke anak tangga 360/540/720/900/1080, maks. ukuran asli. */
    private fun size(): Pair<Int, Int> {
        val s = source
        val step = listOf(360, 540, 720, 900, 1080).firstOrNull { it >= shownHeight } ?: 1080
        val scale = min(1.0, step.toDouble() / s.height)
        val even = { v: Double -> max(2, (v / 2).roundToInt() * 2) }
        return even(s.width * scale) to even(s.height * scale)
    }

    /** Dipanggil lapisan video dengan tinggi tampilannya; dekode ulang bila anak tangga ukurannya berubah. */
    fun showAt(heightPx: Int) {
        if (heightPx <= 0) return
        val before = size()
        shownHeight = heightPx
        if (size() == before && frame != null) return
        if (playing) restart() else grab(base)
    }

    actual fun seconds(): Double = if (playing) base + clock() else base

    /** Detik sejak pemutaran dimulai: dari audio yang sudah terdengar, atau jam sistem bila tanpa audio. */
    private fun clock(): Double = line?.let { it.microsecondPosition / 1_000_000.0 } ?: ((System.nanoTime() - startedNanos) / 1e9)

    actual fun seek(seconds: Double) {
        base = max(0.0, seconds)
        if (playing) restart() else grab(base)
    }

    actual fun settling(now: Double): Boolean = false

    actual fun play() {
        if (playing) return
        playingState = true
        restart()
    }

    actual fun pause() {
        if (!playing) return
        base = seconds()
        playingState = false
        stop()
    }

    actual fun release() {
        playingState = false
        stop()
    }

    private fun stop() {
        generation++
        synchronized(processes) {
            processes.forEach { it.destroyForcibly() }
            processes.clear()
            sockets.forEach { runCatching { it.close() } }
            sockets.clear()
        }
        line?.let { runCatching { it.stop(); it.close() } }
        line = null
    }

    private fun start(command: List<String>): Process =
        ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start().also { synchronized(processes) { processes += it } }

    /**
     * FFmpeg mengirim gambar mentah lewat soket TCP lokal (127.0.0.1), bukan pipe stdout: di Windows pipe proses Java
     * hanya ±15 MB/s (satu gambar 1920×800 = 150–430 ms), sedangkan TCP lokal ±800 MB/s (±8 ms). [args] = argumen FFmpeg
     * tanpa keluaran; hasil = aliran data, ditutup bersama prosesnya.
     */
    private fun stream(args: List<String>): java.io.InputStream {
        val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())
        try {
            server.soTimeout = 15_000
            start(listOf(DesktopTools.ffmpeg) + args + "tcp://127.0.0.1:${server.localPort}")
            val socket = server.accept()
            socket.receiveBufferSize = 8 shl 20
            synchronized(processes) { sockets += socket }
            return socket.getInputStream()
        } finally {
            server.close()
        }
    }

    private val sockets = mutableListOf<java.net.Socket>()

    private fun seconds3(value: Double) = "%.3f".format(Locale.ROOT, value)

    private fun restart() {
        stop()
        val gen = generation
        val from = base
        startedNanos = System.nanoTime()
        val (w, h) = size()
        val fps = source.fps
        // Audio: PCM 16 bit stereo 44,1 kHz ke Java Sound.
        Thread {
            runCatching {
                val process = start(listOf(DesktopTools.ffmpeg, "-nostdin", "-ss", seconds3(from), "-i", path, "-vn", "-ac", "2", "-ar", "44100", "-f", "s16le", "pipe:1"))
                val format = AudioFormat(44_100f, 16, 2, true, false)
                val audio = AudioSystem.getSourceDataLine(format).apply { open(format, 44_100 * 4 / 4); start() }
                if (gen != generation) { audio.close(); return@runCatching }
                line = audio
                startedNanos = System.nanoTime()
                val buffer = ByteArray(8192)
                val input = process.inputStream
                while (gen == generation) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    audio.write(buffer, 0, n - n % 4)
                }
            }
        }.apply { isDaemon = true }.start()
        // Video: gambar RGBA seukuran tampilan dan secepat fps aslinya, ditampilkan sesuai jam pemutar (audio).
        Thread {
            runCatching {
                val stream = stream(
                    listOf(
                        "-nostdin", "-ss", seconds3(from), "-i", path, "-an",
                        "-vf", "fps=${"%.5f".format(Locale.ROOT, fps)},scale=$w:$h:flags=bicubic", "-f", "rawvideo", "-pix_fmt", "rgba",
                    ),
                )
                if (gen != generation) return@runCatching
                val input = DataInputStream(stream.buffered(1 shl 20))
                val pixels = ByteArray(w * h * 4)
                val stats = PreviewStats(w, h, fps)
                var index = 0
                var lastShown = 0L
                while (gen == generation) {
                    val readStart = System.nanoTime()
                    try {
                        input.readFully(pixels)
                    } catch (_: EOFException) {
                        break
                    }
                    stats.read(System.nanoTime() - readStart)
                    val at = index++ / fps
                    // Tunggu sampai waktunya tampil.
                    while (gen == generation && clock() < at - 0.004) Thread.sleep(2)
                    if (gen != generation) break
                    // Terlambat: dilewati supaya mengejar jam, tapi paling lama 100 ms tanpa gambar baru (dulu bila
                    // dekode terus tertinggal, tidak ada gambar yang tampil dan video terlihat macet).
                    val late = clock() - at
                    if (late > 0.12 && System.nanoTime() - lastShown < 100_000_000L) {
                        stats.skipped()
                        continue
                    }
                    val showStart = System.nanoTime()
                    frame = bitmapOf(pixels, w, h)
                    lastShown = System.nanoTime()
                    stats.shown(lastShown - showStart, late)
                }
                stats.flush()
            }
        }.apply { isDaemon = true }.start()
    }

    /** Satu gambar di [seconds] (saat dijeda atau melompat). */
    private fun grab(seconds: Double) {
        val gen = ++generation
        val (w, h) = size()
        Thread {
            runCatching {
                val stream = stream(
                    listOf("-nostdin", "-ss", seconds3(seconds), "-i", path, "-an", "-frames:v", "1", "-vf", "scale=$w:$h:flags=bicubic", "-f", "rawvideo", "-pix_fmt", "rgba"),
                )
                val pixels = ByteArray(w * h * 4)
                stream.use { DataInputStream(it).readFully(pixels) }
                if (gen == generation) frame = bitmapOf(pixels, w, h)
            }
        }.apply { isDaemon = true }.start()
    }

    /**
     * Gambar Compose dari piksel RGBA. Catatan: BGRA + OPAQUE lewat Bitmap.installPixels memberi warna salah (lapisan
     * hijau/biru) saat digambar GPU di Windows, jadi tetap RGBA lewat Image seperti pratinjau libass.
     */
    private fun bitmapOf(pixels: ByteArray, w: Int, h: Int): ImageBitmap =
        SkiaImage.makeRaster(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL), pixels, w * 4).toComposeImageBitmap()
}

/**
 * Catatan kelancaran pratinjau (`<data>/cache/preview.log`): gambar tampil/dilewati dan lama baca per detik. Mati
 * kecuali untuk diagnosis: jalankan dengan `-Dclipmi.previewLog=1` (Gradle: `-Pclipmi.previewLog`).
 */
private class PreviewStats(private val w: Int, private val h: Int, private val fps: Double) {
    private val enabled = System.getProperty("clipmi.previewLog") == "1"
    private var shown = 0
    private var skipped = 0
    private var readNanos = 0L
    private var showNanos = 0L
    private var maxLate = 0.0
    private var since = System.nanoTime()

    fun read(nanos: Long) { readNanos += nanos }
    fun skipped() { skipped++; tick() }
    fun shown(nanos: Long, late: Double) { shown++; showNanos += nanos; maxLate = max(maxLate, late); tick() }

    private fun tick() {
        if (System.nanoTime() - since >= 1_000_000_000L) flush()
    }

    fun flush() {
        val frames = shown + skipped
        if (!enabled || frames == 0) return
        runCatching {
            java.io.File(DesktopPaths.cache("preview.log")).appendText(
                "%s %dx%d %.2ffps tampil=%d lewat=%d baca=%.1fms gambar=%.1fms terlambat_maks=%.2fs\n".format(
                    Locale.ROOT, java.time.LocalTime.now().withNano(0), w, h, fps, shown, skipped,
                    readNanos / 1e6 / frames, if (shown > 0) showNanos / 1e6 / shown else 0.0, maxLate,
                ),
            )
        }
        shown = 0; skipped = 0; readNanos = 0; showNanos = 0; maxLate = 0.0; since = System.nanoTime()
    }
}

/** Video di area [Composition.Video.rect], dengan perhitungan yang sama dengan iOS dan Android. */
@Composable
internal actual fun VideoLayer(composition: Composition, sourceSize: Pair<Int, Int>?, scale: Float, preview: PreviewPlayer, clipStart: Double) {
    val (sw, sh) = sourceSize ?: return
    val video = composition.video
    val rect = video.rect ?: return
    val density = LocalDensity.current
    val areaW = rect.width.toFloat()
    val areaH = rect.height.toFloat()
    val fit = if (video.fill == "cover") max(areaW / sw, areaH / sh) else min(areaW / sw, areaH / sh)
    val shown = fit * video.zoom.toFloat()
    val dw = sw * shown
    val dh = sh * shown
    val overflowX = max(0f, dw - areaW)
    val overflowY = max(0f, dh - areaH)
    val fixedLeft = if (dw > areaW) -overflowX * video.cropX / 100f else (areaW - dw) / 2
    val top = if (dh > areaH) -overflowY * video.cropY / 100f else (areaH - dh) / 2
    val keyframes = video.keyframes
    val shownHeight = (dh * scale).roundToInt()
    LaunchedEffect(preview, shownHeight) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { preview.showAt(shownHeight) } }
    Box(
        Modifier
            .offset { IntOffset((rect.x * scale).roundToInt(), (rect.y * scale).roundToInt()) }
            .requiredSize(with(density) { (areaW * scale).toDp() }, with(density) { (areaH * scale).toDp() })
            .clip(RoundedCornerShape(with(density) { (video.radius * scale).toDp() })),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val image = preview.frame ?: return@Canvas
            // Ikuti pembicara: tengah crop mengikuti jalur pada waktu video saat ini (sama dengan iOS).
            val left = if (keyframes != null && dw > areaW) {
                -(dw * SpeakerTrack.positionAt(keyframes, preview.seconds() - clipStart).toFloat() - areaW / 2).coerceIn(0f, overflowX)
            } else fixedLeft
            drawImage(
                image,
                dstOffset = IntOffset((left * scale).roundToInt(), (top * scale).roundToInt()),
                dstSize = IntSize((dw * scale).roundToInt(), (dh * scale).roundToInt()),
                filterQuality = FilterQuality.Medium,
            )
        }
    }
}

/**
 * Subtitle dan hook dari ASS pratinjau, digambar libass (library native desktop) setiap frame, sama dengan iOS. Tanpa
 * library native, lapisan ini tidak tampil (render tetap memakai libass FFmpeg).
 */
@Composable
internal actual fun AssOverlay(state: EditorState, composition: Composition, preview: PreviewPlayer, hookTime: Double?) {
    val tracks = state.tracks ?: return
    if (!DesktopNative.available) return
    val engine = state.engine as? DesktopMediaEngine ?: return
    val fixedHook by rememberUpdatedState(hookTime)
    var brollImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var subsImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var hookImage by remember { mutableStateOf<ImageBitmap?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx() }.roundToInt().coerceIn(2, 720)
        val height = (width.toFloat() * composition.canvas.height / composition.canvas.width).roundToInt().coerceAtLeast(2)

        // libass di thread latar (bukan thread tampilan), dan gambar baru hanya dibuat bila subtitle/hook berubah:
        // sebelumnya gambar 720×1280 dibuat ulang setiap refresh layar sehingga video tersendat.
        LaunchedEffect(tracks, width, height) {
            withContext(Dispatchers.Default) {
                val fonts = engine.assFontsDir()
                // B-roll di bawah subtitle dan hook (urutan sama dengan render).
                val broll = tracks.broll?.let { DesktopNative.assCreate(width, height, fonts) }
                if (broll != null) DesktopNative.assLoad(broll, tracks.broll!!.encodeToByteArray())
                if (broll == null) brollImage = null
                val subs = DesktopNative.assCreate(width, height, fonts)
                val hook = tracks.hook?.let { DesktopNative.assCreate(width, height, fonts) }
                DesktopNative.assLoad(subs, tracks.subs.encodeToByteArray())
                if (hook != null) DesktopNative.assLoad(hook, tracks.hook!!.encodeToByteArray())
                val subsPixels = ByteArray(width * height * 4)
                val brollPixels = ByteArray(if (broll != null) width * height * 4 else 0)
                val hookPixels = ByteArray(width * height * 4)
                val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
                val spec = state.spec()
                val cuts = spec.cutRanges()
                val lead = spec.leadSeconds()
                var last = Long.MIN_VALUE to Long.MIN_VALUE
                try {
                    while (isActive) {
                        val source = preview.seconds().coerceIn(spec.startTime, spec.endTime)
                        val t = ClipCuts.map(cuts, spec.startTime, source)
                        val ms = (t * 1000).toLong()
                        val hookMs = ((fixedHook ?: (t + lead)) * 1000).toLong()
                        if ((ms to hookMs) != last) {
                            val first = last.first == Long.MIN_VALUE
                            last = ms to hookMs
                            if (broll != null && (DesktopNative.assRender(broll, ms, brollPixels, width, height, true) > 0 || first)) {
                                brollImage = SkiaImage.makeRaster(info, brollPixels, width * 4).toComposeImageBitmap()
                            }
                            if (DesktopNative.assRender(subs, ms, subsPixels, width, height, true) > 0 || first) {
                                subsImage = SkiaImage.makeRaster(info, subsPixels, width * 4).toComposeImageBitmap()
                            }
                            if (hook != null && (DesktopNative.assRender(hook, hookMs, hookPixels, width, height, true) > 0 || first)) {
                                hookImage = SkiaImage.makeRaster(info, hookPixels, width * 4).toComposeImageBitmap()
                            }
                        }
                        delay(15)
                    }
                } finally {
                    DesktopNative.assDestroy(subs)
                    if (broll != null) DesktopNative.assDestroy(broll)
                    if (hook != null) DesktopNative.assDestroy(hook)
                }
            }
        }

        Canvas(Modifier.fillMaxSize()) {
            val target = IntSize(size.width.roundToInt(), size.height.roundToInt())
            brollImage?.let { drawImage(it, dstSize = target) }
            subsImage?.let { drawImage(it, dstSize = target) }
            hookImage?.let { drawImage(it, dstSize = target) }
        }
    }
}
