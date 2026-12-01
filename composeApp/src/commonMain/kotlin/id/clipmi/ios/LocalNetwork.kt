package id.clipmi.ios

/** Alamat IPv4 perangkat ini di jaringan lokal (Wi-Fi, hotspot, kabel), tanpa loopback dan link-local. */
expect fun localIpv4Addresses(): List<String>
