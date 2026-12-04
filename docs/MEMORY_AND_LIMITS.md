# Memory and bounded-state limits

| Component | Design ceiling |
|---|---:|
| Shiva persona and 100-read ring | 64 KB |
| Ganesha three EWMA models and 64 pending requests | 128 KB |
| Krishna 16-entry LRU and digests | 256 KB |
| Arjuna two 100-entry DoubleArrays and CUSUM | 32 KB |
| Native event channel | 512 KB |
| State and HUD projection | 128 KB |
| Temporary bounded payload prefix | 256 KB |
| Headroom | 640 KB |
| **Total design ceiling** | **2,016 KB** |

This is a design/state budget, not a measured Android PSS result. GeckoView native renderer PSS requires a physical Android device to measure.

Additional limits:

- Response prefix: 4,096 characters/bytes-equivalent textual prefix
- CRC32 prefix: 512 bytes
- SHA-256 prefix: 4,096 bytes
- Krishna baselines: 16
- Ganesha pending correlations: 64
- Arjuna retained spins: 100
- Fingerprint-read ring: 100
- Native event channel: 128, oldest dropped on overflow
- Error-log disk ceiling: two 512 KB rotating files, approximately 1 MB total
