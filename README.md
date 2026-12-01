# FitRoutine Android app

## Build in Android Studio
1. Extract the zip.
2. Android Studio > Open > choose the FitRoutine-project folder.
3. Wait for Gradle sync (needs internet; accept any SDK download).
4. Build > Build App Bundle(s) / APK(s) > Build APK(s).
5. APK: app/build/outputs/apk/debug/app-debug.apk

## Install on the phone
Copy the APK to the phone, tap it, and allow installing from that source.
Then open the app, allow notifications, and use Settings > Test reminder.

## Good to know
- Reminders cover the next 14 days. Open the app now and then to extend them.
- If reminders are late or missing, set the app's battery usage to Unrestricted.
- An APK you build is signed with a different key from the ready-made one.
  To switch, export a backup, uninstall, install, then import.
- Page: app/src/main/assets/index.html
