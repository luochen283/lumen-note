// 拾光 (dev.lumen.note) — 根构建脚本
//
// 这里只声明插件版本，不 apply。真正的 apply 在各模块的 build.gradle.kts 里。
// 注意 plugins 块里没有 kotlin-android：AGP 9 内置 Kotlin（D-004 §5 坑 1）。

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}

// 一条方便的自检任务：打印实际生效的工具链版本。
// 用途：出包失败时第一件事是确认「用的到底是不是我以为的那套版本」，
// 而不是去猜依赖冲突。docs/02-写作与排查纪律.md 的排查顺序第一条。
tasks.register("toolchainInfo") {
    group = "help"
    description = "打印当前生效的 JDK / Gradle / AGP / Kotlin 版本。"
    val gradleVersion = gradle.gradleVersion
    val javaHome = System.getProperty("java.home")
    val javaVersion = System.getProperty("java.version")
    val agpVersion = libs.versions.agp.get()
    val kotlinVersion = libs.versions.kotlin.get()
    doLast {
        println("gradle   = $gradleVersion")
        println("java     = $javaVersion  ($javaHome)")
        println("agp      = $agpVersion")
        println("kotlin   = $kotlinVersion")
    }
}
