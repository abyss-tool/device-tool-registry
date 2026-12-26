plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ksp) apply false
}

tasks.register("printToolSurface") {
    group = "verification"
    description = "统计库暴露的 @DeviceTool 数量（由 scripts/verify.py 做完整校验）"
    doLast {
        val count = fileTree("device-tools-android/src/main/kotlin") {
            include("**/*.kt")
        }.files.sumOf { f ->
            Regex("@DeviceTool\\(").findAll(f.readText()).count()
        }
        println("Device tools declared: $count")
    }
}
