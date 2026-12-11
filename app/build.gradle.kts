import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose.compiler)
    alias(libs.plugins.kotlin.ksp)
    alias(libs.plugins.hilt.android)
}

// API / build-tools 允许按本机已安装的 SDK 覆盖，便于在缺平台包的机器上构建：
//   默认  compileSdk 36 / build-tools 36.0.0     （完整 SDK，生产用）
//   降级  在 gradle.properties 写 sdk.compileSdk=33 与 sdk.buildTools=33.0.2
//
// 变量名刻意避开 compileSdkVersion / buildToolsVersion ——
// 它们是 Android 扩展上的（废弃）属性，在 android { } 块内会遮蔽同名局部变量，
// 导致类型推断成 String? 并报一堆看不懂的 minOf / compareTo 错误。
val sdkCompileAnInt: Int = ((project.findProperty("sdk.compileSdk") as? String) ?: "")
    .trim().toIntOrNull() ?: 36
val sdkBuildToolsStr: String = ((project.findProperty("sdk.buildTools") as? String) ?: "")
    .trim().ifEmpty { "36.0.0" }

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "cn.crux92.tiebasign"

    compileSdk = sdkCompileAnInt
    buildToolsVersion = sdkBuildToolsStr

    signingConfigs {
        // 本地调试证书：放在工程内，避免写到 ~/.android（受限环境不可写）。
        // 由 scripts/make-debug-keystore.ps1 生成，缺失时跳过，AGP 会回落到默认路径。
        val localKs = rootProject.file(".keystore/debug.keystore")
        if (localKs.exists()) {
            getByName("debug").apply {
                storeFile = localKs
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    defaultConfig {
        applicationId = "cn.crux92.tiebasign"
        minSdk = 24
        // targetSdk 不能高于 compileSdk
        targetSdk = minOf(36, sdkCompileAnInt)
        versionCode = 10
        versionName = "1.5.0"

        // specialUse 是 API 34 引入的 FGS 枚举值，compileSdk 33 下 aapt2 会拒绝它。
        manifestPlaceholders["fgsType"] =
            if (sdkCompileAnInt >= 34) "specialUse" else "dataSync"
    }
    buildTypes {
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            // 用工程内的 keystore，避免 AGP 往 ~/.android/debug.keystore 写（受限环境下不可写）。
            // 密码与别名沿用 Android 调试证书的约定值。
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 无 keystore 时回退到 debug 签名，保证 assembleRelease 可直接出包
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "DebugProbesKt.bin"
        }
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.compose.runtime)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.androidx.core)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.splashscreen)

    implementation(libs.androidx.datastore.preferences)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    implementation(libs.okhttp.core)
    implementation(libs.retrofit.core)
    implementation(libs.retrofit.gson)
    implementation(libs.gson)

    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)

    // 吧头像加载（仅详情页与列表用，不引入动图/视频解码）
    implementation(libs.coil.compose)

    testImplementation(libs.junit)
}
