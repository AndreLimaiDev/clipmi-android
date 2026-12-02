package id.clipmi.ios

import java.net.Inet4Address
import java.net.NetworkInterface

actual fun localIpv4Addresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback && !it.isVirtual }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .filter { it.isSiteLocalAddress }
        .mapNotNull { it.hostAddress }
        .distinct()
}.getOrDefault(emptyList())

actual fun syncDeviceName(): String {
    val host = System.getenv("COMPUTERNAME") ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()
    val os = if (System.getProperty("os.name").startsWith("Mac")) "Mac" else "Windows"
    return listOfNotNull(os, host?.takeIf { it.isNotBlank() }).joinToString(" · ")
}

actual val canHostSync: Boolean = false
