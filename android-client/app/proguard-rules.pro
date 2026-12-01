# Printer SDK callbacks and implementations can be loaded through reflection/JNI.
-keep class com.dothantech.** { *; }
-keep class com.hprt.** { *; }
-keepattributes Signature,*Annotation*
-keep class com.alibaba.fastjson.TypeReference { *; }
-keep class * extends com.alibaba.fastjson.TypeReference { *; }
# Fastjson's optional desktop/server integrations are not used by LPAPI on Android.
# Keep its actual JSON runtime above; suppress only these unavailable integrations.
-dontwarn java.awt.**
-dontwarn javax.money.**
-dontwarn javax.ws.rs.**
-dontwarn org.glassfish.jersey.**
-dontwarn org.javamoney.moneta.**
-dontwarn org.joda.time.**
-dontwarn springfox.documentation.spring.web.json.Json
-dontwarn com.google.common.collect.ArrayListMultimap
-dontwarn com.google.common.collect.Multimap

