 <p align="center">
  <img src="docs/images/horizon.png" width="96" height="96" alt="Horizon One app icon">
</p>

<h1 align="center">Horizon One</h1>

<p align="center"><strong>Beyond the ordinary.</strong></p>

<p align="center">A free, open-source Android browser by Webforgelabs, designed around simplicity, privacy, personalization and a more organized browsing experience.</p>

<p align="center">
  <img alt="Android 10+" src="https://img.shields.io/badge/Android-10%2B-45494f">
  <img alt="Native Android" src="https://img.shields.io/badge/Native-Android-45494f">
  <img alt="No account required" src="https://img.shields.io/badge/Account-not%20required-45494f">
  <a href="LICENSE"><img alt="AGPL-3.0-only" src="https://img.shields.io/badge/License-AGPL--3.0--only-45494f"></a>
</p>

<p align="center">
  <a href="https://horizon-one1.netlify.app/">Website</a> ·
  <a href="https://github.com/Webforgelabs-projects/horizon-one/releases/latest">Download</a> ·
  <a href="https://github.com/Webforgelabs-projects/horizon-one/releases">Releases</a> ·
  <a href="https://horizon-one1.netlify.app/support">Support the developer</a>
</p>

<p align="center">
  <img src="docs/images/banner.jpg" width="100%" alt="Horizon One">
</p>

## Overview

Horizon One is a native Android browser built with Kotlin and powered by Android System WebView.

It combines a minimal interface with flexible tab organization, built-in content blocking, offline browsing and practical customization. The goal is to provide a focused browsing experience without unnecessary complexity, mandatory accounts or distracting content feeds.

## Features

- **Spaces** — Organize related tabs into folders, access them directly from the start page, reorder tabs and move them between spaces. Select multiple tabs to manage them together.

- **Search** — Search bookmarks and recent pages as you type. Choose your preferred search engine or configure a custom one. Online suggestions are optional.

- **Content blocking** — Block ads and trackers using the open-source Brave `adblock-rust` engine.

- **Privacy dashboard** — View statistics on blocked ads and trackers directly within the browser.

- **Incognito browsing** — Browse in a separate private session without adding pages to your regular browsing history.

- **Personalization** — Customize the start page, wallpapers, search bar placement and navigation actions. Choose between light, dark and system themes.

- **Liquid Glass** — An optional visual style featuring translucent surfaces, refined lighting and depth, available in both light and dark themes.

- **Video downloader** — Detect and download supported video sources directly from web pages. DRM-protected content is not supported.

- **Picture-in-Picture** — Watch supported videos in a floating window while using other applications.

- **Download manager** — Manage downloads, track progress, pause or resume supported transfers, and manage downloaded files.

- **Offline pages** — Save web pages locally and access them without an internet connection.

- **Automatic tab cleanup** — Automatically close unused tabs after a configurable period to keep your browsing space organized.

- **Bookmarks and history** — Organize bookmarks into folders, search saved pages and browsing history, configure history limits or disable history entirely.

## Design philosophy

Horizon One is built around a few simple principles:

- A clean interface that keeps the focus on the web.
- Practical features without unnecessary complexity.
- Native Android architecture with attention to performance.
- Personalization without compromising visual consistency.
- Local-first browsing with no mandatory account.

## Privacy

Horizon One does not require registration or a user account. Your shortcuts, bookmarks, browsing history and saved pages are stored locally on your device.

Built-in content blocking and incognito browsing provide additional control over your browsing experience.

For more information about data handling, see the [Privacy Policy](PRIVACY.md).

## Requirements

Android 10 or later and an up-to-date Android System WebView.

Private browsing requires support for separate WebView profiles and browsing data removal. Some browser capabilities depend on the installed WebView version and device support.

## Build from source

Install JDK 21, Android SDK Platform 37.2 and Build Tools 36.0.0. Set `ANDROID_HOME` to the SDK directory.

From the repository root, run:

~~~sh
./gradlew :app:testDebugUnitTest :app:assembleRelease
~~~

The unsigned APK is written to:

`app/build/outputs/apk/release/app-release-unsigned.apk`

Sign it with your own key for a separate installation. Only builds signed with the official certificate can update an official installation.

## Feedback

Bug reports, suggestions and constructive feedback are welcome.

If you encounter an issue or have an idea for improving Horizon One, feel free to open an [issue](https://github.com/Webforgelabs-projects/horizon-one/issues).

## License

Horizon One is licensed under [AGPL-3.0-only](LICENSE).

[Third-party components](app/src/main/assets/THIRD-PARTY-NOTICES.md) retain their respective licenses.

---

Developed by **Webforgelabs**
