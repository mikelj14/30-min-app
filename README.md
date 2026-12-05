<p align="center">
  <img src="art/readme-hero.svg" alt="30 Min: the first 30 minutes are yours. A phone shows the block screen: 24:17 left, the sun rising over the hills.">
</p>

[![CI](https://github.com/mikelj14/30-min-app/actions/workflows/ci.yml/badge.svg)](https://github.com/mikelj14/30-min-app/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/mikelj14/30-min-app?label=download&color=FF8A65)](https://github.com/mikelj14/30-min-app/releases/latest)

Do you have a hard time getting out of bed without reaching for your phone?
Me too. Five minutes of news turns into forty, and the morning is gone before
it started. So I built 30 Min.

## What it does

The first time you unlock your phone in the morning, 30 Min covers the screen
with a countdown. No apps, no feeds, no messages until it runs out. Then your
phone is yours again, and the app counts the morning toward your streak.

- **You pick a wake time and the length.** For example: block 30 minutes, starting
  the first time I unlock from 07:00 on. Any length from 5 to 120 minutes. You pick
  both during setup, and can change them any time in Settings.
- **Your days.** Pick the days the morning block runs, say every day but Friday
  and Saturday, or turn it off for a while. Days off never break your streak, and
  changing your days later never rewrites past ones.
- **Up early, or need a second try?** Pick a different start time for today on the
  Today screen. Pick a time that already passed and the block starts now.
- **Calls still work.** Drag the phone button out of its circle to open the dialer.
- **Allowed apps.** Pick a few apps that still work during a block, like music or
  meditation. Tap one on the block screen to use it; leave it and the block comes
  back. Needs Usage access.
- **Interrupt distractions.** When a block starts, playing music or video pauses
  and the app you were in goes to the home screen. On by default, off in Settings.
- **There's a way out.** Tap the exit button 5 times (each tap buzzes) and confirm.
  The first exit in a week only freezes your streak, and you can pick a new time for
  today's block. A second exit that week breaks it, so it's there for real emergencies.
- **Night block (optional).** Turn it on in Settings and pick a bedtime. Your first
  unlock after bedtime blocks the phone for 1 hour, ending sooner at your next alarm
  or before your wake time. A reminder comes 15 minutes before. Pick its days too
  (by the evening you go to bed). Exiting a night block is free: nights don't count
  toward your streak.
- **Streaks and history.** A flame next to your streak while it runs, and a calendar
  of protected mornings, missed ones, and the time you got back.
- **Learn it by doing.** A short tutorial with working copies of the real controls:
  unlock, drag to call, choose your allowed apps, practise the exit and watch a
  streak freeze. Settings > How it works opens it again.
- **The sky is the clock.** During a block the sun rises as the minutes run out;
  at night a moon sets over a starry sky. Two looks: Morning (warm cream, amber and
  green) and Night (deep blue and coral). Settings > Appearance: Auto switches at
  sunrise and sunset for your time zone, or pick one.
- **Private by design.** No account, no ads, no tracking. The app has no internet
  permission at all, so your data never leaves the phone. [Privacy policy](PRIVACY.md).

## Roadmap

<p align="center">
  <img src="art/status.svg" alt="Now: finding 12 Android testers for a 14-day closed test on Google Play. Next: free on Google Play, then 16 stars and 30 Min Plus.">
</p>

<p align="center">
  <img src="art/roadmap.svg" alt="Roadmap: v0.4 Daybreak done. Now: 12 testers for 14 days on Google Play. Next: public Google Play release, 16 stars on GitHub, then 30 Min Plus.">
</p>

Two goals right now:

- **Google Play.** Google asks for 12 Android testers who keep the app for
  14 days before it can go public. Have an Android phone (Android 12 or newer)?
  **[Sign up as a tester](https://forms.gle/3bMceFGugntyh27s6)** (2 minutes).
- **16 stars.** If 30 Min sounds useful, a star helps other people find it:
  [![Stars](https://img.shields.io/github/stars/mikelj14/30-min-app?style=social)](https://github.com/mikelj14/30-min-app/stargazers)

## Install

Android 12 or newer. Not on the Play Store yet, so you install it from here:

1. On your phone, open the [latest release](https://github.com/mikelj14/30-min-app/releases/latest)
   and download the `.apk` file.
2. Open it. Android asks to allow installs from your browser: allow it once.
3. Open 30 Min, allow the two permissions it needs to start, pick your wake time,
   and go through the short tutorial.

If a permission switch is greyed out ("restricted setting"): open phone
Settings › Apps › 30 Min, tap ⋮ (top right), choose **Allow restricted settings**,
then try again. Android does this for apps installed from a file.

To update, install the newer `.apk` the same way. Your history stays.

Found a bug or have an idea? [Open an issue](https://github.com/mikelj14/30-min-app/issues/new/choose).
The app version is at the bottom of its Settings tab.

## How it's built

- **Kotlin** and **Jetpack Compose** with Material 3, one small native app
- **Room** (SQLite) for history, kept only on the device
- **AlarmManager** exact alarms at your wake time, a **foreground service**
  that waits for your first unlock, and a **screen overlay** for the block
- **GitHub Actions** CI on every pull request: secret scan, ktlint, Android Lint,
  unit tests, debug and release builds
- **Signed releases** built and published automatically from version tags
- **Renovate** for dependency updates, Dependabot alerts for security
- Runs on a budget of $0 a month

It's also my DevOps learning project, so every step above was set up by hand
and is described below.

<details>
<summary><strong>For developers: build, lint, CI, release</strong></summary>

### Requirements

- JDK 17
- Android SDK with `platforms;android-37.0` and `build-tools;36.0.0`
- Android 12+ device (minSdk 31)

Or skip local setup and use the Dev Container (needs only Docker).

### Build

```bash
./gradlew assembleDebug     # APK in app/build/outputs/apk/debug/
./gradlew installDebug      # install on a connected device (adb)
```

### Lint

```bash
./gradlew ktlintCheck       # report style violations
./gradlew ktlintFormat      # auto-fix what it can
```

### Dev Container

`.devcontainer/` holds a pinned JDK + Android SDK image. Open the repo in any
Dev Container-aware editor, or build from the shell:

```bash
docker build -t thirtymin-dev .devcontainer
docker run --rm -v "$PWD":/work -w /work \
  -v thirtymin-gradle:/home/ubuntu/.gradle thirtymin-dev ./gradlew assembleDebug
```

Installing to a phone still runs on the host (the container has no adb).

### CI

`.github/workflows/ci.yml` runs on every push to `main` and every pull request:
secret scan (gitleaks), Gradle wrapper validation, ktlint, Android Lint, unit tests,
debug build and release build (R8 shrinking).

### Release

`.github/workflows/release.yml` runs when a version tag is pushed:

```bash
git switch main && git pull
git tag v0.2.0 && git push origin v0.2.0
```

It checks the tag is on `main`, runs the checks, builds a release APK signed
with the key from GitHub secrets (`RELEASE_KEYSTORE_BASE64`,
`RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`), and publishes a GitHub
Release (marked Latest) with the APK and its sha256. Tag `vX.Y.Z` gives versionCode
`X*10000 + Y*100 + Z`; tags must only go up.

</details>
