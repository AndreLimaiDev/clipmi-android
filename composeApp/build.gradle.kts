// Aplikasi ClipMI iOS dan desktop (Compose Multiplatform). iOS dibangun di macOS (CI): framework ComposeApp dipakai
// proyek Xcode di iosApp/; bagian khusus iOS (Python + yt-dlp, AVFoundation) di Swift lewat MediaEngine. Desktop
// (Windows/Mac, JVM, -Pclipmi.desktop): MediaEngine ditulis di Kotlin (FFmpeg dan yt-dlp sebagai proses).
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// iOS ikut di Mac, kecuali build desktop saja (CI paket .dmg tidak butuh Kotlin/Native).
val iosEnabled = (System.getProperty("os.name").startsWith("Mac") && !providers.gradleProperty("clipmi.desktop").isPresent) ||
    providers.gradleProperty("clipmi.ios").isPresent
val desktopEnabled = providers.gradleProperty("clipmi.desktop").isPresent

// --- Desktop: platform tempat Gradle berjalan (paket .msi dibangun di Windows, .dmg di Mac) ---
val hostOs = System.getProperty("os.name").lowercase()
val hostArm = System.getProperty("os.arch").let { it == "aarch64" || it.startsWith("arm") }
val hostWindows = hostOs.contains("win")
val hostMac = hostOs.contains("mac")
/** Nama folder sumber daya Compose per platform (windows-x64, macos-x64, macos-arm64). */
val desktopTarget = when {
    hostWindows -> "windows-x64"
    hostMac -> if (hostArm) "macos-arm64" else "macos-x64"
    else -> "linux-x64"
}
/** Folder hasil native/build-desktop.sh (clipmi_desktop + ffmpeg/ffprobe). */
val desktopNativeOut = rootProject.file("native/out/" + when {
    hostWindows -> "desktop-windows-x64"
    hostMac -> if (hostArm) "desktop-mac-arm64" else "desktop-mac-x64"
    else -> "desktop-linux-x64"
})

// OpenCV (org.openpnp) membawa library native semua platform (110 MB); paket desktop hanya butuh milik platformnya.
val opencvFull: Configuration by configurations.creating { isTransitive = false }
val opencvNativeDir = when {
    hostWindows -> "nu/pattern/opencv/windows/x86_64/"
    hostMac -> if (hostArm) "nu/pattern/opencv/osx/ARMv8/" else "nu/pattern/opencv/osx/x86_64/"
    else -> "nu/pattern/opencv/linux/x86_64/"
}
val opencvSlim = tasks.register<Jar>("opencvSlim") {
    from({ zipTree(opencvFull.singleFile) }) {
        exclude { e ->
            val path = e.relativePath.pathString
            path.startsWith("nu/pattern/opencv/") && Regex("\\.(dll|so|dylib)$").containsMatchIn(path) && !path.startsWith(opencvNativeDir)
        }
        exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA")
    }
    destinationDirectory.set(layout.buildDirectory.dir("opencv"))
    archiveFileName.set("opencv-4.9.0-$desktopTarget.jar")
}
if (desktopEnabled) dependencies { opencvFull(libs.opencv.desktop) }

kotlin {
    if (iosEnabled) {
        iosArm64 {
            binaries.framework {
                baseName = "ComposeApp"
                // Dinamis: framework membawa sendiri semua library sistem yang dipakai Compose (Metal, UIKit, dll.).
                isStatic = false
            }
        }
    }
    if (desktopEnabled) jvm("desktop")

    sourceSets {
        commonMain {
            dependencies {
                implementation(project(":core"))
                implementation(project(":shared"))
                implementation(project(":ui"))
                implementation(libs.cmp.runtime)
                implementation(libs.cmp.foundation)
                implementation(libs.cmp.ui)
                implementation(libs.cmp.material3)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                // Gestur usap kembali iOS (NavigationBackHandler); versi yang sama dengan yang dibawa CMP ui 1.12.2.
                implementation("org.jetbrains.androidx.navigationevent:navigationevent-compose:1.1.0")
            }
        }
        if (desktopEnabled) {
            getByName("desktopMain") {
                dependencies {
                    implementation(compose.desktop.currentOs)
                    implementation(libs.kotlinx.coroutines.swing)
                    implementation(files(opencvSlim))
                }
            }
            // Tes: QR sinkron dari qrose dirender lalu dibaca ZXing (pembaca yang sama dengan pemindai di HP).
            getByName("desktopTest") {
                dependencies {
                    implementation(kotlin("test"))
                    implementation(libs.qrose)
                    implementation(libs.zxing.core)
                }
            }
        }
    }
}

if (desktopEnabled) {
    // Sumber daya paket: font render dan antarmuka (sama dengan Android), lalu per platform library native
    // (clipmi_desktop), ffmpeg/ffprobe LGPL (native/build-desktop.sh), serta yt-dlp dan deno (native/desktop-tools.sh).
    val prepareDesktopResources = tasks.register<Sync>("prepareDesktopResources") {
        into(layout.buildDirectory.dir("desktop-resources"))
        from(rootProject.file("app/src/main/assets/fonts")) { into("common/fonts") }
        from(rootProject.file("app/src/main/assets/quran")) { into("common/quran") }
        from(rootProject.file("app/src/main/res/font")) { into("common/font") }
        from(rootProject.file("native/desktop/licenses")) { into("common/licenses") }
        from(desktopNativeOut) {
            include("clipmi_desktop.dll", "libclipmi_desktop.dylib", "bin/**")
            into(desktopTarget)
        }
        from(rootProject.file("native/out/desktop-tools/$desktopTarget")) { into(desktopTarget) }
    }
    tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(prepareDesktopResources) }

    compose.desktop {
        application {
            mainClass = "id.clipmi.desktop.MainKt"
            // Uji backend grafis Skia: -Pclipmi.renderApi=OPENGL | DIRECT3D | SOFTWARE (bawaan Windows di Main.kt: OPENGL).
            providers.gradleProperty("clipmi.renderApi").orNull?.let { jvmArgs += "-Dskiko.renderApi=$it" }
            // Catatan kelancaran pratinjau ke <data>/cache/preview.log (diagnosis): -Pclipmi.previewLog
            if (providers.gradleProperty("clipmi.previewLog").isPresent) jvmArgs += "-Dclipmi.previewLog=1"
            nativeDistributions {
                targetFormats(TargetFormat.Msi, TargetFormat.Dmg)
                packageName = "ClipMI"
                // MSI/DMG: MAJOR.MINOR.BUILD, MAJOR > 0. Rilis: -Pclipmi.desktopVersion=1.0.1
                packageVersion = providers.gradleProperty("clipmi.desktopVersion").getOrElse("1.0.0")
                description = "Clipping kajian menjadi klip vertikal"
                vendor = "ClipMI"
                copyright = "ClipMI"
                appResourcesRootDir.set(layout.buildDirectory.dir("desktop-resources"))
                // Modul Java (runtime dipangkas jlink; hasil suggestRuntimeModules + TLS dan aksesibilitas).
                modules("java.desktop", "java.instrument", "java.net.http", "java.prefs", "jdk.unsupported", "jdk.crypto.ec", "jdk.accessibility")
                windows {
                    iconFile.set(project.file("desktop-icons/clipmi.ico"))
                    menuGroup = "ClipMI"
                    shortcut = true
                    // Dipasang per pengguna (%LOCALAPPDATA%), tanpa izin administrator.
                    perUserInstall = true
                    dirChooser = false
                    // Tetap sama di semua versi: pemasang versi baru menggantikan versi lama.
                    upgradeUuid = "2fe01293-c325-4fb2-928c-31921d5019a0"
                }
                macOS {
                    bundleID = "id.clipmi.desktop"
                    dockName = "ClipMI"
                    project.file("desktop-icons/clipmi.icns").takeIf { it.isFile }?.let { iconFile.set(it) }
                }
            }
        }
    }
}
