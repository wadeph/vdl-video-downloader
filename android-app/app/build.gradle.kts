import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use { load(it) }
    }
}

fun firebaseSetting(key: String, envName: String, fallback: String = ""): String =
    (localProperties.getProperty(key) ?: System.getenv(envName) ?: fallback).trim()

fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

// Firebase 项目配置。留空时应用会明确提示“认证服务未配置”，下载功能仍然可用。
// 配置方式见 README：从 google-services.json 提取 api_key / mobilesdk_app_id / project_id。
val firebaseApiKey = firebaseSetting("vdl.firebase.apiKey", "VDL_FIREBASE_API_KEY")
val firebaseAppId = firebaseSetting("vdl.firebase.appId", "VDL_FIREBASE_APP_ID")
val firebaseProjectId = firebaseSetting("vdl.firebase.projectId", "VDL_FIREBASE_PROJECT_ID")
val firebaseStorageBucket = firebaseSetting("vdl.firebase.storageBucket", "VDL_FIREBASE_STORAGE_BUCKET")
val authEmulatorEnabled =
    firebaseSetting("vdl.authEmulator", "VDL_AUTH_EMULATOR", "false").equals("true", ignoreCase = true)
val authEmulatorHost =
    firebaseSetting("vdl.authEmulatorHost", "VDL_AUTH_EMULATOR_HOST", "10.0.2.2")

android {
    namespace = "com.vdl.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vdl.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 25
        versionName = "1.4.2"

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }

        buildConfigField("String", "FIREBASE_API_KEY", buildConfigString(firebaseApiKey))
        buildConfigField("String", "FIREBASE_APP_ID", buildConfigString(firebaseAppId))
        buildConfigField("String", "FIREBASE_PROJECT_ID", buildConfigString(firebaseProjectId))
        buildConfigField("String", "FIREBASE_STORAGE_BUCKET", buildConfigString(firebaseStorageBucket))
        buildConfigField("boolean", "AUTH_EMULATOR_ENABLED", authEmulatorEnabled.toString())
        buildConfigField("String", "AUTH_EMULATOR_HOST", buildConfigString(authEmulatorHost))
        // Auth / Firestore / Storage / Functions 模拟器共用同一开关与主机。
        buildConfigField("boolean", "CLOUD_EMULATOR_ENABLED", authEmulatorEnabled.toString())
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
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
        viewBinding = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.fragment:fragment-ktx:1.8.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.3")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    implementation("io.coil-kt:coil:2.6.0")
    implementation("io.coil-kt:coil-video:2.6.0")

    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")

    // 账号体系：Firebase Authentication（邮箱密码、邮箱验证、密码重置、会话持久化）
    // 个人资料：Firestore，文档路径 profiles/{uid}，服务端用 uid 校验归属。
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")
    implementation("com.google.firebase:firebase-storage")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.7.3")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
