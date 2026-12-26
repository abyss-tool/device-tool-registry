plugins {
    alias(libs.plugins.kotlin.jvm)
}

group = "io.github.devicebridge"
version = "0.1.1"

kotlin {
    jvmToolchain(17)
}

tasks.register<JavaExec>("runSelfTest") {
    group = "verification"
    description = "运行纯 JVM 核心自测（无需 JUnit / Android SDK）"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.devicebridge.core.CoreSelfTestKt")
}

tasks.named("check") {
    dependsOn("runSelfTest")
}
