import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
}

// ---- 稳定签名 ----
// 仓库根的 keystore.properties 提供签名信息（个人自用 App，密码公开提交，见该文件注释）。
// 这里不用 apply { load(...) } 的一行写法：一旦文件不存在，那种写法会在
// 配置阶段直接抛 FileNotFoundException，本地类型检查和单测都会连带失败。
// 显式判断 + 显式 use，缺少文件时只是「没有签名配置」，构建继续。
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.isFile) {
    keystorePropertiesFile.inputStream().use { input -> keystoreProperties.load(input) }
}
val hasKeystore: Boolean =
    keystorePropertiesFile.isFile && !keystoreProperties.getProperty("storeFile").isNullOrBlank()

android {
    namespace = "com.gaokao.score.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.gaokao.score.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "0.3.1"
    }

    signingConfigs {
        // debug 和 release 用同一个签名。
        // 原因：CI runner 上的 debug keystore 是每次构建现生成的，签名每次都不同，
        // 于是「新的 debug 包覆盖装到旧 debug 包上」必然 INSTALL_FAILED_UPDATE_INCOMPATIBLE。
        // 个人自用也不该有 debug/release 两个不同签名的包互相打架。
        if (hasKeystore) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            if (hasKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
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
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.compose.ui.tooling)

    // 录入状态机的断言（EntryStateSpec）：纯 JVM，不碰 Android API，所以不需要 Robolectric
    testImplementation(libs.junit)
}
