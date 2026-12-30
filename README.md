<p align="center">
  <img src="docs/brand/banner.png" alt="Frost: a gesture-first Android browser built on Gecko" width="100%">
</p>

<p align="center">
  <a href="https://github.com/Veilxz211/FrostBrowser/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/Veilxz211/FrostBrowser?color=2F6BFF&label=download"></a>
  <a href="https://github.com/Veilxz211/FrostBrowser/actions/workflows/build.yml"><img alt="Build" src="https://github.com/Veilxz211/FrostBrowser/actions/workflows/build.yml/badge.svg"></a>
  <img alt="Android 8+" src="https://img.shields.io/badge/Android-8.0%2B-38BDF8">
  <a href="LICENSE"><img alt="MIT licence" src="https://img.shields.io/badge/licence-MIT-64748B"></a>
  <a href="https://claude.com/claude-code"><img alt="Built with Claude Code" src="https://img.shields.io/badge/built%20with-Claude%20Code-D97757"></a>
  <a href="https://github.com/sponsors/Veilxz211"><img alt="Sponsor" src="https://img.shields.io/badge/%E2%9D%A4-leave%20a%20tip-DB61A2"></a>
</p>

**Frost** is a free Android browser built around one bar at the bottom of the screen and a handful of gestures. The bar, the tabs and the menus lie softly blurred over the page, and almost every action has its own haptic feedback.

Frost is its own app, not a version of Firefox. Under the hood it renders pages with **Gecko**, Mozilla's open-source engine, so you get strict tracking protection and an alternative to Chromium. You don't need a Firefox account or any other account.

No ads, no account, no tracking by Frost itself. Everything stays on your phone.

## Why Frost?

I loved Arc Search. When it was announced that it was going away, I didn't want to give up the way it felt: one bar, quick gestures, nothing in the way. So I decided to build my own browser, and Frost is the result.

It's still young and not fully polished. Some things will be rough around the edges. With feedback from the community I want to keep making it better, one release at a time. If you like where it's going, [a small tip on GitHub Sponsors](https://github.com/sponsors/Veilxz211) ❤ helps me spend more time on it. And [bug reports and ideas](https://github.com/Veilxz211/FrostBrowser/issues/new/choose) help just as much.

<p align="center">
  <img src="docs/screenshots/showcase.png" alt="Start screen, the + menu and the private deck" width="100%">
</p>

## Features

**One bar, many gestures**

| Gesture | What it does |
|---|---|
| Swipe the bar left / right | Previous / next tab |
| Pull the bar up and let go | Open the tab switcher (the page morphs into its card) |
| Tap + | New tab |
| Drag up from + | Unroll the menu like a crank, one haptic tick per row |
| Drag the back arrow to the right | Tuck the bar into + to read full screen; drag left from + to bring it back |
| Pull the page down | Reload |
| Pinch the page | Summarise it with AI |

**Tabs.** A carousel of large cards: swipe a card up to close it, tap to open. Private tabs live in a second deck. Pull down to switch to it; the controls take on a violet tint.

**Downloads in the + button.** While a file downloads, + turns into a download icon with a progress ring. When it finishes it flashes green; tap it to see your downloads.

**Summaries.** Pinch a page, or use the page tools, to get a short summary as it streams in. Bring your own key: Claude, or the free tiers of Groq, OpenRouter and Gemini, or any OpenAI-compatible server (Ollama, LM Studio). The key is stored only on the phone, and page text is sent only when you ask for a summary.

**Ads and pop-ups blocked.** Frost installs [uBlock Origin](https://github.com/gorhill/uBlock) from addons.mozilla.org on first start (it is not bundled) and keeps it on in private tabs too. On top of that, Frost's own guard stops pop-unders and pages that send you elsewhere on their own, while links and buttons you actually tap still open. When something is blocked, a small chip lets you open it once or always allow that site.

**Page tools.** Tap the address bar or open the + menu for the whole set: find in page, reader mode with adjustable text, read aloud, translation on the phone, print or save as PDF, desktop site, add to the home screen, and a site card with permissions, cookies and tracking protection.

**Works like a browser should.** Fullscreen video with picture-in-picture, music that plays on in the background with controls in the notification, camera, microphone and location with a question per site, web notifications, photo and file uploads, passkeys, encrypted DNS, clear error pages and undo for closed tabs.

**Together with your PC.** Connect Frost on Windows once, by comparing six digits, and the two share open tabs, history, favourites and the clipboard, and send pages to each other. Straight over your own Wi-Fi, encrypted, with no account and no server ([how it works](docs/link.md)).

**On a computer (Windows).** Tabs in a floating panel on any side, with keepers at the top: pages with a place of their own that are tabs themselves. Right-click a tab or drag it there. Search unfolds from the address, a light runs around it while a page loads, and the icons on the bar can be dragged into any order in the settings.

**Moving in from Zen or Firefox (Windows).** Settings, Moving in: passwords, e-mail and postal addresses, bookmarks, pinned tabs and history come over in one go, also from behind a primary password. They stay on the computer, sealed by Windows for your account; Frost offers them under the fields of a page and asks before it keeps a new one.

**And also**
- Hold a link or an image to open it in a new, background or private tab, copy, share or save it
- Dark pages: sites without a dark look get one, with a switch per site
- Presses "reject" in common cookie pop-ups for you
- Strips trackers' tails (fbclid, utm…) from links, also when you copy or share them
- Private tabs behind your fingerprint, if you want
- Search shortcuts (`!yt`, `!w`, `!m`…) and sums straight in the bar
- Start screen with favourites, the sites you visit most and your own photo
- Reload and stop in the bar; tap by the clock to go back to the top of the page
- Settings with their own search, three bar sizes and three strengths of blur
- Strict Enhanced Tracking Protection (Gecko)
- Top bar that takes its colour from the page
- Favourites on the start screen, history and saved passwords (all on the device)
- Opens links in the right app (YouTube, Maps…), only when you tap them
- Desktop site, text size, forced zoom, JavaScript switch, no autoplay with sound
- Interactive tutorial: you learn each gesture by doing it on a tiny Frost
- 9 languages: English, Polski, Deutsch, Español, Français, Italiano, Українська, Čeština, Português
- Can be set as the default browser

## Download

Get the APK from [Releases](https://github.com/Veilxz211/FrostBrowser/releases/latest).

Requirements: **Android 8.0+** on a **64-bit (arm64)** phone, which covers practically every phone from the last several years.

## Support Frost

Frost is made by one person in their free time. Every tip means more time for fixes and new features, so if Frost makes your phone a little nicer, you can [**leave a tip on GitHub Sponsors**](https://github.com/sponsors/Veilxz211) ❤. The same button is in the app under *Settings → About Frost*. Bug reports and ideas in [Issues](https://github.com/Veilxz211/FrostBrowser/issues) help just as much.

## Build it yourself

You need **JDK 17** and the **Android SDK** with platform **37.2** (Android Studio installs both).

```bash
git clone https://github.com/Veilxz211/FrostBrowser.git
cd FrostBrowser
./gradlew assemblePlayDebug          # Windows: gradlew.bat assemblePlayDebug
adb install app/build/outputs/apk/play/debug/app-play-debug.apk
```

There are two build flavours:

- **play**: the public edition, the one in Releases.
- **personal**: the same app plus Firefox Account sync. It needs an OAuth client ID from Mozilla in `local.properties` (`frost.personalFxaClientId=…`). Without it, it behaves exactly like *play*.

Links shown in the app (sponsor page, source code, privacy policy) come from `gradle.properties`.

### Stack

Kotlin · Jetpack Compose · [GeckoView](https://firefox-source-docs.mozilla.org/mobile/android/geckoview/) 161 · [Mozilla Android Components](https://github.com/mozilla-firefox/firefox/tree/main/mobile/android/android-components) · [Haze](https://github.com/chrisbanes/haze) for the glass · AGP 9.5

```
app/src/main/java/app/frost/browser/
  engine/     tabs and Gecko sessions, downloads, file uploads, links to apps
  ui/         bottom bar, tab switcher, search, menus, settings, tutorial
  ai/         page summaries (Claude + OpenAI-compatible providers)
  sync/       Firefox Account, synced tabs, passwords (personal flavour)
  haptics/    every vibration in one place
  util/       preferences, favourites, translations
```

### Translations

Every string is written in Polish and wrapped in `tr("…")`. Translations live in [`util/Translations.kt`](app/src/main/java/app/frost/browser/util/Translations.kt), one row per string. To fix or add a translation, edit that row and open a pull request.

## Privacy

Frost has no servers and collects nothing. Pages, history, passwords and settings stay on the phone. Search suggestions come from the search engine you pick, and summaries go to the AI provider you configure, only when you ask. Full policy: [docs/polityka-prywatnosci.md](docs/polityka-prywatnosci.md) (Polish and English).

## Made with Claude Code

Frost was built with [Claude Code](https://claude.com/claude-code), Anthropic's AI coding assistant. I came up with the idea, the look and the gestures, and tested every version on my phone. Claude Code wrote the code, from the GeckoView engine setup to the animations and the haptics.

## Licence

Frost's own code is under the [MIT licence](LICENSE). It bundles GeckoView and other Mozilla components under the [Mozilla Public License 2.0](https://www.mozilla.org/MPL/2.0/); see *Settings → About Frost → Open-source licences* for the full list.

Frost is an independent project. It is not made by or affiliated with Mozilla or The Browser Company. Firefox is a trademark of the Mozilla Foundation. The gestures were inspired by Arc Search.

---

<details>
<summary><b>Po polsku</b></summary>

**Frost** to darmowa przeglądarka na Androida z jednym paskiem na dole ekranu i gestami zamiast przycisków. Ma miękkie rozmycie i dużo haptyki. To osobna aplikacja, a nie odmiana Firefoksa. Strony wyświetla otwarty silnik **Gecko** od Mozilli, dzięki czemu ma ścisłą ochronę przed śledzeniem. Nie potrzebuje konta Firefox ani żadnego innego. Bez reklam, wszystko zostaje w telefonie.

**Dlaczego Frost?** Uwielbiałem Arc Search. Kiedy ogłoszono, że znika, nie chciałem rezygnować z tego, jak się go używało: jeden pasek, szybkie gesty, nic nie przeszkadza. Postanowiłem więc zrobić własną przeglądarkę i tak powstał Frost. Nie jest jeszcze w pełni dopracowany, ale z pomocą społeczności chcę go dalej rozwijać, wydanie po wydaniu. Jeśli podoba Ci się ten kierunek, [napiwek na GitHub Sponsors](https://github.com/sponsors/Veilxz211) ❤ pozwoli mi poświęcić mu więcej czasu. Tak samo pomagają [zgłoszenia błędów i pomysły](https://github.com/Veilxz211/FrostBrowser/issues/new/choose).

- Pasek w lewo/prawo: poprzednia/następna karta. Naciągnij pasek w górę i puść: karty.
- Stuknij „+”: nowa karta. Przeciągnij od „+” w górę: menu jak korbka.
- Przeciągnij strzałkę w prawo: pasek chowa się w „+”.
- Ściśnij stronę: streszczenie przez AI (własny klucz: Claude, Groq, OpenRouter, Gemini lub dowolne API zgodne z OpenAI).
- Karty prywatne w drugiej talii (przeciągnij w dół w przełączniku).
- Pobieranie w przycisku „+” z pierścieniem postępu.
- Ciemne strony, odrzucanie ciasteczek, linki bez śledzenia, karty prywatne na odcisk palca.
- Skróty wyszukiwania (`!yt`, `!w`, `!m`…) i kalkulator w pasku.
- Interfejs w 9 językach, interaktywny samouczek.

Frosta zrobiłem z pomocą [Claude Code](https://claude.com/claude-code), asystenta programowania AI od Anthropic. Pomysł, wygląd i gesty są moje, każdą wersję testowałem na telefonie, a kod napisał Claude Code.

APK: [Releases](https://github.com/Veilxz211/FrostBrowser/releases/latest).

</details>
