pluginManagement {
    repositories {
        //国内镜像
        maven { url=uri("https://jitpack.io") }
        maven { url=uri("https://maven.aliyun.com/repository/central")}
        maven { url=uri("https://maven.aliyun.com/repository/gradle-plugin")}
        maven { url=uri("https://maven.aliyun.com/repository/public")}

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
        //国内镜像
        maven { url=uri("https://jitpack.io") }
        maven { url=uri("https://maven.aliyun.com/repository/central")}
        maven { url=uri("https://maven.aliyun.com/repository/gradle-plugin")}
        maven { url=uri("https://maven.aliyun.com/repository/public")}

        google()
        mavenCentral()

        // TarsosDSP 私有仓库：必须限制 group，否则 Gradle 会对每个依赖都先探测它。
        // 该站点偶发超时，一旦排在前面的仓库探测卡住，就会让 lint-gradle 这类
        // 本可以从 google() 拿到的依赖解析失败。
        maven {
            name = "TarsosDSP repository"
            url = uri("https://mvn.0110.be/releases")
            content {
                includeGroupByRegex("be\\.tarsos.*")
            }
        }
    }
}

rootProject.name = "JL_AI_Glasses"
include(":app")