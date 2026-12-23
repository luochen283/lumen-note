// 拾光 (dev.lumen.note) — 模块装配
//
// 只做两件事：声明插件/依赖仓库，列出模块。不写任何逻辑。
// 依赖方向见 docs/04-设计口径.md §2：feature/* → core/{model,data,design}，反向依赖视为设计错误。

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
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

rootProject.name = "shiguang"

include(":app")
