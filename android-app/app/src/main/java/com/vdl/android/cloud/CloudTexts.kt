package com.vdl.android.cloud

import android.content.Context
import com.vdl.android.R

object CloudTexts {

    fun error(context: Context, error: CloudError): String = context.getString(
        when (error) {
            CloudError.NOT_CONFIGURED -> R.string.cloud_error_not_configured
            CloudError.UNAUTHENTICATED -> R.string.cloud_error_signed_out
            CloudError.PERMISSION_DENIED -> R.string.cloud_error_permission
            CloudError.NOT_FOUND -> R.string.cloud_error_not_found
            CloudError.INVALID_DATA -> R.string.cloud_error_invalid
            CloudError.CONFLICT -> R.string.cloud_error_conflict
            CloudError.OFFLINE -> R.string.cloud_error_offline
            CloudError.UNKNOWN -> R.string.cloud_error_unknown
        },
    )
}
