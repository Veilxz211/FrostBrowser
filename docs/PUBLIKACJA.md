# Jak wydać Frosta publicznie

Frost ma dwie wersje budowane z tego samego kodu:

| Wersja | Polecenie | Do czego |
|---|---|---|
| **personal** | `.\gradlew.bat assemblePersonalRelease` | Tylko dla Ciebie. Synchronizacja z Zen przez konto Firefox (używa identyfikatora Firefoksa na Androida, **nigdy jej nie publikuj**). |
| **play** | `.\gradlew.bat bundlePlayRelease` | Do Google Play / F-Droid. Bez konta Firefox; zakładki, historia i hasła są zapisywane tylko w telefonie. |

Obie mają ten sam identyfikator aplikacji (`app.frost.browser`), więc na jednym telefonie może być naraz tylko jedna z nich.

Chcesz wypróbować nową wersję obok obecnej? Dodaj `-Pfrost.idSuffix=.preview`: powstanie osobna aplikacja „Frost β” z własnymi kartami i ustawieniami, a dotychczasowy Frost zostanie nietknięty.

Przed każdym poleceniem ustaw Javę:

```powershell
$env:JAVA_HOME="$env:USERPROFILE\.frost-toolchain\jdk17"
```

---

## 1. GitHub i GitHub Sponsors

1. **Repozytorium.** Załóż na GitHubie publiczne repozytorium `frost` i wgraj do niego ten folder (instrukcja krok po kroku: punkt 7 na końcu). Pliki prywatne (`local.properties` z identyfikatorem Firefoksa, `CLAUDE.md`, `keystore.properties`, klucze `.jks`) są w `.gitignore` i nie trafią do repozytorium.
2. **Sponsors.** Wejdź na **github.com/sponsors**, kliknij *Get sponsored* i wypełnij zgłoszenie dla swojego konta. GitHub poprosi o:
   - włączenie weryfikacji dwuetapowej (2FA),
   - podłączenie wypłat przez **Stripe Connect** (dane osobowe i numer konta bankowego; Polska jest obsługiwana),
   - formularz podatkowy (dla osób spoza USA: **W-8BEN**).
   Zgłoszenie jest sprawdzane ręcznie, zwykle kilka dni. GitHub nie pobiera prowizji od sponsorowania kont osobistych.
3. Na stronie profilu sponsora dodaj krótki opis („Tworzę Frosta, darmową przeglądarkę bez reklam…”) i progi, np. 1 $, 3 $, 5 $ miesięcznie oraz dowolną jednorazową kwotę (napiwek).
4. Adresy są już ustawione na konto `Veilxz211` w `gradle.properties`:
   ```
   frost.supportUrl=https://github.com/sponsors/Veilxz211
   frost.sourceUrl=https://github.com/Veilxz211/FrostBrowser
   ```
   oraz w `.github/FUNDING.yml` i `README.md`. Przy zmianie nazwy konta lub repozytorium popraw wszystkie trzy pliki.
5. W **Ustawienia → O Froście** jest karta „Wesprzyj Frosta” z przyciskiem **„Zostaw napiwek na GitHubie”** i link do kodu źródłowego; ten sam przycisk jest na ostatniej stronie samouczka. Strona sponsora działa dopiero po akceptacji zgłoszenia przez GitHub (do tego czasu link prowadzi do pustej strony).

> Wpłaty to Twój przychód. W Polsce trzeba go rozliczyć w PIT, a przy regularnych wpływach warto zapytać księgowego, czy to już działalność.

---

## 2. Polityka prywatności

Google Play wymaga publicznego linku do polityki prywatności.

1. Otwórz `docs/polityka-prywatnosci.md`, wpisz datę i swój e-mail kontaktowy w miejsca `[…]`.
2. Opublikuj ją pod stałym adresem, np. jako stronę w **Google Sites** (za darmo) albo na **GitHub Pages**.
3. W `gradle.properties` dodaj:
   ```
   frost.privacyUrl=https://twoj-adres/polityka-prywatnosci
   ```
   Link pojawi się w **Ustawienia → O Froście**.

---

## 3. Klucz do podpisywania (raz, na zawsze)

Każda wersja w sklepie musi być podpisana tym samym kluczem. **Jeśli go zgubisz, nie wydasz już aktualizacji** (Google Play App Signing to łagodzi, ale i tak zrób kopię zapasową).

```powershell
& "$env:USERPROFILE\.frost-toolchain\jdk17\bin\keytool.exe" -genkeypair -v -keystore "$env:USERPROFILE\frost-release.jks" -alias frost -keyalg RSA -keysize 4096 -validity 10000
```

Program zapyta o hasło i dane (imię, kraj). Potem utwórz w głównym folderze projektu plik `keystore.properties`:

```
storeFile=C:/Users/TWOJ_UZYTKOWNIK/frost-release.jks
storePassword=TWOJE_HASLO
keyAlias=frost
keyPassword=TWOJE_HASLO
```

Ten plik i `.jks` są w `.gitignore`. Nigdzie ich nie wysyłaj, a kopię klucza trzymaj np. na pendrivie i w menedżerze haseł.

---

## 4. Paczka do sklepu

```powershell
.\gradlew.bat bundlePlayRelease
```

Gotowy plik: `app\build\outputs\bundle\playRelease\app-play-release.aab` (około 125 MB; użytkownicy pobierają mniej, bo Google dzieli go na części).

Przed każdą aktualizacją podnieś w `app/build.gradle.kts` wartość `versionCode` (np. 11 → 12) i `versionName`.

---

## 5. Google Play Console

1. **Konto dewelopera:** play.google.com/console, jednorazowo 25 USD, weryfikacja tożsamości (dowód osobisty).
2. **Utwórz aplikację:** nazwa „Frost”, aplikacja (nie gra), bezpłatna.
3. **Opis w sklepie:**
   - ikona 512×512 (z `res/drawable/ic_launcher_*`, gałązka szronu w kształcie F na niebieskim tle),
   - grafika 1024×500,
   - co najmniej 2 zrzuty ekranu z telefonu,
   - krótki opis (do 80 znaków) i pełny opis. Nie używaj nazw „Firefox” ani „Arc” jako własnych. Można napisać rzeczowo, że Frost działa na silniku Gecko.
4. **Kategoria:** Komunikacja (tam są przeglądarki).
5. **Bezpieczeństwo danych** (odpowiedzi zgodne z polityką prywatności):
   - Czy aplikacja zbiera lub udostępnia dane? **Nie**: Frost nic nie wysyła na własne serwery. Wysyłanie tekstu strony do dostawcy AI dzieje się na wyraźne polecenie użytkownika i z jego kluczem.
   - Szyfrowanie przesyłania: **Tak** (HTTPS).
   - Możliwość usunięcia danych: **Tak** (w ustawieniach i przez odinstalowanie).
6. **Klasyfikacja treści:** wypełnij ankietę. Przeglądarka ma „nieograniczony dostęp do internetu”, więc zwykle wychodzi 12+ albo 16+.
7. **Grupa docelowa:** 13+ (nie dla dzieci).
8. **Reklamy:** brak.
9. **Testy zamknięte (obowiązkowe dla nowych kont prywatnych):** utwórz ścieżkę testów zamkniętych, wgraj `.aab`, dodaj co najmniej **12 testerów** (adresy Gmail znajomych). Muszą mieć aplikację zainstalowaną przez **14 dni**. Dopiero potem możesz poprosić o dostęp do wersji produkcyjnej.
10. **Produkcja:** po akceptacji wgraj tę samą paczkę do ścieżki produkcyjnej. Pierwsza weryfikacja trwa zwykle od kilku dni do tygodnia.

---

## 6. Po wydaniu

- **Aktualizacje silnika co miesiąc.** Mozilla wydaje poprawki bezpieczeństwa GeckoView mniej więcej co 4 tygodnie. Zmień numer wersji `geckoview-arm64-v8a` i `org.mozilla.components:*` w `app/build.gradle.kts` na najnowszy, zbuduj, sprawdź i wydaj aktualizację.
- **Opinie** w Play Console: odpowiadaj na nie, to podnosi pozycję w sklepie.
- **F-Droid (opcjonalnie):** wymaga publicznego kodu źródłowego (np. na GitHubie) i zgłoszenia w repozytorium `fdroiddata`. Wersja `play` się nadaje, bo nie zawiera usług Google.

## 7. Wgranie na GitHuba i pierwsze wydanie

Najprościej przez **GitHub Desktop** (desktop.github.com), bez wiersza poleceń:

1. Zainstaluj GitHub Desktop i zaloguj się na swoje konto GitHub.
2. **File → Add local repository** → wskaż folder `frost`. Program zaproponuje „create a repository” – zgódź się (nazwa `frost`, bez dodawania README ani licencji, bo już są).
3. Przed pierwszym commitem przejrzyj listę zmienionych plików. **Nie może na niej być** `local.properties`, `CLAUDE.md`, `keystore.properties` ani plików `.jks` (są w `.gitignore`). Jeśli któryś widzisz, zatrzymaj się.
4. Wpisz opis (np. „Frost 0.12”) → **Commit to main** → **Publish repository**, odznacz „Keep this code private”.
5. Na stronie repozytorium: **About** (koło zębate po prawej) → opis „Gesture-first Android browser built on Gecko”, tematy `android`, `browser`, `gecko`, `jetpack-compose`, `kotlin`. W **Settings → General → Features** zaznacz *Sponsorships*, wtedy przy repozytorium pojawi się przycisk ❤ Sponsor (z pliku `.github/FUNDING.yml`).
6. **Wydanie:** utwórz klucz z punktu 3, zbuduj `.\gradlew.bat assemblePlayRelease` i na GitHubie **Releases → Draft a new release** → tag `v0.12.0` → dołącz plik `app\build\outputs\apk\play\release\app-play-release.apk`. Nigdy nie dołączaj APK z wersji `personal`.

Przy każdym pushu GitHub Actions (`.github/workflows/build.yml`) sam buduje wersję `play`, więc od razu widać, czy kod się kompiluje.

## Ograniczenia, o których warto wiedzieć

- Tylko telefony 64-bitowe (arm64). To ogromna większość telefonów z ostatnich lat; starsze 32-bitowe nie zobaczą Frosta w sklepie.
- Synchronizacja z Zen/Firefoksem w wersji publicznej wymagałaby własnego identyfikatora OAuth od Mozilli. Jeśli go dostaniesz, wpisz go jako `frost.fxaClientId=…` w `gradle.properties`; logowanie wtedy samo się pojawi.
