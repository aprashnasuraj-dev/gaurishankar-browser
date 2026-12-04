(() => {
  "use strict";
  const NATIVE_APP = "gaurishankarShield";
  const SOURCE = "gaurishankar-proofshield-background";
  const pending = new Map();
  const MAX_PENDING = 64;
  const extensionSessionId = `background-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
  let sequence = 0;
  let pendingEvictions = 0;

  function classify(url) {
    const value = String(url || "").toLowerCase();
    if (/config|manifest|paytable|bootstrap|rules/.test(value)) return "CONFIG";
    if (/settle|settlement|balance|wallet/.test(value)) return "SETTLEMENT";
    if (/heartbeat|keepalive|\/ping|health/.test(value)) return "HEARTBEAT";
    return "SPIN";
  }

  function limitFor(category) { return category === "CONFIG" || category === "SETTLEMENT" || category === "SPIN" ? 16384 : 4096; }
  function boundedText(value, limit = 4096) { return String(value == null ? "" : value).slice(0, limit); }

  function requestBodyText(body, limit) {
    try {
      if (!body) return "";
      if (body.formData) return boundedText(JSON.stringify(body.formData), limit);
      if (body.raw && body.raw.length && body.raw[0].bytes) {
        return boundedText(new TextDecoder("utf-8", { fatal: false }).decode(body.raw[0].bytes), limit);
      }
    } catch (_) {}
    return "";
  }

  function extractValue(text, names) {
    const value = String(text || "");
    for (const name of names) {
      const expression = new RegExp(`(?:${name})["'\\s:=]+([A-Za-z0-9_.:-]{1,160})`, "i");
      const match = value.match(expression);
      if (match) return match[1];
    }
    return "";
  }
  function extractRoundId(text) { return extractValue(text, ["roundId", "round_id", "gameRoundId"]); }
  function extractRulesVersion(text) { return extractValue(text, ["rulesVersion", "rules_version", "gameVersion", "paytableVersion", "modelVersion"]); }

  function send(message) {
    sequence += 1;
    browser.runtime.sendNativeMessage(NATIVE_APP, Object.assign({
      source: SOURCE,
      sourceEventId: `${extensionSessionId}:${sequence}`,
      sessionId: extensionSessionId,
      timestampMs: Date.now()
    }, message)).catch(() => {});
  }

  function remember(id, value) {
    pending.set(id, value);
    if (pending.size > MAX_PENDING) {
      pending.delete(pending.keys().next().value);
      pendingEvictions += 1;
      send({ type: "capture_loss", priority: "metadata", reason: "background_pending_eviction", droppedNetwork: pendingEvictions });
    }
  }

  browser.webRequest.onBeforeRequest.addListener(details => {
    const category = classify(details.url);
    const text = requestBodyText(details.requestBody, limitFor(category));
    const value = {
      startedAt: Date.now(),
      roundId: extractRoundId(text),
      rulesVersion: extractRulesVersion(text),
      category,
      url: boundedText(details.url, 4096)
    };
    remember(details.requestId, value);
    send({
      type: "web_request_start",
      priority: "network",
      requestId: String(details.requestId).slice(0, 128),
      roundId: value.roundId,
      rulesVersion: value.rulesVersion,
      category: value.category,
      url: value.url,
      payloadKind: "METADATA_ONLY"
    });
  }, { urls: ["<all_urls>"], types: ["xmlhttprequest", "websocket"] }, ["requestBody"]);

  browser.webRequest.onCompleted.addListener(details => {
    const value = pending.get(details.requestId);
    pending.delete(details.requestId);
    send({
      type: "web_request_complete",
      priority: "network",
      requestId: String(details.requestId).slice(0, 128),
      roundId: value ? value.roundId : "",
      rulesVersion: value ? value.rulesVersion : "",
      category: value ? value.category : classify(details.url),
      url: boundedText(details.url, 4096),
      durationMs: value ? Math.max(0, Date.now() - value.startedAt) : -1,
      payloadKind: "METADATA_ONLY"
    });
  }, { urls: ["<all_urls>"], types: ["xmlhttprequest", "websocket"] });

  browser.webRequest.onErrorOccurred.addListener(details => {
    const value = pending.get(details.requestId);
    pending.delete(details.requestId);
    send({
      type: "web_request_error",
      priority: "network",
      requestId: String(details.requestId).slice(0, 128),
      roundId: value ? value.roundId : "",
      rulesVersion: value ? value.rulesVersion : "",
      category: value ? value.category : classify(details.url),
      url: boundedText(details.url, 4096),
      durationMs: value ? Math.max(0, Date.now() - value.startedAt) : -1,
      reason: boundedText(details.error, 240),
      payloadKind: "METADATA_ONLY"
    });
  }, { urls: ["<all_urls>"], types: ["xmlhttprequest", "websocket"] });
})();
