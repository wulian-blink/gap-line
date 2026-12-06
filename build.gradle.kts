plugins {
    alias(libs.plugins.android.application) apply false
    // 没有 kotlin-android：AGP 9 内置 Kotlin 支持（见 gradle/libs.versions.toml 的注释）
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
}
