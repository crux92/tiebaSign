# 保留 Room 生成的实现类
-keep class cn.crux92.tiebasign.data.db.** { *; }

# Gson 模型（反射 + SerializedName）
-keep class cn.crux92.tiebasign.core.net.model.** { *; }
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keep,allowobfuscation @interface com.google.gson.annotations.SerializedName

# Retrofit 接口
-keep,allowobfuscation interface cn.crux92.tiebasign.core.net.TiebaApiService
-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
