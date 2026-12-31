# PyCode — Python IDE for Android

A native Android Python IDE (Kotlin + Jetpack Compose) with offline CPython via Chaquopy.

## Build

```bash
./gradlew assembleDebug
```

Requires JDK 17, Android SDK 36, and network for first build (Chaquopy/dependencies).

## Signing (release)

Set environment variables or `keystore.properties`:

- `ANDROID_KEYSTORE_PATH`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

## GitHub Actions

Workflow: `.github/workflows/android.yml`. Add these secrets in the repo settings:

- `ANDROID_KEYSTORE_BASE64` — base64 of the signing keystore
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Pushing a tag `v*` builds and publishes a release with the APK attached.
