# Releasing an update

Every update is a GitHub release whose tag is `v<versionCode>` (e.g. `v3`) with the signed APK attached.
The app checks `releases/latest` (every few hours, and when opened) and offers "Install update".

1. Build with the permanent key and the next version number:
   `./gradlew assembleRelease -PversionCode=3`
   (needs `keystore.properties` pointing at `limiter-release.jks`; never commit either)
2. Create release `v3` and attach `app/build/outputs/apk/release/app-release.apk` as `Limiter.apk`.

The repository must be public for phones to see releases without logging in.
