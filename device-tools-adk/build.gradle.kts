import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

group = "io.github.devicebridge"
version = "0.1.1"

android {
    namespace = "io.github.devicebridge.adk"
    compileSdk = 35

    defaultConfig {
        minSdk = 23
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":device-tools-core"))
    implementation(libs.kotlinx.coroutines.core)
    // ADK Kotlin 1.0 Android 版；若使用其它版本，只需调整 AdkSchemaMapper / AdkBridge 两处。
    compileOnly(libs.google.adk.kotlin.core.android)
}
