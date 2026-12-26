pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "device-tool-registry"

include(":device-tools-core")
include(":device-tools-ksp")
include(":device-tools-android")
include(":device-tools-adk")
include(":sample")

// 只想用「编译期零反射」路径时，可把 :sample 注释掉；核心与 Android 库始终参与构建。
