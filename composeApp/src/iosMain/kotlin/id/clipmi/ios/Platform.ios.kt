package id.clipmi.ios

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import platform.posix.memcpy

@OptIn(ExperimentalForeignApi::class)
actual fun readText(path: String): String? = NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)

@OptIn(ExperimentalForeignApi::class)
actual fun readBytes(path: String): ByteArray? {
    val data = NSData.dataWithContentsOfFile(path) ?: return null
    val size = data.length.toInt()
    val bytes = ByteArray(size)
    if (size > 0) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
    return bytes
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual fun writeBytes(path: String, bytes: ByteArray) {
    val data = if (bytes.isEmpty()) NSData() else bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
    data.writeToFile(path, atomically = true)
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual fun writeText(path: String, text: String) {
    NSString.create(string = text).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
}

@OptIn(ExperimentalForeignApi::class)
actual fun createDirectory(path: String) {
    NSFileManager.defaultManager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
}

actual fun nowMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

@OptIn(ExperimentalForeignApi::class)
actual fun fileSize(path: String): Long =
    (NSFileManager.defaultManager.attributesOfItemAtPath(path, null)?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L

@OptIn(ExperimentalForeignApi::class)
actual fun removeItem(path: String) {
    NSFileManager.defaultManager.removeItemAtPath(path, null)
}

@OptIn(ExperimentalForeignApi::class)
actual fun copyItem(from: String, to: String) {
    NSFileManager.defaultManager.removeItemAtPath(to, null)
    NSFileManager.defaultManager.copyItemAtPath(from, to, null)
}

/** Semua file biasa di bawah [path] (rekursif), sebagai path relatif dengan garis miring. */
@OptIn(ExperimentalForeignApi::class)
fun allFiles(path: String): List<String> =
    NSFileManager.defaultManager.subpathsOfDirectoryAtPath(path, null)?.mapNotNull { it as? String }.orEmpty().filter { relative ->
        NSFileManager.defaultManager.attributesOfItemAtPath("$path/$relative", null)?.get(NSFileType) == NSFileTypeRegular
    }

@OptIn(ExperimentalForeignApi::class)
actual fun listDirectory(path: String): List<String> =
    NSFileManager.defaultManager.contentsOfDirectoryAtPath(path, null)?.mapNotNull { it as? String }.orEmpty()

@OptIn(ExperimentalForeignApi::class)
actual fun moveItem(from: String, to: String) {
    NSFileManager.defaultManager.removeItemAtPath(to, null)
    NSFileManager.defaultManager.moveItemAtPath(from, to, null)
}

actual fun directorySize(path: String): Long = allFiles(path).sumOf { fileSize("$path/$it") }

@OptIn(ExperimentalForeignApi::class)
actual fun freeSpace(path: String): Long =
    (NSFileManager.defaultManager.attributesOfFileSystemForPath(path, null)?.get(platform.Foundation.NSFileSystemFreeSize) as? NSNumber)?.longLongValue ?: 0L

/** VideoToolbox (encoder hardware iPhone): nv12 dulu, lalu yuv420p. */
actual fun videoEncoders(): List<List<String>> = listOf(
    listOf("-c:v", "h264_videotoolbox", "-pix_fmt", "nv12"),
    listOf("-c:v", "h264_videotoolbox", "-pix_fmt", "yuv420p"),
)

actual val ffmpegHasXstack: Boolean = false
