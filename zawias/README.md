# Zawias

Zagraj zamiast scrollować. Zawias zamyka YouTube Shorts, zasłania „Dla Ciebie” na TikToku i w ich miejsce proponuje 3DS albo komputer. Potem zapisuje, ile i w co grałeś.

Składa się z trzech części, które rozmawiają ze sobą w domowej sieci Wi-Fi. Nic nie wychodzi do internetu.

| Część | Plik | Co robi |
|---|---|---|
| Telefon | `zawias.apk` | blokada, bramka, dziennik grania |
| 3DS | `zawias.cia` | „Gram” i „Skończyłem”, czas gier z historii konsoli |
| Windows | `Zawias.exe` | otwiera launcher na sygnał z telefonu, zapisuje gry ze Steama |

## Instalacja

### Telefon

1. Zainstaluj `zawias.apk` i otwórz Zawiasa.
2. Przy **Dostępności** dotknij **Włącz** i na liście dostępności włącz Zawiasa. Jeśli przełącznik jest szary, wróć do Zawiasa, dotknij **Informacje o aplikacji**, potem ⋮ w rogu i **Zezwól na ustawienia z ograniczeniami**. Tak Android traktuje aplikacje spoza sklepu.
3. Zezwól na powiadomienia i pracę w tle. Jeśli telefon ma osobny przełącznik „Autostart” albo „Uruchamianie w tle”, włącz go dla Zawiasa.

### 3DS

1. Skopiuj `zawias.cia` na kartę SD i zainstaluj przez FBI. Zawias pojawi się w menu HOME.
2. Otwórz go, gdy na telefonie widać ekran z listą urządzeń albo po „Gram na 3DS”. Konsola znajdzie telefon sama.
3. Gdy nie znajdzie, naciśnij Y, potem X i wpisz adres, który telefon pokazuje w Ustawieniach.

### Windows

1. Uruchom `Zawias.exe` i zgódź się na instalację. SmartScreen ostrzeże o nieznanym wydawcy, bo plik nie jest podpisany: **Więcej informacji**, **Uruchom mimo to**.
2. Gdy zapora zapyta o dostęp, zezwól w sieci prywatnej.
3. Ikona siedzi przy zegarze. Orbita szuka sama; inny launcher wskażesz w jej menu.

## Jak to działa

**YouTube.** Zwykłe filmy działają normalnie. Otwarcie Shorts zasłania ekran, cofa do YouTube’a i pokazuje bramkę.

**TikTok.** Zasłona leży tylko na filmach „Dla Ciebie” i wycisza multimedia. Górne zakładki, lupa i dolny pasek zostają odkryte, więc można szukać, pisać, sprawdzić skrzynkę i profil. Co 5 minut na cały ekran wraca pytanie, czy skończyłeś; w połowie pisania czeka, aż schowasz klawiaturę. Czas pod zasłoną się nie liczy. Działa też w modach TikToka, bo Zawias poznaje je po linkach, które otwierają, i po oknach w środku.

**3DS.** „Gram na 3DS” i telefon czeka. Na konsoli naciskasz A, Zawias wraca do menu HOME i grasz. Po graniu otwierasz go jeszcze raz i naciskasz A. Konsola wysyła gry i czasy, telefon je zapisuje. Bez zasięgu wynik poczeka na karcie SD do następnego otwarcia Zawiasa.

**Komputer.** „Gram na komputerze” otwiera na nim launcher. Sesja zaczyna się z pierwszą grą na Steamie i kończy trzy minuty po ostatniej. Uśpiony komputer Zawias próbuje obudzić, jeśli ma włączone Wake-on-LAN.

## Ograniczenia

- Blokada rozpoznaje ekrany po nazwach z wnętrza YouTube’a i TikToka. Duża aktualizacja tych aplikacji może ją zepsuć; nazwy są w `android/app/src/main/kotlin/app/zawias/guard/Classifier.kt`.
- Zasłonięte jest tylko „Dla Ciebie”. „Obserwowani”, „Znajomi” i „Odkrywaj” są wolne, pilnuje ich samo pytanie co 5 minut.
- Na komputerze liczą się tylko gry uruchomione przez Steama.
- Na 3DS lista gier pochodzi z historii systemu, więc działa w wersji CIA. Wersja `.3dsx` liczy sam czas od startu do końca.

## Budowanie

```sh
# telefon (Android SDK 37)
cd android && ./gradlew :app:testDebugUnitTest :app:assembleRelease
./gradlew :app:testDebugUnitTest --tests '*ScreensTest' -Pzrzuty=/tmp/zrzuty   # zrzuty wszystkich ekranów

# 3DS (docker z devkitpro/devkitarm oraz makerom i bannertool w MAKEROM i BANNER)
cd 3ds && make test && ./build.sh

# Windows (z Linuksa przez mingw-w64)
cd pc && cargo test && cargo build --release --target x86_64-pc-windows-gnu
```

`android/fakes` to atrapy YouTube’a i TikToka o tych samych nazwach okien, do sprawdzania blokady na emulatorze. Protokół opisuje [PROTOKOL.md](PROTOKOL.md).

Klucz podpisu wpisz w `android/keystore.properties` (nie trafia do repozytorium). Krój pisma: [Onest](grafika/Onest-OFL.txt), licencja OFL.
