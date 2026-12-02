package id.clipmi.ios

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.SOCK_DGRAM
import platform.posix.close
import platform.posix.connect
import platform.posix.getsockname
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.UIKit.UIDevice

/**
 * Alamat IPv4 yang dipakai iPhone di jaringan lokal: soket UDP "disambungkan" ke alamat luar (tanpa mengirim paket),
 * lalu alamat lokal pilihan sistem dibaca (getsockname). Hanya fungsi soket POSIX dasar.
 */
@OptIn(ExperimentalForeignApi::class)
actual fun localIpv4Addresses(): List<String> = memScoped {
    val fd = socket(AF_INET, SOCK_DGRAM, 0)
    if (fd < 0) return@memScoped emptyList()
    try {
        val target = alloc<sockaddr_in>()
        target.sin_family = AF_INET.convert()
        // Port 53 dan 8.8.8.8 dalam urutan byte jaringan (big-endian) pada CPU little-endian.
        target.sin_port = 0x3500.convert()
        target.sin_addr.s_addr = 0x08080808u
        if (connect(fd, target.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) != 0) return@memScoped emptyList()
        val local = alloc<sockaddr_in>()
        val length = alloc<socklen_tVar>()
        length.value = sizeOf<sockaddr_in>().convert()
        if (getsockname(fd, local.ptr.reinterpret(), length.ptr) != 0) return@memScoped emptyList()
        val raw = local.sin_addr.s_addr
        val ip = (0 until 4).joinToString(".") { ((raw shr (8 * it)) and 0xffu).toString() }
        listOf(ip).filter { !it.startsWith("127.") && !it.startsWith("169.254.") && it != "0.0.0.0" }
    } finally {
        close(fd)
    }
}

/** Nama perangkat dari iOS (sejak iOS 16 umumnya "iPhone"/"iPad" tanpa izin khusus). */
actual fun syncDeviceName(): String = UIDevice.currentDevice.name.ifBlank { UIDevice.currentDevice.model }

actual val canHostSync: Boolean = true
