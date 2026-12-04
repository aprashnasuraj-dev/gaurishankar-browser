package com.gaurishankar.pantheon

import java.util.Collections
import java.util.IdentityHashMap
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

sealed interface ExtensionInstallState {
    data object NotStarted : ExtensionInstallState
    data object Installing : ExtensionInstallState
    data class Ready(val extension: WebExtension) : ExtensionInstallState
    data class Failed(val reason: String) : ExtensionInstallState
}

object ShieldExtensionManager {
    private val lock = Any()
    private var state: ExtensionInstallState = ExtensionInstallState.NotStarted
    private val callbacks = mutableListOf<(Result<WebExtension>) -> Unit>()
    private val boundSessions = Collections.newSetFromMap(IdentityHashMap<GeckoSession, Boolean>())
    private var backgroundBound = false

    fun ensureInstalled(runtime: GeckoRuntime, callback: (Result<WebExtension>) -> Unit) {
        var install = false
        synchronized(lock) {
            when (val current = state) {
                is ExtensionInstallState.Ready -> { callback(Result.success(current.extension)); return }
                is ExtensionInstallState.Failed -> { callback(Result.failure(IllegalStateException(current.reason))); return }
                ExtensionInstallState.Installing -> { callbacks += callback; return }
                ExtensionInstallState.NotStarted -> {
                    callbacks += callback
                    state = ExtensionInstallState.Installing
                    install = true
                }
            }
        }
        if (!install) return
        runtime.webExtensionController.ensureBuiltIn(EXTENSION_URI, EXTENSION_ID).accept({ extension ->
            if (extension == null) complete(Result.failure(IllegalStateException("No extension returned")))
            else complete(Result.success(extension))
        }, { error ->
            complete(Result.failure(error ?: IllegalStateException("Extension installation failed")))
        })
    }

    private fun complete(result: Result<WebExtension>) {
        val pending = synchronized(lock) {
            state = result.fold(
                onSuccess = { ExtensionInstallState.Ready(it) },
                onFailure = { ExtensionInstallState.Failed(it.message ?: it.javaClass.simpleName) }
            )
            callbacks.toList().also { callbacks.clear() }
        }
        pending.forEach { runCatching { it(result) } }
    }

    fun readyExtension(): WebExtension? = synchronized(lock) { (state as? ExtensionInstallState.Ready)?.extension }

    fun bind(extension: WebExtension, session: GeckoSession, coordinator: ShieldCoordinator) {
        bindBackgroundOnce(extension, coordinator)
        val shouldBind = synchronized(lock) { boundSessions.add(session) }
        if (!shouldBind) return
        session.webExtensionController.setMessageDelegate(
            extension,
            object : WebExtension.MessageDelegate {
                override fun onMessage(
                    nativeApp: String,
                    message: Any,
                    sender: WebExtension.MessageSender
                ): GeckoResult<Any>? {
                    if (nativeApp != NATIVE_APP || sender.session !== session) return null
                    val json = message as? JSONObject ?: return null
                    if (json.optString("type") == "persona_request") {
                        coordinator.submit(json)
                        val result = GeckoResult<Any>()
                        coordinator.requestPersona { persona -> result.complete(persona) }
                        return result
                    }
                    val accepted = coordinator.submit(json)
                    return GeckoResult.fromValue(JSONObject().put("accepted", accepted))
                }
            },
            NATIVE_APP
        )
    }

    private fun bindBackgroundOnce(extension: WebExtension, coordinator: ShieldCoordinator) {
        val shouldBind = synchronized(lock) {
            if (backgroundBound) false else { backgroundBound = true; true }
        }
        if (!shouldBind) return
        extension.setMessageDelegate(
            object : WebExtension.MessageDelegate {
                override fun onMessage(
                    nativeApp: String,
                    message: Any,
                    sender: WebExtension.MessageSender
                ): GeckoResult<Any>? {
                    if (nativeApp != NATIVE_APP) return null
                    val json = message as? JSONObject ?: return null
                    val accepted = coordinator.submit(json)
                    return GeckoResult.fromValue(JSONObject().put("accepted", accepted))
                }
            },
            NATIVE_APP
        )
    }

    const val EXTENSION_ID = "gaurishankar-shield@gaurishankar.local"
    const val EXTENSION_URI = "resource://android/assets/extensions/gaurishankar-shield/"
    const val NATIVE_APP = "gaurishankarShield"
}
