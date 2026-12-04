(() => {
  "use strict";
  if (globalThis.__GAURISHANKAR_CONTENT_BRIDGE__) return;
  globalThis.__GAURISHANKAR_CONTENT_BRIDGE__ = true;

  const SOURCE = "gaurishankar-fourcore-probe";
  const NATIVE_APP = "gaurishankarShield";
  const MAX_NETWORK_PER_SECOND = 80;
  const MAX_METADATA_PER_SECOND = 20;
  const sessionId = randomId("session");
  const documentId = randomId("document");
  const frameId = randomId(window === window.top ? "top" : "frame");
  let journeyId = "";
  let eventSequence = 0;
  let startedAt = Date.now();
  let networkCount = 0;
  let metadataCount = 0;
  let droppedNetwork = 0;
  let droppedMetadata = 0;
  let probeReady = false;
  let probeFailureSent = false;

  function randomId(prefix) {
    try {
      if (crypto && typeof crypto.randomUUID === "function") return `${prefix}-${crypto.randomUUID()}`;
    } catch (_) {}
    return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 14)}`;
  }

  function sendDirect(payload) {
    return browser.runtime.sendNativeMessage(NATIVE_APP, payload).catch(() => {});
  }

  function flushLossCounters(now) {
    if (!droppedNetwork && !droppedMetadata) return;
    eventSequence += 1;
    sendDirect({
      source: SOURCE,
      sourceEventId: `${sessionId}:${documentId}:loss:${eventSequence}`,
      type: "capture_loss",
      priority: "metadata",
      sessionId, journeyId, frameId, documentId,
      droppedNetwork, droppedMetadata,
      frameUrl: String(location.href || "").slice(0, 4096),
      topFrame: window === window.top,
      timestampMs: now
    });
    droppedNetwork = 0;
    droppedMetadata = 0;
  }

  function allowed(priority) {
    const now = Date.now();
    if (now - startedAt >= 1000) {
      flushLossCounters(now);
      startedAt = now;
      networkCount = 0;
      metadataCount = 0;
    }
    if (priority === "network") {
      networkCount += 1;
      if (networkCount > MAX_NETWORK_PER_SECOND) { droppedNetwork += 1; return false; }
      return true;
    }
    metadataCount += 1;
    if (metadataCount > MAX_METADATA_PER_SECOND) { droppedMetadata += 1; return false; }
    return true;
  }

  function send(payload) {
    const priority = payload.priority === "network" ? "network" : "metadata";
    if (!allowed(priority)) return;
    eventSequence += 1;
    const message = Object.assign({}, payload, {
      sourceEventId: payload.sourceEventId || `${sessionId}:${documentId}:${eventSequence}`,
      bridgeEventId: `${frameId}:${eventSequence}`,
      sessionId,
      journeyId,
      frameId,
      documentId,
      frameUrl: String(location.href || "").slice(0, 4096),
      topFrame: window === window.top,
      bridgeTimestampMs: Date.now()
    });
    sendDirect(message);
  }

  function reportProbeFailure(reason) {
    if (probeReady || probeFailureSent || window !== window.top) return;
    probeFailureSent = true;
    send({ source: SOURCE, type: "probe_error", priority: "metadata", reason: String(reason).slice(0, 240) });
  }

  window.addEventListener("message", event => {
    if (event.source !== window) return;
    const data = event.data;
    if (!data || data.source !== SOURCE || typeof data.type !== "string") return;
    if (data.type === "probe_ready") probeReady = true;
    send(data);
  }, false);

  try {
    const script = document.createElement("script");
    script.src = browser.runtime.getURL("probe.js");
    script.async = false;
    script.dataset.gaurishankarShield = "5.1.0";
    script.addEventListener("load", () => script.remove(), { once: true });
    script.addEventListener("error", () => {
      script.remove();
      reportProbeFailure("Page-world Shield probe was blocked or failed to load");
    }, { once: true });
    (document.documentElement || document.head || document).appendChild(script);
  } catch (error) {
    reportProbeFailure(error);
  }

  setTimeout(() => reportProbeFailure("Page-world Shield probe did not become ready within 650 ms"), 650);

  sendDirect({
    source: SOURCE,
    sourceEventId: `${sessionId}:${documentId}:persona`,
    type: "persona_request",
    priority: "metadata",
    sessionId, frameId, documentId,
    url: String(location.href || "").slice(0, 4096),
    topFrame: window === window.top,
    timestampMs: Date.now()
  }).then(persona => {
    if (!persona || typeof persona !== "object") return;
    journeyId = String(persona.journeyId || "").slice(0, 160);
    window.postMessage({ source: SOURCE, type: "persona_update", persona: Object.assign({}, persona, { sessionId, journeyId, frameId, documentId }) }, "*");
  }).catch(() => {});
})();
