# Architecture

## Startup boundary

1. `GaurishankarApplication` creates no Gecko, database or Shield objects.
2. `SplashActivity` displays an AppCompat layout immediately.
3. `BrowserActivity` calls `setContentView()` before requesting Gecko.
4. `BrowserRuntimeHolder` creates one process-wide runtime.
5. `BrowserSessionHolder` retains the root session across Activity recreation.
6. Popup requests receive a newly opened child session.
7. The initial page does not wait for extension installation; a 650 ms grace period controls only Shield status.

## Event pipeline

```text
Gecko page / webRequest
  -> built-in WebExtension
  -> native messaging
  -> bounded Channel(128, DROP_OLDEST)
  -> Dispatchers.Default.limitedParallelism(1)
  -> Shiva / Ganesha / Krishna / Arjuna
  -> ShieldStateStore
  -> Flow.sample(1 second).distinctUntilChanged()
  -> in-app HUD
```

## Sensor boundary

The network path never cancels, redirects, delays, replaces or overwrites provider traffic or cache. Fetch inspection reads a bounded prefix from a cloned response stream and returns the original response object unchanged. XHR inspection reads at most 4 KB from the page's existing response text.

Shiva changes only selected page-visible fingerprint APIs to a coarse, journey-stable persona. It does not modify packets, response bodies, cookies or cache.

## Journey boundary

The journey ID is derived from a SHA-256 digest of `ssoKey`. Redirects and popup sessions retain the current journey. A changed `ssoKey` or logout resets all four module models and findings.
