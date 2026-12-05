package com.gaurishankar.pantheon

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.SafeBrowsingResponse
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.LinkedHashMap
import org.json.JSONObject

/** Active WebView Shield ring. It observes bounded clones and never changes responses. */
class EchoEngine(
    private val frame: FrameLayout,
    private val host: BrowserEngineHost,
    private val coordinator: ShieldCoordinator
) : BrowserEngine {
    override val ring: ShieldRing = ShieldRing.ECHO
    private var webView: WebView? = null
    private var desktopMode = false
    private var mobileUserAgent = ""
    private val requestStarts = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 64
    }
    private val redirects = ArrayDeque<Long>(8)
    private var lastUrl = "about:blank"

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    override fun start(initialUrl: String): Result<Unit> = runCatching {
        val created = WebView(frame.context)
        created.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            if (android.os.Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = true
        }
        webView = created
        mobileUserAgent = created.settings.userAgentString
        applySiteMode(created)
        created.importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_YES
        android.webkit.CookieManager.getInstance().setAcceptCookie(true)
        created.addJavascriptInterface(EchoJavascriptBridge(coordinator), BRIDGE_NAME)
        created.webViewClient = EchoClient()
        created.webChromeClient = EchoChromeClient()
        frame.addView(created, 0, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        webView = created
        lastUrl = initialUrl
        created.loadUrl(initialUrl)
    }

    override fun setDesktopMode(enabled: Boolean, reloadPage: Boolean) {
        if (desktopMode == enabled) return
        desktopMode = enabled
        webView?.let { view ->
            applySiteMode(view)
            // WebView may itself reload when user agent changes. Do not dispatch a second reload.
        }
    }

    private fun applySiteMode(view: WebView) {
        val settings = view.settings
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = desktopMode
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.userAgentString = if (desktopMode) SiteMode.desktopUserAgent(mobileUserAgent) else mobileUserAgent
    }

    override fun navigate(url: String) { lastUrl = url; webView?.loadUrl(url) }
    override fun goBack(): Boolean = webView?.let { if (it.canGoBack()) { it.goBack(); true } else false } ?: false
    override fun goForward(): Boolean = webView?.let { if (it.canGoForward()) { it.goForward(); true } else false } ?: false
    override fun reload() { webView?.reload() }

    override fun destroy() {
        val active = webView
        webView = null
        active?.let { view ->
            runCatching {
                view.stopLoading()
                view.webViewClient = WebViewClient()
                view.webChromeClient = WebChromeClient()
                view.removeJavascriptInterface(BRIDGE_NAME)
                view.loadUrl("about:blank")
                view.clearHistory()
                view.removeAllViews()
                if (view.parent === frame) frame.removeView(view)
                view.destroy()
                android.webkit.CookieManager.getInstance().flush()
            }
        }
        webView = null
    }

    private inner class EchoClient : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            host.onEngineProgress(10, true)
            val resolved = url.orEmpty().take(4096)
            if (resolved.isNotBlank()) {
                lastUrl = resolved
                host.onEngineLocation(resolved)
                coordinator.observeNavigation(resolved)
                observeRedirectBurst()
            }
            // Best-effort early injection. WebView has no guaranteed document-start API in this
            // dependency-free build, so coverage remains explicitly LIMITED until the bridge confirms.
            view.evaluateJavascript(ECHO_SCRIPT, null)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            host.onEngineProgress(100, false)
            url?.takeIf { it.isNotBlank() }?.let {
                lastUrl = it
                host.onEngineLocation(it)
            }
            view.evaluateJavascript(ECHO_SCRIPT, null)
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString().take(4096)
            val key = requestKey(url, request.method)
            synchronized(requestStarts) { requestStarts[key] = SystemClock.elapsedRealtime() }
            coordinator.observeEchoRequestStructure(url, request.method, request.requestHeaders.keys.sorted().take(24))
            return null
        }

        override fun onLoadResource(view: WebView, url: String) {
            val boundedUrl = url.take(4096)
            val now = SystemClock.elapsedRealtime()
            val start = synchronized(requestStarts) {
                val exact = requestStarts.remove(requestKey(boundedUrl, "GET"))
                exact ?: requestStarts.entries.firstOrNull { it.key.endsWith("|$boundedUrl") }?.let { entry ->
                    requestStarts.remove(entry.key)
                    entry.value
                }
            }
            if (start != null) coordinator.observeEchoLatency(boundedUrl, (now - start).coerceIn(0L, 300_000L))
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                coordinator.observeEchoFailure("WebView load error ${error.errorCode}: ${error.description}")
                host.onEngineProgress(100, false)
                host.onPageLoadFailed()
            }
        }

        override fun onSafeBrowsingHit(
            view: WebView,
            request: WebResourceRequest,
            threatType: Int,
            callback: SafeBrowsingResponse
        ) {
            coordinator.observeEchoFailure("Android Safe Browsing flagged threat type $threatType")
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                callback.backToSafety(true)
            } else {
                view.stopLoading()
            }
        }
    }

    private inner class EchoChromeClient : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            host.onEngineProgress(newProgress.coerceIn(0, 100), newProgress < 100)
        }

        override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean {
            if (consoleMessage.message().startsWith("GS_ECHO:")) {
                coordinator.observeEchoDiagnostic(consoleMessage.message().removePrefix("GS_ECHO:").take(180))
                return true
            }
            return false
        }
    }

    private fun observeRedirectBurst() {
        val now = SystemClock.elapsedRealtime()
        redirects.addLast(now)
        while (redirects.isNotEmpty() && now - redirects.first() > 2_000L) redirects.removeFirst()
        while (redirects.size > 8) redirects.removeFirst()
        if (redirects.size >= 4) {
            coordinator.observeEchoRedirectBurst(redirects.size, 2_000L)
            redirects.clear()
        }
    }

    private fun requestKey(url: String, method: String): String = "${method.take(12)}|$url"

    private class EchoJavascriptBridge(private val coordinator: ShieldCoordinator) {
        @JavascriptInterface
        fun postMessage(raw: String?) {
            if (raw.isNullOrBlank() || raw.length > 12_000) return
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
            coordinator.submitEcho(json)
        }
    }

    companion object {
        private const val BRIDGE_NAME = "HydraBridge"
        private val ECHO_SCRIPT = """
            (() => {
              'use strict';
              if (window.__GS_HYDRA_ECHO__) return;
              Object.defineProperty(window, '__GS_HYDRA_ECHO__', { value: true });
              const MAX_BODY = 4096;
              const MAX_WS_TEXT_PREFIX = 256;
              const MAX_WS_HASH_BYTES = 65536;
              const MAX_WS_SENSITIVE_SCAN_CHARS = 4096;
              const MAX_WS_EVENTS_PER_SECOND = 64;
              const MAX_WS_IN_FLIGHT = 16;
              const MAX_SEEN = 128;
              const seen = new Set();
              let eventSequence = 0;
              const send = payload => {
                try {
                  eventSequence += 1;
                  HydraBridge.postMessage(JSON.stringify(Object.assign({
                    sourceEventId:'echo-'+Date.now().toString(36)+'-'+eventSequence.toString(36),
                    timestampMs:Date.now(),url:String(location.href).slice(0,4096)
                  }, payload)));
                } catch (_) {}
              };
              const bounded = value => {
                const text = String(value == null ? '' : value);
                return { body:text.slice(0,MAX_BODY), limited:text.length>MAX_BODY };
              };
              const classifyValue = value => value === null ? 'null' : Array.isArray(value) ? 'array' : typeof value;
              const schema = text => {
                try {
                  const parsed = JSON.parse(text);
                  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return 'primitive:' + classifyValue(parsed);
                  return Object.keys(parsed).sort().slice(0,64).map(k => k + ':' + classifyValue(parsed[k])).join('|');
                } catch (_) { return 'text'; }
              };
              const outcome = text => {
                const sample = String(text || '').slice(0,240);
                // DOM text is never treated as a wager or payout. It is only a low-confidence
                // classification signal and cannot enter RTP, settlement, or proof calculations.
                const winMatch = sample.match(/(?:^|\b)(?:win|won|winner|payout|prize)(?:\b|\s*[:=])/i);
                const lossMatch = sample.match(/(?:^|\b)(?:loss|lost|lose|no\s+win)(?:\b|\s*[:=])/i);
                if (!winMatch && !lossMatch) return;
                send({type:'echo_outcome', outcomeClass:winMatch&&!lossMatch?'WIN':lossMatch&&!winMatch?'LOSS':'UNKNOWN', extractionConfidence:0.25, text:sample});
              };
              const fingerprint = [navigator.userAgent,navigator.platform,navigator.hardwareConcurrency,screen.width,screen.height,screen.colorDepth,Intl.DateTimeFormat().resolvedOptions().timeZone].join('|');
              send({type:'echo_fingerprint', fingerprint:fingerprint.slice(0,1024)});

              if (typeof window.fetch === 'function') {
                const originalFetch = window.fetch;
                window.fetch = function(input, init) {
                  const started = performance.now();
                  const target = typeof input === 'string' ? input : (input && input.url) || '';
                  return originalFetch.apply(this, arguments).then(response => {
                    const clone = response.clone();
                    clone.text().then(text => {
                      const capture = bounded(text);
                      send({type:'echo_response',url:String(response.url||target).slice(0,4096),body:capture.body,captureLimited:capture.limited,schema:schema(capture.body),durationMs:Math.max(0,Math.round(performance.now()-started))});
                      outcome(capture.body);
                    }).catch(() => {});
                    return response;
                  });
                };
              }

              if (window.XMLHttpRequest) {
                const open = XMLHttpRequest.prototype.open;
                const sendXhr = XMLHttpRequest.prototype.send;
                XMLHttpRequest.prototype.open = function(method,url) { this.__gsEchoUrl=String(url||''); this.__gsEchoStarted=0; return open.apply(this,arguments); };
                XMLHttpRequest.prototype.send = function(body) {
                  this.__gsEchoStarted=performance.now();
                  this.addEventListener('loadend', () => {
                    if (this.responseType !== '' && this.responseType !== 'text' && this.responseType !== 'json') return;
                    const raw = this.responseType === 'json' ? JSON.stringify(this.response) : this.responseText;
                    const capture = bounded(raw);
                    send({type:'echo_response',url:String(this.responseURL||this.__gsEchoUrl||'').slice(0,4096),body:capture.body,captureLimited:capture.limited,schema:schema(capture.body),durationMs:Math.max(0,Math.round(performance.now()-this.__gsEchoStarted))});
                    outcome(capture.body);
                  }, {once:true});
                  return sendXhr.apply(this,arguments);
                };
              }

              const websocketWindow = {startedAt:Date.now(),accepted:0,dropped:0,lossTimer:null};
              let websocketInFlight=0;
              const flushWebSocketLoss = () => {
                if(websocketWindow.lossTimer){clearTimeout(websocketWindow.lossTimer);websocketWindow.lossTimer=null;}
                if(websocketWindow.dropped<=0)return;
                send({type:'capture_loss',reason:'Echo WebSocket metadata bounded by rate and in-flight limits',droppedNetwork:websocketWindow.dropped,droppedMetadata:0,captureLimited:true});
                websocketWindow.dropped=0;
              };
              const recordWebSocketDrop = () => {
                websocketWindow.dropped+=1;
                if(!websocketWindow.lossTimer)websocketWindow.lossTimer=setTimeout(flushWebSocketLoss,1000);
              };
              const allowWebSocketFrame = () => {
                const now=Date.now();
                if(now-websocketWindow.startedAt>=1000){
                  flushWebSocketLoss();
                  websocketWindow.startedAt=now;websocketWindow.accepted=0;
                }
                if(websocketWindow.accepted>=MAX_WS_EVENTS_PER_SECOND||websocketInFlight>=MAX_WS_IN_FLIGHT){recordWebSocketDrop();return false;}
                websocketWindow.accepted+=1;websocketInFlight+=1;return true;
              };

              const redactFrameText = value => {
                const sample=String(value==null?'':value).slice(0,4096);
                const quoted=/(["']?(?:password|passwd|pwd|token|access[_-]?token|refresh[_-]?token|authorization|cookie|session(?:id|key|token)?|secret|api[_-]?key|sso[_-]?key)["']?\s*[:=]\s*)(["'])([\s\S]{1,2048}?)\2/ig;
                const bare=/(["']?(?:password|passwd|pwd|token|access[_-]?token|refresh[_-]?token|authorization|cookie|session(?:id|key|token)?|secret|api[_-]?key|sso[_-]?key)["']?\s*[:=]\s*)([^"'\s,;}&]{1,2048})/ig;
                const bearer=/\bbearer\s+[A-Za-z0-9._~+/=-]{4,2048}/ig;
                const sensitive=quoted.test(sample)||bare.test(sample)||bearer.test(sample);
                quoted.lastIndex=0;bare.lastIndex=0;bearer.lastIndex=0;
                const redacted=sample
                  .replace(quoted,(_match,prefix,quote)=>prefix+quote+'<redacted>'+quote)
                  .replace(bare,(_match,prefix)=>prefix+'<redacted>')
                  .replace(bearer,'Bearer <redacted>');
                return {prefix:redacted.slice(0,MAX_WS_TEXT_PREFIX),sensitive};
              };
              const sha256Hex = async bytes => {
                if(!globalThis.crypto||!crypto.subtle) return '';
                const digest=await crypto.subtle.digest('SHA-256',bytes);
                return Array.from(new Uint8Array(digest)).map(value=>value.toString(16).padStart(2,'0')).join('');
              };
              const describeFrame = async data => {
                try {
                  let hashBytes,payloadLength,payloadKind,websocketOpcode,body,sensitiveRedacted=false,websocketHashComplete=false;
                  if(typeof data==='string'){
                    const privacy=redactFrameText(data);
                    const sensitivityScanComplete=data.length<=MAX_WS_SENSITIVE_SCAN_CHARS;
                    body=privacy.prefix;sensitiveRedacted=privacy.sensitive;payloadKind='WEBSOCKET_TEXT';websocketOpcode=1;
                    hashBytes=new TextEncoder().encode(data.slice(0,MAX_WS_HASH_BYTES));
                    if(hashBytes.byteLength>MAX_WS_HASH_BYTES) hashBytes=hashBytes.slice(0,MAX_WS_HASH_BYTES);
                    payloadLength=sensitivityScanComplete?new TextEncoder().encode(data).byteLength:data.length;
                    websocketHashComplete=sensitivityScanComplete&&!sensitiveRedacted&&hashBytes.byteLength===payloadLength;
                    if(!sensitivityScanComplete)hashBytes=new Uint8Array(0);
                  }else if(data instanceof ArrayBuffer){
                    payloadLength=data.byteLength;hashBytes=new Uint8Array(data,0,Math.min(data.byteLength,MAX_WS_HASH_BYTES));payloadKind='WEBSOCKET_BINARY';websocketOpcode=2;websocketHashComplete=data.byteLength<=MAX_WS_HASH_BYTES;
                  }else if(ArrayBuffer.isView(data)){
                    payloadLength=data.byteLength;hashBytes=new Uint8Array(data.buffer,data.byteOffset,Math.min(data.byteLength,MAX_WS_HASH_BYTES));payloadKind='WEBSOCKET_BINARY';websocketOpcode=2;websocketHashComplete=data.byteLength<=MAX_WS_HASH_BYTES;
                  }else if(typeof Blob!=='undefined'&&data instanceof Blob){
                    payloadLength=data.size;hashBytes=new Uint8Array(await data.slice(0,MAX_WS_HASH_BYTES).arrayBuffer());payloadKind='WEBSOCKET_BINARY';websocketOpcode=2;websocketHashComplete=data.size<=MAX_WS_HASH_BYTES;
                  }else{
                    return {captureLimited:true,payloadKind:'METADATA_ONLY',websocketOpcode:-1,websocketPayloadLength:0,websocketPayloadHash:'',websocketHashedBytes:0,websocketHashComplete:false,sensitiveRedacted:false};
                  }
                  const websocketPayloadHash=sensitiveRedacted||hashBytes.byteLength===0?'':await sha256Hex(hashBytes);
                  if(!websocketPayloadHash) websocketHashComplete=false;
                  return {
                    body:payloadKind==='WEBSOCKET_TEXT'?body:undefined,
                    captureLimited:payloadKind!=='WEBSOCKET_TEXT'||body.length<payloadLength||!websocketHashComplete,
                    payloadKind,websocketOpcode,websocketPayloadLength:payloadLength,
                    websocketPayloadHash,websocketHashedBytes:sensitiveRedacted?0:hashBytes.byteLength,
                    websocketHashComplete,sensitiveRedacted
                  };
                }catch(_){
                  return {captureLimited:true,captureUnavailable:true,payloadKind:'METADATA_ONLY',websocketOpcode:-1,websocketPayloadLength:0,websocketPayloadHash:'',websocketHashedBytes:0,websocketHashComplete:false,sensitiveRedacted:false};
                }
              };
              if (typeof window.WebSocket === 'function') {
                const NativeWebSocket = window.WebSocket;
                const reportFrame = (socket,direction,data) => {
                  if(!allowWebSocketFrame()) return;
                  describeFrame(data).then(detail=>{
                    send(Object.assign({type:'websocket_frame',url:String(socket.url||location.href).slice(0,4096),websocketDirection:direction},detail));
                  }).catch(()=>{
                    send({type:'capture_loss',reason:'Echo WebSocket metadata processing failed',droppedNetwork:1,droppedMetadata:0,captureLimited:true});
                  }).then(()=>{websocketInFlight=Math.max(0,websocketInFlight-1);});
                };
                function ShieldWebSocket(url, protocols) {
                  const socket = protocols === undefined ? new NativeWebSocket(url) : new NativeWebSocket(url, protocols);
                  const nativeSend = socket.send;
                  socket.send = function(data) {
                    reportFrame(socket,'CLIENT_TO_SERVER',data);
                    return nativeSend.call(this,data);
                  };
                  socket.addEventListener('message',event=>reportFrame(socket,'SERVER_TO_CLIENT',event.data));
                  return socket;
                }
                ShieldWebSocket.prototype = NativeWebSocket.prototype;
                Object.setPrototypeOf(ShieldWebSocket, NativeWebSocket);
                ['CONNECTING','OPEN','CLOSING','CLOSED'].forEach(name=>{if(name in NativeWebSocket) ShieldWebSocket[name]=NativeWebSocket[name];});
                try { Object.defineProperty(ShieldWebSocket, 'name', {value:'WebSocket'}); } catch (_) {}
                window.WebSocket = ShieldWebSocket;
              }

              const inspectNode = node => {
                if (!node) return;
                const text = node.nodeType === Node.TEXT_NODE ? node.nodeValue : node.textContent;
                const value = String(text || '').trim().slice(0,240);
                if (!value || seen.has(value)) return;
                seen.add(value);
                if (seen.size > MAX_SEEN) seen.delete(seen.values().next().value);
                outcome(value);
              };
              const observer = new MutationObserver(records => {
                let budget=48;
                for (const record of records) {
                  if (budget-- <= 0) break;
                  if (record.type === 'characterData') inspectNode(record.target);
                  else for (const node of Array.from(record.addedNodes).slice(0,8)) { if (budget-- <= 0) break; inspectNode(node); }
                }
              });
              const root = document.documentElement || document.body;
              if (root) observer.observe(root,{childList:true,subtree:true,characterData:true});
              send({type:'echo_ready',captureLimited:true,reason:'WebView bridge is best-effort and may miss bootstrap/cross-origin traffic'});
            })();
        """.trimIndent()
    }
}
