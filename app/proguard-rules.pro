# GeckoView uses JNI and reflection across its Java/native boundary.
-keep class org.mozilla.geckoview.** { *; }
-dontwarn org.mozilla.geckoview.**

# Prime is constructed reflectively by the dependency-free Hydra shell.
-keep class com.gaurishankar.pantheon.PrimeEngine { public <init>(...); *; }
-keep class com.gaurishankar.pantheon.SecureExportProvider { *; }

# Proof bundle models are externally verifiable; preserve stable field names.
-keepclassmembers class com.gaurishankar.pantheon.proofcore.** { <fields>; }
