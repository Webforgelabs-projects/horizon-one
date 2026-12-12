<div align="center">
  <img src="docs/images/horizon.png" width="94" alt="Horizon One icon">
  <h1>Horizon One</h1>
  <p><strong>Beyond the ordinary.</strong></p>
  <p>A native Android browser by Webforgelabs. Organize tabs around the way you work and return to a space from the start page.</p>
  <p><a href="https://github.com/Webforgelabs-projects/horizon-one/releases/latest"><strong>Download for Android</strong></a> · <a href="https://horizon-one1.netlify.app/">Website</a> · <a href="https://horizon-one1.netlify.app/support">Support</a></p>
</div>

## Screenshots

<p align="center">
  <img src="docs/images/spaces.png" width="31%" alt="Start page with spaces">
  <img src="docs/images/tabs.png" width="31%" alt="Tab manager">
  <img src="docs/images/settings.png" width="31%" alt="Browser settings">
</p>

## Features

- **Spaces** keep related tabs together. Open a folder from the start page, switch layouts, or select several tabs to move or close.
- **Search** finds bookmarks and recent pages as you type. Online suggestions are optional and enabled separately for each supported provider.
- **Browsing** uses Android System WebView. Choose a top or bottom address bar and switch between light, dark and system themes.
- **Local data** includes your shortcuts, bookmarks and browsing history. Set a history limit or turn history off. Horizon One needs no account.

## Requirements

Android 10 or later and an up-to-date Android System WebView. Private browsing requires support for separate WebView profiles and browsing data removal. See [Privacy](PRIVACY.md) for what stays on your device.

## Build from source

Install JDK 21, Android SDK Platform 37.2 and Build Tools 36.0.0. Set `ANDROID_HOME` to the SDK directory. From the repository root, run

```sh
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

The unsigned APK is written to `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign it with your own key for a separate installation. Only builds signed with the official certificate can update an official installation.

## License

Horizon One is licensed under [AGPL-3.0-only](LICENSE). [Third-party components](app/src/main/assets/THIRD-PARTY-NOTICES.md) retain their respective licenses.

[Report an issue](https://github.com/Webforgelabs-projects/horizon-one/issues) · [Source repository](https://github.com/Webforgelabs-projects/horizon-one)
