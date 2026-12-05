# 保留 kotlinx.serialization 生成的序列化器
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.gaokao.score.app.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.gaokao.score.app.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
