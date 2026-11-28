import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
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
    compileSdk = 34

    defaultConfig {
        applicationId = "com.zenithmobile.app"
        minSdk = 26
        // targetSdk 28 是刻意选择：Android 10+ 只对 targetSdk < 29 的应用放行
        // "从应用私有目录 exec 可执行文件"，内嵌 JRE 的 java 进程必须依赖这一点。
        targetSdk = 28
        // 对外发布从 1.0.0 起算。versionCode 用 100 而不是 1：
        // 测试期已经发过 1.7.0(10) / 1.8.0(11)，code 必须大于它们才能覆盖安装，
        // 否则只能先卸载（会丢配置）。之后发布按 101、102 递增。
        versionCode = 103
        versionName = "1.1.0"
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
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.drawerlayout:drawerlayout:1.2.0")
}
