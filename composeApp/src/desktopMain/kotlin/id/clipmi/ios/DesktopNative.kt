package id.clipmi.ios

import java.io.File

/**
 * Library native desktop (native/build-desktop.sh): libass untuk pratinjau subtitle dan lebar teks FreeType yang sama
 * dengan render, dari kode C yang sama dengan Android dan iOS. [available] false bila library tidak ditemukan; pemanggil
 * lalu memakai cadangan (tanpa lapisan subtitle, lebar teks AWT).
 */
object DesktopNative {
    val available: Boolean by lazy {
        val name = when {
            DesktopPaths.isWindows -> "clipmi_desktop.dll"
            DesktopPaths.isMac -> "libclipmi_desktop.dylib"
            else -> "libclipmi_desktop.so"
        }
        val candidates = listOfNotNull(
            System.getProperty("compose.application.resources.dir")?.let { File(it, name) },
            DesktopPaths.repoFile("native/out/desktop-${if (DesktopPaths.isWindows) "windows" else if (DesktopPaths.isMac) "mac" else "linux"}-${if (System.getProperty("os.arch").let { it == "aarch64" || it.startsWith("arm") }) "arm64" else "x64"}/$name"),
        )
        val file = candidates.firstOrNull { it.isFile } ?: return@lazy false
        runCatching { System.load(file.absolutePath) }.isSuccess
    }

    @JvmStatic external fun assCreate(width: Int, height: Int, fontsDir: String): Long
    @JvmStatic external fun assLoad(handle: Long, data: ByteArray): Boolean
    @JvmStatic external fun assRender(handle: Long, timeMs: Long, pixels: ByteArray, width: Int, height: Int, clear: Boolean): Int
    @JvmStatic external fun assDestroy(handle: Long)
    @JvmStatic external fun textWidth(path: String, points: Double, text: ByteArray): Double
}
