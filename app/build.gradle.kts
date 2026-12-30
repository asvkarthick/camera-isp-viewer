import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.asvkarthick.cameraisp"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.asvkarthick.cameraisp"
        minSdk = 29
        targetSdk = 36
        // Bump both on every change; versionName is shown in the app's title bar.
        versionCode = 1
        versionName = "1.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // The app itself uses only the Android framework (Camera2, OpenGL ES, MediaStore).
    // Add OpenCV, LiteRT, ML Kit ... here when a processing step needs them.
    testImplementation("junit:junit:4.13.2")
}
