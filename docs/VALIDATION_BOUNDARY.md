# Validation boundary

## Verified locally

- Offline JDK 17 / Gradle 8.13 / AGP 8.13.2 build
- Clean build with no Gradle build cache
- Kotlin and Java compilation
- 10 JVM fixtures, 0 failures
- JavaScript syntax checks
- Page-probe smoke fixture
- 51/51 static architecture checks
- Android resource and manifest processing
- DEX and duplicate-class processing
- Gecko arm64 native packaging
- APK ZIP integrity
- APK Signature Scheme v2
- 16 KB native alignment
- No Room, SQLCipher, WorkManager, OkHttp, MessagePack or protobuf application dependencies/classes

## Not physically verified

No Android device or emulator was connected. Therefore these remain real-device gates:

- installation and launcher behavior
- first Gecko page rendering / black-screen absence
- keyboard, focus and navigation controls
- operator login and `ssoKey` URL behavior
- popup and iframe behavior on live providers
- live native-messaging delivery
- site-CSP interaction with page-world probe injection
- provider-specific bet/win schema extraction
- WebSocket-only game behavior
- renderer crash recovery
- background/foreground stability
- one-hour session stability
- actual PSS below 150 MB

The APK is debug-signed and locally verified. It is not signed with a production publishing key and is not claimed as device-proven production software.
