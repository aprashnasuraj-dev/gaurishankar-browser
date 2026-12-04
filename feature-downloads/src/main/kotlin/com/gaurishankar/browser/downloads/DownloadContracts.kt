package com.gaurishankar.browser.downloads

import com.gaurishankar.browser.model.DownloadDangerState
import com.gaurishankar.browser.model.DownloadRecord

interface DownloadRepository {
    fun get(id: String): DownloadRecord?
    fun list(): List<DownloadRecord>
    fun put(record: DownloadRecord)
    fun delete(id: String): Boolean
}

object DownloadSafety {
    fun dangerState(declaredMime: String?, filename: String): DownloadDangerState {
        val lower = filename.lowercase()
        if (lower.endsWith(".apk") && declaredMime != "application/vnd.android.package-archive") return DownloadDangerState.MIME_MISMATCH
        if (lower.endsWith(".pdf") && declaredMime != null && declaredMime != "application/pdf") return DownloadDangerState.MIME_MISMATCH
        return DownloadDangerState.UNKNOWN
    }
}
