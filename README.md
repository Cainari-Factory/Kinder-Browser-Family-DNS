# Kinder Browser — Family Web Browser for Android

[![GitHub stars](https://img.shields.io/github/stars/Cainari-Factory/Kinder-Browser-Family-DNS?style=social)](https://github.com/Cainari-Factory/Kinder-Browser-Family-DNS)

Kinder Browser is an Android browser built with WebView and a dark interface. Its selected Family DNS-over-HTTPS resolver is used only for browser WebView requests. It also applies SafeSearch for supported search engines and restricts downloads.

## Browsing and family DNS

- **Browser-only Family DNS-over-HTTPS:** Choose Yandex Family, AdGuard Family, or OpenDNS FamilyShield. WebView requests use an app-local loopback proxy that resolves site hostnames through the selected provider; it does not enable Android VPN or change Wi-Fi/mobile DNS or other apps' settings. HTTPS remains encrypted end-to-end; the proxy does not decrypt page traffic.
- **SafeSearch:** The browser applies SafeSearch settings for supported search engines.
- **Downloads:** Potentially dangerous downloads are blocked. Other downloads are restricted.
- **Tabs and bookmarks:** Open multiple tabs and save bookmarks.

Filtering and SafeSearch depend on the selected provider and supported search engines. Adults should supervise children’s browsing. No filtering system blocks every unsuitable page.

The browser requires AndroidX WebView proxy-override support. If that feature or the selected DoH resolver is unavailable, browser navigation fails closed instead of silently using the device's ordinary DNS.

## Home screen and navigation

The home screen provides shortcuts to:

- [Wikipedia: Fairy tale](https://en.wikipedia.org/wiki/Fairy_tale)
- [YouTube — Disney Channel Animation](https://youtube.com/@disneychannelanimation?feature=shared)
- [Cartoon Games](https://cartoongames.io/)
- Browsing history

The bottom navigation bar includes **Home**, **Back**, **Forward**, **Bookmarks**, **Tabs**, and **Browser DNS**. The browser uses a dark theme.

## History and language

Browsing history is saved automatically in the app’s local storage. The interface supports Russian and English and selects between them using the device language.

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

GitHub Actions installs the APK on an Android 35 emulator and runs 500 randomized UI events with Android Monkey. The workflow stops if it detects an app crash or an ANR.

## Privacy and child safety

History is stored in the app on the device. Website hostname queries from WebView go to the configured DNS-over-HTTPS provider; the resolver service hostname may use the device's normal resolver as a bootstrap. Browser page traffic is tunneled through the loopback proxy without TLS interception. Other apps and the device's DNS settings are not changed. Websites receive information as part of normal browsing. Adults should review the settings and supervise children’s browsing.
