# Focus Limits

Sets a daily time limit for apps like Facebook, TikTok and Instagram. It works with your normal
home screen (for example Samsung One UI), so you do not need to change your launcher.

## How it works

1. Open the app and tap an app in the list to set its daily limit in minutes.
2. A small background service checks every 2 seconds which app is open, using Android usage access.
3. When an app reaches its limit, a full-screen "Time's up" screen covers it and you are sent
   to the home screen. The app works again after midnight.

## Setup on the phone

1. Allow usage access.
2. Allow display over other apps.
3. Allow notifications (Android 13+), so Android keeps the service alive.
4. Samsung: Settings > Battery > Background usage limits > Never sleeping apps > add Focus Limits.

## Build

Push to `main`. GitHub Actions builds the debug APK. Download it from the Actions run, under
Artifacts. Or open the folder in Android Studio and run it.
