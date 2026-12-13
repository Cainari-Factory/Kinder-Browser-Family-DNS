# Kinder Browser — Family Web Browser for Android

[[https://img.shields.io/github/stars/Cainari-Factory/Kinder-Browser-Family-DNS?style=social]](https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS)

Kinder Browser is an Android browser built on Mozilla's GeckoView engine (the same browser engine family used by Firefox). It applies the selected Family DNS-over-HTTPS resolver inside this browser only, with a dark, child-friendly interface.

## Browsing and family DNS

- **Browser-only Family DNS-over-HTTPS:** Choose **Yandex Family**, **AdGuard Family**, or **OpenDNS FamilyShield** (configured in GeckoView's trusted-recursive-resolver-only mode so ordinary website hostnames are resolved through the selected DoH provider), or switch to **No DNS protection (System DNS)** (`TRR_MODE_OFF`) to use the device's default DNS. The app does not enable a VPN, modify Android's Wi-Fi/mobile DNS settings, or change DNS for other apps.
- **DoH bootstrap:** When a DoH provider is active, the operating system may resolve the hostname of the selected DoH server to establish the encrypted connection to that resolver. This is a bootstrap exception; website hostname lookups remain inside GeckoView's selected DoH mode.
- **Search engines & SafeSearch:** Choose between **Google**, **Yandex**, and **Startpage** in Settings. SafeSearch is applied for supported search engines.
- **Downloads:** Potentially dangerous downloads are blocked. Other downloads are restricted.
- **Tabs, bookmarks, history, and media:** Use multiple tabs with a 2-column tab switcher, save bookmarks, view local browsing history, keep site logins/cookies across sessions, and watch videos in fullscreen mode.

Filtering and SafeSearch depend on the selected provider and supported search engines. Adults should supervise children’s browsing. No filtering system blocks every unsuitable page.

## Home screen and navigation

The home screen provides a search bar and shortcuts to:

- [Wikipedia: Fairy tale](https://en.wikipedia.org/wiki/Fairy_tale)
- [YouTube — Disney Channel Animation](https://youtube.com/@disneychannelanimation?feature=shared)
- [Cartoon Games](https://cartoongames.io/)

The bottom navigation bar includes **Back**, **Home**, **Add Bookmark**, **Tabs**, **Settings** (Bookmarks, Search Engine, Browser DNS, History, and About/Support), and **Forward**. The top status bar displays the active DNS mode, session block counter, and **About/Support** button. The browser uses a dark theme and supports English and Russian locales.

## GeckoView builds

GeckoView bundles the Firefox browser engine and is substantially larger than Android WebView. Release APKs are split by ABI to avoid shipping unused native engine binaries to each device. Choose the APK matching the device CPU architecture: `arm64-v8a` (most current Android phones), `armeabi-v7a` (32-bit ARM devices), or `x86_64` (emulators and some ChromeOS devices). Each APK contains the full browser engine for that ABI. GitHub Actions also builds an Android App Bundle (`.aab`) for Google Play distribution.

## About and support

The **About/Support** button opens the app description, bug-report link, GitHub project link, and donation details (links open directly inside Kinder Browser).

- Report a bug: [Open a GitHub issue](https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS/issues/new)
- Project: [Kinder-Browser-Family-DNS](https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS) — star the project on GitHub if you find it useful.

### Donations

- **IBAN:** `MD37VI022520100012543MDL`
- **Beneficiary:** `CONSTANTIN ISTRATII`
- **Bank:** `BC "VictoriaBank" S.A.`
- **SWIFT:** `VICBMD2X`

## Automated tests and CI/CD

- **GitHub Actions:** Runs JVM unit tests, builds the ABI-split release APKs and release AAB, runs 500 randomized UI events with Android Monkey on an `x86_64` Android emulator, and publishes the build artifacts and Release `v1.2`.
- **Firebase Test Lab (Real Device):** Passed Robo test on **Samsung Galaxy A16 (`SM-A165M`)**, **Android 15 (API Level 35)** (`en_US`, Portrait) on December 13, 2026 — 5m 19s total duration (5m 6s crawl, 64 UI actions across 2 activities) with zero crashes.

## Privacy and child safety

Browsing history, bookmarks, and site cookies/sessions are stored locally in the app. Website hostname resolution is configured within the GeckoView runtime used by Kinder Browser; no VPN is used and Android's DNS settings and other apps are untouched. When DoH is enabled, the DoH service hostname may use the device resolver for initial bootstrap. Websites receive information as part of normal browsing. Adults should review the settings and supervise children’s browsing.

## License

Copyright (c) 2026 Constantin Istratii (Cainari Factory). All rights reserved. See [LICENSE](LICENSE) and [NOTICE](NOTICE) for details.
## Screenshots

| Home | Settings | Search |
| :---: | :---: | :---: |
| <img width="220" alt="Kinder Browser Home" src="https://github.com/user-attachments/assets/7412c91d-8ca5-44bb-a9ab-99d6cc6f046f" /> | <img width="220" alt="Kinder Browser Settings" src="https://github.com/user-attachments/assets/63fb5c9d-0673-4836-a116-2a9ec8ca6ca5" /> | <img width="220" alt="Kinder Browser Search" src="https://github.com/user-attachments/assets/04c261ce-bdbe-4094-a284-90dca57f013b" /> |
