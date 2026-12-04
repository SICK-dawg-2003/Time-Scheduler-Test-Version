# UniSync — Time Scheduling & Management App

**UniSync** is a modern, feature-rich Android application built with **Jetpack Compose (Material 3)**, designed for students and professionals to manage schedules, resolve time conflicts, scan physical timetables with AI OCR, and synchronize tasks seamlessly with Google Accounts and Firebase Firestore.

---

## Features

### 1. Interactive Multi-View Calendar & Canva Redesign
- **4 View Modes**:
  - **`Day View`**: Features a **Live Time Ticker**, a **NOW ACTIVE Schedule Banner** with live remaining minutes, a **Live Red Horizontal Current-Time Indicator Line**, and smooth swipe gestures.
  - **`Week View`**: 7-column tabular rounded-cell matrix with **Horizontal & Vertical Drag-and-Drop Reassignment** across days of the week and hours of the day.
  - **`Month View`**: 6x7 full month grid matrix with task badges and month/year steppers.
  - **`Agenda View`**: Tabular 4-column schedule form table (`TIME` | `ACTIVITY TITLE` | `NOTES / DESCRIPTION` | `CATEGORY`) featuring **0.8x compact font scaling** and **proportional column weights** for 100% alignment across portrait and landscape.
- **Color-Coded Categories**:
  - 🔵 **Work** | 🟢 **Personal** | 🌸 **Health** | 🟣 **Study** | 🍊 **Urgent** | 🩵 **Other**
- **Month & Year Fast Picker**:
  - Tap the Month title (e.g. `November 2026`) to open an interactive **`MonthYearPickerDialog`** with a year stepper (`< 2026 >`) and a 12-month grid (`JAN` – `DEC`).
  - Tap the Calendar Icon to instantly reset the schedule to **Today's Current Date**.

---

### 2. Google Calendar-Style Sidepanel Navigation Drawer
- **Unified Sidepanel Drawer (`ModalNavigationDrawer`)**: Slide-out navigation drawer opened by the Hamburger Icon:
  - **Main Navigation**: Calendar, Scanner
  - **Calendar Views**: Agenda, Day, Week, Month
  - **Theme Color Swatches**: 🟣 `Violet`, 🔵 `Blue`, 🟢 `Emerald`, 🌸 `Rose`
  - **Drawer Profile Footer**: Displays active Google Account avatar, email, provider, and last sync timestamp.
- **100% Hidden in Landscape**: The sidepanel drawer unmounts when closed, ensuring zero peeking pixels or text on the screen edge during landscape rotation.

---

### 3. Overhauled Alarm Engine & Customizable Notification Settings
- **Dual Exact System Alarms (`AlarmManager.setExactAndAllowWhileIdle`)**:
  1. **Lead-Time Reminder Alarm**: Fires `5m`, `15m`, `30m`, or `60m` before the scheduled appointment.
  2. **Exact Start Threshold Alarm**: Fires at the **exact start time** when the appointment hits.
- **Alarm Sound Customization**:
  - Choose between **Notification Chime**, **Loud Alarm Clock**, or **Phone Ringtone**.
  - **Live Audio Preview Controls**: Interactive **Play** / **Stop** preview button with `DisposableEffect` audio lifecycle cleanup (audio stops automatically upon screen exit).
- **Data Management & Cleanup**:
  - **Remove Duplicates**: Automatically scans and merges duplicate task entries.
  - **Clear All Tasks**: Wipes all local and cloud task entries with confirmation.

---

### 4. AI Camera OCR Scanner & ML Kit Document Scanner
- **Google ML Kit Document Scanner API**: Pre-built document scanner (`Doc Scanner AI`) featuring automatic edge detection, perspective correction, shadow removal, and contrast enhancement.
- **Google ML Kit Text Recognition v2**: On-device AI Optical Character Recognition (OCR) with 2D bounding-box spatial analysis.
- **Zero-Hallucination 1:1 Image Extraction**:
  - **Vertical Time Line Stitching**: Combines vertically-split time digits and meridiems (e.g. `08:00` above `AM` ➡ `08:00 AM`).
  - **Academic Timetable Support**: Parses subject codes (like `CC4`, `SocSci`, `CC17`, `CIT22`), course titles, multi-slot class days (`TTH`, `MWF`), and room numbers (`CITCS 3I GROUP B / FLD`).
  - Strict extraction policy ensures no fake fallback tasks are ever generated.

---

### 5. Google Account Sync & Firebase Firestore Cloud Storage
- **Google Account Switcher Modal (`AccountProfileSection.kt`)**:
  - Queries on-device Google accounts via Android `AccountManager`.
  - Switch active sync accounts, add new accounts, or open device sync settings.
- **Firebase Firestore Real-Time Sync**:
  - Automatically mirrors local tasks to cloud path `users/{uid}/tasks`.
  - Keeps schedules synced across multiple Android devices.

---

## Complete List of APIs Used

### 1. Android System & Hardware APIs
- **`AlarmManager` (`android.app.AlarmManager`)**: Schedules exact background system alarms via `setExactAndAllowWhileIdle()` that fire even when the app is closed or the phone is in Doze mode.
- **`NotificationManager` & `NotificationChannel` (`android.app.NotificationManager`)**: Configures high-priority (`IMPORTANCE_HIGH`) heads-up notification channels with custom sound URIs and vibration patterns.
- **`RingtoneManager` (`android.media.RingtoneManager`)**: Fetches system audio URIs for Notification Chimes, Alarm Clocks, and Ringtones, and provides live audio preview playback via `getRingtone()`.
- **`AccountManager` (`android.accounts.AccountManager`)**: Queries on-device registered Google accounts (`com.google`) to populate the profile switcher footer and auto-scope sync tasks.
- **`Settings` API (`android.provider.Settings`)**: Launches native system settings screens (`ACTION_SYNC_SETTINGS`, `ACTION_ADD_ACCOUNT`) for managing Google accounts.
- **`Intent` API (`android.content.Intent`)**: Triggers implicit share intents (`Intent.ACTION_SEND`) for exporting schedule text to messaging, email, and notes apps.

### 2. AndroidX & Jetpack APIs
- **`Jetpack Compose` (`androidx.compose.ui` / `material3`)**: Modern declarative UI framework powering all screens, Material 3 components, dynamic themes, and layout animations.
- **`CameraX` (`androidx.camera.core`, `camera-camera2`, `camera-lifecycle`, `camera-view`)**: Lifecycle-aware Android camera framework managing camera preview (`PreviewView`), shutter capture (`ImageCapture`), and focus metering.
- **`Navigation Compose` (`androidx.navigation.compose`)**: Handles screen-to-screen navigation state between Calendar, Scanner, and Modal Bottom Sheets.
- **`ActivityResultLauncher` (`androidx.activity.result.contract`)**: Manages dynamic runtime permission requests for `CAMERA` and `POST_NOTIFICATIONS` (Android 13+).

### 3. Google Play Services & AI Vision APIs
- **`Google ML Kit Text Recognition v2 API` (`com.google.mlkit.vision.text`)**: On-device AI Optical Character Recognition (OCR) engine that processes image frames and returns 2D spatial text hierarchies (`TextBlock` ➡ `Line` ➡ `Element`).
- **`Google ML Kit Document Scanner API` (`com.google.mlkit.vision.documentscanner`)**: Google Play Services Document Scanner UI providing automatic document edge detection, 3D perspective correction, shadow removal, and contrast enhancement.

### 4. Firebase Cloud APIs
- **`Firebase Firestore API` (`com.google.firebase.firestore`)**: Cloud NoSQL database API providing real-time snapshot listeners (`addSnapshotListener`), batch commits (`batch()`), and cloud persistence for user tasks (`users/{uid}/tasks`).
- **`Firebase Auth API` (`com.google.firebase.auth`)**: Manages user authentication state listeners (`addAuthStateListener`) and scopes database collections per user ID.

---

## Technology Stack & Architecture

- **Language**: Kotlin
- **UI Framework**: Jetpack Compose (Material 3)
- **Architecture**: MVVM (Model-View-ViewModel) with `StateFlow`, `SharedPreferences`, and Repository Pattern
- **Camera & AI Vision**:
  - Android Jetpack CameraX (`androidx.camera:camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`)
  - Google ML Kit Text Recognition v2 (`com.google.android.gms:play-services-mlkit-text-recognition`)
  - Google ML Kit Document Scanner API (`com.google.android.gms:play-services-mlkit-document-scanner`)
- **Backend & Cloud**:
  - Firebase Firestore (`com.google.firebase:firebase-firestore-ktx`)
  - Firebase Auth (`com.google.firebase:firebase-auth-ktx`)
  - Google Play Services Base
- **Build System**: Gradle with Kotlin DSL and Version Catalog (`libs.versions.toml`)
- **Device Support**: `minSdk = 26` (Android 8.0 Oreo+) and `compileSdk = 37` / `targetSdk = 34` (Android 14)

---

## Installation & Deployment

### Method 1: Pre-built Standalone APK
You can install the ready-to-use APK directly on your physical Android phone:
- **APK Path**: `G:\Time-Scheduling-App-UniSync\UniSync_TimeScheduler.apk`

### Method 2: Build from Source in Android Studio
1. Clone this repository:
   ```bash
   git clone https://github.com/SICK-dawg-2003/Time-Scheduler-Test-Version.git
   ```
2. Open the project in **Android Studio** (Ladybug or newer).
3. Connect your Android smartphone via USB or Wireless Debugging.
4. Click **Run `app`** (`Shift + F10`) or run Gradle assemble:
   ```powershell
   ./gradlew app:assembleDebug
   ```

---

## License
This project is developed for educational and personal productivity scheduling purposes.
