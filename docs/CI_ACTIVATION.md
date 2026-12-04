# CI activation state

`build-android.yml` from Gaurishankar APK CI bootstrap v3 is preserved byte-for-byte at `.github/workflows-disabled/build-android.yml`.

It is intentionally not placed under `.github/workflows/` yet because the current engineering instruction is **do not make an APK yet** and the v3 workflow builds an APK on every push to `main`.

When APK production is explicitly requested, move the file unchanged to `.github/workflows/build-android.yml` in the activation commit, then qualify its dependency lock/verification state before allowing the build to run.
