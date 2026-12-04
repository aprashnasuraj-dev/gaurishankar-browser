package com.gaurishankar.browser.ai

data class AssistantSource(val id: String, val excerpt: String, val sourceUrl: String?)
data class ReadOnlyAssistantRequest(val instruction: String, val selectedSources: List<AssistantSource>)
data class ReadOnlyAssistantResponse(val text: String, val citedSourceIds: Set<String>)

/** Deliberately exposes no browser-engine, credential, form-submit or mutation capability. */
interface ReadOnlyAssistant {
    fun respond(request: ReadOnlyAssistantRequest): ReadOnlyAssistantResponse
}
