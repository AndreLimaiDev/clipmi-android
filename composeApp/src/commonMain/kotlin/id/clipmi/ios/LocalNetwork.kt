package id.clipmi.ios

/** Alamat IPv4 perangkat ini di jaringan lokal (Wi-Fi, hotspot, kabel), tanpa loopback dan link-local. */
expect fun localIpv4Addresses(): List<String>

/** Nama perangkat ini di daftar "Perangkat terpasang" perangkat utama (mis. nama komputer, "iPad"). */
expect fun syncDeviceName(): String

/** Perangkat ini bisa menjadi perangkat utama sinkron (iPhone/iPad: server + kamera); desktop tidak. */
expect val canHostSync: Boolean
