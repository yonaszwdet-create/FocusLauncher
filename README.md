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

## Smart limits (one app at a time)

Tap an app, then tap **Analyze this app**. It reads the last 7 days of use of that one app, on the phone, and looks for:

- heavy use: more than 60 minutes a day
- compulsive checking: 50 or more opens a day (with at least 20 minutes of use)
- night use: 10 or more minutes a day between 23:00 and 05:00

If it finds a habit, it suggests a daily limit (about 60 to 90 percent of the average). Tap **Use N min, adjust daily**
to accept it. The limit is then re-calculated once a day for that app only. Typing a limit by hand and saving turns
the automatic adjusting off for that app.

**Bedtime lock** blocks every app that has a limit from 23:00 to 05:00.
It uses fixed rules on the phone. No data is sent anywhere.

## Detox mode

Tap **7 days**, **14 days** or **30 days** on the Detox card. For that many calendar days (today counts as day 1)
every social media and video app is locked completely: a "Detox day X of N" screen covers it and sends you home.

- Apps are found by their Play Store category (social, video) and a list of well-known apps, so apps you install later are covered too.
- Telegram and WhatsApp stay open by default. Tap any app and use **Allow during detox** to change this for that app.
- Stopping early asks for confirmation.
- Detox is checked first, so it applies even to apps that have no limit.

### Detox habit check

On the Detox card, tap **Check my habits**. It reads the last 7 days of use of every social media and video app that
detox would lock (not Telegram or WhatsApp) and shows the minutes a day, opens a day, minutes at night, and the
bad habits it found (heavy use, opening apps very often, use at night). From that it recommends 7, 14 or 30 days.

While detox runs, the card shows how many times you tried to open a locked app (today and in total), and an
estimate of the time saved, based on your average use before the detox started.

The app has its own icon now (a white hourglass on green).

## Block videos only

Turn on **Block videos only** to keep text and photos working while the video screens are blocked:

- YouTube: Shorts are blocked, normal (long) videos still play.
- Facebook: the video player and Reels are blocked, text and photo posts still open.
- Instagram: Reels are blocked.

When a video screen opens, the app goes back (and to the home screen if the video keeps coming back).
This needs the Accessibility service: Settings > Accessibility > Installed apps > Focus Limits.
It only receives events from YouTube, Facebook and Instagram, and stores nothing.

It works by looking for the screen elements a video screen has. Apps change those names when they update,
so it can stop catching some videos after an app update and then needs adjusting (`VideoBlockerService.kt`).
Android may also block the install of apps that use Accessibility: see "Play Protect" below.

### Video time allowance

Under the switches, choose **None**, **10 min**, **30 min** or **1 hour** of video per day. The time spent on a video screen
(Shorts, Reels, video player) counts. When it is used up, video screens are blocked until tomorrow. **None** blocks every video.

### Facebook test log

Facebook hides the names of its screen elements, so detection can miss videos. Turn on **Facebook test log**, open Facebook,
open a video, wait 3 seconds, return to the app and tap **Copy log**, then send the text so the rules can be fixed.

## Play Protect

If the install is blocked: Play Store > profile picture > Play Protect > gear icon > turn off
"Scan apps with Play Protect", install, turn it back on. On Samsung also turn off Auto Blocker while installing.
After installing, if Accessibility is greyed out: Settings > Apps > Focus Limits > three dots > Allow restricted settings.

## Hours and dates

- **Block videos only:** under "When to block", turn on **Only during certain hours** (for example 08:00 to 17:00, or 22:00 to 06:00)
  and/or **Only on certain dates** (from one date to another). Outside those times, videos are not blocked.
- **Detox:** under "Or choose the dates", pick the first and last day and tap **Start detox on these dates**. A start date in the
  future schedules the detox. **Lock only at certain hours of the day** limits the lock to, for example, working hours.

## Protect my settings

- **PIN lock:** the app asks for a PIN every time it is opened. Limits, schedules, detox and the switches cannot be changed
  without it. After 5 wrong tries entering a PIN is paused (30 seconds, longer each time). Turning the lock off asks for the PIN.
  A forgotten PIN can only be removed by clearing the app's data, which also erases all settings.
- **Uninstall protection:** makes the app a device administrator, so Android will not uninstall it until that is turned off first.
- **Permission alert:** if usage access or display over other apps is switched off, a loud notification says the app is not working.

None of this stops someone who really wants to get around it (for example clearing the app's data in Android Settings).
For stronger control use Google Family Link on the phone.

## Block adult content in all apps

The **Block adult content in all apps** card helps you set Android's **Private DNS** to a filtering DNS service
(Android 9 or newer). It works in every browser and app at once, with no extra permission.

Options (Private DNS hostname):

- Cloudflare Family: `family.cloudflare-dns.com` (blocks malware and adult content)
- CleanBrowsing Adult filter: `adult-filter-dns.cleanbrowsing.org`
- CleanBrowsing Family filter: `family-filter-dns.cleanbrowsing.org`

Tap **Copy the name and open Settings**, then: Settings > Connections > More connection settings > Private DNS >
Private DNS provider hostname > paste > Save. The card shows whether the filter is on, and with **Warn me if the filter is turned off**
a notification appears if it is switched off later.

Limits: it blocks by website name, so it cannot filter single posts or videos inside sites and apps that also allow other
content (such as social media feeds). An app or VPN that uses its own DNS can bypass it. In Chrome, check
Settings > Privacy and security > Use secure DNS is not set to a different provider.
