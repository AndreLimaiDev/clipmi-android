package id.clipmi.android.domain

import android.content.Context
import id.clipmi.core.broll.QuranText

/** Teks Al-Qur'an dan terjemahan Tanzil dari `assets/quran`, dibaca sekali lalu disimpan di memori. */
object QuranAssets {
    @Volatile private var cached: QuranText? = null

    /** Null bila berkas aset rusak atau tidak ada (kartu ayat tidak dirender). Panggil di luar thread utama. */
    fun load(context: Context): QuranText? = cached ?: synchronized(this) {
        cached ?: runCatching {
            fun read(name: String) = context.assets.open("quran/$name").use { it.readBytes().decodeToString() }
            QuranText.parse(read(QuranText.ARABIC_FILE), read(QuranText.TRANSLATION_FILE))
        }.getOrNull().also { cached = it }
    }
}
