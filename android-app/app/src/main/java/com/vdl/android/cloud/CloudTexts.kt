package com.vdl.android.cloud

import android.content.Context
import com.vdl.android.R
import com.vdl.android.data.LibraryEntry

object CloudTexts {

    fun error(context: Context, error: CloudError): String = context.getString(
        when (error) {
            CloudError.NOT_CONFIGURED -> R.string.cloud_error_not_configured
            CloudError.UNAUTHENTICATED -> R.string.cloud_error_signed_out
            CloudError.PERMISSION_DENIED -> R.string.cloud_error_permission
            CloudError.NOT_FOUND -> R.string.cloud_error_not_found
            CloudError.QUOTA_EXCEEDED -> R.string.cloud_error_quota
            CloudError.FILE_TOO_LARGE -> R.string.cloud_error_too_large
            CloudError.INVALID_DATA -> R.string.cloud_error_invalid
            CloudError.CONFLICT -> R.string.cloud_error_conflict
            CloudError.OFFLINE -> R.string.cloud_error_offline
            CloudError.SERVER -> R.string.cloud_error_server
            CloudError.STORAGE -> R.string.cloud_error_storage
            CloudError.HASH_MISMATCH -> R.string.cloud_error_hash
            CloudError.UNKNOWN -> R.string.cloud_error_unknown
        },
    )

    fun status(context: Context, entry: LibraryEntry): String = when (entry.syncStatus) {
        CloudSyncStatus.LOCAL_ONLY -> context.getString(R.string.cloud_status_local_only)
        CloudSyncStatus.QUEUED -> context.getString(R.string.cloud_status_queued)
        CloudSyncStatus.UPLOADING -> context.getString(
            R.string.cloud_status_uploading,
            entry.uploadProgress ?: 0,
        )
        CloudSyncStatus.SYNCED -> context.getString(R.string.cloud_status_synced)
        CloudSyncStatus.FAILED -> context.getString(R.string.cloud_status_failed)
    }
}
