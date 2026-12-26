plugins {
    alias(libs.plugins.kotlin.jvm)
}

group = "io.github.devicebridge"
version = "0.1.1"

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":device-tools-core"))
    compileOnly(libs.symbol.processing.api)
    // 契约测试用 KSP API 构造 stub，test 期需要同一份 API
    testImplementation(libs.symbol.processing.api)
}

tasks.register<JavaExec>("runGeneratorContract") {
    group = "verification"
    description = "渲染一份真实的 GeneratedDeviceTools.kt，验证 KSP 模板"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.devicebridge.ksp.GeneratorContractMainKt")
    args(layout.buildDirectory.file("generated/contract/GeneratedDeviceTools.kt").get().asFile.absolutePath)
}
