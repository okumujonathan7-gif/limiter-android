# Releasing an update

Updates live on the `updates` branch: `latest.json` plus the newest signed `Limiter.apk`.
The app reads `https://raw.githubusercontent.com/okumujonathan7-gif/limiter-android/updates/latest.json`
every few hours (and when opened) and offers "Install update" when `versionCode` is higher than its own.

1. Build with the permanent key and the next version number:
   `./gradlew assembleRelease -PversionCode=3`
   (needs `keystore.properties` pointing at `limiter-release.jks`; never commit either)
   Or run `tools/release.sh 3 "What's new"`, which does steps 1 and 2.
2. On the `updates` branch, replace `Limiter.apk` and set `latest.json`:
   `{"versionCode": 3, "name": "Limiter 1.3", "notes": "What's new", "apk": "Limiter.apk"}`

The repository must be public for phones to read the `updates` branch without logging in.
