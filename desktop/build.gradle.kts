import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

val onnxRuntime: Configuration by configurations.creating

/** The jars of `runtime` in one, with only the native library of `system`. */
abstract class SystemJar @Inject constructor(archives: ArchiveOperations) : Jar() {
    @get:InputFiles
    abstract val runtime: ConfigurableFileCollection

    @get:Input
    abstract val system: Property<String>

    init {
        from(runtime.elements.map { files -> files.map { archives.zipTree(it.asFile) } })
        val native = system.map { "ai/onnxruntime/native/$it/" }
        exclude { it.path.startsWith("ai/onnxruntime/native/") && !it.path.startsWith(native.get()) }
    }
}

// ONNX Runtime has its library for every system, 191 MB unpacked; the package is built for this machine.
val onnxRuntimeJar = tasks.register<SystemJar>("onnxRuntimeJar") {
    runtime.from(onnxRuntime)
    system = "linux-" + if (System.getProperty("os.arch") == "aarch64") "aarch64" else "x64"
    archiveFileName = "onnxruntime-linux.jar"
    destinationDirectory = layout.buildDirectory.dir("onnxruntime")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ui"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    // Dispatchers.Main on the desktop, which the editor model runs on.
    implementation(libs.kotlinx.coroutines.swing)
    // Runs MI-GAN, which LiteRT cannot do on the desktop.
    onnxRuntime(libs.onnxruntime)
    implementation(files(onnxRuntimeJar))
    testImplementation(libs.junit)
}

// The same as in :migan, for a file that goes into the resources.
abstract class DownloadModel : DefaultTask() {
    @get:Input
    abstract val url: Property<String>

    @get:Input
    abstract val sha256: Property<String>

    @get:Input
    abstract val fileName: Property<String>

    @get:OutputDirectory
    abstract val folder: DirectoryProperty

    @TaskAction
    fun download() {
        val bytes = URI(url.get()).toURL().openConnection().run {
            connectTimeout = 30_000
            readTimeout = 60_000
            getInputStream().use { it.readBytes() }
        }
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        if (actual != sha256.get()) throw GradleException("${url.get()} has SHA-256 $actual instead of ${sha256.get()}")
        folder.get().file(fileName.get()).asFile.writeBytes(bytes)
    }
}

// The generator of the official migan_pipeline_v2.onnx, without the steps around it, which core does.
val downloadModel = tasks.register<DownloadModel>("downloadModel") {
    description = "Downloads the MI-GAN model (MIT licence)."
    url = "https://huggingface.co/FreeHugsForRobots/ps-inpaint-migan/resolve/42eef60d02d0736f0edf7574ebbeba6802d9f533/migan-512-generator.onnx"
    sha256 = "40b78086443a1104b6aa47b19f91fd8679857ae1583e3730d72d6298f1a232f6"
    fileName = "migan.onnx"
    folder = layout.buildDirectory.dir("generated/model")
}

sourceSets.main {
    resources.srcDir(downloadModel)
}

tasks.test {
    System.getProperty("screenshotDir")?.let { systemProperty("screenshotDir", it) }
}

compose.desktop {
    application {
        mainClass = "com.patchbrush.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Deb)
            packageName = "patchbrush"
            packageVersion = "0.1.0"
            description = "Raster image editor"
            vendor = "Sigura"
            licenseFile.set(rootProject.file("LICENSE"))
            linux {
                debMaintainer = "Sigura@users.noreply.github.com"
                debPackageVersion = "0.1.0+" + (project.findProperty("gitHash") as? String ?: "dev")
                menuGroup = "Graphics"
                appCategory = "graphics"
                shortcut = true
                // Lists the app under "Open with" in file managers. Matches the formats DesktopImages.kt reads.
                fileAssociation("image/png", "png", "PNG image")
                fileAssociation("image/jpeg", "jpg", "JPEG image")
                fileAssociation("image/jpeg", "jpeg", "JPEG image")
                fileAssociation("image/webp", "webp", "WebP image")
                fileAssociation("image/bmp", "bmp", "BMP image")
                fileAssociation("image/gif", "gif", "GIF image")
            }
        }
    }
}

// jpackage's launcher entry passes no file to the app, so "Open with" in a file manager started it without the image.
// Compose gives jpackage no way to replace the entry: the package is unpacked and built again with it fixed.
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask>().configureEach {
    val output = destinationDir
    doLast {
        fun run(vararg command: String) {
            if (ProcessBuilder(*command).inheritIO().start().waitFor() != 0) throw GradleException("${command.joinToString(" ")} failed")
        }
        for (deb in output.get().asFile.listFiles { f -> f.extension == "deb" }.orEmpty()) {
            val tree = temporaryDir.resolve("deb").apply { deleteRecursively() }
            run("dpkg-deb", "--raw-extract", deb.path, tree.path)
            val entry = tree.resolve("opt").walk().single { it.isFile && it.extension == "desktop" }
            entry.writeText(
                entry.readLines().joinToString("\n", postfix = "\n") {
                    when {
                        it.startsWith("Exec=") -> "${it.substringBefore(" %")} %F"
                        it.startsWith("Name=") -> "Name=Patchbrush\nGenericName=Image Editor"
                        else -> it
                    }
                },
            )
            run("dpkg-deb", "--root-owner-group", "--build", tree.path, deb.path)
            tree.deleteRecursively()
        }
    }
}
