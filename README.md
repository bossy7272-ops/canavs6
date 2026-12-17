# SOUNDARYA SAPPH Field — Native Android Field Visitor App

Pre-configured native Android (Kotlin) Field Visitor app for **SOUNDARYA SAPPHIRES**.

- **Portal URL**: `https://opushub.in/canvas-field/BZwDLXosve2PGPEoc4Wq`
- **Business ID**: `BZwDLXosve2PGPEoc4Wq`
- **Package ID**: `com.ledgerlink.canvasfield.bzwdlxosve2pgpeoc4wq`
- **Version**: `1.0.0` (Build `1`)

## What This App Includes
1. **Resilient Native Background GPS Service** (`FieldLocationService.kt` + `ServiceRecoveryReceiver.kt` + `GpsWatchdogWorker.kt`):
   - Uses Google Play Services `FusedLocationProviderClient` with `FOREGROUND_SERVICE_TYPE_LOCATION` and short timed upload wake locks for battery efficiency.
   - Survives screen lock, minimizing, and task swipe-away (`android:stopWithTask="false"`, `onTaskRemoved` alarm recovery, `BOOT_COMPLETED`, and WorkManager watchdog).
   - Buffers up to 500 GPS pings offline with original capture timestamps and flushes automatically as soon as mobile data or Wi-Fi reconnects.
   - Includes **OEM Battery & AutoStart Optimization** shortcuts for Samsung, Xiaomi/Redmi/POCO, OPPO/Realme, OnePlus, and Vivo/iQOO.
2. **Inset-Safe Canvas Field WebView Shell** (`MainActivity.kt`):
   - Handles Android 15 edge-to-edge `WindowInsetsCompat` (status bar, 3-button/gesture navigation bar, display cutouts, and soft keyboard `ime()`) so top headers and bottom tabs never overlap system UI.
   - Exposes full **GPS Diagnostics** telemetry (service status, permissions, last GPS coordinates, last server upload & HTTP status, offline queue size) directly inside the Field Portal.
   - Native Camera & Photo Upload support, `tel:` dialing, and Google Maps turn-by-turn handoff.

---

## Option 1: Build Your APK in the Cloud with GitHub Actions (No Android Studio Needed)

1. Unzip this folder and create a new **private** GitHub repository.
2. Push all files inside `canvas-field-android-bzwdlxosve2pgpeoc4wq/` to the repository's `main` branch.
3. Open the **Actions** tab on GitHub and click **Build Canvas Field APK → Run workflow** (or wait ~3 minutes after push).
4. Download the compiled **`canvas-field-bzwdlxosve2pgpeoc4wq-apk`** artifact from the workflow summary.
5. Return to **Canvas Admin → Mobile App** and upload the `.apk` file so all Field Visitors can install it via QR code or direct link.

---

## Option 2: Build Locally in Android Studio

1. Open the `canvas-field-android-bzwdlxosve2pgpeoc4wq` folder in **Android Studio (Jellyfish / Ladybug or newer)** with JDK 17.
2. Wait for Gradle Sync to finish.
3. Choose **Build → Build Bundle(s) / APK(s) → Build APK(s)** (or run `gradle assembleDebug` in Terminal).
4. Locate your APK at `app/build/outputs/apk/debug/app-debug.apk` and upload it in **Canvas Admin → Mobile App**.
