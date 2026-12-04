# RC3 Validation Boundary

This build is source-compiled, fixture-tested, debug-signed and binary-audited. No physical Android device or emulator was connected.

Verified locally:

- exact clean offline assembly;
- 51/51 architecture audit;
- 18/18 JVM fixtures;
- document-start probe behavior;
- final merged permissions;
- SnakeYAML compatibility classes in DEX;
- absence of java.beans;
- ZIP, signature and alignment integrity.

Not yet device-proven:

- Gecko first render on the target phone;
- live WebExtension registration and provider events;
- provider-specific payload field extraction;
- one-hour stability, PSS and battery behavior;
- behavior of optional Gecko features after their permissions were declined.
