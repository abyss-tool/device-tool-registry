import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "io.github.devicebridge.sample"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.devicebridge.sample"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.1"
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
    implementation(project(":device-tools-android"))
    // 可选：需要 ADK FunctionTool 时再放开下面一行
    // implementation(project(":device-tools-adk"))
    // implementation(libs.google.adk.kotlin.core.android)
}
