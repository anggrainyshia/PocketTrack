# PocketTrack

PocketTrack is an Android application built with Kotlin and Jetpack Compose. It provides a lightweight local data store using Room and a modern Compose UI. This repository contains the Android app module, Gradle build config, and dependency management for development and testing.

## Key details

- Android app using Kotlin and Jetpack Compose
- Local persistence with Room and KSP
- Navigation with Navigation Compose
- Material 3 and Material icons
- Minimum Android SDK: 24, Target/Compile SDK: 36
- JVM target: 11

## Features (high level)

- Income and expense tracking with categories, monthly budgets, and savings goals
- USD, SGD, and IDR display with exchange-rate refresh
- Recurring expenses with missed-month catch-up and month-end handling
- Google sign-in and per-user Firestore sync
- Private receipt photos stored in Firebase Storage and viewable across devices
- PIN/biometric app lock, background relocking, and PIN retry cooldowns
- CSV export and light/dark themes

## Requirements

- Android Studio (recommended: latest stable) or the Android SDK + command-line tools
- JDK 17 or newer to run Gradle (app bytecode targets JVM 11)
- Gradle (use the provided Gradle wrapper)

## Getting started

1. Clone the repository:

```bash
git clone https://github.com/anggrainyshia/PocketTrack.git
cd PocketTrack
```

2. Open the project in Android Studio (File → Open) or import the Gradle project.

3. Create or select a Firebase project and register the Android app with package name
   `com.example.pockettrack`. Download its `google-services.json` into `app/` before
   syncing Gradle. This environment-specific file is ignored by Git; CI must supply it
   too. Enable Google sign-in and Cloud Firestore, register your signing certificate
   fingerprints, and configure Firestore rules to restrict each user's data to that
   authenticated user.

4. Let Android Studio sync Gradle. If prompted, install any recommended SDK components.

5. Run the app on an emulator or device from Android Studio (Run ▶) or via the command line:

```bash
./gradlew installDebug
```

## Build & test

- Build debug APK:

```bash
./gradlew assembleDebug
```

- Run unit tests:

```bash
./gradlew test
```

- Run instrumentation tests (connected device/emulator):

```bash
./gradlew connectedAndroidTest
```

## Firebase setup

Enable Google authentication, Cloud Firestore, and Cloud Storage in your own Firebase
project. Supply `app/google-services.json` locally or through CI. Deploy the checked-in
rules after selecting the intended Firebase project:

```bash
firebase deploy --only firestore:rules,storage --project YOUR_PROJECT_ID
```

`firestore.rules` and `storage.rules` isolate data under each authenticated user's UID.
Receipt uploads accept images smaller than 10 MB. The app shares authenticated Storage
paths instead of public download links or device-local photo URIs. Enable Storage and
meet the billing requirements displayed by the Firebase console before testing uploads.
The repository does not deploy rules automatically.

## Data behavior

Recurring templates remain editable in History but do not count toward income, spending,
or budgets. A daily WorkManager job creates due payments locally even when offline;
foreground catch-up also runs after cloud bootstrap. Missed months are generated once,
with the 29th–31st clamped to the last day of shorter months. Stable payment identities
and retained deletion markers prevent duplicate charges and keep deleted payments deleted.
Background-created records upload on the next foreground sync.

Sign-out waits up to 30 seconds for server-confirmed sync before clearing account data
and cached receipts from the device. If sync fails, local data stays available and the
app asks you to retry. Remote updates use client timestamps for last-write-wins conflict
resolution; clocks should be set correctly across devices.

App Lock reappears when the app returns from the background. Five incorrect PINs cause
a 30-second cooldown that survives app restarts. Device-bound encrypted lock preferences
are excluded from Android backup; configure App Lock again on a restored device.

## Verification

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Regression tests cover recurring catch-up, leap-year dates, duplicate prevention,
deleted occurrences, spending totals, PIN cooldowns, sync-session cancellation, durable
deletions, and upgrading a populated version-1 database to the current Room schema.
Room schemas are exported into `app/schemas/` for future migration review.

Before release, verify Google sign-in, two-device sync, account switching during sync,
receipt upload/download, and biometric/background locking on actual devices against
your configured Firebase project. These need a live account and service setup.

## Project layout

- `app/` — Android application module (source, resources, Gradle config)
- `gradle/` — Gradle wrapper and version catalog (`libs.versions.toml`)

## Dependencies

Core dependencies are declared in `app/build.gradle.kts`. Key libraries include:

- AndroidX Core, Lifecycle
- Jetpack Compose (UI, Material3, tooling)
- Navigation Compose
- Room (runtime, ktx) with KSP for code generation
- Material Components

For full list, see `app/build.gradle.kts`.

## Contributing

Contributions are welcome. Good first steps:

1. Open an issue describing a bug or improvement.
2. Create a feature branch and a focused pull request.
3. Add tests for new behavior where applicable.

If you plan to contribute, please add a `LICENSE` file to clarify terms.

## License

No license file is included in this repository. If you own this code, consider adding a license (for example, MIT) by adding a `LICENSE` file at the repository root.

## Contact

Repository owner: `anggrainyshia` (on GitHub). For questions, open an issue.
