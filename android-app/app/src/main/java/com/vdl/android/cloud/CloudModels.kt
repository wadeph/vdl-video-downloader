package com.vdl.android.cloud

/** 社交/账号云端操作的错误类型；界面据此显示可本地化的中文/英文提示。 */
enum class CloudError {
    NOT_CONFIGURED,
    UNAUTHENTICATED,
    PERMISSION_DENIED,
    NOT_FOUND,
    INVALID_DATA,
    CONFLICT,
    OFFLINE,
    UNKNOWN,
}

class CloudException(
    val error: CloudError,
    cause: Throwable? = null,
    val serverMessage: String? = null,
) : Exception(serverMessage, cause)
