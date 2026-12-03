package id.clipmi.ios

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// Padanan desktop (Windows/Mac) fungsi file di Platform.kt. Path memakai garis miring biasa, juga di Windows.

actual fun readText(path: String): String? = File(path).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

actual fun readBytes(path: String): ByteArray? = File(path).takeIf { it.isFile }?.let { runCatching { it.readBytes() }.getOrNull() }

actual fun writeText(path: String, text: String) {
    File(path).apply { parentFile?.mkdirs() }.writeText(text)
}

actual fun writeBytes(path: String, bytes: ByteArray) {
    File(path).apply { parentFile?.mkdirs() }.writeBytes(bytes)
}

actual fun createDirectory(path: String) {
    File(path).mkdirs()
}

actual fun nowMillis(): Long = System.currentTimeMillis()

actual fun fileSize(path: String): Long = File(path).takeIf { it.isFile }?.length() ?: 0L

actual fun removeItem(path: String) {
    File(path).deleteRecursively()
}

actual fun copyItem(from: String, to: String) {
    File(to).parentFile?.mkdirs()
    Files.copy(File(from).toPath(), File(to).toPath(), StandardCopyOption.REPLACE_EXISTING)
}

actual fun listDirectory(path: String): List<String> = File(path).list()?.toList().orEmpty()

actual fun moveItem(from: String, to: String) {
    File(to).parentFile?.mkdirs()
    Files.move(File(from).toPath(), File(to).toPath(), StandardCopyOption.REPLACE_EXISTING)
}

actual fun directorySize(path: String): Long = File(path).walkTopDown().filter { it.isFile }.sumOf { it.length() }

actual fun freeSpace(path: String): Long = generateSequence(File(path).absoluteFile) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0L

/**
 * Desktop, FFmpeg LGPL (tanpa libx264, sama dengan HP). Mac: VideoToolbox (hardware, atau software Apple). Windows:
 * NVENC, AMF, lalu Media Foundation hardware (encoder Intel/AMD/NVIDIA lewat Windows) dan terakhir encoder software
 * Microsoft yang selalu ada di Windows 10/11. Encoder yang gagal dilewati renderer.
 */
actual fun videoEncoders(): List<List<String>> {
    val mac = System.getProperty("os.name").startsWith("Mac")
    return if (mac) {
        listOf(
            listOf("-c:v", "h264_videotoolbox", "-pix_fmt", "yuv420p"),
            listOf("-c:v", "h264_videotoolbox", "-allow_sw", "1", "-pix_fmt", "yuv420p"),
        )
    } else {
        listOf(
            listOf("-c:v", "h264_nvenc", "-pix_fmt", "yuv420p"),
            listOf("-c:v", "h264_amf", "-pix_fmt", "yuv420p"),
            listOf("-c:v", "h264_mf", "-hw_encoding", "1", "-pix_fmt", "nv12"),
            listOf("-c:v", "h264_mf", "-pix_fmt", "nv12"),
        )
    }
}

actual val ffmpegHasXstack: Boolean = true
