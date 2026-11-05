package com.vdl.android.auth

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage

/**
 * 在没有 google-services.json 的情况下，用显式的 [FirebaseConfig] 初始化默认 FirebaseApp。
 *
 * 这样 APK 可以在缺少后端配置时正常构建与安装：账号功能会明确提示“未配置”，
 * 下载功能完全不受影响；补齐配置并重新构建后即可连接真实 Firebase 项目。
 */
object FirebaseInitializer {

    @Volatile
    private var ready = false

    fun isReady(): Boolean = ready

    fun initialize(context: Context): Boolean {
        val config = FirebaseConfig.fromBuildConfig()
        if (!config.isConfigured) return false
        if (ready) return true

        synchronized(this) {
            if (ready) return true
            val app = try {
                FirebaseApp.getApps(context).firstOrNull()
                    ?: FirebaseApp.initializeApp(context, config.toOptions())
            } catch (_: Throwable) {
                null
            }
            if (app == null) return false

            if (config.emulatorEnabled) {
                try {
                    FirebaseAuth.getInstance().useEmulator(
                        config.emulatorHost,
                        FirebaseConfig.AUTH_EMULATOR_PORT,
                    )
                    FirebaseFirestore.getInstance().useEmulator(
                        config.emulatorHost,
                        FirebaseConfig.FIRESTORE_EMULATOR_PORT,
                    )
                    FirebaseStorage.getInstance().useEmulator(
                        config.emulatorHost,
                        FirebaseConfig.STORAGE_EMULATOR_PORT,
                    )
                    android.util.Log.i(
                        "VDL",
                        "cloud emulators enabled at ${config.emulatorHost}",
                    )
                } catch (_: Throwable) {
                    // 模拟器端口不可用时不影响真实后端的使用。
                }
            }
            ready = true
        }
        return true
    }
}
