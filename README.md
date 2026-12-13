# Kinder Browser — Family Web Browser for Android

[![GitHub stars](https://img.shields.io/github/stars/Cainari-Factory/Kinder-Browser-Family-DNS?style=social)](https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS)

Kinder Browser is an Android browser built on Mozilla's GeckoView engine (the same browser engine family used by Firefox). It applies the selected Family DNS-over-HTTPS resolver inside this browser only, with a dark, child-friendly interface.

## Browsing and family DNS

- **Browser-only Family DNS-over-HTTPS:** Choose Yandex Family, AdGuard Family, or OpenDNS FamilyShield. GeckoView is configured in trusted-recursive-resolver-only mode, so ordinary website hostnames are resolved through the selected provider by the browser engine. The app does not enable a VPN, modify Android's Wi-Fi/mobile DNS settings, or change DNS for other apps.
- **DoH bootstrap:** The operating system may resolve the hostname of the selected DoH server to establish the encrypted connection to that resolver. This is a bootstrap exception; website hostname lookups remain inside GeckoView's selected DoH mode.
- **SafeSearch:** The browser applies SafeSearch settings for supported search engines.
- **Downloads:** Potentially dangerous downloads are blocked. Other downloads are restricted.
- **Tabs, bookmarks, and history:** Use multiple tabs, save bookmarks, and view local browsing history.

Filtering and SafeSearch depend on the selected provider and supported search engines. Adults should supervise children’s browsing. No filtering system blocks every unsuitable page.

## Home screen and navigation

The home screen provides shortcuts to:

- [Wikipedia: Fairy tale](https://en.wikipedia.org/wiki/Fairy_tale)
- [YouTube — Disney Channel Animation](https://youtube.com/@disneychannelanimation?feature=shared)
- [Cartoon Games](https://cartoongames.io/)
- Browsing history

The bottom navigation bar includes **Home**, **Back**, **Forward**, **Bookmarks**, **Tabs**, and **Browser DNS**. The browser uses a dark theme and supports the device's English/Russian locale.

## GeckoView builds

GeckoView bundles the Firefox browser engine and is substantially larger than Android WebView. Release APKs are split by ABI to avoid shipping unused native engine binaries to each device. Choose the APK matching the device CPU architecture: `arm64-v8a` (most current Android phones), `armeabi-v7a` (32-bit ARM devices), or `x86_64` (emulators and some ChromeOS devices). Each APK contains the full browser engine for that ABI.

## About and support

The **About/Support** button opens the app description, bug-report link, GitHub project link, and donation details.

- Report a bug: [Open a GitHub issue](https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS/issues/new)
- Project: [Kinder-Browser-Family-DNS](https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS) — star the project on GitHub if you find it useful.

### Donations

- **IBAN:** `MD37VI022520100012543MDL`
- **Beneficiary:** `CONSTANTIN ISTRATII`
- **Bank:** `BC "VictoriaBank" S.A.`
- **SWIFT:** `VICBMD2X`

## Automated UI test

GitHub Actions builds the ABI-specific release APKs, installs the `x86_64` release on an Android 35 emulator, and runs 500 randomized UI events with Android Monkey. The workflow stops if it detects an app crash or an ANR.

## Privacy and child safety

Browsing history is stored locally in the app. Website hostname resolution is configured within the GeckoView runtime used by Kinder Browser; no VPN is used and Android's DNS settings and other apps are untouched. The DoH service hostname may use the device resolver for initial bootstrap. Websites receive information as part of normal browsing. Adults should review the settings and supervise children’s browsing.
