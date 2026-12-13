# O gato conversa com o JavaScript por esta ponte: não pode ser removida nem renomeada
-keepattributes JavascriptInterface
-keepclassmembers class com.bongocat.android.CatService$PonteJs {
    @android.webkit.JavascriptInterface <methods>;
}

# Discord Social SDK: o C++ chama estas classes por nome (JNI)
-keep class com.discord.** { *; }
-keep class org.webrtc.** { *; }
-keepclasseswithmembernames class * { native <methods>; }
-keep class com.bongocat.android.DiscordBridge { *; }
-dontwarn org.webrtc.**
-dontwarn com.discord.**
