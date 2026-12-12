# Audio Scheduler - native Android app (exact alarms + background service)

Announcements are scheduled with Android's exact alarm system and played by a foreground service,
so they fire on time with the screen off, the phone locked, or the app closed.
The screen you use to add items is the same scheduler page, shown inside the app.

## Build the APK online (no Android Studio)
1. Create a free GitHub account and a new repository.
2. Upload everything in this folder (keep the hidden `.github` folder).
3. Open the repository's **Actions** tab, pick **Build APK**, press **Run workflow**.
4. After a few minutes download **audio-scheduler-apk** from the finished run, unzip it, and copy `app-debug.apk` to the phone.
5. Open it and allow "Install unknown apps" when asked.

## Build on your computer
Install JDK 17, the Android SDK (Android Studio) and Gradle 8.7, then in this folder run:
`gradle assembleDebug`
The APK is created at `app/build/outputs/apk/debug/app-debug.apk`.
(You can also open the folder in Android Studio; if it reports a missing Gradle wrapper, run `gradle wrapper --gradle-version 8.7` once.)

## First-time setup on the phone (important for reliability)
1. Allow **Notifications** when asked (Android shows a small notification while an announcement plays).
2. On the Schedule tab press **Allow background running (battery)** and allow it.
3. On some brands (Xiaomi, Oppo, Vivo, Huawei, Samsung) also set the app's battery mode to **Unrestricted / No restrictions** and turn on **Autostart** in the phone's settings.
4. Set the phone's **media volume** to a suitable level; the in-app volume slider scales it.
5. Test: add an item for 2 minutes from now, lock the phone, and wait.

## How it works
- Every item gets its own exact alarm (`AlarmManager.setAlarmClock`), which is not delayed by Doze or battery saver.
  Android may show the next alarm icon in the status bar because of this.
- When the alarm fires, a foreground service plays the audio file (MediaPlayer) or speaks the text (the phone's text-to-speech engine) and then stops.
- Alarms are re-armed after a reboot, an app update, and a time or time-zone change.
- Items and their audio files are stored privately inside the app.

## Limits
- Force-stopping the app from Settings cancels its alarms until you open it again (Android rule).
- Spoken messages need a text-to-speech engine (Google Speech Services). For Malayalam, install the Malayalam voice in the phone's text-to-speech settings.
- The announcement chime button plays only while the app is open (it is a manual button).
- The APK is debug-signed: fine for your own devices, not for the Play Store.
- I could not compile or run this project where it was written, so the first build may need small fixes.
