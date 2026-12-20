import java.net.URI
import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.library)
}

// LiteRT 2.5.0 has Kotlin 2.4 metadata, which the Kotlin 2.2 compiler of this project cannot read. This
// module is Java only and does not expose LiteRT, so the app never compiles against it.
android {
    namespace = "com.patchbrush.migan"
    compileSdk = 37
    enableKotlin = false

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

abstract class DownloadModel : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:Input
    abstract val fileName: Property<String>

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun download() {
        val bytes = URI(url.get()).toURL().openConnection().run {
            connectTimeout = 30_000
            readTimeout = 60_000
            getInputStream().use { it.readBytes() }
        }
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        if (actual != sha256.get()) throw GradleException("${url.get()} has SHA-256 $actual instead of ${sha256.get()}")
        assets.get().file(fileName.get()).asFile.writeBytes(bytes)
    }
}

val downloadModel = tasks.register<DownloadModel>("downloadModel") {
    description = "Downloads the MI-GAN model (MIT licence)."
    url = "https://huggingface.co/litert-community/MI-GAN-512-Places2-LiteRT/resolve/179a35d8e8a518f6253f9c42fc9b412c6438cf7c/migan_fp16.tflite"
    sha256 = "ef53f8dca69e5ce29629441128322c4d9a0a527b2a043703e0ab497f2463c25f"
    fileName = "migan.tflite"
}

val downloadMagicTouch = tasks.register<DownloadModel>("downloadMagicTouch") {
    description = "Downloads the MagicTouch model (Apache-2.0 licence)."
    url = "https://storage.googleapis.com/mediapipe-models/interactive_segmenter/magic_touch/float32/1/magic_touch.tflite"
    sha256 = "e24338a717c1b7ad8d159666677ef400babb7f33b8ad60c4d96db4ecf694cd25"
    fileName = "magic_touch.tflite"
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(downloadModel, DownloadModel::assets)
        variant.sources.assets?.addGeneratedSourceDirectory(downloadMagicTouch, DownloadModel::assets)
    }
}

dependencies {
    implementation(libs.litert)
    implementation(libs.litert.gpu)
}
