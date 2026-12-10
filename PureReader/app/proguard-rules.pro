# ---------- kotlinx-coroutines ----------
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.coroutines.**
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }

# ---------- OkHttp / Okio ----------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-keepclassmembers class okhttp3.** { volatile <fields>; }

# ---------- Jsoup ----------
-dontwarn org.jsoup.**
-keep class org.jsoup.** { *; }

# ---------- Gson（反射序列化 data class）----------
-keep class com.pure.reader.data.** { <fields>; }
-keep class com.pure.reader.source.LegacySourceImporter$ImportResult { <fields>; }
-keepattributes Signature
-keepattributes *Annotation*
-dontwarn sun.misc.**
-keep class * extends com.google.gson.TypeAdapter
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer
-keepclassmembers,allowobfuscation class * {
  @com.google.gson.annotations.SerializedName <fields>;
}

# ---------- Room ----------
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# ---------- Compose 无需额外规则；WebView/反射均未使用 ----------
