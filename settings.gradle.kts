// 依赖仓库配置
// 默认使用官方源（google / mavenCentral）。
// 若所在网络无法直连 google()，可将 gradle.properties 中的 useChinaMirror 改为 true，
// 即可切换到腾讯云镜像（maven-public 同时代理了 google 与 maven central）。
val useChinaMirror = (providers.gradleProperty("useChinaMirror").orNull ?: "false").toBoolean()

pluginManagement {
    val useChinaMirror = (providers.gradleProperty("useChinaMirror").orNull ?: "false").toBoolean()
    repositories {
        if (useChinaMirror) {
            maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/") {
                name = "TencentMirror"
            }
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        if (useChinaMirror) {
            maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/") {
                name = "TencentMirror"
            }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "CallAssistant"
include(":app")
