# JNI bridge
-keep class online.fendaro.ai.llm.local.LlamaNative { *; }
-keep interface online.fendaro.ai.llm.local.TokenSink { *; }
-keep class * implements online.fendaro.ai.llm.local.TokenSink { *; }
# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class online.fendaro.ai.** { *** Companion; }
-keepclasseswithmembers class online.fendaro.ai.** { kotlinx.serialization.KSerializer serializer(...); }
# PdfBox optional JPX decoder
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**
