import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.net.URI
import java.net.URLClassLoader
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.imageio.ImageIO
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

/** The launcher icon of the Android app on a rounded square, for the package and the window. */
abstract class AppIcon : DefaultTask() {
    @get:OutputDirectory
    abstract val folder: DirectoryProperty

    @TaskAction
    fun draw() {
        val size = 512
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        // The `brand` colour of app/src/main/res/values/colors.xml.
        g.color = Color(0x2D, 0x5B, 0x8A)
        val inset = 16.0
        g.fill(RoundRectangle2D.Double(inset, inset, size - 2 * inset, size - 2 * inset, 192.0, 192.0))
        // ic_launcher_foreground.xml draws in 108 units, of which a launcher shows the middle 72.
        val unit = (size - 2 * inset) / 72
        fun at(v: Double) = inset + (v - 18) * unit
        g.color = Color.WHITE
        g.stroke = BasicStroke((4 * unit).toFloat())
        g.draw(Rectangle2D.Double(at(36.0), at(36.0), 36 * unit, 36 * unit))
        g.fill(Ellipse2D.Double(at(44.0), at(44.0), 20 * unit, 20 * unit))
        g.dispose()
        ImageIO.write(image, "png", folder.get().file("patchbrush.png").asFile)
    }
}

val appIcon = tasks.register<AppIcon>("appIcon") {
    folder = layout.buildDirectory.dir("generated/icon")
}

sourceSets.main {
    resources.srcDir(downloadModel)
    resources.srcDir(appIcon)
}

tasks.test {
    System.getProperty("screenshotDir")?.let { systemProperty("screenshotDir", it) }
}

// Some jpackage versions add a Debian revision (0.1.0-1), which dpkg sorts above 0.1.0: the package below is rebuilt with this one.
val debVersion = "0.1.0"

compose.desktop {
    application {
        mainClass = "com.patchbrush.desktop.MainKt"

        buildTypes.release.proguard {
            configurationFiles.from(project.file("proguard-rules.pro"))
            // Optimisation wrote classes the JVM rejected the first time they were used (okio's JvmSystemFileSystem).
            optimize = false
        }

        nativeDistributions {
            targetFormats(TargetFormat.Deb)
            packageName = "patchbrush"
            packageVersion = debVersion
            description = "Raster image editor"
            vendor = "Sigura"
            licenseFile.set(rootProject.file("LICENSE"))
            linux {
                debMaintainer = "Sigura@users.noreply.github.com"
                menuGroup = "Graphics"
                appCategory = "graphics"
                shortcut = true
                iconFile.set(appIcon.flatMap { it.folder.file("patchbrush.png") })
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
    val version = debVersion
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
            val control = tree.resolve("DEBIAN/control")
            val fields = control.readLines().map { if (it.startsWith("Version:")) "Version: $version" else it }
            control.writeText(fields.joinToString("\n", postfix = "\n"))
            fun field(name: String) = fields.single { it.startsWith("$name:") }.substringAfter(':').trim()
            deb.delete()
            run("dpkg-deb", "--root-owner-group", "--build", tree.path, deb.resolveSibling("${field("Package")}_${version}_${field("Architecture")}.deb").path)
            tree.deleteRecursively()
        }
    }
}

// Classes ProGuard wrote wrong fail only when they are first used, often on a screen a smoke test never opens.
tasks.withType<org.jetbrains.compose.desktop.application.tasks.AbstractProguardTask>().configureEach {
    val output = destinationDir
    doLast {
        val jars = output.get().asFile.walk().filter { it.extension == "jar" }.toList()
        val rejected = mutableListOf<String>()
        var unresolved = 0
        URLClassLoader(jars.map { it.toURI().toURL() }.toTypedArray(), ClassLoader.getPlatformClassLoader()).use { loader ->
            for (jar in jars) ZipFile(jar).use { zip ->
                for (entry in zip.entries()) {
                    if (!entry.name.endsWith(".class") || entry.name.startsWith("META-INF/") || entry.name.endsWith("module-info.class")) continue
                    val name = entry.name.removeSuffix(".class").replace('/', '.')
                    try {
                        // Listing the methods links the class, which runs the verifier; its static initialiser does not run.
                        Class.forName(name, false, loader).declaredMethods
                    } catch (e: VerifyError) {
                        rejected += "$name: $e"
                    } catch (e: ClassFormatError) {
                        rejected += "$name: $e"
                    } catch (e: LinkageError) {
                        // Code for optional libraries that are not in the app, which the app never reaches.
                        logger.info("Not linked: $name: $e")
                        unresolved++
                    }
                }
            }
        }
        if (rejected.isNotEmpty()) throw GradleException("The JVM rejects ${rejected.size} classes ProGuard wrote:\n" + rejected.joinToString("\n"))
        logger.lifecycle("Checked the classes in ${jars.size} jars; $unresolved refer to classes that are not in them (--info lists them)")
    }
}
