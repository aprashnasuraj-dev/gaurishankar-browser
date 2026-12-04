(() => {
  "use strict";
  if (globalThis.__GAURISHANKAR_FOURCORE_PROBE__) return;
  Object.defineProperty(globalThis, "__GAURISHANKAR_FOURCORE_PROBE__", {
    value: true, writable: false, configurable: false, enumerable: false
  });

  const SOURCE = "gaurishankar-fourcore-probe";
  const MAX_BODY = 4096;
  const MAX_RECOGNIZED_BODY = 16384;
  const MAX_WS_TEXT_PREFIX = 256;
  const MAX_WS_HASH_BYTES = 65536;
  const MAX_WS_SENSITIVE_SCAN_CHARS = 4096;
  const MAX_WS_EVENTS_PER_SECOND = 64;
  const MAX_WS_IN_FLIGHT = 16;
  let requestSequence = 0;
  let evidenceSequence = 0;
  let persona = {
    hardwareConcurrency: 4,
    deviceMemoryBucket: "medium",
    platformFamily: "Linux armv8l",
    screenBucket: "1080p",
    timezoneBucket: "UTC",
    webglRenderer: "Google SwiftShader",
    webglVendor: "Google Inc.",
    canvasNoiseSeed: 0x4753484b
  };

  function safe(fn, fallback) { try { return fn(); } catch (_) { return fallback; } }
  function nextId(prefix) { requestSequence += 1; return `${prefix}-${Date.now().toString(36)}-${requestSequence.toString(36)}`; }
  function emit(type, payload = {}, priority = "metadata") {
    try {
      evidenceSequence += 1;
      window.postMessage(Object.assign({
        source: SOURCE,
        sourceEventId: `page-${Date.now().toString(36)}-${evidenceSequence.toString(36)}`,
        type,
        priority,
        timestampMs: Date.now(),
        pageUrl: String(location.href || "").slice(0, 4096)
      }, payload), "*");
    } catch (_) {}
  }
  function payloadLimit(url) {
    const category = classify(url);
    return category === "CONFIG" || category === "SPIN" || category === "SETTLEMENT" ? MAX_RECOGNIZED_BODY : MAX_BODY;
  }
  function bounded(value, url = "") {
    const text = String(value == null ? "" : value);
    const limit = payloadLimit(url);
    return { body: text.slice(0, limit), captureLimited: text.length > limit, originalLength: text.length };
  }
  function numberValue(value) {
    const parsed = typeof value === "number" ? value : Number(String(value).replace(/,/g, ""));
    return Number.isFinite(parsed) ? parsed : null;
  }
  function classify(url) {
    const value = String(url || "").toLowerCase();
    if (/config|manifest|paytable|bootstrap|rules/.test(value)) return "CONFIG";
    if (/settle|settlement|balance|wallet/.test(value)) return "SETTLEMENT";
    if (/heartbeat|keepalive|\/ping|health/.test(value)) return "HEARTBEAT";
    return "SPIN";
  }
  function relevantSpinUrl(url) { return /fg5\/req|spin|round|bet/i.test(String(url || "")); }

  const BET_KEYS = new Set(["betamount", "bet_amount", "bet", "wager", "stake", "totalbet", "total_bet"]);
  const WIN_KEYS = new Set(["winamount", "win_amount", "win", "payout", "totalwin", "total_win", "award"]);
  const ROUND_KEYS = new Set(["roundid", "round_id", "gameroundid", "game_round_id"]);
  const RULES_KEYS = new Set(["rulesversion", "rules_version", "gameversion", "game_version", "paytableversion", "paytable_version", "modelversion", "model_version"]);

  function extractFields(root) {
    let bet = null, win = null, roundId = "", rulesVersion = "";
    const queue = [{ value: root, depth: 0 }];
    let visited = 0;
    while (queue.length && visited < 256) {
      const entry = queue.shift();
      visited += 1;
      if (entry.depth > 5 || entry.value == null) continue;
      if (typeof entry.value === "string" && /^[\[{]/.test(entry.value.trim())) {
        const nested = safe(() => JSON.parse(entry.value), null);
        if (nested != null) queue.push({ value: nested, depth: entry.depth + 1 });
        continue;
      }
      if (Array.isArray(entry.value)) {
        entry.value.slice(0, 64).forEach(value => queue.push({ value, depth: entry.depth + 1 }));
        continue;
      }
      if (typeof entry.value !== "object") continue;
      Object.keys(entry.value).slice(0, 64).forEach(key => {
        const normalized = key.toLowerCase();
        const value = entry.value[key];
        if (bet == null && BET_KEYS.has(normalized)) bet = numberValue(value);
        if (win == null && WIN_KEYS.has(normalized)) win = numberValue(value);
        if (!roundId && ROUND_KEYS.has(normalized)) roundId = String(value || "").slice(0, 160);
        if (!rulesVersion && RULES_KEYS.has(normalized)) rulesVersion = String(value || "").slice(0, 160);
        if ((value && typeof value === "object") || typeof value === "string") {
          queue.push({ value, depth: entry.depth + 1 });
        }
      });
    }
    return { bet, win, roundId, rulesVersion };
  }

  function prefixField(text, names) {
    const value = String(text || "");
    for (const name of names) {
      const expression = new RegExp(`(?:["']?${name}["']?)\s*[:=]\s*["']?([A-Za-z0-9_.:-]{1,160})`, "i");
      const match = value.match(expression);
      if (match) return match[1];
    }
    return "";
  }

  function prefixMetadata(text) {
    return {
      roundId: prefixField(text, ["roundId", "round_id", "gameRoundId", "game_round_id"]),
      rulesVersion: prefixField(text, ["rulesVersion", "rules_version", "gameVersion", "game_version", "paytableVersion", "paytable_version", "modelVersion", "model_version"])
    };
  }

  function inspectSpin(url, text, requestId, fallbackRoundId, captureLimited = false) {
    if (!relevantSpinUrl(url)) return;
    const parsed = safe(() => JSON.parse(String(text || "")), null);
    if (parsed == null) {
      const prefix = prefixMetadata(text);
      emit(captureLimited ? "spin_partial" : "spin_invalid", {
        url: String(url).slice(0, 4096), requestId,
        roundId: prefix.roundId || fallbackRoundId || "", rulesVersion: prefix.rulesVersion || "",
        valid: false, captureLimited, reason: captureLimited ? "JSON capture prefix truncated before complete parse" : "Malformed JSON wrapper"
      }, "network");
      return;
    }
    const fields = extractFields(parsed);
    if (fields.bet == null || fields.win == null) {
      emit("spin_invalid", { url: String(url).slice(0, 4096), requestId, roundId: fields.roundId || fallbackRoundId || "", rulesVersion: fields.rulesVersion || "", valid: false, reason: "Missing betAmount or winAmount" }, "network");
      return;
    }
    emit("spin_observation", {
      url: String(url).slice(0, 4096), requestId,
      roundId: fields.roundId || fallbackRoundId || "",
      rulesVersion: fields.rulesVersion || "",
      betAmount: fields.bet, winAmount: fields.win, valid: true
    }, "network");
  }

  function extractMetadataFromText(text) {
    const parsed = safe(() => JSON.parse(String(text || "")), null);
    if (parsed == null) return prefixMetadata(text);
    const fields = extractFields(parsed);
    return { roundId: fields.roundId || "", rulesVersion: fields.rulesVersion || "" };
  }

  window.addEventListener("message", event => {
    if (event.source !== window || !event.data || event.data.source !== SOURCE || event.data.type !== "persona_update") return;
    if (event.data.persona && typeof event.data.persona === "object") persona = Object.assign({}, persona, event.data.persona);
  });

  function fingerprintRead(api) { emit("fingerprint_read", { api: String(api).slice(0, 96) }); }

  function overrideNavigator(name, valueProvider) {
    const owner = Object.getPrototypeOf(navigator);
    const descriptor = safe(() => Object.getOwnPropertyDescriptor(owner, name), null);
    if (!descriptor || descriptor.configurable === false) return;
    safe(() => Object.defineProperty(owner, name, {
      configurable: true,
      enumerable: descriptor.enumerable,
      get() { fingerprintRead(`navigator.${name}`); return valueProvider(); }
    }));
  }
  overrideNavigator("hardwareConcurrency", () => Number(persona.hardwareConcurrency || 4));
  overrideNavigator("platform", () => String(persona.platformFamily || "Linux armv8l"));
  overrideNavigator("deviceMemory", () => persona.deviceMemoryBucket === "low" ? 2 : persona.deviceMemoryBucket === "high" ? 8 : 4);

  [window.WebGLRenderingContext, window.WebGL2RenderingContext].forEach(ContextType => {
    if (!ContextType || !ContextType.prototype || typeof ContextType.prototype.getParameter !== "function") return;
    const original = ContextType.prototype.getParameter;
    ContextType.prototype.getParameter = function(parameter) {
      if (parameter === 37445) { fingerprintRead("webgl.renderer"); return String(persona.webglRenderer || "Google SwiftShader"); }
      if (parameter === 37446) { fingerprintRead("webgl.vendor"); return String(persona.webglVendor || "Google Inc."); }
      return original.call(this, parameter);
    };
  });

  if (window.HTMLCanvasElement) {
    const originalToDataURL = HTMLCanvasElement.prototype.toDataURL;
    const originalToBlob = HTMLCanvasElement.prototype.toBlob;

    function privacyCanvas(source) {
      return safe(() => {
        const width = Number(source.width) || 0;
        const height = Number(source.height) || 0;
        if (width <= 0 || height <= 0) return null;
        const clone = document.createElement("canvas");
        clone.width = width;
        clone.height = height;
        const context = clone.getContext("2d", { willReadFrequently: true });
        if (!context) return null;
        context.drawImage(source, 0, 0);
        const seed = Number(persona.canvasNoiseSeed || 0x4753484b) >>> 0;
        const x = ((seed ^ Math.imul(width, 2654435761)) >>> 0) % width;
        const y = (((seed >>> 8) ^ Math.imul(height, 2246822519)) >>> 0) % height;
        const pixel = context.getImageData(x, y, 1, 1);
        const channel = (seed >>> 16) % 3;
        pixel.data[channel] = pixel.data[channel] ^ 1;
        context.putImageData(pixel, x, y);
        return clone;
      }, null);
    }

    HTMLCanvasElement.prototype.toDataURL = function() {
      fingerprintRead("canvas.toDataURL");
      const clone = privacyCanvas(this);
      return clone ? originalToDataURL.apply(clone, arguments) : originalToDataURL.apply(this, arguments);
    };

    if (typeof originalToBlob === "function") {
      HTMLCanvasElement.prototype.toBlob = function() {
        fingerprintRead("canvas.toBlob");
        const clone = privacyCanvas(this);
        return clone ? originalToBlob.apply(clone, arguments) : originalToBlob.apply(this, arguments);
      };
    }
  }

  const AudioType = window.AudioContext || window.webkitAudioContext;
  if (AudioType && AudioType.prototype) {
    const descriptor = safe(() => Object.getOwnPropertyDescriptor(AudioType.prototype, "baseLatency"), null);
    if (descriptor && descriptor.configurable !== false) {
      safe(() => Object.defineProperty(AudioType.prototype, "baseLatency", {
        configurable: true,
        enumerable: descriptor.enumerable,
        get() { fingerprintRead("audiocontext.baseLatency"); return 0.028; }
      }));
    }
  }

  if (window.Intl && Intl.DateTimeFormat && Intl.DateTimeFormat.prototype.resolvedOptions) {
    const originalResolvedOptions = Intl.DateTimeFormat.prototype.resolvedOptions;
    Intl.DateTimeFormat.prototype.resolvedOptions = function() {
      fingerprintRead("intl.timeZone");
      const result = originalResolvedOptions.call(this);
      return Object.assign({}, result, { timeZone: "UTC" });
    };
  }

  function bodyText(body) {
    if (body == null) return "";
    if (typeof body === "string") return bounded(body).body;
    if (typeof URLSearchParams !== "undefined" && body instanceof URLSearchParams) return bounded(body.toString()).body;
    return "";
  }

  async function readResponsePrefix(response, url) {
    const clone = safe(() => response.clone(), null);
    if (!clone || !clone.body || typeof clone.body.getReader !== "function") {
      return { body: "", captureLimited: true, unavailable: true };
    }
    const reader = clone.body.getReader();
    const decoder = new TextDecoder("utf-8", { fatal: false });
    let text = "";
    let captureLimited = false;
    const limit = payloadLimit(url);
    try {
      while (text.length <= limit) {
        const part = await reader.read();
        if (part.done) break;
        text += decoder.decode(part.value, { stream: true });
        if (text.length > limit) {
          captureLimited = true;
          await reader.cancel().catch(() => {});
          break;
        }
      }
      if (!captureLimited) text += decoder.decode();
    } catch (_) {
      return { body: text.slice(0, limit), captureLimited: true, unavailable: true };
    }
    return { body: text.slice(0, limit), captureLimited, unavailable: false };
  }

  if (typeof window.fetch === "function") {
    const originalFetch = window.fetch;
    window.fetch = function(input, init) {
      const url = typeof input === "string" ? input : (input && input.url) || "";
      const requestId = nextId("fetch");
      const startedAt = Date.now();
      const requestText = bodyText(init && init.body);
      const requestMeta = extractMetadataFromText(requestText);
      const roundId = requestMeta.roundId;
      emit("http_request", { requestId, roundId, rulesVersion: requestMeta.rulesVersion, url: String(url).slice(0, 4096), category: classify(url), payloadKind: "METADATA_ONLY" }, "network");
      return originalFetch.apply(this, arguments).then(response => {
        readResponsePrefix(response, response.url || url).then(captured => {
          const responseUrl = String(response.url || url).slice(0, 4096);
          const responseMeta = extractMetadataFromText(captured.body);
          emit("http_response", {
            requestId, roundId: responseMeta.roundId || roundId, rulesVersion: responseMeta.rulesVersion || requestMeta.rulesVersion,
            url: responseUrl, category: classify(responseUrl), payloadKind: "JSON",
            durationMs: Math.max(0, Date.now() - startedAt), body: captured.body,
            captureLimited: captured.captureLimited, captureUnavailable: captured.unavailable
          }, "network");
          inspectSpin(responseUrl, captured.body, requestId, roundId, captured.captureLimited);
        }).catch(() => {
          emit("http_response", { requestId, roundId, url: String(url).slice(0, 4096), category: classify(url), durationMs: Math.max(0, Date.now() - startedAt), captureLimited: true }, "network");
        });
        return response;
      }, error => {
        emit("http_response", { requestId, roundId, url: String(url).slice(0, 4096), category: classify(url), durationMs: Math.max(0, Date.now() - startedAt) }, "network");
        throw error;
      });
    };
  }

  if (typeof window.XMLHttpRequest === "function") {
    const originalOpen = XMLHttpRequest.prototype.open;
    const originalSend = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function(method, url) {
      this.__gsUrl = String(url || "");
      this.__gsRequestId = nextId("xhr");
      return originalOpen.apply(this, arguments);
    };
    XMLHttpRequest.prototype.send = function(body) {
      const url = this.__gsUrl || "";
      const requestId = this.__gsRequestId || nextId("xhr");
      const startedAt = Date.now();
      const requestText = bodyText(body);
      const requestMeta = extractMetadataFromText(requestText);
      const roundId = requestMeta.roundId;
      emit("http_request", { requestId, roundId, rulesVersion: requestMeta.rulesVersion, url: url.slice(0, 4096), category: classify(url), payloadKind: "METADATA_ONLY" }, "network");
      this.addEventListener("loadend", () => {
        let captured = { body: "", captureLimited: false };
        if (this.responseType === "" || this.responseType === "text") {
          const length = safe(() => this.responseText.length, 0);
          const limit = payloadLimit(this.responseURL || url);
          captured = { body: safe(() => this.responseText.slice(0, limit), ""), captureLimited: length > limit };
        } else if (this.responseType === "json") {
          captured = bounded(safe(() => JSON.stringify(this.response), ""), this.responseURL || url);
        }
        const responseUrl = String(this.responseURL || url).slice(0, 4096);
        const responseMeta = extractMetadataFromText(captured.body);
        emit("http_response", {
          requestId, roundId: responseMeta.roundId || roundId, rulesVersion: responseMeta.rulesVersion || requestMeta.rulesVersion,
          url: responseUrl, category: classify(responseUrl), payloadKind: "JSON",
          durationMs: Math.max(0, Date.now() - startedAt), body: captured.body, captureLimited: captured.captureLimited
        }, "network");
        inspectSpin(responseUrl, captured.body, requestId, roundId, captured.captureLimited);
      }, { once: true });
      return originalSend.apply(this, arguments);
    };
  }

  const websocketWindow = { startedAt: Date.now(), accepted: 0, dropped: 0, lossTimer: null };
  let websocketInFlight = 0;

  function flushWebSocketLoss() {
    if (websocketWindow.lossTimer) {
      clearTimeout(websocketWindow.lossTimer);
      websocketWindow.lossTimer = null;
    }
    if (websocketWindow.dropped <= 0) return;
    emit("capture_loss", {
      reason: "WebSocket metadata bounded by rate and in-flight limits",
      droppedNetwork: websocketWindow.dropped,
      droppedMetadata: 0
    }, "network");
    websocketWindow.dropped = 0;
  }

  function recordWebSocketDrop() {
    websocketWindow.dropped += 1;
    if (!websocketWindow.lossTimer) websocketWindow.lossTimer = setTimeout(flushWebSocketLoss, 1000);
  }

  function allowWebSocketFrame() {
    const now = Date.now();
    if (now - websocketWindow.startedAt >= 1000) {
      flushWebSocketLoss();
      websocketWindow.startedAt = now;
      websocketWindow.accepted = 0;
    }
    if (websocketWindow.accepted >= MAX_WS_EVENTS_PER_SECOND || websocketInFlight >= MAX_WS_IN_FLIGHT) {
      recordWebSocketDrop();
      return false;
    }
    websocketWindow.accepted += 1;
    websocketInFlight += 1;
    return true;
  }

  function redactWebSocketText(value) {
    const sample = String(value == null ? "" : value).slice(0, 4096);
    const quoted = /(["']?(?:password|passwd|pwd|token|access[_-]?token|refresh[_-]?token|authorization|cookie|session(?:id|key|token)?|secret|api[_-]?key|sso[_-]?key)["']?\s*[:=]\s*)(["'])([\s\S]{1,2048}?)\2/ig;
    const bare = /(["']?(?:password|passwd|pwd|token|access[_-]?token|refresh[_-]?token|authorization|cookie|session(?:id|key|token)?|secret|api[_-]?key|sso[_-]?key)["']?\s*[:=]\s*)([^"'\s,;}&]{1,2048})/ig;
    const bearer = /\bbearer\s+[A-Za-z0-9._~+/=-]{4,2048}/ig;
    const sensitive = quoted.test(sample) || bare.test(sample) || bearer.test(sample);
    quoted.lastIndex = 0; bare.lastIndex = 0; bearer.lastIndex = 0;
    const redacted = sample
      .replace(quoted, (_match, prefix, quote) => `${prefix}${quote}<redacted>${quote}`)
      .replace(bare, (_match, prefix) => `${prefix}<redacted>`)
      .replace(bearer, "Bearer <redacted>");
    return { prefix: redacted.slice(0, MAX_WS_TEXT_PREFIX), sensitive };
  }

  async function sha256Hex(bytes) {
    const digest = await crypto.subtle.digest("SHA-256", bytes);
    return Array.from(new Uint8Array(digest)).map(value => value.toString(16).padStart(2, "0")).join("");
  }

  async function websocketPayload(value) {
    try {
      let hashBytes, payloadLength, payloadKind, opcode, textPrefix = "", sensitiveRedacted = false;
      let websocketHashComplete = false;
      if (typeof value === "string") {
        const privacy = redactWebSocketText(value);
        const sensitivityScanComplete = value.length <= MAX_WS_SENSITIVE_SCAN_CHARS;
        textPrefix = privacy.prefix;
        sensitiveRedacted = privacy.sensitive;
        payloadKind = "WEBSOCKET_TEXT";
        opcode = 1;
        const boundedSource = value.slice(0, MAX_WS_HASH_BYTES);
        hashBytes = new TextEncoder().encode(boundedSource);
        if (hashBytes.byteLength > MAX_WS_HASH_BYTES) hashBytes = hashBytes.slice(0, MAX_WS_HASH_BYTES);
        payloadLength = sensitivityScanComplete ? new TextEncoder().encode(value).byteLength : value.length;
        websocketHashComplete = sensitivityScanComplete && !sensitiveRedacted && hashBytes.byteLength === payloadLength;
        if (!sensitivityScanComplete) hashBytes = new Uint8Array(0);
      } else if (value instanceof ArrayBuffer) {
        payloadLength = value.byteLength;
        hashBytes = new Uint8Array(value, 0, Math.min(value.byteLength, MAX_WS_HASH_BYTES));
        payloadKind = "WEBSOCKET_BINARY";
        opcode = 2;
        websocketHashComplete = value.byteLength <= MAX_WS_HASH_BYTES;
      } else if (ArrayBuffer.isView(value)) {
        payloadLength = value.byteLength;
        hashBytes = new Uint8Array(value.buffer, value.byteOffset, Math.min(value.byteLength, MAX_WS_HASH_BYTES));
        payloadKind = "WEBSOCKET_BINARY";
        opcode = 2;
        websocketHashComplete = value.byteLength <= MAX_WS_HASH_BYTES;
      } else if (typeof Blob !== "undefined" && value instanceof Blob) {
        payloadLength = value.size;
        hashBytes = new Uint8Array(await value.slice(0, MAX_WS_HASH_BYTES).arrayBuffer());
        payloadKind = "WEBSOCKET_BINARY";
        opcode = 2;
        websocketHashComplete = value.size <= MAX_WS_HASH_BYTES;
      } else {
        return { payloadLength: 0, payloadHash: "", payloadKind: "METADATA_ONLY", opcode: -1, textPrefix: "", websocketHashedBytes: 0, websocketHashComplete: false, sensitiveRedacted: false };
      }
      const payloadHash = sensitiveRedacted || hashBytes.byteLength === 0 ? "" : await sha256Hex(hashBytes);
      return {
        payloadLength,
        payloadHash,
        payloadKind,
        opcode,
        textPrefix,
        websocketHashedBytes: sensitiveRedacted ? 0 : hashBytes.byteLength,
        websocketHashComplete,
        sensitiveRedacted,
        limited: textPrefix.length < payloadLength || !websocketHashComplete
      };
    } catch (_) {
      return { payloadLength: 0, payloadHash: "", payloadKind: "METADATA_ONLY", opcode: -1, textPrefix: "", websocketHashedBytes: 0, websocketHashComplete: false, sensitiveRedacted: false, unavailable: true, limited: true };
    }
  }

  if (typeof window.WebSocket === "function") {
    const OriginalWebSocket = window.WebSocket;
    const WrappedWebSocket = function(url, protocols) {
      const socket = protocols === undefined ? new OriginalWebSocket(url) : new OriginalWebSocket(url, protocols);
      const socketId = nextId("ws");
      const socketUrl = String(url || "").slice(0, 4096);
      const reportFrame = (direction, data) => {
        if (!allowWebSocketFrame()) return;
        websocketPayload(data).then(meta => {
          const ids = extractMetadataFromText(meta.textPrefix);
          emit("websocket_frame", {
            requestId: socketId, url: socketUrl, roundId: ids.roundId, rulesVersion: ids.rulesVersion,
            category: classify(socketUrl), websocketDirection: direction, websocketOpcode: meta.opcode,
            websocketPayloadLength: meta.payloadLength, websocketPayloadHash: meta.payloadHash,
            websocketHashedBytes: meta.websocketHashedBytes, websocketHashComplete: meta.websocketHashComplete,
            sensitiveRedacted: meta.sensitiveRedacted, payloadKind: meta.payloadKind,
            body: meta.payloadKind === "WEBSOCKET_TEXT" ? meta.textPrefix : undefined,
            captureLimited: meta.limited === true, captureUnavailable: meta.unavailable === true
          }, "network");
        }).catch(() => {
          emit("capture_loss", { reason: "WebSocket metadata processing failed", droppedNetwork: 1, droppedMetadata: 0 }, "network");
        }).then(() => { websocketInFlight = Math.max(0, websocketInFlight - 1); });
      };
      const originalSend = socket.send;
      socket.send = function(data) {
        reportFrame("CLIENT_TO_SERVER", data);
        return originalSend.apply(this, arguments);
      };
      socket.addEventListener("message", event => reportFrame("SERVER_TO_CLIENT", event.data));
      return socket;
    };
    WrappedWebSocket.prototype = OriginalWebSocket.prototype;
    Object.setPrototypeOf(WrappedWebSocket, OriginalWebSocket);
    ["CONNECTING", "OPEN", "CLOSING", "CLOSED"].forEach(name => { if (name in OriginalWebSocket) WrappedWebSocket[name] = OriginalWebSocket[name]; });
    window.WebSocket = WrappedWebSocket;
  }

  // Generic bounded DOM observer: only changed/added nodes, never full-document traversal.
  const seenOutcomeText = new Set();
  function inspectOutcomeText(value) {
    const text = String(value || "").trim().slice(0, 240);
    if (!text || seenOutcomeText.has(text)) return;
    seenOutcomeText.add(text);
    if (seenOutcomeText.size > 128) seenOutcomeText.delete(seenOutcomeText.values().next().value);
    const match = text.match(/(?:win|won|loss|lost|payout|result|score|balance|total)\s*[:=]?\s*([+-]?\d+(?:[.,]\d+)?)/i);
    if (!match) return;
    const valueNumber = Number(match[1].replace(",", "."));
    if (!Number.isFinite(valueNumber)) return;
    emit("echo_outcome", { win: valueNumber > 0, value: valueNumber, reason: text.slice(0, 160) }, "metadata");
  }
  const mutationRoot = document.documentElement || document.body;
  if (mutationRoot && typeof MutationObserver === "function") {
    const observer = new MutationObserver(records => {
      let budget = 48;
      for (const record of records) {
        if (budget-- <= 0) break;
        if (record.type === "characterData") inspectOutcomeText(record.target && record.target.nodeValue);
        else for (const node of Array.from(record.addedNodes || []).slice(0, 8)) {
          if (budget-- <= 0) break;
          inspectOutcomeText(node && node.textContent);
        }
      }
    });
    observer.observe(mutationRoot, { childList: true, subtree: true, characterData: true });
  }

  emit("probe_ready", {
    url: String(location.href || "").slice(0, 4096),
    hookContractCount: 12,
    limits: { bodyChars: MAX_BODY, recognizedBodyChars: MAX_RECOGNIZED_BODY, networkPerSecond: 80, metadataPerSecond: 20, domNodesPerBatch: 48 }
  }, "network");
})();
