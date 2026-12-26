import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
}

group = "io.github.devicebridge"
version = "0.1.1"

android {
    namespace = "io.github.devicebridge.android"
    compileSdk = 35

    defaultConfig {
        minSdk = 23
        consumerProguardFiles("consumer-rules.pro")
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
    // core 为纯 JVM，宿主可通过 api 直接拿到注解、注册表与 Schema 类型
    api(project(":device-tools-core"))
    // 编译期生成 GeneratedDeviceTools：零反射、R8 友好
    ksp(project(":device-tools-ksp"))

    testImplementation(libs.junit)
}
