import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val keystoreFile = rootProject.file("keystore.properties")
val keystore = Properties().apply { if (keystoreFile.exists()) keystoreFile.inputStream().use { load(it) } }

android {
    namespace = "com.patchbrush"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.patchbrush"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-" + (project.findProperty("gitHash") as? String ?: "dev")
    }

    signingConfigs {
        if (keystoreFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Without keystore.properties the release APK comes out unsigned and build-apk.sh signs it with apksigner.
            signingConfig = signingConfigs.findByName("release")
                ?: if (project.findProperty("patchbrush.debugKey") == "true") signingConfigs.getByName("debug") else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "2g"
            // Robolectric needs Java 21 to run Android 16, which the AppFunctions tests use. The code stays on Java 17.
            it.javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
            // Robolectric reaches file descriptor internals of the JDK when a test passes data through a pipe.
            it.jvmArgs("--add-exports=java.base/jdk.internal.access=ALL-UNNAMED")
            // -Pscreenshots=DIR makes the UI tests save what they show.
            project.findProperty("screenshots")?.let { dir -> it.systemProperty("screenshots", dir) }
            // -Proborazzi=record, compare or verify runs the Roborazzi screenshot tests; without it they capture nothing.
            project.findProperty("roborazzi")?.let { mode -> it.systemProperty("roborazzi.test.$mode", "true") }
        }
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":ui"))
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.adaptive)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.window)
    implementation(libs.androidx.graphics.core)
    implementation(libs.androidx.input.motionprediction)
    debugImplementation(project(":migan"))
    implementation(libs.androidx.appfunctions)
    ksp(libs.androidx.appfunctions.compiler)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.appfunctions.testing)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.window.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
}
