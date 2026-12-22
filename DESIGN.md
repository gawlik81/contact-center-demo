---
name: KMNContactCenter
description: Spokojny, precyzyjny pulpit pracy na wielogodzinną zmianę w contact center, w systemie KMNSoftware
colors:
  surface-page: "#FAF8F5"
  surface-raised: "#FDFBF9"
  surface-toolbar: "#FFFFFF"
  surface-sunken: "#F3F1EF"
  surface-muted: "#EEECE9"
  text-strong: "#1B2025"
  text-default: "#484E54"
  text-muted: "#61676D"
  icon-faint: "#C0BDB8"
  border-subtle: "#E3E1DE"
  border-dashed: "#D6D4D1"
  border-control: "#7D8185"
  border-control-hover: "#565B60"
  accent: "#3772BB"
  on-accent: "#FFFFFF"
  accent-soft: "#E0ECFC"
  on-accent-soft: "#0C54A0"
  success: "#005F2E"
  success-soft: "#DCF2E3"
  connected: "#4B9971"
  time: "#5740A1"
  time-soft: "#EEECFF"
  neutral-soft: "#E8EBEF"
  logo-stem: "#1B2025"
  logo-chevron: "#3772BB"
  logo-brand-stem: "#0C2A36"
  logo-brand-tile: "#0C2A36"
  brand-petrol: "#0C2A36"
  brand-orange: "#F25C05"
  warning: "oklch(70% 0.13 70)"
  warning-soft: "oklch(95% 0.04 75)"
  warning-text: "oklch(50% 0.12 60)"
  danger: "oklch(55% 0.18 25)"
  danger-soft: "oklch(95% 0.025 25)"
  danger-text: "oklch(48% 0.18 25)"
  on-danger: "oklch(100% 0 0)"
  on-warning: "oklch(22% 0.02 250)"
  on-success: "#FFFFFF"
typography:
  title:
    fontFamily: "Geist, system-ui, -apple-system, sans-serif"
    fontSize: "17px"
    fontWeight: 600
    lineHeight: "24px"
  name:
    fontFamily: "Geist, system-ui, -apple-system, sans-serif"
    fontSize: "15px"
    fontWeight: 600
    lineHeight: "18px"
  nav:
    fontFamily: "Geist, system-ui, -apple-system, sans-serif"
    fontSize: "15px"
    fontWeight: 500
    lineHeight: "20px"
  body:
    fontFamily: "Geist, system-ui, -apple-system, sans-serif"
    fontSize: "14px"
    fontWeight: 400
    lineHeight: "22px"
  label:
    fontFamily: "Geist, system-ui, -apple-system, sans-serif"
    fontSize: "13px"
    fontWeight: 500
    lineHeight: "18px"
  caption:
    fontFamily: "Geist, system-ui, -apple-system, sans-serif"
    fontSize: "11px"
    fontWeight: 400
    lineHeight: "14px"
  overline:
    fontFamily: "Geist, system-ui, -apple-system, sans-serif"
    fontSize: "11px"
    fontWeight: 600
    lineHeight: "14px"
    letterSpacing: "0.06em"
  value:
    fontFamily: "Geist Mono, ui-monospace, monospace"
    fontSize: "14px"
    fontWeight: 700
    lineHeight: "18px"
rounded:
  sm: "6px"
  md: "10px"
  lg: "16px"
  xl: "18px"
  full: "999px"
spacing:
  space-1: "4px"
  space-2: "8px"
  space-3: "12px"
  space-4: "16px"
  space-6: "24px"
  space-8: "32px"
components:
  button-primary:
    backgroundColor: "{colors.accent}"
    textColor: "{colors.on-accent}"
    typography: "{typography.label}"
    rounded: "{rounded.sm}"
    height: "36px"
    padding: "0 12px"
  button-secondary:
    backgroundColor: "{colors.accent-soft}"
    textColor: "{colors.on-accent-soft}"
    typography: "{typography.label}"
    rounded: "{rounded.sm}"
    height: "36px"
    padding: "0 12px"
  button-danger:
    backgroundColor: "{colors.danger}"
    textColor: "{colors.on-danger}"
    typography: "{typography.label}"
    rounded: "{rounded.sm}"
    height: "36px"
    padding: "0 12px"
  button-small:
    rounded: "{rounded.sm}"
    height: "28px"
    padding: "0 8px"
  button-large:
    backgroundColor: "{colors.accent}"
    textColor: "{colors.on-accent}"
    rounded: "{rounded.sm}"
    height: "44px"
    padding: "0 16px"
  icon-button:
    rounded: "{rounded.sm}"
    size: "28px"
  input:
    backgroundColor: "{colors.surface-raised}"
    textColor: "{colors.text-strong}"
    typography: "{typography.body}"
    rounded: "{rounded.sm}"
    height: "36px"
    padding: "0 12px"
  textarea:
    backgroundColor: "{colors.surface-raised}"
    textColor: "{colors.text-strong}"
    typography: "{typography.body}"
    rounded: "{rounded.sm}"
    padding: "8px 12px"
  nav-item:
    textColor: "{colors.text-default}"
    typography: "{typography.nav}"
    rounded: "{rounded.md}"
    height: "36px"
    padding: "0 12px"
  nav-item-hover:
    backgroundColor: "{colors.surface-muted}"
    textColor: "{colors.text-strong}"
  nav-item-active:
    backgroundColor: "{colors.accent-soft}"
    textColor: "{colors.on-accent-soft}"
    rounded: "{rounded.md}"
  nav-subitem:
    textColor: "{colors.text-default}"
    rounded: "{rounded.sm}"
    height: "28px"
    padding: "0 10px"
  badge:
    backgroundColor: "{colors.neutral-soft}"
    textColor: "{colors.text-default}"
    rounded: "{rounded.full}"
    padding: "0.2em 0.7em"
  card:
    backgroundColor: "{colors.surface-raised}"
    rounded: "{rounded.md}"
    padding: "16px"
  logo-tile:
    backgroundColor: "{colors.accent-soft}"
    rounded: "{rounded.sm}"
    size: "32px"
---

# Design System: KMNContactCenter

## Overview

**Creative North Star: "The Well-Lit Workbench" (Dobrze oświetlony warsztat)**

Produkt to KMNContactCenter firmy KMNSoftware; źródłem prawdy dla znaku, tokenów i głosu marki jest design system KMNSoftware, a ten plik odzwierciedla go w repo. Interfejs to stół warsztatowy, przy którym agent spędza całą zmianę: tło ma kolor lekko ciepłego papieru, tekst ma kolor chłodnego grafitu, a jedyne mocne światło, czyli Lampa robocza, pada tam, gdzie trzeba działać: na główną akcję, aktywną pozycję nawigacji, fokus i zaznaczenie. Wszystko inne jest ciche, żeby po ośmiu godzinach oczy nadal odróżniały ważne od tła.

Nastrój jest **spokojny i precyzyjny**. System jest gęsty, ale nie ciasny: tekst bazowy ma 14 px, etykiety przycisków 13 px, pozycje menu 15 px, kontrolki mają jedną z trzech wysokości (28 / 36 / 44 px), a odstępy idą skokami 4–16 px. Kolory semantyczne (sukces, ostrzeżenie, błąd, kolor czasu) zawsze występują jako trójka „pełny / miękki / tekst”, a stan pokazuje się miękkim tłem z ciemniejszym tekstem, nie krzykliwym wypełnieniem. Wyjątkiem są zdarzenia wymagające natychmiastowej reakcji: przychodzące połączenie dostaje pełny kolor i ruch.

System ma pełny motyw ciemny (`[data-theme='dark']`) o tych samych nazwach tokenów: tła przechodzą w grafit o odcieniu 250, a akcenty się rozjaśniają. Każdy nowy komponent musi działać w obu motywach bez dodatkowego kodu, czyli wyłącznie przez tokeny.

**Key Characteristics:**

- Ciepłe, papierowe neutralne tła (odcień 80) i chłodny grafitowy tekst (odcień 250).
- Jeden akcent, Lampa robocza, zarezerwowany dla akcji, aktywności i fokusu.
- Kolory stanu jako miękkie pigułki: miękkie tło i tekst w tym samym odcieniu.
- Spokój w spoczynku. Na interakcję element odpowiada zmianą tonu, a nie ruchem.
- Geist i Geist Mono, gęsta typografia narzędziowa.
- Trzy wysokości kontrolek (28 / 36 / 44 px) ze wspólnych mixinów, nie z ręcznego paddingu.
- Dwa motywy (jasny i ciemny) na jednym zestawie nazw tokenów (hex z design systemu KMNSoftware).
- Znak „<” rodziny KMN i dwie palety: aplikacji (wnętrze) i marki (logowanie, dokumenty).

## Colors

Paleta to papier i grafit z jednym niebieskim światłem roboczym. Źródłem prawdy są tokeny design systemu KMNSoftware (hex) w `frontend/src/styles.scss`, w dwóch motywach: `[data-theme='light']` i `[data-theme='dark']`. Wartości ciemne podano w tabeli.

| Token                                                | Jasny                             | Ciemny                            | Zastosowanie                                          |
| ---------------------------------------------------- | --------------------------------- | --------------------------------- | ----------------------------------------------------- |
| `surface-page`                                       | `#FAF8F5`                         | `#0E1217`                         | obszar roboczy                                        |
| `surface-raised`                                     | `#FDFBF9`                         | `#1B2025`                         | nagłówek, panele, kafle, pola                         |
| `surface-toolbar`                                    | `#FFFFFF`                         | `#14191E`                         | pasek narzędzi pod nagłówkiem, karty                  |
| `surface-sunken`                                     | `#F3F1EF`                         | `#090E12`                         | menu boczne, kolumna kolejki                          |
| `surface-muted`                                      | `#EEECE9`                         | `#161B20`                         | hover, puste stany, przełączniki                      |
| `text-strong` / `text-default` / `text-muted`        | `#1B2025` / `#484E54` / `#61676D` | `#E1E5EA` / `#BABEC3` / `#95999D` | nazwy i wartości / treść / opisy                      |
| `icon-faint`                                         | `#C0BDB8`                         | `#43484E`                         | wyłącznie ozdobna duża ikona (poniżej 3:1)            |
| `border-subtle` / `border-dashed` / `border-control` | `#E3E1DE` / `#D6D4D1` / `#7D8185` | `#25292F` / `#31363B` / `#6A6F76` | linie paneli / pusty stan / kontrolki                 |
| `accent` / `on-accent`                               | `#3772BB` / `#FFFFFF`             | `#64A1EE` / `#0E1217`             | to, co aktywne lub klikalne; fokus                    |
| `accent-soft` / `on-accent-soft`                     | `#E0ECFC` / `#0C54A0`             | `#132E50` / `#98C7FF`             | aktywna pozycja menu, tło kafelka logo, tekst na nich |
| `success` / `success-soft`                           | `#005F2E` / `#DCF2E3`             | `#88D1A2` / `#09311B`             | gotowość, SLA: tekst, ikona, ramka                    |
| `on-success`                                         | `#FFFFFF`                         | `#0E1217`                         | tekst na pełnym wypełnieniu `success`                 |
| `connected`                                          | `#4B9971`                         | `#499167`                         | kolor kropek i wskaźników (3,25:1 na tle strony, jasny motyw), nigdy tekstu; z etykietą |
| `time` / `time-soft`                                 | `#5740A1` / `#EEECFF`             | `#C3B9FF` / `#2E274E`             | czas (AHT), kanał e-mail                              |
| `neutral-soft`                                       | `#E8EBEF`                         | `#25292F`                         | neutralna ikona, plakietka                            |
| `logo-stem`, `logo-chevron`                          | `#1B2025`, `accent`               | `#E1E5EA`, `accent`               | znak w palecie aplikacji                              |
| `logo-brand-stem`, `logo-brand-tile`                 | `#0C2A36`, `#0C2A36`              | `#FFFFFF`, `#14414F`              | znak w palecie marki                                  |
| `brand-petrol`, `brand-orange`                       | `#0C2A36`, `#F25C05`              | `#0C2A36`, `#F25C05`              | paleta marki, bez zmian w motywach                    |

Błąd i ostrzeżenie design system zapisuje w OKLCH, z tymi samymi wartościami co aplikacja (jasny / ciemny): `danger` `oklch(55% 0.18 25)` / `oklch(68% 0.17 25)`, `danger-soft` `oklch(95% 0.025 25)` / `oklch(30% 0.08 25)`, `danger-text` `oklch(48% 0.18 25)` / `oklch(80% 0.13 25)`; `warning` `oklch(70% 0.13 70)` / `oklch(78% 0.13 70)`, `warning-soft` `oklch(95% 0.04 75)` / `oklch(32% 0.06 70)`, `warning-text` `oklch(50% 0.12 60)` / `oklch(82% 0.1 75)`. Teksty na pełnym wypełnieniu: `on-accent`, `on-danger`, `on-success`, `on-warning`. Rozszerzenia aplikacji, których design system nie ma: `on-success`, `border-control-hover`, `radius-xl`, `size-control-sm`, `size-control-lg`.

### Aliasy dawnych nazw

Dawne nazwy żyją jako aliasy na tokeny design systemu (blok „Aliases” w `styles.scss`), żeby komponenty nie wymagały masowego przepisywania. Nowy kod używa nazw design systemu.

`bg-app` → `surface-page`, `bg-sidebar` → `surface-sunken`, `bg-surface` → `surface-toolbar`, `bg-elevated` → `surface-raised`, `bg-subtle` → `surface-muted`, `bg-input` → `surface-raised`, `text-1` → `text-strong`, `text-2` → `text-default`, `text-3` → `text-muted`, `border-1` → `border-subtle`, `border-2` → `border-dashed`, `border-strong` → `icon-faint`, `accent-text` → `on-accent-soft`, `accent-fg` → `on-accent`, `success-text` → `success`, `violet` / `violet-text` → `time`, `violet-soft` → `time-soft`, `neutral` → `text-muted`, `neutral-text` → `text-default`, `--color-brand*` → `accent` / `on-accent-soft` / `accent-soft`.

### Stany

- **Sukces** (`success` / `success-soft`): agent dostępny, kontakt aktywny lub zakończony, kanał czat, kierunek inbound. `success` to ciemny zielony na tekst, ikonę i ramkę (zob. The Dark Green Rule); kropki, paski postępu i wykresy rysuje `connected`.
- **Ostrzeżenie** (`warning` / `-soft` / `-text`): przerwa, kolejka, wstrzymanie, kanał social.
- **Błąd** (`danger` / `-soft` / `-text`): błędy formularzy, nieudane i nieosiągnięte kontakty, akcje destrukcyjne, baner przychodzącego połączenia.
- **Czas** (`time` / `time-soft`): AHT, kanał e-mail, status „Po kontakcie”.
- **Neutralny** (`neutral-soft` + `text-default`): domyślny i porzucony stan pigułki.
- **Statusy agenta** (etykieta i ikona zawsze obecne): Dostępny = `success`, Zajęty = `danger`, Przerwa = `warning`, Po kontakcie = `time`, Offline = neutralny.

### Named Rules

**The Lamp Rule.** `accent` świeci tylko na to, co agent może teraz zrobić lub gdzie właśnie jest: na główną akcję, aktywną pozycję, fokus i zaznaczenie. Nie służy do dekoracji, nagłówków ani ilustracji.

**The Two Palettes Rule.** Wnętrze aplikacji używa palety aplikacji (`logo-stem`, `logo-chevron`, `accent`). Logowanie, strona, dokumenty i prezentacje używają palety marki (`brand-petrol`, `brand-orange`). Nie mieszaj ich w jednym widoku. `brand-orange` nie trafia do wnętrza aplikacji (obok statusu agenta wygląda jak ostrzeżenie), nie służy do przycisków, statusów ani tekstu poniżej 24 px (ok. 3,2:1 na jasnym tle). Na ekranach logowania i zmiany hasła paletę marki niesie logotyp (`cc-logo palette="brand"`); przycisk, pola i komunikaty stoją na tokenach aplikacji, bo `brand-orange` nie może być przyciskiem.

**The Accent Text Rule.** Tekst w kolorze akcentu (link, aktywna etykieta, tekst na `accent-soft`) ma `on-accent-soft`. `accent` jest na ikony, ramki, obwódkę fokusu i pełne wypełnienia z tekstem `on-accent`.

**The Dark Green Rule.** `success` to ciemny zielony do tekstu, ikon i ramek albo pełne wypełnienie z tekstem `on-success`. Kropki statusu, paski postępu i serie wykresów używają jaśniejszego `connected`, zawsze z etykietą tekstową obok.

**The Contrast Floor Rule.** Tekst ma co najmniej 4,5:1 na każdej powierzchni, na której leży; obrys kontrolki, ikona informacyjna i fokus co najmniej 3:1. `accent` jako tekst nie spełnia 4,5:1 na `surface-sunken` i `surface-muted` w jasnym motywie (4,35 / 4,15), dlatego tekst akcentowy zawsze ma `on-accent-soft` (The Accent Text Rule). `icon-faint` nigdy nie niesie informacji, a `connected` zawsze idzie z tekstem. Nowe wartości sprawdza się skryptem (WCAG), nie na oko.

**The Token-Only Rule.** Nowy kod używa wyłącznie tokenów z `styles.scss`. Warstwa `--color-*` i fallbacki `var(--token, #hex)` to dług do wygaszenia; fallbacku hex nie dodawaj, bo tokeny są zdefiniowane globalnie. Wyjątki, które wciąż mają literalny hex: moduły tenantów i zmiana hasła (stałe Sass na wartościach jasnego motywu DS), `forbidden` oraz iframe z treścią e-maila (`email-srcdoc.util.ts`), bo to powierzchnie bez motywu. Nie używaj tokenów, których nie ma w `styles.scss`.

## Typography

**UI Font:** Geist (z fallbackiem system-ui, -apple-system, sans-serif), token `--font-ui`. Decyzja właściciela: krój UI to Geist, nie Host Grotesk.
**Mono Font:** Geist Mono (z fallbackiem ui-monospace, monospace), token `--font-mono`; wagi 400, 500 i 700 ładowane w `index.html`.
**Logotyp:** nazwa „KMNContactCenter” jest zarysem SVG w komponencie `cc-logo`, więc kroju marki (Outfit) aplikacja nie ładuje.

**Character:** Jedna rodzina bezszeryfowa o neutralnym, technicznym rysunku. Mono jest dla danych, które się porównuje lub kopiuje.

### Hierarchy (style design systemu)

- **title** (600, 17/24): tytuł pustego stanu lub panelu.
- **name** (600, 15/18): nazwa produktu w nagłówku, obok kafelka logo.
- **nav** (500, 15/20; aktywna 600): pozycje menu.
- **body** (400, 14/22): treść i opisy.
- **label** (500, 13/18): przyciski i statusy.
- **caption** (400, 11/14): podpisy pod nazwą („KMN Software”) i jednostki.
- **overline** (600, 11/14, 0.06em, WERSALIKI): etykiety sekcji i statystyk.
- **value** (Geist Mono 700, 14/18): czasy i liczniki, stała szerokość cyfr.

Starsze style wciąż obecne w kodzie (Display 2rem/700 dla KPI supervisora, Headline 1.5rem tytuł strony, Control 0.9375rem, Pill 0.71875rem/600) zostają do czasu przeglądu ekranów; nowe widoki używają stylów z listy powyżej.

### Type scale floor

Tokeny rozmiaru w `styles.scss` (`:root`): `--fs-2xs` = 0.6875rem (11 px), `--fs-xs` = 0.75rem (12 px), `--fs-sm` = 0.8125rem (13 px). Nazwy `--text-*` zostają zarezerwowane dla kolorów tekstu.

- `--fs-2xs`: najmniejszy dozwolony tekst (caption, overline, pigułki, liczniki). Mieszczenie się etykiet KPI przy 1366 px jest zweryfikowane tylko dla `pl`; dla `de`, `en` i `uk` wymaga pomiaru.
- `--font-mono`: jedyny dozwolony zapis rodziny mono. Używaj `font-family: var(--font-mono)`, nie literału.

### Named Rules

**The One Family Rule.** Cały interfejs jest pisany Geistem. Hierarchię buduje się wagą (400/500/600/700) i rozmiarem, nie drugą rodziną.

**The Type Floor Rule.** Żaden `font-size` nie schodzi poniżej `--fs-2xs` (11 px). Wyjątek wymaga komentarza w kodzie.

**The Real Mono Rule.** Dane o stałej szerokości używają `var(--font-mono)`. Generyczne `monospace`, `Courier New`, `Consolas` to niespójności do usunięcia. Detektor `impeccable` zgłasza `Geist Mono` jako overused-font; to świadoma decyzja tego systemu.

**The Voice Rule.** Po polsku, w drugiej osobie, wielka litera tylko na początku zdania i etykiety, wersaliki tylko w `overline` i odznakach, bez emoji i wykrzykników. Pusty stan nazywa brak, a potem mówi, co dalej.

## Layout

Aplikacja to powłoka z nawigacją boczną i górnym paskiem (64 px). Nawigacja ma 232 px, a po zwinięciu 72 px (same ikony). Treść wypełnia resztę.

- **Tokeny powłoki:** `--sidenav-w` 232 px, `--sidenav-collapsed-w` 72 px oraz `--shell-sidenav-w` (szerokość zajmowana przy lewej krawędzi: 0 poniżej `xl`, 232 lub 72 px od `xl`; ustawia ją `html` i klasa `sidenav-collapsed`) — od niej zaczyna się pływająca karta ACW.
- **Desktop (≥ 1280 px):** nawigacja jest statyczna, zawsze widoczna i zwijalna. Agent na oknie ≤ 1440 px, który nie wybrał inaczej, startuje ze zwiniętą nawigacją (rail 72 px); wybór użytkownika zawsze wygrywa.
- **Tablet (1024–1279 px):** nawigacja to szuflada nad treścią, pod górnym paskiem, z przyciemnieniem tła.
- **< 1024 px:** szuflada na całą wysokość. Powłoka ma dodatkowe dostosowania poniżej 640 px.
- Produkt celuje w 1366×768–4K, więc węższe układy to zapas, a nie główny scenariusz.

### Skala breakpointów (FE-123)

Jedna skala, jedno źródło: `frontend/src/app/shared/styles/_breakpoints.scss` (SCSS nie czyta `var()` w `@media`). W powierzchni agenta i powłoce zabroniony jest literał `px` w `@media`; używa się mixinów `bp.down(xs|sm|md|lg|xl|xxl)` (≤, włącznie), `bp.below`, `bp.up` i `bp.compact-height`.

| Krok  | Szerokość | Znaczenie                                                                                  |
| ----- | --------- | ------------------------------------------------------------------------------------------ |
| `xs`  | 480 px    | wąski telefon                                                                              |
| `sm`  | 640 px    | telefon: znika tekst „Wyloguj”, sidebar kolejki, karta klienta w nagłówkach                |
| `md`  | 768 px    | mały tablet: panel klienta agenta znika, kalendarz i callbacki przechodzą na jedną kolumnę |
| `lg`  | 1024 px   | tablet: pasek KPI znika, tekst marki znika, e-mail układa wątek nad odpowiedzią            |
| `xl`  | 1280 px   | nawigacja boczna staje się statyczną kolumną                                               |
| `xxl` | 1440 px   | ciasny laptop: znika etykieta „Status:”, nawigacja agenta startuje jako rail               |

Wysokość: `compact` = viewport ≤ 720 px (laptop 1366×768 z paskiem przeglądarki).

### Budżet wysokości chrome (agent)

Tokeny w `styles.scss`: `--navbar-h`, `--desktop-toolbar-h`, `--desktop-tabbar-h`. Normalnie 64 + 48 + 44 = 156 px; w trybie `compact` 48 + 36 + 36 = **120 px** (cel ticketu: ≤ 120 px przy 1366×768). Przypomnienie ACW na pulpicie agenta to chip w pasku narzędzi (`cc-acw-banner placement="toolbar"`, 0 px wysokości kolumny kontaktu). Na pozostałych stronach agenta pływa karta w rogu i dokłada rezerwę `--shell-reserve-bottom` (4 rem, w `compact` 3 rem) tylko gdy jest widoczna; shell dolicza ją do dolnego paddingu obszaru treści. W `compact` nagłówek kontaktu, nagłówek e-maila i panel podsumowania AI są jednowierszowe/zwarte (ok. 37 / 46 / 42 px).

### Kolumny pulpitu agenta

Bez stałych szerokości: panel kolejki `--desktop-sidebar-w` = `clamp(13.5rem, 17vw, 16.5rem)` (216–264 px), panel klienta `--desktop-customer-w` = `clamp(14rem, 19vw, 17.5rem)` (224–280 px). Treść kontaktu bierze resztę (`flex: 1`); e-mail ma minima kolumn: wątek 18 rem, odpowiedź 17,5 rem.

Rytm odstępów: 4 / 6 / 8 / 10 / 12 / 16 px. Najczęstsze odstępy między elementami to 0.5rem, 0.75rem i 1rem, a w gęstych grupach (ikona + etykieta) 0.375rem. Lista nawigacji ma odstęp 2 px i wewnętrzny padding 10 px.

## Elevation & Depth

Powierzchnie leżą płasko. Panele (nagłówek, menu, pasek narzędzi) oddziela jednopikselowa linia `border-subtle`, nie cień; głębię daje ton tła (`surface-sunken` na menu, `surface-raised` na nagłówek i panele, `surface-page` na obszar roboczy, `surface-muted` na hover). Cień jest zarezerwowany dla tego, co faktycznie unosi się nad treścią i ją zasłania: modali, menu, popoverów, toastów, szuflady nawigacji i banera połączenia.

### Shadow Vocabulary

- **Pop** (`--shadow-pop`: `0 12px 40px oklch(20% 0.02 250 / 0.16)`): modale, menu rozwijane, popovery.
- **Large** (`--shadow-lg`): duże panele nakładane.
- **Medium** (`--shadow-md`): małe pływające elementy (tooltipy, toasty).
- **Small** (`--shadow-sm`): obecnie stoi na wielu kartach i kontenerach list (KPI, kolejki, użytkownicy, raporty), często razem z `border-subtle`. Według zasady poniżej to dryf: przy następnej pracy nad danym ekranem zostaje samo obramowanie.
- **Szuflada** (`8px 0 32px oklch(0% 0 0 / 0.12)`): nawigacja boczna w trybie nakładki.

W motywie ciemnym cienie są czarne i mocniejsze (0.3–0.5 krycia), bo na ciemnym tle słabsze cienie znikają.

### Named Rules

**The Flat-at-Rest Rule.** Karty, tabele i panele w obrębie strony nie mają cienia. Rozdziela je ton tła i linia `border-subtle`. Jeśli element ma cień, to dlatego, że przykrywa coś pod sobą.

## Motion

Tokeny w `styles.scss` (`:root`): `--ease-standard` `cubic-bezier(0.4, 0, 0.2, 1)` (domyślne przejścia stanów), `--ease-out` `cubic-bezier(0, 0, 0.2, 1)` (wejścia), `--ease-out-expo` `cubic-bezier(0.16, 1, 0.3, 1)` i `--ease-out-quart` `cubic-bezier(0.25, 1, 0.5, 1)` (wysuwane szuflady i panele, bez odbicia). `--ease-spring` to stara nazwa tej samej krzywej co `--ease-out-expo`, bez przeregulowania; w nowym kodzie używaj `--ease-out-expo`. Czasy: `--duration-fast` 120 ms, `--duration-normal` 200 ms, `--duration-slow` 300 ms. Globalny `prefers-reduced-motion` skraca animacje i przejścia do 0,01 ms. Nie używaj `transition: all`: wymieniaj właściwości.

## Shapes

Lekko zaokrąglone, narzędziowe formy. `radius-sm` (6 px) mają przyciski i pola wszystkich trzech wysokości, podpozycje menu i kafelek logo. `radius-md` (10 px) aktywna pozycja menu, kafle statystyk, karty, modale i pusty stan listy. `radius-lg` (16 px) duże tło ikony w panelu, `radius-xl` (18 px) większe kontenery. Status, odznaka roli i awatar mają `radius-full` (999 px). Obramowania mają 1 px, a pola formularzy 1.5 px.

Skala rozmiarów: `size-control` 36 px (przycisk, pole, status, pozycja menu), `size-control-sm` 28 px i `size-control-lg` 44 px (rozszerzenia aplikacji, zob. Components → Control Scale), `size-icon` 16 px, `size-tile` 32 px (kafelek logo), `size-header` 64 px. Skala odstępów: `space-1` 4, `space-2` 8, `space-3` 12, `space-4` 16, `space-6` 24, `space-8` 32 px. Literalne promienie (4, 8, 12, 20 px) to niespójności.

### Stany interakcji

- **Fokus:** ciągła obwódka 2 px w kolorze `accent`, odsunięta o 2 px (globalne `:focus-visible`).
- **Hover:** tło `surface-muted`, bez animacji ruchu.

## Components

Precyzyjne narzędzia: ciche w spoczynku, wyraźne przy dotyku. Interakcja zmienia ton, krycie lub obrys, nigdy położenia.

### Control Scale (skala kontrolek)

Jedna wysokość na rolę, nigdy ręczny padding. Metrykę dają mixiny z `frontend/src/app/shared/styles/_controls.scss` (`@use '…/styles/controls' as controls;`); ustawiają `min-height`, padding, promień i typografię, a kolor zostaje w komponencie i jego wariantach.

| Mixin             | Wysokość                  | Padding / odstęp   | Tekst      | Promień     | Zastosowanie                                              |
| ----------------- | ------------------------- | ------------------ | ---------- | ----------- | --------------------------------------------------------- |
| `button`          | 36 px (`size-control`)    | 0 12 px, gap 8 px  | 500, 13/18 | `radius-sm` | przyciski w formularzach, dialogach i paskach narzędzi    |
| `button-small`    | 28 px (`size-control-sm`) | 0 8 px, gap 4 px   | 500, 12/16 | `radius-sm` | gęste listy, wiersze tabel, paginacja, akcje przy chipach |
| `button-large`    | 44 px (`size-control-lg`) | 0 16 px, gap 8 px  | 500, 14/20 | `radius-sm` | wyłącznie główna akcja ekranów logowania i zmiany hasła   |
| `icon-button`     | 28 × 28 px (lub 36 px)    | 0                  | —          | `radius-sm` | przycisk z samą ikoną; `icon-button(var(--size-control))` daje 36 px |
| `nav-item`        | 36 px                     | 0 12 px, gap 12 px | 500, 15/20 | `radius-md` | pozycja menu bocznego                                     |
| `nav-subitem`     | 28 px                     | 0 10 px, gap 8 px  | 13/18      | `radius-sm` | podpozycja menu (2. i 3. poziom)                          |
| `field`           | 36 px                     | 0 12 px            | 400, 14/22 | `radius-sm` | pole tekstowe jednowierszowe, `select`                    |
| `field-multiline` | wg treści                 | 8 × 12 px          | 400, 14/22 | `radius-sm` | `textarea`                                                |

Najczęściej używane są `button` i `field`, potem `button-small`. Mixin `icon-button` obejmuje przyciski z samą ikoną: zamknięcie dialogu, nawigację, akcje w wierszu i przycisk wysyłania w czacie (36 px). Mixin `button` ustawia też `font-family: inherit`, bo natywny `<button>` go nie dziedziczy. Segmentowy przełącznik w górnym pasku składa się z segmentów 28 px i razem z ramką ma 36 px.

Wyjątki od skali, celowe:

- **Softphone:** duże cele dotykowe poza skalą. Odbierz i odrzuć mają padding 12 × 28 px i promień 16 px, przycisk rozłączenia zajmuje całą szerokość (padding 14 px, `radius-md`), a kafle sterowania mają kapsułę ikony 36 px.
- **Odtwarzacz nagrań:** okrągły przycisk odtwarzania ma 40 px; pozostałe przyciski odtwarzacza mają 36 px (`size-control`).
- **Małe cele ikonowe:** 24 × 24 px (okruszki, przycisk w panelu podsumowania AI, elementy górnego paska). To dolna granica WCAG 2.5.8, mniejszych celów nie ma.
- **Baner połączenia WebSocket:** akcja ma 44 px (`min-height: 2.75rem`), obrys 1 px w `currentColor` na powierzchni ostrzeżenia.
- **Tryb `compact-height`** (viewport ≤ 720 px): chrome agenta schodzi do 48 + 36 + 36 px (zob. Layout), a zakładki pulpitu agenta do `size-control-sm` (28 px).

### Buttons

- **Shape:** promień `radius-sm` (6 px), bez obramowania, wysokość ze skali kontrolek (domyślnie 36 px), ikona i tekst z odstępem 8 px (w małym 4 px).
- **Primary:** pełna Lampa robocza (`accent`) z tekstem `on-accent`, padding 0 × 12 px, styl `label` (500, 13/18).
- **Hover / Focus:** hover obniża krycie do 0.88 (przejście 150 ms). Fokus to globalny obrys 2 px w kolorze `accent`, odsunięty o 2 px.
- **Secondary (miękki):** tło `accent-soft`, tekst `on-accent-soft`; hover przyciemnia tło (`brightness(0.96)`).
- **Danger:** ta sama forma na pełnym `danger` z tekstem `on-danger`, tylko dla akcji destrukcyjnych.
- **Cancel / Outline:** przezroczyste tło, tekst `text-default`, obrys 1.5 px `border-control`. Na hover tło przechodzi w `neutral-soft`, a obrys w `border-control-hover`.
- **Icon:** kwadrat 28 × 28 px (`size-control-sm`), promień `radius-sm`.
- **Large:** 44 px, padding 0 × 16 px, 14/20; tylko główna akcja ekranów auth (hover: `accent` zmieszany z 15% czerni).

### Chips (pigułki stanu i kanału)

- **Style:** pełne zaokrąglenie, padding 0.2em × 0.7em, 0.71875rem / 600, tło `X-soft` i tekst `X-text`. Wspólny partial: `shared/styles/_contact-badges.scss`.
- **Mapowanie kanałów:** telefon = Lampa robocza, e-mail = fiolet, czat = sukces, social = ostrzeżenie.
- **Mapowanie statusów:** zgodne z sekcją „Stany” w Colors.

### Cards / Containers

- **Corner Style:** `radius-md` (10 px).
- **Background:** `surface-toolbar` na tle `surface-page`.
- **Shadow Strategy:** brak cienia (The Flat-at-Rest Rule), separacja linią `border-subtle`.
- **Internal Padding:** 16 px (karta KPI: 20 px u góry, 16 px po bokach i u dołu).

### Logo (`cc-logo`)

Wspólny komponent `shared/components/logo` (selektor `cc-logo`, inline SVG, kolory z CSS vars, więc działa w obu motywach). Wejścia: `variant` = `mark` | `tile` | `horizontal`, `palette` = `app` | `brand`, `size` (px), `label` (domyślnie `BRAND.fullName`, `role="img"`).

- **Znak:** trzon wygina się w „C”, „<” zostaje wspólny dla rodziny KMN. Geometria w `logo-geometry.ts` (viewBox 90.6 × 80, logotyp 772.1 × 80); nie przerysowuj, nie przekolorowuj części, nie obracaj, nie dodawaj cienia.
- **`tile`, paleta aplikacji:** kafelek 32 px `radius-sm` na `accent-soft`, znak 18 px wysokości (`logo-stem` + `logo-chevron`). Stoi w nagłówku aplikacji obok nazwy produktu w stylu `name` i podpisu w stylu `caption`. Pliki: `public/brand/kmncontactcenter-tile-app-light.svg`.
- **`horizontal`, paleta marki:** pełny logotyp na ekranach logowania i zmiany hasła (`logo-brand-stem` + `brand-orange`; na ciemnym biały trzon). Na ekranach auth logotyp ma 28 px wysokości. Najmniejsza wysokość logotypu 24 px, znaku 16 px. Pole ochronne równe 1/5 wysokości znaku.
- **Ikona aplikacji / favicon:** `public/brand/kmncontactcenter-app-icon.svg` (paleta marki), `apple-touch-icon.png` (180 px) i `favicon.ico` (16/32/48). `theme-color` w `index.html` to `surface-page` danego motywu (`#faf8f5` / `#0e1217`).
- **Nazwa:** `BRAND` w `core/brand.ts` (`name` „Contact Center”, `fullName` „KMNContactCenter”, `vendor` „KMN Software”); tytuł dokumentu to `KMNContactCenter`.

### Wspólne partiale i klasy

- `shared/styles/_focus.scss`, mixin `field-focus`: pierścień fokusu pól w dialogach (obrys 2 px `accent`, odsunięcie 2 px, obramowanie `accent`). Zgodny z globalnym `:focus-visible`.
- `features/agent/styles/_type-badge-tones.scss`, mixin `type-tone($type)`: para tło-tekst kanału (telefon `accent`, czat `success`, e-mail `time`, social `warning`) dla znacznika na karcie i w nagłówku kontaktu.
- `shared/styles/_contact-badges.scss` (pigułki), `_breakpoints.scss` (skala, zob. Layout), `_resizable-dialog.scss`.
- `.sr-only` (globalnie w `styles.scss`): tekst tylko dla czytników (live regiony, etykiety ikon). Nie ukrywaj tekstu dla czytników inaczej (`display: none` je wycisza).

### Inputs / Fields

- **Style:** 36 px (mixin `field`), padding 0 × 12 px, styl `body` (14/22), obrys 1.5 px `border-control`, tło `surface-raised` (alias `bg-input`), promień `radius-sm`. `textarea` używa `field-multiline` (padding 8 × 12 px). Natywne `select` mają chevron w SVG, który dziedziczy kolor w obu motywach.
- **Hover:** obrys przechodzi w `border-control-hover`.
- **Focus:** mixin `field-focus` (`shared/styles/_focus.scss`): obrys 2 px `accent` odsunięty o 2 px i ramka `accent`, zgodnie z globalnym `:focus-visible`. Ekrany auth używają tego samego fokusu (ramka `accent` plus globalny obrys); tło ekranów auth (logowanie, zmiana hasła) to tapeta marki z systemu designu KMNSoftware (grupa „Tapety”, `public/brand/wallpapers/`): wariant ciemny (03) lub jasny (04) według motywu oraz wariant `komputer`, `ultrawide` lub `telefon` według proporcji okna, zawsze `background-size: cover` i `bg-app` jako kolor zastępczy; karta zostaje na pełnym tle `bg-surface` (na szerokich ekranach po prawej stronie, by nie przykrywać znaku), a pola mają wysokość `field` (36 px).
- **Error:** obrys `danger`, a przy fokusie poświata 3 px `danger` na 15–20% krycia. Komunikat błędu pod polem w `danger-text`.
- **Label:** 0.875rem / 500, `text-strong`.

### Navigation

- **Pozycja:** mixin `nav-item`: 36 px, styl `nav` (500, 15/20), `text-default`, ikona 18 px w `text-muted`, padding 0 × 12 px, odstęp 12 px, promień `radius-md`.
- **Podpozycja:** mixin `nav-subitem`: 28 px, 13/18, padding 0 × 10 px, promień `radius-sm`.
- **Hover:** tło `surface-muted`, tekst `text-strong`.
- **Active:** tło `accent-soft`, tekst `on-accent-soft` / 600, ikona w `accent`.
- **Zwinięta:** same ikony, etykiety wygaszane przez krycie i szerokość (150 ms).
- **Nagłówki grup:** Label, 700, 0.06em, `text-muted`.

### Incoming Call Banner (sygnaturowy)

Pasek przypięty na całą szerokość u góry ekranu, nad wszystkim (z-index 9000), na pełnym `danger` z tekstem `on-accent` i kolorową poświatą. To jedyne miejsce, gdzie interfejs świadomie podnosi głos: przychodzący kontakt musi przerwać pracę.

### Softphone (sygnaturowy)

Okrągły awatar rozmówcy (5.25rem) z gradientem od Lampy roboczej do fioletu i pulsującym pierścieniem (`pulse-ring`, 1.6 s) w trakcie dzwonienia. Ruch oznacza tu stan „coś się dzieje teraz” i nie pojawia się nigdzie dekoracyjnie.

## Do's and Don'ts

### Do:

- **Do** używaj tokenów z `styles.scss` (`--accent`, `--text-strong`, `--border-subtle`, `--radius-sm`…) zamiast literalnych wartości, żeby komponent działał w obu motywach.
- **Do** pokazuj stan jako pigułkę: tło `X-soft` i tekst `X-text` (dla sukcesu i czasu tekst to `success` / `time`).
- **Do** rozdzielaj powierzchnie tonem tła i linią 1 px `border-subtle`, a cień dawaj tylko nakładkom.
- **Do** odpowiadaj na hover zmianą tła lub krycia (ok. 120–150 ms, `--ease-standard`), a na fokus globalnym obrysem 2 px w kolorze `accent`.
- **Do** buduj każdą kontrolkę na mixinie z `shared/styles/_controls.scss` (28 / 36 / 44 px); własna wysokość tylko dla wyjątków z sekcji Control Scale.
- **Do** pisz tekst akcentowy w `on-accent-soft`, a `accent` zostaw ikonom, ramkom, fokusowi i wypełnieniom.
- **Do** dawaj celom interakcji co najmniej 24 × 24 px (WCAG 2.2 SC 2.5.8), także małym uchwytom i paskom zwijania (powiększ obszar trafienia przez `::before`).
- **Do** pisz dane porównywalne (ID, numery, czasy) w Geist Mono (styl `value`).
- **Do** używaj `brand-orange` wyłącznie w logo i na ekranach palety marki, nigdy we wnętrzu aplikacji.
- **Do** zostawiaj ruch dla zdarzeń na żywo (dzwonienie, nowy kontakt). Globalny `prefers-reduced-motion` musi go wyłączać.

### Don't:

- **Don't** mieszaj palety aplikacji i palety marki w jednym widoku.
- **Don't** dodawaj nowych kolorów hex ani tokenów `--color-*`, bo to warstwa legacy.
- **Don't** podnoś kart ani wierszy na hover (`translateY`, rosnący cień). Precyzyjne narzędzia nie podskakują.
- **Don't** używaj Lampy roboczej dekoracyjnie: na nagłówkach, tłach sekcji, ilustracjach.
- **Don't** dawaj kartom i tabelom w obrębie strony cienia spoczynkowego.
- **Don't** dawaj gradientów dekoracyjnych (tła stanów, awatary, nagłówki modali, przyciski): gradient jest dozwolony tylko w skeletonach ładowania i w sygnaturowym awatarze softphone'u. W kodzie agenta zostaje ok. 13 dekoracyjnych gradientów do usunięcia.
- **Don't** używaj pełnego `danger` jako tła poza zdarzeniami wymagającymi natychmiastowej reakcji i akcjami destrukcyjnymi.
- **Don't** wprowadzaj drugiej rodziny pisma ani generycznego `monospace`.
- **Don't** ustawiaj wysokości przycisku ani pola ręcznym paddingiem lub literałem px.
- **Don't** rysuj kropek, pasków postępu ani wykresów w `success`; to rola `connected`.
