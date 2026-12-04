package com.gaurishankar.browser.permissions

import com.gaurishankar.browser.model.PermissionDecision

data class SitePermissionRequest(
    val origin: String,
    val permission: String,
    val androidRuntimeGranted: Boolean,
    val userGesture: Boolean,
)

object PermissionGate {
    fun decide(request: SitePermissionRequest, savedDecision: PermissionDecision?): PermissionDecision {
        if (!request.androidRuntimeGranted) return PermissionDecision.DENY
        if (!request.userGesture && savedDecision == null) return PermissionDecision.ASK
        return savedDecision ?: PermissionDecision.ASK
    }
}
