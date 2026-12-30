# Protokół Zawiasa (wersja 1)

Telefon jest serwerem. 3DS i komputer łączą się z nim w sieci domowej, mówią, co się działo, i rozłączają się.
Każda wiadomość to jedna linia JSON zakończona `\n`, a telefon na każdą odpowiada jedną linią.

| Port | Kto słucha | Do czego |
|---|---|---|
| UDP 48653 | telefon, komputer, 3DS | szukanie się w sieci |
| TCP 48653 | telefon | sesje z 3DS i komputera |
| TCP 48654 | komputer | polecenie „otwórz launcher” z telefonu |

## Szukanie

- `ZAWIAS1 ?phone` (rozgłoszenie albo wprost) → telefon odpowiada `ZAWIAS1 phone <nazwa>`
- `ZAWIAS1 ?pc` → komputer odpowiada `ZAWIAS1 pc <nazwa>`
- gdy telefon czeka na sygnał, sam co 2 s rozgłasza `ZAWIAS1 phone <nazwa>`

3DS próbuje po kolei: ostatni znany adres, adres wpisany ręcznie, rozgłoszenie, a na końcu każdy adres w swojej podsieci /24.

## Urządzenie → telefon

```json
{"v":1,"type":"hello","device":"3ds-1f…","kind":"3ds","name":"New 3DS","token":"","now":1798550000}
{"ok":true,"token":"9c…","phone":"Telefon","waiting":"3ds"}

{"type":"start","session":"ab12…","started":1798550000}
{"ok":true}

{"type":"end","session":"ab12…","started":1798550000,"ended":1798553600,"exact":true,
 "games":[{"id":"0004000000033500","name":"Ocarina of Time 3D","seconds":2820,"iconType":"rgb565-48","icon":"…base64…"}]}
{"ok":true}

{"type":"cancel","session":"ab12…"}
{"ok":true}
```

- `now` to zegar urządzenia. Telefon liczy z niego różnicę i przelicza `started` i `ended` na swój czas, bo zegar 3DS nie zna stref czasowych.
- `exact: true` znaczy, że lista gier pochodzi z historii systemu (3DS) albo ze Steama (PC). Czas gry to wtedy suma gier. Przy `false` liczy się czas od startu do końca.
- `iconType`: `rgb565-48` (surowe 48×48, little-endian) albo `image` (JPEG/PNG).
- Wiadomości można powtarzać. Ta sama sesja wysłana dwa razy zapisze się raz.
- Komputer dodaje w `hello` pole `mac`. Dzięki niemu telefon może go obudzić (Wake-on-LAN).
- `waiting` mówi, na co telefon czeka: `"3ds"`, `"pc"` albo brak pola.

## Parowanie

Nowe urządzenie dostaje `token`, gdy telefon czeka na sygnał, gdy ma otwarty ekran parowania albo gdy nie ma jeszcze żadnego urządzenia tego rodzaju. Potem zna je po tokenie. Obce dostaje `{"ok":false,"error":"unpaired"}`.

## Telefon → komputer

```json
{"v":1,"type":"play","token":"9c…"}
{"ok":true,"launcher":"Orbit"}
```

Komputer odpowiada `ok` także wtedy, gdy launcher już działał, i wysuwa jego okno na wierzch. Bez launchera odpowiada `{"ok":false,"error":"launcher"}`.

Zapora Windows potrafi blokować to połączenie. Dlatego komputer, do którego telefon nigdy się nie dostał, sam zagląda do telefonu co 20 s i otwiera launcher, gdy w odpowiedzi zobaczy `"waiting":"pc"`.
