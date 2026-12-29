# aftermoon

Offline-first Android music player built with Kotlin, Jetpack Compose, Material 3, and Media3 ExoPlayer.

The Android package is `com.afterlife` (named `afterlife` in `metadata.json`), with optional Node.js backend services under `backend/`.

## Features

- Local audio scanning, ID3 metadata parsing with `jaudiotagger`, and Room persistence.
- Background playback with Media3 ExoPlayer, media session controls, stream caching, and smart shuffling.
- Lyrics parsing and repository under `com.example.data.lyrics`.
- Song downloads and public music export via `com.example.data.download`.
- Cloud sync and local backups using Firebase Auth, Cloud Firestore, WorkManager, and `LocalBackupManager`.
- Nearby listening jam sessions under `com.example.data.jam`.
- Discovery shelves, artwork vault resolution, and Wrapped-style listening summaries.

## Project layout

- `app/` holds the Android application (`minSdk 24`, `targetSdk 36`, `compileSdk 36`).
- `backend/recommendations-api/` is an optional Vercel-deployable recommendations API (`node --test`).
- `backend/spotify-proxy/` is an optional Spotify proxy service with a `Dockerfile` and Vercel config.
- `firestore.rules` and `firestore.test.js` define and test Firestore security rules.

## Build and test

1. Add `app/google-services.json` from your Firebase project.
2. Copy `.env.example` to `.env` if you deploy the optional recommendations backend, and set `RECOMMENDATIONS_API_URL` (or configure it in the app settings).
3. Run the release build with Gradle:

```sh
./gradlew :app:assembleRelease --no-daemon --stacktrace
```

Run the recommendations API tests from `backend/recommendations-api`:

```sh
npm test
```

## CI

GitHub Actions builds the release APK in `.github/workflows/build.yml` using `KEYSTORE_BASE64` and `sdk.dir=$ANDROID_HOME`.
