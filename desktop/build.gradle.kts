import org.jetbrains.compose.desktop.application.dsl.TargetFormat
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

dependencies {
    implementation(project(":core"))
    implementation(project(":ui"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    // Dispatchers.Main on the desktop, which the editor model runs on.
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(libs.junit)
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
            }
        }
    }
}
