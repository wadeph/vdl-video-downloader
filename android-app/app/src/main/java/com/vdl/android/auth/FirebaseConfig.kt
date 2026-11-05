package com.vdl.android.auth

import com.google.firebase.FirebaseOptions
import com.vdl.android.BuildConfig

/**
 * 构建期注入的 Firebase 配置。
 *
 * 配置来源（优先级从高到低）：local.properties、环境变量。
 * 任一必填项为空时视为“未配置”，应用会展示明确的配置提示，而不是崩溃。
 */
data class FirebaseConfig(
    val apiKey: String,
    val appId: String,
    val projectId: String,
    val storageBucket: String,
    val emulatorEnabled: Boolean,
    val emulatorHost: String,
) {
    val isConfigured: Boolean
        get() = apiKey.isNotBlank() && appId.isNotBlank() && projectId.isNotBlank()

    fun toOptions(): FirebaseOptions =
        FirebaseOptions.Builder()
            .setApiKey(apiKey)
            .setApplicationId(appId)
            .setProjectId(projectId)
            .apply {
                if (storageBucket.isNotBlank()) {
                    setStorageBucket(storageBucket)
                }
            }
            .build()

    companion object {
        const val AUTH_EMULATOR_PORT = 9099
        const val FIRESTORE_EMULATOR_PORT = 8080
        const val STORAGE_EMULATOR_PORT = 9199
        const val FUNCTIONS_EMULATOR_PORT = 5001

        fun fromBuildConfig(): FirebaseConfig = FirebaseConfig(
            apiKey = BuildConfig.FIREBASE_API_KEY.trim(),
            appId = BuildConfig.FIREBASE_APP_ID.trim(),
            projectId = BuildConfig.FIREBASE_PROJECT_ID.trim(),
            storageBucket = BuildConfig.FIREBASE_STORAGE_BUCKET.trim(),
            emulatorEnabled = BuildConfig.AUTH_EMULATOR_ENABLED,
            emulatorHost = BuildConfig.AUTH_EMULATOR_HOST.trim().ifBlank { "10.0.2.2" },
        )
    }
}
