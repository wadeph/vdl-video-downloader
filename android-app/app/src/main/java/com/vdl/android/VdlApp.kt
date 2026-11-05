package com.vdl.android

import android.app.Application
import coil.ImageLoader
import coil.decode.VideoFrameDecoder
import com.vdl.android.auth.FirebaseInitializer

class VdlApp : Application() {
    val imageLoader: ImageLoader by lazy {
        ImageLoader.Builder(this)
            .components { add(VideoFrameDecoder.Factory()) }
            .crossfade(true)
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        // 缺少 Firebase 配置时返回 false：账号功能会提示未配置，下载功能照常可用。
        FirebaseInitializer.initialize(this)
    }
}
