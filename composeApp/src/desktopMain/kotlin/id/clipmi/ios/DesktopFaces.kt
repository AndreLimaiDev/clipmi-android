package id.clipmi.ios

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Deteksi wajah desktop: model MediaPipe yang sama dengan Android (`FaceModels`, Apache 2.0, resources/models)
 * dijalankan modul dnn OpenCV di CPU. BlazeFace jarak dekat (128×128) mencari wajah, landmark wajah (256×256, 478 titik)
 * mengukur bukaan mulut. Hasil sama dengan `MediaEngine.detectFaces`: `[{"cx", "w", "open"}]`, pecahan lebar gambar.
 */
object DesktopFaces {
    private data class FaceBox(val x: Float, val y: Float, val width: Float, val height: Float, val score: Float) {
        val centerX: Float get() = x + width / 2
        val centerY: Float get() = y + height / 2

        fun iou(other: FaceBox): Float {
            val left = max(x, other.x)
            val top = max(y, other.y)
            val right = min(x + width, other.x + other.width)
            val bottom = min(y + height, other.y + other.height)
            if (right <= left || bottom <= top) return 0f
            val overlap = (right - left) * (bottom - top)
            return overlap / (width * height + other.width * other.height - overlap)
        }
    }

    private const val DETECTOR_SIZE = 128
    private const val LANDMARK_SIZE = 256
    private const val MIN_SCORE = 0.55f
    private const val NMS_IOU = 0.3f

    /** Versi library di jar org.openpnp:opencv 4.9.0 (Core.VERSION baru bisa dibaca setelah library dimuat). */
    private const val OPENCV_LIB = "490"

    /** Anchor SSD BlazeFace jarak dekat (sama dengan Android): grid 16×16 × 2 dan 8×8 × 6. */
    private val ANCHORS: FloatArray = buildList {
        for ((grid, count) in listOf(16 to 2, 8 to 6)) {
            for (y in 0 until grid) for (x in 0 until grid) repeat(count) {
                add((x + 0.5f) / grid)
                add((y + 0.5f) / grid)
            }
        }
    }.toFloatArray()

    /** Library OpenCV dimuat sekali; null bila gagal (deteksi wajah dimatikan, bukan crash). */
    private val ready: Boolean by lazy {
        runCatching { loadNative() }.isSuccess || runCatching { nu.pattern.OpenCV.loadLocally() }.isSuccess
    }

    /**
     * Library native OpenCV dari jar diekstrak sekali ke folder cache ClipMI lalu dimuat (bukan ke folder TEMP setiap
     * kali aplikasi dibuka, seperti `loadLocally`).
     */
    private fun loadNative() {
        val os = System.getProperty("os.name").lowercase()
        val arm = System.getProperty("os.arch").lowercase().let { it.contains("aarch64") || it.contains("arm") }
        val resource = when {
            os.contains("win") -> "windows/x86_64/opencv_java$OPENCV_LIB.dll"
            os.contains("mac") -> "osx/${if (arm) "ARMv8" else "x86_64"}/libopencv_java$OPENCV_LIB.dylib"
            else -> "linux/${if (arm) "ARMv8" else "x86_64"}/libopencv_java$OPENCV_LIB.so"
        }
        val file = File(DesktopPaths.cache("opencv/$OPENCV_LIB/${resource.substringAfterLast('/')}"))
        if (file.length() <= 0) {
            val stream = DesktopFaces::class.java.getResourceAsStream("/nu/pattern/opencv/$resource") ?: error("OpenCV $resource tidak ada")
            val part = File(file.path + ".part")
            stream.use { input -> part.outputStream().use { input.copyTo(it) } }
            check(part.renameTo(file))
        }
        System.load(file.absolutePath)
    }

    private var detector: Net? = null
    private var landmarks: Net? = null

    private fun model(name: String): Net {
        val file = File(DesktopPaths.cache("models/$name"))
        if (file.length() <= 0) {
            val stream = DesktopFaces::class.java.getResourceAsStream("/models/$name") ?: error("Model $name tidak ada")
            stream.use { input -> file.outputStream().use { input.copyTo(it) } }
        }
        return Dnn.readNetFromTFLite(file.path).apply {
            setPreferableBackend(Dnn.DNN_BACKEND_OPENCV)
            setPreferableTarget(Dnn.DNN_TARGET_CPU)
        }
    }

    @Synchronized
    fun detect(imagePath: String): String {
        if (!ready) return "[]"
        return runCatching {
            val bgr = Imgcodecs.imread(imagePath)
            if (bgr.empty()) return "[]"
            val frame = Mat().also { Imgproc.cvtColor(bgr, it, Imgproc.COLOR_BGR2RGB) }
            bgr.release()
            val width = frame.cols().toFloat()
            val faces = faces(frame)
            val json = buildJsonArray {
                for (face in faces) {
                    add(
                        buildJsonObject {
                            put("cx", (face.centerX / width).toDouble())
                            put("w", (face.width / width).toDouble())
                            runCatching { mouthOpening(frame, face) }.getOrNull()?.let { put("open", it) }
                        },
                    )
                }
            }
            frame.release()
            json.toString()
        }.getOrDefault("[]")
    }

    /** Sama dengan Android: tiga potongan persegi yang saling tumpang, lalu potongan setengah ukuran bila kosong. */
    private fun faces(frame: Mat): List<FaceBox> {
        val w = frame.cols()
        val h = frame.rows()
        val side = min(w, h)
        val found = squares(w, h, side, 3).flatMap { (x, y) -> detectSquare(frame, x, y, side) }.toMutableList()
        if (found.isEmpty() && side >= 256) {
            val half = side / 2
            for ((x, y) in squares(w, h, half, if (w >= h) 5 else 3, rows = 2)) found += detectSquare(frame, x, y, half)
        }
        return suppress(found)
    }

    private fun squares(w: Int, h: Int, side: Int, count: Int, rows: Int = 1): List<Pair<Int, Int>> {
        fun spread(length: Int, n: Int): List<Int> =
            if (length <= side || n <= 1) listOf(maxOf(0, (length - side) / 2)) else (0 until n).map { (length - side) * it / (n - 1) }.distinct()
        val along = if (w >= h) spread(w, count) else spread(h, count)
        val across = if (w >= h) spread(h, rows) else spread(w, rows)
        return along.flatMap { a -> across.map { b -> if (w >= h) a to b else b to a } }
    }

    /** Menjalankan [net] pada potongan persegi frame; hasil = semua keluaran sebagai FloatArray. */
    private fun run(net: Net, frame: Mat, left: Float, top: Float, side: Float, size: Int, signed: Boolean): List<FloatArray> {
        // Potong + skala dengan transformasi affine; bagian di luar frame hitam (seperti Canvas Android).
        val scale = size / side
        val transform = Mat(2, 3, CvType.CV_64F).apply {
            put(0, 0, scale.toDouble(), 0.0, (-left * scale).toDouble())
            put(1, 0, 0.0, scale.toDouble(), (-top * scale).toDouble())
        }
        val crop = Mat()
        Imgproc.warpAffine(frame, crop, transform, Size(size.toDouble(), size.toDouble()), Imgproc.INTER_LINEAR, Core.BORDER_CONSTANT, Scalar(0.0, 0.0, 0.0))
        transform.release()
        val blob = if (signed) {
            Dnn.blobFromImage(crop, 1 / 127.5, Size(size.toDouble(), size.toDouble()), Scalar(127.5, 127.5, 127.5), false, false)
        } else {
            Dnn.blobFromImage(crop, 1 / 255.0, Size(size.toDouble(), size.toDouble()), Scalar(0.0, 0.0, 0.0), false, false)
        }
        crop.release()
        net.setInput(blob)
        val outputs = ArrayList<Mat>()
        net.forward(outputs, net.unconnectedOutLayersNames)
        blob.release()
        return outputs.map { mat ->
            val flat = mat.reshape(1, 1)
            FloatArray(flat.total().toInt()).also { flat.get(0, 0, it); mat.release() }
        }
    }

    private fun detectSquare(frame: Mat, left: Int, top: Int, side: Int): List<FaceBox> {
        val net = detector ?: model("face_detector.tflite").also { detector = it }
        val outputs = run(net, frame, left.toFloat(), top.toFloat(), side.toFloat(), DETECTOR_SIZE, signed = true)
        val boxes = outputs.first { it.size == ANCHORS.size / 2 * 16 }
        val scores = outputs.first { it.size == ANCHORS.size / 2 }
        val result = ArrayList<FaceBox>()
        val scale = side / DETECTOR_SIZE.toFloat()
        for (i in scores.indices) {
            val score = 1f / (1f + exp(-scores[i].coerceIn(-100f, 100f)))
            if (score < MIN_SCORE) continue
            val o = i * 16
            val cx = boxes[o] / DETECTOR_SIZE + ANCHORS[i * 2]
            val cy = boxes[o + 1] / DETECTOR_SIZE + ANCHORS[i * 2 + 1]
            val bw = boxes[o + 2] / DETECTOR_SIZE
            val bh = boxes[o + 3] / DETECTOR_SIZE
            if (bw <= 0f || bh <= 0f) continue
            result += FaceBox(left + (cx - bw / 2) * DETECTOR_SIZE * scale, top + (cy - bh / 2) * DETECTOR_SIZE * scale, bw * DETECTOR_SIZE * scale, bh * DETECTOR_SIZE * scale, score)
        }
        return result
    }

    /** Non-maximum suppression berbobot seperti MediaPipe (sama dengan Android). */
    private fun suppress(boxes: List<FaceBox>): List<FaceBox> {
        val remaining = boxes.sortedByDescending { it.score }.toMutableList()
        val result = ArrayList<FaceBox>()
        while (remaining.isNotEmpty()) {
            val best = remaining[0]
            val group = remaining.filter { it.iou(best) > NMS_IOU }
            remaining.removeAll(group)
            val total = group.sumOf { it.score.toDouble() }.toFloat()
            fun avg(value: (FaceBox) -> Float) = group.sumOf { (value(it) * it.score).toDouble() }.toFloat() / total
            result += FaceBox(avg { it.x }, avg { it.y }, avg { it.width }, avg { it.height }, best.score)
        }
        return result
    }

    /** Bukaan mulut: jarak bibir atas–bawah dibagi lebar mulut; wajah dipotong persegi 1,5× kotaknya (sama dengan Android). */
    private fun mouthOpening(frame: Mat, face: FaceBox): Double? {
        val net = landmarks ?: model("face_landmarks_detector.tflite").also { landmarks = it }
        val side = max(face.width, face.height) * 1.5f
        val points = run(net, frame, face.centerX - side / 2, face.centerY - side / 2, side, LANDMARK_SIZE, signed = false)
            .firstOrNull { it.size >= 468 * 3 } ?: return null
        fun distance(a: Int, b: Int): Double =
            hypot((points[a * 3] - points[b * 3]).toDouble(), (points[a * 3 + 1] - points[b * 3 + 1]).toDouble())
        val width = distance(61, 291)
        return if (width > 1.0) distance(13, 14) / width else null
    }
}
