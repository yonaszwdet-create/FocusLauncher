# Focus Launcher

An Android home-screen launcher that limits daily time in apps like Facebook, TikTok and Instagram.
When an app reaches its daily limit it disappears from the app list until midnight.

## How it works

1. **Launcher** (`MainActivity`) lists installed apps. Long-press an app to set a daily limit in minutes.
2. **Usage tracking** (`UsageHelper`) reads today's foreground time per app from `UsageStatsManager`.
3. **Hiding**: apps over their limit are removed from the list. The list refreshes every 15 seconds while visible.
4. **Backup blocker** (`BlockerService`, an Accessibility service) sends the user Home if a limited app is
   opened another way (Recents, notification) or passes its limit while open.

## Build and run

1. Open the `FocusLauncher` folder in Android Studio (Koala or newer) and let Gradle sync.
2. Run on a phone (Android 8.0+).
3. Follow the "Finish setup" buttons on the first screen:
   - Allow usage access
   - Turn on the Accessibility blocker
   - Set Focus Launcher as the default home app
4. Long-press an app and set a daily limit.

## Notes

- On Xiaomi, Tecno, Infinix and Samsung phones, turn off battery optimization for this app so the blocker
  is not killed in the background.
- The limit can be changed or removed by long-pressing a visible app. To make that harder, add a PIN
  before the limit dialog.
- Google Play requires a clear disclosure and a declaration form for Accessibility Service use.
- Stronger hiding (the app disappears from every launcher) needs the Device Owner approach, which is a
  separate setup.
