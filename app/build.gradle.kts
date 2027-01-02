import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    // AGP 9 起 Kotlin 编译内置，不要再应用 kotlin-android（会报插件冲突）；
    // KGP 版本由下面这两个 Kotlin 编译器插件声明（都指向同一个 kotlin 版本）
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.compiler)
}

// ---- 稳定签名 ----
// 仓库根的 keystore.properties 提供签名信息；它和 keystore/ 只存在本地与 CI secrets，
// 不进仓库（见 README「签名密钥」）。本地构建前先放好这两个文件，CI 由 workflow 写入。
// 这里不用 apply { load(...) } 的一行写法：一旦文件不存在，那种写法会在
// 配置阶段直接抛 FileNotFoundException，本地类型检查和单测都会连带失败。
// 显式判断 + 显式 use，缺少文件时只是「没有签名配置」，构建继续（CI 会提前失败）。
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.isFile) {
    keystorePropertiesFile.inputStream().use { input -> keystoreProperties.load(input) }
}
val hasKeystore: Boolean =
    keystorePropertiesFile.isFile && !keystoreProperties.getProperty("storeFile").isNullOrBlank()

android {
    namespace = "com.gaokao.score.app"
    // compose-ui 1.13 / core 1.19 的 aar-metadata 要求 minCompileSdk=37、minCompileMinorSdk=1，
    // 所以这里是 37.1（对应 SDK 包 platforms;android-37.1），低了 AGP 会直接拒绝构建。
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.gaokao.score.app"
        minSdk = 26
        // 只到 36：37 是预览级行为，先不让系统按它改我们的窗口/输入行为。
        // 35+ 起系统强制边到边，MainActivity 已显式 enableEdgeToEdge()，Insets 由 Scaffold 负责。
        targetSdk = 36
        versionCode = 16
        versionName = "0.5.6"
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

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    lint {
        // 现有告警已清零；以后新增 warning 直接拦 CI（hint 不算）
        warningsAsErrors = true
        // targetSdk 固定在 36 是有意的（37 的系统行为还没在真机验证），不是漏升
        disable += "OldTargetApi"
    }
}

// Kotlin 2.2 起 `kotlinOptions` 已移除，改在 kotlin 扩展里配编译选项
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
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
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.compose.ui.tooling)

    // 录入状态机的断言（EntryStateSpec）：纯 JVM，不碰 Android API，所以不需要 Robolectric
    testImplementation(libs.junit)
}
