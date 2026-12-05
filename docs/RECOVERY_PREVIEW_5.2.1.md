# 5.2.1 recovery preview

Base: bea72ba2aa7f26858bc9bd70c05d2d5bb1eb478a (published M0 preview).

Source fixes: strong router ownership, engine surface below Pantheon controls, soft capture-extension deadline, late success accepted, explicit degraded HUD, scrolling full metrics, one-second refresh, menu recovery of expanded HUD, navigation history delegates and Android autofill integration. No custom credential collection or credential vault.

Release gates: strict existing source/package workflow; then dedicated Android ARM64 device test (fresh install AND upgrade when signing permits). Test HTTPS search, direct URL, links, reload, back/forward, popup return, offline errors and recovery; verify Prime remains usable with delayed/unavailable extension and capture reports limited; verify HUD on Prime and Echo, drag/collapse/expand, rotation, keyboard and tiny viewport; test save/update/decline/never-save and fill with a user-selected Android password manager using synthetic test accounts, restart and site logout, and confirm no credential material in diagnostic exports. Check persistent site cookies in each engine independently. The Android provider and the website determine final save/fill and session lifetime. Never uninstall an existing app with credentials or other local data solely to bypass a debug signing mismatch.

This is a source candidate, not a device-qualified release.
