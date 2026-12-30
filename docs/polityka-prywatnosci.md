# Polityka prywatności przeglądarki Frost

*Ostatnia aktualizacja: [DATA PUBLIKACJI]*

Frost to przeglądarka internetowa na Androida. Ten dokument opisuje, jakie dane przetwarza i dokąd one trafiają. W skrócie: **Frost nie ma własnych serwerów, nie zbiera statystyk, nie wyświetla reklam i nie sprzedaje danych.**

## Dane zapisywane tylko w telefonie

Te dane zostają w pamięci Twojego telefonu i nie są nigdzie wysyłane przez Frosta:

- otwarte karty, archiwum kart, historia przeglądania i zakładki,
- polubione strony i lista pobranych plików,
- hasła, które zgodzisz się zapisać; są szyfrowane kluczem z systemowego magazynu kluczy Androida,
- ustawienia, w tym klucze API do streszczeń AI, jeśli je wpiszesz,
- zdjęcie na tło ekranu głównego, jeśli je wybierzesz (Frost trzyma pomniejszoną kopię),
- ciasteczka i dane stron, tak jak w każdej przeglądarce.

Wszystkie te dane możesz usunąć w Ustawieniach (Prywatność i bezpieczeństwo) albo odinstalowując aplikację. Karty prywatne nie zapisują historii ani ciasteczek po zamknięciu.

## Kiedy dane opuszczają telefon

- **Strony, które odwiedzasz.** Jak każda przeglądarka, Frost łączy się ze stronami, które otwierasz. Te strony widzą Twój adres IP i mogą stosować własne ciasteczka. Ograniczają to ochrona przed śledzeniem i tryb prywatny.
- **Wyszukiwarka i podpowiedzi.** To, co wpisujesz w pasek, trafia do wybranej wyszukiwarki (np. Google, DuckDuckGo). Jeśli podpowiedzi wyszukiwania są włączone, wyszukiwarka dostaje tekst już w trakcie pisania. Możesz to wyłączyć w Ustawieniach.
- **Streszczenia AI (tylko gdy ich użyjesz).** Po ściśnięciu strony albo stuknięciu „Streść” adres i tekst strony są wysyłane do dostawcy AI wybranego w Ustawieniach (Groq, OpenRouter, Google Gemini, Anthropic albo serwer, który sam wskażesz). Używasz przy tym własnego klucza API. Dane przetwarza ten dostawca według swojej polityki prywatności. Bez klucza nic nie jest wysyłane.
- **Pobieranie plików.** Pliki trafiają do folderu Pobrane w telefonie.
- **Ochrona silnika Gecko.** Silnik przeglądarki (Gecko, Mozilla) może pobierać listy znanych elementów śledzących i niebezpiecznych stron, żeby je blokować.
- **Szyfrowany DNS (domyślnie wyłączony).** Jeśli go włączysz, zapytania o adresy stron trafiają do wybranego dostawcy (Cloudflare, Quad9 albo AdGuard) zamiast do Twojego operatora.
- **Połączenie z Frostem na komputerze (tylko gdy je włączysz).** Otwarte karty (bez prywatnych), historia, polubione oraz strony i schowek, które wyślesz, idą prosto z telefonu do Twojego komputera w tej samej sieci, zaszyfrowane kluczem, który znają tylko te dwa urządzenia. Nie przechodzą przez żaden serwer. Każdą z tych rzeczy możesz wyłączyć, a całe połączenie rozłączyć w Ustawieniach.
- **Tłumaczenie stron** odbywa się w telefonie. Silnik pobiera tylko modele języków z serwerów Mozilli.
- **Szukanie obrazem i głosem (tylko gdy ich użyjesz).** „Szukaj tym obrazem” wysyła adres obrazu do Google Lens. Szukanie głosem korzysta z rozpoznawania mowy zainstalowanego w telefonie.
- **Przycisk „Zostaw napiwek na GitHubie”.** Otwiera stronę GitHub Sponsors. Frost niczego tam nie przekazuje, a ewentualne wsparcie obsługuje GitHub według swojej polityki prywatności.

## Uprawnienia

- **Internet** – do wyświetlania stron.
- **Wibracje** – do haptyki przy gestach.
- **Aparat, mikrofon, lokalizacja** – tylko gdy strona o to poprosi (np. rozmowa wideo, mapa), a Ty pozwolisz tej stronie. Obraz, dźwięk i położenie dostaje strona, nie Frost. Zgodę cofniesz w narzędziach strony.
- **Powiadomienia** – pobieranie, odtwarzanie w tle i strony, którym pozwolisz je wysyłać.
- **Praca w tle** – żeby muzyka i pobieranie nie przerywały się po wyjściu z aplikacji.
- **Odcisk palca lub blokada ekranu** – tylko gdy włączysz blokadę kart prywatnych. Sprawdza je Android; Frost dostaje jedynie odpowiedź „tak” lub „nie”.
- Frost nie ma dostępu do kontaktów.

## Dzieci

Frost nie jest skierowany do dzieci poniżej 13 lat i nie zbiera świadomie ich danych.

## Zmiany i kontakt

O zmianach tej polityki poinformuję w opisie aktualizacji w sklepie. Pytania: **[TWÓJ ADRES E-MAIL]**.

---

# Frost privacy policy (English)

*Last updated: [PUBLICATION DATE]*

Frost is an Android web browser. **Frost has no servers of its own, collects no analytics, shows no ads and sells no data.**

**Stored only on your phone:** open and archived tabs, browsing history, bookmarks, liked sites, the download list, passwords you choose to save (encrypted with a key from the Android Keystore), settings including any AI API keys you enter, and website cookies. You can delete them in Settings or by uninstalling the app. Private tabs keep no history or cookies once closed.

**When data leaves your phone:**
- **Websites you visit** see your IP address, like in any browser; tracking protection and private mode limit tracking.
- **Search:** what you type goes to the search engine you picked; with search suggestions on, it is sent while you type (can be turned off).
- **AI summaries (only when you use them):** the page address and text are sent to the AI provider you chose (Groq, OpenRouter, Google Gemini, Anthropic or your own server) using your own API key, under that provider’s privacy policy. Nothing is sent without a key.
- **Downloads** are saved to your phone’s Download folder.
- **The Gecko engine** may download lists of known trackers and dangerous sites to block them.
- **Encrypted DNS (off by default):** when on, look-ups go to the provider you pick (Cloudflare, Quad9 or AdGuard) instead of your carrier.
- **Page translation** runs on the phone; the engine only downloads language models from Mozilla.
- **Image and voice search (only when you use them):** the image address goes to Google Lens; voice uses the speech recogniser installed on your phone.
- **“Leave a tip on GitHub”** opens the GitHub Sponsors page; Frost sends nothing there and any support is handled by GitHub under its own privacy policy.

**Permissions:** internet and vibration. Camera, microphone and location are requested only when a website asks and you allow that site; the site gets them, not Frost, and you can take the permission back in the page tools. Notifications cover downloads, background playback and sites you allow. Foreground services keep music and downloads going after you leave the app. Frost has no access to contacts.

Frost is not directed at children under 13. Contact: **[YOUR E-MAIL]**.
