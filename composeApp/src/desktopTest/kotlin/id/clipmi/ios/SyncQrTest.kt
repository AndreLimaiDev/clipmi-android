package id.clipmi.ios

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import id.clipmi.android.data.sync.QrPairing
import id.clipmi.android.data.sync.SyncCrypto
import io.github.alexzhirkevich.qrose.rememberQrCodePainter
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.test.Test
import kotlin.test.assertEquals

/** QR yang tampil di layar laptop/iPhone (qrose) terbaca oleh ZXing, pembaca yang dipakai pemindai HP Android. */
class SyncQrTest {
    @Test
    fun followerQrIsReadableByPhoneScanner() {
        val text = QrPairing.text("3f2a9c4d1e0b7a6c5d4e3f2a", SyncCrypto.randomBytes(16))
        val scene = ImageComposeScene(320, 320, Density(1f)) {
            Box(Modifier.fillMaxSize().background(Color.White).padding(20.dp)) {
                Image(rememberQrCodePainter(text), contentDescription = null, modifier = Modifier.fillMaxSize())
            }
        }
        // Beberapa frame: painter qrose menggambar setelah komposisi pertama.
        scene.render(0)
        val image = scene.render(100_000_000)
        val bitmap = Bitmap().apply { allocPixels(ImageInfo(image.width, image.height, ColorType.BGRA_8888, ColorAlphaType.PREMUL)) }
        image.readPixels(bitmap)
        val bytes = bitmap.readPixels()!!
        val pixels = IntArray(image.width * image.height) { i ->
            val o = i * 4
            (0xff shl 24) or ((bytes[o + 2].toInt() and 0xff) shl 16) or ((bytes[o + 1].toInt() and 0xff) shl 8) or (bytes[o].toInt() and 0xff)
        }
        scene.close()
        val decoded = QRCodeReader().decode(
            BinaryBitmap(HybridBinarizer(RGBLuminanceSource(image.width, image.height, pixels))),
            mapOf(DecodeHintType.TRY_HARDER to true),
        ).text
        assertEquals(text, decoded)
    }
}
