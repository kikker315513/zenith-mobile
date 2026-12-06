import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

/**
 * 签名口令走 local.properties（不进仓库）。
 * 开源之后别人 clone 下来没有 keystore 也能编译，只是出的是未签名包。
 */
fun localProp(key: String, fallback: String = ""): String {
    val f = rootProject.file("local.properties")
    if (!f.exists()) return fallback
    return runCatching {
        val p = Properties()
        f.inputStream().use { p.load(it) }
        p.getProperty(key) ?: fallback
    }.getOrDefault(fallback)
}

android {
    namespace = "com.zenithmobile.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.zenithmobile.app"
        minSdk = 26
        // targetSdk 28 是刻意选择：Android 10+ 只对 targetSdk < 29 的应用放行
        // "从应用私有目录 exec 可执行文件"，内嵌 JRE 的 java 进程必须依赖这一点。
        targetSdk = 28
        // 语义化版本 MAJOR.MINOR.PATCH
        //   PATCH +1 = 修 Bug / 优化         MINOR +1、PATCH 归零 = 加新功能
        //   MAJOR +1 = 重大改版 / 架构变化
        // versionCode = MAJOR*10000 + MINOR*100 + PATCH，单调递增可直接覆盖安装
        // （早期测试版用过 10/11 这类小号，现在远大于它们）
        versionCode = 10302
        versionName = "1.3.2"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }


    signingConfigs {
        create("zenith") {
            val ks = rootProject.file(localProp("ZENITH_KEYSTORE", "keystore/zenith.jks"))
            if (ks.exists()) {
                storeFile = ks
                storePassword = localProp("ZENITH_STORE_PASSWORD")
                keyAlias = localProp("ZENITH_KEY_ALIAS", "zenith")
                keyPassword = localProp("ZENITH_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ""
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            // 有 keystore 且填了口令才签；否则产出未签名包，避免开源仓库里出现私钥
            signingConfig = if (localProp("ZENITH_STORE_PASSWORD").isNotEmpty()) {
                signingConfigs.getByName("zenith")
            } else null
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Kotlin 2.x 默认跟随运行 Gradle 的 JDK（本机是 21），会和 Java 的 17 打架，
    // 这里显式钉到 17，两边一致才能过 JVM-target 校验。
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
        // 两个原生页面（后台保活 / 插件面板）用 ViewBinding
        viewBinding = true
    }
    androidResources {
        // 运行环境压缩包本身已经压缩过，避免二次压缩导致安装/解压变慢
        noCompress += listOf("gz", "xz", "jar", "pack")
    }
    lint {
        // targetSdk 28 是运行内嵌 JRE 的硬性前提（见 README），不是过期配置
        disable += "ExpiredTargetSdkVersion"
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        resources.excludes += setOf("META-INF/*.kotlin_module")
    }
}

dependencies {
    // ===== Compose 栈（对齐云析版本）=====
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3:1.5.0-alpha18")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.13.1")
    // Theme.Material3.DayNight XML 主题需要它（冷启动防白闪）
    implementation("com.google.android.material:material:1.12.0")
    // WebView 资源加载：WebViewAssetLoader（用 https://appassets.androidplatform.net
    // 这个可信源加载本地 assets，避免 file:// 的同源限制和文件访问权限放开）
    implementation("androidx.webkit:webkit:1.12.1")
    // 已移除：navigation-compose（改用 state+AnimatedContent）、appcompat/constraintlayout（Compose 项目零引用）
}
