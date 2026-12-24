import java.util.Properties

// 拾光 (dev.lumen.note) — app 模块
//
// P0 阶段刻意只引最小依赖集：Compose + 生命周期 + 导航。
// Room / KSP / WorkManager / OkHttp 留到对应里程碑再加，每加一个跑一次构建。
// 理由见 docs/02-写作与排查纪律.md「一次只加一个依赖」：一次堆十个依赖失败时，
// 报错通常指向错误的模块（KSP 报 Room 的错，实际是 Kotlin 版本不匹配）。

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // P1 第 1 步：只应用 KSP 插件本身，先不引 Room。
    // 先证明「AGP 9 内置 Kotlin + KSP 2.3.16」这层能配上，再让 Room 进来。
    alias(libs.plugins.ksp)
    // P5 导出：ExportJson 用 @Serializable 生成编码器，而不是手写 JSON 转义。
    // 手写转义要处理引号/反斜杠/控制字符/代理对，是全项目最容易「看起来对」的地方。
    alias(libs.plugins.kotlin.serialization)
}

// 1.0 发布签名（2026-12-23 用户同意签名后新增）。
// keystore / 口令不进源码树（不在 ZIP 里）：放在工程外的同级目录 shiguang-signing/。
// 优先 SHIGUANG_SIGNING_PROPERTIES 环境变量；否则找 ../shiguang-signing/signing.properties。
// 找不到 = 未配置签名（仍可出 unsigned；CI/别机不会因此挂）。
val signingPropsFile = System.getenv("SHIGUANG_SIGNING_PROPERTIES")?.let { file(it) }
    ?: rootProject.file("../shiguang-signing/signing.properties")
// **必须按 UTF-8 读**：`Properties.load(InputStream)` 按 ISO-8859-1 解码，
// 工程在「新建文件夹 (2)」这种中文路径下会被读成乱码，keystore 路径随即失效
// （报 Keystore file '...æ°å»ºæä»¶å¤¹ (2)...' not found）。这是读法错，不是路径错。
val signingProps = Properties().apply {
    if (signingPropsFile.isFile) {
        signingPropsFile.reader(Charsets.UTF_8).use { reader -> load(reader) }
    }
}

android {
    namespace = "dev.lumen.note"

    compileSdk = libs.versions.compileSdk.get().toInt()
    // 本机 SDK 只装了 platforms/android-37.2，没有 android-37。
    // 不写这一行，AGP 会去找 android-37 然后报 "failed to find target"。
    compileSdkMinor = libs.versions.compileSdkMinor.get().toInt()

    defaultConfig {
        applicationId = "dev.lumen.note"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 8
        versionName = "1.6.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (signingPropsFile.isFile) {
            create("release") {
                storeFile = file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // 调试包加后缀会改 applicationId，导致与 release 数据不互通，
            // 单机自用没必要，反而让 adb 命令要记两个包名。保持同 id。
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (signingPropsFile.isFile) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
        // AGP 默认只在**工程根目录**找 lint.xml，模块目录下的那份不会被自动读取。
        // 不显式指定的话，app/lint.xml 里的 ObsoleteSdkInt 抑制就完全不生效，
        // 而构建照样成功——那种「改了配置但没生效」比不改更难发现。
        lintConfig = file("lint.xml")
    }

    // Robolectric 需要真实的 Android 资源（主题、图标、字符串），
    // 所以必须开这个开关，否则单元测试里 Resources 是空壳。
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Room 的 schema 导出。
// exportSchema=true 时 Room 需要知道往哪写 JSON，否则每次构建都报一条
// 「Room cannot export schema」警告；这条警告一旦被忽略，后续迁移就没有基线可比。
// 目录 app/schemas/ 要跟代码一起留着，它是迁移审阅的唯一依据。
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    // 协程：Repository 的 suspend / Flow 都靠它。
    // lifecycle 会传递带进来一份，但显式声明能避免「升级 lifecycle 后 Dispatchers.IO 消失」这类事。
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.navigation.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Markdown 渲染（[[D-005]] §8.6）：Compose 原生，不是 Markwon。
    // 2026-12-23 用 `:app:dependencies --configuration debugRuntimeClasspath` 核对过：
    // 依赖树里**没有 coil**（只有 org.jetbrains:markdown），所以不存在「渲染一段 markdown
    // 就偷偷下载远程图片」的风险（§7.1）。早先这里写着「会传递带来 coil」，那句是错的。
    implementation(libs.markdown.renderer.m3)

    // ---- P1 数据层 ----
    // 注意没有 room-ktx：Room 2.7.0 起它已并入 room-runtime。
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)

    // ---- P5 导出 ----
    // 只有导出用到；放 implementation 而不是 api，避免它漏进 feature 层。
    implementation(libs.kotlinx.serialization.json)

    // ---- P4 网页抓取（[[D-005]] §5.1）----
    // 一次加齐四个：抓取链路的四个环节各自缺一不可，分批加只会在下一轮遇到"类找不到"。
    implementation(libs.androidx.work.runtime)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    implementation(libs.readability4j)
    // readability4j 用 slf4j-api 打日志，Android 上没有绑定，缺它每次解析都会打一条
    // "Failed to load class org.slf4j.impl.StaticLoggerBinder" 的 WARN 噪声。
    runtimeOnly(libs.slf4j.nop)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.core)
    // 抓取的八类响应靠它在本机起一个真 HTTP 服务，而不是拿假响应糊过去：
    // 重定向跳数、流式超限、Content-Type 判定都只有真 socket 才能验。
    testImplementation(libs.mockwebserver)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
