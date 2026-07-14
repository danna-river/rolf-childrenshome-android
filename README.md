# ROLF Field Android

Native Android 10+ field app for offline child registration and profile edits.
This repository is the Android client only; the existing ROLF web/backend
repository remains the authority for Supabase schema, mobile API handlers,
Drive proxy uploads, device administration, and release gating.

## Current Scope

- Kotlin + Jetpack Compose Android app named `rolf-field-android`.
- Room offline source of truth for country-scoped child records.
- Durable outbox for `create_child` and `update_child` operations.
- Reserved ROLF ID blocks with local sequential consumption and draft fallback.
- WorkManager sync queue constrained to unmetered Wi-Fi and battery-not-low.
- Mock implementation of the `/api/mobile/v1` bootstrap, sync, and media
  staging contract until the backend endpoints ship.
- AES-GCM encrypted pending photo/video files with Keystore-backed keys on
  device and software keys in JVM tests.
- Conflict review flow that requires staff to resolve changed fields manually.
- English and French app chrome; stored child content remains unchanged.
- Backup and device-transfer exclusions for databases, preferences, files,
  thumbnails, and queued media.

The app does not embed Supabase service-role keys, Google Drive credentials, or
backend secrets. Production auth/API wiring should live behind the `RolfApi`
interface and authenticated server-owned route handlers.

## Project Layout

- `app/src/main/java/org/rolf/field/core/db`: Room entities, DAOs, database.
- `app/src/main/java/org/rolf/field/core/data`: repositories and mappers.
- `app/src/main/java/org/rolf/field/core/sync`: sync engine and WorkManager.
- `app/src/main/java/org/rolf/field/core/security`: pending-media encryption.
- `app/src/main/java/org/rolf/field/feature`: Compose screens and view models.
- `app/src/main/res/values*`: English and French strings plus app resources.
- `app/src/test`: JVM and Robolectric tests for repositories, sync, media,
  lease policy, and Room.

## Build And Test

The checked-in Gradle wrapper uses Gradle 8.14. Android SDK location is supplied
locally through `local.properties`, which is intentionally ignored.

```shell
./gradlew test
./gradlew assembleDebug
```

Successful debug builds produce:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Release Notes

Do not commit signing keys. Signed APKs should be produced locally with the
organization-held signing key and distributed only through the approved limited
device channel once ROLF qualifies.
