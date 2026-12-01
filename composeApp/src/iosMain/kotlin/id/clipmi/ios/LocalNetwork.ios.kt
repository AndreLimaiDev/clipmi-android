package id.clipmi.ios

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.INET_ADDRSTRLEN
import platform.posix.freeifaddrs
import platform.posix.getifaddrs
import platform.posix.ifaddrs
import platform.posix.inet_ntop
import platform.posix.sockaddr_in

/** getifaddrs: alamat IPv4 tiap antarmuka (Wi-Fi en0, hotspot bridge, dll.). */
@OptIn(ExperimentalForeignApi::class)
actual fun localIpv4Addresses(): List<String> = memScoped {
    val head = alloc<CPointerVar<ifaddrs>>()
    if (getifaddrs(head.ptr) != 0) return@memScoped emptyList()
    val result = mutableListOf<String>()
    try {
        var cursor = head.value
        while (cursor != null) {
            val entry = cursor.pointed
            val address = entry.ifa_addr
            if (address != null && address.pointed.sa_family.toInt() == AF_INET) {
                val buffer = allocArray<ByteVar>(INET_ADDRSTRLEN)
                val sin = address.reinterpret<sockaddr_in>()
                if (inet_ntop(AF_INET, sin.pointed.sin_addr.ptr, buffer, INET_ADDRSTRLEN.convert()) != null) result += buffer.toKString()
            }
            cursor = entry.ifa_next
        }
    } finally {
        freeifaddrs(head.value)
    }
    result.filter { !it.startsWith("127.") && !it.startsWith("169.254.") }.distinct()
}
