# CR-FRONTEND.md – Code Review Frontend

---

## Review: FE-027 Manual Dialer Panel (ManualCampaignPanelComponent, DialerService, AgentDesktopComponent) — 2026-04-08

### Bugs / Critical Issues

**[manual-campaign-panel.component.ts:53–83] Polling timer nie jest zatrzymywany gdy komponent jest niszczony — potencjalny memory leak przy szybkiej nawigacji**

`timer(0, POLL_INTERVAL_MS).pipe(switchMap(...), takeUntilDestroyed(this.destroyRef))` — `takeUntilDestroyed` poprawnie anuluje subskrypcję przy niszczeniu. Jednak `switchMap` po każdym tyknięciu timera tworzy wewnętrzną subskrypcję HTTP. Jeśli podczas trwającego zapytania HTTP (np. powolne API) nastąpi destroy komponentu, `takeUntilDestroyed` zakończy zewnętrzną Observable, ale wewnętrzne Observable z `switchMap` może dokończyć. Dodatkowo, `loading.set(true)` jest wywoływane wewnątrz `switchMap` przed zapytaniem, ale `loading.set(false)` jest w `subscribe` — po `takeUntilDestroyed`. Jeśli komponent zostanie zniszczony w trakcie oczekiwania na HTTP, `loading.set(false)` nigdy nie zostanie wywołane (sygnał na zniszczonym komponencie). W praktyce Angular ignoruje aktualizacje sygnałów zniszczonych komponentów, ale jest to nieoczywiste. Zalecane dodanie `finalize(() => this.loading.set(false))` wewnątrz pipeline `switchMap`, przed `catchError`.

---

**[manual-campaign-panel.component.ts:86–112] Duplikacja logiki `refresh` vs timer — DRY violation i różne ścieżki obsługi błędów**

Metoda `refresh()` (linie 86–112) jest niemal identyczna z logiką wewnątrz `switchMap` w `ngOnInit` (linie 56–83). Jedyna różnica to brak `this.error.set(null)` resetowania błędu w `refresh` przed `loading.set(true)` — co jest niespójnością: po błędzie, ręczne kliknięcie "Odśwież" nie czyści komunikatu błędu przed wywołaniem API. Należy wyodrębnić metodę prywatną `private loadCampaigns()` i używać jej w obu miejscach.

---

### Security Concerns

_None identified._

### Architecture / Pattern Violations

**[dialer.service.ts] `DialerService` zdefiniowany w `supervisor/services/` — błędna lokalizacja**

`DialerService` jest serwisem używanym przez komponent agenta (`ManualCampaignPanelComponent` w `agent/components/`), ale plik leży w `supervisor/services/dialer.service.ts`. Serwis dotyczy funkcjonalności agenta (manualny dialer), nie supervisora. Prawidłowa lokalizacja: `agent/services/dialer.service.ts` lub `core/services/dialer.service.ts` (jeśli używany przez obie role). Obecne umiejscowienie narusza zasadę organizacji kodu per-feature i utrudni przyszłą nawigację po projekcie.

---

**[manual-campaign-panel.component.ts:35] `imports: []` — komponent nie importuje żadnych modułów Angular**

`ManualCampaignPanelComponent` używa w szablonie `@for`, `@if`, interpolacji, bindingów `[class.*]`, `[attr.*]`, `[disabled]` — wszystkie są częścią składni szablonów Angular i nie wymagają importów. Jednak `[disabled]` w Angular 17+ dla `<button>` może wymagać `CommonModule` lub `NgOptimizedImage` w zależności od wersji. Warto upewnić się, że brak importów jest faktycznie prawidłowy dla Angular 21 standalone (nie jest to błąd krytyczny, ale warto zweryfikować).

---

**[manual-campaign-panel.component.ts:122] Brak ochrony przed concurrent calls — user może kliknąć wiele razy przed odpowiedzią API**

```typescript
if (this.callingRecordId() !== null) return;
```

Guard `callingRecordId !== null` zapobiega jednoczesnemu wywołaniu dla **dowolnego** rekordu, ale sygnał jest ustawiany dopiero w następnej linii (`this.callingRecordId.set(record.recordId)`). W teorii między sprawdzeniem a ustawieniem (mimo że synchroniczne w JS) istnieje okno, gdyby Angular change detection uruchomił template re-render. W praktyce JS jest single-threaded i `callRecord` jest synchroniczne do linii `this.callingRecordId.set(...)`, więc race condition jest niemożliwy. Jednak wyłączenie przycisku w szablonie `[disabled]="!isAvailable() || callingRecordId() !== null"` jest prawidłowe i stanowi warstwę UI guard.

---

### Improvements & Suggestions

**[manual-campaign-panel.component.html:7–9] Brak polskich znaków diakrytycznych w komunikatach użytkownika**

```html
<span ... aria-label="{{ totalPending() }} rekordow do wydzwonienia">
```
```
Zmien status na Dostepny aby dzwonic
```

Komunikaty użytkownika w HTML zawierają słowa bez polskich diakrytyk: "rekordow" (powinno być "rekordów"), "wydzwonienia" ("wydzwonienia" — poprawne), "Zmien" ("Zmień"), "Dostepny" ("Dostępny"), "dzwonic" ("dzwonić"). W pliku `.ts` (linie 150–155): "Nie udalo sie pobrac kampanii." → "Nie udało się pobrać kampanii.", "polaczenia" → "połączenia" itp. Brak diakrytyk był wcześniej zgłoszony jako recurring anti-pattern (CR-FRONTEND 2026-03-20, pozycja #17).

**[manual-campaign-panel.component.ts:149–151] Komunikat sukcesu nie jest przycinany — może wyświetlić "Inicjowanie polaczenia do   ()"**

```typescript
`Inicjowanie polaczenia do ${record.firstName ?? ''} ${record.lastName ?? ''} (${record.phone})`.trim()
```

`.trim()` usuwa spacje tylko z początku i końca stringa. Gdy `firstName` i `lastName` są `null/undefined`, rezultat to `"Inicjowanie polaczenia do   (phone)"` (z podwójną spacją między "do" i "(phone)"). Należy zbudować wyświetlaną nazwę warunkow: `const name = [record.firstName, record.lastName].filter(Boolean).join(' ') || record.phone`.

**[agent-desktop.component.ts:124–135] `untracked` w `twilioDeviceEffect` — poprawna praktyka, ale wartościowy komentarz**

Użycie `untracked(() => this.softphoneService.twilioDeviceReady())` zapobiega circular tracking (efekt śledzi `currentStatus` i `twilioDeviceReady` jednocześnie, co mogłoby powodować podwójne wywołania). To jest prawidłowy i nieoczywisty wzorzec Angular signals — komentarz w kodzie dobrze to wyjaśnia.

**[manual-campaign-panel.component.html:67] `trackByCampaignId` wywołany z argumentami `($index, row)`**

```html
@for (row of campaignRows(); track trackByCampaignId($index, row))
```

W Angular 17+ `@for` z `track` przyjmuje wyrażenie trackBy jako `track <wyrażenie>`. Użycie `trackByCampaignId($index, row)` wywołuje funkcję dla każdego elementu, co jest poprawne. Jednak konwencja w projekcie (sprawdzone w `AgentDesktopComponent`: `trackByTabId`) używa `(_i, tab) => tab.id` jako arrow function bez osobnej nazwanej metody. Styl z dedykowaną protected readonly function jest bardziej czytelny — brak problemu.

---

### Positive Observations

- **`ChangeDetectionStrategy.OnPush`** na `ManualCampaignPanelComponent` — zgodne z konwencją projektu i dobrą praktyką wydajnościową.
- **`takeUntilDestroyed(this.destroyRef)`** konsekwentnie używane dla wszystkich subskrypcji — brak memory leaków z zapomnianych subskrypcji.
- **Zachowanie stanu `expanded` przy odświeżeniu** (linie 74–79) — przemyślana UX: lista nie zwija się po każdym poll, co byłoby irytujące dla agenta pracującego z listą.
- **Optimistic update** przy `callRecord` (linie 136–147) — rekord znika z listy natychmiast po kliknięciu, nie czekając na potwierdzenie z backendu, co poprawia responsywność UI.
- **Obsługa błędów HTTP ze statusami 409 i 404** z dedykowanymi komunikatami — agent dostaje zrozumiały feedback zamiast generycznego "coś poszło nie tak".
- **Skeleton loading** dla pierwszego ładowania (`loading() && campaignRows().length === 0`) — profesjonalne UX, nie blankuje ekranu.
- **`aria-label`, `aria-expanded`, `aria-controls`, `aria-busy`, `role="list"`, `role="status"`, `role="alert"`** — kompletna dostępność WCAG AA na komponencie.
- **`DialerService` jako `providedIn: 'root'`** singleton — prawidłowe dla serwisu HTTP bez stanu.

### Summary

Komponent `ManualCampaignPanelComponent` jest dobrze napisany pod kątem UX, dostępności i zarządzania subskrypcjami. Główne zastrzeżenia: duplikacja logiki ładowania (DRY), błędna lokalizacja `DialerService` w module `supervisor/` zamiast `agent/`, brak polskich diakrytyk w komunikatach (recurring pattern) oraz drobna niespójność w obsłudze `loading` przy destroy. Brak krytycznych bugów w samym komponencie.

**Ocena: 3.5/5** — solidny komponent agenta z drobnymi uchybieniami organizacyjnymi i UX.

---

**Data:** 2026-03-20
**Reviewer:** Senior Code Reviewer (AI)
**Zakres:** FE-011 (Panel profilu klienta), FE-017 (Disposition Panel) + weryfikacja poprzednich uwag

---

## Weryfikacja poprzednich uwag CR (review z 2026-03-17)

| # | Uwaga | Status | Komentarz |
|---|-------|--------|-----------|
| 1 | Access token w `localStorage` — XSS | **Otwarta** | `token.service.ts` nadal pisze access token do `localStorage`. Nie naprawione. |
| 2 | Module-level mutable state w `authInterceptor` | **Otwarta** | `isRefreshing` i `refreshTokenSubject` nadal jako zmienne modułowe. Nie naprawione. |
| 3 | Hardcoded tenant UUIDs w login form | **Naprawiona** | `login.component.html` korzysta teraz z dynamicznego `PublicTenantService`. Opcje `<option>` z UUID nie istnieją. |
| 4 | Hard-coded `size: 1000` w TenantListComponent | **Otwarta** | Nadal obecny. |
| 5 | `takeUntilDestroyed` przed `catchError` — kolejność operatorów | **Otwarta** | Wzorzec nie zmieniony w `user-list.component.ts`. |
| 6 | Stub routes ładują zły komponent | **Częściowo naprawiona** | W `supervisor.routes.ts` route `customers` ładuje teraz `CustomerListComponent`. Pozostałe (`queues`, `campaigns`, `reports`, `settings`) nadal prowadzą do dashboardu — brak TODO. |
| 7 | `AdminMetricsService` `shareReplay({ refCount: false })` + bare subscribe | **Otwarta** | Bez zmian. |
| 8 | Native `document.addEventListener` w komponentach | **Otwarta** | W `UserFormComponent` i modalach nadal używany bezpośredni `document.addEventListener`. |
| 9 | `logout()` fire-and-forget bez komentarza | **Otwarta** | Brak komentarza dokumentującego zamierzone zachowanie. |
| 10 | `filteredSkills` getter zamiast `computed()` | **Naprawiona** | Zamienione na `computed()` w `user-form.component.ts` w sesji 2026-03-20. |
| 11 | `isAuthenticated$()` misleading name | **Otwarta** | Nadal istnieje. |
| 12 | `hasError` flag zamiast RxJS flow | **Otwarta** | Bez zmian. |
| 13 | Module-level `nextId` w `NotificationService` | **Otwarta** | Bez zmian. |
| 14 | `window.innerWidth` w `AppShellComponent` — SSR unsafe | **Otwarta** | Bez zmian. |
| 15 | Async validator na każde keystroke | **Otwarta** | Bez zmian. |
| 16 | Dwa kroki formularza logowania zawsze w DOM | **Otwarta** | Oba kroki nadal renderowane jednocześnie. |
| 17 | Brak polskich znaków w komunikatach | **Naprawiona w CR** | Naprawione przez reviewera w `user-list.component.ts` podczas poprzedniej sesji (nie weryfikowane w tej). W nowym kodzie brak znaków wykryty i naprawiony w tej sesji. |
| 18 | `agentUtilizationPercent()` wywoływane 4x per row | **Naprawiona** | Zastąpione przez `tenantUtilizationMap` (computed Map) w sesji 2026-03-20. |
| 19 | Mylący komentarz w `sidenav.component.html` | **Otwarta** | Bez zmian. |
| 20 | `ForbiddenComponent.goBack()` nawiguje do `/login` | **Otwarta** | Bez zmian. |
| 21 | Brak testów jednostkowych | **Częściowo naprawiona** | Dodano `customer-lookup.service.spec.ts` (8 przypadków, dobra jakość). Pozostałe komponenty bez testów. |

---

## Nowe uwagi – FE-017 (Disposition Panel)

### Krytyczne (blokujące release)

**[disposition-panel.component.ts:49–68] Memory leak: `setInterval` bez `clearInterval` przy destroy komponentu**

Oryginalna implementacja deklarowała `ngOnInit` (uruchamia timer) i `stopAcwTimer()`, ale brakowało `ngOnDestroy` wywołującego `stopAcwTimer()`. Gdyby Angular zniszczył komponent (nawigacja, zamknięcie zakładki) bez wcześniejszego kliknięcia "Zapisz", interwał pozostałby aktywny w tle, co powoduje:
- aktualizacje zniszczonego sygnału `acwSeconds` — ostrzeżenia ExpressionChanged w dev,
- utrzymanie referencji do komponentu przez GC uniemożliwiając garbage collection,
- w ekstremalnych przypadkach (szybkie otwieranie/zamykanie kart) narastające timery.

**Naprawione w tej sesji:** Dodano `implements OnDestroy` i `ngOnDestroy(): void { this.stopAcwTimer(); }`.

---

### Ważne (wymagają poprawy przed merge)

**✅ NAPRAWIONE (2026-03-20) — [disposition-panel.component.ts:100–101] `takeUntilDestroyed` przed `catchError` — nieoczekiwane zachowanie przy destroy podczas zapisu**

```typescript
.pipe(
  takeUntilDestroyed(this.destroyRef),   // linia 95
  catchError(() => { ... }),              // linia 96
)
```

Jeśli komponent zostanie zniszczony (np. admin siłowo zamknie zakładkę) podczas trwającego żądania HTTP `setDisposition`, `takeUntilDestroyed` zakończy strumień przed `catchError`. W efekcie `isSaving` pozostanie `true` na zniszczonym komponencie (niegroźne) ale `startAcwTimer()` w catchError nie zostanie wywołany — timer nie zostanie wznowiony po ewentualnym błędzie sieci. Problem ujawni się szczególnie jeśli komponent jest re-montowany bez pełnego cyklu lifecycle (np. `@if` switch).

**Sugestia:** Przenieść `catchError` przed `takeUntilDestroyed`:
```typescript
.pipe(
  catchError(() => {
    this.notifications.error('...');
    this.isSaving.set(false);
    this.startAcwTimer();
    return EMPTY;
  }),
  takeUntilDestroyed(this.destroyRef),
)
```

**✅ NAPRAWIONE (2026-03-20) — [disposition-panel.component.html:1] Użycie `<dialog open>` zamiast `showModal()` — brak natywnej pułapki fokusa**

```html
<dialog class="disposition-dialog" open aria-modal="true" ...>
```

Atrybut `open` otwiera dialog jako **non-modal** — nie aktywuje natywnej pułapki fokusa przeglądarki, nie blokuje interakcji z tłem i nie ustawia `aria-modal` w sposób honorowany przez screen readery (np. NVDA/JAWS ignorują `aria-modal="true"` na non-modal dialogu). Użytkownik może Tab-em wydostać się z panelu i klikać przyciski zakładek podczas ACW.

Prawidłowe użycie wymaga referencji do elementu i wywołania `showModal()` z kodu TypeScript po zamontowaniu komponentu.

**Sugestia:**
```typescript
// W disposition-panel.component.ts
private readonly dialogRef = viewChild.required<ElementRef<HTMLDialogElement>>('dialogEl');

ngOnInit(): void {
  this.dialogRef().nativeElement.showModal();
  this.startAcwTimer();
}
```
```html
<!-- W szablonie -->
<dialog #dialogEl class="disposition-dialog" aria-labelledby="disposition-dialog-title">
```

**✅ NAPRAWIONE (2026-03-20) — [disposition-panel.component.ts:105] `statusService.changeStatus()` wywoływane fire-and-forget po zapisie**

```typescript
this.statusService.changeStatus('AVAILABLE');
this.notifications.success('...');
this.saved.emit();
```

`changeStatus()` jest asynchroniczna (HTTP PATCH + WebSocket publish). `saved.emit()` jest wywoływane natychmiast, przez co `AgentDesktopComponent.onDispositionSaved()` zamknie zakładkę WRAPPING **przed** potwierdzeniem zmiany statusu z serwera. Jeśli PATCH zakończy się błędem (np. chwilowy brak sieci), agent zobaczy toast z błędem zmiany statusu, ale zakładka jest już zamknięta — nie ma możliwości ponownego zapisu. Status pozostanie "BUSY" po stronie serwera.

**Sugestia:** Emitować `saved` dopiero po sukcesie `changeStatus`. Wymaga refaktoru `AgentStatusService.changeStatus()` na Observable-returning zamiast void-subscribe:
```typescript
this.statusService.changeStatus('AVAILABLE')
  .pipe(takeUntilDestroyed(this.destroyRef))
  .subscribe({
    next: () => { this.saved.emit(); },
    error: () => { /* status nie zmieniony, ale disposition zapisana */ }
  });
```

**✅ NAPRAWIONE (2026-03-20) — [contact.service.ts:6–18] `ContactResponse` jako interfejs zagnieżdżony w pliku serwisu — naruszenie separacji warstw**

`ContactResponse` jest zdefiniowany w pliku `contact.service.ts` zamiast w osobnym pliku modelu. Przy każdym imporcie `ContactResponse` w innych plikach importuje się razem z `ContactService`. W miarę rozrostu serwisu stanie się to źródłem cyklicznych zależności.

**Sugestia:** Przenieść `ContactResponse` i `SetDispositionRequest` do `models/contact.model.ts` (analog do istniejącego `disposition.model.ts`).

---

### Sugestie (nice-to-have)

**✅ NAPRAWIONE (2026-03-20) — [disposition-panel.component.html:39] `$any($event.target).value` zamiast typowanego handlera**

```html
(change)="onCodeChange($any($event.target).value)"
```

`$any()` wyłącza typowanie w szablonie. Lepsze podejście to rzutowanie w handlerze:
```typescript
protected onCodeChange(event: Event): void {
  this.selectedCode.set((event.target as HTMLSelectElement).value);
}
```

**✅ NAPRAWIONE (2026-03-20) — [disposition-panel.component.html:41] `aria-invalid` nie zmienia wizualnego stylu pola**

Selektor CSS `&[aria-invalid='true']` w SCSS ma `border-color: #bdbdbd` — identyczny z neutralnym stanem pola. Atrybut jest ustawiony poprawnie, ale nie daje użytkownikowi żadnego wizualnego sygnału błędu.

**Sugestia:** Zmienić na `border-color: #c62828` (czerwony, spójny z `.form-field__hint`).

**[disposition-panel.component.ts:41] `DISPOSITION_CODES` jako stała — brak wsparcia dla konfiguracji per-tenant**

Lista kodów dyspozycji jest hardcoded w bundlu. Różne tenantów mogą mieć różne kody.

**Sugestia (długoterminowa):** Pobrać kody z `GET /api/disposition-codes` przy inicjalizacji, z fallbackiem na DISPOSITION_CODES jako wartości domyślne.

---

## Review: FE-019 (Customer Detail) — 2026-03-21

### Pliki: `customer-detail.component.ts`, `customer-detail.component.html`, `customer-detail.component.scss`, `customer.service.ts`, `supervisor.routes.ts`

---

### Bugs / Critical Issues

**[customer-detail.component.ts:102–133] `loadContacts()` — bare subscribe bez `takeUntilDestroyed`**

`loadContacts()` jest publiczną metodą (wywoływaną też z paginacji), a jej pipe NIE zawiera `takeUntilDestroyed`. Dodano go tylko do łańcucha w `ngOnInit` (linia 115 — wewnątrz `loadContacts`, ale nie do wewnętrznego substrumienia na paginate calls). Sprawdzenie: pipe w `loadContacts()` ma `takeUntilDestroyed(this.destroyRef)` na linii 115. Jest to poprawne dla wywołania z `ngOnInit` przez switchMap, ale `loadContacts()` jest wywoływana bezpośrednio z `onContactsPrevPage()` (l. 138) i `onContactsNextPage()` (l. 143). Te bezpośrednie wywołania tworzą nowe subskrypcje z `takeUntilDestroyed` powiązanym z `destroyRef` — to zachowanie jest poprawne. Uwaga: jeśli komponent zostanie zniszczony **podczas trwającego** żądania HTTP inicjowanego przez przycisk paginacji, `takeUntilDestroyed` poprawnie przerwie strumień. Brak krytycznego błędu, ale warto dodać komentarz dokumentujący to zachowanie.

**[customer-detail.component.ts:54] `c.phone[0]` — brak guard na pustą tablicę**

```typescript
return full || c.phone[0] || c.email[0] || c.customerId;
```

`c.phone` i `c.email` są typowane jako `string[]`. Gdy obie tablice są puste i brak imienia/nazwiska, wynik to `c.customerId`. Samo w sobie poprawne. Jednak sprawdzenie `c.phone[0]` zwraca `undefined` gdy tablica jest pusta — w TypeScript `undefined` jest falsy, więc łańcuch działa. Brak rzeczywistego buga, ale kod jest mylący: sprawdzenie `c.phone.length > 0` byłoby bardziej czytelne i intencjonalne.

**[customer-detail.component.ts:125–132] `finalize` ustawia stan `'loaded'` nawet przy błędzie sieciowym**

```typescript
catchError(() => {
  this.notifications.error('...');
  return of({ content: [], totalElements: 0, ... });
}),
finalize(() => this.contactsLoadState.set('loaded')),
```

`catchError` zwraca `of(...)` — strumień kontynuuje normalnie, więc `finalize` wywoła `set('loaded')`. To jest zamierzone i poprawne. Brak buga. Pozytywna obserwacja: `contactsLoadState` nigdy nie pozostaje w stanie `'loading'` po błędzie.

Jednak uwaga: `contactsLoadState` nie ma stanu `'error'` analogicznego do `loadState`. W przypadku błędu HTTP użytkownik widzi toast i pustą tabelę bez informacji o błędzie — nie może odróżnić "brak wyników" od "błąd ładowania". Rozważ dodanie stanu `'error'` lub wyświetlenie osobnej informacji w sekcji historii kontaktów.

---

### Security Concerns

**[customer.service.ts:51] `getCustomerContacts` — brak max size guard**

```typescript
const httpParams = new HttpParams()
  .set('customerId', params.customerId)
  .set('page', params.page.toString())
  .set('size', params.size.toString());
```

`size` jest przekazywany bezpośrednio z parametrów bez limitowania. `CustomerDetailComponent` używa stałej `contactsPageSize = 10`, więc w aktualnym użyciu jest to bezpieczne. Jednak serwis jest `providedIn: 'root'` — każdy inny komponent mógłby wywołać `getCustomerContacts` z `size: 10000`. Warto dodać guard `Math.min(params.size, 100)` analogicznie do innych serwisów w projekcie.

---

### Architecture / Pattern Violations

**[supervisor.routes.ts:54–60] Brak guard `RoleGuard` na route `customers/:id`**

Trasa `customers/:id` nie deklaruje `data.roles` i nie ma `canActivate: [RoleGuard]`. Route `customers` (lista) — ta sama sytuacja. Oba routy dziedziczą ochronę z child routing, ale brak explicitnej deklaracji sprawia, że jest to niespójne z innymi routami w projekcie i utrudnia review bezpieczeństwa. Porównaj z routami w `admin` i `agent`, które explicite deklarują dozwolone role.

Sugestia:
```typescript
{
  path: 'customers/:id',
  data: { breadcrumb: 'Profil klienta', roles: ['SUPERVISOR', 'ADMIN'] },
  canActivate: [RoleGuard],
  loadComponent: ...
}
```

**[customer-detail.component.ts:17–18] Import `ContactResponse` z modułu agenta — naruszenie granicy warstw**

```typescript
import { ContactResponse } from '../../../../features/agent/models/contact.model';
```

`CustomerDetailComponent` jest komponentem supervisora, a importuje model z pakietu agenta. Tworzy to zależność między dwoma oddzielnymi obszarami funkcjonalnymi. `ContactResponse` jest modelem domenowym (historią kontaktów) — powinien być w wspólnym katalogu (`shared/models/` lub `core/models/contact.model.ts`), nie w `features/agent/`. Referencja do `features/agent/models` z modułu `features/supervisor` jest architektonicznie nieprawidłowa.

**[customer.service.ts:4] Import `environment` — bezpośredni dostęp do zmiennych środowiskowych w serwisie**

```typescript
import { environment } from '../../../../../../environments/environment';
```

Wzorzec jest spójny z pozostałymi serwisami w projekcie, więc nie jest nową regresją. Pozostaje jako otwarta uwaga z poprzednich CR — lepszym rozwiązaniem byłby `InjectionToken<string>` dla base URL API.

---

### Improvements & Suggestions

**[customer-detail.component.ts:243] `[title]` na przepełnionych notatkach — XSS-safe, ale nieprzyjazne mobilnie**

```html
<td class="contacts-table__notes" [title]="contact.notes ?? ''">
```

Tooltip (`title`) nie jest dostępny na urządzeniach dotykowych. Dla długich notatek rozważ rozwijany wiersz lub truncate z przyciskiem "Pokaż więcej" — szczególnie ważne w centrum kontaktowym gdzie notatki mogą być długie.

**[customer-detail.component.ts:158–167] `formatDuration` w klasie komponentu zamiast pipe**

`formatDuration` i `getChannelLabel`/`getStatusLabel` to funkcje prezentacyjne wywoływane w pętli `@for`. Przy zmianie danych Angular re-ewaluuje je dla każdego wiersza (OnPush łagodzi to dla niezmienionej referencji, ale przy paginacji tworzy nową tablicę). Rozważ przeniesienie do `@Pipe({ pure: true })` dla memoizacji przez Angulara.

**[customer-detail.component.ts:87] `active ? request.active() : true` — niepotrzebny operator trójkowy**

```typescript
.active(request.active() != null ? request.active() : true)
```
W `QueueService.createQueue` (analogia), ale w tym pliku warto zaznaczyć:
```typescript
.active(c.gdprConsent.marketing_consent)
```
Pole `marketing_consent` w `GdprConsent` jest `boolean | undefined`. W sekcji HTML renderowany jest badge "Nie" przy `false` **i** przy `undefined` (falsy). To jest prawdopodobnie zamierzone, ale warto byłoby jawnie sprawdzić `=== true` i `=== false`, aby nie mylić braku zgody (`undefined`) z explicite odmówioną zgodą (`false`).

**[customer-detail.component.scss:301] `.status-badge--wrap_up` — klasa CSS ze znakiem podkreślenia**

```scss
&--wrap_up {
```

Klasa CSS zawiera podkreślenie w nazwie modyfikatora (`--wrap_up`), co jest niespójne z konwencją BEM (`--wrap-up`). Klasa jest budowana dynamicznie w szablonie przez `'status-badge status-badge--' + contact.status.toLowerCase()`, co daje `wrap_up` dla statusu `WRAP_UP`. Nie jest to błąd funkcjonalny, ale CSS z podkreśleniami w nazwach klas jest niestandardowe.

**[customer-detail.component.ts:44–46] Kontekst `customerId` w sygnale — niepotrzebne powielenie stanu**

`customerId` jest przechowywany jako osobny sygnał, choć można go wyciągnąć z `customer()?.customerId`. Dwa źródła prawdy dla tego samego ID: sygnał `customerId` i `customer().customerId`. Rozbieżność jest niemożliwa w praktyce (ustawiają się razem), ale jest to niepotrzebna złożoność. Rozważ zastąpienie przez `computed(() => this.customer()?.customerId ?? '')`.

---

### Positive Observations

- **`OnPush` + `DestroyRef` + `takeUntilDestroyed`** — wzorzec zarządzania lifecycle wdrożony prawidłowo. `ngOnInit` z `switchMap` na `paramMap` automatycznie anuluje poprzednie żądania przy zmianie parametru trasy.
- **Stany ładowania** — cztery stany `LoadState` z dedykowanymi skeleton UI i error states. Skeleton dla tabeli kontaktów z animacją shimmer to dobra UX.
- **Paginacja** — obliczenia `contactsFirstIndex`/`contactsLastIndex` przez `computed()`. `aria-live="polite"` na informacji o stronie — poprawna dostępność.
- **Obsługa błędów 404** — odróżnienie `not-found` od `error` z różnymi komunikatami dla użytkownika jest dobrą praktyką.
- **`trackByContactId`** — zdefiniowany i używany w `@for`. Nie generuje ostrzeżeń.
- **ARIA w tabeli** — `scope="col"`, `role="region"` na wrapper, `aria-label` na paginacji, `aria-current="page"` na numerze strony. Solidna implementacja dostępności.
- **`formatDuration` obsługuje ujemny diff** — `if (diffSeconds < 0) return '—'` chroni przed niepoprawnymi danymi (endedAt przed startedAt).

### Summary

Solidny, produkcyjny komponent. Wzorce Angular (OnPush, signals, takeUntilDestroyed, computed) zastosowane konsekwentnie. Główne uwagi to: brak explicitnego `RoleGuard` na nowych trasach, architektoniczne naruszenie importu z `features/agent`, brak stanu `'error'` dla historii kontaktów i brak max-size guard w serwisie. Żaden problem nie jest blokujący release, ale naruszenie granicy modułów agenta/supervisora powinno być naprawione przed rozrostem kodu.

**Ocena: 4/5** — dobre wykonanie z kilkoma architektonicznymi usterkami do poprawy.

---

## Nowe uwagi – FE-011 (Panel profilu klienta)

### Krytyczne

**[customer-panel.component.ts:50–53] Brak zarządzania subskrypcją `lookupByPhone` — memory leak i aktualizacja po destroy**

Oryginalna implementacja:
```typescript
this.lookupService.lookupByPhone(phone).subscribe((result) => {
  this.profile.set(result);
  this.state.set(result ? 'known' : 'unknown');
});
```

Subskrypcja nie była w żaden sposób zarządzana: nie przez `takeUntilDestroyed`, nie przez ręczne przechowywanie i unsubscribe. Konsekwencje:
1. Jeśli użytkownik przeszedł między zakładkami (zmiana `cli`) zanim HTTP wrócił, obydwa żądania były w locie jednocześnie. Które zakończy się pierwsze, decydowało o stanie `profile` — klasyczny race condition; wyświetlany profil mógł nie odpowiadać aktualnemu numerowi.
2. Po zniszczeniu komponentu (zamknięcie kontaktu) odpowiedź mogła wciąż aktualizować sygnały na zniszczonym obiekcie.

**Naprawione w tej sesji:** Dodano `DestroyRef`, import `Subscription`, pole `lookupSub: Subscription | null`, anulowanie poprzedniego żądania przy każdej zmianie CLI oraz `takeUntilDestroyed` dla ochrony po destroy.

---

### Ważne

**✅ NAPRAWIONE (2026-03-20) — [customer-panel.component.ts:99–101] Nawigacja agenta do `/supervisor/customers` — naruszenie Role Guard**

```typescript
protected navigateToFullProfile(): void {
  const p = this.profile();
  if (p) {
    this.router.navigate(['/supervisor/customers', p.id]);
  }
}
```

`CustomerPanelComponent` jest montowany w `AgentDesktopComponent` — ekranie agenta. Agent (rola AGENT) nie ma dostępu do ścieżek `/supervisor/**` — są chronione przez `RoleGuard` z `data.roles: ['SUPERVISOR', 'ADMIN']`. Kliknięcie "Zobacz pełny profil" skończy się przekierowaniem do `/forbidden`.

Komponent nie sprawdza roli przed wyświetleniem przycisku — każdy agent zobaczy przycisk, który zawsze kończy się błędem 403.

**Sugestia:** Wstrzyknąć `AuthService` i owinąć przycisk w `@if`:
```html
@if (authService.currentRole() === 'SUPERVISOR' || authService.currentRole() === 'ADMIN') {
  <button ...>Zobacz pełny profil</button>
}
```
Lub: jeśli funkcja ma być dostępna dla agentów, dodać dedykowaną trasę agenta `/agent/customers/:id` z odpowiednim widokiem tylko do odczytu.

**✅ NAPRAWIONE (2026-03-20) — [customer-panel.component.ts:50] Brak obsługi błędu HTTP w `ngOnChanges` — błędy 5xx są połykane bez informacji dla agenta**

`CustomerLookupService.lookupByPhone()` obsługuje 404 (zwraca `null`) i loguje toast dla 5xx, ale zwraca `of(null)` dla wszystkich błędów. `CustomerPanelComponent` nie rozróżnia między "klient nie znaleziony" (404) a "błąd serwera" (5xx) — w obu przypadkach wyświetla stan `unknown`. Agent może myśleć, że klient nie istnieje, gdy w rzeczywistości backend jest niedostępny.

**Sugestia:** Dodać do modelu stan `'error'` i obsługiwać go osobno w szablonie, lub zmienić `lookupByPhone` by rzucał błąd zamiast zwracać `null` dla 5xx, a panel niech pokaże stan `'error'` z ikoną błędu.

---

### Sugestie

**[customer-panel.component.ts — brak] Brak `evict()` po `navigateToCreateProfile()`**

Gdy agent nawiguje do tworzenia profilu i wróci do zakładki agenta, panel nadal wyświetla stan `unknown` (z cache). Cache nie zostanie odświeżony dopóki TTL 5 minut nie wygaśnie. Nowy profil pojawi się z opóźnieniem.

**Sugestia:** Po sukcesie tworzenia profilu (w komponencie formularza klienta) wywołać `CustomerLookupService.evict(phone)`. Ewentualnie komponent mógłby nasłuchiwać eventu routera na powrót i wymuszać refresh.

**[customer-panel.component.html:69] `profile()!.firstName.charAt(0)` — nie-null assertion potencjalnie ryzykowna**

Wzorzec jest w bloku `@if (state() === 'known' && profile())` więc `profile()` nie jest `null` w tym momencie. Jednak TypeScript nie zawęża tutaj typu przez warunki `@if` w szablonie — stąd konieczność `!`. Jest to akceptowalne, ale warto to skomentować lub użyć `profile()?.firstName.charAt(0) ?? '?'` dla defensywności.

**[customer-lookup.service.ts — brak czyszczenia cache przy zmianie tenanta/wylogowaniu]**

`CustomerLookupService` jest `providedIn: 'root'` z Map-ową cache w pamięci. Przy wylogowaniu się agenta X i zalogowaniu agenta Y w tej samej przeglądarce (ten sam Angular DI), cache będzie zawierać dane z poprzedniej sesji. Jeśli agent Y obsługuje ten sam numer, zobaczy profil natychmiast z cache — bez weryfikacji aktualności danych.

**Sugestia:** Wywołać `this.cache.clear()` w `AuthService.logout()` lub nasłuchiwać na zdarzenie wylogowania w serwisie.

---

## Naprawione w trakcie review

| Sesja | Plik | Zmiana |
|-------|------|--------|
| CR (senior-reviewer) | `disposition-panel.component.ts` | Dodano `implements OnDestroy` i `ngOnDestroy(): void { this.stopAcwTimer(); }` — eliminuje memory leak setInterval |
| CR (senior-reviewer) | `customer-panel.component.ts` | Dodano `DestroyRef`, `Subscription`, pole `lookupSub`, anulowanie poprzedniego żądania przy zmianie CLI, `takeUntilDestroyed` — eliminuje race condition i memory leak |
| CR (senior-reviewer) | `disposition-panel.component.ts` | Poprawiono polskie znaki w komunikacie: "Nie udało się zapisać dyspozycji. Spróbuj ponownie." |
| CR (senior-reviewer) | `disposition-panel.component.ts` | Poprawiono: "Dyspozycja zapisana. Status zmieniony na Dostępny." |
| CR (senior-reviewer) | `disposition-panel.component.html` | Poprawiono polskie znaki w opcji select: "-- Wybierz dyspozycję --" oraz w hincie błędu |
| CR (senior-reviewer) | `disposition.model.ts` | Poprawiono polskie znaki we wszystkich etykietach: "Sprzedaż", "Błędny numer", "Zgłoszenie techniczne" |
| CR (senior-reviewer) | `agent-desktop.component.ts` | Poprawiono polskie znaki w komunikatach limitów zakładek |
| CR (senior-reviewer) | `agent-status.service.ts` | Poprawiono: "Nie udało się zmienić statusu. Spróbuj ponownie." |
| CR (senior-reviewer) | `customer-lookup.service.ts` | Poprawiono: "Nie udało się pobrać danych klienta." |
| Poprawki (angular-fe) | `disposition-panel.component.html/ts` | `<dialog open>` → `showModal()` z `viewChild` — natywna pułapka fokusa, WCAG AA |
| Poprawki (angular-fe) | `disposition-panel.component.ts` | `catchError` przeniesiony przed `takeUntilDestroyed` — timer ACW wznawia się po błędzie |
| Poprawki (angular-fe) | `agent-status.service.ts` + `disposition-panel.component.ts` | `changeStatus()` zwraca `Observable<void>`; `saved.emit()` dopiero po potwierdzeniu z serwera |
| Poprawki (angular-fe) | `models/contact.model.ts` (nowy) | `ContactResponse` i `SetDispositionRequest` przeniesione z `contact.service.ts` do osobnego pliku modelu |
| Poprawki (angular-fe) | `customer-panel.component.html/ts` | Przycisk "Zobacz pełny profil" ukryty dla roli AGENT (`@if` + `AuthService`) |
| Poprawki (angular-fe) | `customer-panel.component.ts/html` + `customer-lookup.service.ts` | Stan `'error'` dla błędów 5xx — rozróżnienie 404 vs błąd serwera |
| Poprawki (angular-fe) | `disposition-panel.component.html/ts` | Usunięto `$any($event.target)` — typowany handler `(event.target as HTMLSelectElement).value` |
| Poprawki (angular-fe) | `disposition-panel.component.scss` | `aria-invalid` kolor `#c62828` (czerwony) — wizualny sygnał błędu |

---

## Pozytywne aspekty

1. **`DispositionPanelComponent` — prawidłowy double-submit guard.** `canSave = computed(() => selectedCode().length > 0 && !isSaving())` i `[disabled]="!canSave()"` razem zapobiegają wielokrotnym submitom. Wzorzec `isSaving` poprawnie zresetowany zarówno w gałęzi sukcesu jak i błędu.

2. **ACW timer zaimplementowany przez `setInterval` + `ReturnType<typeof setInterval>` — poprawny typ.** Użycie `ReturnType<typeof setInterval>` zamiast `number` jest przenośne między środowiskami Node/browser.

3. **`ContactTabStore` — czysta architektura signal store.** Cały stan zmutowany wyłącznie przez jawne metody (`openTab`, `closeTab`, `markAsWrapping`). Limity zakładek weryfikowane przez `checkLimits()` przed każdą operacją. Brak mutacji bezpośrednich z zewnątrz.

4. **`softphoneEndedEffect` poprawnie obsługuje przejście ENDED → WRAPPING.** Effect jest zarejestrowany jako pole klasy (nie w konstruktorze, nie w `ngOnInit`), co jest preferowanym wzorcem Angular 21. Warunek `t.status !== 'WRAPPING'` zapobiega wielokrotnemu przejściu tej samej zakładki.

5. **`CustomerLookupService` — in-memory cache z TTL 5 minut i metodą `evict()`.** Cache poprawnie obsługuje `null` (nieznany numer), 5-minutowy TTL, trimowanie whitespace z CLI. Metoda `evict()` umożliwia odświeżenie po akcjach CUD na kliencie.

6. **`customer-lookup.service.spec.ts` — solidny zestaw testów.** 8 przypadków pokrywających: sukces, 404, cache hit, cache null, TTL wygaśnięcie, evict, pusty CLI, trimowanie. Testy używają `HttpTestingController` z `provideHttpClientTesting()` (poprawny wzorzec Angular 18+, bez Jasmine/Karma). To pierwszy plik testowy z prawdziwą wartością w projekcie.

7. **`DispositionPanelComponent` — poprawne ARIA na timerze ACW.** `aria-live="polite" aria-atomic="true"` na kontenerze timera i `[attr.aria-label]="'Czas po kontakcie: ' + formattedAcwTime()"` na samym timerze — screen reader ogłosi zmianę co każdą sekundę bez przerywania aktywnego odczytu.

8. **`AgentDesktopComponent` — `ngOnDestroy` rozłącza WebSocket.** `this.ws.disconnect()` wywoływane przy destroy komponentu zapobiega wiszącym połączeniom STOMP po opuszczeniu strony agenta.

9. **Obsługa błędów w `save()` poprawnie wznawia timer.** Po błędzie HTTP `startAcwTimer()` jest wywoływany ponownie — agent widzi aktualny czas ACW i może ponowić zapis bez utraty kontekstu.

---

## Podsumowanie

**FE-017 (Disposition Panel): ~~3.5/5~~ → 4.5/5** (po poprawkach 2026-03-20)
Solidna implementacja z dobrym UX. Wszystkie krytyczne i ważne problemy naprawione: memory leak timera, kolejność operatorów, `showModal()`, fire-and-forget status, separacja modeli. Otwarta jedynie sugestia długoterminowa (kody per-tenant z API).

**FE-011 (Panel profilu klienta): ~~3.5/5~~ → 4.5/5** (po poprawkach 2026-03-20)
Poprawna architektura stanu, solidny cache z TTL, dobra jakość testów. Wszystkie ważne problemy naprawione: race condition subskrypcji, Role Guard dla przycisku, stan `'error'` dla 5xx. Otwarte jedynie sugestie nice-to-have (evict po tworzeniu profilu, czyszczenie cache przy wylogowaniu).

---

## Review: FE-024 (Panel konfiguracji kolejek) — 2026-03-21

### Pliki: `queue.model.ts`, `queue.service.ts`, `queue-list.component.ts`, `queue-list.component.html`, `queue-form.component.ts`, `queue-form.component.html`, `queue-delete-modal.component.ts`, `supervisor.routes.ts`

---

### Bugs / Critical Issues

**[queue-list.component.ts:77] `takeUntilDestroyed` w metodzie `loadQueues()` — subskrypcja tworzona poza kontekstem injection**

`loadQueues()` jest metodą publiczną wywoływaną z `ngOnInit`, `onFormSaved()`, `onDeleteConfirmed()`, `onNextPage()`, `onPrevPage()` i `toggleActive()`. Każde wywołanie tworzy nową subskrypcję z `takeUntilDestroyed(this.destroyRef)`. Angular wymaga, aby `takeUntilDestroyed` był wywoływany w kontekście injection (konstruktor lub pole klasy). Wywołanie wewnątrz metody instancji działa poprawnie **wyłącznie gdy** `DestroyRef` jest wstrzyknięty przez `inject()` w polu klasy — co ma tutaj miejsce. Technicznie działa, ale jest wzorcem ryzykownym: jeśli `loadQueues()` zostałaby przeniesiona do serwisu lub wywołana przed gotowością DI, rzuci `NG0203`. Dodatkowo, gdy użytkownik szybko przewija strony (wiele wywołań `loadQueues()` z debounce 0), wiele równoległych żądań HTTP będzie aktywnych jednocześnie, gdyż brak operatora `switchMap` czy `exhaustMap` — każde nowe wywołanie tworzy nową subskrypcję, nie anulując poprzednich.

Sugestia: zamiast bezpośredniego `this.queueService.getQueues(...).pipe(takeUntilDestroyed(...)).subscribe(...)` w każdym wywołaniu — użyć `Subject<void>` z `switchMap`, analogicznie do wzorca stosowanego w `customer-detail.component.ts`.

---

**[queue-list.component.ts:148–149] `onDeleteConfirmed()` wywołuje `closeDeleteModal()` w `finalize` przed sprawdzeniem wyniku — zamknięcie modala przy błędzie może dezorientować użytkownika**

```typescript
finalize(() => {
  this.deleting.set(false);
  this.closeDeleteModal();   // zamknięcie ZAWSZE, nawet przy błędzie
}),
```

Modal zamykany jest w `finalize()` — zarówno po sukcesie jak i po błędzie. W gałęzi błędu `catchError` wyświetla toast i zwraca `of(null)`, następnie `finalize` zamyka modal. Użytkownik widzi toast z błędem, ale modal znika — nie ma możliwości ponowienia próby bez ponownego otwarcia modala. To zachowanie jest niespójne z wzorcem `queue-form.component.ts`, gdzie modal zamykany jest wyłącznie po sukcesie (`saved.emit()` wewnątrz `next`).

Sugestia: przenieść `this.closeDeleteModal()` do bloku `next` po sukcesie, a w błędzie pozostawić modal otwarty z widocznym komunikatem.

---

### Security Concerns

**[supervisor.routes.ts:29–35] Brak `canActivate: [roleGuard]` na trasie `/queues` — dostęp dla wszystkich zalogowanych użytkowników**

```typescript
{
  path: 'queues',
  data: { breadcrumb: 'Kolejki' },
  loadComponent: () => import('./pages/queues/queue-list/queue-list.component')...
},
```

Trasa `queues` nie ma `canActivate: [roleGuard]` z deklaracją `data.roles`. Porównaj: trasa `customers/:id` (linia 55) explicite deklaruje `data: { roles: ['SUPERVISOR', 'ADMIN'] }` i `canActivate: [roleGuard]`. Bez `roleGuard` każdy zalogowany użytkownik (w tym AGENT) może przejść bezpośrednio pod adres `/supervisor/queues` — co jest chronione jedynie przez ochronę backendu (SUPERVISOR/ADMIN w kontrolerze), ale po stronie UI AGENT będzie widzieć panel zarządzania kolejkami i otrzymywać błędy HTTP 403 przy każdej akcji, zamiast być zredirektowanym do `/forbidden`.

Sugestia:
```typescript
{
  path: 'queues',
  data: { breadcrumb: 'Kolejki', roles: ['SUPERVISOR', 'ADMIN'] },
  canActivate: [roleGuard],
  loadComponent: () => import('./pages/queues/queue-list/queue-list.component')...
},
```

---

**[queue.service.ts:6] Import `PagedResponse` z `models/user.model` — naruszenie granicy modułów**

```typescript
import { PagedResponse } from '../models/user.model';
```

`PagedResponse` jest typem generycznym, który nie należy do modelu użytkownika — jest odpowiedzią paginacji wspólną dla całego projektu. Import z `user.model` tworzy nielogiczną zależność: `QueueService` importuje typ ze sceny `user`. Jeśli `user.model.ts` zostałby zrefaktorowany lub przeniesiony, `queue.service.ts` przestałby się kompilować.

Analogiczny problem został wcześniej zidentyfikowany dla `ContactResponse` w CR FE-019 (naruszenie granicy między `features/agent` a `features/supervisor`).

Sugestia: przenieść `PagedResponse<T>` do `core/models/paged-response.model.ts` i importować stamtąd. Wszystkie serwisy w projekcie powinny używać tej samej lokalizacji.

---

### Architecture / Pattern Violations

**[queue-form.component.ts:129] `setTimeout(() => this.showSkillDropdown.set(false), 150)` w `onSkillInputBlur` — niebezpieczny hack, ryzyko przy szybkim destroy**

```typescript
onSkillInputBlur(): void {
  setTimeout(() => this.showSkillDropdown.set(false), 150);
}
```

`setTimeout` z opóźnieniem 150ms jest klasycznym hackiem pozwalającym na przechwycenie kliknięcia w dropdown przed jego ukryciem. Problem: jeśli komponent zostanie zniszczony w ciągu tych 150ms (np. nagłe zamknięcie modala), callback nadal się wykona i spróbuje wywołać `this.showSkillDropdown.set(false)` na zniszczonym komponencie. W Angular 21 z sygnałami powoduje to ostrzeżenie `ExpressionChangedAfterItHasBeenCheckedError` lub błąd w trybie ścisłym.

Sugestia: przechować referencję `private blurTimer: ReturnType<typeof setTimeout> | null = null` i wyczyścić ją w `ngOnDestroy()`. Ewentualnie zastąpić `setTimeout` przez obserwowanie `focusout` z `relatedTarget` — sprawdzenie czy fokus przeszedł poza kontener skill.

---

**[queue-form.component.html:5] Obsługa kliknięcia na dialog backdrop przez porównanie referencji w szablonie — niebezpieczny wzorzec**

```html
(click)="$event.target === dialogEl ? onCancel() : null"
```

`dialogEl` jest zmienną szablonową odnoszącą się do elementu `<dialog>`. Porównanie `$event.target === dialogEl` zakłada, że kliknięcie na backdrop trafi bezpośrednio na element `<dialog>` (nie na dziecko). Jest to poprawne dla natywnego `<dialog>` i kliknięcia w obszar backdrop — przeglądarka dostarcza click event z `target === dialog`. Jednak `dialogEl` w szablonie to zmienna blokowa, a nie bezpośrednie odwołanie do `nativeElement`. W Angular `#dialogEl` w szablonie jest referencją do `ElementRef`, natomiast `$event.target` to `HTMLElement`. To porównanie `HTMLElement === ElementRef` zawsze zwróci `false`.

Jest to błąd logiczny — zamknięcie kliknięciem w backdrop nigdy nie zadziała. Ten sam wzorzec występuje w `queue-delete-modal.component.html` (linia 6) i `queue-form.component.html` (linia 5).

Sugestia: porównywać `$event.target === $event.currentTarget` (kliknięcie bezpośrednio na dialog, nie na dziecko):
```html
(click)="$event.target === $event.currentTarget ? onCancel() : null"
```
Lub wyciągnąć logikę do handlera w komponencie TypeScript.

---

**[queue-form.component.ts:87–107] Brak obsługi błędu w `loadOptions()` — `loadingOptions` pozostaje `true` przy błędzie obu żądań**

```typescript
forkJoin({
  strategies: this.queueService.getRoutingStrategies().pipe(catchError(() => of<string[]>([]))),
  skills: this.userService.getSkills().pipe(catchError(() => of<string[]>([]))),
})
  .pipe(takeUntilDestroyed(this.destroyRef))
  .subscribe(({ strategies, skills }) => {
    this.routingStrategies.set(strategies);
    this.availableSkills.set(skills);
    this.loadingOptions.set(false);   // ustawiane tylko w .subscribe next
```

Gdy oba `catchError` zwracają `of([])`, `forkJoin` nadal wyemituje wartość i `loadingOptions.set(false)` zostanie wywołane. Scenariusz problematyczny: gdy serwis sieciowy rzuci błąd, który nie zostanie przechwycony przez `catchError` wewnątrz `forkJoin` (np. błąd parsowania JSON przed HTTP), cały `forkJoin` zakończy się błędem, a `loadingOptions` pozostanie `true` — formularz będzie wyglądał jak stale wczytywany. Brak `finalize(() => this.loadingOptions.set(false))` na zewnętrznym pipe.

Sugestia: dodać `finalize(() => this.loadingOptions.set(false))` po `takeUntilDestroyed`:
```typescript
.pipe(
  takeUntilDestroyed(this.destroyRef),
  finalize(() => this.loadingOptions.set(false))
)
```

---

### Improvements & Suggestions

**[queue.model.ts:13–17] `description` brak w `CreateQueueRequest` — pole modelu `Queue` niedostępne przy tworzeniu**

```typescript
export interface Queue {
  description?: string;   // pole istnieje w modelu
}

export interface CreateQueueRequest {
  name: string;
  routingStrategy: string;
  requiredSkills?: string[];
  // brak description
}
```

`Queue` ma opcjonalne pole `description`, ale `CreateQueueRequest` go nie zawiera — użytkownik nie może ustawić opisu przy tworzeniu kolejki, tylko przy edycji (gdy `UpdateQueueRequest` zawiera `name?`). Brak `description` również w `UpdateQueueRequest`. Jeśli opis jest planowany, obie DTOs powinny go zawierać. Jeśli nie jest używany, pole powinno zostać usunięte z `Queue`.

**[queue-list.component.ts:193–194] `firstItemIndex` i `lastItemIndex` jako pola klasy przypisane do funkcji strzałkowych — niestandardowy wzorzec**

```typescript
readonly firstItemIndex = (): number => this.currentPage() * this.pageSize + 1;
readonly lastItemIndex = (): number => Math.min(...);
```

Pola przypisane do funkcji strzałkowych są wykonywane przy każdym wywołaniu bez memoizacji (inaczej niż `computed()`). Wzorzec mylący: wyglądają jak sygnały `signal()` przez `readonly`, ale są zwykłymi funkcjami. Warto zastąpić przez `computed()`:
```typescript
readonly firstItemIndex = computed(() => this.currentPage() * this.pageSize + 1);
readonly lastItemIndex = computed(() => Math.min(...));
```

**[queue-form.component.ts:75–77] Zbędna gałąź `if (!this.isEditMode())` dla `isActive`**

```typescript
if (!this.isEditMode()) {
  this.form.get('isActive')?.setValue(true);
}
```

`isActive` jest inicjalizowane jako `[true]` w `FormGroup` (linia 59). Warunek jest martwy kodem — nie zmienia stanu, który był już ustawiony przy tworzeniu formy. Można go usunąć.

**[queue-list.component.html:67] `aria-live="polite"` na elemencie `<table>` — nieprawidłowe użycie ARIA**

```html
<table class="queue-table" aria-live="polite">
```

`aria-live` na `<table>` może powodować nieoczekiwane zachowanie screen readerów, które mogą ogłaszać całą zawartość tabeli przy każdej zmianie. `aria-live` powinno być umieszczone na kontenerze wyświetlającym krótkie komunikaty statusu, nie na tabeli danych. Tabela jest renderowana jako całość po załadowaniu (`@if (!loading())`), więc ogłoszenie przez `aria-live` na tablicy spowoduje przeczytanie wszystkich wierszy naraz.

Sugestia: usunąć `aria-live` z `<table>` i przenieść na informację o wynikach (np. `Wyświetlanie X–Y z Z kolejek`), które już ma poprawny `aria-live="polite"` na pagination info.

**[queue-delete-modal.component.html:23] `autofocus` na przycisku "Anuluj" — dostępność**

```html
<button class="btn btn-cancel" type="button" (click)="onCancel()" autofocus>Anuluj</button>
```

`autofocus` na "Anuluj" zamiast na "Usuń" jest dobrą praktyką bezpieczeństwa (zapobiega przypadkowemu usunięciu przez Enter). Jednak w kontekście destruktywnej operacji WCAG zaleca, aby domyślny fokus był na akcji mniej destruktywnej — co tutaj jest spełnione. Pozytywna obserwacja, warto odnotować jako świadomy wybór.

---

### Positive Observations

- **`OnPush` i sygnały konsekwentnie zastosowane** w `QueueListComponent`, `QueueFormComponent` i `QueueDeleteModalComponent`. `signal()` i `computed()` (w `filteredSkills`) zamiast `BehaviorSubject`.
- **`takeUntilDestroyed(this.destroyRef)` we wszystkich subskrypcjach** — brak niezarządzanych subskrypcji. `DestroyRef` wstrzyknięty przez `inject()`, co jest poprawnym wzorcem Angular 21.
- **`forkJoin` do równoległego ładowania opcji** (`routingStrategies` + `skills`) zamiast sekwencyjnych wywołań — dobra praktyka wydajnościowa.
- **`showModal()` przez `ngAfterViewInit`** — oba modale (`QueueFormComponent`, `QueueDeleteModalComponent`) poprawnie używają `showModal()` z `viewChild`, aktywując natywną pułapkę fokusa. Wzorzec naprawiony w poprzednich CR jest tutaj zastosowany od razu.
- **Escape key przez `(document:keydown.escape)` w `host`** — zamiast ręcznego `document.addEventListener` (stary problem z user-form). Nowy kod nie powtarza błędu z poprzednich sesji.
- **`trackByQueueId` zdefiniowany i użyty** w `@for (queue of queues(); track queue.id)` — poprawna optymalizacja renderowania listy.
- **Skeleton loading z `aria-busy="true"`** i empty state z kontekstowym przyciskiem CTA — dobry UX.
- **ARIA na combobox skills** — `role="combobox"`, `aria-autocomplete="list"`, `aria-expanded`, `aria-controls` — poprawna implementacja wzorca dostępności dla pola z podpowiedziami.
- **`routingStrategy` walidowany przez formularz** — `Validators.required` i select z opcją disabled `value=""` zapewniają, że użytkownik musi wybrać strategię.
- **Lazy loading trasy `queues`** — komponent ładowany przez `loadComponent: () => import(...)` — spójne z innymi trasami supervisora.

---

### Summary

Panel kolejek jest solidną implementacją z dobrym wzorcem sygnałów i właściwym użyciem `showModal()`. Jeden błąd logiczny jest krytyczny: porównanie `$event.target === dialogEl` w szablonie (typ `HTMLElement` vs `ElementRef`) sprawia, że zamknięcie modala kliknięciem w backdrop nigdy nie działa. Brakujący `roleGuard` na trasie `queues` to luka bezpieczeństwa po stronie UI. Problem z wieloma równoległymi żądaniami HTTP (`loadQueues` bez `switchMap`) może powodować niespójność stanu przy szybkiej paginacji. Pozostałe uwagi to ulepszenia jakości i dostępności.

**Ocena: 3.5/5** — poprawny kod z jednym błędem logicznym (backdrop click), brakującym guard bezpieczeństwa i kilkoma wzorcami do dopracowania przed release.

## Review: queue-form.component.ts, queue-form.component.html, queue.model.ts — 2026-03-26

### Bugs / Critical Issues

_None identified._

### Security Concerns

_None identified._

### Architecture / Pattern Violations

_None identified._

### Improvements & Suggestions

**[queue-form.component.ts:74] `emailAddress` inicjalizowany jako `''` w trybie edycji zamiast `null` — niespójna semantyka z modelem**

```typescript
emailAddress: editQueue.emailAddress ?? '',
```

Gdy `editQueue.emailAddress` jest `null` (kolejka bez adresu email), formularz inicjalizuje pole jako pusty string `''`. Po edycji kolejki bez zmiany emailAddress, `onSubmit()` wyśle `emailAddress: null` (linia 200: `raw.emailAddress?.trim() || null`). Wynik poprawny. Jednak jeśli użytkownik otworzy formularz, nie zmieni nic i kliknie Zapisz — formularz wyśle `null` zamiast `undefined`. Zależy od implementacji backendu (PATCH), czy `null` jest rozumiane jako "wyczyść pole" vs "nie zmieniaj". Warto ujednolicić inicjalizację do `null`:
```typescript
emailAddress: editQueue.emailAddress ?? null,
```
Co wymaga zmiany inicjalizacji FormControl z `['', [...]]` na `[null, [...]]`.

**[queue-form.component.ts:62] `Validators.email` Angular nie obsługuje poprawnie adresów RFC 5322 z display name**

```typescript
emailAddress: ['', [Validators.email, Validators.maxLength(255)]],
```

`Validators.email` Angular stosuje uproszczoną walidację (sprawdza obecność `@` i strukturę domeny). Nie obsługuje jednak formatu `"Name <email@domain.com>"`. Jeśli użytkownik wklei adres w formacie z display name (co jest powszechne przy kopiowaniu z klientów email), Angular oznaczy pole jako invalid przez `Validators.email`. Jest to właściwe zachowanie — baza danych powinna przechowywać czysty adres email, nie RFC 5322 encoded. Warto jednak dodać hint w szablonie informujący, że format powinien być `email@domena.pl` (bez display name). Aktualny placeholder `"np. support@firma.pl"` jest dobrym startem, ale można dodać instrukcję do `form-hint`.

**[queue-form.component.ts:80–83] Zbędny blok `if (!this.isEditMode())` — martwy kod**

```typescript
if (!this.isEditMode()) {
  this.form.get('isActive')?.setValue(true);
}
```

`isActive` jest inicjalizowane jako `[true]` w FormGroup (linia 63). Ten blok ustawia tę samą wartość, która jest już domyślna. Można go usunąć bez żadnego efektu na zachowanie.

**[queue-form.component.html:87–88] Brak `aria-required="false"` lub dodatkowego tekstu dla screen readerów przy polu opcjonalnym**

```html
<label class="form-label" for="queue-email">
  Adres email kolejki (opcjonalnie)
</label>
```

Pole jest opisane jako "(opcjonalnie)" w etykiecie tekstowej — to dobra praktyka. Jednak screen readery nie rozróżniają wizualnie "Adres email kolejki (opcjonalnie)" od pola wymaganego. Brak `aria-required="false"` (choć wartość domyślna to `false`) i brak `aria-describedby` wskazującego na hint gdy nie ma błędu jest pominięciem. Aktualnie `aria-describedby` wskazuje na `queue-email-hint` gdy brak błędu — to jest właśnie prawidłowe i pokrywa ten przypadek. Obserwacja: wzorzec `[attr.aria-describedby]="emailAddressError ? 'queue-email-error' : 'queue-email-hint'"` zapewnia stały dostęp do opisu zarówno w stanie błędu jak i normalnym.

### Positive Observations

- **`emailAddress` poprawnie opcjonalne w obu DTO** — `CreateQueueRequest.emailAddress?: string | null` i `UpdateQueueRequest.emailAddress?: string | null` z typem union `string | null` poprawnie modeluje stan "nie podano" vs "wyczyść". 
- **`raw.emailAddress?.trim() || null`** — prosta, poprawna konwersja pustego stringa na null przed wysłaniem do API. Zapewnia, że backend nigdy nie dostanie pustego stringa zamiast null.
- **`Validators.email` + `Validators.maxLength(255)`** — walidacja klienta spójna z CHECK constraint w bazie (`email_address LIKE '%@%'` i `VARCHAR(255)`). 
- **`get emailAddressError()` z pełną obsługą stanów** — sprawdza `invalid`, `dirty` i `touched` przed wyświetleniem błędu, co zapobiega przedwczesnemu wyświetlaniu błędów przy pustym formularzu.
- **Pole email widoczne zarówno w trybie tworzenia jak i edycji** — brak warunku `@if (isEditMode())` wokół pola email, co jest prawidłowe (adres można ustawić przy obu operacjach).
- **`type="email"` na `<input>`** — przeglądarka na mobile automatycznie wyświetli klawiaturę email z `@` i `.com`.
- **Hint z opisem funkcjonalności** — "Emaile przychodzące na ten adres będą automatycznie kierowane do tej kolejki" bezpośrednio w formularzu edukuje użytkownika bez dokumentacji.

### Summary

Implementacja frontendowa jest wysokiej jakości: pole email jest poprawnie opcjonalne, walidacja działa, null/pusty string jest prawidłowo konwertowany, a ARIA jest zaimplementowane starannie. Jeden potencjalny problem z inicjalizacją `''` zamiast `null` w trybie edycji jest edge case bez realnego wpływu na działanie (bo `onSubmit` konwertuje oba na `null`). Martwy kod w bloku `if (!this.isEditMode())` powinien być usunięty dla czystości.

**Ocena: 4.5/5** — poprawna implementacja z drobnymi usprawnieniami kosmetycznymi, brak błędów krytycznych.

---

## Review: EPIC-24 Transfer połączenia — pliki frontendowe — 2026-05-15

Scope: call-session.model.ts, softphone.service.ts, softphone.component.ts/html/scss, transfer-agent-list.component.ts/html/scss, transfer-queue-list.component.ts/html/scss, i18n/pl.json, en.json, de.json.

---

## [KRYTYCZNE] Sesja zostaje w stanie TRANSFERRING po błędzie attended transfer do agenta

**Plik:** `softphone.service.ts` — metody `initiateAttendedTransferToAgent`, `initiateAttendedTransfer`

**Problem:** Wzorzec stosowany przy attended transfer:
```typescript
this.session.set({ ...s, state: 'TRANSFERRING' }); // optymistyczna zmiana przed HTTP
this.http.post(...).pipe(catchError(() => of(null))).subscribe((resp) => {
  // po błędzie: onSettled() -> isTransferring.set(false), attendedConnected.set(true)
  // sesja zostaje w TRANSFERRING, secondLegCallId === null
});
```
`catchError(() => of(null))` konwertuje błąd HTTP na null — subscribe zawsze się uruchamia. Gdy backend zwraca błąd (409, 500, 403), sesja przechodzi w `TRANSFERRING`, `attendedConnected.set(true)` jest wywołane, ale `secondLegCallId` pozostaje null. Agent widzi panel "konsultacji" bez możliwości powrotu do połączenia — jest zablokowany w stanie TRANSFERRING.

**Rekomendacja:** Obsłużyć błąd HTTP i przywrócić stan sesji do `ACTIVE`:
```typescript
this.http.post<{ secondLegCallId?: string }>(url, body)
  .pipe(
    catchError(() => {
      this.session.set({ ...s, state: 'ACTIVE', transferTarget: null });
      onSettled?.();
      return EMPTY;
    })
  )
  .subscribe((resp) => {
    if (resp?.secondLegCallId) {
      this.secondLegCallId = resp.secondLegCallId;
    }
    this.attendedConnected.set(true);
    onSettled?.();
  });
```
Ten sam problem dotyczy `initiateAttendedTransfer` (PHONE attended) i `initiateAttendedTransferToAgent`.

---

## [WAŻNE] Niezgodność typów statusu agenta między backendem a frontendem

**Plik:** `call-session.model.ts` linia 11

**Problem:** `TransferAgentItem.status` jest typowany jako:
```typescript
status: 'AVAILABLE' | 'BUSY' | 'BREAK' | 'ON_CALL';
```
Backend (`TransferAgentResponse.java`) zwraca statusy: `AVAILABLE`, `BUSY`, `AFTER_CONTACT`, `ACTIVE`, `BREAK`, `INACTIVE`. Brakuje `AFTER_CONTACT`, `ACTIVE`, `INACTIVE` na frontendzie; `ON_CALL` nie istnieje w backendzie. TypeScript nie wykryje tego w runtime — stringi zawsze zostaną przypisane, ale klasy CSS oparte na statusie nie będą miały dopasowania.

**Rekomendacja:** Zsynchronizować typ ze specyfikacją backendu:
```typescript
status: 'AVAILABLE' | 'BUSY' | 'AFTER_CONTACT' | 'ACTIVE' | 'BREAK' | 'INACTIVE';
```
I dodać obsługę CSS klas dla brakujących statusów w SCSS transfer-agent-list.

---

## [WAŻNE] Hardcoded polskie stringi zamiast i18n — zakładki i teksty w transfer komponentach

**Pliki:**
- `softphone.component.ts` linia 52–54 — etykiety zakładek `'Telefon'`, `'Agent'`, `'Kolejka'`
- `transfer-agent-list.component.html` — placeholder `"Szukaj agenta..."`, aria-label, "Przekaż"/"Konsultuj", "Brak dostępnych agentów.", "Nie udało się załadować listy agentów."
- `transfer-queue-list.component.html` — "Nie udało się załadować listy kolejek.", "czeka", "agentów", "Brak dostępnych kolejek."
- `softphone.component.html` linia ~248 — `aria-label="Cel transferu"`

**Problem:** Projekt używa Transloco, wszystkie widoczne teksty muszą być w plikach i18n. Nowe komponenty zawierają kilkanaście hardcoded polskich stringów, co narusza standard i18n projektu. Aplikacja obsługuje pl/en/de.

**Rekomendacja:** Przenieść wszystkie stringi do `pl.json`/`en.json`/`de.json` i użyć `| transloco`. Przykład dla szablonu:
```html
<input [placeholder]="'agent.transfer.searchAgent' | transloco" />
<p>{{ 'agent.transfer.noAgentsAvailable' | transloco }}</p>
```
Dla zakładek w TypeScript — etykiety powinny być pobierane przez TranslocoService lub wbudowane bezpośrednio w template zamiast tablicy w komponencie.

---

## [WAŻNE] Brak `[disabled]` na przyciskach w `transfer-agent-list` i `transfer-queue-list` podczas transferu

**Plik:** `transfer-agent-list.component.html`, `transfer-queue-list.component.html`

**Problem:** Blokada podwójnych kliknięć (`isTransferring`) jest obsługiwana wyłącznie w `softphone.component.ts` (`onAgentSelected`, `onQueueSelected`). Przyciski w komponentach dzieci nie mają `[disabled]` binding — użytkownik może kliknąć w agenta lub kolejkę wielokrotnie (np. klawiaturą) i wywołać kilka requestów HTTP.

**Rekomendacja:**
1. Przekazać stan `isTransferring` jako `input()` do obu komponentów:
```typescript
isTransferring = input<boolean>(false);
```
2. Dodać `[disabled]="isTransferring()"` na każdym przycisku agenta/kolejki w template.

---

## [WAŻNE] Dead code — przyciski "Complete attended" w sekcji PHONE attended są nieosiągalne

**Plik:** `softphone.component.html` linia ~320–353

**Problem:** Sekcja `@else { completeAttended button }` w PHONE attended (linia ~340) jest widoczna tylko gdy `s.state === 'ACTIVE' && _showTransferPanel()`. Jednak `initiateAttendedTransfer` natychmiast ustawia `session.state = 'TRANSFERRING'` — panel transferu (wymagający `s.state === 'ACTIVE'`) znika przed wywołaniem `attendedConnected.set(true)`. Przycisk "Complete" w tej sekcji jest zatem **nieosiągalny** w praktyce — attended PHONE complete jest obsługiwany przez panel TRANSFERRING (linia 507–514).

**Rekomendacja:** Usunąć martwy kod `@else` bloku dla PHONE attended z sekcji panelu transferu (linie ~343–353).

---

## [WAŻNE] Brak obsługi `secondLegCallId === null` w `completeAttendedTransfer`

**Plik:** `softphone.service.ts` linia ~403–424

**Problem:** Gdy `secondLegCallId` jest null (backend nie zwrócił `secondLegCallId` lub błąd HTTP przy attended), `completeAttendedTransfer` wywołuje `of(null)` zamiast bridge HTTP — sesja zostaje ustawiona na `ENDED` bez faktycznego bridge. Agent nie wie, że bridge się nie wykonał.

**Rekomendacja:**
```typescript
if (!this.secondLegCallId) {
  // brak secondLegCallId - błąd operacji, nie można sfinalizować attended transfer
  onSettled?.();
  return;
  // + pokazać toast error użytkownikowi
}
```

---

## [SUGESTIA] `transferTargetTabs` nie reaguje na zmianę języka Transloco

**Plik:** `softphone.component.ts` linia 51–55

**Problem:** Tablica `transferTargetTabs` jest zadeklarowana jako statyczna stała z hardcoded polskimi etykietami — nie odświeży się po zmianie języka.

**Rekomendacja:** Przenieść etykiety do szablonu bezpośrednio z `| transloco` pipe zamiast budować tablicę etykiet w TypeScript:
```html
@for (tab of transferTargetTabValues; track tab) {
  <button ...>{{ 'agent.transfer.tab.' + tab | transloco }}</button>
}
```
gdzie `transferTargetTabValues = ['PHONE', 'AGENT', 'QUEUE'] as const`.

---

## Podsumowanie EPIC-24 Frontend

**Ocena: 3/5** — Architektura jest poprawna: `OnPush`, signals, `takeUntilDestroyed`, standalone components, spinner blokujący podwójne kliknięcia, skeleton loading states — solidne fundamenty. Jednak wykryto jeden krytyczny bug (sesja zablokowana w TRANSFERRING po błędzie attended HTTP), ważne problemy z typami (status niezgodny z backendem) i wszechobecne hardcoded polskie stringi zamiast i18n.

**Najważniejsze do poprawy przed merge:**
1. Przywrócenie stanu `ACTIVE` po błędzie attended transfer HTTP — blokuje agenta
2. Synchronizacja `TransferAgentItem.status` z wartościami backendu (AFTER_CONTACT, ACTIVE, INACTIVE)
3. Przeniesienie hardcoded polskich stringów do plików i18n (zakładki, placeholdery, komunikaty błędów)
4. Dodanie `[disabled]="isTransferring"` na przyciskach w `transfer-agent-list` i `transfer-queue-list`
5. Usunięcie dead code — blok "Complete" w PHONE attended section panelu transferu

---

## Review: EPIC-27 — Dyspozycje frontend (DispositionListEditor, panel agenta, widoki supervisora) — 2026-05-27

**Branch:** custom-dispozition
**Reviewer:** senior-code-reviewer agent
**Pliki:** `custom-disposition.model.ts`, `custom-disposition.service.ts`, `disposition-list-editor.component.ts/html/scss`, `campaign-dispositions.component.ts/html`, `queue-dispositions.component.ts/html`, `campaign-form.component.ts/html` (zmiany EPIC-27), `queue-form.component.ts/html` (zmiany EPIC-27), `disposition-panel.component.ts/html`, `disposition.model.ts`

---

### [MAJOR] `DispositionListEditorComponent` nie reaguje na zmiany input signals — brak reload przy zmianie campaignId/queueId

**Plik:** `disposition-list-editor.component.ts:67-68`

**Problem:** Komponent implementuje `OnInit` i ładuje dane jednorazowo w `ngOnInit()`. Jeśli parent zmieni wartość `campaignId` lub `queueId` (np. user przełączy kampanię bez niszczenia komponentu), `loadDispositions()` nie zostanie wywołana ponownie. Przy obecnej architekturze (osadzony w campaign-form/queue-form) ryzyko jest niskie, ale komponent jest reużywalny (`shared/`) — kolejne użycie może ujawnić ten problem.

**Sugestia:** Użyć `effect()` do obserwowania sygnałów wejściowych:
```typescript
constructor() {
  effect(() => {
    const cId = this.campaignId();
    const qId = this.queueId();
    if (cId || qId) {
      this.loadDispositions();
    }
  });
}
```
Lub zachować `ngOnInit` ale dodać `ngOnChanges` z detekcją zmiany. Przy `effect()` można usunąć `implements OnInit`.

---

### [MAJOR] Fallback w `DispositionPanelComponent` używa `d.code` jako etykiety zamiast przetłumaczonej nazwy

**Plik:** `disposition-panel.component.ts:105`

**Problem:** Przy błędzie API, fallback mapuje `DISPOSITION_CODES` jako:
```typescript
DISPOSITION_CODES.map((d) => ({ code: d.code, label: d.code, tone: 'neutral' }))
```
`label` jest ustawiany na `d.code` (np. `"NO_INTEREST"`) zamiast na przetłumaczoną nazwę. Agent widzi techniczne kody zamiast czytelnych etykiet. `DISPOSITION_CODES` ma pole `labelKey` do użycia z Transloco, ale jest ono ignorowane.

**Sugestia:**
```typescript
DISPOSITION_CODES.map((d) => ({
  code: d.code,
  label: this.transloco.translate(d.labelKey),
  tone: 'neutral',
}))
```

---

### [MINOR] Niespójność typów tonu między `disposition.model.ts` a API

**Plik:** `disposition.model.ts:1`, `disposition-panel.component.ts:105`

**Problem:** `DispositionTone` w starym modelu agenta definiuje typy `'accent' | 'success' | 'warning' | 'danger' | 'violet' | 'neutral'`, które nie odpowiadają wartościom API (`'positive' | 'negative' | 'neutral' | 'warning'`). W fallback hardkodowane jest `tone: 'neutral'` dla wszystkich — `toneClass()` działa poprawnie (domyślna wartość), ale `DISPOSITION_CODES` zawiera `'violet'`, `'accent'`, `'danger'`, które nie mają odpowiednika w `toneClass()`.

**Sugestia:** Usunąć `DispositionTone` z `disposition.model.ts` lub ujednolicić typy tonu z `DispositionToneApi` z `custom-disposition.model.ts`. Pole `tone: DispositionTone` w `DispositionCode` jest de facto martwe w nowym flow.

---

### [MINOR] Brak zabezpieczenia przed podwójnym zapisem w `loadDispositions` gdy `takeUntilDestroyed` jest w kombinacji z kolejnymi wywołaniami

**Plik:** `disposition-list-editor.component.ts:86-97`

**Problem:** `loadDispositions()` jest wywoływana po każdym sukcesie zapisu i usunięcia. Każde wywołanie tworzy nową subskrypcję z `takeUntilDestroyed`. Jeśli poprzedni request jest in-flight i nastąpi kolejne wywołanie `loadDispositions()`, oba requesty będą aktywne równolegle. Ostatni który wróci "wygra" i ustawi stan — może to powodować migotanie listy lub stary stan.

**Sugestia:** Użyć `switchMap` lub `Subject` + `switchMap` do anulowania poprzednich requestów:
```typescript
private readonly reload$ = new Subject<void>();

constructor() {
  this.reload$.pipe(
    switchMap(() => this.buildList$()),
    takeUntilDestroyed(this.destroyRef)
  ).subscribe({ next: items => this.dispositions.set(items), error: () => ... });
}

loadDispositions(): void { this.reload$.next(); }
```

---

### [MINOR] Brak obsługi przypadku, gdy oba `campaignId` i `queueId` są `undefined` — brak komunikatu dla użytkownika

**Plik:** `disposition-list-editor.component.ts:75-77`

**Problem:** Gdy oba inputy są `undefined`, komponent cicho nic nie robi (`return`). Loading pozostaje `false`, lista jest pusta, ale nie wyświetla się żaden błąd. Ponieważ komponent jest w `shared/`, nieprawidłowe użycie (brak obu inputów) nie daje żadnej diagnostyki.

**Sugestia:** Dodać co najmniej `console.warn`:
```typescript
if (!campaignId && !queueId) {
  console.warn('[DispositionListEditor] Neither campaignId nor queueId provided — component is idle.');
  return;
}
```

---

### [MINOR] `onDeleteExecute()` używa `queueId!` gdy `campaignId` jest undefined — brak guard dla null `queueId`

**Plik:** `disposition-list-editor.component.ts:195`

**Problem:** `delete$` jest budowany jako:
```typescript
const delete$ = campaignId
  ? this.service.deleteFromCampaign(campaignId, id)
  : this.service.deleteFromQueue(queueId!, id);
```
Jeśli oba `campaignId` i `queueId` są `undefined` (co jest możliwe przez API komponentu), `queueId!` jest wymuszone i wywołanie API wyśle request z `undefined` w URL → `/api/dispositions/queues/undefined/{id}`. To samo dotyczy `onSubmit()`.

**Sugestia:** Dodać guard przed budowaniem requestu:
```typescript
if (!campaignId && !queueId) {
  this.notifications.error('Brak kontekstu — nie można zapisać dyspozycji.');
  this.submitting.set(false);
  return;
}
```

---

### Pozytywne obserwacje

- Wszystkie nowe komponenty mają `standalone: true` i `ChangeDetectionStrategy.OnPush` — pełna zgodność z architekturą.
- Stan zarządzany przez `signal()` / `computed()` — zgodny z konwencją projektu.
- `takeUntilDestroyed(this.destroyRef)` poprawnie stosowany we wszystkich subskrypcjach — brak wycieków pamięci.
- Obsługa błędu 409 w `onSubmit()` jest user-friendly — oddzielny komunikat zamiast generycznego błędu.
- `catchError` + `return EMPTY` we wszystkich operacjach — komponent nie crashuje przy błędach API.
- Formularz reaktywny z pełną walidacją po stronie klienta: `@Pattern(/^[A-Z0-9_]+$/)`, `maxLength`, `required` — spójne z backendem.
- Dostępność: atrybuty `aria-invalid`, `aria-describedby`, `role="alert"` na polach formularza — wzorowe.
- `TONE_CSS_CLASS` w modelu jako `Record<DispositionToneApi, string>` — type-safe mapowanie, brak magic strings.
- Fallback agenta używa `console.warn` zamiast `console.error` — poprawne traktowanie degradacji graceful jako niekreytycznej.
- `CampaignDispositionsComponent` i `QueueDispositionsComponent` jako cienkie wrappery — czyste rozdzielenie odpowiedzialności.
- Osadzanie sekcji dyspozycji tylko w trybie edycji (`@if (campaignId())` / `@if (queueId(); as id)`) — prawidłowe.

### Summary

Frontend jest dobrze zorganizowany: OnPush, signal-based state, standalone components, prawidłowe zarządzanie lifecycle subskrypcji. Główne problemy to brak reaktywności na zmiany inputów (komponent nie przeładuje danych jeśli parent zmieni kontekst), błędne etykiety w fallback agenta (techniczne kody zamiast tłumaczeń) oraz ryzyko wywołania API z `undefined` w URL gdy oba inputy są niezainicjowane.

**Ocena: 3.5/5** — solidna podstawa, ale wymaga naprawienia etykiet w fallback i dodania `effect()` dla reaktywności inputów przed mergem.

---

## Review: EPIC-27 — Frontend zestawów dyspozycji (model, service, page, shared editor, routes, sidenav) — 2026-05-28

**Branch:** custom-dispozition

### Bugs / Critical Issues

- **disposition-sets-page.component.ts:94 (Validators.maxLength(200) — niezgodność z backendowym limitem 100)** Formularz zestawów ma `Validators.maxLength(200)` dla pola `name`, podczas gdy backend (`CreateDispositionSetRequest`) i baza (`VARCHAR(100)`) akceptują maksymalnie 100 znaków. Oznacza to, że formularz zaakceptuje nazwy 101-200 znaków, które następnie zostaną odrzucone przez backend z HTTP 400 (błąd walidacji Bean Validation). Użytkownik wpisuje 150 znaków, klika "Utwórz", dostaje error z serwera — zamiast walidacji inline.
  - Fix: Zmień na `Validators.maxLength(100)` i `maxlength="100"` w szablonie (linia 39 w HTML).

- **disposition-sets-page.component.html:39 (maxlength="200" w atrybucie HTML)** Powiązany problem z powyższym — atrybut HTML `maxlength="200"` pozwala na wpisanie 200 znaków w input, co jest niespójne z backendowym limitem 100. Obie zmiany muszą być zsynchronizowane.

### Security Concerns

_None identified._

### Architecture / Pattern Violations

- **disposition-sets-page.component.ts:110-131 (loadSets w constructor — nie w ngOnInit)** `loadSets()` jest wywoływane w konstruktorze zamiast w ciele klasy (Angular 16+ preferuje inicjalizację w polu klasy lub `afterNextRender`). W przypadku `standalone + OnPush`, wywołanie HTTP w konstruktorze odbywa się przed zakończeniem DI i przed pierwszym cyklem detekcji zmian. Praktycznie działa, ale jest anty-wzorcem w nowoczesnym Angular — konstruktor powinien być zarezerwowany tylko dla inicjalizacji DI.
  - Fix: Przenieś `this.loadSets()` do pola klasy jako `effect()` lub wywołaj w `afterNextRender`.

- **disposition-list-editor.component.ts:66-71 (effect z podwójnym odczytem signalów bez untracked)** Konstrukt:
  ```ts
  private readonly loadEffect = effect(() => {
    this.campaignId();
    this.queueId();
    untracked(() => this.loadDispositions());
  });
  ```
  jest poprawny — `untracked` zapobiega głębszym subskrypcjom w `loadDispositions`. To jest wzorzec zgodny z architekturą projektową.

- **disposition-list-editor.component.ts:240-257 (sets ładowane tylko raz — set picker nie odświeża po zmianach)** `availableSets` jest ładowany tylko gdy `availableSets().length === 0`. Jeśli użytkownik doda/usunie zestaw w innej zakładce, set picker pokaże nieaktualną listę. Cache nie jest inwalidowany gdy otwarty zestaw zostaje usunięty.
  - Fix: Dodaj timestamp ostatniego ładowania lub zawsze ładuj przy otwarciu pickera (usuwając warunek `this.availableSets().length === 0`).

- **disposition-sets-page.component.ts:234 (sets.update prepend — nowy zestaw trafia na górę, mimo sortowania backendowego `name ASC`)** Po utworzeniu zestawu komponent dodaje go na początek listy `[created, ...list]`, ale backend sortuje listę `name ASC`. Po odświeżeniu strony nowy element pojawi się w innej pozycji. Lokalny state jest niespójny z stanem serwera.
  - Fix: Po `createSet` wykonaj `loadSets()` w celu przeładowania posortowanej listy, lub wstaw element w alfabetycznej pozycji lokalnie.

### Improvements & Suggestions

- **disposition-sets-page.component.ts:412 (isSetFieldInvalid używa `ctrl.touched` — brak walidacji po 'blur' dla `name`)** Walidacja `name` wyświetla się dopiero po `touched`. Przy pierwszym submitcie bez kliknięcia w pole, `markAllAsTouched()` (linia 177) poprawnie oznacza pole jako touched i uruchamia walidację. Zachowanie jest poprawne, ale warto dodać komentarz wyjaśniający dlaczego `markAllAsTouched` jest konieczny.

- **disposition-sets-page.component.html:109 (pluralizacja — tylko 1/nie-1, brak form 2-4)** Kod:
  ```html
  {{ set.itemCount === 1 ? 'dyspozycja' : 'dyspozycji' }}
  ```
  jest niepoprawny dla języka polskiego. Właściwa pluralizacja: 1 = "dyspozycja", 2-4 = "dyspozycje", 5+ = "dyspozycji". Przy itemCount=3 wyświetli "3 dyspozycji" zamiast "3 dyspozycje".
  - Fix: Użyj pipe `| i18nPlural` z Transloco lub zdefiniuj helper `pluralizeDispositions(count: number)`.

- **disposition-list-editor.component.html:170-176 (interpolacja HTML w atrybucie message confirm-dialog)** Kod przekazuje do `[message]` string zbudowany przez template expression z `pendingSet()!.itemCount`. Wartość `itemCount` pochodzi z backendu i jest liczbą, więc brak ryzyka XSS. Jednak `&quot;` encje HTML są używane bezpośrednio w stringu TypeScript — lepiej zdefiniować `pendingSetMessage = computed(...)` w komponencie.

- **sidenav.component.ts:188-191 (nowy element menu "Zestawy dyspozycji" jest poprawnie dodany)** Nowa pozycja w `SUPERVISOR_NAV` wskazuje na `/supervisor/settings/disposition-sets` — spójne z routingiem. Dodana jako child `nav.configuration` — poprawna hierarchia.

- **supervisor.routes.ts:131-139 (route disposition-sets — canActivate z roleGuard)** Trasa jest chroniona przez `roleGuard` z `roles: ['SUPERVISOR', 'ADMIN']` i używa lazy loadingu komponentu. Zgodne z wzorcem pozostałych tras settings.

- **disposition-set.service.ts (empty body w POST apply)** Metody `applyToCampaign` i `applyToQueue` wysyłają `{}` jako body POST. Semantycznie POST powinno mieć body lub być bez body (`null`). Wysyłanie pustego obiektu `{}` nie jest błędem, ale może być mylące.

### Positive Observations

- `DispositionSetsPageComponent` używa `ChangeDetectionStrategy.OnPush` — poprawnie.
- Wszystkie Observable są zarządzane przez `takeUntilDestroyed(this.destroyRef)` — brak wycieków subskrypcji.
- `inject()` zamiast constructor DI — zgodne z wzorcem projektu.
- Stan zarządzany przez `signal()` i `computed()` — zgodne z wytycznymi projektu, nie ma `BehaviorSubject`.
- `catchError` + `EMPTY` wzorzec obsługi błędów HTTP — poprawne zakończenie strumienia bez rzucania błędu w górę.
- Formularze używają `getRawValue()` po wyłączeniu pola `dispositionCode` — poprawna obsługa wyłączonych pól w reactive forms.
- `DispositionSetService` (Angular) jest poprawnie `providedIn: 'root'` — singleton bez wycieków.
- Model TypeScript `disposition-set.model.ts` jest spójny z DTO backendu — kompletna i poprawna typizacja.
- Accessibility: `aria-label`, `role="button"`, `aria-pressed`, `aria-invalid`, `role="alert"` na komunikatach błędów — solidna implementacja a11y.
- Dialogi potwierdzenia usunięcia (zestaw i element) są obsługiwane przez `ConfirmDialogComponent` — spójne z resztą aplikacji.

### Summary

Frontend jest dobrze zorganizowany: standalone components, OnPush, signal-based state, prawidłowe zarządzanie lifecycle subskrypcji, kompletna a11y. Krytyczna usterka to niezgodność `maxLength(200)` w formularzu vs limit `100` backendu/bazy — użytkownik może wpisać za dużą nazwę, która zostanie odrzucona przez server. Drobne problemy to pluralizacja w języku polskim i lokalny stan listy niespójny po createSet. Dodanie zestawu dyspozycji do sidenav i routing są poprawne.

**Ocena: 4/5** — wymaga tylko naprawy maxLength(200)→(100) przed mergem; pozostałe to quality of life improvements.

## Review: `externalId` na Customer (CRM external ID) — 2026-07-05

**Branch:** `customer-refactor`

**Zakres:** `customer.model.ts`, `customer-profile.model.ts`, `customer.service.ts`, `customer-create-modal`
(ts+html), `customer-edit` (ts+html), `customer-detail.component.html`, `customer-list` (ts+html+spec),
`customer-import.component.ts`, `customer-panel.component.html` (agent), i18n (pl/en/de/uk).

### 🐛 Bugs / Critical Issues

- **`customer-edit.component.ts:161` — nie da się wyczyścić już ustawionego `externalId`.** `externalId: raw.externalId?.trim() || undefined` — gdy użytkownik czyści pole (wpisuje pusty string), `''` jest falsy, więc payload dostaje `undefined`. `HttpClient` (przez `JSON.stringify`) całkowicie pomija pole o wartości `undefined` w body requestu, a backendowa semantyka PATCH (`null = brak zmiany`) traktuje brak pola identycznie jak `null`. Efekt: raz ustawiony `externalId` (np. przez import CSV albo pomyłkowo wpisany) **nie da się usunąć przez formularz edycji** — w przeciwieństwie do `phone`/`email`, które mają jawny sposób wyczyszczenia (`[]`). Powiązane ze znaleziskiem w `CR-BACKEND.md` (`CustomerServiceImpl` też nie normalizuje pustego stringa do `NULL`).
  - Fix: wymaga wspólnej decyzji FE+BE — np. backend powinien traktować jawny pusty string `""` jako "wyczyść do NULL" (odróżnione od pominiętego pola/`null` = "bez zmiany"), a frontend powinien wtedy wysyłać `raw.externalId?.trim() ?? undefined` (bez `|| undefined`, żeby pusty string przechodził jako `""`, nie ginął).

### ⚠️ Security Concerns

_Nie zidentyfikowano._

### 🏗️ Architecture / Pattern Violations

- **`CustomerSummary` (`customer-search.model.ts`) i `agent-customer-card.component.ts` NIE zostały rozszerzone o `externalId`, mimo że backend już zwraca to pole na tym endponcie.** Notatka w pamięci frontendowego agenta zakłada: "backend only added the field to CustomerResponse, not to the lightweight `/api/customers?search=` DTO" — **to założenie jest błędne**. Zweryfikowałem: `CustomerSearchService.search()` (`customer-search.service.ts:19-23`) woła `GET /api/customers?q=...&size=...`, czyli **dokładnie ten sam** endpoint/kontroler (`CustomerController.listOrSearchCustomers`), który zwraca `PagedResponse<CustomerResponse>` — a `CustomerResponse` w tym PR zostało rozszerzone o `externalId` dla KAŻDEGO wyniku (zarówno fuzzy search po `q`, jak i zwykłej paginacji). Innymi słowy: agentowski search (`agent-customer-card.component.ts`) już dziś dostaje `externalId` w surowym JSON-ie po sieci — tylko interfejs TypeScript `CustomerSummary` go nie deklaruje, więc komponent nie może go wyświetlić.
  - Fix: dodać `externalId?: string` do `CustomerSummary` i wyświetlić je w `agent-customer-card.component.ts` analogicznie do już istniejących bloków `@if (customer.phone.length > 0)`/`@if (customer.email.length > 0)` — to "darmowe" usprawnienie, bez żadnej zmiany backendu ani dodatkowego payloadu (dane już tam są).
- **`customer-create-modal.component.ts` i `customer-edit.component.ts` — generyczna obsługa błędów HTTP nie rozróżnia nowego 409 (duplikat `externalId`).** Oba komponenty łapią wszystkie błędy przez `catchError(() => { notifications.error(genericMessage); return of(null); })`. Backend zwraca teraz konkretny, sensowny komunikat `ConflictException` ("Klient z identyfikatorem zewnętrznym 'X' już istnieje"), ale UI nigdy go nie pokazuje — użytkownik widzi tylko ogólne "nie udało się zapisać/utworzyć klienta" i musi się domyślić, że problemem jest `externalId`. To świadoma decyzja zakresu odnotowana w pamięci projektu (reużycie istniejącego generycznego wzorca), ale skoro backend już dostarcza precyzyjny komunikat 409, warto domknąć pętlę: rozróżnić `error.status === 409` i pokazać `error.error?.detail` (ProblemDetail) lub podświetlić pole `externalId` jako nieprawidłowe.

### 🔧 Improvements & Suggestions

- `customer-list.component.ts` `getExternalId()` poprawnie podąża za ustalonym wzorcem dash-fallback (`getFirstPhone`/`getFirstEmail`) i ma dopasowany test jednostkowy — dobra spójność, bez uwag.
- `customer-import.component.ts` — nowe wpisy `AUTO_MAP` (`external_id`, `externalid`, `crm_id`, `id_zewnetrzne`) to sensowna heurystyka; jeśli import ma docelowo współpracować z konkretnymi systemami CRM, warto rozważyć też popularne warianty (`sfid`, `salesforce_id`, `hubspot_id`) — opcjonalne, bez akcji jeśli zakres ma pozostać ogólny.

### ✅ Positive Observations

- **i18n kompletne i spójne we wszystkich 4 językach** (pl/en/de/uk) dla każdej nowej etykiety (create/edit/detail/list/panel agenta) — brak brakujących kluczy. Polskie znaki diakrytyczne poprawne ("ID zewnętrzne") — nawracający w poprzednich review anti-pattern braku diakrytyków (FE-011/017/027, EPIC-24) **nie powtórzył się** tym razem.
- `customer-edit.component.ts` `populateForm()` poprawnie patchuje `externalId` z `customer.externalId ?? ''`, zgodnie ze wzorcem `firstName`/`lastName`.
- Propagacja `CustomerLookupResponse`/`CustomerProfile.externalId` do panelu agenta (`customer-panel.component.html`) jest poprawnie okablowana end-to-end (zweryfikowane po stronie backendu — oba miejsca budujące `CustomerLookupResponse` uwzględniają pole).
- Świadoma, udokumentowana decyzja, żeby nie wprowadzać Transloco w `customer-import.component.ts` (plik sprzed rolloutu i18n) i zachować istniejącą konwencję (stringi ASCII po polsku) — spójny wybór, nawet jeśli brak rozróżnienia 409 (patrz wyżej) wciąż warto uzupełnić później.

### Summary

**Ocena: 3.5/5 ⭐** — okablowanie nowego pola w UI jest dokładne i spójne (i18n, tabela, widok szczegółów, panel agenta), ale przepływ "duplikat externalId" nie jest domknięty od strony UX (generyczny błąd, brak sposobu wyczyszczenia pola), a "darmowe" usprawnienie (karta wyszukiwania agenta) zostało pominięte na podstawie niezweryfikowanego założenia o kontrakcie backendu.

## Review: CustomerImportComponent — wielokolumnowy phone/email, nazwane custom_fields, opcje zgody RODO — 2026-07-05

**Branch:** `customer-refactor`

**Zakres:** `customer-import.component.ts/.html/.scss`, `customer.service.ts` (`importCsv` sygnatura),
i18n (pl/en/de/uk). Brak pliku testów (`customer-import.component.spec.ts` nie istnieje — potwierdzone,
stan sprzed tej zmiany, nie regresja).

### 🐛 Bugs / Critical Issues

- **`customer-import.component.ts:346-349` (`onImport`) — dwie kolumny CSV zmapowane na TĘ SAMĄ nazwę `custom_fields` cicho się nadpisują, bez ostrzeżenia i bez utraty danych sygnalizowanej użytkownikowi.** Budowa `customFieldsObj`:
  ```ts
  case 'custom_fields': {
    const key = m.customFieldKey?.trim();
    if (key) customFieldsObj[key] = index;
    break;
  }
  ```
  Jeśli użytkownik zmapuje np. kolumnę CSV #3 na `custom_fields` z nazwą `"vip"` ORAZ kolumnę CSV #7 również na `custom_fields` z nazwą `"vip"` (np. przez pomyłkę, kopiuj-wklej nazwy, albo dwa nagłówki CSV które użytkownik chce ujednolicić), drugi wpis w pętli `forEach` bezwarunkowo nadpisuje pierwszy pod tym samym kluczem JS-obiektu — wartość z kolumny #3 znika całkowicie z requestu, zero komunikatu o błędzie. To DOKŁADNIE ten sam rodzaj cichej utraty danych, przed którym chroni już istniejąca walidacja `hasUnnamedCustomField` (linie 315-321) dla pustych nazw — brakuje analogicznej walidacji dla duplikatów. Nie jest to teoretyczny przypadek: to jest właśnie ten bug, który PIERWOTNIE naprawiono w tym samym komponencie dla `phone`/`email` (dwie kolumny na `phone` nadpisywały się w starym kodzie) — tu identyczny wzorzec błędu odtworzył się dla nowego pola, tylko nie został naprawiony.
  - Fix: dodać walidację analogiczną do `hasUnnamedCustomField`, przed importem:
    ```ts
    const customFieldKeys = this.columnMappings()
      .filter((m) => m.systemField === 'custom_fields')
      .map((m) => m.customFieldKey?.trim())
      .filter((k): k is string => !!k);
    const hasDuplicateCustomFieldKey = new Set(customFieldKeys).size !== customFieldKeys.length;
    if (hasDuplicateCustomFieldKey) {
      this.mappingError.set('Nazwy pol dodatkowych musza byc unikalne.');
      return;
    }
    ```
  - Uwaga: potwierdzone w pamięci `angular-frontend-expert` (`project_fe020_customer_import_columnmapping_fix.md`), że to świadoma decyzja o pominięciu tej walidacji — ale biorąc pod uwagę, że backend nie ma żadnego sposobu wykrycia tej kolizji (dwa różne indeksy kolumn pod tym samym kluczem JSON to po prostu dwa oddzielne wpisy w obiekcie `custom_fields`, JSON nie pozwala na duplikat klucza, więc jeden ginie już na etapie budowania `mappingObj` we frontendzie, zanim request w ogóle wyjdzie do sieci) — to wyłącznie frontendowa odpowiedzialność i powinna być naprawiona tutaj.

### ⚠️ Security Concerns

_Nie zidentyfikowano._

### 🏗️ Architecture / Pattern Violations

_Brak nowych naruszeń architektury._ `columnMapping: Record<string, unknown>` w `customer.service.ts:91` to minimalna, poprawna zmiana typu (z `Record<string, number>`) — implementacja `importCsv` niezmieniona (dalej tylko `JSON.stringify`), zgodna z zasadą "DTO/kontrakt się zmienia, serwis HTTP pozostaje cienką warstwą".

### 🔧 Improvements & Suggestions

- **Recurring anti-pattern (5+ wystąpienie) — brak polskich znaków diakrytycznych w NOWYM stringu walidacyjnym.** `customer-import.component.ts:319`: `this.mappingError.set('Kazde pole dodatkowe musi miec nazwe.');` — powinno być `"Każde pole dodatkowe musi mieć nazwę."`. Cały plik konsekwentnie używa Polish-ASCII zamiast prawdziwych diakrytyków (`"ID zewnetrzne"`, `"musi byc zmapowane"`, `"sredník"` z błędnie postawionym akcentem) — to udokumentowana, świadoma konwencja tego konkretnego pliku (plik sprzed rolloutu i18n/Transloco, patrz poprzedni review `externalId` 2026-07-05), więc nowy string jest przynajmniej *spójny* z resztą pliku. Niemniej jest to piąte odnotowane wystąpienie tego wzorca w tym repo (po FE-011/017/027, EPIC-24) — jeśli plik kiedykolwiek zostanie zmigrowany na Transloco (i18n klucze `customFieldKeyRequiredError` już przygotowane w plikach tłumaczeń!), warto przy okazji naprawić diakrytyki we wszystkich hardkodowanych stringach na raz, nie tylko w nowych.
- **Zero pokrycia testami dla znacząco zwiększonej złożoności logiki.** `customer-import.component.spec.ts` nie istnieje (potwierdzone, stan sprzed zmiany). Ten PR dodaje nietrywialną logikę: łączenie wielu indeksów kolumn w tablice (`phoneIndices`/`emailIndices`), budowanie nazwanego obiektu (`customFieldsObj`), i dwie nowe ścieżki walidacji blokującej import. To dokładnie ten rodzaj logiki (transformacja danych, budowanie payloadu, walidacja warunkowa), który najbardziej zyskuje na testach jednostkowych i najbardziej boli przy regresji bez nich — np. bug z Bugs #1 powyżej zostałby wykryty przez prosty test `it('rejects duplicate custom field names')`. Nie blokujące (zgodne z istniejącą konwencją "brak testów dla tego kreatora"), ale warto rozważyć chociaż podstawowy plik spec przy następnej zmianie w tym komponencie, zamiast dalej powiększać nietestowany obszar.
- `customer-import.component.html:44-53` — `aria-label` nowego pola `<input>` nazwy custom field jest hardkodowany string budowany przez konkatenację (`'Nazwa pola dodatkowego dla ' + mapping.csvHeader`) — spójne z istniejącym wzorcem `[attr.aria-label]` na sąsiednim `<select>` w tym samym pliku, nie regresja, tylko do wiadomości przy ewentualnej migracji na Transloco.

### ✅ Positive Observations

- **Rzeczywisty bug naprawiony poprawnie**: stary kod (`mappingObj[m.systemField] = index`) faktycznie nadpisywał drugą kolumnę zmapowaną na `phone`/`email` — nowa implementacja z osobnymi tablicami `phoneIndices`/`emailIndices`, budowanymi przez `push` w `forEach`, poprawnie zbiera WSZYSTKIE zmapowane kolumny bez utraty żadnej z nich. Zweryfikowane też od strony backendu (`getMultiColumn` łączy poprawnie).
- `hasUnnamedCustomField` (linie 315-321) poprawnie blokuje import PRZED wysłaniem requestu, z komunikatem błędu w tym samym miejscu i tym samym mechanizmem (`mappingError` signal) co istniejąca walidacja `isPhoneMapped` — spójny wzorzec UX, dobry precedens dla sugerowanej poprawki Bugs #1.
- `updateCustomFieldKey` poprawnie podąża za istniejącym niemutującym wzorcem `updateMapping` (`{...mappings[i], customFieldKey: key}` zamiast mutacji w miejscu) — zgodne z konwencją `signal()`-owego stanu w projekcie.
- **i18n kompletne i spójne we wszystkich 4 językach** dla wszystkich nowych etykiet (`consentGivenOption`, `marketingConsentOption`, `customFieldKeyPlaceholder`, `multiColumnHint`, `customFieldKeyRequiredError`) — w tym poprawne diakrytyki w kluczach faktycznie użytych przez Transloco (`multiColumnHint` w hincie nad tabelą mapowania). Klucze przygotowane "na zapas" dla przyszłej migracji reszty pliku na Transloco (`customFieldKeyRequiredError` nieużywany dziś, bo `mappingError` jest hardkodowany) — dobra praktyka wyprzedzająca.
- `.mapping-hint` (SCSS) poprawnie używa istniejących design-tokenów projektu (`var(--accent-text)`, `var(--accent-soft)`, `color-mix(...)`) zamiast hardkodowanych kolorów — spójne z resztą arkusza stylów.

### Summary

**Ocena: 3.5/5 ⭐** — poprawnie naprawia realny, zgłoszony bug nadpisywania kolumn phone/email i dodaje solidną, kompletnie zi18n-izowaną obsługę nowych opcji mapowania, ale odtwarza dokładnie ten sam rodzaj bugu (cicha kolizja/nadpisanie bez ostrzeżenia) dla nowego pola `custom_fields` — świadomie pominięta walidacja duplikatu nazwy pola dodatkowego powinna zostać dodana przed uznaniem funkcji za w pełni zamkniętą, zwłaszcza że wzorzec naprawy (analogiczna walidacja dla pustej nazwy) już istnieje w tym samym pliku.

---

## Review: CustomerImportComponent / CustomerService — import JSON (nowa ścieżka równoległa do CSV) — 2026-07-06

### 🐛 Bugs / Critical Issues

- **Pusta tablica JSON (`[]`) jest akceptowana bez ostrzeżenia i pozwala na wysłanie pustego importu.** `customer-import.component.ts:262-267` (`parseJsonPreview`): gdy `records.length === 0`, kod ustawia `previewHeaders`/`previewRows` na puste tablice i **wraca bez wywołania `setInvalidJsonState()`** — w przeciwieństwie do przypadku "root nie jest tablicą obiektów", `selectedFile` NIE jest czyszczony. Efekt: sekcja podglądu się nie renderuje (`@if (previewHeaders().length > 0)`, html:215), ale przycisk główny pozostaje aktywny (`[disabled]="!selectedFile() || submitting()"`, html:248-253) i `goToImportOrMapping()` → dla formatu `json` od razu woła `onImport()` → `submitJsonImport()`, wysyłając plik z 0 rekordów do backendu. Użytkownik nie dostaje żadnego sygnału, że plik jest pusty, zanim potwierdzi import — łatwo przeoczyć, że np. eksport z CRM zwrócił pustą tablicę zamiast oczekiwanych rekordów. (Zweryfikowałem backend: pusta tablica kończy się cicho jako `COMPLETED` z `processed=0/total=0/imported=0`, bez odrębnego statusu — patrz `CR-BACKEND.md`, ten sam przypadek brzegowy.)
  - Fix: w bloku `records.length === 0` wywołać coś analogicznego do `setInvalidJsonState()` (nowy komunikat, np. `emptyJsonArrayError`) zamiast cichego `return`, tak żeby przycisk kontynuacji został zablokowany tak samo jak dla nieprawidłowego JSON-a.

### ⚠️ Security Concerns

_Brak nowych zagrożeń._ `accept=".csv,.json"` na `<input type="file">` (html:114) to tylko podpowiedź UI (nie zabezpieczenie) — rzeczywista walidacja rozszerzenia i tak następuje w `handleFile()` (linia 175-183) i ponownie po stronie backendu (`validateJsonFile`/`validateFile`), więc brak realnego ryzyka ominięcia walidacji przez spreparowaną nazwę pliku z innym rozszerzeniem niż faktyczna zawartość — plik trafia do `JSON.parse`/`objectMapper.readTree`, które i tak odrzucą niepoprawną zawartość niezależnie od rozszerzenia.

### 🏗️ Architecture / Pattern Violations

- **Brak regresji przy migracji `allSteps` z tablicy na `computed()`** — zweryfikowałem grep-em wszystkie miejsca użycia w całym komponencie i szablonie: `getStepNumber`/`isStepCompleted` (ts:573,577) i `@for (step of allSteps(); ...)` (html:19) poprawnie wołają `allSteps()` jako funkcję. Nie znalazłem ani jednego pozostałego odwołania do starej sygnatury tablicowej (`allSteps` bez `()`). `goBackToUpload()` (linia 391-392) zawsze resetuje `currentStep` na `'upload'` przed jakąkolwiek ponowną selekcją pliku, więc nie ma scenariusza, w którym zmiana `importFormat` (a więc i przeliczenie `allSteps()`) mogłaby zostawić `currentStep` wskazujący na krok nieobecny w nowo obliczonej tablicy (np. `'mapping'` po przełączeniu z CSV na JSON).
- Podobnie zweryfikowałem `csvHeaders`/`csvPreviewRows` → `previewHeaders`/`previewRows` — zmiana nazw jest kompletna, brak osieroconych odwołań do starych nazw w `.ts` ani w `.html`.

### 🔧 Improvements & Suggestions

- **Nowa wiadomość walidacyjna kontynuuje znany, już wcześniej udokumentowany w tym pliku wzorzec braku polskich znaków diakrytycznych** (`customer-import.component.ts:180`): `'Dozwolone sa tylko pliki CSV (.csv) lub JSON (.json).'` — rozszerza istniejący hardkodowany string (`"Dozwolone sa tylko pliki CSV (.csv)."`) o nowy fragment, zachowując ten sam brak ogonków/kresek (`sa` zamiast `są`). O ile jest to spójne z resztą pliku sprzed rolloutu Transloco (udokumentowane w poprzednim review tego komponentu, 2026-07-05), warto zwrócić uwagę na niespójność: **nowe komunikaty specyficzne dla JSON (`invalidJsonArrayError`, `jsonFormatHint`) poprawnie przechodzą przez `TranslocoService`/i18n z prawidłowymi diakrytykami** (linia 286: `this.transloco.translate('supervisor.customerImport.invalidJsonArrayError')`), podczas gdy sąsiedni, tylko lekko zmodyfikowany string na tej samej ścieżce kodu (linia 180) pozostał hardkodowany i bez diakrytyków. Skoro `transloco` jest już wstrzyknięty i używany w tej samej metodzie/pliku, warto przy okazji zmigrować też ten string na klucz i18n zamiast pogłębiać niespójność.
- **Zero pokrycia testami dla nowej, istotnie bardziej złożonej logiki komponentu** — `customer-import.component.spec.ts` nadal nie istnieje (potwierdzone, ten sam brak co w poprzednim review z 2026-07-05). Ten PR dodaje: pełną gałąź formatu JSON (`parseJsonPreview`, walidację "tablica obiektów", `stringifyPreviewCell`), nowy `computed()` (`allSteps`) zależny od stanu, i nową ścieżkę wysyłki (`submitJsonImport`). To dokładnie ten rodzaj logiki rozgałęzień i parsowania wejścia użytkownika, który najbardziej ryzykuje regresję przy kolejnych zmianach bez testów jednostkowych — np. luka z sekcji Bugs (pusta tablica) zostałaby wykryta przez prosty test `it('rejects empty JSON array')`.
- `stringifyPreviewCell` (linia ~295-298) używa `JSON.stringify(value)` dla obiektów zagnieżdżonych w podglądzie (np. wartości `customFields` będące obiektem) — rozsądne dla podglądu, ale warto rozważyć obcięcie długości (np. `substring(0, 100) + '…'`) żeby bardzo duże zagnieżdżone obiekty (np. cały `gdprConsent` z dodatkowymi polami) nie rozwalały układu tabeli podglądu przy nietypowo dużych plikach.

### ✅ Positive Observations

- **Migracja `allSteps` z pola na `computed()` jest poprawnie zaimplementowana i kompletnie zaktualizowana we wszystkich miejscach użycia** — dobry przykład czystej reaktywnej zmiany stanu zależnego od `importFormat()`, zgodnie z konwencją projektu (`signal()`/`computed()` zamiast `BehaviorSubject` dla stanu lokalnego UI).
- **`goToImportOrMapping()` (linia ~361-368) to czysty, dobrze nazwany punkt rozgałęzienia** dla jedynego przycisku, który musi robić dwie różne rzeczy w zależności od formatu (przejście do mapowania dla CSV vs. bezpośredni import dla JSON) — czytelniejsze niż rozgałęzianie logiki bezpośrednio w szablonie.
- **`customer.service.ts`/`customer.service.spec.ts`: `importJson()` jest kompletnym lustrzanym odbiciem istniejącego `import()` (CSV)** — ten sam wzorzec `FormData` + `HttpParams`, ten sam kształt odpowiedzi (`Observable<{jobId: string}>`), z dedykowanym testem sprawdzającym zarówno metodę/URL, jak i realną obecność `deduplication` w `HttpParams` oraz `FormData` jako body — dobrze ukierunkowany test, nie tylko "czy się nie wywala".
- **i18n kompletne w 4 językach dla obu nowych kluczy** (`jsonFormatHint`, `invalidJsonArrayError`) — sprawdzone w `pl.json`/`en.json`/`de.json`/`uk.json`, żaden język nie został pominięty, a istniejące klucze (`sending`, `importButton`) zostały poprawnie ponownie użyte zamiast duplikowania.
- Przycisk główny na kroku upload poprawnie łączy stan `submitting()` z blokadą podwójnego kliknięcia (`[disabled]="!selectedFile() || submitting()"`) i pokazuje spinner tylko dla ścieżki JSON, gdzie kliknięcie od razu wywołuje sieciowe zapytanie (dla CSV przejście do "mapping" nie wymaga takiego stanu, bo nie ma jeszcze requestu) — rozróżnienie jest trafne.

### Summary

**Ocena: 4/5 ⭐** — czysta, kompletnie zaktualizowana migracja `allSteps`/`previewHeaders`/`previewRows` (potwierdzone brakiem osieroconych odwołań), dobrze zi18n-izowana nowa ścieżka JSON i solidny test serwisu. Jedyna realna luka to brak blokady dla pustej tablicy `[]` w podglądzie JSON, przez co użytkownik może niechcący wysłać pusty import bez ostrzeżenia — drobna, łatwa do naprawienia poprawka przed uznaniem funkcji za w pełni zamkniętą.

## Review: campaign-import.component.{ts,html,scss}, campaign-import.component.spec.ts (nowy), campaign.service.ts, i18n {pl,en,de,uk}.json — 2026-07-12

Kontekst: rozszerzenie modalu importu kontaktów kampanii wychodzącej o alternatywny format JSON (obok CSV), analogiczne do już zaimplementowanego `customer-import.component.ts` (patrz odpowiadający wpis w CR-FRONTEND.md z 2026-07-06). Pełny plan: `staged-yawning-raven.md`.

### 🐛 Bugs / Critical Issues

_Brak nowych, krytycznych błędów._

### ⚠️ Security Concerns

_Brak nowych zagrożeń._ `accept=".csv,.json"` na `<input type="file">` (`campaign-import.component.html:111`) to tylko podpowiedź UI — realna walidacja rozszerzenia i zawartości i tak następuje w `handleFile()` (ts:192-221) i niezależnie po stronie backendu (`validateJsonFile`/`validateFile`), więc nie ma ryzyka ominięcia walidacji przez spreparowaną nazwę pliku.

### 🏗️ Architecture / Pattern Violations

_Brak naruszeń._ Zweryfikowałem grep-em całego pliku i szablonu: migracja `allSteps` z zahardkodowanej tablicy (`readonly allSteps: ImportStep[] = [...]`) na `computed<ImportStep[]>()` (ts:97-101) jest **kompletna** — `getStepNumber` (ts:518-520) i `isStepCompleted` (ts:522-524) poprawnie wołają `this.allSteps()` zamiast trzymać własne, osobne, zahardkodowane tablice kroków (co było wprost wskazane w briefie jako ryzyko częściowego refaktoru). Nie znalazłem ani jednego pozostałego odwołania do starej sygnatury tablicowej ani osobnej listy kroków gdziekolwiek indziej w komponencie czy szablonie.

Deliberate, udokumentowana decyzja implementatora żeby NIE przenosić nazw `csvHeaders`/`csvPreviewRows` na `previewHeaders`/`previewRows` (jak w `customer-import.component.ts`) — plan nie wymagał tego renamingu, więc pozostawienie nazw generycznych-ale-nieprzemianowanych jest rozsądnym ograniczeniem zakresu diffu, nie naruszeniem wzorca.

### 🔧 Improvements & Suggestions

- **Podwójne parsowanie podglądu przy każdej selekcji pliku** — `handleFile()` (ts:214-220) jawnie woła `parseJsonPreview(file)`/`parseCsvPreview(file)` po ustawieniu `importFormat`/`selectedFile`, ale `effect()` w konstruktorze (ts:141-154) reaguje na te same sygnały i woła te same metody ponownie. Efekt: dla każdej selekcji pliku `FileReader.readAsText` i parsowanie (CSV lub JSON) wykonuje się dwukrotnie. Nieszkodliwe funkcjonalnie (idempotentne, ten sam plik → ten sam wynik), ale zbędne. To pre-existing wzorzec z części CSV sprzed tego PR (ten sam efekt występował już wcześniej dla `parseCsvPreview`) — rozszerzenie na JSON tylko go powielił, nie wprowadziło nowego problemu. Warto rozważyć usunięcie jednego z dwóch wywołań (np. polegać wyłącznie na `effect()` i usunąć jawne wywołanie w `handleFile`) przy najbliższej okazji porządkowania tego pliku.
- `stringifyPreviewCell` (ts:315-319) używa `JSON.stringify(value)` dla zagnieżdżonych obiektów w podglądzie (np. `customFields`) bez ograniczenia długości — dla nietypowo dużych zagnieżdżonych struktur mogłoby to rozwalić układ tabeli podglądu. Niski priorytet, ta sama uwaga co dla `customer-import.component.ts` w poprzednim review.
- Nowy `campaign-import.component.spec.ts` (pierwszy plik testowy dla tego komponentu) ma dobre pokrycie ścieżek z planu, ale nie zawiera jawnego testu dla `parseJsonPreview` odrzucającego pustą tablicę `[]` ani tablicę z elementem `null`/nie-obiektem — komponent POPRAWNIE obsługuje oba przypadki (patrz Positive Observations), ale brak testu regresyjnego oznacza że przyszła zmiana mogłaby po cichu cofnąć tę poprawność bez wykrycia. Warto dodać `it('rejects an empty JSON array')` i `it('rejects a JSON array containing a null element')`.

### ✅ Positive Observations

- **Pusta tablica JSON (`[]`) jest poprawnie odrzucana z ostrzeżeniem** — `parseJsonPreview` (ts:286-289): `if (records.length === 0) { this.setInvalidJsonState('supervisor.campaignImport.emptyJsonArrayError'); return; }`, co czyści `selectedFile` i blokuje przycisk kontynuacji. To realna **poprawa względem wzorca referencyjnego** `customer-import.component.ts`, gdzie dokładnie ten sam przypadek brzegowy (pusta tablica) był wcześniej zgłoszony jako bug w CR-FRONTEND.md (2026-07-06) — tam plik z pustą tablicą jest cicho akceptowany i można go wysłać bez ostrzeżenia. Tutaj implementator nie skopiował ślepo referencji, tylko naprawił ten konkretny przypadek.
- **`isArrayOfObjects` (ts:276-278) jawnie wyklucza `null` i tablice zagnieżdżone** (`item !== null && !Array.isArray(item)`) — poprawnie blokuje po stronie UI wysłanie pliku z elementem `null` w tablicy, co przy okazji chroni przed błędem backendu opisanym w CR-BACKEND.md (NPE przy elemencie `null`) dla ścieżki przez UI (choć backend powinien być odporny niezależnie, dla wywołań spoza UI).
- **Kontrakt i18n zweryfikowany jako w pełni spójny między namespace'ami** — nowe klucze `invalidJsonArrayError`/`emptyJsonArrayError`/`jsonFormatHint` poprawnie żyją pod `supervisor.campaignImport.*` z treścią mówiącą o "kontaktach" ("Plik JSON musi zawierać tablicę obiektów **kontaktów**"), a NIE pod `supervisor.customerImport.*` z treścią o "klientach" — sprawdzone we wszystkich 4 plikach (`pl`/`en`/`de`/`uk`), żaden nie ma niespójności. (Brief wskazywał, że tego typu niespójność — klucze wskazujące na "klientów" zamiast "kontaktów" — została już wcześniej znaleziona i naprawiona przez użytkownika; potwierdzam, że w obecnym stanie diffu żadna podobna niespójność już nie występuje, także w hintach/aria-labelach: `dropZoneAriaLabel`/`fileInputAriaLabel` poprawnie wspominają "CSV lub JSON" bez odniesień do klientów.)
- **Reużycie generycznych kluczy z `customerImport.*`** (`sending`, `nextMapping`, `separatorLabel`, `columnSeparator`, `quoteChar`) jest zasadne — to teksty niezależne od domeny (np. "Wysyłanie...") i był to już ustalony wzorzec w tym komponencie sprzed tego PR (nie wprowadzony przez ten diff).
- Kontrakt z backendem zweryfikowany 1:1: `campaignService.importContactsJson()` (campaign.service.ts:75-87) wysyła `FormData` z `file`/`skipDuplicates` na `POST .../contacts/import/json`, dokładnie zgodnie z `@RequestPart("file")`/`@RequestParam(defaultValue="true") boolean skipDuplicates` w `CampaignImportController` — bez żadnej rozbieżności mimo niezależnej implementacji przez backend i frontend.
- Nowy `campaign-import.component.spec.ts` (9 testów, wszystkie przechodzą) — dobre pokrycie: wybór formatu CSV vs JSON, `allSteps()` zawiera/nie zawiera `'mapping'`, zła ekstensja, `goToImportOrMapping()` dla obu formatów, błąd startu importu JSON (notyfikacja + powrót do `upload`), pełny cykl polling → `report` z `vi.useFakeTimers()`.
- `[disabled]="!selectedFile() || submitting()"` na przycisku głównym poprawnie łączy blokadę braku pliku z blokadą podwójnego kliknięcia podczas trwającego żądania — trafne rozróżnienie, spójne z tym jak wcześniej oceniono analogiczny przycisk w `customer-import.component.ts`.

### Summary

**Ocena: 4.5/5 ⭐** — implementacja nie tylko poprawnie odtwarza wzorzec referencyjny (kompletna migracja `allSteps()`, poprawny kontrakt z backendem, spójne i18n bez wycieku między namespace'ami klient/kontakt), ale w jednym miejscu (pusta tablica JSON) realnie go **poprawia** względem znanego wcześniej buga w `customer-import.component.ts`. Jedyne uwagi to drobna nadmiarowość (podwójne parsowanie podglądu, odziedziczone z części CSV) i brak paru testów regresyjnych dla przypadków brzegowych, które komponent już poprawnie obsługuje.

---

## Review: Refaktor ról SUPER_ADMIN/ADMIN/SUPERVISOR/AGENT (frontend, working tree na `rule-refactor`) — 2026-07-12

Kontekst: odpowiednik backendowego refaktoru ról — `SUPER_ADMIN` (nowa persona, `/admin`), `ADMIN` (tenant-scoped, przejmuje pełne menu dawnego SUPERVISOR pod `/supervisor`), `SUPERVISOR` (zawężony — traci 5 technicznych pozycji menu, zachowuje resztę). Pełny plan: `linked-questing-sedgewick.md`. Przegląd objął wszystkie niezacommitowane pliki frontendu: `jwt-payload.model.ts`, `auth.service.ts`/`auth.service.spec.ts`, `app.routes.ts`, `supervisor.routes.ts`, `sidenav.component.ts`, `login.component.ts`/`.html`, `public-tenant.service.ts`, `top-navbar.component.ts`/`.scss`, oraz i18n (`de/en/pl/uk.json`).

### 🐛 Bugs / Critical Issues

_Brak zidentyfikowanych._ Przeszedłem cały nowy przepływ logowania SUPER_ADMIN (`onSubmitEmail` → `isSuperAdminLogin` → pominięcie dropdownu tenanta → `onSubmitCredentials` wysyła `tenantId: ''`) oraz `roleGuard`/`app.routes.ts`/`supervisor.routes.ts` linia po linii — nie znalazłem przypadku, w którym `UserRole` mogłoby być `undefined`/`null` bez obsługi (`roleGuard` poprawnie przekierowuje do `/forbidden` gdy `!userRole`), ani przypadku wyścigu między `isSuperAdminLogin` a resetem stanu (`backToEmail()` poprawnie zeruje flagę).

### ⚠️ Security Concerns

_Brak nowych zagrożeń._ Zweryfikowałem:
- `roleGuard` (`role.guard.ts`) jest zastosowany na WSZYSTKICH 5 technicznych trasach (`email`, `integrations`, `twilio`, `ai-config`, `plugins`) z `roles: ['ADMIN']` — dokładnie zgodnie z planem, żaden nie został pominięty.
- `/admin` → `roles: ['SUPER_ADMIN']`, `/supervisor` → `roles: ['ADMIN', 'SUPERVISOR']` w `app.routes.ts` — to tylko UX-owa warstwa ochrony (prawdziwa autoryzacja jest po stronie API, poprawnie zweryfikowana w CR-BACKEND.md), ale jest spójna z backendem, więc SUPERVISOR realnie nie zobaczy w UI żadnej z 5 technicznych pozycji ani nie zdoła wejść na ich URL bezpośrednio (przekierowanie do `/forbidden` zamiast wycieku UI z niedziałającymi przyciskami).
- `jwt-payload.model.ts`: `tenant_id?: string` (opcjonalne) poprawnie odzwierciedla nowy kontrakt tokenu bez tego pola dla SUPER_ADMIN — sprawdziłem wszystkich konsumentów `currentTenantId`/`currentTenantName` (`websocket.service.ts`, `logging.service.ts`, plus komponenty w obszarze agent/supervisor) i każdy z nich obsługuje `null` bezpiecznie (`?? null`/`?? undefined`, `if (tenantId)`) — brak ryzyka wycieku wyjątku w runtime dla SUPER_ADMIN, mimo że SUPER_ADMIN i tak nigdy nie trafia do tych komponentów (żyją wyłącznie pod `/agent`/`/supervisor`).

### 🏗️ Architecture / Pattern Violations

_Brak naruszeń._ Wszystkie zmienione/nowe komponenty pozostają standalone (bez NgModule), stan logowania oparty w całości o `signal()`/`computed()` (`isSuperAdminLogin`, `showTenantSelect`), brak nieobsłużonych subskrypcji (wszystkie `.subscribe()` w `login.component.ts` mają jawne `next`/`error`, żaden strumień nie jest długożyjący więc `takeUntil` nie jest tu wymagane — spójne z resztą pliku sprzed zmian). `roleGuard` (funkcyjny, `CanActivateFn`) reużyty bez modyfikacji — dobra, minimalna zmiana zamiast pisania nowego guarda dla nowej roli.

### 🔧 Improvements & Suggestions

- **`frontend/src/app/features/admin/admin.routes.ts:7`** — breadcrumb dla shellu `/admin` nadal używa klucza i18n `role.admin` (tłumaczy się jako „Admin”), mimo że ta cała sekcja jest teraz wyłącznie dla `SUPER_ADMIN` (persona „Administrator Główny” / `role.superAdmin`, już dodana w tym samym diffie i użyta poprawnie w `top-navbar.component.ts` do wyświetlenia badge'a roli). Efekt: użytkownik zalogowany jako SUPER_ADMIN zobaczy w top-navbar badge „Administrator Główny”, ale breadcrumb strony powie „Admin” — drobna, ale realna niespójność nazewnictwa w UI, myląca zwłaszcza że w nowym modelu ról nazwa „Admin” oznacza teraz zupełnie inną (tenant-scoped) personę widoczną pod `/supervisor`. Sugestia: zmienić na `data: { breadcrumb: 'role.superAdmin' }`.

### ✅ Positive Observations

- **Przepływ logowania SUPER_ADMIN zaimplementowany dokładnie zgodnie z kontraktem z planu** (`{ tenants, superAdminAccount }`), z poprawnym fallbackiem przy błędzie sieci (`catchError` → `{ tenants: [], superAdminAccount: false }`, zachowuje istniejący wzorzec „nie ujawniaj czy e-mail istnieje”) i poprawnym resetem stanu (`isSuperAdminLogin.set(false)`) przy powrocie do kroku e-mail.
- **`filterNavItemsByRole` w `sidenav.component.ts` to czysta, minimalna, dobrze przemyślana abstrakcja** — rekurencyjnie filtruje też `children`, domyślnie pokazuje pozycję gdy `roles` nie jest podane (bezpieczny default, nie trzeba było oznaczać dziesiątek istniejących pozycji menu, tylko 5 nowych technicznych). Rozszerzenie interfejsu `NavItem` o opcjonalne `roles?: UserRole[]` jest w pełni wstecznie kompatybilne.
- **Konsekwentne przemianowanie `isAdmin`→`isSuperAdmin`/`showAlertBadge`** w `sidenav.component.ts` bez pozostawienia martwych odwołań w szablonie (zweryfikowane grep-em po `sidenav.component.html`) — potwierdzone też przez przechodzący `npm run build` wg opisu w briefie.
- **i18n w pełni skonsystentne w 4 językach** (`de/en/pl/uk`) — klucz `role.superAdmin` obecny i poprawnie przetłumaczony wszędzie (`"Administrator Główny"`, `"Super Admin"`, `"Hauptadministrator"`, `"Головний адміністратор"`), żaden język nie został pominięty.
- **`onSubmitCredentials()` poprawnie wysyła `tenantId: ''` dla SUPER_ADMIN** przez istniejący mechanizm `resolvedTenantId` zamiast dodawania nowej, równoległej ścieżki — minimalna, czytelna zmiana zamiast rozrostu złożoności formularza logowania.
- Testy `auth.service.spec.ts` i `login.component` (przechodzące wg briefu, 155/155) poprawnie zaktualizowane pod nową macierz `getRoleDefaultRoute` (`SUPER_ADMIN→/admin`, `ADMIN→/supervisor`, `SUPERVISOR→/supervisor`).

### Summary

**Ocena: 4.5/5 ⭐** — czysty, minimalny, w pełni spójny z backendem i planem refaktor. Jedyna uwaga to drobna kosmetyczna niespójność etykiety (breadcrumb `/admin` wciąż mówi „Admin” zamiast „Administrator Główny”) — nieblokująca, ale warta poprawki przy najbliższej okazji.

---

## Review: social-integrations.component.{ts,html,scss}, social-integration.model.ts, social-integration.service.ts, i18n {pl,en,de,uk}.json — WhatsApp manual connect — 2026-08-29

Przejrzane pliki:
- `features/integrations/pages/social-integrations/social-integrations.component.ts` / `.html` / `.scss`
- `features/integrations/models/social-integration.model.ts` (`WhatsAppConnectRequest`)
- `features/integrations/services/social-integration.service.ts` (`connectWhatsApp()`)
- `public/i18n/{pl,en,de,uk}.json`
- Kontekst pomocniczy (niezmieniony w tym diffie, ale istotny dla oceny): `core/interceptors/error-handler.interceptor.ts`

### 🐛 Bugs / Critical Issues

- **Podwójny toast błędu przy nieudanym podłączeniu WhatsApp.** `errorHandlerInterceptor` (`error-handler.interceptor.ts:19-31`) reaguje globalnie na KAŻDY `HttpErrorResponse`, chyba że request niesie `SKIP_ERROR_TOAST` w `HttpContext` — żądanie z `connectWhatsApp()` (`social-integration.service.ts:33-35`) tego kontekstu nie ustawia. Jednocześnie `submitWhatsappConnect()` (`social-integrations.component.ts:203-231`) ma własny `catchError`, który też pokazuje toast (`integrations.social.errorConnect`). Efekt: przy błędzie (np. backendowy 502 z `WhatsAppApiException`, patrz CR-BACKEND.md) administrator zobaczy DWA komunikaty naraz — ogólny z interceptora (`common.errorServer` dla >=500) i specyficzny z komponentu. To nie jest regresja wprowadzona tym PR-em — dokładnie ten sam wzorzec (własny `catchError` + brak `SKIP_ERROR_TOAST`) istnieje już w `connectPlatform()` i `confirmDisconnect()` w tym samym pliku (kod sprzed tego diffu) — ale skoro dotyka to nowego, wyeksponowanego flow z wrażliwymi danymi, warto to poprawić tu i przy okazji w obu istniejących miejscach: dodać `{ context: new HttpContext().set(SKIP_ERROR_TOAST, true) }` do wywołań HTTP, dla których komponent i tak pokazuje własny, bardziej szczegółowy komunikat.

### ⚠️ Security Concerns

- **Pole access tokenu renderowane jako zwykłe `<textarea>` (plaintext, bez maskowania) — `social-integrations.component.html:249-261`.** Wklejony permanentny token Meta (który w praktyce daje pełne uprawnienia do wysyłki wiadomości z danego numeru WhatsApp Business) jest przez cały czas widoczny na ekranie w postaci czystego tekstu. `autocomplete="off"` i `spellcheck="false"` są dobrymi, obecnymi już zabezpieczeniami (ograniczają zapamiętywanie przez przeglądarkę/słownik), ale nie chronią przed odczytaniem tokenu z ekranu (shoulder-surfing, współdzielenie ekranu podczas screen-share, automatyczne zrzuty ekranu w narzędziach supportowych). Sugestia: rozważyć wzorzec „reveal/hide” znany z pól haseł (domyślnie zamaskowane, przycisk „pokaż” do jawnego odsłonięcia) — biorąc pod uwagę, że to jedyne miejsce w aplikacji, gdzie tak długożyjący, wysoko uprzywilejowany sekret jest wpisywany ręcznie przez człowieka. Nie blokujące, ale warte rozważenia przy tak wrażliwych danych.
- Brak walidacji formatu/długości `accessToken`/`phoneNumberId` po stronie klienta (tylko `.trim().length > 0` w `whatsappFormValid`, `social-integrations.component.ts:99-104`) — niski priorytet, odpowiada brakowi `@Size` po stronie backendu (patrz CR-BACKEND.md), ale klient mógłby odciąć oczywiście błędne (np. jednoznakowe) wartości wcześniej, dając szybszy feedback niż round-trip do serwera.

### 🏗️ Architecture / Pattern Violations

_Brak naruszeń._ Komponent pozostaje standalone (bez NgModule), cały nowy stan formularza oparty o `signal()`/`computed()` (`connectingWhatsapp`, `whatsappFormValid` itd.) zgodnie z CLAUDE.md, `OnPush` zachowany, wszystkie nowe subskrypcje HTTP mają `takeUntilDestroyed(this.destroyRef)` (`social-integrations.component.ts:223`), selektor komponentu poprawnie z prefiksem `app-`. Formularz zbudowany na natywnym `<dialog>` + prostych sygnałach zamiast Reactive Forms — spójne z resztą pliku (disconnect dialog już wcześniej używał tego samego wzorca), więc nie jest to niespójność wprowadzona tym PR-em.

### 🔧 Improvements & Suggestions

- **Brak własnego pliku testowego dla komponentu.** `social-integrations.component.spec.ts` nie istnieje ani przed, ani po tym PR — więc żadna z 205 „przechodzących” testów frontendowych nie pokrywa nowej logiki (`whatsappFormValid`, `submitWhatsappConnect`, obsługa błędu/sukcesu, reset stanu przy `openWhatsappConnectDialog`). Biorąc pod uwagę, że to pierwszy w aplikacji formularz przyjmujący ręcznie długożyjący sekret dostawcy zewnętrznego, warto dodać chociaż podstawowy zestaw testów (walidacja wymaganych pól, wywołanie `connectWhatsApp` z poprawnie przyciętymi wartościami, zachowanie przy błędzie/sukcesie).
- **Brak potwierdzenia poprawności integracji po zapisaniu.** `loadIntegrations()` wywołane po sukcesie (`social-integrations.component.ts:229`) pokaże `webhookStatus` zwrócony przez backend — a backend obecnie zawsze ustawia `'ACTIVE'` przy zapisie (`SocialIntegrationServiceImpl.saveIntegration()`, linia 76), niezależnie od tego, czy podany token/numer faktycznie działają (patrz też sugestia w CR-BACKEND.md o pre-flight weryfikacji Graph API). Skutek po stronie UI: administrator zobaczy zieloną plakietkę „Aktywny” nawet dla nieprawidłowo wklejonych danych, dopóki agent nie spróbuje faktycznie wysłać wiadomości. To głównie konsekwencja braku walidacji po stronie backendu, ale warto o tym wiedzieć przy ocenie UX całego flow.
- Dialog `#whatsappConnectDialogRef` nie ma handlera na natywne zamknięcie klawiszem Escape (`(cancel)`/`(close)`) — `closeWhatsappConnectDialog()` z guardem `if (this.connectingWhatsapp()) return;` jest wywoływany tylko z przycisku „Anuluj”, więc Escape ominie ten guard. W praktyce nie prowadzi to do trwałego zablokowania UI (subskrypcja HTTP kończy się niezależnie od stanu dialogu i ostatecznie ustawia `connectingWhatsapp` z powrotem na `false`), ale warto rozważyć `(cancel)="$event.preventDefault()"` na dialogu, żeby zachować spójność z resztą logiki zamykania podczas trwającego żądania.

### ✅ Positive Observations

- **Formularz poprawnie zapobiega podwójnej wysyłce** — przycisk submit i pola input/textarea mają `[disabled]="connectingWhatsapp()"`, a `submitWhatsappConnect()` dodatkowo sprawdza `this.connectingWhatsapp()` przed wysłaniem.
- **Link do Meta Business Suite poprawnie zabezpieczony** — `target="_blank"` z `rel="noopener noreferrer"` (`social-integrations.component.html:211-216`), standardowa i poprawna ochrona przed tabnabbingiem.
- **Dostępność formularza przemyślana**: każde pole ma powiązany `<label for=...>`, `aria-required="true"`, `[attr.aria-invalid]` dynamicznie ustawiane po nieudanej próbie submitu, komunikaty błędów z `role="alert"`, textarea tokenu ma `aria-describedby` wskazujące na podpowiedź o poufności danych. To wyraźnie lepszy poziom a11y niż wymagane minimum.
- **`WhatsAppConnectRequest` przesyłany wyłącznie w ciele żądania POST** (`social-integration.service.ts:33-35`), nigdy jako query param — token nie ma szans trafić do access logów serwera czy historii przeglądarki przez URL.
- **i18n kompletne i spójne w 4 językach** — żaden z nowych kluczy (`whatsappConnectDialogTitle`, `phoneNumberIdLabel`, `accessTokenHint` itd.) nie został pominięty w żadnym z plików `pl/en/de/uk.json`, a treść `accessTokenHint` we wszystkich językach świadomie ostrzega użytkownika przed udostępnianiem tokenu.
- **Reset stanu formularza przy każdym otwarciu dialogu** (`openWhatsappConnectDialog()`) zapobiega przypadkowemu pozostawieniu poprzednio wpisanego tokenu w polu przy ponownym otwarciu dla innej platformy/próby.

### Summary

**Ocena: 3.5/5 ⭐** — Solidna, dostępna (a11y) implementacja formularza, poprawnie zintegrowana z istniejącymi wzorcami sygnałowymi i bez nowych naruszeń architektonicznych. Największe zastrzeżenia to brak testów dla nowej, bezpieczeństwo-wrażliwej logiki oraz UX pola tokenu (plaintext textarea) i podwójny toast błędu — żadne z nich nie jest blokujące samo w sobie, ale w połączeniu z brakiem pre-flight walidacji po stronie backendu (patrz CR-BACKEND.md) obniżają pewność, że administrator dowie się o błędnie wklejonych danych we właściwym momencie.

---

## Review: FE-112 — Komunikaty RODO: zakres anonimizacji (Art. 17) i zawartość eksportu (Art. 15) — 2026-09-30

Przejrzane pliki:
- `features/supervisor/pages/customers/gdpr.model.ts` (nowy)
- `features/supervisor/pages/customers/gdpr-anonymize-modal/gdpr-anonymize-modal.component.{ts,html,scss}` + `.spec.ts` (nowy)
- `features/supervisor/pages/customers/services/gdpr.service.ts`
- `features/supervisor/pages/customers/customer-list/customer-list.component.{ts,html,spec.ts}`
- `features/supervisor/pages/customers/customer-delete-modal/*` (usunięty, 3 pliki)
- `public/i18n/{pl,en,de,uk}.json`
- Kontekst pomocniczy (niezmieniony w tym diffie, ale istotny dla oceny): `core/interceptors/error-handler.interceptor.ts`, `features/supervisor/pages/customers/customer-detail/customer-detail.component.{ts,html}`, backendowe `AnonymizePreviewResponse.java`, `GdprServiceImpl.java`, `V098__mask_audit_log_pii_on_anonymize_customer.sql`

Weryfikacja niezależna: `npm run lint` (0 błędów / 10 pre-existing warningów, żaden w plikach FE-112), `npm run build` (sukces), `npm test` (247/247, 18 plików spec), `npx prettier --check` na wszystkich zmienionych plikach FE-112 (zgodne) — potwierdza wynik zgłoszony przez wykonawcę, uruchomione niezależnie.

### 🐛 Bugs / Critical Issues

- **[`gdpr-anonymize-modal.component.ts:105-118` (nowe `loadPreview()`) + `error-handler.interceptor.ts:19-31`] Podwójny komunikat błędu przy nieudanym załadowaniu podglądu zakresu anonimizacji.** `GdprService#previewAnonymize()` (`gdpr.service.ts:23-27`) nie ustawia `HttpContext` z `SKIP_ERROR_TOAST`, więc globalny `errorHandlerInterceptor` pokaże toast (np. `common.errorServer` dla 5xx, `common.errorForbidden` dla 403) dla KAŻDEGO prawdziwego `HttpErrorResponse` z tego wywołania — RÓWNOLEGLE z inline'ową sekcją `previewState === 'error'` w tym samym modalu (`gdpr-anonymize-modal.component.html:47-54`, własny komunikat + przycisk „Spróbuj ponownie"). Efekt: przy błędzie serwera (nie przy timeout/RxJS `TimeoutError` — ten nie jest `HttpErrorResponse`, więc interceptor go nie złapie) operator zobaczy DWA nakładające się komunikaty o błędzie w tym samym momencie, dokładnie podczas próby potwierdzenia nieodwracalnej operacji RODO. To dokładnie ten sam wzorzec, który był już raz zgłoszony w tym repo (`social-integrations.component.ts`, review 2026-08-29, patrz wyżej) — tam jako pre-existing, tu jako NOWO wprowadzony przez to zgłoszenie (poprzednio nie było żadnego HTTP-wywołania w `ngOnInit` tego modala). Fix: `this.http.get(url, { context: new HttpContext().set(SKIP_ERROR_TOAST, true) })` w `previewAnonymize()` — modal i tak ma własną, bardziej szczegółową obsługę błędu.
- **To samo dotyczy `GdprService#anonymize()` (`gdpr.service.ts:18-20`), wywoływanego z `onConfirm()` (`gdpr-anonymize-modal.component.ts:134-148`) — PRE-EXISTING (subskrypcja i własny toast błędu istniały przed tym diffem, ten PR tylko uprościł martwy `if/else`), ale warto poprawić przy okazji, skoro plik i tak jest w tym PR-ze modyfikowany.** Przy błędzie POST (w tym udokumentowanym 409 z `GdprServiceImpl.java:153`/`GdprController.java:107` — „Klient ma powiązany rekord w trakcie realizacji połączenia (DIALING/PROCESSING)") operator zobaczy zarówno globalny toast interceptora, jak i lokalny `errorAnonymize`.

### ⚠️ Security Concerns

_Brak nowych naruszeń bezpieczeństwa._ Endpointy GDPR bez zmian kontraktowych (dochodzi wyłącznie `GET .../gdpr/anonymize/preview`, bez efektów ubocznych, zweryfikowane przeciw `AnonymizePreviewResponse.java`/`GdprServiceImpl` — dry-run, brak zapisu do DB/S3/audit_log). Brak wrażliwych danych logowanych do konsoli, brak nowych pól formularza przyjmujących sekrety.

### 🏗️ Architecture / Pattern Violations

- **[`frontend/public/i18n/{de,uk}.json` — klucz `supervisor.gdprAnonymize.confirmHint`, wiersze `de.json:1652`, `uk.json:1652`] PRE-EXISTING (niezmienione w tym diffie — brak w `git diff`), ale bezpośrednio na ścieżce bramkowania potwierdzenia, którą ten ticket rozbudowuje — wart zgłoszenia teraz.** Kod bramkujący (`isConfirmEnabled`, `gdpr-anonymize-modal.component.ts:86-87`) sprawdza WYŁĄCZNIE dosłowny, niełamany na lokalizacje literał `'ANONIMIZUJ'`; identycznie w szablonie etykieta pola jest zawsze twardo zakodowana jako `<strong>ANONIMIZUJ</strong>` (`gdpr-anonymize-modal.component.html:91`, nietłumaczone, poprawnie spójne z kodem we WSZYSTKICH językach). Natomiast osobny, warunkowo widoczny podpowiedź-tekst `confirmHint` (pokazywany, gdy użytkownik wpisał coś niepoprawnego) JEST tłumaczony per-język i w `de.json` mówi „Geben Sie genau ein: **ANONYMISIEREN**", a w `uk.json` — „Введіть точно: **АНОНІМІЗУЙ**" (cyrylica) — czyli w obu przypadkach instruuje operatora, żeby wpisał słowo, którego kod NIGDY nie zaakceptuje (kod porówna zawsze z łacińskim `'ANONIMIZUJ'`). Dla supervisora na locale DE/UK: etykieta nad polem poprawnie mówi „ANONIMIZUJ", ale podpowiedź pod polem (widoczna właśnie wtedy, gdy user się myli i najbardziej potrzebuje jasnej wskazówki) kłóci się z nią i wskazuje inne słowo. Nie blokuje funkcjonalnie potwierdzenia (etykieta nad polem jest zawsze poprawna), ale to realne ryzyko dezorientacji operatora dokładnie w momencie krytycznego, nieodwracalnego potwierdzenia RODO. Fix: ujednolicić `confirmHint` we wszystkich 4 językach, żeby zawsze odwoływał się do tego samego, niełamanego na lokalizacje słowa `ANONIMIZUJ` (analogicznie do `<strong>ANONIMIZUJ</strong>` w szablonie) — albo (mniej pożądane) faktycznie zlokalizować SŁOWO WERYFIKOWANE przez `isConfirmEnabled()` per-język, co wymagałoby zmiany kodu, nie tylko i18n.

### 🔧 Improvements & Suggestions

- **[`gdpr-anonymize-modal.component.ts:105-118`, `134-148`] Brak `takeUntilDestroyed(this.destroyRef)` na obu subskrypcjach HTTP (nowej `loadPreview()` i pre-existing `onConfirm()`)** — niespójne z lokalną konwencją katalogu: `customer-list.component.ts` (ten sam PR, ten sam katalog) poprawnie wstrzykuje `DestroyRef` i używa `takeUntilDestroyed` na obu swoich subskrypcjach. Wpływ ograniczony (jawny `timeout(15000)` + `catchError` w `loadPreview()` gwarantuje zakończenie strumienia niezależnie od losu komponentu; `onConfirm()` nie da się przerwać w trakcie ładowania, bo `onCancel()`/`onEscapeKey()` blokują zamknięcie przy `isLoading()===true`), ale gdy użytkownik zamknie modal WCZEŚNIEJ — w trakcie ładowania samego podglądu (to jest dozwolone, `onCancel()` nie sprawdza `previewState`) — zawieszona subskrypcja `loadPreview()` żyje do 15 s po zniszczeniu komponentu i wtedy ustawia sygnały na już zniszczonej instancji. Nieszkodliwe (brak update'u widoku, brak wyjątku), ale warto ujednolicić dla higieny kodu.
- **[`gdpr-anonymize-modal.component.html:110-114`] `previewBlockedHint` („Poczekaj na załadowanie podglądu zakresu, aby potwierdzić anonimizację") renderuje się RÓWNOCZEŚNIE z blokiem `previewState === 'error'`** (bo warunek to `previewState() !== 'loaded'`, prawdziwy zarówno dla `'loading'`, jak i `'error'`). W stanie błędu użytkownik widzi więc jednocześnie komunikat błędu + przycisk „Spróbuj ponownie" ORAZ podpowiedź każącą mu „poczekać" — czekanie nic nie da bez kliknięcia retry. Drobna niespójność treści, warto dodać `@if (previewState() === 'loading')` do tego konkretnego hinta.
- **[`gdpr-anonymize-modal.component.ts:142-147`, `onConfirm()` error handler] Brak rozróżnienia kodu HTTP błędu przy anonimizacji** — `POST .../gdpr/anonymize` ma udokumentowany, świadomie zaprojektowany 409 (`GdprServiceImpl.java:153`, rekord podmiotu „w toku" DIALING/PROCESSING, zweryfikowane w BE-129 review 2026-09-24), ale FE pokazuje identyczny, ogólny komunikat `errorAnonymize` dla każdego błędu. To ten sam nawracający wzorzec co w `project_frontend_patterns.md` (Customer externalId, 2026-07-05: „generic catchError nie rozróżnia HTTP 409") — operator nie dowie się, że powinien spróbować ponownie PO zakończeniu trwającego kontaktu, tylko dostanie generyczne „spróbuj ponownie", co przy nieodwracalnej operacji jest gorszym UX niż konieczne.
- **[`gdpr.model.ts:28-56`] `GDPR_PREVIEW_COUNT_ORDER`/`GDPR_PREVIEW_COUNT_LABEL_KEYS` nie zawierają nowego klucza `audit_log`** (BE-142/V098, dodany RÓWNOLEGLE w tej samej turze przez `db-schema-architect` — `mask_audit_log_pii`, `v_counts := jsonb_build_object(..., 'audit_log', v_n_audit_log)` w `V098__mask_audit_log_pii_on_anonymize_customer.sql:546-557,743-754`). Potwierdzone NIEBLOKujące: mechanizm fallbacku (`GDPR_PREVIEW_COUNT_LABEL_KEYS[key] ?? key`, posortowany na koniec listy) jest udokumentowany, celowy i pokryty testem na identycznym przypadku (`unknown_future_table` w `gdpr-anonymize-modal.component.spec.ts:106-129`) — UI nie się wywali, po prostu pokaże surowy klucz `audit_log` zamiast ładnej etykiety. Drobny follow-up do rozważenia: dodać `audit_log` do obu stałych + klucz i18n `previewCount.auditLog` w 4 językach.
- **[`customer.service.ts:84`] `CustomerService#deleteCustomer()` jest teraz martwym kodem z perspektywy UI** — żaden komponent go już nie wywołuje po unifikacji na `GdprService#anonymize()` (potwierdzone grepem po całym `frontend/src`). Świadoma, udokumentowana decyzja z notatki wykonawcy (endpoint `DELETE /api/customers/{id}` nadal istnieje i przekierowuje 1:1 do tej samej logiki backendowej) — nic do naprawy teraz, ale kandydat do usunięcia lub oznaczenia `@deprecated` przy najbliższej okazji dotykania tego serwisu.

### ✅ Positive Observations

- **Unifikacja ścieżki anonimizacji zweryfikowana kompletnie, nie tylko na słowo wykonawcy.** Grep po całym `frontend/src` potwierdza zero pozostałych odwołań do usuniętego `CustomerDeleteModalComponent`/`customer-delete-modal` oraz zero osieroconych `openDeleteModal`/`showDeleteModal` w kontekście klientów (istniejące trafienia tych nazw należą do zupełnie innych, niepowiązanych funkcji — kolejki, użytkownicy, callbacki, grupy agentów). `customer-detail.component.ts`/`.html` (niezmienione w tym diffie) i `customer-list.component.ts` (zmieniony) sterują teraz dokładnie tym samym `GdprAnonymizeModalComponent`.
- **i18n w pełni kompletne i spójne w 4 językach dla WSZYSTKICH nowych/usuniętych kluczy tego ticketu** — `effect5`…`effect9`, cały blok `preview*`/`previewCount.*` obecny identycznie w `pl/en/de/uk.json`; usunięty blok `customerDelete.*` zniknął ze wszystkich czterech plików jednocześnie, bez osieroconych referencji nigdzie w `frontend/src` (zweryfikowane grepem). Jedyna znaleziona i18n-niespójność (`confirmHint` w de/uk, patrz wyżej) jest pre-existing, poza zakresem zmian tego diffu.
- **Bardzo solidne pokrycie testami dokładnie tej logiki, o którą prosił reviewer.** `gdpr-anonymize-modal.component.spec.ts` (nowy, 24 testy) pokrywa cały automat stanów bramkowania: loading blokuje mimo poprawnej frazy, error blokuje, timeout (15001 ms, `vi.useFakeTimers`) traktowany jak błąd i blokuje, retry po błędzie odzyskuje stan `loaded`, zła fraza blokuje mimo `loaded`. `customer-list.component.spec.ts` idzie o krok dalej niż zwykły stub-test — renderuje PRAWDZIWY `GdprAnonymizeModalComponent` (`By.directive(...)`) i steruje nim bezpośrednio, żeby dowieść identycznych komunikatów sukcesu/błędu jak na stronie szczegółów klienta, dokładnie zgodnie z AC.
- **Martwy kod poprawnie usunięty przy okazji:** stary `onConfirm()` błąd-handler miał `if (err.status === 403) {...} else {...}` z DOKŁADNIE tą samą treścią w obu gałęziach — słusznie uproszczone do jednego bezwarunkowego handlera, zero zmiany zachowania.
- **Zgodność z regułami CLAUDE.md dla frontendu potwierdzona:** wyłącznie standalone components, stan przez `signal()`/`computed()` (żadnego nadużycia `BehaviorSubject` dla pojedynczych wywołań HTTP), selektor `app-gdpr-anonymize-modal` z poprawnym prefiksem, Prettier zgodny (zweryfikowane niezależnie przez `prettier --check` na wszystkich zmienionych plikach FE-112). Obsługa Escape poprawnie przez `host: { '(document:keydown.escape)': ... }` (Angular-natywny binding do `document`), a nie `document.addEventListener` — świadome uniknięcie wcześniej zgłaszanego w tym repo anti-patternu.

### Summary

**Ocena: 3.5/5 ⭐** — Funkcjonalnie kompletna, dobrze przetestowana implementacja bez blokerów: bramkowanie potwierdzenia jest deterministyczne i pokryte testami dla wszystkich ścieżek błędu (HTTP error, timeout, ładowanie), unifikacja modala między listą a szczegółami klienta jest w 100% domknięta (zweryfikowana grepem, nie tylko czytaniem), a i18n jest kompletne dla wszystkich nowych kluczy w 4 językach. Dwie rzeczy obniżają ocenę: nowo wprowadzony podwójny toast błędu przy nieudanym podglądzie (recurring anti-pattern z tego repo, tym razem na krytycznej ścieżce RODO) oraz odkryta przy okazji, pre-existing niespójność i18n w `confirmHint` (DE/UK), która na tej samej, krytycznej ścieżce potwierdzenia mogłaby dezorientować operatora — żadna z nich nie blokuje działania (etykieta nad polem zawsze pokazuje poprawne słowo), ale obie warte poprawki przed uznaniem tematu za w pełni zamknięty, zwłaszcza biorąc pod uwagę wrażliwość operacji (nieodwracalna anonimizacja RODO).

### Poprawki (2026-09-30, zlecający)

Oba ustalenia z sekcji „🐛 Bugs" oraz i18n-niespójność z „🏗️ Architecture" — **NAPRAWIONE**:
- `GdprService#anonymize()`/`previewAnonymize()` (`gdpr.service.ts`) — dodano `{ context: new HttpContext().set(SKIP_ERROR_TOAST, true) }` do obu wywołań (wzorzec 1:1 z `social-integration.service.ts`, już istniejący w repo) — koniec podwójnego toastu.
- `de.json`/`uk.json` `supervisor.gdprAnonymize.confirmHint` — słowo do wpisania ujednolicone na niełamany na lokalizacje literał `ANONIMIZUJ`, zgodnie z `en.json` i etykietą pola (`<strong>ANONIMIZUJ</strong>`, zawsze nietłumaczona).

Zweryfikowane niezależnie po poprawkach: `npm run lint` (0 błędów), `npm run build` (sukces), `npm test` (247/247), `npx prettier --check` na zmienionych plikach (zgodne).

Pozostałe ustalenia (minor/nit: brak `takeUntilDestroyed`, `previewBlockedHint` widoczny razem z błędem, brak rozróżnienia HTTP 409, brak etykiety `audit_log`, martwy `CustomerService#deleteCustomer`) świadomie NIE naprawione teraz — niski wpływ, udokumentowane wyżej jako kandydaci do przyszłej poprawki.

---

## Review: FE-110 — Ustawienia > Retencja danych: opisy kategorii, odblokowanie „Usuń teraz" dla `CAMPAIGN_DATA`, notka w modalu purge (`data-retention.component.{ts,html,scss,spec.ts}`, `purge-confirm-modal.component.html`, i18n pl/en/de/uk) — 2026-10-10

### 🐛 Bugs / Critical Issues

_Brak błędów blokujących. `prettier --check` (komponent + 4 pliki i18n) czysto; zbiory kluczy `dataRetention.*` identyczne w pl/en/de/uk (porównane skryptem; jedyne różnice de/uk to 4 znane, niezwiązane klucze `customerDetail.contactStatusLabels.*`, odnotowane w tickecie)._

### ⚠️ Security Concerns

_None identified._ (Odblokowanie „Usuń teraz" dla `CAMPAIGN_DATA` nie omija potwierdzenia — nadal wymagany modal z frazą; autoryzacja po stronie backendu bez zmian.)

### 🏗️ Architecture / Pattern Violations

_None identified._ Standalone component, `OnPush`/signals zgodnie z istniejącym kodem, brak nowych subskrypcji.

### 🔧 Improvements & Suggestions

- **WAŻNE (treść, pewne) · `public/i18n/*.json` `categoryDescription.CAMPAIGN_DATA`** („Rekordy kontaktów kampanii wychodzących, w tym archiwum" / odpowiedniki). Purge `CAMPAIGN_DATA` usuwa WYŁĄCZNIE `campaign_contact_archive` (`purge_campaign_contact_archive`, por. `RetentionDataCategory`: „Zarchiwizowane dane kampanii"); aktywne rekordy `campaign_contact` nie są dotykane. Sformułowanie „kontaktów kampanii…, w tym archiwum" sugeruje szerszy zakres, a decyzja o nieodwracalnym usunięciu opiera się na tym opisie. Proponowana treść: „Zarchiwizowane rekordy kontaktów zakończonych kampanii wychodzących (archiwum)" (+ en/de/uk). Ponadto, dopóki `retention.campaign-archive.enabled=false` (BE-120), archiwum jest puste — opis/hint „Brak danych" jest wtedy poprawny, ale warto, by admin wiedział, skąd dane w archiwum się biorą (opcjonalnie).
- **DROBNE (pewne) · `summaryEligibleCountHint` / `columnRowsDeletedHint`** — tekst „suma różnych typów rekordów (np. kontakty, zdarzenia i wiadomości)" jest pokazywany dla WSZYSTKICH kategorii, także `TRANSCRIPTS`/`CAMPAIGN_DATA`, gdzie liczba dotyczy jednego/dwóch typów — wprowadza w błąd. Pokazywać hint tylko dla `CONTACT_INTERACTIONS` (analogicznie do `contactInteractionsNote`) albo uczynić tekst neutralnym.
- **DROBNE (a11y, pewne) · `data-retention.component.html` (`[title]` na `<p class="dr-summary-card__count">` i `<th>`)** — wskazówki dostępne wyłącznie przez natywny `title`: niedostępne z klawiatury, na urządzeniach dotykowych i dla części czytników ekranu. Zastąpić widoczną linią pomocniczą (`<small>`/`aria-describedby`) lub użyć istniejącego komponentu tooltipu projektu, jeśli jest.
- **DROBNE (spekulacja o utrzymaniu) · `purgeModal.contactInteractionsNote`** — statyczne zdanie „Załączniki zostaną trwale usunięte również z magazynu plików (S3)" jest prawdziwe przy `retention.purge.delete-messages=true` (domyślne w `application.yml`), ale fałszywe po wycofaniu flagi ENV (`RETENTION_PURGE_DELETE_MESSAGES=false`, ścieżka legacy tylko odcina referencje). Udokumentowana opcja wycofania powoduje wtedy rozjazd UI↔zachowanie; akceptowalne, o ile wycofanie jest rzadkie — rozważyć wystawienie flagi w DTO/`/api/retention`.
- **DROBNE (test) · `data-retention.component.spec.ts`** — `expect(descriptions.length).toBe(8)` jest kruche (dowolny nowy `.dr-category-description` łamie test); lepiej sprawdzać zawartość per kategoria. Tłumaczenia testowe nie zawierają kluczy `summaryEligibleCountHint`/`history.columnRowsDeletedHint` ani realnych plików JSON — brak testu parytetu kluczy 4 języków (obecnie tylko ręczne porównanie w PR); rozważyć prosty test Vitest porównujący zbiory kluczy `dataRetention.*` w `public/i18n/*.json`. Polyfill `HTMLDialogElement` w `beforeAll` jest poprawnie warunkowy.
- **DROBNE (CSS) · `data-retention.component.scss`** — `color: var(--text-2, var(--text-1))` — fallback do ciemniejszego koloru przy braku zmiennej; zmienne `--text-1/--text-2` istnieją w pliku, więc fallback zbędny.

### ✅ Positive Observations

- Spójne, kompletne i18n w 4 językach z poprawnymi diakrytykami (pl/de/uk), brak dziedziczonego problemu z brakującymi polskimi znakami.
- Dryf po BE-119 poprawnie wychwycony i naprawiony: `UNSUPPORTED_PURGE_CATEGORIES` = tylko `RECORDINGS` (zweryfikowane w `RetentionPurgeServiceImpl#validateSupportedCategory`), komentarze zaktualizowane.
- Nowy spec testuje zachowanie (stan przycisków `[false,true,false,false]` w DOM, widoczność noty tylko dla `CONTACT_INTERACTIONS`), nie tylko wywołania.
- Notatka w modalu poprawnie ostrzega o nieodwracalności usunięcia załączników z S3 przed potwierdzeniem.

### Summary

**Ocena: 4/5 ⭐** — czysta, kompletna zmiana zgodna z konwencjami (standalone, i18n 4 języków, prettier); do poprawy głównie treść opisu `CAMPAIGN_DATA` (sugeruje szerszy zakres niż faktycznie usuwany), ogólnikowe tooltipy dla kategorii jednotypowych i dostępność tooltipów opartych wyłącznie o `title`. Kryterium WP-4 (local-demo) pozostaje otwarte (zgodnie z ticketem).

---

## Follow-up: FE-110 / GdprAnonymizeModal — wspólny wzorzec frazy potwierdzenia dla modali destrukcyjnych — 2026-10-10 (tura 27, po WP-4)

### 🔧 Improvements & Suggestions

- **DROBNE (utrzymanie, pewne) · `purge-confirm-modal.component.ts`, `gdpr-anonymize-modal.component.ts`** — po poprawkach WP-4 oba modale niezależnie implementują tę samą logikę frazy potwierdzenia (tłumaczony klucz i18n, porównanie bez rozróżniania wielkości liter z `trim`, `confirmHint` z `{{ phrase }}`, blokada przycisku do zgodności). Każdy kolejny modal destrukcyjny będzie ją kopiował (i może powtórzyć błąd sztywnej frazy w jednym języku). Wyodrębnić wspólny komponent/dyrektywę (np. `cc-confirm-phrase-input` z inputem `phraseKey` i outputem `matches`) lub czystą funkcję `matchesConfirmPhrase(input, phrase)` w `shared/`, z jednym testem parytetu kluczy `*.confirmPhrase` w 4 językach. Follow-up, NIE założony jako ticket.
- **Weryfikacja wizualna POTWIERDZONA przez użytkownika 2026-10-10 (tura 28):** tabela „Polityki retencji” (wszystkie kolumny widoczne), tłumaczone frazy potwierdzenia w modalach purge i RODO oraz opisy kategorii działają.

---

## Review: FE-113 — okres archiwizacji kontaktów kampanii (commit 81c5561e: `campaign-archive-setting.component.{ts,html,scss,spec.ts}`, `retention.service.ts/.spec.ts`, `retention.model.ts`, `data-retention.component.{ts,html,spec.ts}`, i18n pl/en/de/uk) — 2026-10-18

### Zgodność z CLAUDE.md i kontraktem
- Standalone + `OnPush` + signals/`computed` + selektor `app-campaign-archive-setting` + brak NgModules: OK. `npx prettier --check` na zmienionych katalogach/plikach: czysto. Strona lazy i chroniona `roleGuard` (`roles: ['ADMIN']`), zgodnie z `@PreAuthorize("hasRole('ADMIN')")` kontrolera BE-151.
- Kontrakt BE-151: `CampaignArchiveSettingDto` (archiveAfterDays, isDefault, defaultDays, minDays, maxDays, warning?, updatedBy?, updatedAt?) i `CampaignArchivePreviewDto` (wszystkie 9 pól) zgodne 1:1; `updatedBy/updatedAt` poprawnie opcjonalne (pomijane przy null). Endpointy, parametr `archiveAfterDays`, `SKIP_ERROR_TOAST` na wszystkich trzech wywołaniach (brak podwójnego toasta — poprzednio powtarzający się błąd, tu uniknięty).
- i18n: 17 kluczy `campaignArchive.*` w pl/en/de/uk, test parzystości kluczy; `retry` i `common.cancel` istnieją we wszystkich 4 językach; polskie diakrytyki poprawne.

### Ustalenia (numerowane: waga / opis)

1. **[MAJOR] Polska (i angielska) pluralizacja w `confirmModal.previewResult`.** "{{ campaigns }} kampanii ({{ contacts }} kontaktów)" daje "1 kampanii", "1 kontaktów", "2 kampanii" (poprawnie "2 kampanie"), "3 kontaktów" ok, "22 kampanie" vs "22 kampanii" itd.; en: "1 campaigns". To powtarzający się antywzorzec projektu (patrz pamięć: Polish pluralization). Użyć ICU/pluralizacji Transloco (`messageformat`) albo sformułowania neutralnego, np. "Liczba kampanii: {{ campaigns }}, kontaktów: {{ contacts }}" (uk już ma taką formę "кампаній: N (контактів: M)" — spójne, bezpieczne). Dotyczy też `de` ("1 Kampagnen"). **[Poprawione w commicie `67c85f8c`.]**
2. **[MAJOR] Podgląd pokazuje sumę, nie przyrost.** Komunikat "Przy najbliższym przebiegu zostanie zarchiwizowanych: N kampanii" używa `campaignsToArchive`/`contactsToArchive` (łącznie przy nowym okresie), choć DTO ma `campaignsToArchiveAtCurrentDays`, `additionalCampaigns`, `additionalContacts`, `shortensPeriod` — wszystkie nieużyte. Kampanie, które i tak zostałyby zarchiwizowane przy obecnym okresie (np. job jeszcze nie przebiegł), są wliczone w "skutek zmiany", co zawyża skutek skracania i nie odpowiada pytaniu użytkownika "co zmienia moja decyzja". Pokazać przyrost ("dodatkowo X kampanii / Y kontaktów") plus ewentualnie "z czego Z i tak czeka na archiwizację przy obecnym okresie". Przynajmniej użyć `additional*` w przypadku `nothingToArchive` (obecnie 0/0 liczone na sumie: gdy `campaignsToArchiveAtCurrentDays > 0`, a przyrost = 0, komunikat "nic nie zostanie zarchiwizowane" byłby nieprawdziwy — dziś nie wystąpi tylko dlatego, że suma ≥ obecne, ale jest to niejawne założenie). **[Poprawione w commicie `67c85f8c`.]**
3. **[MAJOR, a11y] Dialog potwierdzenia — niedomknięte wymagania.** Dobre: natywny `<dialog>` + `showModal()` (pułapka fokusu, tło inert, Escape → `cancel` → `cancelConfirm()`), `aria-labelledby`/`aria-describedby`, `autofocus` na bezpiecznym "Anuluj". Braki: (a) wynik podglądu pojawia się przez podmianę węzła w `@switch` — `role="status"` jest tylko na stanie "loading", który znika; czytnik ekranu nie ogłosi wyniku. Zrobić jeden trwały kontener `aria-live="polite"` zawierający wszystkie stany podglądu; (b) destrukcyjne potwierdzenie bez `role="alertdialog"`; (c) brak testu Escape/fokusu (jsdom jest mockowany — patrz #7); (d) kliknięcie w backdrop nic nie robi (akceptowalne), ale warto świadomie to opisać. **[Poprawione w commicie `67c85f8c` (a11y: aria-live + alertdialog; brak dowodu przeglądarkowego dla Escape/fokusu).]**
4. **[MEDIUM] Wyścig odpowiedzi podglądu.** `openConfirm()` nie anuluje poprzedniej subskrypcji. Scenariusz: Zapisz(90) → Anuluj przed odpowiedzią → zmiana na 60 → Zapisz → spóźniona odpowiedź dla 90 nadpisze `preview` dla 60 (dialog pokaże liczby z innego okresu przy tekście "do 60 dni"). Poprawka: trzymać `Subscription`/użyć `Subject` + `switchMap`, anulować w `closeConfirm()`, i/lub odrzucać odpowiedź, gdy `dto.newDays !== parsedValue()`. Komponent nigdy nie weryfikuje `newDays`/`currentDays` z podglądu względem pola — a `currentDays` z backendu mógł się zmienić (inny admin) między załadowaniem a zapisem; tekst "z {{ from }}" bierze stary `setting().archiveAfterDays`, a nie `preview.currentDays`. **[Poprawione w commicie `67c85f8c`.]**
5. **[MEDIUM] `save()` nie jest idempotentne w trakcie otwierania dialogu.** `canSave` pozostaje true po pierwszym Enter/kliknięciu, więc szybkie podwójne wciśnięcie (`keydown.enter` na polu lub dwa kliknięcia przed renderem dialogu) wywoła `openConfirm()` dwa razy (dwa żądania podglądu, #4). Dodać `if (this.confirmOpen()) return;` w `save()`. **[Poprawione w commicie `67c85f8c`.]**
6. **[MEDIUM] Obsługa błędów — luki.** (a) 400 mapowane na `errorSaveValidation` — ok, ale nie ma testu 400; (b) 403 na GET pokazuje ogólne "nie udało się załadować" z przyciskiem Ponów, który nie ma sensu przy 403 (strona jest ADMIN-only, więc ryzyko niskie — uzasadnione, ale rozważyć rozróżnienie); (c) błąd PUT po potwierdzeniu: dialog jest już zamknięty (`closeConfirm()` przed `persist()`), komunikat pojawia się inline w sekcji pod polem — OK, ale użytkownik nie jest o tym informowany z miejsca dialogu; poza ekranem przy długiej stronie (sekcja nie robi `focus`/`scrollIntoView`; `role="alert"` ogłosi, ale widoczność nie). (d) 401/sesja — obsługa globalna, bez uwag. **[Poprawione w commicie `67c85f8c`.]**
7. **[MEDIUM, testy] Jakość specu.** Dobre: 12+ przypadków, `it.each` na wartości graniczne/nieprawidłowe, 422 i 403, brak toasta błędu, pokrycie stanu loading/error podglądu, parzystość kluczy i18n, spec serwisu sprawdza `SKIP_ERROR_TOAST`. Luki: (a) `HTMLDialogElement.showModal/close` zamockowane — nie testuje Escape (`cancel`), fokusu ani przywrócenia fokusu; (b) `component.save()` wołane bezpośrednio zamiast kliknięcia/Enter (nie testuje `keydown.enter` ani disabled przycisku w trakcie `saving`); (c) test "saves boundary/valid lengthening value" ma mylącą nazwę — dla `n=30` wpisuje 31 i oczekuje `toHaveBeenCalledWith(31)` przy odpowiedzi mocka `setting(30)`; przypadek `730` jest "wydłużeniem" tylko dzięki bazie 30; nie testuje górnej granicy jako skrócenia; (d) brak testów: stale-preview (#4), podwójne `save` (#5), 400, `updatedBy`, `warning` z API ignorowane; (e) test parzystości sprawdza tylko klucze, nie obecność placeholderów (`{{ min }}`, `{{ days }}`) w tłumaczeniach — literówka w parametrze w en/de/uk przeszłaby. **[Poprawione w commicie `67c85f8c` (testy komponentu 16→36).]**
8. **[MINOR] Pole liczbowe.** `type="number"` + `inputmode="numeric"` + ręczne `$any($event.target).value`: przy `type=number` przeglądarka zwraca `''` dla niepoprawnego tekstu (sam regex działa, ale testy "abc" w jsdom nie odzwierciedlają realnego zachowania Chrome — w Chrome nie da się wpisać "abc"). `$any` omija kontrolę typów — użyć `($event.target as HTMLInputElement).value` w metodzie lub `(input)="onInput(input.value)"` ze zmienną szablonową. `"1e2"` jest poprawną liczbą dla `type=number`, a regex `^\d+$` odrzuci ją z komunikatem — akceptowalne, ale warto wiedzieć. **[Poprawione w commicie `67c85f8c`.]**
9. **[MINOR] Format daty `'dd.MM.yyyy HH:mm'` zahardkodowany** niezależnie od języka (de/en/uk/pl) — sprawdzić zgodność z resztą aplikacji (data-retention.component używa jednego formatu?) i ewentualnie wydzielić wspólny pipe/format. `updatedBy` (UUID) nieprezentowane — świadome.
10. **[MINOR] Duplikacja stałych FALLBACK_*** (30/730/180) w komponencie — drugie źródło prawdy obok `minDays/maxDays` z API; akceptowalne jako stan przed pierwszym odczytem, ale wartości używane są dopiero po `setting() !== null` (`showValidationError`, `canSave`), więc fallback jest w praktyce martwy — usunąć albo skomentować.
11. **[MINOR] Pole `inputTouched` zadeklarowane po użyciu w `computed`** (`showValidationError` odwołuje się do `inputTouched` zdefiniowanego linię niżej). Działa (lazy), ale to pułapka przy refaktorze — przenieść deklarację wyżej.
12. **[INFO]** Nieużywane pola API (`warning`, `shortensPeriod`, `additional*`) — decyzja udokumentowana w modelu (tłumaczone ostrzeżenie zamiast tekstu z BE), ale patrz #2 dla `additional*`.

### Pozytywy
- Jeden toast sukcesu, błędy inline, `SKIP_ERROR_TOAST` w serwisie z komentarzem uzasadniającym; wydłużenie zapisuje od razu, skrócenie wymaga podglądu i potwierdzenia — rozsądny UX dla operacji nieodwracalnej.
- Błąd podglądu nie blokuje świadomego potwierdzenia, ale jest widoczny; `takeUntilDestroyed` na wszystkich subskrypcjach; `saving` blokuje podwójny zapis (`persist`/`confirmShorten`).
- Walidacja zakresu spójna z BE (30-730, całkowite); `aria-invalid`/`aria-describedby`/`role="alert"` na błędach.
- Test parzystości kluczy i18n w 4 językach, semantyka etykiety "dni od zakończenia" pilnowana w każdym języku.

### Co przed zamknięciem FE-113
- Wymagane: #1 (pluralizacja — albo forma neutralna), #2 (przyrost/spójność z `additional*`), #3a (live region dla wyniku podglądu), #4 + #5 (wyścig podglądu i podwójny `save`).
- Zalecane: #6c, #7 (testy: Escape/`cancel`, Enter, stale-preview, placeholdery), #8.
- Opcjonalne: #9-#11.

### Summary
**Ocena: 3.5/5** — czysta, zgodna z konwencjami i kontraktem BE-151 implementacja z dobrym UX potwierdzenia, ale komunikat skutku jest mylący (suma zamiast przyrostu, błędna pluralizacja), dialog nie ogłasza wyniku czytnikom ekranu, a asynchroniczny podgląd ma wyścig; testy nie pokrywają realnego zachowania `<dialog>`. Nie uruchamiałem testów ani przeglądarki (review statyczny).

---

## Review: Agent surface — hardening momentu połączenia przychodzącego (hotkeys, banner, ringing effect, dialogi, a11y) — 2026-10-21

Zakres: niezacommitowane zmiany w `frontend/` (25 zmodyfikowanych + nowe: `agent-hotkeys.service`, `agent-shortcuts-cheat-sheet`, `shared/utils/focus.util.ts`, 5 specyfikacji). Review statyczny, testów nie uruchamiałem.

### 🐛 Bugs / Critical Issues
- **[agent-hotkeys.service.ts:55 + incoming-call-alert.service.ts:87-104] (MAJOR, decyzja produktowa: NIE w obecnej formie)** Ctrl+Alt+Enter odbiera i `router.navigate(['/agent/desktop'])` z KAŻDEJ strony agenta. Na `agent-customers-tab` (`.html:114-123`) `<app-adhoc-email-modal>` i `<app-manual-callback-modal>` są pod `@if`, więc nawigacja niszczy komponent wraz z niewysłanym szkicem maila (edytor contenteditable, załączniki `PendingAttachment`) bez ostrzeżenia. Nie ma żadnego `canDeactivate` w aplikacji. Dodatkowo modal `showModal()` czyni banner `inert`, więc skrót jest jedyną drogą odebrania - ale kosztem utraty pracy. Poprawka: odbiór nie wymaga nawigacji (`SoftphoneService` jest rootowy). Gdy `document.querySelector('dialog[open]')` lub strona ma dirty form: odbierz, NIE nawiguj, zostaw trwały wskaźnik "Rozmowa w toku - przejdź do pulpitu" (chip w shellu) zamiast zdejmować banner (`dismissAlert()` linia ~100). Alternatywnie nawigacja dopiero po zamknięciu modala. Dopisać test (hotkey + otwarty dialog => brak `router.navigate`).
- **[incoming-call-banner.component.ts:23-25] (MAJOR)** `isVisible = computed(() => pendingAlert() !== null && !router.url.startsWith(...))` - `router.url` nie jest sygnałem, więc computed zależy tylko od `pendingAlert`. Alert utworzony na /agent/customers i późniejsza nawigacja ręczna na pulpit (menu, kliknięcie powiadomienia systemowego `incoming-call-alert.service.ts` ~`notification.onclick`) zostawia banner `role="alert"` WIDOCZNY na pulpicie, a alert odwrotnie (utworzony na pulpicie, ASYNC) pozostaje w pamięci. Skutek po tej zmianie: podwójne ogłoszenie czytnika (banner + sr-only `role="alert"` pulpitu), dzwonek gra dalej. Dopisane testy bannera nie pokrywają nawigacji (mockują stan). Poprawka: `url = toSignal(router.events.pipe(filter(e => e instanceof NavigationEnd), map(() => router.url)), {initialValue: router.url})`.
- **[incoming-call-alert.service.ts:376-401] (MAJOR)** ASYNC alert jest ustawiany także gdy agent jest na pulpicie (banner ukryty) i NIGDY nie jest zdejmowany, dopóki zakładka nie zostanie zamknięta (effect `setupAutoDismissEffect` sprawdza tylko istnienie taba). Agent, który już obsługuje ten kontakt, dostaje później "Nowy kontakt - Przejdź do kontaktu" po wyjściu na inną stronę (lub stale computed jak wyżej to maskuje niedeterministycznie). Poprawka: nie ustawiaj ASYNC alertu gdy `router.url` zaczyna się od `/agent/desktop`, i/lub dismiss gdy ten tab staje się `isActive` na pulpicie.
- **[disposition-panel.component.html:4 `(cancel)="$event.preventDefault()"`] (MAJOR, do weryfikacji w Chrome)** W Chromium (CloseWatcher) drugie kolejne żądanie zamknięcia bez aktywacji użytkownika (Esc nie jest aktywacją) nie jest anulowalne: dwukrotny Esc zamknie `<dialog>` natywnie, mimo `preventDefault()`. Wtedy ACW można ominąć, a stan komponentu rozjeżdża się z DOM. `dialog-escape.spec.ts:152` testuje tylko syntetyczny `cancel` w jsdom, więc tego nie wykryje. Poprawka: na `(close)` ponownie wywołać `showModal()` gdy tab nadal `WRAPPING`, lub `keydown.escape` z `preventDefault()` na dialogu (keydown jest zawsze anulowalny).
- **[agent-hotkeys.service.ts:56-66 vs agent-desktop.component.ts:~233-320] (MAJOR/do potwierdzenia)** Maszyna stanów połączenia (ENDED => AFTER_CONTACT + `markAsWrapping`; ACTIVE => BUSY) żyje w efektach `AgentDesktopComponent`, a skróty działają globalnie. Ctrl+Alt+End/M na stronie spoza pulpitu zmienia sesję bez tych efektów. Efekty odpalą się po montażu pulpitu tylko jeśli sesja nadal ma stan ENDED/ACTIVE; jeśli sesja zostanie wyczyszczona do `null` wcześniej, ACW/disposition przepada. Sprawdzić czy ENDED jest trwały do czasu dispositioning; docelowo przenieść te efekty do rootowego serwisu. Analogicznie `answerRingingCall()` ustawia ACTIVE przed zamontowaniem pulpitu: agent nie jest BUSY do czasu nawigacji (okno wyścigu z dialerem).
- **[incoming-call-alert.service.ts:107-121 vs softphone.component.ts:126 `reject()`] (MINOR-MAJOR)** Niespójność: odrzucenie skrótem/bannerem zamyka tab PHONE (`closeTab`), a przycisk "Odrzuć" w softphonie (`softphone.reject()` => `rejectCall()`) tab zostawia. Ten sam użytkownik dostaje dwa różne zachowania. Wynieść zamknięcie taba do jednego miejsca (np. `SoftphoneComponent.reject()` wywołuje `alerts.rejectRingingCall()`), zamiast duplikować logikę.

### ⚠️ Security Concerns
- **[agent-shortcuts.model.ts:14 / agent-hotkeys.service.ts:59]** Ctrl+Alt+End to w sesjach RDP/Citrix/VDI (typowe dla contact center) sekwencja Ctrl+Alt+Del - skrót "rozłącz" będzie przechwycony przez klienta zdalnego pulpitu lub wywoła ekran bezpieczeństwa hosta. Na Macu brak klawisza End. Wybrać inny kod (np. Ctrl+Alt+Backspace/H) lub zrobić skróty konfigurowalne. Poza tym brak: PII/XSS (cheat sheet i alert korzystają z interpolacji, brak `innerHTML`).

### 🏗️ Architecture / Pattern Violations
- **[agent-hotkeys.service.ts:51]** Opis (i nazwa testu `agent-hotkeys.service.spec.ts:131`) mówi, że AltGr jest "jawnie ignorowany", a kod tylko NIE wiąże liter. Nie ma `event.getModifierState('AltGraph')`. Na układach, gdzie AltGr+M lub AltGr+Enter generuje znak (np. niektóre układy z AltGr+M = µ), skrót "wycisz" wygra z pisaniem. Dodać `if (event.getModifierState?.('AltGraph')) return;` i test dla `KeyM` z AltGraph. Obecny test sprawdza wyłącznie klawisze, których i tak nie ma w `switch`, więc jest tautologiczny.
- **[incoming-call-alert.service.ts:376-401 + agent-desktop.component.ts:~358-365]** Duplikacja otwierania tabów między serwisem a pulpitem to teraz dwa źródła prawdy z kolejnością zależną od kolejności subskrypcji WS. Działa (oba pomijają, gdy tab istnieje), ale komunikat o limicie jest tłumiony po stronie serwisu na podstawie `router.url`, więc na pulpicie zależy od tego, że pulpit zdąży ze swoim bannerem. Lepiej: jedyny właściciel (serwis), a pulpit tylko reaguje na `tabStore`.
- **[agent-desktop.component.ts:~360]** Nowy `notifications.info(payload.customerName)` przy istniejącym tabie wywoła toast także gdy tab już został otwarty przez ten sam event (zamierzone), ale też przy ponownym dostarczeniu tego samego CONTACT_ASSIGNED (WS reconnect) - bez deduplikacji.
- **[adhoc-email-modal.component.ts:32 + 310 `onEscapeKey` oraz `(cancel)` w html]** Ta modalka ma teraz dwa mechanizmy Esc: globalny `document:keydown.escape` (zamyka modal nawet gdy fokus jest poza nim, i zgubi szkic bez potwierdzenia) oraz nowe `(cancel)`. Zostawić jeden (`(cancel)`), usunąć host binding.
- **[shared/utils/focus.util.ts:rememberFocus + pola klas w 5 modalach]** `rememberFocus()` przy tworzeniu komponentu (pole klasy) działa tylko, gdy modal jest tworzony przez `@if` po kliknięciu (tak jest w `agent-customers-tab.component.html`). Jeśli któryś z 5 dialogów zostanie kiedyś osadzony bez `@if`, zapamięta `<body>`. Udokumentować ograniczenie w `focus.util.ts`.

### 🔧 Improvements & Suggestions
- **[agent-desktop.component.ts:264-293 ringingEffect]** Poprawne: efekt kluczowany na `computed` `sessionState`, więc nie odpala się na tikach `duration`; zapisy w `untracked`, brak pętli; `afterNextRender` z `injector` jest właściwy. Luki: (a) przejście RINGING => RINGING (nowy dzwoniący bez pośredniego `null`) nie odpali ponownie - dziś chroni tylko limit MAX_PHONE; (b) ogłoszenie korzysta z `session.customerName` z chwili RINGING (zwykle jeszcze "Nieznany"/numer przed wzbogaceniem CLI, 100-500 ms później), a bez `who` zostaje "Połączenie przychodzące: " z wiszącym dwukropkiem (`:278`); (c) `afterNextRender` fokusuje element także gdy otwarty jest modal `showModal()` (inert) - cichy no-op, ale kalendarz i tab i tak są przełączane pod modalem.
- **[incoming-call-banner.component.html:2 + incoming-call-alert.service.ts:269,421]** `role="alert"` + późniejsza zmiana `customerName` (wzbogacenie CLI) = czytnik ogłasza cały banner drugi raz (alert ma domyślnie `aria-atomic=true`). Wymóg "ogłosić raz": ogłaszać z oddzielnego, stabilnego regionu, a nazwę aktualizować poza live regionem lub `aria-live="off"` na wewnętrznym bloku.
- **[agent-hotkeys.service.ts:72-81]** Esc zamyka cheat sheet z dowolnego miejsca, także gdy fokus jest w menu statusu lub w otwartym dialogu (zamknie obie rzeczy jednym Esc). `?` otwiera nie-modalny arkusz pod otwartym `showModal()` (top layer przykryje `z-index: 8000`, a `.focus()` na panelu nie zadziała - inert). Zablokować `?` gdy `dialog[open]`.
- **[agent-desktop.component.html: przycisk skrótów]** Brak `aria-controls`/`aria-haspopup="dialog"`; przycisk istnieje tylko na pulpicie, a `?` działa wszędzie - dodać wejście w innych stronach agenta lub w nagłówku shella.
- **[agent-desktop.component.ts:onTabKeydown]** Strzałki wywołują `tabStore.setActiveTab` bezpośrednio, ale gdy aktywny jest widok kalendarza (`calendarTabActive`), zakładka nie zamyka kalendarza (to samo robi kliknięcie, więc spójne, ale "selection follows focus" jest tu pozorne). `tabindex` oparty na `activeTab()?.id` pozostawia pasek bez żadnej tabbable zakładki, gdy `activeTab()` jest `null`.
- **[onStatusMenuKeydown]** Poprawny wzorzec menu button (strzałki, Home/End, Esc zwraca fokus, Tab zamyka). Brak type-ahead (opcjonalnie). Overlay `status-menu-overlay` kliknięciem nie zwraca fokusu (`closeStatusMenu()` bez `true`) - fokus ginie, bo element menu znika.
- **[agent-shortcuts-cheat-sheet.component.scss:15]** `box-shadow: var(--shadow-lg)` na panelu, który przykrywa treść - zgodne z "cień tylko gdy coś przykrywa", ale DESIGN.md wskazuje `--shadow-pop` dla menu/popoverów; `--shadow-lg` jest dla "dużych paneli". Zmienić na `--shadow-pop`. Tokeny kolorów OK (brak hex; `--accent-fg` to token). Banner `fill="white"` w SVG to dług sprzed zmiany.
- **i18n:** komplet nowych kluczy (`incomingCall.labelAsync/goToContact/hide`, `desktop.ringingAnnouncement(+Queue)`, `shortcuts.*`) obecny w pl/en/de/uk, diakrytyki poprawne. Martwe klucze w 4 plikach: `agent.incomingCall.dismiss` (nieużywany; wcześniej banner miał na sztywno `aria-label="Zamknij"`) oraz `agent.incomingCall.goToDesktop` (nieużywany po zmianie). Usunąć oba.
- **Testy:** `incoming-call-alert.service.spec.ts` nie pokrywa: odbioru gdy nadejdzie dopiero potem połączenie Twilio, wyścigu ASYNC vs PHONE w drugą stronę (PHONE nadpisuje ASYNC - tak, ale po zakończeniu rozmowy ASYNC przepada), dedup przy pulpicie. `agent-hotkeys.service.spec.ts` nie testuje `event.repeat`, `isComposing`, ani `Ctrl+Alt+End` w stanie `ON_HOLD`. `dialog-escape.spec.ts` testuje syntetyczne `cancel`, nie realne zachowanie Chromium (patrz disposition). Brak testu nawigacji bannera (patrz `isVisible`).

### ✅ Positive Observations
- Listener hotkeys rejestrowany raz, sprzątany przez `DestroyRef.onDestroy`; serwis dostarczony na poziomie `AgentShellComponent`, nie root - dobry zasięg życia; test sprzątania istnieje.
- `preventDefault()` tylko gdy akcja faktycznie się wykonała; dopasowanie po `event.code` (niezależne od układu), `repeat`/`isComposing` odfiltrowane.
- `answerRingingCall()` poprawnie obsługuje wyścig z Twilio: `SoftphoneService.handleIncomingCall` auto-akceptuje, gdy sesja jest już ACTIVE (`softphone.service.ts:~176-186`), a `answerCall()` akceptuje zapamiętane `activeCall`. Zwracane `boolean` pozwala `preventDefault` tylko przy faktycznym skutku.
- ASYNC nie nadpisuje dzwoniącego PHONE alertu (`incoming-call-alert.service.ts:~391`); dzwonek i powiadomienie systemowe tylko dla PHONE.
- Wzorzec WAI-ARIA menu (`menuitemradio`, `aria-checked`, roving fokus, powrót fokusu) i tabs (roving tabindex, zignorowanie klawiszy z zagnieżdżonego przycisku zamknięcia) zrealizowany poprawnie; `viewChild`/`viewChildren` sygnałowe, OnPush zachowany.
- `onNativeCancel` w 4 modalach kieruje natywny Esc przez tę samą ścieżkę co "Anuluj", więc outputy i stan się nie rozjeżdżają; `rememberFocus` z `isConnected` jest bezpieczne.
- Tokeny OKLCH zamiast hex, brak cienia w stanie spoczynku bannera.

### Podsumowanie priorytetów
- **Krytyczne:** brak (nie ma utraty danych backendowych ani luki bezpieczeństwa).
- **Major:** (1) Ctrl+Alt+Enter + nawigacja niszczy szkic maila/callbacku; (2) `isVisible` nie reaguje na nawigację (stale banner, podwójne ogłoszenie); (3) ASYNC alert ustawiany na pulpicie i nigdy nie zdejmowany; (4) `preventDefault` na `cancel` w disposition nie wytrzyma drugiego Esc w Chromium; (5) efekty ACW/BUSY uwiązane do pulpitu przy globalnych skrótach; (6) Ctrl+Alt+End koliduje z Ctrl+Alt+Del w RDP/VDI.
- **Minor:** brak jawnego `AltGraph`, tautologiczny test AltGr, podwójne ogłoszenie przy wzbogaceniu nazwy, niespójne reject (tab zamykany tylko skrótem/bannerem), podwójny mechanizm Esc w adhoc-email, `--shadow-lg` vs `--shadow-pop`, martwe klucze i18n `dismiss`/`goToDesktop`, luki w testach.

### Summary
**Ocena: 3.5/5** - dobrze zbudowane a11y (menu/tabs, live region, cleanup listenerów, poprawne efekty sygnałowe) i spójne i18n w 4 językach, ale globalny skrót odbioru z nawigacją może po cichu zniszczyć niezapisaną pracę, a stan widoczności bannera i sprzątanie ASYNC alertów są niepoprawne reaktywnie.

---

## Review: FE-115 (kontrast tokenów) + FE-117 (landmarki i fokus) — 2026-10-23

Zakres: niezacommitowane zmiany na `feature/epic-32-agent-ux-a11y` (styles.scss, DESIGN.md, design.json, agent-desktop.html, breadcrumb.service, agent.routes, 3x SCSS fokusu, 2 nowe specy). Kontrasty zweryfikowane skryptem `c.py` (zgodne z deklaracjami w DESIGN.md: on-fill 4,87/5,32/5,20 jasny, 6,32–7,75 ciemny; text-muted min 4,89 jasny / 5,71 ciemny; border-control min 3,72 jasny / 3,34 ciemny).

### 🐛 Bugs / Critical Issues
- **app-shell.component.html:14-16 / app-shell.component.scss:55-61 (FE-117)** Po `hideBreadcrumbs` komponent `cc-breadcrumbs` renderuje nic, ale wrapper `.shell__breadcrumbs` zostaje (`min-height: 34px`, padding, `border-bottom`, tło). Na `/agent/desktop` zostaje więc pusty pasek z linią — kryterium "breadcrumb nie pojawia się" jest spełnione tylko dla `<nav>`, wizualnie regresja. Fix: warunkowo renderować wrapper (`@if (breadcrumbService.breadcrumbs().length)` w shellu) albo przenieść styl wrappera do `.breadcrumbs`.
- **app-shell.component.scss:14 (FE-115/117)** `.skip-link` ma `color: #ffffff` na `background: var(--accent)`. W ciemnym motywie accent to 70% L, więc biały tekst ma ok. 2,9:1 (poniżej 4,5:1) — dokładnie klasa błędu, którą naprawia FE-115. Fix: `color: var(--on-accent)`.

### ⚠️ Security Concerns
_None identified._

### 🏗️ Architecture / Pattern Violations
- **app-shell.component.html:2 (WP-2, FE-117)** Tekst skip-linku "Przejdz do tresci" jest na sztywno, bez diakrytyków i bez i18n (aplikacja ma 4 języki). Ticket dotyka tego elementu (cel `#main-content`, test skip-linku), więc to naruszenie WP-2 w zakresie FE-117. Fix: klucz transloco (np. `a11y.skipToContent`) w 4 plikach języków + "Przejdź do treści".
- **styles.scss:81-83,139-141 (FE-115)** Tokeny `--on-danger` i `--on-success` są zdefiniowane, ale nie ma żadnego konsumenta (grep: 0 użyć). Teksty na `--danger`/`--success` nadal używają `--accent-fg` (np. incoming-call-banner.component.scss:15 tekst na `--danger`). Działa dziś tylko dlatego, że wszystkie trzy `on-*` mają tę samą wartość. Zmigrować te użycia albo nie dodawać martwych tokenów (FE-116 może to zrobić — odnotować).
- **email-contact.component.scss:410-416, adhoc-email-modal.component.scss:358-364 (FE-117)** Zagnieżdżony `&:focus-visible` wstawiony w środek deklaracji; kolejne deklaracje (`font-size`, `color`, `overflow-y`…) po regule zagnieżdżonej wywołują ostrzeżenie `mixed-decls` w Dart Sass 1.97 (zmiana semantyki kolejności). Przenieść blok na koniec reguły.

### 🔧 Improvements & Suggestions
- **styles.scss:240-246 (FE-115)** `border-color: var(--border-control)` w globalnej regule `select, input, textarea` jest bezpieczna: brak Angular Material (nie ma w package.json), natywny checkbox/radio ignoruje `border-color` bez `appearance:none`, a komponenty z własnym `border: … var(--border-1/2)` (specyficzność klasy) i tak nadpisują regułę elementową. Skutek uboczny: reguła realnie działa tylko na niestylowane inputy; kryterium "obramowania kontrolek >= 3:1" nie jest więc spełnione dla większości kontrolek, które mają własny `--border-1/--border-2` (np. login, queue-assignment-panel, routing-rule-form). Dopisać w notatce zakres i/lub wskazać FE-116/FE-124 do migracji; sprawdzić w przeglądarce.
- **styles.scss:32-34 (FE-115)** Warstwa legacy `--color-text-*`: `secondary`/`muted` przepisane na oklch (spójnie z tokenami), `--color-text-primary` zostaje hex `#1e293b` — OK kontrastowo, ale mieszanie hex/oklch w jednej warstwie; drobna niespójność z Token-Only Rule, do wygaszenia w FE-116.
- **styles.scss (FE-115) warianty hover/soft** 205 użyć `color-mix(... var(--accent|danger|success) ...)` — to mieszanie w oklch z procentami (tło przezroczyste/black), więc ściemnienie accenta (58→55, danger 60→55, success 58→52) skaluje je proporcjonalnie, bez rozjazdu; `--accent-soft`/`-text` bez zmian (accent-text 45% vs accent 55% — hierarchia zachowana). Nie znalazłem miejsca, które by się psuło; zalecany przegląd wizualny hover/active (login.component.scss:239 `accent 85% black` jest teraz ciemniejszy niż wcześniej, nadal >= 4,5:1 z białym).
- **incoming-call-banner.component.scss:58-62 (FE-115)** CTA: `background: var(--accent-fg)` + `color: var(--danger)` — w jasnym motywie 5,32:1, w ciemnym graphite-na-danger-tekst: poprawne, ale semantycznie `--on-danger`. Dotyczy tylko spójności nazw.
- **breadcrumb.service.ts:40 (FE-117)** `hideBreadcrumbs` działa poprawnie także dla dzieci `desktop` (zwrot `[]` przed rekurencją i odrzucenie nagromadzonych elementów rodzica). Uwaga: Angular domyślnie dziedziczy `data` do dzieci tras bez komponentu/pathless — flaga na takim węźle ukryje breadcrumby całego poddrzewa; warto to wpisać w komentarz przy flagę. Dodać krótki komentarz/JSDoc oraz test dla trasy zagnieżdżonej (dziecko `desktop`).
- **agent-desktop.component.html:259 (FE-117)** `<section aria-label>` jest poprawną landmarką (region). Etykieta `agent.desktop.activeContactsLabel` ("aktywne kontakty") nie opisuje widoku kalendarza, który renderuje się w tej samej sekcji (`calendarTabActive()`); rozważyć etykietę dynamiczną. Sprawdzić selektory SCSS `main` po usunięciu drugiego `<main>` (grep: brak selektorów `main` poza `__main`; `.desktop__main` zachowany — OK).
- **Fokus ring (FE-117)** `2px solid var(--accent)`: jasny 4,87:1 na bg-surface, ciemny accent 70% L na ciemnych powierzchniach > 3:1 — spełnia kryterium. `outline-offset: -2px` poprawne przy `overflow-y: auto` (ring nie jest ucinany). `border-radius: 0` przy edytorach zbędnie nadpisuje globalne 4px; opcjonalnie usunąć.
- **Testy (FE-117)** `breadcrumb.service.spec.ts` — sensowny (ścieżka z flagą i bez, asercja na etykietach). `app-shell.component.spec.ts` sprawdza tylko powłokę ze stubami: kryterium ticketu ("jeden `<main>` w powłoce + pulpicie") nie jest pokryte — brak renderu `AgentDesktopComponent` (ciężki, ale test `querySelectorAll('main')` na jego HTML/szablonie mógłby być prostą asercją). Test nie dowodzi, że `section` nie zostanie z powrotem zamieniony na `main` w pulpicie. Brak testów fokusu (SCSS — akceptowalne, ale kryterium wymaga sprawdzenia w przeglądarce — brak śladu w diffie).
- **Spójność dokumentacji (FE-115)** Wartości w DESIGN.md, design.json i styles.scss są zgodne (text-2/3/muted, border-control, accent, success, danger, accent-fg). Drobiazg: `accent-fg` w DESIGN.md/design.json zmienione z `#ffffff` na `oklch(100% 0 0)` bez potrzeby (wartość identyczna); design.json nie zawiera nowych tokenów `on-accent/on-danger/on-success` (DESIGN.md je opisuje w prozie, ale nie w YAML `colors`) — dopisać dla pełnej synchronizacji (kryterium AC5). `border-2` przemianowany "Linia pomocnicza" — OK.
- **WP-7 (impeccable)** W diffie brak śladu użycia skilla impeccable (poza tym, że DESIGN.md/design.json zostały zaktualizowane w jego formacie i dodana reguła "Contrast Floor Rule"). Nie da się tego zweryfikować z kodu; potwierdzić w notatce wykonania.
- **Notatka wykonania / tabela przed-po (AC1)** Nie ma jej w przeglądanym diffie (TASKS-FRONTEND.md poza zakresem) — upewnić się, że jest dopisana.

### ✅ Positive Observations
- Wartości tokenów policzone skryptem OKLCH→WCAG i zgodne z deklaracjami; hierarchia text-1/2/3/muted zachowana (różnice w 42/47/51% L), dark-mode text-muted podniesiony z ~2,8 do >= 5,7:1.
- `--accent-fg` zachowany jako alias `--on-accent` — brak zmiany dla ~55 istniejących użyć; poprawne w obu motywach (ciemny tekst na jaśniejszym akcencie).
- Osobny `--border-control` zamiast zaostrzania `--border-1` — karty i tabele zachowują subtelność.
- `hideBreadcrumbs` jako deklaratywna flaga trasy, minimalny diff, test obejmuje ścieżkę pozytywną i regresyjną.
- Fokus z `outline-offset: -2px` poprawnie dobrany do kontenerów z `overflow`.

### Wymagane (przed merge)
1. app-shell.component.html:14 / .scss:55 — pusty pasek `.shell__breadcrumbs` na `/agent/desktop`.
2. app-shell.component.scss:14 — skip-link `#fff` na accent w ciemnym motywie (~2,9:1) → `var(--on-accent)`.
3. app-shell.component.html:2 — skip-link bez i18n/diakrytyków (WP-2).

### Zalecane
1. email-contact.component.scss:410, adhoc-email-modal.component.scss:358 — przenieść `&:focus-visible` na koniec reguły (mixed-decls).
2. Zmigrować użycia na `--on-danger`/`--on-success` lub usunąć martwe tokeny; dopisać `on-*` do YAML w DESIGN.md/design.json.
3. Zakres `--border-control` realnie ogranicza się do niestylowanych inputów — udokumentować w notatce / FE-116.
4. Rozszerzyć test landmarków o pulpit agenta i test `hideBreadcrumbs` dla trasy zagnieżdżonej.
5. Przegląd w przeglądarce (agent/supervisor/admin, oba motywy) — AC Lamp Rule i fokus — brak śladu w diffie.

### Opcjonalne
1. Dynamiczna etykieta `section` (kalendarz vs kontakty).
2. Usunąć zbędne `border-radius: 0` w fokusach edytorów; `accent-fg` bez zmiany `#fff` → `oklch(100% 0 0)`.
3. Komentarz przy `hideBreadcrumbs` o dziedziczeniu `data`.

### Summary
**Ocena: 4/5** — poprawne, zweryfikowane skryptem wartości tokenów i minimalne, trafne zmiany landmarków/fokusu, ale zostaje pusty pasek breadcrumbów, skip-link z białym tekstem na jasnym akcencie w ciemnym motywie i brak i18n skip-linku, a testy nie pokrywają pulpitu agenta.

---

## Review: FE-116 (palety → tokeny, Lamp Rule, `--border-control`, `--on-*`) + FE-118 (skala typografii) — niezacommitowane zmiany — 2026-10-23

Zakres: `git diff` (79 plików frontend + DESIGN.md + design.json) + nowy `agent-status.model.spec.ts`. Kontrast liczony `c.py` + własnym skryptem (`r1.py`) na wartościach ze `styles.scss`.

### 🐛 Bugs / Critical Issues
- **Hover ramki kontrolki jest JAŚNIEJSZY niż stan spoczynku (regresja kontrastu/migotanie).** Po migracji baza to `--border-control` (3,3–3,9:1), a hover nadal `--border-strong` (1,8–2,0:1) lub `--border-2` (1,4–1,5:1). Skrypt zamienił tylko część hoverów (na `--text-muted`), reszta została: `add-break-modal.component.scss:268,299,329,480,631`, `agent-calendar.component.scss:67`, `social-contact.component.scss:149`, `disposition-panel.component.scss:175,202`, `reschedule-callback-modal.component.scss:233,264,294,459`, `schedule-inbound-callback-modal.component.scss:310,392,458`, `manual-callback-modal.component.scss:284,366,432`, `adhoc-email-modal.component.scss:303,451,507`, `softphone.component.scss:375,654`, `email-contact.component.scss:276`, `language-switcher.component.scss:28`, `contact-detail-modal.component.scss:548`, `routing-rules.component.scss:75,335`, `disposition-list-editor.component.scss:87`, `agent-customer-card.component.ts:190,294,319`. Fix: jeden token `--border-control-hover` (np. = `--text-muted`) w `styles.scss` i grep `border-color: var(--border-(2|strong)` w plikach, w których baza to `--border-control`.
- **Pominięte kontrolki (nadal `--border-1`, AC „brak border-1/2/strong na kontrolkach” niespełnione):** `top-navbar.component.scss:403` (`.theme-switcher` — przycisk), `ai-summary-panel.component.scss:38` (toggle), `adhoc-email-modal.component.scss:677` (`.btn-attach`, dashed), `twilio-config.component.scss:300` i `ai-config.component.scss:278` (`.btn-outline`), `reports-placeholder.component.scss:150`, `contacts-report.component.scss:148` (przyciski paginacji), `routing-rules.component.scss:149` (`.day-chip` — sprawdzić czy klikalny; sąsiedni `.day-btn` w `routing-rule-form` został zmigrowany), `add-break-modal.component.scss:663` (menu — kontener, OK).
- **Fałszywe trafienie skryptu:** `top-navbar.component.scss:133` `.navbar__user-chip` to `<div>` (html:214), element informacyjny, nie kontrolka — `--border-control` robi z niego „pole”. Cofnąć na `--border-1`. Drugorzędnie: `disposition-panel.component.scss:327` `.disp-card` jest klikalnym przyciskiem-opcją, więc trafienie jest poprawne (nie karta). Pozostałe ~138 trafień z listy (inputy/selecty/textarea/`.btn-*`/`.icon-btn`/`.day-btn`/checkbox/paginacja/`.attachment-chip` będący `<button>`) są uzasadnione; nie znalazłem kart, tabel ani separatorów objętych zamianą.
- **`data-retention.component.scss:492-493`:** `background: var(--danger-text); color: #fff;` — w ciemnym motywie `--danger-text` jest jasny (82% L), biały tekst ≈ 1,5:1. Skrypt (b) go ominął (wzorzec `--danger-text`). Zmienić na `--danger` + `--on-danger` oraz `0.6875rem` → `var(--fs-2xs)`.
- **(d) listboxy — poprawka martwa:** `admin-user-form/queue-form/user-form` dostały `:focus-visible` na `.skill-dropdown__item`, ale `<li role="option">` nie ma `tabindex`, a obsługa to `(mousedown)` (html:186-196) — fokus tam nigdy nie trafi, a opcje są nieosiągalne z klawiatury. AC „listboxy mają widoczny :focus-visible” spełnione tylko formalnie. Wzorzec z FE-117 (`.autocomplete-item`): `aria-activedescendant` + klasa `--active` sterowana strzałkami w `onSkillInputKeydown`, albo przynajmniej `tabindex="-1"` + Enter/Space. Decyzja: zrobić naprawdę (S) albo usunąć martwy CSS i zostawić wpis w FE-119/FE-124.

### ⚠️ Security Concerns
- _None identified._ Uwaga higieniczna: w katalogu głównym leży nieśledzony `contact_center_pre_v101-110.dump` (1,2 MB, nie ignorowany przez `.gitignore`) — dump bazy może zawierać dane; nie dodawać do commita (`git add` selektywnie), ewentualnie dopisać do `.gitignore`.

### 🏗️ Architecture / Pattern Violations
- **Lamp Rule (DESIGN.md:178) — kalendarz:** `agent-calendar.component.scss` kategorie zdarzeń: `--campaign` → `accent-soft/accent-text` (kategoria danych = dekoracja akcentem; akcent tylko akcja/aktywność/fokus/zaznaczenie). Zamienić na `neutral` albo `violet`/`warning` zgodnie z tabelą kanałów; `--callback` na `violet` koliduje z DESIGN.md:161 (violet = e-mail/„przekazany”, „kolor rozróżniający”) — rozszerzyć opis violet w DESIGN.md albo wybrać inny ton. `--selected` ring na `--accent` jest OK (zaznaczenie).
- **Lamp Rule — pozostałe zmiany zgodne:** przycisk główny „Dodaj przerwę” na `--accent` + `--on-accent` (akcja główna) — OK; FAB kalendarza na `--accent` — OK jako główna akcja strony; cień `--shadow-lg` na FAB zgodny z Flat-at-Rest (element pływa nad treścią), ale `hover → --shadow-pop` + `filter: brightness(.92)` na `--on-accent` nie ma testu kontrastu — kosmetyka. Nagłówek modala bez koloru: neutralny `--bg-subtle`; ikona w `warning-soft` jest dekoracją semantyczną (przerwa = warning) — akceptowalne, ale najbardziej zgodne z Lamp Rule byłaby ikona w `--text-2`.
- **Hover `--text-muted` jako kolor ramki** (28 miejsc): kontrast poprawny (5,7:1 vs `bg-surface` jasny, 6,2:1 ciemny), kierunek (ciemniej niż spoczynek) sensowny, ale token tekstowy użyty jako kolor krawędzi łamie semantykę The Triad/Token-Only i zrywa spójność (część plików ma `--border-strong`). Wprowadzić dedykowany token (patrz wyżej).
- **Podwójne ramki:** nie znalazłem miejsc, gdzie `border-control` dołożył ramkę obok istniejącej (zamiana tylko wartości `border`). `agent-calendar:114+150` (kontener + `border-right` między przyciskami segmentu) jest spójne.
- **Model statusów — API:** zmiana `color/bgColor → tone` nie zostawiła konsumentów: grep w całym `frontend/src` (ts/html) — jedyny konsument to `agent-desktop.component.{ts,html}`; supervisor/monitoring nie importuje `AGENT_STATUS_CONFIG`. Mapowanie tonów w `[data-status-tone]` zadziała (selektory enkapsulowane, atrybut jest na `.status-btn` i `.status-menu__item` w tym samym szablonie). `status-btn` zachowuje etykietę + ikonę (WCAG 1.4.1).
- **Tests:** `agent-status.model.spec.ts:20-22` — test „nie używa akcentu” jest tautologią (`'accent' as AgentStatusTone` jest rzutowaniem poza typ, wynik zawsze true; typ już to gwarantuje). Zastąpić testem, że zbiór tonów ⊆ {success, danger, warning, violet, neutral} albo usunąć. Brak testu spinającego `tone` z blokiem `[data-status-tone]` w SCSS (literówka w tonie = brak koloru po cichu) — opcjonalnie prosty test czytający scss lub snapshot komponentu.

### 🔧 Improvements & Suggestions
- **Kontrast nowych par (zmierzony):** `--on-warning` na `--warning`: 6,32:1 jasny / 9,61:1 ciemny (`.ws-banner`, wymóg AC ≥ 4,5 spełniony). Triady pigułek (`X-text` na `X-soft`): success 6,65/7,94; danger 6,16/6,96; warning 5,36/7,26; violet 6,81/7,77; neutral 7,72/7,81 — wszystko ≥ AA w obu motywach; `violet-text` na `bg-surface` 7,92/9,89. Toasty (`X-text` na `X-soft`): success/danger/warning/info ≥ 6,1:1 jasny, ≥ 6,9:1 ciemny; obramowanie toastu to `color-mix(… 45%, transparent)` — dekoracyjne (komunikat niesie tekst + glif), więc 3:1 nie jest wymagane. Usunięcie `border-left: 4px` z toastów — trafne (zakaz bocznego paska). Ramka `.status-btn` na `tone-text` — wysoki kontrast.
- **Badge platform `social-contact.component.ts:168-176` + `.scss:263`:** `#25d366` + biała litera ≈ 1,98:1 (WhatsApp), `#1877f2` ≈ 4,3:1, `#c13584` ≈ 5,2:1, a wymóg dla tekstu „WA/FB/IG” to 4,5:1. Rekomendacja: porzucić kolor marki jako tło tekstu — badge na `--neutral-soft` + `--neutral-text` (tekst 7,7:1), a kolor platformy jako ikona/kropka 8 px (znak marki jest nośnikiem identyfikacji, tekst WA/FB/IG nośnikiem informacji). Wersja minimalna: dla WhatsApp tekst `oklch(15% 0.02 250)` (9,9:1). Komentarz „platform brand fills come from the model” jest nieprawdziwy — kolory są w komponencie TS, nie w modelu. Dodatkowo hex w TS omija Token-Only Rule.
- **Pozostałe literały hex w powierzchni agenta, nieobjęte AC lecz „jasne plamy”:** `transfer-queue-list.component.scss:130-137` (`#fff3e0/#e65100`, `#e8f5e9/#2e7d32` — plik był dotykany, pigułki jasne w ciemnym motywie), awatary z gradientem accent→violet i `color: #fff`: `agent-desktop.component.scss:985`, `customer-panel.component.scss:139`, `softphone.component.scss:131`, `top-navbar.component.scss:155` — w ciemnym motywie akcent jest jasny, biały tekst ≈ 2,5–3:1 → `--on-accent`. `email-contact:783`, `disposition-panel:277` itp. `border-top-color: #fff` w spinnerach na przyciskach akcentowych → `--on-accent`.
- **Skrypt vs ticket:** deklarowane „156 deklaracji”, w diffie znajduję 142 linie `--border-control` (+ `social-contact` przez zmienną SCSS `$border-control`) — rozbieżność wynika zapewne z `border-color`/zmiennych; poprosić wykonawcę o listę z `scan_b.py` do notatki wykonania.
- **`--fs-xs` (12 px) wprowadzony, nieużywany** (`styles.scss:58`), a w repo jest 115 literałów `0.75rem`. Albo zmigrować, albo nie dodawać tokenu na zapas (YAGNI) — decyzja: zostawić, ale zaznaczyć w DESIGN.md że migracja to dług FE-124.
- **FE-118 — kompletność:** grep `font-size` px/rem/em w `*.scss/*.ts/*.html` — brak wartości < 11 px (0.7rem = 11,2 px i 0.71875/0.72rem OK). Pozostało 8 literałów `0.6875rem` (`admin-metrics-page:464`, `campaign-import:107`, `admin-user-list:265`, `data-retention:493`, `user-list:280`, `edit-callback-modal:241,338`, `customer-import:96`) — wartość poprawna, ale kryterium „rozmiary z tokenów” (i Type Floor Rule w DESIGN.md: „nowy kod”) → zamienić mechanicznie na `var(--fs-2xs)`.
- **top-navbar @1366 px — nie da się potwierdzić z CSS, ryzyko realne.** `.navbar__kpi-strip` ma `flex:1; min-width:0; overflow:hidden` i `display:none` ≤ 1100 px; lewa i prawa sekcja `flex-shrink:0`, user-chip do 460 px. Szacunek szerokości kafelka (ikona 24 + gap 8 + padding/ramka 22 + treść): Obsłużone ≈ 120, SLA ≈ 130, AHT ≈ 144, Czas pracy ≈ 149 → ~560 px razem z odstępami; dostępne przy 1366 px dla agenta ≈ 1366 − 32 (padding) − ~200 (lewa) − ~560 (prawa: theme + język + chip + wyloguj) − 24 (gapy) ≈ 550 px. Margines ≈ 0, a przy przepełnieniu `overflow:hidden` po cichu ucina ostatni kafelek. Wzrost etykiet 9,5→11 px i `sub` 9,5→11 px dokłada ok. 15–25 px. Wymagane: pomiar w przeglądarce (1366×768, pl) i — jeśli ciasno — ukrycie `__sub` poniżej ~1440 px lub zmniejszenie `max-width` chipa. Kryterium „de” jest dziś bezprzedmiotowe/niezweryfikowalne: etykiety KPI są zahardkodowane po polsku (`top-navbar.component.html:63,89,119,145`, FE-119), więc zdanie w DESIGN.md:206 („żeby etykiety w `de` mieściły się przy 1366 px”) jest nieudowodnione — zmienić brzmienie albo zweryfikować po FE-119. Zmiana `letter-spacing` 0.06 → 0.04 em zrekompensuje tylko ~2 px na etykietę.
- **`font-family: monospace` → Geist Mono** (ivr-editor ×3, email-templates ×1): zgodne z Real Mono Rule z DESIGN.md i bezpieczne (generyczne `monospace` w Chrome dziedziczy kwirk 13 px, więc wizualna wielkość tekstu może się lekko zmienić); formalnie poza zakresem FE-118 („nie zmieniamy rodziny fontu”) — zaznaczyć w notatce, nie blokuje.
- **Spójność DESIGN.md/design.json ↔ styles.scss (potwierdzone braki):** (1) `on-warning` nie występuje w DESIGN.md (frontmatter YAML, linia ~22-25, ani proza :158) ani w `design.json` (0 trafień) — a jest w `styles.scss:89,148`; (2) brak mapowania tonów statusów (success/danger/warning/violet/neutral → trójki, „Po kontakcie” = violet) w DESIGN.md i design.json; opis violet (DESIGN.md:161) nie zawiera „Po kontakcie”/zdarzeń kalendarza; (3) `--fs-2xs/--fs-xs` opisane w DESIGN.md, ale `design.json` ma tylko namedRule, bez wpisu w `typography`/tokenach; (4) `design.json` nie ma `on-danger/on-success/on-warning` w `colors` (znaleziono już w poprzednim review — nadal otwarte, AC5 z FE-115); (5) DESIGN.md nie opisuje `--border-control` hover ani zasady „kontrolka vs kontener” (która zamiana skryptowa się myliła).

### ✅ Positive Observations
- Czysty model statusów: jedna deklaracja trójki `--tone/--tone-soft/--tone-text` w `[data-status-tone]` i brak inline style w szablonie (`agent-desktop.component.html:48,75`) — rozwiązuje jasną pigułkę „Available” w ciemnym motywie i „Po kontakcie” bez akcentu (violet) bez migotania.
- `--on-warning` dobrany z zapasem (6,3 / 9,6:1), `incoming-call-banner` `fill="currentColor"` + `--on-danger` na CTA/Odrzuć (symetryczna para 5,3 / 6,3:1).
- Toast: usunięty boczny pasek 4 px, kolory przez triadę, `color-mix` zamiast rgba; `add-break-modal` bez gradientu i zielonego nagłówka, spinner/hover przez `--on-accent`.
- `social-contact` — cała paleta SCSS przeniesiona na zmienne mapujące na tokeny (mały diff, bez dublowania), usunięte dekoracyjne cienie (Flat-at-Rest).
- `--fs-2xs` zastosowany w ~56 miejscach bez zmiany układu poza KPI; DESIGN.md dostał regułę The Type Floor Rule i definicje tokenów.

### Wymagane (przed commitem)
1. Hovery ramek kontrolek jaśniejsze niż spoczynek: lista w sekcji Bugs (np. `add-break-modal.component.scss:268,299,329,480,631`, `social-contact.component.scss:149`, `agent-calendar.component.scss:67`) → `--border-control-hover` (lub spójnie `--text-muted`).
2. `top-navbar.component.scss:133` (`.navbar__user-chip` to div) → przywrócić `--border-1`; `top-navbar.component.scss:403` (`.theme-switcher` przycisk) → `--border-control`.
3. Pominięte kontrolki: `ai-summary-panel:38`, `adhoc-email-modal:677`, `twilio-config:300`, `ai-config:278`, `reports-placeholder:150`, `contacts-report:148` (+ ocena `routing-rules:149`).
4. `data-retention.component.scss:492` — `--danger-text` + `#fff` (≈ 1,5:1 w ciemnym) → `--danger` + `--on-danger`.
5. `social-contact.component.ts:171-176` / `.scss:263` — badge WhatsApp 1,98:1: neutralny badge + kolor marki jako kropka lub ciemny tekst (min. dla WA).
6. Pomiar top-navbar przy 1366×768 w przeglądarce (pl) + zapis w notatce; jeśli ciasno — ukryć `__sub`/zwęzić chip. Poprawić zdanie o `de` w DESIGN.md:206 albo oznaczyć jako do weryfikacji po FE-119.
7. (d) `.skill-dropdown__item`: dodać faktyczną obsługę klawiatury albo usunąć martwy `:focus-visible` i nie odhaczać AC.
8. Agent-calendar `--campaign` na `accent-soft` (`agent-calendar.component.scss` ~l.369) — zakaz akcentu dla kategorii; zmienić na ton neutralny/rozróżniający.
9. Uzupełnić DESIGN.md + design.json: `on-warning`, `on-danger/on-success`, mapowanie tonów statusów, `violet` (Po kontakcie, kalendarz).

### Zalecane
1. `agent-calendar.component.scss:362` callback = violet koliduje z opisem violet (DESIGN.md:161) — zaktualizować opis lub zmienić ton.
2. `agent-status.model.spec.ts:20-22` — usunąć tautologiczny test; dodać test spinający tony z SCSS.
3. Pozostałe `0.6875rem` → `var(--fs-2xs)` (8 miejsc, lista wyżej).
4. `transfer-queue-list.component.scss:130-137` hex pastele + awatary `#fff` (accent→violet gradient) → tokeny / `--on-accent`; spinnery `border-top-color: #fff` → `--on-accent`.
5. Notatka wykonania: lista z `scan_b.py` (142 vs 156), screenshoty jasny/ciemny statusów i toastów (AC FE-116), strony supervisor/admin w przeglądarce.
6. Nie commitować `contact_center_pre_v101-110.dump` (rozważyć `.gitignore`).

### Opcjonalne
1. `--fs-xs` nieużywany — migrować 0.75rem w następnym tickecie lub usunąć.
2. Ikona nagłówka add-break w `--text-2` zamiast `warning-text` (czystszy Lamp Rule).
3. Mieszanie `0.7rem`/`0.72rem`/`0.71875rem` (11,2–11,5 px) — sprowadzić do tokenu przy okazji FE-124.

### WP-7 (impeccable)
Z diffu nie wynika użycie skilla `impeccable`: brak artefaktów polish/typeset poza edycją `DESIGN.md` i `.impeccable/design.json` (w formacie impeccable, ale to może być ręczna edycja). Deklaracji agentów nie da się potwierdzić — wymagać wpisu w notatce wykonania (komendy `polish`/`typeset`, wynik, ewentualny `critique`). Konkretne rozbieżności, które `polish` powinien był wyłapać: hover lżejszy niż spoczynek i zła ramka `.navbar__user-chip`.

### Summary
**Ocena: 3,5/5** — kierunek i model tonów statusów są trafne, nowe pary kontrastu przechodzą AA, ale zamiana skryptowa zostawiła jaśniejsze hovery ramek, kilka pominiętych/pomylonych elementów, martwy fokus listboxów, badge WhatsApp ≈ 2:1, akcent na kategoriach kalendarza oraz niezweryfikowany układ KPI przy 1366 px; po punktach Wymaganych 1-9 — do zatwierdzenia.

---

## Review: EPIC-32 faza 2 — FE-119, FE-120, FE-126 (niezacommitowane zmiany frontendu) — 2026-10-23

Zakres: `git diff HEAD -- frontend/` (54 pliki) + nieśledzone: `core/brand.ts`, `shared/directives/listbox-nav.directive{,.spec}.ts`, `status-elapsed/`, 9 nowych `*.spec.ts`. Pominięto (zgodnie ze zleceniem) polskie literały w `add-break-modal` i `manual-callback-modal` — rozpisywane równolegle do i18n. Uruchomiono `npm test` (ng test/Vitest): **44 pliki, 472 testy zielone**. Parytet i18n: pl/en/de/uk po 2724 klucze, 0 brakujących/nadmiarowych; wszystkie 49 nowych kluczy ma użycie w kodzie; usunięte `agent.calendar.addBreakLabel`, `agent.disposition.statusChanged`, `agent.manualCampaign.recordsLabel` nie mają referencji; martwe `agent.incomingCall.dismiss/goToDesktop` już nie istnieją w plikach i18n.

### 🐛 Bugs / Critical Issues
- **`add-break-modal.component.ts:~255` (`applyDefaults`) + `canSubmit`/`submit()` (~l.320)** — nieaktualna walidacja „start w przyszłości”. Domyślny start to najbliższy slot 5 min od teraz+2 min, a `startInFutureValidator` odpala się tylko przy zmianie wartości. `canSubmit` czyta `_formStatus` (sygnał z `statusChanges`), więc po 3-7 min bezczynności na nietkniętym formularzu status nadal jest `VALID`, `submit()` przechodzi i wysyła `startTime` z przeszłości (w najlepszym razie 4xx z backendu i ogólny komunikat). Przed wprowadzeniem domyślnych wartości agent zawsze wpisywał czas, więc walidator się odświeżał — to regresja wprowadzona przez FE-120. Poprawka: na początku `submit()` wywołać `this.form.updateValueAndValidity()` (statusChanges emituje synchronicznie, `toSignal` się zaktualizuje), a gdy formularz jest nietknięty (`pristine`) i start minął — przeliczyć domyślny slot zamiast pokazywać błąd.
- Poza tym brak błędów blokujących w logice dat: liczenie przez północ jest poprawne (końcówka liczona z `Date` w czasie lokalnym i formatowana polami lokalnymi, `dateOf(end)` przechodzi na następny dzień), DST bezpieczne (arytmetyka na ms, pola lokalne dopiero z `Date`; ewentualna dwuznaczność tylko w godzinie cofnięcia zegara), strefy z offsetem :30/:45 poprawne, bo offset jest wielokrotnością 5 min.

### ⚠️ Security Concerns
- _None identified._ (Uwaga higieniczna bez zmian: `.env.local-demo` jest w diffie jako zmodyfikowany — nie commitować go z realnymi sekretami; plik wykluczony z tego przeglądu.)

### 🏗️ Architecture / Pattern Violations
- **`shared/components/confirm-dialog/confirm-dialog.component.ts:56-60` — zmiana wspólnego komponentu bez własnego testu.** `(cancel)` → `onNativeCancel` → `onCancel()` jest poprawne i bezpieczne dla wszystkich 9 użytkowników (`disposition-list-editor` ×2, `campaign-list`, `plugins-page` ×2, `disposition-sets-page` ×2, `twilio-config`, `ai-config`, `manual-callback-modal`): sprawdziłem każdy handler `(cancelled)` — wszystkie tylko zerują sygnał (`set(null)`/`set(false)`), więc Esc teraz poprawnie sprząta stan, a wcześniej zostawiał rodzica z `showConfirmDialog=true` i zamkniętym natywnym `<dialog>` (nie dało się otworzyć ponownie). To realna poprawa, nie regresja. Domyślny fokus lądował na „Anuluj/Wróć” (pierwszy przycisk), więc nawet dla `danger` bezpieczny. Brakuje jednak `confirm-dialog.component.spec.ts` (katalog bez specu) — patrz Wymagane #2.
- **`listbox-nav.directive.ts:optionId`** — prefiks id nadaje wywołujący (`skill`, `adm-skill`, `break-type`); `queue-form` i `user-form` używają tego samego `skill`. Dziś to osobne strony, ale dwie instancje na jednej stronie dałyby zduplikowane `id` i błędne `aria-activedescendant`. Generować unikalny sufiks w dyrektywie (licznik statyczny) albo zrobić `appListboxNav` opcjonalnym.
- **Zgodność z Lamp Rule / Token-Only (DESIGN.md):** wyróżnienie aktywnej opcji = `--bg-subtle` + `outline: 2px solid var(--accent)` — akcent jako zaznaczenie/fokus, zgodnie z regułą; wyłącznie tokeny. Kontrast policzony (OKLCH→sRGB, WCAG): obrys `--accent` vs `--bg-subtle` **4,15:1 (jasny) / 6,47:1 (ciemny)**, vs `--bg-surface` 4,87 / 6,62 — kryterium ≥3:1 spełnione w obu motywach. Samo wypełnienie `--bg-subtle` ma 1,17:1 / 1,02:1 względem tła, więc cały ciężar niesie obrys — i słusznie (nie opiera się na samym kolorze). Uwaga: ten sam `--bg-subtle` ma `:hover`, więc hover i aktywna opcja różnią się tylko obrysem — OK.
- **Niespójna nazwa modyfikatora:** `skill-dropdown__item--active` (aktywna = podświetlona) vs `custom-select__option--active` (= wybrana) i `--focused` (= podświetlona) w `add-break-modal`. Ten sam stan semantyczny ma różne nazwy; przy trzech kopiach SCSS (admin-user-form/queue-form/user-form) rozważyć wspólny mixin/utility.

### 🔧 Improvements & Suggestions
- **`add-break-modal.component.html` — poprawność wzorca:** `role="combobox"` na `<button>` z `aria-activedescendant` (z dyrektywy), `aria-controls`, `aria-expanded`, opcje z `[id]`/`aria-selected` = faktycznie wybrana, `(mousedown)="$event.preventDefault()"` na `<ul>` zapobiega blurowi przed `mousedown` opcji — wzorzec „mousedown + blur” jest tu spójny. `(blur)` zamyka listę (Tab nie zostawia otwartej). Esc: `keydown` z `preventDefault`+`stopPropagation` zatrzymuje natywne `cancel` dialogu, a `onNativeCancel` dodatkowo łapie ścieżkę natywną — oba testy to potwierdzają. Brak uwag.
- **Formularze skills (`admin-user-form`, `queue-form`, `user-form`) — `(mousedown)="addSkill(skill)"` bez `preventDefault` na `<ul>`:** mysz odbiera input fokus (blur → po 150 ms zamknięcie), więc po wyborze myszą agent/admin traci fokus z pola, w przeciwieństwie do `add-break-modal`, gdzie dodano `preventDefault`+`focus()`. To zachowanie sprzed zmiany (AC „brak regresji myszy” spełnione), ale niespójne z nową dyrektywą; dodać `(mousedown)="$event.preventDefault()"` na `<ul class="skill-dropdown">`. Dzięki temu można też usunąć `setTimeout(…,150)` w `onSkillInputBlur` (wyścig przy wolnym CD).
- **Esc w formularzach skills:** `host: '(document:keydown.escape)'` nie odpali się po Esc w polu z otwartą listą, bo dyrektywa robi `stopPropagation` na elemencie (zweryfikowane w kodzie; test `queue-form` „Esc closes only the list; the form is not cancelled” to pokrywa). Zauważyć: lista otwiera się na `focus`, więc pierwszy Esc po wejściu Tabem w pole tylko ją zamyka — oczekiwane (APG).
- **`listbox-nav.directive.ts:onKeydown`** — (a) `Shift`+strzałki w polu edytowalnym też przesuwają opcję i blokują zaznaczanie tekstu — wykluczyć `event.shiftKey` dla `listboxEditable`; (b) pole `pending` może zostać „zawieszone”, jeśli rodzic zignoruje `listboxOpenRequest` (efekt się nie uruchomi) i następne otwarcie myszą aktywuje pierwszą opcję zamiast żadnej — wyczyścić `pending` w `queueMicrotask` po emisji; (c) `scrollIntoView` przez `document.getElementById` w `queueMicrotask` — działa, ale kruche przy ShadowDOM; bezpieczniej przez `ElementRef` listy.
- **`status-elapsed.component.ts`** — (a) czas liczony po stronie klienta od momentu zastosowania statusu: **po przeładowaniu strony w trakcie przerwy licznik startuje od 0:00**, a etykieta „Czas trwania przerwy” sugeruje prawdę. Adnotacja jest tylko w komentarzu kodu; ticket (R2) wymaga adnotacji — dopisać ją w notatce wykonania i rozważyć ticket BE (`statusSince` w `GET /users/me`) albo ukrycie licznika, gdy źródłem jest odczyt po starcie (np. `statusSinceKnown`); (b) `<time>` bez atrybutu `datetime` z treścią „1:05” nie jest poprawnym `<time>` — użyć `datetime="PT1M5S"` lub zwykłego `<span>`; (c) `font-size: 0.8125rem` literałem zamiast tokenu `--fs-*`; (d) interwał: `toSignal(interval(1000))` sprząta się z `DestroyRef`, komponent żyje tylko przy `BREAK` (`@if` w `agent-desktop`), brak wycieku — OK; `applyStatus` poprawnie nie resetuje zegara przy reconnect WS (`fetchAndSyncStatus`) ani przy powtórzonym `BREAK`.
- **`disposition-panel.component.ts:~218`** — jeden toast zostawiony to `successSave` („Dyspozycja zapisana. Zmieniam status na Dostępny...”), wyświetlany przed wynikiem `changeStatus`. Gdy zmiana statusu się nie powiedzie (`error:` zamyka kartę po cichu), agent dostał komunikat o czymś, co się nie stało. Wystarczy komunikat sukcesu zapisu bez obietnicy zmiany statusu, a w `error:` osobny toast ostrzegawczy (to jest odrębny, rzadki przypadek — dopuszczalny drugi toast).
- **`customer-panel.component.ts:load/retry`** — bez wyścigów: poprzednia subskrypcja jest `unsubscribe()` przed nową, `takeUntilDestroyed` obecne. Zalecane: po kliknięciu „Spróbuj ponownie” przycisk znika (stan `loading`) i fokus ucieka na `<body>` — przenieść fokus na kontener panelu (`tabindex="-1"`) po zmianie stanu; `role="alert"` jest na wewnętrznym `div` (słusznie, przycisk poza regionem), ale po nieudanym retry alert jest odtwarzany od nowa — OK, ogłosi się ponownie.
- **Pozostałe literały PL poza dwoma wyłączonymi plikami (kryterium AC „grep = 0”):** `login.component.html:59` `aria-label="Logujesz się jako …"` i `:30` `placeholder="przyklad@firma.pl"`; `customer-panel.component.ts:122-133` `getChannelLabel` (`'Telefon'`/`'Email'`/`'Chat'`/`'Social'`) używane w `aria-label` (html:164); `admin-user-form.component.html:~178,~195` `placeholder="Dodaj skill..."`, `aria-label="Dostepne skills"` (bez diakrytyków; plik był modyfikowany w tym ticketcie); `agent-desktop.component.ts:282` `console.warn` (log, do pominięcia). Komunikaty błędów zapisywane w sygnałach jako już przetłumaczony tekst (`email-contact`, `social-contact`: `this.error.set(translate(...))`) nie zmienią języka po przełączeniu — wzorzec z `ai-summary-panel` (przechowuje klucz i tłumaczy w szablonie) jest lepszy.
- **`top-navbar.component.scss` — pas KPI:** `justify-content: safe center` + `min-width:0` + `flex: 0 1 auto` + elipsa na `__label`/`__sub` — kierunek słuszny. Ryzyko: `__value` ma `white-space:nowrap` bez elipsy, a `__body{overflow:hidden}` — przy bardzo wąskiej kafelce liczba (np. `1:12:05`) zostanie ucięta bez znaku wielokropka, czyli pokaże błędną wartość. `__sub` ma `min-width:0`, więc kurczy się pierwszy (dobrze), ale dodać `flex-shrink:0` na `__value`, żeby wartość nigdy nie była skracana. Usunięcie „cel 90%” i „z 8:00” + paska czasu pracy (`Math.min(.../28800)`) i pola `Math` — zgodne z wariantem (A) decyzji D1; pasek SLA zostaje (liczony z rzeczywistego `slaPercent`).
- **`core/brand.ts`** — dobre, jedno źródło; uwaga: ticket każe „zachować `ContactCenterFrontend` jako roboczą”, a `BRAND.name = 'Contact Center'` (to wartość sprzed zmiany z szablonów) i `index.html` ma `<title>ContactCenterFrontend</title>` — dwie różne nazwy robocze. Udokumentować wybór w notatce lub ujednolicić tytuł karty z `BRAND` (np. `Title` service). `vendor: 'KMN Software'` — nowa stała w kodzie, upewnić się, że to nie jest „wymyślanie” nazwy poza PRODUCT.md.
- **Testy — jakość:** dobre testy zachowania na prawdziwych szablonach (`agent-desktop.copy.spec`, `add-break-modal.spec`, `queue-form.spec`, `top-navbar.spec`, `status-elapsed.spec` z fałszywymi timerami). Luki: (1) listbox przetestowany tylko w `queue-form`, nie w `admin-user-form` i `user-form` (AC FE-126 wymienia trzy formularze; kopie szablonów mogą się rozjechać); (2) brak testu Esc **wewnątrz** `app-confirm-dialog` w `manual-callback-modal.spec` (jest tylko `keep.click()`), czyli właśnie nowa ścieżka `cancel → onCancel → keepEditing` jest niepokryta; (3) brak testu dat domyślnych przez północ (np. `vi.setSystemTime('…T23:58')`) i testu bezczynności (>2 min) z W1; (4) `disposition-panel.spec` nie sprawdza gałęzi `error:` zmiany statusu; (5) `top-navbar.spec` nie dowodzi braku ucięcia w `de`.

### ✅ Positive Observations
- `ListboxNavDirective` jest zwięzła i dobrze przemyślana: DOM focus nigdy nie opuszcza hosta (brak roving tabindex), tryb `editable` zachowuje Space/Home/End dla pola tekstowego do czasu aktywacji opcji, `swallowSpaceKeyup` zapobiega podwójnemu „klikowi” na `<button>`, Esc zatrzymuje domyślną akcję i propagację (zgodnie z FE-114/117), jeden mechanizm dla 4 użytkowników zamiast 4 kopii — kryterium FE-126 „wspólna dyrektywa” spełnione, a `add-break-modal` korzysta z tej samej (R2 z FE-126/120 zaadresowane).
- `add-break-modal`: zmiany fokusu (pierwsze pole zamiast przycisku zamknięcia), `markAsDirty` po wyborze, `blur` zamyka listę, domyślne wartości z istniejącego kontraktu (`SHORT_BREAK`, bez wymyślania nowych typów).
- `manual-callback-modal`: `requestClose` blokuje zamknięcie w trakcie zapisu, pristine zamyka od razu, dirty pyta przez wspólny `app-confirm-dialog` z bezpiecznym domyślnym fokusem.
- `agent-status.service.applyStatus`: zegar resetuje się tylko przy realnej zmianie statusu, nie przy reconnect WS.
- Usunięcie martwego `agent-dashboard.component.ts` i FAB-a „Dodaj przerwę” bez śladów (`addBreakMode`, `openAddBreak`, scss) — `agent-desktop` zachował jeden przycisk i odświeża kalendarz przez `onBreakSavedFromHeader()`.
- i18n: pełny parytet 4 języków, spójne parametry interpolacji (`{{ date }}`, `{{ count }}`), formy neutralne płciowo w nowych tekstach; `ai-summary-panel` trzyma klucz błędu w sygnale.

### Wymagane (przed commitem)
1. `add-break-modal.component.ts` (`submit`, ~l.320) — odświeżyć walidację (`form.updateValueAndValidity()`) przed `canSubmit()`; przy nietkniętym formularzu przeliczyć domyślny slot, żeby domyślny start nie trafiał w przeszłość (patrz Bugs) + test z `vi.setSystemTime` i upływem >2 min.
2. Dodać `confirm-dialog.component.spec.ts` (Esc → `cancelled` emitowane raz i dialog zamknięty; klik „Anuluj”/backdrop bez regresji; `confirmed`) i test Esc w potwierdzeniu `manual-callback-modal` — zmiana wspólnego komponentu dotyka 9 ekranów.
3. AC FE-119 „pas KPI w `de` przy 1366 px bez ucięcia” — wymaga pomiaru w przeglądarce (1366×768, pl i de); w notatce wykonania brak dowodu. Kod ma elipsy, ale etykiety „ARBEITSZ…” byłyby widoczną regresją; dodatkowo `flex-shrink:0` na `.kpi-tile__value`, by liczba nigdy nie była ucinana.

### Zalecane
1. Testy listboxa dla `admin-user-form` i `user-form` (jak w `queue-form.spec`), test `Shift`+strzałki jeśli zostanie obsłużone.
2. `(mousedown)="$event.preventDefault()"` na `<ul class="skill-dropdown">` w trzech formularzach + usunięcie `setTimeout(150)` w `onSkillInputBlur`.
3. Unikalne id opcji w dyrektywie (statyczny licznik) zamiast prefiksu od wywołującego.
4. Licznik przerwy: adnotacja „od załadowania” / ukrycie po reloadzie albo ticket BE na `statusSince`; `<time datetime>`; token zamiast `0.8125rem`.
5. Pozostałe literały PL: `login.component.html:30,59`, `customer-panel.component.ts:122-133`, `admin-user-form.component.html` (placeholder, `aria-label`).
6. `disposition-panel`: nie obiecywać zmiany statusu w toaście sukcesu; osobny toast przy błędzie `changeStatus`.
7. `customer-panel`: przywrócić fokus po retry; `BRAND.name` vs `<title>ContactCenterFrontend` — ujednolicić albo opisać decyzję.
8. Ujednolicić nazwę modyfikatora aktywnej opcji (`--active` vs `--focused`) i wydzielić wspólny styl wyróżnienia.

### Drobne
- `listbox-nav.directive.ts` — czyszczenie `pending` po niewykonanym otwarciu; `scrollIntoView` przez `ElementRef`.
- `agent-desktop.component.ts:282` `console.warn` po polsku (log, nie UI).
- Komunikaty błędów w `email-contact`/`social-contact` jako przetłumaczony string w sygnale (nie reaguje na zmianę języka).
- `aria-selected` na opcjach list skills oznacza „aktywna” (nie „wybrana”) — dopuszczalne wg APG dla autocomplete, ale warto opisać w komentarzu dyrektywy.

### Summary
**Ocena: 4/5** — solidna, dobrze przetestowana implementacja (wspólna dyrektywa listbox z zachowanym Esc/fokusem, kontrast aktywnej opcji 4,15:1/6,47:1, pełny parytet i18n, brak wycieku interwałów, bezpieczna zmiana `confirm-dialog`), ale domyślny start przerwy przechodzi nieaktualną walidację, wspólny `confirm-dialog` nie ma własnego testu, a AC o pasie KPI w `de` przy 1366 px nie ma dowodu pomiaru.


---

## Review: FE-131 (magazyn szkiców `ContactDraftStore`) + FE-134 (przełącznik statusu w górnym pasku) — niezacommitowane zmiany frontendu — 2026-10-28

Zakres: `contact-draft.store.ts` (+spec), `contact-tab.store.ts`, `contact-tab.model.ts`, `softphone.component.ts`, `email-contact.component.{ts,html}` (+`drafts.spec`), `social-contact.component.ts` (+spec), `agent-desktop.component.{ts,html}`, `agent-shell.component.ts`, `agent-status-switcher/*`, `top-navbar.component.{ts,html}` (+`agent-status.spec`), `customer-panel.*`, i18n pl/en/de/uk. Backend pominięty.

### 🐛 Bugs / Critical Issues
- **`email-contact.component.ts:sendReply` (~l.412–426, `takeUntilDestroyed`) + `agent-desktop.component.html` (`@for … track current.id`)** — wysyłka odpowiedzi jest anulowana przy zniszczeniu komponentu. Po FE-131 przełączenie karty w trakcie `sending` jest realnym scenariuszem: żądanie HTTP zostaje przerwane po stronie klienta (serwer mógł je już przetworzyć), `replySent` nie jest emitowane, karta zostaje, a szkic jest nadal w magazynie. Po powrocie agent widzi aktywny przycisk „Wyślij” (`sending` jest lokalnym sygnałem, po remoncie `false`) i wysyła drugi raz = zdublowany e-mail do klienta. Wcześniej problem istniał, ale szkic znikał razem z komponentem; teraz jest go „przywracany” zachętą do ponownego wysłania. Poprawka: stan `sending` w magazynie (np. `markSending(contactId)`), blokada przycisku po remoncie, a wysyłkę zdjąć z `takeUntilDestroyed` (jak `acceptContact`) i po sukcesie czyścić magazyn przez `drafts.clear` niezależnie od żywotności komponentu (+ `closeTab` przez serwis, nie przez `output`, bo po zniszczeniu `replySent` nie dotrze).
- **`softphone.component.ts:~209` `currentNote = computed(() => this.drafts.phoneNote(this.tab.contactId))`** — `tab` jest zwykłym `@Input` (nie sygnałem), więc `computed` zależy tylko od sygnału magazynu. Wcześniej czytał `tabStore.tabs()` i reagował na zmianę karty. Po `updateTabContactId` (attended transfer) `rekey` działa PRZED `tabs.update`, a poprawność wyświetlanej notatki zależy od kolejności: sygnał `phoneNotes` zmienia się, `computed` przelicza się dopiero w CD, kiedy `@Input` jest już nowy — działa przypadkiem; gdy notatka nie istniała lub zmieni się wyłącznie input, wartość jest nieodświeżona. Zamienić na `input.required<ContactTab>()` albo czytać notatkę metodą w szablonie (`drafts.phoneNote(tab.contactId)`), bez `computed` na polu niereaktywnym.
- **`contact-draft.store.ts:rekey` (l.~125)** — `setPhoneNote(newContactId, note)` nadpisuje istniejącą notatkę pod `newContactId` (np. notatkę oryginalnej karty), jeśli karta konsultacji (klucz = SID) ma własną. Utrata notatki bez ostrzeżenia. Scalić (`existing + '\n' + note`) lub nie nadpisywać niepustej. Test `updateTabContactId carries the PHONE note over` nie obejmuje kolizji.
- **`contact-tab.store.ts:closeTab` (l.~97–101) + `agent-desktop.component.ts:339-344` (× na karcie)** — kliknięcie × na karcie e-mail/social z niewysłanym szkicem kasuje szkic i flagę `accepted` BEZ potwierdzenia, a kontakt zostaje `ASSIGNED/ACTIVE` w bazie (znane z FE-132). Do czasu FE-132 FE-131 wprowadza nową, cichą utratę pracy agenta (wcześniej też ginęła, ale ticket obiecuje „nie gubić szkiców”). Minimum: potwierdzenie przy `hasUnsentDraft` już w FE-131 albo jawna adnotacja o zależności FE-131→FE-132 w ticketach (merge razem).

### ⚠️ Security Concerns
- **`email-contact.component.ts:editorElement` setter (l.~55–60)** — przywracanie szkicu przez `nativeElement.innerHTML = this.replyHtml()` omija sanitizer Angulara; treść pochodzi z `innerHTML` pola `contenteditable` (wklejone HTML od klienta/z innej aplikacji) i z `preview.bodyHtml` szablonu. To ten sam wzorzec co istniejący `setEditorHtml`, ale magazyn dokłada nowy punkt wejścia i trwa dłużej. Self-XSS/stored w sesji agenta (np. wklejone `<img onerror>`): przefiltrować przez `DomSanitizer.sanitize(SecurityContext.HTML, …)` przy zapisie do magazynu lub przy odtwarzaniu.
- **`agent-shell.component.ts:ngOnDestroy` → `clearAll()`** — OK pod RODO, ale `ContactTabStore.tabs` (root) przeżywa wylogowanie i nie jest czyszczony razem z szkicami. Po ponownym logowaniu w tej samej karcie przeglądarki (inny agent) karty z poprzedniej sesji (customerName, contactId) mogą być widoczne, a `acceptedIds` jest puste, więc `acceptContact` poleci ponownie. Sprawdzić, czy `AuthService.logout` czyści `ContactTabStore`; jeśli nie — dopisać `tabStore.reset()` obok `clearAll()`.

### 🏗️ Architecture / Pattern Violations
- **`agent-status.service.ts:initStatus` (wołane teraz w `AgentShellComponent.ngOnInit`)** — `ws.onConnect(...)` zwraca funkcję wyrejestrowania, która jest ignorowana, a subskrypcja `ws.events$` nie ma `takeUntil`/`DestroyRef`. Shell jest tworzony przy każdym logowaniu w tej samej karcie, więc handlery kumulują się (N× `GET /users/me` po reconnect, N× `applyStatus`). Nie jest to nowy defekt (wcześniej desktop), ale przeniesienie właściciela do shella jest właściwym momentem naprawy: `initStatus()` powinno zwracać cleanup / przyjmować `DestroyRef`, a shell go podpiąć (jak `unregisterRecovery`). Podwójnego wywołania `initStatus` z pulpitu NIE ma (grep: jedyne wywołanie w shellu) — OK.
- **`agent-desktop.component.html:~283`** — `@for (current of [activeTab()!]; track current.id)` działa (remount przy zmianie `id`, brak remontu przy zmianie statusu karty), ale: (a) wewnątrz używane jest nadal `activeTab()!` zamiast `current` — dwa źródła, `current` nieużywany (martwa zmienna, wprowadza w błąd); (b) tablica `[activeTab()!]` alokowana przy każdym CD; (c) `!` przy `null` rzuciłoby w `track`, gdyby zewnętrzny `@if` kiedyś zniknął. Czytelniej: `@if (activeTab(); as current)` nie remontuje, więc zostawić `@for`, ale użyć `current.type/contactId/status` i skomentować, dlaczego `@for`. Dodatkowo brak testu tego mechanizmu (patrz Testy).
- **`contact-draft.store.ts`** — jedno źródło prawdy zrealizowane poprawnie, ale magazyn miesza trzy odpowiedzialności (szkice, flaga `accepted`, cykl życia). Flaga „zaakceptowano” nie jest szkicem; nazwa `ContactDraftStore.markAccepted` utrudni odszukanie (FE-136 będzie jej potrzebował do odtwarzania). Rozważyć osobny `ContactAcceptanceTracker` albo przynajmniej nazwę metody/sekcji w README komentarza. Nie blokuje.
- **`contact-tab.store.ts` ↔ `contact-draft.store.ts`** — `ContactTabStore` zależy od magazynu szkiców (efekt uboczny w `closeTab`); akceptowalne jako „jedyny punkt wyjścia”, ale `closeTab` czyści po `closing.contactId`, a nie po `originalContactId`: dla karty konsultacji szkice kluczowane oryginalnym contactId (np. e-mail/social nie, ale notatka rozmowy po bridge) nie zostaną usunięte. Sprawdzić, czy notatka nigdy nie jest zapisywana pod `originalContactId`.
- **Klasa `.navbar__status` w `top-navbar.component.html:44`** nie ma żadnej reguły w `top-navbar.component.scss` (plik niezmieniony); układ przełącznika względem pasa KPI (`justify-content: safe center`, wąskie ekrany, `de`) nie został zweryfikowany — to samo ryzyko co FE-119 (AC „bez ucięcia przy 1366 px”). Dodać regułę (`flex: 0 0 auto`, `min-width: 0` na pasie KPI) i zmierzyć w przeglądarce.

### 🔧 Improvements & Suggestions
- **`agent-status-switcher.component.ts:onMenuKeydown` `case 'Tab'` (l.~148)** — `close()` bez zwrotu fokusu usuwa fokusowany element z DOM przed domyślną akcją Tab; część przeglądarek zgubi punkt startowy nawigacji i fokus ląduje na `<body>` (WCAG 2.4.3). Bezpieczniej: przy Tab/Shift+Tab ustawić fokus na wyzwalaczu BEZ `preventDefault` (kolejny Tab przejdzie dalej od wyzwalacza), a menu zamknąć dopiero po tym.
- **`agent-status-switcher.component.ts:onMenuKeydown` `Escape`** — `stopPropagation()` jest zbędne i potencjalnie szkodliwe: `agent-hotkeys.service.ts:74` i tak respektuje `event.defaultPrevented`, a zatrzymanie propagacji zablokuje każdy inny nasłuch na dokumencie (np. przyszłe globalne Esc, `dialog-escape`). Wystarczy `preventDefault()` (zgodne z komentarzem w hotkeys). Brakuje też obsługi Esc na samym wyzwalaczu, gdy menu jest otwarte, a fokus wrócił na wyzwalacz (np. po kliknięciu myszą w wyzwalacz przy otwartym menu fokus zostaje na wyzwalaczu — `toggle()` zamyka, ale Esc nic nie robi).
- **`host: '(document:click)'`** — handler odpala się dla KAŻDEGO kliknięcia w aplikacji przez cały czas życia paska (także przy zamkniętym menu) i oznacza komponent OnPush jako brudny. Rejestrować nasłuch tylko gdy menu jest otwarte (`effect` + `renderer.listen`, sprzątanie przy zamknięciu) albo użyć `focusout` z `relatedTarget` (zamyka też po Tab myszą/dotykiem i zdarzeniach bez kliknięcia).
- **`agent-status-switcher.component.html` (menu)** — `role="menu"` ma `aria-label`, ale element nie jest `aria-controls`/`aria-owns` powiązany z wyzwalaczem (`aria-haspopup="menu"` + `aria-expanded` wystarczają dla APG, więc nie błąd). Warto dodać `id` menu i `aria-controls` na wyzwalaczu. `aria-busy` na przycisku podczas `isChanging` nie jest ogłaszane; wynik zmiany ogłasza toast (OK), ale po usunięciu etykiety `changingStatus` (`aria-label` spinnera) brak jakiegokolwiek komunikatu „zmieniam…” dla czytnika — spinner jest `aria-hidden`. Dopuszczalne, jeśli toast sukcesu/błędu jest zawsze emitowany.
- **`agent-status-switcher.component.ts:open()`** — `afterNextRender` rejestrowany przy każdym otwarciu, a `pendingFocus` jako pole współdzielone; podwójne szybkie wywołanie rejestruje dwa callbacki (drugi widzi `null` — bezpieczne, ale zbędne). Prostsze: `effect` na `menuOpen` + `items()`.
- **`top-navbar.component.ts:url`** — `toSignal(NavigationEnd)` z `initialValue: router.url` jest poprawne, ale topbar jest tworzony PO pierwszym `NavigationEnd` — `router.url` w momencie aktywacji bywa już zaktualizowany (OK przy domyślnym `urlUpdateStrategy`). Regex `/^\/agent(\/|\?|#|$)/` jest zbędnie złożony; i tak komponent jest renderowany tylko w powłokach — rozważyć dane trasy (`data: { showAgentStatus: true }`) zamiast dopasowania URL w komponencie współdzielonym.
- **`email-contact.component.ts:effect` (l.~112–123)** — efekt czyta `contactId()` i buduje obiekt nawet gdy `draftClosed || !restored`; kolejność sprawdzeń na początku oszczędziłaby alokacji, ale ważniejsze: `setEmailDraft` przy każdym naciśnięciu klawisza tworzy nowy obiekt rekordu (`{...cur}`) i przelicza `draftContactIds` (O(n)) — przy debouncingu 150–300 ms byłoby czyściej. `subjectEdited` jest zwykłym polem, nie sygnałem: efekt nie śledzi jego zmiany, tylko szczęśliwie `replySubject.set` występuje zaraz po (kolejność w `onSubjectInput`/`applyTemplate`). Zamienić na sygnał dla spójności.
- **`email-contact.component.ts:setEmailDraft`** — szkic z wybranym szablonem, ale bez treści i bez edytowanego tematu jest kasowany (`!meaningful && !subjectEdited`): wybór szablonu przepada po przełączeniu karty. Rzadkie, ale sprzeczne z AC „szablon przeżywa”.
- **Remont na każdą zmianę karty** — e-mail ładuje wiadomość, wątek i szablony (3 żądania), social wiadomości + subskrypcję WS przy każdym powrocie; przy częstym przełączaniu to zbędny ruch i miganie spinnera (scroll wątku też ginie). Do FE-133/135 rozważyć cache wątku w magazynie lub `@defer`-free „keep-alive” (ukryte karty przez `[hidden]`), ale to decyzja produktowa (limit 4 karty).
- **`customer-panel.component.ts:canManageProfiles`** — poprawnie `computed` z `currentRole()`; CTA ukryte dla AGENT. Stary warunek w drugim miejscu (SUPERVISOR||ADMIN) zastąpiony tym samym predykatem — dobrze. SUPER_ADMIN (rola występująca w specu navbara) nie jest uwzględniony: ma dostęp do `/supervisor/**`? Zweryfikować i ewentualnie dodać.
- **i18n** — usunięte `agent.desktop.changeStatus` i `changingStatus` (0 użyć — brak martwych kluczy), dodane `statusTriggerLabel` w 4 językach; `statusTriggerLabel` w `pl`/`de` ma różne słowo „Zmień/ändern” OK. Nazwa dostępna wyzwalacza zawiera widoczny tekst (WCAG 2.5.3 spełnione); widoczna etykieta „Twój status” jest `aria-hidden` — dopuszczalne, bo informacja jest w `aria-label`.

### ✅ Positive Observations
- `ContactDraftStore`: niemutowalne sygnały, `omit` zwraca tę samą referencję, gdy klucza nie ma (brak zbędnych emisji), `draftContactIds` jako `computed` gotowe dla FE-132/133, normalizacja pustego edytora (`<br>`, `<div><br></div>`, `&nbsp;`) jako „brak szkicu”, brak jakiegokolwiek dostępu do web storage + test tego (`never writes to web storage`).
- `closeTab` jako jedyny punkt wyjścia czyszczenia (przycisk ×, wysłanie, dyspozycja, koniec rozmowy, zniknięcie kontaktu) — prosty i trudny do ominięcia; `rekey` przy bridge transferu pomyślany i przetestowany.
- Świadoma decyzja o `acceptContact` bez `takeUntilDestroyed` z `unmarkAccepted` w `catchError` + test „retry po błędzie” i „dwa montaże = jedno wywołanie”; setter `@ViewChild('editor')` poprawnie obsługuje edytor tworzony później w `@if` (po załadowaniu wiadomości) i ponowne utworzenie.
- Przełącznik statusu: pełny wzorzec APG menu button (Enter/Space/↑/↓/Home/End/Esc z powrotem fokusu), `menuitemradio` + `aria-checked`, pominięcie żądania przy wyborze bieżącego statusu, `cc-status-elapsed` przeniesiony razem z pigułką, widoczność ograniczona do roli AGENT na `/agent/*` i test nawigacji w obie strony oraz „nigdy dla SUPERVISOR/ADMIN/SUPER_ADMIN”.
- `initStatus` w shellu (jedno miejsce) zamiast pulpitu; brak podwójnego wywołania; `AgentShell.clearAll()` na wylogowanie zgodne z RODO.

### Testy — jakość i luki
- Brak testu kluczowej decyzji `@for … track current.id`: żaden spec nie sprawdza, że dwie karty tego samego typu (np. 2× EMAIL) remontują komponent przy zmianie aktywnej karty (stary błąd: stan poprzedniego kontaktu w nowym). `agent-desktop.landmarks.spec` tego nie dotyka.
- Brak testu `AgentShellComponent.ngOnDestroy → clearAll` i `initStatus` wywołanego dokładnie raz (AC „bez duplikatu”).
- Brak testu wysyłki przerwanej przez przełączenie karty (patrz Bug 1) oraz testu softphone (notatka po `updateTabContactId` w komponencie, nie tylko w magazynie).
- `never writes to web storage` sprawdza tylko `Storage.prototype.setItem` i tylko magazyn; AC mówi też o IndexedDB, a komponenty (email/social) nie są objęte. Test spy powinien obejmować pełny cykl `email-contact` (wpisz → odmontuj → zamontuj).
- Testy przełącznika: brak scenariusza Tab (zamknięcie + gdzie ląduje fokus), Shift+Tab, Esc na wyzwalaczu przy otwartym menu, kliknięcia w wyzwalacz przy otwartym menu oraz `isChanging()` (spinner/aria-busy). Test „closes on an outside click” nie asercjonuje, że fokus nie został skradziony (nazwa obiecuje więcej niż sprawdza).
- Test `rekey` nie pokrywa kolizji z istniejącą notatką pod nowym kluczem ani szkiców e-mail/social.

### Wymagane (przed commitem) — blokujące
1. Naprawić wysyłkę e-maila przerywaną przy zniszczeniu komponentu (podwójna wysyłka, pkt Bugs 1): stan `sending` w magazynie i/lub wysyłka niezależna od żywotności komponentu + test.
2. `softphone.component.ts` `currentNote` — usunąć `computed` na niereaktywnym `@Input` (Bugs 2) + test notatki po `rekey`.
3. Zdecydować o ciche kasowanie szkicu przez × (Bugs 4): potwierdzenie przy `hasUnsentDraft` albo wymóg wspólnego merge z FE-132; opisać w notatce wykonania.
4. Test remontu per karta (`@for … track`) — decyzja kluczowa dla AC „szkic nie wycieka do innego kontaktu”.

### Zalecane — ważne
1. `initStatus()` — wyrejestrowanie `ws.onConnect` i `takeUntil` na `events$` (kumulacja przy ponownym logowaniu).
2. `rekey` — scalać zamiast nadpisywać notatkę; sprawdzić klucze przy `originalContactId`.
3. Sanityzacja HTML szkicu przy odtwarzaniu (`DomSanitizer`).
4. Czyszczenie `ContactTabStore` razem z `clearAll()` przy wylogowaniu.
5. Fokus przy Tab w menu statusu; usunąć `stopPropagation` z Esc; nasłuch `document:click` tylko przy otwartym menu.
6. Styl `.navbar__status` + pomiar w `de`/1366 px (AC FE-119 nadal bez dowodu).

### Drobne
- Martwa zmienna `current` w `@for` (używać jej zamiast `activeTab()!`).
- `subjectEdited` jako sygnał; szablon bez treści nie przeżywa przełączenia karty.
- `aria-controls` menu ↔ wyzwalacz; komunikat dla czytnika podczas `isChanging`.
- SUPER_ADMIN w `canManageProfiles`.
- Nazwa/odpowiedzialność `markAccepted` w `ContactDraftStore` (osobny tracker przy FE-136).

### Summary
**Ocena: 3,5/5** — dobrze przemyślany i czytelny magazyn szkiców oraz poprawny wzorzec menu button z solidnymi testami jednostkowymi, ale zniszczenie komponentu w trakcie wysyłki może zdublować e-mail, `currentNote` opiera się na niereaktywnym `@Input`, cichy × kasuje szkice, a kluczowe decyzje (`@for track`, `clearAll`, pojedynczy `initStatus`) nie mają testów.

---

## Review: FE-132 (bezpieczne zamykanie kart) + FE-133 (znaczniki stanu, nowy kontakt bez przejmowania karty) — 2026-10-29

Zakres: `agent-desktop.component.{ts,html,scss}`, `agent-desktop.tabs.spec.ts`, `agent-desktop.remount.spec.ts`, `contact-tab.store.{ts,spec.ts}`, `contact.service.ts`, `models/contact-tab-marker.{ts,spec.ts}`, `public/i18n/{pl,en,de,uk}.json`.
Znana otwarta kwestia (poza oceną): `POST /abandon` = terminalne ABANDONED, nie prawdziwy zwrot do kolejki.

### Bugs / Critical Issues

- **[MAJOR-1] `agent-desktop.component.ts` `confirmClose()` (HANGUP) ~l.505-510 + `requestClose` l.~470** — po potwierdzeniu: `hangupCall()` i NATYCHMIAST `tabStore.closeTab()`. `CallLifecycleService.endedEffect` (call-lifecycle.service.ts:59-75) reaguje na `ENDED`: ustawia status agenta `AFTER_CONTACT` i szuka karty PHONE do `markAsWrapping`. Karta już nie istnieje, więc: brak panelu dyspozycji (ACW), brak dyspozycji dla kontaktu, a agent zostaje w `AFTER_CONTACT` bez ścieżki powrotu (powrót do AVAILABLE robi zapis dyspozycji). Zachowanie odziedziczone ze starego `closeTab`, ale FE-132 jawnie mówi, że „dyspozycję zamyka się zapisem, nie ×", więc rozłączenie z × powinno prowadzić do ACW, nie usuwać karty. Test (`closing PHONE tabs`) mockuje `hangupCall` i asercjonuje `tabs.toHaveLength(0)`, czyli utrwala błąd. **Fix:** po `hangupCall()` NIE zamykać karty (lifecycle przełączy ją na WRAPPING i pokaże dyspozycję); fokus przenieść na panel dyspozycji; test z prawdziwym `CallLifecycleService` (karta -> `WRAPPING`, marker ACW).
- **[MAJOR-2] `confirmClose()` ~l.495-505 — wyścig „stan zmienił się przy otwartym dialogu"** — sprawdzane jest tylko `tabs().find(id)`. Gdy klient rozłączy się przy otwartym dialogu, karta PHONE przechodzi na `WRAPPING` (istnieje), a potwierdzenie i tak wykona `hangupCall()` (no-op/`session.set(null)`) i usunie kartę z dyspozycją niezapisaną (utrata ACW). Dla RETURN: dialog „zwróć kontakt ze szkicem" wisi dla karty, której już nie ma, a potwierdzenie cicho nic nie robi. **Fix:** w `confirmClose` re-walidować: HANGUP tylko gdy `tab.status !== 'WRAPPING'` i `session()?.contactId === tab.contactId`; dodatkowo `effect`, który zamyka `pendingClose`, gdy karta zniknie lub wejdzie w `WRAPPING`. Test: zmiana stanu przy otwartym dialogu.
- **[MAJOR-3] `onTabKeydown` l.~369 — `Delete` bez `event.repeat`** — przytrzymany/powtarzany klawisz: pierwszy keydown uruchamia zwrot (EMAIL bez szkicu = natychmiast, bez pytania), karta znika, fokus przeskakuje na sąsiednią kartę (`removeTabAndMoveFocus`), kolejny auto-repeat keydown trafia w TĘ kartę i zwraca następny kontakt. Straty: kaskadowe, nieodwracalne ABANDONED kilku kontaktów. **Fix:** `if (event.repeat) return;` przed `requestClose`; test z `repeat: true`.
- **[MAJOR-4] `removeTabAndMoveFocus` l.~536-548 + `returnToQueue` — kradzież fokusu po asynchronicznym sukcesie** — fokus ustawiany bezwarunkowo po odpowiedzi API. Agent, który po kliknięciu × przeszedł na inną kartę i pisze w edytorze, dostaje fokus skradziony do paska kart po ~100-500 ms (utrata wpisywanego znaku/zaznaczenia). Łamie też ducha FE-133 („fokus nie jest kradziony"). **Fix:** przenosić fokus tylko gdy `document.activeElement` jest na zamykanej karcie/jej ×, w `body` lub w usuwanym panelu (zapamiętać „focus was inside" w `requestClose`, nie po odpowiedzi). Test: fokus w edytorze innej karty w trakcie zwrotu.
- **[MEDIUM-5] `confirmClose` HANGUP dla `RINGING`** — × / Delete na dzwoniącej karcie PHONE pyta „Rozłączyć rozmowę?" i woła `hangupCall()`, a ta gałąź (`softphone.service.ts:295`) dla `RINGING` tylko zeruje sesję, bez `activeCall.reject()` i bez HTTP. Połączenie dzwoni dalej po stronie Twilio/backendu, a agent nie ma karty. **Fix:** dla `session.state==='RINGING'` użyć `CallLifecycleService.rejectRingingCall()` (usuwa kartę i odrzuca) albo wyłączyć × na dzwoniącej karcie; osobny tekst potwierdzenia „Odrzucić połączenie?".
- **[MEDIUM-6] `returnToQueue` error path** — każdy błąd = „karta pozostaje, spróbuj ponownie". Dla 404/409 (kontakt przepisany innemu agentowi po timeout `ContactAssignmentMonitor`, już zamknięty) ponowna próba nigdy się nie uda, a karta jest nieusuwalna (zombie; szkic też zostaje). Spec R1 mówi „4xx komunikat, nie zamykać", ale bez wyjścia awaryjnego agent jest uwięziony. **Fix:** rozróżnić status: 404/409 -> komunikat „kontakt nie jest już Twój" + zamknięcie karty (po potwierdzeniu, gdy jest szkic); inne błędy -> obecne zachowanie. Test dla 409 (dziś asercja „karta zostaje" dla 409 utrwala pułapkę).
- **[MEDIUM-7] `newContactEffect` l.~300-318 — fałszywe „Nowy kontakt" przy montażu** — `knownTabIds` startuje pusty, a `ContactTabStore` jest singletonem root. Przy każdym ponownym wejściu na `/agent/desktop` (powrót z innej trasy) wszystkie istniejące nieaktywne karty nie-PHONE są „świeże" i ogłaszany jest pierwszy z nich jako nowy kontakt. Poza tym `find` ogłasza tylko jedną kartę, gdy w jednym ticku dojdzie kilka (np. recovery), a tekst nie jest nigdy czyszczony, więc identyczny komunikat (ten sam klient, ten sam kanał) nie zostanie ogłoszony ponownie. **Fix:** zainicjować `knownTabIds` z aktualnych kart przy tworzeniu komponentu (pierwszy przebieg tylko zapisuje), ogłaszać wszystkie nowe (łączyć lub kolejkować), czyścić tekst po renderze jak w `ringingAnnouncement` (clear -> `afterNextRender` -> set). Test: remount z 2 kartami nie ogłasza; dwa kontakty naraz.
- **[LOW-8] Brak ochrony treści karty podczas zwrotu** — w trakcie `returningTabIds` panel e-mail/social jest aktywny; agent może wysłać odpowiedź, a potem `abandon` zakończy się sukcesem (ABANDONED po wysłanej odpowiedzi). **Fix:** `inert`/wyłączenie panelu karty w locie albo ignorowanie wyniku, gdy karta zniknęła i oznaczenie kontaktu jako wysłany.

### Security Concerns
_None identified._ (`SKIP_ERROR_TOAST` przez `HttpContext` używany poprawnie; brak interpolacji HTML; nazwy kontaktów renderowane przez interpolację Angulara.)

### Architecture / Pattern Violations

- **[MEDIUM-9] `agent-desktop.component.html` l.~232-318 — ryzyko `aria-required-children` (axe ≥ 4.5)** — `role="tablist"` zawiera dzieci `div[role=presentation]`, a w nich obok `role="tab"` także `<button>` × i `<span class="sr-only">`. Presentation przezroczyste dla przypisania kart, ale axe zgłasza „element has children which are not allowed: button" (tablist dopuszcza tylko `tab`). Test strukturalny sprawdza tylko brak potomka w tabie, nie reguł axe. **Fix (wybrać):** (a) przenieść × poza `tablist` (np. grupa/pasek akcji obok, powiązana `aria-label`), albo (b) wrapper `div role="presentation"` zostawić, ale × i opis dać `role="presentation"`-neutralnie przez układ DOM: tablist -> karty, a × w osobnym kontenerze pozycjonowanym CSS (absolute). Dodać test axe (`axe-core`/`vitest-axe`) na prawdziwym szablonie lub przynajmniej asercję „dzieci tablist = tylko tab/presentation z jednym tab".
- **[LOW-10] `agent-desktop.component.ts` `ngOnInit` `destroyRef.onDestroy(() => destroyed = true)`** — rejestrować w konstruktorze/polu; rozważyć `AbortSignal`/`takeUntilDestroyed` zamiast flagi. Subskrypcja `abandonContact().subscribe` bez `takeUntil` jest celowa (zwrot ma się domknąć), ale po zniszczeniu i tak woła `notifications`/`tabStore` — dopuszczalne, warto opisać komentarzem.
- **[LOW-11] `ContactService.abandonContact(id, skipErrorToast=false)`** — flaga boolean w API serwisu; lepiej osobna metoda lub obiekt opcji, bo wołający nie widzi znaczenia `true` (`abandonContact('c', true)`).

### Improvements & Suggestions

- **Focus po anulowaniu (`askToClose`, `rememberFocus`)** — przy kliknięciu myszą na × w Safari/Firefox (macOS) przyciski nie dostają fokusu, więc `activeElement` = `body` i powrót fokusu nic nie robi. Zapamiętać element z `event.currentTarget`/przekazać go do `requestClose(tab, trigger)`.
- **Fokus po zamknięciu nieaktywnej karty** — fokus ląduje na aktywnej karcie, nie na sąsiedniej zamkniętej (spec: „sąsiednia karta lub region"). Przy zamykaniu nieaktywnej karty wskazać sąsiada.
- **Zablokowane × bez informacji dla `Delete`** — `requestClose` na `WRAPPING` cicho wraca; Delete na karcie ACW nie daje żadnego komunikatu. Rozważyć ogłoszenie powodu (polite) lub focus na `aria-describedby`.
- **`closeLabel` dla PHONE** — „Rozłącz i zamknij" także dla zablokowanego ACW i dla RINGING (mylące). Rozdzielić etykiety wg stanu.
- **`title` + `aria-label` na `role=tab`** — czytnik może powtórzyć nazwę jako opis. `title` zostawić tylko dla widocznego skrótu (lub `aria-description` pominąć).
- **Tokeny** — nowe fallbacki hex w `__close`: `var(--text-3, #64748b)`, `var(--danger-text, #dc2626)` (kryterium „bez literałów hex"); usunąć fallbacki, tokeny istnieją w obu motywach. Marker używa wyłącznie par `*-soft`/`*-text` (OK). Zmierzyć kontrast (`--neutral-text` 40%L na `--neutral-soft` 94%L jasny; 80%L/28%L ciemny — wizualnie OK, brak pomiaru w testach). Disabled × `opacity:.5` — wyjątek WCAG, ale powód jest podany tekstowo (dobrze).
- **Martwy klucz i18n** `agent.desktop.closeContact` (nieużywany po zmianie) — usunąć z 4 plików.
- **Tłumaczenia metod w szablonie** (`tabAriaLabel`, `markerLabel`, `closeLabel`) — `translate()` nie jest reaktywne na zmianę języka przy OnPush; wzorzec odziedziczony po `getTabTypeLabel`, ale przy zmianie języka etykiety odświeżą się dopiero po zmianie kart. Użyć `translateSignal`/`selectTranslate` lub pipe.
- **Marker po `updateTabContactId`** — marker PHONE porównuje `session.contactId === tab.contactId`; po moście attended-transfer (`contactId` karty -> UUID) sesja może nadal mieć `CA_…`. Sprawdzić i objąć testem (`originalContactId`).
- **`MAX_ASYNC_TABS`** nie liczy `SOCIAL` (liczone tylko CHAT/EMAIL) — kontakty social omijają limit 3 (wpływ tylko na `MAX_TOTAL`). Poza zakresem (BE-156), ale warto zanotować.

### Testy — luki względem AC

- `Delete does nothing while typing in the editor`: zdarzenie wysyłane na `#reply` (stub), które nie jest potomkiem karty, więc test nie może się wywalić i nie dowodzi niczego o scoping (realna ochrona to `event.target !== currentTarget` — test na `.contact-tab__close`/zagnieżdżonym elemencie wnętrza karty brakuje). Brak testu `repeat`.
- Brak: wyścigu stanu przy otwartym dialogu (MAJOR-2), podwójnego kliknięcia × (guard `returningTabIds`, w locie z `Subject`), karty znikającej w locie, zwrotu bez zmiany fokusu na edytor (MAJOR-4), `Escape` w dialogu zamknięcia (fokus wraca na opener — test sprawdza tylko `tabs.length`, nie `activeElement`), 404, remountu z kartami (MEDIUM-7), `HANGUP` z prawdziwym lifecycle (MAJOR-1), RINGING × (MEDIUM-5), roving tabindex po zamknięciu/dodaniu, `aria-disabled` na × jako realnego blokowania `Delete`.
- Test „makes the first tab active and does not announce it" nie asercjonuje braku ogłoszenia (`live.textContent` pusty).
- Test marker `RINGING` nie sprawdza kombinacji z `DRAFT` (RINGING + szkic -> `Szkic`, zgodne z implementacją, ale niezapisane).
- `agent-desktop.remount.spec.ts`: poprawne dostosowanie (`setActiveTab`), brak uwag.
- Nie uruchamiano testów/lintu w ramach przeglądu (tylko analiza statyczna).

### Positive Observations

- `resolveTabMarker` to czysta funkcja z poprawnymi priorytetami; źródło prawdy stanu hold = `SoftphoneService.session()` per `contactId`, RINGING poprawnie NIE daje „Rozmowa", `tab.status==='HOLD'` świadomie ignorowany.
- `openTab` z jawnym `isActive` + „pierwsza karta aktywna"; wszystkie ścieżki PHONE (`incoming`, `outbound`, `contact-assigned`, recovery, konsultacja) wołają `softphoneService.incomingCall` zaraz po `openTab`, więc `ringingEffect` aktywuje kartę — brak regresji FE-114 (zweryfikowane w kodzie). `closeTab` aktywuje sąsiada zamiast pierwszej karty.
- × jako rodzeństwo `role="tab"`, `aria-disabled` zamiast `disabled` (zachowuje fokus), `aria-describedby` z powodem, cel 24x24 px, `Delete` ograniczony `event.target === currentTarget`.
- Brak usunięcia karty/szkicu przy błędzie API; `SKIP_ERROR_TOAST` zamiast podwójnego toastu; zwrot jednokrotny dzięki `returningTabIds`.
- i18n kompletne w pl/en/de/uk (te same klucze, poprawne diakrytyki, parametr `{{name}}`); testy na prawdziwym szablonie z podmienionymi tylko ciężkimi dziećmi.

### Summary
**Ocena: 3/5** — czysta implementacja znaczników i dobre odwzorowanie struktury ARIA, ale przepływ rozłączenia z × omija ACW, kilka wyścigów (zmiana stanu przy otwartym dialogu, auto-repeat Delete, kradzież fokusu po odpowiedzi API) i fałszywe ogłoszenie przy remoncie wymagają poprawek przed zamknięciem FE-132/FE-133.

### Priorytety
1. MAJOR-1/2 (hangup omija ACW, rewalidacja stanu w `confirmClose`), MAJOR-3 (`event.repeat`), MAJOR-4 (kradzież fokusu) — przed commitem.
2. MEDIUM-5 (RINGING), MEDIUM-6 (404/409 uwięziona karta), MEDIUM-7 (ogłoszenie przy montażu), MEDIUM-9 (axe `aria-required-children`).
3. Testy z listy luk, tokeny bez hex, martwy klucz i18n, LOW-8/10/11.

### Status poprawek (FE-132/FE-133, runda 2 — 2026-10-29)
- **MAJOR-1** naprawione: HANGUP wywołuje tylko `hangupCall()`, karta przechodzi na WRAPPING przez `CallLifecycleService`; test z prawdziwym lifecycle.
- **MAJOR-2** naprawione: `confirmClose` re-waliduje stan, `pendingGuardEffect` zamyka dialog gdy karta zniknie/wejdzie w ACW/zmieni się stan połączenia.
- **MAJOR-3** naprawione: `event.repeat` ignorowany dla Delete (test).
- **MAJOR-4** naprawione: fokus przenoszony tylko gdy po usunięciu karty wylądował na `<body>` (test: edytor innej karty w trakcie zwrotu).
- **MEDIUM-5** naprawione: × na dzwoniącej karcie = potwierdzenie „Odrzucić?” + `rejectRingingCall()`; PHONE bez połączenia (stale) zamykany bez dialogu.
- **MEDIUM-6** naprawione: 404/409 z `/release` zamyka kartę z komunikatem „nie jest już przypisany do Ciebie”, inne błędy zostawiają kartę i szkic (testy).
- **MEDIUM-7** naprawione: `knownTabIds` z aktualnych kart, ogłaszane wszystkie nowe, tekst czyszczony przed ustawieniem (testy remount/wiele naraz).
- **MEDIUM-9** naprawione: tablist bez dzieci DOM, `aria-owns` wskazuje tylko karty, × w osobnym elemencie obok karty; axe-core nie ma w zależnościach, więc test strukturalny zamiast axe.
- **LOW-8** naprawione: panel karty `inert` + `aria-busy` w trakcie zwrotu. **LOW-10** naprawione: `destroyed` przez `DestroyRef` w konstruktorze. **LOW-11** naprawione: `abandonContact` bez flagi, osobna `releaseContact`.
- Improvements: fokus po Escape/anulowaniu wraca na trigger (fallback Safari), fokus na sąsiedzie także po zamknięciu nieaktywnej karty, ogłoszenie powodu przy Delete na ACW, etykiety × per stan, `title` tylko na nazwie, brak fallbacków hex w `__close`, usunięty klucz `closeContact`, etykiety reaktywne na zmianę języka, dopasowanie sesji do karty także po `originalContactId` (most attended-transfer) — wszystkie naprawione.
- **Odroczone:** `MAX_ASYNC_TABS` nie liczy SOCIAL (BE-156, poza zakresem).

### Status poprawek — runda 3 (test w przeglądarce, 2026-10-29)
- **Wyścig release vs ponowne przypisanie:** `ContactTabStore` śledzi `beginRelease/noteAssignedDuringRelease/endRelease`; przypisanie tego samego `contactId` w trakcie zwrotu (alert service + recovery) jest odkładane, a po sukcesie karta jest otwierana ponownie (nieaktywna, z ogłoszeniem „Nowy kontakt”). Błąd zwrotu przy ponownym przypisaniu zostawia kartę. Testy: komponent, store, alert service.
- **Delete po ArrowRight:** fokus przenoszony synchronicznie w handlerze strzałek (test z dwoma zdarzeniami bez `await`).
- **Nazwy kart:** `normalizeContactName` (nowy `models/contact-name.ts`) stosowane w jednym miejscu (`openTab`, `updateTabCustomerInfo`) oraz w obsłudze przypisań async; ta sama nazwa w karcie, `aria-label`, `title`, ogłoszeniu i toaście.

---

## Review: FE-122 ACW (dyspozycja) jako niemodalny stan karty kontaktu — 2026-10-29

Zakres: `disposition-panel/*` (przepisany z `<dialog>` na `<section>`), `services/disposition-save.service.ts`, `components/acw-banner/*`, `agent-desktop.component.{ts,html}`, `contact-tab.store.ts`, `contact-tab.model.ts`, `contact-draft.store.ts`, i18n x4, specyfikacje. Ścieżki względem `frontend/src/app/features/agent/`.

### 🐛 Bugs / Critical Issues

- **BLOCKER-1 — `services/disposition-save.service.ts:57-66` (+ `agent-status.service.ts:128-147`): nieudana zmiana statusu na AVAILABLE zawiesza ACW na stałe.** Prawdziwe `AgentStatusService.changeStatus()` NIE zwraca błędu: `catchError(() => { toast; return EMPTY; })`, a przy `isChanging()` zwraca od razu `EMPTY`. Obserwable kończy się bez `next` i bez `error`, więc ani `next: () => this.finish(req)`, ani `error: () => … this.finish(req)` nie zostaną wywołane. Skutek: `savingIds` zawiera `contactId` do końca sesji, przycisk „Zapisz" jest `disabled` + `aria-busy` na zawsze, karta ACW nie zamyka się, × jest zablokowany w WRAPPING (FE-132), `closed$` nie emituje — agent musi odświeżyć stronę (a po odświeżeniu ACW znika, R3). Dyspozycja jest już zapisana na backendzie, więc to czysta pułapka UI. Ta sama ścieżka dla zbiegu z `isChanging` (np. PATCH `AFTER_CONTACT` jeszcze leci przy szybkim zapisie). Test `disposition-panel.component.spec.ts:276-284` ("a failed status change still closes the tab") jest nierzetelny: mockuje `changeStatus` jako `throwError`, czego prawdziwy serwis nigdy nie robi (maskuje błąd). **Fix:** w `save()` użyć `this.status.changeStatus('AVAILABLE').pipe(defaultIfEmpty(null))` / `finalize(() => this.finish(req))` (finish w `complete`/`finalize`, nie w `next`), albo `.subscribe({ complete: () => this.finish(req) })`. Usunąć martwą gałąź `error:` i toast `statusChangeError` (serwis i tak pokazuje własny `agent.status.errorChange`) lub rozróżnić sukces przez porównanie `status.current()` po zakończeniu. Poprawić test: mock `of()`/`EMPTY` (zachowanie realnego serwisu) i asercja, że karta się zamyka, `isSaving` wraca na false.

### 🐛 Major

- **MAJOR-2 — `components/acw-banner/acw-banner.component.ts:34-38` + `pages/agent-desktop/agent-desktop.component.html:405`: widok kalendarza (punkt otwarty) ukrywa formularz ACW, a baner też się chowa.** `inFront = url.startsWith('/agent/desktop') && tab.isActive` nie zna `calendarTabActive` (signal lokalny pulpitu, `agent-desktop.component.ts:228`; panel kart jest renderowany tylko `@if (!calendarTabActive())`). `ringingEffect` zamyka kalendarz tylko przy RINGING, nie przy końcu rozmowy. Scenariusz: agent ma otwarty kalendarz, rozmowa się kończy → karta WRAPPING jest `isActive`, formularz niewidoczny, baner ukryty, brak ogłoszenia — dokładnie ten przypadek, który brief chciał pokryć (AC „bez kradzieży fokusu, ale ostrzeżenie"). **Fix:** przenieść `calendarTabActive` do współdzielonego store'a (np. `ContactTabStore.calendarOpen` lub `AgentDesktopUiStore`) i w banerze: `inFront = desktop && tab.isActive && !calendarOpen()`; `complete()` ma też zamknąć kalendarz (`calendarOpen.set(false)`). Test: baner widoczny przy `calendarOpen=true` + aktywnej karcie WRAPPING.
- **MAJOR-3 — `disposition-save.service.ts:46-56`: podwójny toast przy błędzie zapisu.** `ContactService.setDisposition` nie ustawia `SKIP_ERROR_TOAST` (`core/interceptors/error-handler.interceptor.ts:25`), więc przy błędzie HTTP interceptor pokazuje toast i serwis dokłada własny `errorSave`. AC FE-122 wymaga „jeden toast" (FE-120). Test "one error toast" tego nie widzi, bo mockuje `ContactService`. **Fix:** przekazać `context: new HttpContext().set(SKIP_ERROR_TOAST, true)` w `setDisposition` (jak przy `/release` w FE-132) albo usunąć własny toast błędu i zostawić interceptor; dodać test z `HttpTestingController` + prawdziwym interceptorem. To nawrót wzorca z FE-112 (2. wystąpienie wcześniej, teraz 3.).

### ⚠️ Security Concerns

_None identified._ (Brak nowych wektorów; szkic dyspozycji tylko w pamięci, czyszczony w `closeTab`/`reset`/`rekey`.)

### 🏗️ Architecture / Pattern Violations

- **MEDIUM-4 — `disposition-panel.component.ts:122-127`: heurystyka `focusLost` kradnie fokus przy montażu.** Reguła „fokus tylko na żądanie" jest łamana przez `document.activeElement === body`: powrót przeglądarki (Alt+←/→), odświeżenie/rekonstrukcja widoku lub zniszczenie kontrolki, która miała fokus (np. zamknięty dialog, usunięta karta), kończą na `<body>` i formularz ACW zabiera fokus bez żądania agenta. Intencja (znika przycisk Zakończ w softphone) jest słuszna, ale to powinno być zdarzenie „rozmowa zakończona na tym pulpicie", nie sniffing DOM. **Fix:** `CallLifecycleService`/`markAsWrapping` ustawia `requestAcwFocus(tabId)` tylko gdy zakończenie nastąpiło na aktywnej karcie PHONE pulpitu i `activeElement` (przed zmianą) był wewnątrz softphone; usunąć `focusLost` z `ngOnInit`. Test: montaż formularza przy `activeElement === body` NIE przenosi fokusu.
- **MEDIUM-5 — `contact-tab.store.ts:169-178`: `wrappingSince` nigdy nie jest zerowany i nie jest odtwarzany.** `status === 'WRAPPING' ? (t.wrappingSince ?? Date.now())` — jeśli karta wróci do ACTIVE/HOLD i ponownie do WRAPPING (np. powtórny przypadek callbackModal/reuse karty), zegar ACW zacznie od starej wartości. Dziś `updateTabStatus` wywoływane jest tylko z `markAsWrapping`, więc brak triggera, ale API jest publiczne. **Fix:** przy przejściu na statusy ≠ WRAPPING ustawiać `wrappingSince: undefined`. R3 (odświeżenie strony): `agent-recovery.service` nie odtwarza WRAPPING (brak referencji) — zegar i karta ACW giną po F5, status backendu zostaje `AFTER_CONTACT`; udokumentować jako zależność FE-136 i sprawdzić, czy agent nie utknie w `AFTER_CONTACT` bez karty do zapisania.
- **MEDIUM-6 — `disposition-panel.component.ts:97-170`: brak cache'u dyspozycji, refetch przy każdym montażu.** `getAvailableDispositions` + `getContact` lecą przy każdym powrocie na kartę (2 requesty + skeleton + opóźniony fokus). Dodatkowo szkic może zawierać kod z listy fallback (`DISPOSITION_CODES`), a po powrocie przyjść lista z API bez tego kodu → `selectedCode` wskazuje na nieistniejącą kartę, a „Zapisz" wysyła nieistniejącą dyspozycję. **Fix:** cache listy per `contactId` w `ContactDraftStore`/`DispositionSaveService` (R2: kampania/kolejka nie zmienia się w trakcie ACW) oraz walidacja `selectedCode ∈ availableDispositions()` po załadowaniu (jeśli nie — wyczyść wybór i `submitAttempted` zostaje).
- **LOW-7 — `acw-banner.component.ts:34` `acwTabs()[0]` = „najstarsza" tylko wg kolejności kart.** Komentarz store'a mówi „oldest first", ale sortowanie to kolejność tablicy, nie `wrappingSince`. Przy 2+ kartach ACW baner pokazuje tylko jedną, o pozostałych informuje wyłącznie znacznik FE-133. **Fix:** `toSorted((a,b) => a.wrappingSince! - b.wrappingSince!)` i licznik „+N" w banerze.
- **LOW-8 — baner nie ma skrótu/pozycji w kolejności Tab.** `cc-acw-banner` jest po `<cc-app-shell/>` w DOM, więc agent klawiaturowy musi przejść całą stronę, żeby do niego dojść (AC „obsługa wyłącznie klawiaturą"). **Fix:** skrót FE-114 „przejdź do ACW" (wywołuje `complete()`), lub `aria-keyshortcuts`; ewentualnie ogłoszenie z informacją o skrócie.
- **LOW-9 — ogłoszenie banera powtarza się.** `@if (pendingTab())` w regionie `role="status"` wstawia tekst za każdym razem, gdy `pendingTab` przełącza się null↔karta (zmiana trasy desktop↔customers, przełączenie karty na pulpicie) — czytnik ekranu słyszy „Rozmowa z X zakończona…" wielokrotnie, choć nic się nie zmieniło. Zgodne z wzorcem `knownTabIds` z FE-133: ogłaszać tylko raz per `tab.id` (zapamiętać `announcedAcwIds`), tekst czyścić po zamknięciu.
- **LOW-10 — draft kluczowany `originalContactId ?? contactId` vs `rekey` po `tab.contactId`.** Panel zapisuje szkic pod `originalContactId`, `phoneNoteOf` czyta po `tab.contactId`, `updateTabContactId` rekey'uje tylko stary `contactId`. Przy moście attended-transfer w trakcie ACW szkic pod `originalContactId` nie jest przenoszony; `closeTab` czyści oba ID (OK, brak wycieku), ale utrata szkicu w tym brzegu jest możliwa. Ujednolicić klucz.
- **LOW-11 — `disposition-panel.component.html:7`/`:101` semantyka.** `role="radio"` na przyciskach bez nawigacji strzałkami/roving tabindex (obietnica ARIA radiogroup niespełniona; wcześniej istniało, ale nie jest już „zaryzykowanym modalem") oraz nagłówek zmieniony `h2→h3` bez weryfikacji, że w panelu karty istnieje poprzedzający `h2`. `aria-label` na textarea nadpisuje widoczny `<label for>` (WCAG 2.5.3 Label in Name — nazwa dostępna „Notatka do kontaktu, opcjonalna" vs widoczny tekst; sprawdzić dopasowanie).

### 🔧 Improvements & Suggestions

- `disposition-panel.component.ts:102`: `setInterval` co sekundę w strefie Zone.js wywołuje globalny tick CD (aplikacja nie jest zoneless); dla zegara ACW użyć `NgZone.runOutsideAngular` + `now.set` (sygnał i tak oznaczy komponent), albo `toSignal(timer(0,1000))` z `takeUntilDestroyed` zamiast ręcznego `OnDestroy`.
- Interplay z FE-131: wykluczenie `dispositionDraft` z `draftContactIds` jest **poprawne** — karta WRAPPING ma × zablokowany (`isCloseDisabled`), więc guard „zamknąć szkic?" nie ma kiedy zadziałać, a znacznik ACW i tak ma pierwszeństwo w `resolveTabMarker`. Jedyna ścieżka zamknięcia poza zapisem to wylogowanie (`reset`+`drafts.clearAll`) — OK.
- FE-114: `AgentHotkeysService` nie odwołuje się do dyspozycji, a jedyny skrót reagujący na pisanie (`?`) ma `isEditableElement` — brak regresji; ale brak testu, że `Esc` w polu notatek nie zamyka formularza **w prawdziwym szablonie pulpitu** (jest tylko w komponencie).
- `disposition-save.service.ts`: po zapisie jednej z dwóch kart ACW agent staje się `AVAILABLE` z drugą kartą wciąż w WRAPPING (R1 „dokańcza otwarte kontakty" — zgodne z briefem, ale warto jednoznacznie opisać w TASKS; routing zacznie przypisywać nowe kontakty w trakcie ACW drugiej karty).
- `finish()` przy wylogowaniu w trakcie zapisu: PATCH statusu pójdzie bez sesji (401); dodać guard `if (!authStore.isLoggedIn()) return` lub `takeUntil(logout$)`.
- `acw-banner.component.scss`: `position: fixed` lewy dół z-index 800 może zasłaniać treść/softphone na 1366×768 (WCAG 2.4.11 Focus Not Obscured) — zweryfikować w przeglądarce razem z FE-123.

### ✅ Positive Observations

- Zapis przeniesiony do `DispositionSaveService` (root) z `savingIds` per kontakt: przeżywa zniszczenie formularza, remontowany formularz czyta `isSaving` z serwisu (test „remounted form stays blocked"), pojedynczy punkt sprzątania przez `closeTab` (drafty + notatka PHONE), sąsiad liczony zgodnie z `closeTab`.
- `closed$` subskrybowane z `takeUntilDestroyed` w konstruktorze; zegar sprzątany w `ngOnDestroy`; wszystkie subskrypcje formularza z `takeUntilDestroyed` — brak wycieków.
- Zegar ACW pochodny od `wrappingSince` (przeżywa remount), poza regionem live; błąd walidacji `role="alert"` dopiero po próbie zapisu, z `aria-invalid` + `aria-describedby`; podpowiedź fallback zmieniona z `alert` na `status`.
- Baner: stały region `role="status"` (poprawnie, żeby wstawiony razem z tekstem nie był pomijany), brak `focus()`, test „never moves focus"; `requestAcwFocus/consumeAcwFocus` jednorazowe, reset w `reset()`.
- Usunięte obejścia modalne (`cancel`, `showModal`), brak nowych kolorów hex (tokeny), i18n kompletne w pl/en/de/uk z poprawnymi diakrytykami, usunięty martwy klucz `acwTimer`.
- Fokus w `setActiveTab` tylko przy jawnej aktywacji karty (strzałki nie wchodzą w tę ścieżkę).

### Testy — jakość
- Panel testowany na prawdziwym szablonie (dobrze), ale `AgentStatusService` jest mockowany niezgodnie z kontraktem (`throwError` zamiast `EMPTY`) — to ukrywa BLOCKER-1; `ContactService` mock omija interceptor — ukrywa MAJOR-3.
- Brak testów: baner przy otwartym kalendarzu (MAJOR-2), reentrancja `isChanging`, montaż przy `activeElement===body`, ogłoszenie banera nie powtarza się, wylogowanie w trakcie zapisu, `wrappingSince` po powrocie z WRAPPING.

### Summary
**Ocena: 3/5** — dobry rdzeń architektury (serwis zapisu poza cyklem życia formularza, zegar poza live region, baner bez kradzieży fokusu), ale realny `changeStatus` zwraca `EMPTY` na błąd, przez co nieudana zmiana statusu zawiesza ACW na stałe (a test to maskuje), kalendarz ukrywa formularz i baner jednocześnie, a błąd zapisu daje podwójny toast.

### Priorytety
1. **BLOCKER-1** (`changeStatus` → `EMPTY`: zakończenie w `complete`/`finalize`, poprawić mock w teście), **MAJOR-2** (kalendarz vs baner), **MAJOR-3** (`SKIP_ERROR_TOAST`) — przed commitem.
2. MEDIUM-4 (heurystyka `focusLost`), MEDIUM-5 (`wrappingSince`/R3), MEDIUM-6 (cache dyspozycji + walidacja kodu z szkicu).
3. LOW-7…11 i luki testowe z listy powyżej.

### Status poprawek FE-122 (runda 2)

- **BLOCKER-1 — naprawione.** `DispositionSaveService` czeka na zakończenie trwającej zmiany statusu (`isChanging`), woła `changeStatus('AVAILABLE')` i zamyka kartę w `finalize` (nie w `next`), więc karta zamyka się także gdy `changeStatus` kończy się pusto. Usunięta martwa gałąź `error:` i nieużywany klucz `agent.disposition.statusChangeError` (4 języki). Testy mockują realny kontrakt (`EMPTY`), plus test `isChanging`.
- **MAJOR-2 — naprawione.** Widok kalendarza jest współdzielony (`ContactTabStore.calendarOpen`, czyszczony w `reset`). Baner pokazuje się także przy otwartym kalendarzu, a jego przycisk zamyka kalendarz. Decyzja: gdy rozmowa kończy się do ACW przy otwartym kalendarzu, kalendarz zostaje otwarty i polegamy na banerze (bez kradzieży fokusu). Testy dodane.
- **MAJOR-3 — naprawione.** `ContactService.setDisposition` używa `SKIP_ERROR_TOAST`; serwis pokazuje jeden toast. Test z `HttpTestingController` i prawdziwym interceptorem.
- **MEDIUM-4 — naprawione.** Usunięta heurystyka `focusLost` z panelu. `CallLifecycleService` żąda fokusu tylko gdy rozmowa kończy się na aktywnej karcie PHONE na pulpicie (kalendarz zamknięty), a fokus jest w softphone lub zgubiony (nie w polu edycji). Testy: montaż z fokusem na `<body>` nie kradnie fokusu.
- **MEDIUM-5 — naprawione.** `wrappingSince` ustawiane przy wejściu w WRAPPING i zerowane przy wyjściu. R3 (odtwarzanie ACW po F5) zostaje w FE-136, bez zmian.
- **MEDIUM-6 — naprawione.** Cache dostępnych dyspozycji per contactId w `ContactDraftStore` (czyszczony w `clear`/`clearAll`; lista awaryjna nie jest cache'owana). Zapamiętany kod spoza załadowanej listy jest odrzucany.
- **LOW-7 — naprawione** (sortowanie po `wrappingSince`, "+N"). **LOW-8 — naprawione** (baner wcześnie w DOM powłoki, `<section>` z `aria-label`, pozycja wizualna bez zmian; skrót FE-114 nie dodany, odroczony). **LOW-9 — naprawione** (ogłoszenie raz per tab.id). **LOW-10 — naprawione** (`acwDraftKey`, test `rekey`). **LOW-11 — naprawione** (roving tabindex + strzałki/Home/End, `<label for>` bez `aria-label`; hierarchia: `h2` nazwy kontaktu w panelu karty, formularz `h3`).
- Ulepszenia: zegar poza strefą (`runOutsideAngular`); wylogowanie w trakcie zapisu nie zmienia statusu (guard `isAuthenticated`) i zwalnia formularz. Odroczone: sprawdzenie w przeglądarce, czy stały baner nie zasłania treści przy 1366x768 (FE-123).

---

## Review: FE-123 — układ 1366×768 (skala breakpointów, tokeny chrome, kolumny `clamp()`, rail sidenava agenta, `AcwReminderService` + `cc-acw-banner` floating/toolbar) — 2026-10-29

Zakres: niezacommitowane zmiany na `feature/epic-32-agent-ux-a11y` (23 pliki zmienione + `_breakpoints.scss`, `sidenav.component.spec.ts`, `acw-reminder.service.ts`). Testy `acw-banner`, `sidenav`, `app-shell` uruchomione lokalnie: 3 pliki, 28 testów zielonych. Nie uruchamiałem przeglądarki, więc kryteria pomiarowe (chrome ≤ 120/591, brak scrolla poziomego) oceniam tylko z kodu.

### 🐛 Bugs / Critical Issues

- **MAJOR-1 — `acw-banner.component.scss:25-28` + `sidenav.component.scss:344-353`: pływający baner zasłania stopkę sidenava (przełącznik zwijania i wskaźnik połączenia).** Baner jest `position: fixed; inset-inline-start: 1.5rem; inset-block-end: .375rem; z-index: 800`, szerokość do 28rem. Rezerwa `--shell-reserve-bottom` jest dodawana tylko do `padding-bottom` `.shell__content`, która zaczyna się za sidenavem (232 px lub rail 72 px). Baner dalej wisi nad lewym dolnym rogiem, czyli nad `.sidenav__footer` (toggle + `connection`) i nad dolnymi pozycjami menu na niskim oknie. Przy 1366 px baner (24…472 px) przykrywa całą szerokość raila i część treści. Skutek: przy aktywnym ACW agent nie kliknie przełącznika zwijania (WCAG 2.4.11 Focus Not Obscured, przy fokusie na toggle element jest całkowicie przykryty), a komentarz w SCSS („baner siedzi POD treścią") nie jest prawdziwy dla lewej kolumny. Sam FE-122 zostawił ten punkt do weryfikacji w FE-123. **Fix:** odsunąć baner od sidenava (`inset-inline-start: calc(var(--shell-sidenav-w, 0px) + 1.5rem)`, token ustawiany przez `app-shell` z `sidenavCollapsed`/breakpointu) albo wyrenderować baner w obrębie `.shell__main` (`position: absolute` względem kolumny treści) i wtedy rezerwa jest spójna z miejscem. Dodać test/E2E: przy `has-acw-banner` przełącznik sidenava jest klikalny.
- **MAJOR-2 — `sidenav.component.ts:302,475-488`: domyślny rail dla agenta praktycznie nie zadziała na żadnej przeglądarce, która już uruchomiła aplikację.** Dotychczasowy efekt zapisywał `cc_sidenav_collapsed` przy każdym utworzeniu sidenava (także wartość `false`, której użytkownik nigdy nie wybrał). Każdy agent, który wcześniej otworzył pulpit, ma w `localStorage` zapisane `'false'`, a nowa logika uznaje zapisaną wartość za wybór użytkownika (`stored !== null`) i rail się nie włącza. Rail pojawi się tylko na świeżych profilach, więc ręczna weryfikacja 1366×768 u developera/testera pokaże rozwinięty sidenav, a AC „160 px dla treści" będzie spełnione tylko częściowo. **Fix:** nowy klucz (`cc_sidenav_collapsed_v2`) zapisywany wyłącznie w `toggleCollapsed()`, stary klucz ignorowany (opcjonalnie jednorazowo usunięty), plus test „stary klucz `false` nie blokuje domyślnego raila".

### ⚠️ Security Concerns

_None identified._

### 🏗️ Architecture / Pattern Violations

- **MEDIUM-3 — `top-navbar.component.scss` (`__brand-text` `down(lg)`, KPI `down(lg)`): zmiany wspólnego navbara zmieniają zachowanie supervisora i admina (R2).** Tekst marki znika teraz dla WSZYSTKICH ról przy ≤ 1024 px (wcześniej ≤ 640), a pasek KPI pojawia się już od 1025 px (wcześniej od 1101). Zakres 1025–1100 px: KPI + hamburger + marka z tekstem + status + chip użytkownika + Wyloguj w jednym wierszu; nic w diffie nie dowodzi, że mieści się bez przewijania (poprzedni próg 1100 istniał właśnie po to, by tego uniknąć). Kontener `kpi` ma tiery, ale ich granice zależą od tłumaczeń (de/uk). **Fix:** zmierzyć 1025/1100/1280 px w pl i de dla AGENT i SUPERVISOR; jeśli ciasno, zostawić KPI od `1101` (osobny krok skali albo `bp.down(xl)`), a ukrywanie marki ograniczyć do tego, co faktycznie potrzebne wokół 945–1024 px.
- **MEDIUM-4 — `app-shell.component.ts:36`, `sidenav.component.ts:269` vs `_breakpoints.scss`: wartości TS powielają skalę bez żadnego strażnika.** `DESKTOP_BREAKPOINT = 1280` i `AGENT_RAIL_MAX_WIDTH = 1440` są zgodne z `xl`/`xxl` dzisiaj, ale rozjazd nastąpi przy pierwszej zmianie skali i nic go nie złapie (testy używają literałów 1334/1366/1440). **Fix:** test spec czytający `_breakpoints.scss` (import `?raw`, regex na `xl:`/`xxl:`) i porównujący z stałymi; albo jedno źródło w TS (`breakpoints.ts`) walidowane tym samym testem.
- **MEDIUM-5 — AC „breakpointy z jednej skali (grep)": poza agentem i powłoką zostają ok. 50 literałów `@media (max-width: Npx)` w 11 różnych wartościach** (480/520/540/560/600/620/640/768/900/1024…; supervisor, admin, tenants, auth), w tym wspólne komponenty używane na pulpicie agenta: `contact-detail-modal` (600), `confirm-dialog` (480), `disposition-list-editor` (480). Zakres tiketu mówi „agent + powłoka", ale AC mówi o grepie bez zawężenia. **Fix:** albo przepisać wspólne komponenty (3 pliki, trywialne), albo zawęzić AC w TASKS do powierzchni agenta i dopisać follow-up dla reszty.
- **LOW-6 — `agent-desktop.component.scss:~885-975`: deklaracje po `@include` z blokiem `@media` (mixed-decls).** W `&__avatar` mixin stoi przed `border-radius`, `background`, `display`…; Dart Sass traktuje deklaracje po zagnieżdżonej regule jako „mixed declarations" (ostrzeżenie deprecacji, a w przyszłości zmiana kolejności kaskady). **Fix:** przenieść `@include bp.compact-height` na koniec bloku (jak w pozostałych selektorach).

### 🔧 Improvements & Suggestions

- **Chrome na 768 px bez paska przeglądarki / F11:** `compact-height` to `max-height: 720px`. Okno 1366×768 w trybie pełnoekranowym (viewport 768) NIE jest kompaktowe i ma chrome 156 px. AC mówi o 591 px (okno z paskami), więc to zgodne, ale warto to jawnie opisać w DESIGN.md albo podnieść próg do 768, jeśli stanowiska działają w kiosku.
- **Budżet chrome = dokładnie 120 px (48+36+36), bez marginesu:** nie liczy się `shell__breadcrumbs` (min-height 34 px; sprawdzić, czy renderuje się na `/agent/desktop`), nagłówka kontaktu (~37 px), nagłówka e-maila (~46 px) ani panelu AI summary (~44 px). Dopóki nie ma pomiaru (screenshot/E2E 1366×768, `getBoundingClientRect` obszaru treści ≥ 450 px), AC 1 jest niezweryfikowane. Pomiar zalecam dopisać do FE-123 jako dowód (pl i de).
- **`styles.scss:70` `--desktop-main-min: 30rem` nie jest używany nigdzie** (martwy token, a opis zakresu „sensowne minimum dla treści (e-mail, czat)" spełnia tylko e-mail przez `min-width: 18rem`/`17.5rem`). Użyć jako `min-width` `.desktop__main` albo usunąć. Czat nie ma żadnego minimum.
- **`sidenav.component.ts:302` + `app-shell.component.ts:32`:** `sidenavCollapsed` w powłoce startuje jako `false`, a prawdziwa wartość dociera dopiero z efektu sidenava. Przy domyślnym railu agenta pierwsza klatka ma szeroki sidenav i animowany (`transition: margin-left .25s`) skok do 72 px przy każdym wejściu. **Fix:** inicjalizować `sidenavCollapsed` z tego samego źródła (np. wyeksportowana funkcja `defaultCollapsed(role)` lub `output` emitowany synchronicznie w `ngOnInit`) i wyłączyć transition do pierwszego renderu.
- **Dostępność skróconych treści:** `title` na `.contact-panel__info`, `.email-header__from/__to` działa tylko dla myszy. Przy nagłówku jednowierszowym z `ellipsis` użytkownik klawiatury/ekranu dotykowego nie dostanie pełnego adresu (WCAG 1.4.10/1.3.1 spełnione przez DOM, ale praktyczny dostęp nie). Pełny adres jest w wątku poniżej, więc to niski priorytet; rozważyć przełącznik „pokaż nagłówek" albo zostawić zawijanie dla `to` (adresy są dłuższe niż etykiety).
- **`acw-banner.component.html`:** na `<section>` jest jednocześnie `aria-label` i `title` (toolbar) o prawie tej samej treści; czytniki powtórzą nazwę jako opis. Wystarczy `title` na nazwie klienta w chipie albo `aria-describedby` zamiast `title`.
- **`acw-reminder.service.ts:17`:** `onDesktop` = `startsWith('/agent/desktop')` dopasuje także `/agent/desktop-xyz` (obecnie brak takich tras). Dopasować segmentowo (`url.split(/[?#]/)[0]` równe lub zaczynające się od `/agent/desktop/`). Singleton `providedIn: 'root'` z `toSignal` zostaje po wylogowaniu, ale stan pochodzi z `ContactTabStore` (czyszczony w `reset`), więc brak wycieku.
- **Zoom 200% (R3):** przy 1366 px CSS wychodzi ~683×~325 px; sidenav jest szufladą, kolumna klienta ukryta (`down(md)`), ale chrome 120 px to wtedy ok. 37% wysokości. Nie ma testu ani opisu weryfikacji; dopisać do raportu z pomiaru (WCAG 1.4.4/1.4.10).
- Tokeny chrome w DESIGN.md i `design.json` dopisane (skala, `has-acw-banner`) — dobrze; dopisać ostrzeżenie o MAJOR-2 (klucz localStorage) i wartość 1440 inkluzywną (`<=`) zarówno w CSS, jak i `innerWidth`.

### ✅ Positive Observations

- **Regresje FE-122 (punkt 1) — brak.** Region `role="status"` jest renderowany tylko w instancji `floating` (agent shell), stały i niezależny od miejsca rysowania karty; `announceEffect` czyta `pendingTab` (nie `visible`), więc przejście trasa↔pulpit nie ogłasza ponownie, a chip w toolbarze nie dubluje (test „toolbar instance has no live region" + test „first/live/changes" z MutationObserver).
- Widoczność przy otwartym kalendarzu zachowana: `pendingTab` uwzględnia `calendarOpen`, a chip jest w `<header>` pulpitu, który renderuje się także przy kalendarzu. `complete()` w serwisie ma identyczną sekwencję jak wcześniej (zamknięcie kalendarza, `setActiveTab`, `requestAcwFocus`, nawigacja) — fokus z przycisku tylko na jawną akcję, bez `focus()` przy pojawieniu się.
- Sprzątanie klasy `has-acw-banner`: `effect` przełącza klasę tylko z instancji `floating`, `DestroyRef.onDestroy` ją zdejmuje (testy: destroy, przejście na pulpit). Wylogowanie niszczy powłokę agenta, więc klasa znika; instancja toolbar nie dotyka klasy.
- Regresje FE-121/131…134 (punkt 2) — brak: w `agent-desktop.component.html` doszły tylko `<cc-acw-banner placement="toolbar" />` w nagłówku (poza `tablist`) i `title`/warunek na identyfikatorze w nagłówku kontaktu; `aria-owns`, × poza `role=tab` i handler skrótów FE-114 nietknięte. Cel × w pasku kart 24×24 (WCAG 2.5.8), przyciski toolbar `min-height: 1.75rem`, chip `1.5rem`.
- App-shell: zamykanie szuflady dzieje się tylko przy przekroczeniu `xl` (`wasDesktop`), więc ręcznie otwarta szuflada na wąskim oknie nie jest ruszana; `host: '(window:resize)'` (Angular sprząta listener), dostęp przez `document.defaultView?.innerWidth ?? 0` (SSR-safe). Sidenav używa `typeof window` i `try/catch` na `localStorage`; zapis przeniesiony z efektu do `toggleCollapsed()` — poprawna decyzja, test „nie zamraża wartości pochodnej".
- Rola agenta jest znana synchronicznie (`currentRole` = computed z tokenu), więc „rola wyliczana przed znaną rolą" nie wystąpi przy normalnym wejściu; supervisor/admin zachowują domyślnie rozwinięty sidenav (test R2).
- Skala w jednym partialu z walidacją nazwy (`@error`), mixiny `down/below/up/compact-height`; w całej powierzchni agenta, powłoce, sidenavie, navbarze i `ai-summary-panel` nie ma literału `px` w `@media` (zweryfikowane grepem); kolumny przez `clamp()` w tokenach, `min-width` w e-mailu; tablet-width navbar bez przepełnienia (`flex-shrink`/`min-width: 0` na chipie użytkownika).

### Testy — jakość
- Dobre: parytet placementów ACW, sprzątanie klasy, przejście przez `xl` w `app-shell`, tabela ról/szerokości w sidenavie.
- Brakuje: (a) testu starego klucza `cc_sidenav_collapsed='false'` (MAJOR-2), (b) testu spójności TS↔SCSS (MEDIUM-4), (c) żadnego automatycznego pomiaru układu (1366×768 pl/de, 1024, 1025–1100, zoom 200%), (d) kolizji banera z toggle sidenava (MAJOR-1).

### Summary
**Ocena: 3.5/5** — czysty, dobrze przetestowany podział ACW (jedno ogłoszenie, sprzątanie klasy, brak regresji FE-121/122) i spójna skala breakpointów, ale pływający baner nadal zasłania stopkę sidenava, domyślny rail agenta nie zadziała dla przeglądarek ze starym zapisem w `localStorage`, a kryteria pomiarowe (chrome ≤ 120/591, brak scrolla 1025–1100 i w `de`) nie mają żadnego dowodu.

### Priorytety
**Wymagane (przed commitem):**
1. MAJOR-1: baner nie może zasłaniać stopki sidenava (offset o szerokość sidenava albo render w kolumnie treści).
2. MAJOR-2: nowy klucz `localStorage` dla zapisu tylko z `toggleCollapsed()` + test starego klucza.
3. MEDIUM-3: pomiar/weryfikacja navbara 1025–1100 px (pl, de; AGENT i SUPERVISOR) i decyzja, czy zmiana ma dotyczyć innych ról.
4. Dowód pomiarowy AC 1 i 2 (screenshot/E2E 1366×768 pl+de, 1024) wpisany do FE-123.

**Zalecane:** MEDIUM-4 (test TS↔SCSS), MEDIUM-5 (3 wspólne komponenty albo zawężenie AC), usunięcie/użycie `--desktop-main-min`, inicjalizacja `sidenavCollapsed` bez skoku, dopasowanie segmentowe `onDesktop`, opis kiosku 768 px, zoom 200%.

**Drobne:** LOW-6 (mixed-decls w `&__avatar`), zdublowany komentarz „Low viewport:" w `agent-desktop.component.scss` (nagłówek kontaktu), import `AcwBannerComponent` stoi nad importami `@angular/core` w `agent-desktop.component.ts`, `title`+`aria-label` na chipie, `bp.below` zamiast ręcznego `- 1px` w `sidenav.component.scss`.

### Status ustaleń FE-123 (aktualizacja 2026-10-29, runda 3 — po poprawkach)

Ocena z rundy 1 pozostaje 3,5/5; poniżej stan ustaleń po rundach 2 i 3 (`/verify`: FE lint 0 błędów, format OK, 64 pliki / 745 testów; BE `mvn verify` 2839 testów, 0 błędów, 1 pominięty).

- **MAJOR-1 (baner zasłaniał stopkę sidenava): NAPRAWIONE** — pływający `cc-acw-banner` jest odsunięty o `--shell-sidenav-w`.
- **MAJOR-2 (stary klucz `localStorage` zamrażał domyślny rail): NAPRAWIONE** — nowy klucz `cc_sidenav_collapsed_v2` zapisywany tylko w `toggleCollapsed()`; stary klucz `cc_sidenav_collapsed` ignorowany i usuwany; test starego klucza dodany.
- **MEDIUM-3 (navbar 1025–1100 px, zmiana wspólna dla ról): ZWERYFIKOWANE POMIAREM** w przeglądarce — brak przepełnienia.
- **MEDIUM-4 (TS↔SCSS bez strażnika): NAPRAWIONE** — `breakpoints.ts` + test parytetu z `_breakpoints.scss`.
- **MEDIUM-5 (literały `px` w `@media` poza agentem): CZĘŚCIOWO** — 3 wspólne komponenty (`contact-detail-modal`, `confirm-dialog`, `disposition-list-editor`) przeniesione na skalę; pozostałe 27 plików (admin/auth/supervisor/tenants) → nowy ticket FE-137.
- **LOW-6 i pozostałe zalecenia/drobne (pomiar chrome, `--desktop-main-min`, inicjalizacja `sidenavCollapsed`, dopasowanie segmentowe `onDesktop`, `title`+`aria-label`, kolejność importów): NAPRAWIONE** w rundzie 3.
- **Dowód pomiarowy (AC 1 i 2): DOSTARCZONY** — 1366×768 (viewport 1334×549): chrome 156 → 120 px, treść kontaktu 558 → 782 px, wątek e-maila 229 → 303 px; brak poziomego scrolla przy 1024/1027/1100/1366/1888 px w pl/de/en; 1920×1080 bez zmian.
- **Otwarte (poza zakresem):** chip/baner ACW niezweryfikowany na żywo (Twilio), widoki supervisor/admin niezweryfikowane (MFA); formularz odpowiedzi e-mail przy 1024 px wymaga przewijania.

---

## Review: FE-124 (budżet `agent-desktop.scss`, fallbacki, ruch, modale) — 2026-10-29

Zakres: niezacommitowane zmiany w `agent-desktop.component.{html,ts,scss}`, nowy `components/queue-panel/*`, `styles.scss`, `add-break-modal`, `manual-callback-modal`, `adhoc-email-modal`, `email-thread-message`, `login.component.scss`. Pominięto `.env.local-demo`, `.claude/settings.local.json`, dump.

### 🐛 Bugs / Critical Issues

- **MAJOR-1 `email-thread-message.component.scss:190` — `var(--shadow-xs)` bez fallbacku, a token nie istnieje.** `--shadow-xs` nie jest zdefiniowany w `styles.scss` (grep: 0 trafień), więc po zdjęciu fallbacku `box-shadow` na hoverze chipa załącznika jest nieprawidłowy w czasie obliczania i spada do `none`. Przed zmianą było `var(--shadow-xs, var(--shadow-sm))`. To dokładnie ryzyko R2 z FE-124, które wymagało sprawdzenia tokenów w obu motywach. **Fix:** zdefiniować `--shadow-xs` w `:root` i w obu motywach albo użyć `--shadow-sm`. Wg DESIGN.md (Flat-at-Rest) najlepiej usunąć cień i zmienić tło/obramowanie na hoverze. `email-contact.component.scss:307` nadal ma `var(--shadow-xs, var(--shadow-sm))`, więc ten sam token jest w dwóch miejscach traktowany niespójnie.

### ⚠️ Security Concerns
_None identified._

### 🏗️ Architecture / Pattern Violations

- **MEDIUM-2 `agent-desktop.component.scss:787-801` — blok `prefers-reduced-motion` nie robi tego, co deklaruje komentarz.**
  - Globalny `styles.scss:316` ma `*{animation-duration:.01ms!important; animation-iteration-count:1!important}`. Lokalny `.status-btn__spinner{animation-duration:2.4s}` nie ma `!important`, więc przegrywa. Spinner (stan zajętości) znika w ~0,01 ms i jest jednorazowy, wbrew komentarzowi „keeps turning slowly".
  - Przed zmianą lokalny `*` miał to samo ograniczenie, ale nie obiecywał wolnego obrotu.
  - **Fix:** `animation-duration: 2.4s !important; animation-iteration-count: infinite !important;` albo zamiast obrotu statyczny wskaźnik, np. opacity (`animation: none` plus tekst/ikona). Warto też zdecydować, czy blok lokalny w ogóle jest potrzebny: samo `animation: none` dla kropek (`opacity:1`), `.ws-banner__dots span`, `.header-info__ws-indicator--connected` i `.no-contacts` globalny blok i tak ogranicza do jednej klatki, więc lokalny blok jest w większości redundantny, tak samo jak 6 innych lokalnych bloków w komponentach agenta.
  - Pokrycie (pkt 4): inne animacje na powierzchni agenta (`panel-in`, `dialog-enter`, `msg-enter`, `pulse-dot`, `slide-up`, `blink`) obejmuje blok globalny, więc nic się nie wymyka. Wyjątkiem są ewentualne animacje JS/WAAPI (nie znaleziono).
- **MEDIUM-3 Kontrast tekstu na płaskim nagłówku `--accent` (pkt 5): `adhoc-email-modal.component.scss` `__subtitle` i `manual-callback-modal.component.scss` `__subtitle` (`color-mix(in oklch, var(--accent-fg) 75%, transparent)`).**
  - Policzone dla tokenów z `styles.scss`: motyw jasny, biel 75% na `accent` oklch(55% .13 255) daje ok. **3,5:1**, co jest poniżej 4,5:1 dla tekstu 13 px (WCAG 1.4.3). Przed zmianą tło było ciemniejszym gradientem (tekst przechodził). Motyw ciemny: ok. 4,9:1 (OK).
  - Przycisk zamknięcia: ikona 85% to ok. 4,0:1 (≥ 3:1 dla komponentu UI, OK), jego tło 12–22% to tylko subtelna zmiana (1,25–1,5:1), więc granicę przycisku wyznacza ikona.
  - **Fix:** `__subtitle` w pełnym `var(--accent-fg)` (4,87:1 jasny, 7,35:1 ciemny) albo 90%+ i sprawdzone ≥ 4,5:1; `opacity` zamiast mieszania nie pomoże. Ikona zamknięcia: 100% w stanie spoczynku.
- **MEDIUM-4 Wyjście poza zakres / DESIGN.md.**
  - **Hover `btn-save`** (`manual-callback-modal:437-442`, `adhoc-email-modal:~512`) zachował dwuwarstwowy kolorowy cień akcentu i `translateY(-1px)`; spoczynek jest płaski, ale hover to „glow" i ruch dekoracyjny (Flat-at-Rest, „Do: hover = zmiana tła lub krycia"). Zrobić `background: color-mix(in oklch, var(--accent) 88%, black)` (albo istniejący token hover) bez cienia i `transform`.
  - **Pole fokusu:** zdjęcie `box-shadow: 0 0 0 3px accent-soft` i `outline: none` na rzecz `outline: 2px solid accent; outline-offset:0` w `add-break`, `manual-callback`, `adhoc-email` (6 miejsc) to zmiana wizualna spoza listy (ticket prosił o `:focus-visible` tylko w adhoc-email). Zgodne z DESIGN.md (globalny obrys 2 px), ale `outline-offset:0` plus `border-color: accent` daje pogrubioną obwódkę 3,5 px bez odstępu. Zalecane `outline-offset: 2px` i jedna wspólna reguła (mixin/globalna) zamiast 6 kopii.
  - `.editor-content` w adhoc-email nadal `outline:none` z pierścieniem `box-shadow` na `:focus-within` rodzica — działa, ale to inny wzorzec niż pola obok. Ujednolicić.
  - **Spoza listy w zakresie diffu:** `email-thread-message` `rgba(0,0,0,.06)` → `color-mix(var(--text-1) 6%)` zmienia kolor linii w ciemnym motywie (z czarnej na jasną); to poprawka, ale nieopisana. Nagłówek `add-break-modal` już był płaski (bez zmian).
  - `queue-item` przeniesiony 1:1 z `box-shadow: var(--shadow-sm)` w spoczynku i `--shadow-md` na hoverze: to dryf, który DESIGN.md (l. 261, 267) każe usuwać „przy następnej pracy nad ekranem". Skoro komponent powstaje teraz, zostawić samo `border-1`, hover zmienia tylko tło. `cursor: default` plus hover wygląda na klikalne, a element nie ma akcji.

### 🔧 Improvements & Suggestions

- **MINOR-5 `queue-panel.component.html:39` — `aria-label` na `<div>` bez roli.** `aria-label` na elemencie bez roli (`div`) jest ignorowany lub niespójnie czytany (tak samo był w oryginale, nie regresja). Lepiej `<time>`/`<span>` z `<span class="sr-only">`: „Czas oczekiwania 1:05" i `aria-hidden` na wizualnym czasie, albo `role="timer"`. Ticker co sekundę przy `aria-live` byłby uciążliwy, więc nie dodawać live region (dobrze, że go nie ma). `getWaitingTime()` jest wołany 2× na pozycję na każdy tick; wynik zapisać w `computed` albo `@let wait = getWaitingTime(item.waitingSince);`.
- **MINOR-6 `queue-panel.component.html:7` — `aria-label` badge to `items().length + ' ' + 'oczekujących'` bez separacji języków.** Przy `de`/`uk` zdanie jest poprawne (liczba plus słowo), ale konkatenacja zamiast klucza z parametrem (`queueWaitingCount` z `{{count}}`) blokuje odmianę (pl: 1 oczekujący / 2 oczekujących). Jednak identycznie było przed wydzieleniem, więc to ulepszenie, nie regresja. `<ul role="list">` jest redundantne (nie ma `list-style: none` w Safari, dlatego rola celowa, zostawić).
- **MINOR-7 `queue-panel.component.ts:28` — ticker `now` odpala się nawet przy pustej kolejce.** Interwał co 1 s przez cały czas życia pulpitu (tak samo jak przed zmianą). Dla pustej kolejki to zbędne budzenie OnPush (zmiana sygnału tylko odświeża szablon, jeśli jest odczytywany; przy pustej liście `now()` nie jest czytany w szablonie, więc koszt to tylko timer). Opcjonalnie `computed`/`effect` tworzący interwał tylko, gdy `items().length > 0`.
- **MINOR-8 `queue-panel.component.scss:60` `font-size: 0.8125rem` ×2** (`__empty-text`, `__name`) to literał spoza skali tokenów; przy tickecie o ujednoliceniu rozmiarów warto użyć `--fs-xs`/`--fs-sm` (sprawdzić wartości z FE-118). Ten sam przypadek: `'Geist Mono', monospace` na sztywno zamiast tokenu fontu mono, jeśli istnieje.
- **MINOR-9 `queue-panel.component.spec.ts` — tylko 2 przypadki.** Dodać: (a) sprzątanie interwału po `fixture.destroy()` (`vi.getTimerCount()` = 0), (b) ikona dla każdego typu (`TYPE_ICONS` jest eksportowany logicznie przez `[attr.d]`), (c) odczyt `aria-label` badge i czasu, (d) dodanie/usunięcie elementu (`track item.id`), (e) test w kontekście `AgentDesktopComponent` (`<app-queue-panel>` w `<aside>`), bo 5 specyfikacji pulpitu dostarcza `QueueStateService` mockiem, który teraz jest wstrzykiwany przez komponent potomny (działa, ale te mocki stały się szumem, tam gdzie nie ma asercji na kolejkę).
- **Budżet (pkt 6):** margines ~1–50 B jest zbyt cienki: każda kolejna zmiana, np. dopisanie reguły fokusu w FE-125, przekroczy 12 kB. Źródło ma 17,4 kB (po minifikacji poniżej 12 kB). Największe, w pełni wydzielalne bloki: **„Contact Tabs" (l. 341–562, ~220 linii)** i **„Contact Panel" (l. 563–723, ~160 linii)**. Rekomendacja w kolejności opłacalności: (1) `app-contact-header` (nagłówek kontaktu z badge typu `contact-panel__*` i wspólnym blokiem „Type badge tones", l. 817+) z `input()` na `ContactTab`, czysto prezentacyjny, bez ryzyka dla `role=tab`/`aria-owns` z FE-121; (2) badge typu jako mały `cc-contact-type-badge`, używany także przez pasek kart (usuwa 4 powtórzone reguły tonu); (3) pasek kart (`tablist`) zostawić w rodzicu, bo ma delikatne zależności ARIA i skróty FE-114. Uzyskasz 3–5 kB zapasu bez dotykania zachowania.
- **Dowód budżetu:** w tickecie AC 1 wymaga „bez ostrzeżenia w `npm run build`"; dołączyć do FE-124 liczby przed/po z `npm run build` (18,11 → <12 kB) i fakt, że `maximumWarning` w `angular.json` to 12 kB dla `anyComponentStyle`, a nie dla pliku źródłowego.

### Weryfikacja punktów zadania

1. **Wydzielenie `queue-panel`: zachowanie bez zmian.** Ticker `interval(1000)` z `takeUntilDestroyed(inject(DestroyRef))` w konstruktorze (kontekst wstrzykiwania poprawny), zero wycieku; `OnPush` poprawny, bo `now` i `items` to sygnały odczytywane w szablonie; dane wejściowe nadal z `QueueStateService.queueItems` (singleton). Brak kliknięć i akcji w oryginale, więc nic nie zgubiono. `TYPE_ICONS: Record<QueueItem['type'], string>` jest bardziej bezpieczny niż `switch` (kompilator wymusi nowy typ). Jedyna zmiana: ticker żyje teraz razem z komponentem (taki sam cykl życia). `display: contents` na hoście zachowuje flex sidebara (`.queue-panel{flex:1}` działa jako dziecko `aside`); `app-queue-panel` jest czysto prezentacyjnym wrapperem, a brak `display: contents` problemów a11y dla elementu bez roli. Wszystkie 4 języki mają klucze `queueTitle/queueWaiting/queueWaitTime/queueEmpty`.
2. **Usunięte reguły CSS są martwe:** `limit-banner`, `desktop__tab-nav*`, `phone-placeholder`, `email-placeholder` — brak trafień w `*.html`/`*.ts`/`*.scss` całego `src`. Dynamiczne `[class.contact-tab-item--phone|chat|email|social]` (html:197-200) nadal obsługuje przeniesiony blok „Type badge tones" (l. 818-836). `chat-placeholder` (używany w html:343 i w `copy.spec`) został zachowany. Brak regresji.
3. **Tokeny po zdjęciu fallbacków:** `bg-input`, `accent-fg`, `accent-soft`, `bg-subtle`, `bg-elevated`, `border-control(-hover)`, `border-2`, `shadow-sm/md`, `violet`, `violet-text`, `danger(-text)`, `text-muted`, `text-3`, `radius-md` są zdefiniowane w obu motywach (2 trafienia); `fs-2xs`, `ease-standard`, `duration-fast/normal` w `:root` (1, niezależne od motywu); `ease-out-expo/quart` dodane. **Jedyny brak: `--shadow-xs` (MAJOR-1).** Grep fallbacków, hex, `rgba`, `$ease-spring` w 7 dotkniętych plikach = 0.
4. **`prefers-reduced-motion`:** patrz MEDIUM-2; poza spinnerem pokryte.
5. **Kontrast:** patrz MEDIUM-3.
6. **Budżet:** patrz Improvements.
7. **Wyjście poza zakres:** patrz MEDIUM-4. `--ease-spring` zostaje aliasem; `--ease-out-expo` ma tę samą krzywą (bez odbicia, zgodnie z tickiem). Baner błędu w `login` ma pełną ramkę 40% `danger`: spełnia „bez side-tab", kontrast obramowania nie jest wymogiem (tekst `danger` na tle `danger-soft` nietknięty).

### ✅ Positive Observations

- Czyste wydzielenie: zero zmian zachowania, `Record<…>` zamiast `switch`, `DestroyRef`/`takeUntilDestroyed` w kontekście wstrzykiwania, sensowny spec z fake timers (ticker `1:05 → 1:10`).
- Z rodzica usunięto wszystkie powiązane symbole (`interval`, `QueueItem`, `QueueStateService`, `trackByQueueId`), brak martwych importów.
- Usunięcie `::-webkit-scrollbar` i fallbacków hex bez tokenów brakujących (poza `--shadow-xs`); `color-mix(in oklch)` zamiast `rgba` działa poprawnie w obu motywach (tekst `--text-1` jako baza cienkich linii).
- Zdjęcie `transition: width` panelu klienta i `will-change` — zgodne z celem ruchu „stan, nie dekoracja".
- Bounce usunięty ze wszystkich modali, aliasy tokenów dla kompatybilności wstecznej.

### Summary
**Ocena: 3.5/5** — solidny, bezpieczny refaktor wydzielenia kolejki i czyszczenie dead CSS, ale po zdjęciu fallbacków zostaje niezdefiniowany `--shadow-xs`, komentarz o spinnerze w `reduced-motion` jest nieprawdziwy, subtytuł na płaskim nagłówku jasnego motywu ma ok. 3,5:1, a margines budżetu to praktycznie zero.

### Priorytety
**Wymagane (przed commitem):** MAJOR-1 (`--shadow-xs`), MEDIUM-3 (kontrast subtitle ≥ 4,5:1), MEDIUM-2 (spinner w reduced-motion albo poprawić komentarz), MEDIUM-4 (hover `btn-save` bez cienia/`translateY`).
**Zalecane:** wydzielić `app-contact-header` (+ badge typu) dla 3–5 kB zapasu budżetu, uzupełnić spec kolejki (sprzątanie interwału, aria), usunąć cienie z `queue-item`, wspólna reguła fokusu zamiast 6 kopii.
**Drobne:** `aria-label` na `div`, podwójne wywołanie `getWaitingTime`, literały `0.8125rem` i fontu mono, interwał przy pustej kolejce.

### Status ustaleń FE-124 (aktualizacja 2026-10-30, runda 3 — po poprawkach)

Ocena senior-code-reviewer: 3,5/5. Wszystkie ustalenia naprawione w rundzie 2:
- **MAJOR-1** `--shadow-xs` (niezdefiniowany token w `email-thread-message`) — naprawione (usunięty, hover chipa tłem).
- **MEDIUM-2** spinner przy `prefers-reduced-motion` — naprawione (statyczny; komentarz zgodny ze stanem faktycznym).
- **MEDIUM-3** kontrast subtytułu nagłówka modali — naprawione (pełny `--accent-fg`: 4,87:1 jasny / 7,35:1 ciemny).
- **MEDIUM-4** hover/fokus/cienie (`btn-save`, `queue-item`) — naprawione (płaski przycisk, hover tylko tłem, bez cieni i `translateY`; fokus przez mixin `field-focus`).
- **Wszystkie MINOR** — naprawione (m.in. `aria-label`/`sr-only` w `queue-panel`, odmiana licznika przez `Intl.PluralRules`, ticker tylko przy niepustej kolejce, tokeny `--fs-sm`/`--font-mono`, rozszerzony spec kolejki).
- **Budżet:** `agent-desktop.component.scss` 18,11 → 9,00 kB po kompilacji (zapas 3,0 kB) dzięki wydzieleniu `app-contact-header`, `app-ws-banner`, `app-no-contacts`; metoda: ostrzeżenie `anyComponentStyle` w `ng build`.

**Runda 3 (znalezisko z przeglądarki):** podwójny pierścień fokusu w edytorach e-maila (`adhoc-email-modal`, `email-reply` w `email-contact`) — naprawione: jeden pierścień na wrapperze przez `:has(...:focus-visible)` (`editor-content` outline none, wrapper outline 2 px, offset 2 px; zweryfikowane w przeglądarce dla `adhoc`).

**Otwarte (poza zakresem FE-124):** `--color-primary` bez definicji w `customer-panel.component.scss:417` i nieużywany klucz `agent.desktop.queueWaiting` → FE-125; komponenty ponad 12 kB i bundle initial 567 kB > 500 kB → FE-138; niezweryfikowane na żywo: lista kolejki z pozycjami (WS, 9 testów), `prefers-reduced-motion`, edytor odpowiedzi na pulpicie po rundzie 3.

---

## Review: FE-125 (część A) — 2026-10-30

Zakres: `customer-panel.component.scss`, `agent-customers-tab.component.scss` (`--color-primary` → `--accent`), usunięty klucz `agent.desktop.queueWaiting` (pl/en/de/uk), `queue-panel` (`normalizeContactName` + test), `agent-desktop.component.ts` (`announce()` czyści region live po `ANNOUNCEMENT_CLEAR_MS` = 2000) + test. Uruchomiono `agent-desktop.tabs.spec.ts` i `queue-panel*.spec.ts`: 60/60 zielone.

### 🐛 Bugs / Critical Issues
_None identified._ (brak blockerów)

### MAJOR
_None identified._

### MEDIUM
- **MEDIUM-1 `agent-desktop.component.ts:405-410`** Callback `afterNextRender` ustawia `announcementTimer = setTimeout(...)` bez wcześniejszego `clearTimeout`. `clearTimeout` jest tylko na początku `announce()`. Dwa wywołania `announce()` przed renderem (np. `newContactEffect` + `requestClose`) kolejkują dwa callbacki: oba odpalają się w tym samym renderze, drugi nadpisuje uchwyt pierwszego timera, który nigdy nie zostanie anulowany. Skutki: (a) osierocony timer po `ngOnDestroy` (destroy czyści tylko ostatni uchwyt, a callback timera dotyka sygnału zniszczonego komponentu), (b) wcześniejsze wyczyszczenie tekstu drugiego ogłoszenia. Naprawa: `clearTimeout(this.announcementTimer)` tuż przed `setTimeout` w callbacku (i `if (this.destroyed) return;` na jego początku).
- **MEDIUM-2 `agent-desktop.component.ts:~59` (`ANNOUNCEMENT_CLEAR_MS = 2000`)** 2 s to dolna granica. Ogłoszenie w `role="status"` jest kolejkowane przez czytnik w momencie wstawienia tekstu, więc usunięcie węzła zwykle nie ucina mowy (NVDA/JAWS z Chrome/Firefox), ale zachowanie nie jest zagwarantowane. Przy wolnej mowie i długim tekście (`newContactAnnouncement` łączy kilka kontaktów przez join) oraz VoiceOver/Safari ryzyko ucięcia lub zgubienia jest realne, a testu na czytnikach nie ma. Zalecenie: 5000–10000 ms (koszt zerowy, `sr-only`), albo opis w komentarzu, że 2 s nie weryfikowano na czytnikach. Wartość to jedna stała, więc zmiana jest trywialna.

### MINOR
- **MINOR-1 `agent-desktop.tabs.spec.ts:725-754`** Test sprawdza tylko ścieżkę główną. Brak przypadków: (a) drugi `announce()` w oknie 2 s resetuje timer (nowy tekst nie jest czyszczony po resztce starego okna), (b) `destroy` anuluje timer (`vi.getTimerCount() === 0` po `fixture.destroy()`), (c) dwa ogłoszenia w jednym ticku (MEDIUM-1). Asercje `toContain` zamiast `toBe` osłabiają test. Fake timers są poprawnie izolowane (`useFakeTimers` po pierwszym `settle()`, `afterEach(useRealTimers)`); ryzyko: padnięta asercja przed `afterEach` nadal przywraca zegar, więc inne testy w pliku nie ucierpią.
- **MINOR-2 `queue-panel.component.spec.ts`** Nowy test pokrywa `Name <mail>` i `<mail>`, ale nie `''`, białych znaków ani `null`. `normalizeContactName` obsługuje `null`/`undefined`/`''` (zwraca `''`), więc kod jest bezpieczny, ale brakuje testu regresji. Przy pustej nazwie w kolejce zostaje pusty `<span class="queue-item__name">`; rozważ fallback do `customerIdentifier` (`displayName(item.customerName) || item.customerIdentifier`) i wtedy ukrycie zduplikowanej linii identyfikatora.
- **MINOR-3 `queue-panel.component.ts:72`** `protected readonly displayName = normalizeContactName;` stoi po metodach, między nimi a `trackByQueueId`; przenieść do bloku pól. Wywołanie funkcji w szablonie jest tanie (regex, OnPush), pipe nie jest potrzebny.
- **MINOR-4** Pozostałe `--color-primary` (z fallbackami hex) są w `supervisor/.../disposition-sets-page.component.scss` (l. 103-423). Token nadal niezdefiniowany, więc w całości działa na fallbackach. Poza zakresem FE-125A; do osobnego zadania. Zmiana w `customer-panel` (l. 417) i `agent-customers-tab` (l. 569) jest poprawna: `--accent` jest zdefiniowany w obu motywach (`styles.scss:137`, `:197`), a usunięcie fallbacku `#1976d2` ujednolica kolor linku.

### ⚠️ Security Concerns
_None identified._

### 🏗️ Architecture / Pattern Violations
_None identified._

### Weryfikacja punktów zadania
1. **Timer / sprzątanie / SSR:** `destroyRef.onDestroy` czyści timer (dobrze), `clearTimeout(undefined)` jest bezpieczne. SSR bezpieczne: `afterNextRender` nie wykonuje się na serwerze, więc `setTimeout` nigdy tam nie powstaje. Wyjątek: osierocony timer z MEDIUM-1.
2. **Czyszczenie po 2 s:** patrz MEDIUM-2.
3. **clear → set w jednym ticku przy OnPush:** działa. `set('')` jest zapisem sygnału czytanym w szablonie (zaznacza widok), a `afterNextRender` odpala się po renderze z pustym tekstem, więc DOM faktycznie zmienia się dwa razy (potwierdza test z ponownym ogłoszeniem tego samego tekstu). Czyszczący timer też zapisuje sygnał, więc OnPush odświeży widok bez ręcznego `markForCheck`.
4. **`normalizeContactName`:** null/undefined/`''` → `''`; regex bezpieczny (leniwy `.*?`, kotwica `$`, brak katastrofalnego backtrackingu). Patrz MINOR-2 (pusty span).
5. **Klucz i18n:** `agent.desktop.queueWaiting` nie jest używany nigdzie. Jedyne dynamiczne użycie to `` `agent.desktop.queueWaitingCount_${category}` `` (`queue-panel.component.ts:47`), który ma osobny prefiks z `_`, więc usunięcie jest bezpieczne. `supervisor.dashboard.queueWaiting` to inny, żywy klucz (nietknięty).
6. **JSON:** wszystkie 4 pliki parsują się poprawnie, w każdym usunięto dokładnie jedną linię (brak wiszącego przecinka, bo kolejny klucz istnieje).
7. **Testy:** zielone (60/60), fake timers nie wpływają na pozostałe testy pliku (patrz MINOR-1).

### ✅ Positive Observations
- Sprzątanie timera przez `DestroyRef` zamiast `ngOnDestroy`, spójnie z resztą komponentu; stała nazwana i opisana komentarzem.
- Mechanizm clear → set zachowany i teraz przetestowany dla powtórzonego tekstu.
- Zamiana `--color-primary` na istniejący token `--accent` bez fallbacku hex, zgodnie z kierunkiem FE-124.
- Usunięcie klucza we wszystkich 4 językach naraz, zweryfikowane brakiem konkatenacji.

### Summary
**Ocena: 4/5** — drobna, bezpieczna zmiana bez blockerów; do poprawy: osierocony timer przy dwóch ogłoszeniach w jednym ticku (MEDIUM-1), zbyt krótkie okno 2 s bez weryfikacji na czytnikach (MEDIUM-2) i braki w testach (reset timera, destroy, wartości puste).

### Priorytety
**Zalecane przed commitem:** MEDIUM-1 (`clearTimeout` w callbacku + guard `destroyed`), MEDIUM-2 (zwiększyć stałą lub odnotować brak weryfikacji na czytnikach).
**Drobne:** MINOR-1..3; MINOR-4 do osobnego zadania.

### Status ustaleń FE-125 (aktualizacja 2026-10-30, runda 2 — po poprawkach)

Ocena senior-code-reviewer (część A): 4/5. Ustalenia z rundy 1 naprawione w rundzie 2:
- **MEDIUM-1** osierocony timer regionu live — naprawione (`clearTimeout` w callbacku, brak osieroconych timerów po `destroy`).
- **MEDIUM-2** okno czyszczenia 2 s → 7 s (`ANNOUNCEMENT_CLEAR_MS`) — naprawione; wartość niezweryfikowana na czytnikach ekranu (dług weryfikacji).
- **Wszystkie MINOR (1–3)** — naprawione (rozszerzone testy timera i `normalizeContactName`, fallback do identyfikatora dla pustej nazwy w kolejce, porządek pól).
- **MINOR-4** `--color-primary` (i 7 innych niezdefiniowanych tokenów `--color-*`) w supervisor `disposition-sets-page.component.scss` — poza zakresem FE-125 → **FE-141**.
- **Otwarte (poza zakresem):** gradienty → FE-139; fallbacki hex → FE-140; drobne P3 → FE-142; weryfikacja na żywo: czytnik ekranu (`tablist` z `aria-owns`), prawdziwe połączenie przychodzące/ACW (Twilio), emulacja `prefers-reduced-motion`, znaczniki PHONE/„Szkic”.
- `/verify`: FE lint 0 błędów (10 wcześniejszych ostrzeżeń), format OK, 68 plików / 770 testów; BE `mvn verify` 2839 testów, 0 błędów, 1 pominięty.

---

## Review: FE-129 — 2026-10-30

Zakres: `frontend/src/app/shared/utils/duration-format.util.ts` (+spec), `top-navbar.component.{ts,html,spec.ts}`, `frontend/public/i18n/{pl,en,de,uk}.json`. Zmiany niezacommitowane.

### 🐛 Bugs / Critical Issues
- **MAJOR-1 `top-navbar.component.ts:79-100`** Reaktywność `workTimeSr`. `TranslocoService.setActiveLang()` robi `lang.next()` synchronicznie, a plik tłumaczeń ładuje się osobno i asynchronicznie (HTTP loader, ładowanie wyzwalają pipe/dyrektywa). `langChanges$` emituje więc PRZED załadowaniem tłumaczeń. `computed` przelicza się wtedy z `translate()`, które dla niezaładowanego języka zwraca klucz (`agent.desktop.kpiWorkTimeHours_other` itd.). Wynik jest zapamiętany, a nic go potem nie unieważnia, bo `translationLoadSuccess` nie jest zależnością. Czytnik dostaje klucz, dopóki nie zmieni się `workTimeSeconds` (KPI odświeża się rzadko). Dotyczy pierwszego przełączenia na język jeszcze niezaładowany (pl domyślny, więc en/de/uk). Test tego nie wykrywa, bo `TranslocoTestingModule` ładuje wszystkie języki synchronicznie. Ten sam błąd jest w `queue-panel.component.ts:39-48` (`badgeLabel`), z którego skopiowano wzorzec, więc to nie jest „sprawdzony wzorzec”, tylko ta sama usterka w drugim miejscu. Rekomendacja, w kolejności preferencji:
  1. `translateSignal` (transloco 8.3, `jsverse-transloco.mjs:1594`) dla trzech kluczy. Reaguje na język i na załadowanie. Klucze zależne od `rules.select(n)` przekazać jako signal, bo `translateSignal` przyjmuje dynamiczny klucz/parametry.
  2. Proste: pipe `transloco` w szablonie dla `sr-only`, np. `{{ key() | transloco: {count: n()} }}` dla godzin i minut (pipe sam czeka na load). Wymaga 2 spanów lub złożenia w szablonie, a klucz `kpiWorkTimeSr` przestaje być potrzebny.
  3. Najmniej elegancko: dodać do `computed` zależność od `toSignal(events$.pipe(filter(e => e.type === 'translationLoadSuccess')))`. Działa, ale to obejście.
  Rekomenduję 1 i naprawę `queue-panel` tym samym sposobem (osobny wpis, nie w tym tickecie). Dodać test z loaderem asynchronicznym (`TranslocoTestingModule` z `preloadLangs: false` lub własny loader z opóźnieniem): przełączenie języka, `await` na load, asercja tekstu.

### ⚠️ Security Concerns
_None identified._

### 🏗️ Architecture / Pattern Violations
- **MEDIUM-1 `public/i18n/en.json`, `de.json` (po 8 martwych kluczy)** Formy `_few` i `_many` dla en/de nie są nigdy wybierane (`Intl.PluralRules('en'|'de')` zwraca tylko `one`/`other`; sprawdzone uruchomieniem). To 4 martwe klucze godzin i minut w każdym z dwóch plików plus pary pl/uk `_other` (niedostępne dla liczb całkowitych). Utrzymują spójność kształtu, ale fałszywie sugerują, że są używane, i ktoś „poprawi” np. `de_few`. Rekomendacja: zostawić tylko kategorie realnie osiągalne w danym języku (en/de: `one`, `other`; pl/uk: `one`, `few`, `many`) albo zamienić na ICU MessageFormat, jeśli projekt go ma. Jeśli zostają, dodać do spec lub komentarza w kodzie informację, że to celowe. Minimum: test spójności, że każdy osiągalny klucz istnieje we wszystkich 4 plikach.

### 🔧 Improvements & Suggestions
- **MEDIUM-2 `top-navbar.component.ts:86-99`, `kpiWorkTimeSr`** Poniżej godziny czytnik powie „0 godzin 45 minut”. Poprawne gramatycznie, ale to szum: wizualnie `0:45`, a głos dodaje zerowy składnik. Rekomendacja: pominąć zerowe godziny (`45 minut`), a dla 0/0 podać „0 minut”. Wtedy `kpiWorkTimeSr` jako szablon łączący dwa człony zaczyna mieć sens (spójny separator), ale trzeba wtedy obsłużyć brak jednego z członów. Zerowe minuty przy pełnej godzinie (`4 godziny 0 minut`) również można pominąć („4 godziny”); do decyzji produktowej, odnotować w tickecie. Formy mnogie zweryfikowane: pl/uk 0 many, 1 one, 2 few, 5 many, 12 many, 22 few, 45 many; uk 21 one (nie `many` jak w pl), 101 one; en/de 1 one, reszta other. Wszystkie wpisane teksty są zgodne.
- **MEDIUM-3 `top-navbar.component.html:159-164`** Stan „—” (brak KPI): `aria-hidden` jest poprawnie zdejmowany i brak `sr-only`, ale czytnik odczyta gołe „—” (zwykle „pauza”/nic). Rekomendacja: w stanie bez danych dodać `sr-only` z krótkim tekstem „brak danych” (nowy klucz w 4 językach) albo użyć `aria-label` na kafelku. Dotyczy też trzech pozostałych kafelków, więc można zrobić w osobnym tickecie. Konstrukcja `aria-hidden` na wartości plus sibling `.sr-only` jest poprawna i nie dubluje odczytu. Klasa globalna `.sr-only` (`styles.scss:319`) wystarcza, a `position: absolute` nie ucieka poza kafelek (1×1 px).
- **MINOR-1 `top-navbar.component.html:134`, AHT** AHT zostaje w `m:ss` bez jednostki dla czytnika (odczyt „3:05” jest dwuznaczny, a sąsiedni kafelek to teraz `h:mm`). Dwa różne formaty bez jednostek obok siebie to ryzyko pomyłki także wzrokowej (`3:45` jako czas pracy vs `3:45` jako AHT). Poza zakresem ticketu (decyzja właściciela), ale warto dopisać do FE-139..142 lub nowego ticketu z `sr-only` dla AHT.
- **MINOR-2 `duration-format.util.ts:2,15`** Powielona logika „bezpiecznej sekundy” (`Number.isFinite && > 0 ? floor : 0`) w dwóch funkcjach. Wydzielić `toSafeSeconds()`. `Infinity` jest cicho zamieniane na 0 (akceptowalne, ale warto komentarz).
- **MINOR-3 `top-navbar.component.ts:76-77`** `protected formatMinSec = formatMinSec;` to zwykłe pole instancji, nie `readonly`. Dodać `readonly`. Alternatywa: `computed` na sformatowane wartości KPI zamiast wywołań metod w szablonie przy każdym CD (OnPush ogranicza koszt, więc tylko kosmetyka).
- **MINOR-4 `top-navbar.component.ts:83`** Komentarz JSDoc ma ponad 100 znaków (Prettier `printWidth: 100` nie łamie komentarzy, ale `npm run lint` bywa na to wrażliwy). Do skrócenia/złamania.

### Testy (kryterium 4)
- **MEDIUM-4 `top-navbar.component.spec.ts:78-93`** Test SR pokrywa tylko jedną wartość (13556 s = 3 h 45 min), więc w każdym języku sprawdza się tylko jedna kategoria mnogości godzin (few/other) i minut (many/other). Brakuje: 1 godzina i 1 minuta (`one`), 2 (`few`), 0 godzin, 22 minuty (`few` w pl/uk), 12 minut (`many`), 21 minut w uk (`one`). Rekomendacja: `it.each` po macierzy (język, sekundy, tekst).
- **MEDIUM-5 `top-navbar.component.spec.ts:86,92`** Mutacja współdzielonego `KPI` z resetem na końcu testu, bez `try/finally`. Jeśli asercja padnie, wartość 13556 zostaje w kolejnych testach i powoduje kaskadę fałszywych błędów. Użyć `beforeEach`/`afterEach` albo osobnego obiektu KPI per test.
- **MINOR-5** Brak testów: przełączenie języka w trakcie życia komponentu (patrz MAJOR-1), stan `kpi() === null` (brak `sr-only`, brak `aria-hidden`, tekst „—”), brak `aria-hidden` na AHT/pozostałych.
- **MINOR-6 `duration-format.util.spec.ts`** Dobre przypadki brzegowe dla `formatHoursMinutes` (0, 3599, 3600, 13556, ujemne, NaN) i kryterium z ticketu 225:56 → 3:45 jest pokryte. Brakuje: `formatMinSec` dla ujemnych/NaN (kod to obsługuje, test nie), ułamków (`3599.9` → `0:59`), `Infinity`, `splitHoursMinutes` dla 0/ujemnych/NaN oraz 86400+ (doba, np. `24:00`). Pierwsza `it.each` ma komentarz „225:56 as m:ss” bez asercji na to samo wejście w `formatMinSec`, ale ta wartość jest w drugiej tabeli, więc OK.
- Kryterium z ticketu „pas KPI mieści się w `de` przy 1366 px (pomiar w przeglądarce)”: nie sprawdzone w tym review (brak pomiaru w diffie). `h:mm` jest krótsze niż poprzednie `225:56`, więc regresji szerokości nie oczekuję, ale DESIGN.md:209 nadal mówi, że `de/en/uk` wymagają pomiaru, więc kryterium zostaje otwarte do pomiaru.

### Zgodność z DESIGN.md i CLAUDE.md
- Standalone, `computed`/`toSignal`, brak NgModule, prefiks klas zgodny. Brak nowych kolorów/tokenów, brak zmian CSS, brak fallbacków hex. Zgodne.
- i18n w 4 językach z polskimi diakrytykami: poprawne (godzina/godziny/godzin, minuta/minuty/minut). Ukraiński i niemiecki poprawne.
- Komentarze w kodzie po angielsku, zgodnie z CLAUDE.md.

### ✅ Positive Observations
- Floor zamiast zaokrąglenia, jawnie przetestowany (13556 → 3:45, nie 3:46), czyli dokładnie to, co było przyczyną błędu `225:56`.
- Logika formatowania wyniesiona do czystego, testowalnego utila z obsługą ujemnych i NaN, zamiast metody komponentu.
- Formy mnogie przez `Intl.PluralRules`, a nie ręczne `% 10`; pl/uk (one/few/many) poprawne dla wszystkich sprawdzonych wartości.
- Wzorzec `aria-hidden` na wartości wizualnej plus sibling `.sr-only` bez dublowania odczytu, i zdejmowanie `aria-hidden` w stanie „—”.
- Test sprawdza wszystkie 4 języki oraz wartość wizualną i atrybut `aria-hidden` jednocześnie.

### Summary
**Ocena: 3.5/5** — format `h:mm` i formy mnogie są poprawne i dobrze wydzielone, ale `workTimeSr` nie reaguje na załadowanie tłumaczeń (czytnik może dostać klucz po zmianie języka), a testy nie obejmują kategorii mnogości ani asynchronicznego ładowania.

### Priorytety
**Przed commitem:** MAJOR-1 (`translateSignal`/pipe + test z asynchronicznym loaderem), MEDIUM-5 (izolacja `KPI` w testach), MEDIUM-4 (macierz języków i wartości).
**Zalecane:** MEDIUM-2 (pominąć zerowe godziny), MEDIUM-1 (martwe klucze), MEDIUM-3 (stan „—”).
**Osobne zadanie:** ta sama usterka w `queue-panel.component.ts:39-48`; AHT bez jednostki (MINOR-1); pomiar `de` przy 1366 px.

### Runda 2 — 2026-10-30

Weryfikacja: `ng test` dla `top-navbar/*.spec.ts` + `duration-format*.spec.ts`: 4 pliki, 129 testów, wszystkie zielone. Ocena: **4.5/5**. Brak znalezisk blokujących commit.

| Znalezisko | Status | Uwagi |
|---|---|---|
| MAJOR-1 (`translate()` w `computed`) | NAPRAWIONE | Tekst rozwiązuje pipe `transloco`, w `computed` zostają tylko klucz i liczba. Dodany test z loaderem opóźnionym o 40 ms (przełączenie pl→en przed załadowaniem en): brak klucza w DOM, po załadowaniu "3 hours 45 minutes". |
| MEDIUM-1 (martwe klucze plural) | ZAAKCEPTOWANE | Klucze zostają, bo `kpi-layout.spec` typuje en/de/uk kształtem `pl.json`. Uzasadnienie w komentarzu `i18n note` w komponencie i test osiągalnych kategorii (pl/uk: one/few/many, en/de: one/other). |
| MEDIUM-2 (zerowe składniki) | NAPRAWIONE | "45 minut", "1 godzina", 0 s = "0 minut". Zweryfikowane macierzą 0/1/2/5/12/21/22 w 4 językach (uk 21 = one, pl 21 = many). |
| MEDIUM-3 (stan bez KPI) | NAPRAWIONE | Wspólny klucz `kpiNoData` w 4 kafelkach, wartość "—" ma `aria-hidden`, test na wszystkich 4 kafelkach w 4 językach. |
| MEDIUM-4 (macierz testów) | NAPRAWIONE | Pełna macierz plural + testy AHT i kombinacji h+min. |
| MEDIUM-5 (mutowanie `KPI`) | NAPRAWIONE | `kpiWith()` tworzy kopię, `KPI` otypowany `AgentKpiResponse`. |
| MINOR-1 (AHT bez jednostek dla czytnika) | NAPRAWIONE | `kpiAhtSr`, "3 min 5 s", w 4 językach. |
| MINOR-2/3 (`toSafeSeconds`, `readonly`) | NAPRAWIONE | |

Punkty szczególne:
- **Białe znaki w `sr-only` przy `@for`/`$last`:** poprawne. Angular zwija białe znaki w węźle tekstowym do jednej spacji, więc separator zapewnia sam układ szablonu, a `{{ $last ? '' : ' ' }}` jest redundantny, ale nieszkodliwy. Testy (po normalizacji `\s+`) potwierdzają "3 godziny 45 minut" w 4 językach. Brak podwójnych spacji istotnych dla czytnika.
- **Kategoria plural z `langChanges$` vs plik ładowany przez pipe:** niespójność jest możliwa wyłącznie przejściowo. `lang()` zmienia się synchronicznie przy `setActiveLang`, a pipe pokazuje nowy tekst dopiero po załadowaniu pliku. W oknie ładowania klucz wybrany regułami nowego języka może zostać rozwiązany w słowniku starego (np. pl→en dla 5 godzin: klucz `_other`, pl "5 godziny"). Okno trwa kilkadziesiąt ms, klucze istnieją we wszystkich językach, więc czytnik nigdy nie dostaje surowego klucza. Ryzyko niskie.
- **`aria-hidden` Handled i SLA:** poprawne. Wartość dostaje `aria-hidden="true"` tylko bez KPI (zamiast "—" czytnik mówi "brak danych"), z KPI wartość jest odczytywana, a `.sr-only` nie jest renderowany (test to sprawdza). Etykieta i podpis pozostają dostępne. Pasek SLA jest dekoracyjny, pusty `div`, bez wpływu na odczyt.

### Nowe uwagi (nieblokujące)
- **NIT-1 `top-navbar.component.html` (Handled, ok. l. 75-80)**: bez KPI kolejność odczytu to "Obsłużone, brak danych, dziś", bo `.sr-only` stoi między wartością a podpisem `kpiHandledSub`. Czytelniejsze: "Obsłużone, dziś, brak danych" albo pominąć podpis przy braku danych. Kosmetyka.
- **NIT-2 spec, test async-loadera**: sprawdza tylko brak `agent.desktop` w tekście w oknie ładowania. Dodanie asercji, że tekst nie jest pusty, domknęłoby przypadek "pipe zwraca pusty string do czasu załadowania". Opcjonalne.
- **NIT-3 `top-navbar.component.ts`**: `new Intl.PluralRules(this.lang())` tworzone przy każdym przeliczeniu `computed`. Koszt pomijalny (przeliczenie tylko przy zmianie KPI/języka), ewentualnie `computed` na reguły.
- **Wciąż otwarte, poza zakresem FE-129:** ta sama usterka reaktywności w `queue-panel.component.ts:39-48` (`badgeLabel`, `translate()` w `computed`) oraz pomiar `de` przy 1366 px.

**Status (2026-10-30, tura 60):** FE-129 ✅ zamknięty w `TASKS-FRONTEND.md` (oceny bez zmian: runda 1 3,5/5, runda 2 4,5/5). Usterka w `queue-panel` → nowy FE-143 (backlog, razem z NIT-1…NIT-3). Pomiar `de` przy 1366 px wykonany w przeglądarce: pas 381 px, etykiety i 4. kafelek sr-only wg container query z FE-134 (zamierzone, nic się nie ucina); przy 1920 px w `de` 4 kafelki, najgorszy przypadek `12:59` bez ucięcia.

---

## Review: FE-127 + FE-128 — 2026-10-30

Zakres: `admin-user-form.component.{ts,html,spec.ts}`, `queue-form.component.{ts,html,spec.ts}`, `softphone.service.ts` + nowy `softphone.service.spec.ts`, `frontend/public/i18n/{pl,en,de,uk}.json`. Zmiany niezacommitowane. Uruchomiono `ng test` dla 3 specs (18/18 zielone) i `prettier --check` (czysto). Parytet kluczy skryptem po spłaszczonych kluczach: 2780/2780/2780/2780, 0 brakujących, 0 nadmiarowych; wszystkie klucze ponownie użyte (`role.*`, `admin.userForm.errors.*`, `supervisor.userForm.errors.*`, `common.loading_data`) istnieją w 4 językach.

### 🐛 Bugs / Critical Issues
- **MAJOR-1 `queue-form.component.ts:213,219,233,239`** Kryterium akceptacji FE-128 #1 ("brak literałów PL w trzech plikach, grep poza komentarzami i `console.*`") NIE jest spełnione. W `queue-form.component.ts` zostały 4 literały PL bez diakrytyków w powiadomieniach: `` `Kolejka "${raw.name}" zostala zaktualizowana.` ``, `'Nie udalo sie zaktualizowac kolejki. Sprobuj ponownie.'`, `` `Kolejka "${created.name}" zostala utworzona.` ``, `'Nie udalo sie utworzyc kolejki. Sprobuj ponownie.'`. To dokładnie ten sam plik, który ticket wymienia w pkt (b), a użytkownik w en/de/uk dostaje toast po polsku. Autor przepisał tylko gettery walidacji. Rekomendacja: 4 nowe klucze `supervisor.queueForm.{successCreate,successEdit,errorCreate,errorEdit}` (z `{{name}}` w sukcesach) w 4 językach, `transloco.translate()` w handlerach `next`/`error` (moment zdarzenia, więc `translate()` jest tu poprawne; wzór: `admin-user-form.component.ts:304-339`), plus test (wywołanie `onSubmit` z mockiem `QueueService`, asercja `notifications.success/error` z tekstem z `pl`). Alternatywnie jawnie zawęzić AC w tickecie do walidacji, ale wtedy PRODUCT.md ("żaden tekst nie na sztywno") pozostaje naruszone.

### ⚠️ Security Concerns
_None identified._ Surowy `error.message` Twilio nie trafia już do UI/stanu (tylko `console.error`), co jest na plus.

### 🏗️ Architecture / Pattern Violations
- **MEDIUM-1 `admin-user-form.component.html:224` (`role="status"` na stałej podpowiedzi)** `#adm-skill-status` jest regionem live (`role="status"` = polite) i jednocześnie zawiera stałą podpowiedź. `loadSkills()` ustawia `skillsLoading=true` w `ngOnInit`, więc pierwszy render zawiera "Wczytywanie danych...", a po odpowiedzi tekst zamienia się na podpowiedź `skillsHint`. Efekt: czytnik ekranu ogłasza przy każdym otwarciu formularza zarówno zmianę stanu ładowania, jak i stałą instrukcję "Naciśnij Enter lub wybierz z listy..." (hałas, nic z tego nie jest zdarzeniem wymagającym uwagi). Dodatkowo ten sam element jest `aria-describedby` pola, więc opis pola zmienia się dynamicznie. Rekomendacja: zostawić `id="adm-skill-status"` + `aria-describedby` na zwykłym `<span class="form-hint">` dla podpowiedzi, a region live dać wyłącznie komunikatom stanu `skillsLoadFailed`/`skillsEmpty` (osobny element zawsze obecny w DOM, pusty, z treścią wstrzykiwaną tylko w tych dwóch stanach; `role="status"` działa tylko, gdy element istnieje przed zmianą treści). Stan `loading` raczej nie ogłaszać wcale (krótki, bez wartości). Test: asercja, że w stanie domyślnym podpowiedź nie leży w regionie live.
- **MINOR-1 `softphone.service.ts:60-62`** Dwa kolejne bloki JSDoc: stary `/** Last error from Twilio Device initialization (for diagnostics) */` został, dodano drugi tuż pod nim. Kompilator użyje tylko drugiego, pierwszy jest martwym, mylącym komentarzem. Usunąć stary. Przy okazji: `twilioDeviceError = signal<string | null>` przechowuje klucz, ale typ nie wymusza tego na konsumencie. Rozważyć unię `'agent.softphone.errors.tokenFetch' | 'agent.softphone.errors.device' | null` (typ `TwilioErrorKey`), żeby przyszły konsument UI nie wyrenderował klucza bez `| transloco`. Dziś nikt w UI sygnału nie czyta (grep: tylko serwis i spec), więc nie ma regresji, a klucze `agent.softphone.errors.*` są na razie "przyszłościowe" (nie martwe w sensie kodu, ale bez konsumenta w szablonie) — warto to wpisać w ticket konsumenta.

### 🔧 Improvements & Suggestions
- **MEDIUM-2 testy `admin-user-form.component.spec.ts:~125-208`** Brak testu stanu `skillsLoading`: żaden test nie sprawdza `skillsLoading() === true` w trakcie żądania (np. `Subject` zamiast `of`) ani tekstu `common.loading_data` w `#adm-skill-status`. Brak też testu: (a) że po `destroy` odpowiedź nie ustawia sygnałów (`takeUntilDestroyed`), (b) atrybutów `role="status"` / `aria-describedby="adm-skill-status"` na polu (AC a11y z opisu zadania), (c) trybu edycji (`user` ustawiony: `selectedSkills` z użytkownika nie powinny znikać z podpowiedzi, a `filteredSkills` ma je ukrywać). Test "a load error leaves the form usable" jest dobry (dociera do `createUser`), ale w trybie tworzenia; w edycji `updateUser` niepokryty.
- **MEDIUM-3 `softphone.service.spec.ts`** Pokryte tylko 2 gałęzie z 3 zmienionych: `tokenFetch` (500) i 404. Gałęzie `device.on('error')` (l. 130-134) i `catch` inicjalizacji (l. 140-145), które też zmieniły wartość sygnału na klucz `agent.softphone.errors.device`, nie mają testu (wymaga mocka `@twilio/voice-sdk` `Device`). Skoro ticket to zmiana kontraktu sygnału (tekst → klucz), brak pokrycia 2 z 3 miejsc zapisu to luka. Dodać test z `vi.mock` Device emitującego `error` i drugi z konstruktorem rzucającym.
- **MINOR-2 `pl.json` `supervisor.userForm.skillsHint` vs nowe `admin.userForm.skills*`** Terminologia w jednym elemencie statusu jest niespójna: istniejąca podpowiedź pl mówi "skill" ("...aby dodać skill"), a nowe `skillsLoadError`/`skillsEmpty` używają "umiejętności". W `pl.json` dominuje "skill" (21 wystąpień vs 4 "umiejętno"). Ujednolicić na jedną formę w obrębie formularza (rekomendacja: "umiejętności", zgodnie z etykietą pola i tickietem; wtedy poprawić też `skillsHint`, ale to zmiana istniejącego klucza, więc osobna decyzja).
- **MINOR-3 `uk.json:1188`** `supervisor.queueForm.errors.nameRequired`: "Назва обовʼязкова." używa U+02BC (ʼ), a reszta pliku (109 miejsc) ASCII `'` (np. "обов'язковий"). To jedyne wystąpienie ʼ w pliku, niespójne w wyszukiwaniu i diffach. Zamienić na `'`.
- **MINOR-4 `admin-user-form.component.ts` (gettery błędów)** Walidator `maxlength` dla imienia/nazwiska/email używa kluczy z `supervisor.userForm.errors.*`, a "required" z `admin.userForm.errors.*`. Mieszanie dwóch przestrzeni nazw w jednym getterze działa (klucze istnieją), ale utrudnia późniejsze zmiany. Opcjonalnie: sprzątanie w osobnym tickecie, żeby admin miał własny komplet. Nie blokuje; wspomniane w opisie jako świadome ponowne użycie.
- **MINOR-5 spec `queue-form`** Test używa `email.setErrors({ maxlength: ... })` po `setValue`, co jest sztuczne, ale zakomentowane i uzasadnione (walidator `email` Angulara sam odrzuca >254). Akceptowalne; nic do zmiany.

### ✅ Positive Observations
- Wzorzec reaktywności zgodny z lekcją z FE-129: gettery zwracają klucze, tłumaczy pipe `transloco` w szablonie (pipe czeka na załadowanie języka), brak `translate()` w polach i `computed`. `roleOptions` jako `computed` z `labelKey` bez tłumaczenia w środku, tłumaczenie w `<option>`. Grep `translate(` w obu komponentach: tylko handlery zdarzeń (poprawne miejsce).
- Konsumenci zmienionych API zaktualizowani: gettery (`nameError`, `firstNameError` itd.) i `roleOptions` używane wyłącznie we własnych szablonach/specach; pozostałe komponenty o tych samych nazwach getterów (login, tenant modale, campaign-form, user-form, email-settings) mają własne implementacje i nie są dotknięte. `twilioDeviceError` nie ma konsumentów poza serwisem i nowym spec.
- FE-127: `loadSkills()` z `catchError` + `takeUntilDestroyed(this.destroyRef)` w tej kolejności (błąd nie kończy strumienia i nie blokuje zapisu), zgodnie z `user-form`; `filteredSkills` filtruje po wpisanym tekście bez rozróżniania wielkości liter i ukrywa wybrane; `listbox-nav` (FE-126) dostaje dane z serwisu (test renderuje opcje po `ArrowDown`). Pierwszy `describe` poprawnie przeszedł z mutowania `availableSkills.set(...)` na mock serwisu (testuje realną ścieżkę).
- Tłumaczenia: forma bezosobowa/rozkazująca we wszystkich 4 językach, bez form rodzajowych ("Nie udało się" / "konnte nicht" / "Не вдалося"); de konsekwentnie "Mandant"/"Fähigkeiten"; brak martwych kluczy `admin.userForm.skills*`, `supervisor.queueForm.errors.*`, `agent.softphone.errors.*` poza uwagą o braku konsumenta dla `softphone.errors`.
- Brak nowych hex ani CSS (zmiany tylko w TS/HTML/JSON), standalone + OnPush zachowane, selektory bez zmian.

### Summary
⭐⭐⭐½ (3,5/5): technicznie czysta i dobrze przetestowana migracja getterów na klucze z poprawną reaktywnością, ale FE-128 nie domyka własnego kryterium #1 (4 literały PL w toastach `queue-form.component.ts`), a `role="status"` na stałej podpowiedzi to regres a11y.

**Blokuje commit/zamknięcie ticketu:** MAJOR-1 (literały w toastach `queue-form`). Przed zamknięciem FE-127 zalecane MEDIUM-1 (region live) i MEDIUM-2 (test stanu ładowania); MEDIUM-3 i MINOR-y nieblokujące (mogą pójść do backlogu).

### Runda 2 — FE-127 + FE-128 — 2026-10-30

**Ocena: 4,5/5. Nic nie blokuje commita.**

Weryfikacja wlasna: `npx ng test --watch=false --include=` dla 3 specow (queue-form, admin-user-form, softphone.service) = 3 pliki / 30 testow zielone. ESLint na zmienionych plikach: 0 bledow, 5 ostrzezen `no-console` w `softphone.service.ts`. Prettier: OK (pliki + `public/i18n`). Parytet kluczy pl/en/de/uk = 2784 w kazdym, roznica symetryczna pusta (skrypt Python). Wszystkie uzyte klucze istnieja we wszystkich 4 jezykach.

| Znalezisko | Status | Dowod |
|---|---|---|
| MAJOR-1 toasty queue-form | ZAMKNIETE | 4 klucze `supervisor.queueForm.{successCreate,successEdit,errorCreate,errorEdit}` w 4 jezykach, `transloco.translate()` w handlerach, interpolacja `{{name}}`. Grep PL (diakrytyki + ASCII-PL) w `queue-form.component.{ts,html}` i `admin-user-form.component.{ts,html}`: 0 trafien. |
| MEDIUM-1 region live | ZAMKNIETE | Osobny `.sr-only` `role="status"` zawsze w DOM, komunikuje tylko stan failed/empty (nie loading). `#adm-skill-status` jest zwyklym spanem pod `aria-describedby`. |
| MEDIUM-2 testy admin-user-form | ZAMKNIETE | Nowe testy przechodza. |
| MEDIUM-3 testy softphone | ZAMKNIETE | 5 testow przechodzi. Szew `protected createTwilioDevice(token)` + `vi.spyOn` jest akceptowalny: minimalny, 1 metoda, bez zmiany zachowania produkcyjnego, uzasadnienie (wspolne chunki z prawdziwym SDK) wiarygodne. Test rzutuje na `unknown`-owy interfejs `DeviceFactory`, wiec zmiana nazwy metody zlapie TypeScript tylko czesciowo (spyOn rzuci w runtime). |
| MINOR-1 JSDoc / typ | ZAMKNIETE | `TwilioDeviceErrorKey`, sygnal typowany. |
| MINOR-2 "skilli" w pl | ZAMKNIETE | `supervisor.userForm.skillsHint` pl = "...dodac skill." spojne z reszta UI. |
| MINOR-3 U+02BC | ZAMKNIETE | Skrypt: 0 wystapien U+02BC w 4 plikach i18n (uk uzywa `'`). |
| MINOR-4 | POMINIETE (backlog) | Zgodnie z decyzja autora. |

Uwaga do twierdzenia autora "w 3 plikach ticketu nie ma literalow ASCII-PL": prawda dla UI. W `softphone.service.ts` zostaly polskie komunikaty wylacznie w `console.warn/error/log` (linie 111, 117, 154, 211, 784), czyli diagnostyka dla dewelopera, nie tekst widoczny dla uzytkownika. Nie jest to regresja.

#### Nowe znaleziska
- **NEW-1 (MINOR, backlog):** `softphone.service.ts:69` `twilioDeviceError` nie ma zadnego konsumenta poza serwisem (grep po `src`, bez specow). Klucze i18n `agent.softphone.errors.*` istnieja i sa przetlumaczone, ale uzytkownik agent nigdy nie zobaczy bledu telefonii. Przed zmiana tez nie widzial (surowy string), wiec to nie regresja. Do rozwaznia osobny ticket: wyswietlic w pasku softphone przez pipe `transloco` z `role="alert"`.
- **NEW-2 (NIT):** `softphone.service.ts:133,138,196` i `:110,784` `console.log` powoduja ostrzezenia lintera `no-console` (0 bledow). Nie dotyczy tej zmiany, ale warto posprzatac przy okazji.

Podsumowanie: wszystkie poprzednie znaleziska domkniete i potwierdzone uruchomieniem, bez nowych problemow blokujacych. Pozostaja dwa drobne tematy do backlogu.

**Status (2026-10-30, tura 61):** FE-127 i FE-128 ✅ zamknięte w `TASKS-FRONTEND.md`, EPIC-32 zamknięty (oceny bez zmian: runda 1 3,5/5, runda 2 4,5/5). MINOR-4 → FE-144, NEW-1 → FE-145 (backlog).

## Review: FE-141 + FE-143 + FE-145 — 2026-10-30

Zakres: `disposition-sets-page.component.scss`, `queue-panel.component.{ts,html,spec.ts}`, `top-navbar.component.{ts,html,spec.ts}`, `softphone.service.{ts,spec.ts}`, `softphone.component.{ts,html,scss}`, nowy `telephony-error/*`, `frontend/public/i18n/{pl,en,de,uk}.json`. Zmiany niezacommitowane. Kontrasty policzone z wartości oklch z `styles.scss` (oklch -> OKLab -> liniowe sRGB -> WCAG), skrypt w scratchpadzie. Wyników `npm test`/lint/format/parytetu i18n nie powtarzałem (zgłoszone przez autora). Grep: 0 `--*` w pliku FE-141 bez definicji w `styles.scss`, 0 hexów/rgba.

### Oceny
| Ticket | Ocena |
|---|---|
| FE-141 | 4/5 |
| FE-143 | 4,5/5 |
| FE-145 | 2,5/5 |

### 🐛 Bugs / Critical Issues
- **MAJOR-1 (FE-145) `softphone.component.html:1` + `agent-desktop.component.html:151,287`** Komunikat o błędzie telefonii jest w ogóle niewidoczny wtedy, kiedy jest potrzebny. `<app-telephony-error />` siedzi w `app-softphone`, a ten jest montowany tylko dla aktywnej zakładki PHONE w stanie innym niż WRAPPING (`@case ('PHONE')` -> `@else`). Agent AVAILABLE bez otwartej zakładki (czyli dokładnie ten, który "nie wie, dlaczego nie odbiera połączeń" - opis FE-145) widzi pusty stan `tabs().length === 0` i żadnego błędu. Błąd pojawi się dopiero, gdy już jest zakładka połączenia, a wtedy retry jest zablokowany (`callInProgress`). W stanie WRAPPING też znika. Ponadto przy N zakładkach PHONE (po jednej montowanej naraz, ale przełączanie remontuje) region `role="alert"` jest tworzony od nowa. Kryterium #1 ("błąd widoczny dla agenta") spełnione tylko w wąskim przypadku. Rekomendacja: przenieść `<app-telephony-error />` do stałego miejsca widocznego przez cały czas na trasach agenta (`agent-shell` pod paskiem lub nad obszarem desktopu, albo `agent-desktop` poza `@if (activeTab())`), i usunąć z `softphone`. Wtedy też znika potrzeba zmiany hosta softphone na flex (patrz MEDIUM-5). Test integracyjny: shell/desktop z `twilioDeviceError` ustawionym i `tabs() = []` ma pokazać alert.
- **MAJOR-2 (FE-145) `softphone.service.ts:122` + `telephony-error.component.html:3`** Przycisk "Spróbuj ponownie" znika w momencie kliknięcia. `retryTwilioDevice()` -> `initializeTwilioDevice()` -> `doInitializeTwilioDevice()` wykonuje synchronicznie `this.twilioDeviceError.set(null)` (pierwsza instrukcja, przed pierwszym `await`), a szablon renderuje cały blok pod `@if (error(); as key)`. Skutki: (a) stan `retrying` (etykieta "Ponawianie…", `[disabled]`, `aria-busy`) nigdy nie jest widoczny w realnym użyciu - to martwy kod; (b) element z fokusem jest usuwany z DOM, więc fokus klawiatury wraca na `body` (użytkownik klawiatury/czytnika traci pozycję, WCAG 2.4.3); (c) przy porażce blok jest tworzony od nowa, przycisk bez fokusu, a region `role="alert"` ogłasza cały komunikat od zera (miganie + podwójne ogłoszenie). Testy tego nie łapią, bo `telephony-error.component.spec.ts:23-26` mockuje `retryTwilioDevice` i nie czyści `error`. Rekomendacja: nie zerować `twilioDeviceError` na starcie, tylko po sukcesie (po `register()`/zdarzeniu `registered`), albo trzymać blok widoczny przy `retrying()` (`@if (error() || retrying())` z ostatnim kluczem w osobnym sygnale). Dodać test integracyjny na prawdziwym serwisie (retry -> komunikat i przycisk nadal w DOM, `disabled`, po błędzie ten sam przycisk).

### ⚠️ Security Concerns
_None identified._ Do UI nie trafia surowy `error.message`, klucze i18n przez pipe.

### 🏗️ Architecture / Pattern Violations
- **MEDIUM-1 (FE-145) `softphone.service.ts:101-109,856-862`** Koalescencja nie jest czyszczona przy `resetForLogout()`. Gdy wylogowanie/ponowne logowanie zdarzy się w trakcie lotu (pobranie tokenu + `register()`), `initInFlight` nadal wskazuje obietnicę poprzedniego agenta, więc `initializeTwilioDevice()` nowego agenta (efekt w shellu) dostaje tę samą obietnicę i nigdy nie pobiera własnego tokenu; ponadto `this.twilioDevice` jest przypisywany dopiero po `await device.register()` (l. 173), więc `destroyTwilioDevice()` z `resetForLogout()`/`ngOnDestroy()` nie widzi tego Device i jest on rejestrowany pod tożsamością wylogowanego (wyciek, pre-existing, ale koalescencja przedłuża skutek). Okno wąskie (rząd 100-500 ms), ale to dokładnie scenariusz, dla którego `resetForLogout()` istnieje. Rekomendacja: generation counter (`const gen = ++this.initGen` w `initializeTwilioDevice`, `resetForLogout()` robi `this.initGen++` i `initInFlight = null`; po każdym `await` w `doInit...` `if (gen !== this.initGen) { device?.destroy(); return; }`), plus test (logout w trakcie lotu -> brak zarejestrowanego Device, kolejny init robi nowy `GET voice-token`).
- **MEDIUM-2 (FE-145) `softphone.service.ts:116-119` vs `:147-148`** Straż rozmowy w `retryTwilioDevice()` sprawdza tylko `this.activeCall`, a komentarz przy `disconnectAll()` (l. ~389) mówi, że noga wychodząca nie jest przechowywana w `activeCall`. Dla połączenia wychodzącego serwis nie blokuje retry (blokuje tylko UI przez `session`). Dodatkowo okno: init startuje bez rozmowy, w trakcie pobierania tokenu zaczyna się rozmowa, a `destroyTwilioDevice()` (l. 148) zrywa ją po powrocie tokenu (to zachowanie sprzed zmiany, ale retry+kolejka go uwidacznia). Rekomendacja: straż w serwisie oparta o to samo źródło co UI (`this.session()` != null && state != ENDED || `activeCall`), a także ponowne sprawdzenie tuż przed `destroyTwilioDevice()`.
- **MEDIUM-3 (FE-145) `softphone.service.ts:156-171` + `agent-shell.component.ts:71-79`** Niespójny właściciel stanu błędu. (a) `device.on('error')` ustawia klucz `device` i `ready=false`, ale `registered` nie czyści błędu, więc po samoczynnym odzyskaniu Device (np. po `updateToken`) baner "Telefonia niedostępna" zostaje do ręcznego retry (a `registered` jest już zdarzeniem sukcesu). (b) Efekt shella śledzi `twilioDeviceReady`; gdy Device zgłosi błąd po rejestracji (`ready` true -> false), efekt natychmiast woła `initializeTwilioDevice()` (status AVAILABLE, brak init w toku), a ta zeruje błąd w tej samej turze - baner mignie lub w ogóle nie zostanie wyrenderowany, a przy trwałej awarii powstaje pętla re-init bez backoffu (pre-existing, ale teraz kłóci się z nowym UI: dwa mechanizmy ponawiania). Do tego `Device` emituje `error` także dla błędów pojedynczych połączeń (nie tylko rejestracji), które teraz pokażą "Telefonia niedostępna". Rekomendacja: czyścić błąd na `registered`; w efekcie shella nie ponawiać automatycznie, gdy `twilioDeviceError() != null` (zostawić ręczny retry) albo dodać backoff; rozważyć filtr kodów błędów Device.
- **MEDIUM-4 (FE-141) `disposition-sets-page.component.scss:421,440`** `color-mix(in oklch, <kolor> 85%, black)` na hover. DESIGN.md nie definiuje tokenu hover dla przycisków wypełnionych; reguła (l. 289) to "hover obniża krycie do 0.88". W repo są inne `color-mix(... black)` (`adhoc-email-modal.scss:504`, `manual-callback-modal.scss:432` = 88%, `login.scss:239` = 85%, `edit-callback-modal.scss:66` = 80%), więc wzorzec jest już rozproszony, ale to nie to samo co DESIGN.md i nie ma jednej wartości. Kontrast `--on-accent` / `--on-danger` na hover (policzone): jasny: primary 6,93, danger 7,47 (rośnie, OK); ciemny: primary 4,88 (OK), **danger 4,24 < 4,5** (tekst 0,875rem/500, nie jest "large", więc AA nie spełnione); stan spoczynku w ciemnym: 7,35/6,32. Ściemnianie przycisku w ciemnym motywie jest też odwrotne do intencji (inne hovery w ciemnym jaśnieją, por. `border-control-hover`). Rekomendacja: przyjąć regułę DESIGN.md (`opacity: 0.88` na `:hover:not(:disabled)`, jak w pozostałych przyciskach systemu) albo dodać token `--accent-hover`/`--danger-hover` po decyzji właściciela (ticket FE-141 sam mówi "nie wymyślać tokenu"). Minimalnie: `.btn-danger` hover tylko w jasnym, albo 92% w ciemnym.
- **MEDIUM-5 (FE-145) `softphone.component.scss:5-20`** Host softphone zmieniony na `display:flex; flex-direction:column`, a `.softphone` z `height:100%` na `flex:1 1 auto; min-height:0`. Przejrzałem scss/html: stany bez błędu wyglądają identycznie (`.softphone` wypełnia host, `align-items:center` zostaje w obrębie karty), ale (a) `min-height:0` bez `overflow` pozwala treści (aktywna rozmowa + transfer) wylać się poza tło karty zamiast się przewinąć, gdy baner zabierze wysokość - wcześniej `height:100%` miało ten sam problem, lecz teraz baner go pogłębia; (b) brak odstępu między banerem a kartą (`:host` w `telephony-error.scss` bez `margin-bottom`), baner przylega do karty; (c) gdy `session()` jest `null` host zawiera tylko baner. Jeśli MAJOR-1 zostanie naprawiony (przeniesienie baneru), zmianę hosta softphone należy cofnąć (bez tej zmiany `height:100%` działało). Gdyby baner został w softphone: dodać `gap: 0.75rem` na hoście i `overflow:auto` na `.softphone`.

### 🔧 Improvements & Suggestions
- **MINOR-1 (FE-145) `telephony-error.component.html:3,11`** `role="alert"` z treścią wstawianą dynamicznie do elementu stale obecnego w DOM: tak, zostanie ogłoszony (region istnieje przed zmianą, a `alert` ma `aria-live=assertive` + `atomic`). Zastrzeżenia: (a) `atomic` powoduje, że każda zmiana wewnątrz (np. zmiana etykiety przycisku na "Ponawianie…") odczyta cały blok ponownie; (b) interaktywny przycisk wewnątrz `alert` jest ogłaszany razem z komunikatem, lepiej wydzielić `role="alert"` tylko na tytuł+tekst, a przycisk poza regionem; (c) `aria-busy` na `<button>` nie jest wspierane jako stan ładowania przycisku przez czytniki, a `[disabled]` wyjmuje przycisk z kolejki Tab (fokus ginie, patrz MAJOR-2). Rekomendacja: `aria-disabled="true"` + blokada w `retry()`, zamiast `disabled`; stan "Ponawianie…" jako osobny `role="status"`. Do weryfikacji NVDA/VoiceOver (nie dało się zweryfikować w testach jsdom).
- **MINOR-2 (FE-145) `telephony-error.component.scss:28`** Cel kliknięcia: `min-height:2rem` = 32 px >= 24 px (WCAG 2.5.8) - OK; szerokość wynika z paddingu 0,75rem + tekstu, nie mniej niż ~90 px. Kontrast `--danger-text` na `--danger-soft` (tekst i przycisk z `currentColor`): jasny 6,16, ciemny 6,96 - OK (>= 4,5). Obrys przycisku `currentColor` względem `danger-soft` >= 3:1. Hover `color-mix(var(--danger) 12%, transparent)` to tło lekko ciemniejsze od `danger-soft`, kontrast tekstu nadal > 4,5 (szacunkowo ~5,5-6). Stan `:disabled { opacity: .7 }` obniża kontrast tekstu (wyłączone kontrolki wyłączone z WCAG, ale "Ponawianie…" jest informacją, patrz MAJOR-2).
- **MINOR-3 (FE-145) i18n 4 języków** Treść poprawna i spójna: `title` ("Telefonia niedostępna" / "Telephony unavailable" / "Telefonie nicht verfügbar" / "Телефонія недоступна"), komunikaty neutralne płciowo ("Spróbuj ponownie; jeśli błąd wraca, odśwież stronę"), `retrying` z wielokropkiem w 4 językach. Drobiazgi: pl "jeśli błąd wraca" jest mniej naturalne niż "jeśli błąd się powtarza" (uk używa "повторюється", de "bei wiederholtem Fehler"), do ujednolicenia; de "Wird erneut versucht…" jako etykieta przycisku jest nieco długie, rozważyć "Versuche erneut…". Test parytetu w `telephony-error.component.spec.ts:112-118` sprawdza tylko niepustość, nie treść.
- **MINOR-4 (FE-145) `softphone.service.spec.ts:100-147`** Brak testów: (a) odpięcia listenerów starego Device (`removeAllListeners` na ścieżce `destroyTwilioDevice`; `fakeDevice` ma stub, ale nie ma asercji), (b) porażki tokenu przy retry (`initInFlight` czyszczone, `twilioDeviceInitializing` wraca na false - to najważniejsza gałąź "czy obietnica jest czyszczona przy błędzie", dziś pokryta tylko sukcesem), (c) `retryTwilioDevice()` jako no-op w rozmowie (brak testu), (d) kolejny `initializeTwilioDevice()` po zakończeniu lotu robi nowy `GET`. Kod jest poprawny w (b): `doInitialize...` nie odrzuca obietnicy (wszystkie ścieżki łapią), a `.finally` zawsze zeruje `initInFlight` i sygnał - sprawdzone w kodzie, tylko brak testu.
- **MINOR-5 (FE-143) `queue-panel.component.html:5`** `badgeLabel()` wywołane dwa razy w jednym wyrażeniu i linia > 100 znaków; użyć `@let label = badgeLabel();` i złamać atrybut. Cecha poprawności: pipe `transloco` z parametrami reaguje na zmianę klucza i języka, `pluralRules` jako `computed` zależy od `lang()` (toSignal z `langChanges$`) - reaktywność poprawna, a w oknie ładowania pipe zwraca ostatnią wartość (stary tekst), nie klucz.
- **MINOR-6 (FE-143) `queue-panel.component.spec.ts:~208-222`** Asercja "niepusty" w oknie ładowania jest deterministyczna: między `setActiveLang('en')` a `label()` nie ma `await`, a pipe zwraca poprzednią wartość (polski tekst), więc `not.toBe('')` przechodzi, ale tylko dzięki temu, że pipe zachowuje stary tekst - nie jest to asercja o poprawnym tekście i nie złapie regresji "zła kategoria plural dla starego tekstu". Niestabilność czasowa: `settle()` czeka 120 ms rzeczywistego czasu przy opóźnieniu loadera 40 ms (kolejność timerów gwarantowana, ale na bardzo obciążonym CI to pozostaje test oparty o zegar). Rekomendacja: `await firstValueFrom(transloco.load('en'))` zamiast `setTimeout(120)` (deterministyczne) lub `vi.useFakeTimers()`. Ten sam wzorzec w `top-navbar.component.spec.ts:~290`.
- **MINOR-7 (FE-143) `top-navbar.component.spec.ts:298-299`** NIT-2 zrealizowany pozornie: `not.toBe('')` i `not.toContain('agent.desktop')` tuż przed `toBe('3 hours 45 minutes')` są zbędne (wynikają z równości). Okno ładowania (l. 292-293) ma tylko `not.toContain('agent.desktop')`, bez asercji niepustości - tam byłaby wartość. Przenieść `not.toBe('')` do okna ładowania.
- **MINOR-8 (FE-143) `top-navbar.component.ts:88-95`** Nowy `pluralRules` został wstawiony między JSDoc `workTimeParts` ("Zero parts are dropped ...") a jego komentarz `// i18n note`, więc JSDoc opisuje teraz `pluralRules`/jest osierocony. Przenieść `pluralRules` nad JSDoc. Brak testu na kolejność sr-only (NIT-1: `top-navbar.component.html:78-81`): zmiana poprawna (podpis, potem "brak danych"), ale bez asercji kolejności `querySelectorAll('.kpi-tile')[3]` dzieci.
- **MINOR-9 (FE-141) `disposition-sets-page.component.scss`** Semantyka mapowania: poprawna (`color-text-tertiary` -> `--text-3`, `color-primary`/`-dark`/`-subtle` -> `--accent`/hover/`--accent-soft`, `color-surface-hover`/`code-bg` -> `--bg-subtle`, `color-surface-raised` -> `--bg-elevated`, `color-danger-dark` -> hover danger). Uwagi: (a) `__code` na `--bg-subtle` wewnątrz wiersza, który na hover też ma `--bg-subtle` (l. ~173-180, ~196), więc plakietka kodu traci tło na hover; użyć `--bg-surface`/`--neutral-soft` dla chipa; (b) `.form-error`, `.required`, `.form-group--error` używają `--danger` jako koloru tekstu (5,17-5,32 jasny, 5,28-5,69 ciemny: przechodzi), ale DESIGN.md/pozostałe pliki używają `--danger-text` (7,19 jasny, 8,75 ciemny) dla tekstu; zalecana zmiana; (c) karta `ds-set-card` (`role="button"`) ma obrys `--border-1` (1,31:1 / 1,21:1) - obrys kontenera interaktywnego bez drugiego wyróżnika poza hoverem, DESIGN.md dopuszcza dla kart, ale kontrolka `role=button` wg WCAG 1.4.11 wymaga 3:1 albo innego wskaźnika (tło `--bg-surface` na `--bg-subtle` panelu daje ok. 1,1:1); do decyzji projektowej, nie blokuje.

### Kontrasty (FE-141, policzone; jasny / ciemny)
`--text-1/--bg-surface` 16,44 / 13,98; `--text-2/--bg-surface` 8,45 / 9,48; `--text-3/--bg-surface` 6,82 / 7,68; `--text-3/--bg-subtle` (hover wiersza) 5,80 / 7,51; `--text-3/--bg-elevated` 6,62 / 7,13; `--text-2/--accent-soft` (aktywna karta) 7,10 / 7,32; `--text-3/--accent-soft` 5,72 / 5,93; `--on-accent/--accent` 4,87 / 7,35; `--on-danger/--danger` 5,32 / 6,32; `--accent-text/--bg-surface` (ghost) 7,52 / 10,10; `--accent-text/--accent-soft` (ghost hover) 6,32 / 7,80; plakietki: `success-text/soft` 6,65 / 7,94, `danger-text/soft` 6,16 / 6,96, `warning-text/soft` 5,36 / 7,26, `neutral-text/soft` 7,72 / 7,81; `--border-control/--bg-surface` (inputy, UI >= 3:1) 3,94 / 3,50; `--border-control/--bg-elevated` (pole w formularzu na elevated) 3,83 / 3,25; `--accent/--bg-surface` (fokus/obrys) 4,87 / 6,62. Wszystko >= 4,5 (tekst) i >= 3 (UI), z wyjątkiem hover `.btn-danger` w ciemnym (4,24, MEDIUM-4).
Rozszerzenie zakresu (cały plik na tokeny): bezpieczne wizualnie. Usunięte fallbacki hex pokrywały się z tokenami w jasnym motywie, a w ciemnym poprawiają wcześniej niewidoczne (jasne hexy na ciemnym tle) powierzchnie; brak niezdefiniowanych tokenów; poza MEDIUM-4 i MINOR-9 nie znalazłem regresji. Ryzyko: kryterium "kontrast >= 4,5/3" tickietu jest spełnione, ale ticket nie zlecał zmiany hovera ani `--border-control` (to realna zmiana wyglądu pól: obrys ciemniejszy niż dotąd). Zmiana poza zakresem, ale zgodna z DESIGN.md, więc akceptowalna.

### ✅ Positive Observations
- `initializeTwilioDevice()` koalescencja jest zbudowana poprawnie: `.finally` zeruje `initInFlight` i sygnał na każdej ścieżce (w tym tokenFetch i 404), a `doInitializeTwilioDevice` nigdy nie odrzuca - brak wiszącej obietnicy; tożsamość zwracanej obietnicy jest stabilna.
- Wyciek `Device` po nieudanym `register()` naprawiony poprawnie i z `try/catch` wokół sprzątania (`:179-184`), test pokrywa wywołanie `destroy`.
- Typowany klucz błędu (`TwilioDeviceErrorKey`) jest używany przez komponent przez pipe; `role="alert"` stale obecny w DOM to właściwy wzorzec (lekcja z FE-127/128).
- `queue-panel`: wzorzec FE-129 zastosowany wiernie (klucz+liczba w `computed`, tekst w pipe), `pluralRules` poprawnie zależne od `lang()`, test z opóźnionym loaderem i zmianą kategorii plural (pl "few" -> en "other", count 2) realnie sprawdza zmianę klucza.
- FE-141: kompletna zamiana, 0 hexów, tokeny istnieją, shimmer na tokenach.

### Summary
FE-141 4/5, FE-143 4,5/5, FE-145 2,5/5. FE-143 i FE-141 są prawie gotowe; FE-145 ma dobry rdzeń serwisu (koalescencja, sprzątanie Device), ale komunikat jest zamontowany w miejscu, w którym agent bez otwartej rozmowy go nie zobaczy (MAJOR-1), a przycisk ponowienia znika w momencie kliknięcia, bo serwis zeruje błąd synchronicznie (MAJOR-2).

**Blokuje commit:** FE-145: MAJOR-1 (miejsce montowania) i MAJOR-2 (zerowanie błędu na starcie retry, utrata fokusu, martwy stan "retrying"). Rekomendowane przed commitem FE-145: MEDIUM-1 (generation counter przy logout) i MEDIUM-3 (czyszczenie błędu na `registered`, brak auto-reinit przy aktywnym błędzie). FE-141: MEDIUM-4 (hover danger w ciemnym 4,24:1 < 4,5) do poprawy lub jawnej decyzji, nie blokuje. FE-143: bez blokerów (MINOR-y do backlogu). Do zamknięcia FE-145 pozostaje też dług weryfikacji na żywo z Twilio (AC #4) i czytnika ekranu (NVDA/VoiceOver) - nie wykonane w tym review.

### Runda 2 — FE-141 + FE-143 + FE-145 — 2026-10-30

Zakres: ponowna analiza niezacommitowanego diffu (`softphone.service.ts`, `agent-shell.component.ts`, `agent-desktop.component.{html,ts}`, `telephony-error/*`, `queue-panel`, `top-navbar`, `disposition-sets-page.component.scss`, i18n pl/de). Dodatkowo uruchomiony tymczasowy test (plik usunięty, drzewo bez zmian) potwierdzający NEW-1. Dane z przeglądarki od koordynatora (host `app-telephony-error` pusty bez błędu, 0 px, brak scrolla) uwzględnione.

#### Oceny (runda 2)
| Ticket | Runda 1 | Runda 2 |
|---|---|---|
| FE-141 | 4/5 | 4,5/5 |
| FE-143 | 4,5/5 | 5/5 |
| FE-145 | 2,5/5 | 3,5/5 |

#### Status znalezisk z rundy 1
- FE-141: MEDIUM-4 (hover) ZAMKNIĘTE (`opacity: .88` na `:hover:not(:disabled)`); MINOR-9a (chip), 9b (`--danger-text`), 9c (`--border-control` na karcie) ZAMKNIĘTE w kodzie. Nie przeliczałem kontrastu `--border-2` na `--bg-elevated` (chip to element dekoracyjny, tekst bez zmian).
- FE-143: MINOR-5 (`@let badge`), MINOR-6 (deterministyczny `firstValueFrom`), MINOR-7, MINOR-8 (JSDoc, test NIT-1) ZAMKNIĘTE. `track $index`: pipe zachowuje ostatnią wartość przy zmianie klucza, więc okno ładowania nie pokazuje surowego klucza; to tekst tylko dla czytnika (`sr-only`), bez animacji, więc brak wpływu na animacje i dostępność. Skutek uboczny: nowo utworzona instancja (zmiana liczby części, np. 2 -> 1) zwraca na chwilę pusty tekst, akceptowalne.
- FE-145: MAJOR-1 (miejsce montowania) ZAMKNIĘTE (pod `</header>`, poza `@if (activeTab())`, softphone cofnięty, MEDIUM-5 zniknął). MAJOR-2 (zerowanie błędu na starcie) ZAMKNIĘTE (błąd czyszczony tylko na `registered`/404, blok zostaje przy retry, przycisk z `aria-disabled` zachowuje fokus). MEDIUM-1 CZĘŚCIOWO (patrz NEW-1). MEDIUM-2 ZAMKNIĘTE (`isCallInProgress()` uwzględnia `session`, ponowna kontrola po tokenie przed `destroy`). MEDIUM-3 ZAMKNIĘTE (czyszczenie na `registered`, brak auto-reinit przy błędzie, filtr `call`). MINOR-1 CZĘŚCIOWO (patrz NEW-2). MINOR-3, MINOR-4 ZAMKNIĘTE (treść pl/de poprawiona, testy dodane).

#### Nowe problemy
- **NEW-1 (MAJOR, FE-145) `softphone.service.ts` handlery `registered`/`error`/`unregistered` (~l. 172-190) bez straży generacji.** Potwierdzone wykonaniem (tymczasowy test): `initializeTwilioDevice()` -> token -> `register()` w toku -> `resetForLogout()` -> stary Device emituje `registered` -> `twilioDeviceReady() === true`; potem gałąź `stale()` robi `removeAllListeners()` + `destroy()`, ale nie cofa `ready`. Nowy agent ma `ready=true` bez Device, więc efekt shella (`!ready`) nigdy nie woła init: agent bez telefonii i bez komunikatu, aż do przeładowania. To dokładnie scenariusz generation countera; istniejący test "resetForLogout during register()" nie emituje `registered`, więc go nie łapie. Pre-existing w sensie istnienia wyścigu, ale poprawka FE-145 deklaruje jego zamknięcie. Fix (2 linie): w każdym handlerze `if (stale()) return;` (lub `if (this.twilioDevice !== device && stale())`), a w gałęzi stale po `register()` dodatkowo nie dotykać sygnałów; dodać test z `handlers['registered']()` po `resetForLogout()`. Analogicznie `error` starego Device może ustawić `twilioDeviceError` nowej sesji.
- **NEW-2 (MINOR, FE-145) a11y `telephony-error.component.html:1-4`.** Dane z przeglądarki potwierdzają, że `role="alert"` jest wstawiany do DOM razem z treścią (host pusty bez błędu). Specyfikacja ARIA i NVDA/JAWS zwykle ogłaszają taki wstawiony alert, ale jest to mniej niezawodne niż zmiana treści w regionie obecnym wcześniej (VoiceOver/Safari, część kombinacji JAWS bywa pomijana); to cofa lekcję z FE-127/128. Nie zweryfikowano z czytnikiem. Rekomendacja: stały `<div role="alert">` w hoście (zawsze w DOM, pusty), a `@if (error(); as key)` wewnątrz niego (tytuł+tekst); przycisk poza regionem. Dodatkowo: gdy ponowienie się nie powiedzie, błąd się nie zmienia (może zmienić klucz tokenFetch/device), więc czytnik nie dostaje informacji o porażce; etykieta "Ponawianie…" jest poza alertem, a `aria-busy` na `<button>` nie jest ogłaszane. Dodać osobny `role="status"` z komunikatem "Ponawianie…" / "Nadal niedostępne".
- **NEW-3 (MINOR, FE-145) `telephony-error.component.ts:25`.** `callInProgress` to `computed` oparty o `isCallInProgress()`, które czyta też niereaktywne pole `activeCall`; computed odświeża się tylko po zmianie `session()`. Dziś `session` jest ustawiany równolegle z `activeCall`, więc brak realnego błędu, ale to ukryta zależność. Rozważyć sygnał `callInProgress` w serwisie. Dodatkowo sesja, która utknie w stanie innym niż `ENDED`, blokuje retry bez wyjścia (tylko przeładowanie).
- **NEW-4 (INFO) brak auto-reinit przy błędzie.** Weryfikacja scenariuszy: (a) `Device` sam się wyrejestruje (`unregistered` bez `error`): `hasError` false, więc efekt shella nadal ponawia automatycznie, agent NIE zostaje bez telefonii; (b) błąd rejestracji + chwilowy zanik sieci: Device SDK sam się rejestruje po powrocie sieci, `registered` czyści błąd; jeśli Device jest martwy, wymagany jest ręczny klik (świadoma decyzja, baner jest widoczny); (c) zmiana statusu AVAILABLE -> inny -> AVAILABLE przy widocznym błędzie też nie ponawia. Opcjonalnie: 1-2 automatyczne próby z backoffem przed pokazaniem banera.
- **Filtr `call` w `error`:** nie ukrywa błędu rejestracji. W Twilio Voice SDK błędy rejestracji/sygnalizacji (token, WebSocket) emitowane są bez argumentu `call`; argument dostają błędy powiązane z konkretnym połączeniem. Przy błędzie z `call`, który kończy się `unregistered`, auto-reinit działa jak w (a); gdy trwa rozmowa, init jest pomijany przez straż, a efekt uruchomi się ponownie po zmianie statusu po rozmowie. Ryzyko niskie (nie zweryfikowano na żywo z Twilio).

#### Niestabilny `social-integrations.component.spec.ts` (tylko opis)
Plik (388 linii) nie zawiera `setTimeout`/`setInterval`/timerów/fake timers, a komponent też ich nie używa; jedyny `await` to `TestBed.configureTestingModule(...).compileComponents()` (l. 65). Brak oczywistej przyczyny po stronie timerów. Najbardziej prawdopodobne: równoległość w pełnym przebiegu (obciążenie CPU podczas kompilacji szablonów w jsdom i domyślny limit 5 s na test/hook), co tłumaczy zielony przebieg osobno i przy powtórce. To hipoteza, bez dowodu; ewentualnie zwiększyć `testTimeout` lub sprawdzić współdzielony stan między plikami.

#### Podsumowanie rundy 2
FE-141 4,5/5, FE-143 5/5, FE-145 3,5/5. Rdzeń FE-145 jest poprawiony (miejsce, retry, straż rozmowy, brak pętli), ale generacja nie chroni przed zdarzeniami starego Device (NEW-1, potwierdzone testem).

**Blokuje commit:** FE-141 i FE-143: nic. FE-145: brak twardego blokera, ale NEW-1 należy naprawić przed commitem (2 linie + test), bo to cel poprawki; NEW-2 (stały kontener alertu) rekomendowany, można do osobnego ticketu po weryfikacji czytnikiem.

**Status (runda 3, FE-145 — 2026-10-30):** runda 3 zaadresowała NEW-1 (straż generacji w handlerach `Device`) i NEW-2 (stały pusty `role="alert"`, osobny `role="status"`, przycisk poza alertem) z rundy 2. Bez ponownego code review — zlecający przejrzał diff i testy. NEW-2 niezweryfikowane czytnikiem ekranu; stan błędu niezweryfikowany na żywo z Twilio. Oceny bez zmian (FE-141 4,5/5, FE-143 5/5, FE-145 3,5/5).

---

## Review: FE-136 — 2026-10-31

Zakres: niezacommitowany diff na `feature/agent-active-contacts-recovery` (`agent-recovery.service.ts` + spec, `contact-tab.store.ts` + spec, `contact-tab.model.ts`, `active-contact.model.ts`, `agent-shell.component.ts` + spec, `agent-desktop.component.{ts,html}`, `softphone.component.{html,scss}`, `recovery-overflow-notice/*`, `public/i18n/{pl,en,de,uk}.json`). Kontrakt BE-157 sprawdzony z `ActiveContactResponse.java`, `ContactPhase.java`, `AgentSelfController.java`. Uruchomione celowane specy (agent-recovery + recovery-overflow-notice: 34 testy zielone). Nie weryfikowałem w przeglądarce (WP-5), kontrastów liczbowo ani z czytnikiem ekranu.

### 🐛 Bugs / Critical Issues
- **MAJOR-1 `agent-recovery.service.ts:243` + `softphone.component.html:570` — karta `callNotRestored` to ślepa uliczka, która blokuje jedyny slot PHONE.** Karta `ACTIVE` bez sesji softphone nie ma żadnego wyzwalacza przejścia w ACW: `CallLifecycleService.endedEffect` reaguje wyłącznie na `session.state === 'ENDED'` (której nie ma), a recovery rusza tylko przy `ws.onConnect` albo z przycisku „Sprawdź ponownie”, który istnieje wyłącznie w powiadomieniu o overflow. Tekst każe agentowi odświeżyć stronę (ręczne obejście). Skutki: (a) karta wisi, aż agent ją zamknie lub przeładuje stronę; (b) zajmuje `MAX_PHONE_TABS = 1`, więc kolejne połączenie przychodzące dostaje `limitGeneral` i nie dzwoni (kontakt wraca do kolejki przez monitor); (c) zamknięcie (`closeKindOf` → `STALE`, bez potwierdzenia) usuwa kartę, a kontakt w backendzie nadal jest `ACTIVE`, więc następny `onConnect` wskrzesi ją jako `callNotRestored` (pętla „zamknij → wraca”). Fix: przycisk „Sprawdź ponownie” na samej karcie (reuse `service.loading`/`recoverAfterReconnect`) oraz, najlepiej, ograniczony polling (np. co 15–30 s, tylko gdy istnieje karta `callNotRestored`, zatrzymywany po `markAsWrapping`/zamknięciu) — albo reakcja na istniejące zdarzenie WS końca rozmowy dla karty bez sesji. Dodać test: karta `callNotRestored` + kolejna odpowiedź `WRAP_UP` bez ręcznego kroku.
- **MEDIUM-1 `agent-recovery.service.ts:93-99,150-160` — odpowiedź jest migawką sprzed lokalnych akcji agenta (stale snapshot).** Gdy GET jest w locie, a agent odrzuci dzwoniący telefon, zapisze dyspozycję ACW albo skończy „zwrot do kolejki” (`endRelease` czyści wpis w `releasing`), `apply()` otwiera kartę ponownie, a dla e-mail/social RINGING wysyła jeszcze `POST /accept` na kontakt, który agent właśnie oddał. Okno to czas życia requestu (do 10 s przy timeout), a `onConnect` odpala się przy każdym reconnect. `generation` chroni tylko przed logoutem. Fix: w store prowadzić zbiór `closedSince` (contactId zamkniętych od startu runu; `closeTab`/`closeByContactId` dopisują, `run()` zeruje na starcie i filtruje kandydatów w `apply`) albo porównywać `tabs()` sprzed fetch z bieżącym.
- **MEDIUM-2 `agent-recovery.service.ts:127-138` + `GlobalExceptionHandler.java:677` — fallback na `404` prawdopodobnie nigdy się nie uruchomi.** Backend ma `@ExceptionHandler(Exception.class)` bez osobnej obsługi `NoResourceFoundException`/`NoHandlerFoundException`; nieznana ścieżka w Spring 6.1 trafia w ten handler i daje `500`, nie `404`. Test używa syntetycznego `404`, więc przechodzi. Kryterium akceptacji „w razie 404 fallback” jest więc nieudowodnione (niezweryfikowane na starszym buildzie). Fix: zweryfikować `curl`-em na buildzie bez BE-157; jeśli `500`, to fallback także dla `500` (GET odczytowy, nieszkodliwy) albo świadomie usunąć fallback (FE i BE wdrażane razem) i zaktualizować kryterium.
- **MEDIUM-3 `agent-recovery.service.ts:183-190` — `refreshExisting` → `markAsWrapping(tab.id)` ignoruje `wrapUpStartedAt`.** `updateTabStatus` stempluje `Date.now()`, więc karta, która przeszła z `callNotRestored` w ACW, ma licznik ACW od 00:00 zamiast od `wrapUpStartedAt` (nowa karta z `openCard` ma poprawnie). Fałszuje to czas ACW dokładnie w scenariuszu z MAJOR-1. Dodatkowo ścieżka nie ustawia `AFTER_CONTACT` ani `requestAcwFocus`, które daje normalny przepływ; do ustalenia, czy status agenta po F5 i tak pochodzi z backendu (bez tego agent `AVAILABLE` z kartą ACW w slocie PHONE dostaje call, którego karta nie otworzy). Fix: `markAsWrapping(id, since?)` w store + test na `wrappingSince` po przejściu.

### ⚠️ Security Concerns
- _None identified._ Brak zapisów do `localStorage`/`sessionStorage`/IndexedDB (test „writes nothing to browser storage” + przegląd diffu), szkice tylko w pamięci, `SKIP_ERROR_TOAST` nie ujawnia treści błędu, tekst z backendu (`customerName`, `subject`) renderowany interpolacją (brak `innerHTML`). Uwaga o kliencie: clamp ujemnego czasu ACW jest, ale rozjazd zegara klient/serwer przesuwa licznik (zob. NIT-4).

### 🏗️ Architecture / Pattern Violations
- **MEDIUM-4 `agent-recovery.service.ts:101-112` — „nie gubić po cichu” nie jest w pełni spełnione.** Dwie ścieżki zostawiają kontakt bez karty i bez wpisu w `overflow`: nieznany `channel` (tylko `console.warn`) oraz PHONE `RINGING`/`IN_PROGRESS` przy żywej sesji softphone innego kontaktu (`continue`). W drugim przypadku to zwykle osierocony kontakt, który agent powinien zobaczyć. Fix: dopisać oba przypadki do `overflow` z osobnym powodem (np. `OTHER_CALL_ACTIVE`, `UNSUPPORTED_CHANNEL`) i kluczem i18n.
- **MINOR-1 `agent-recovery.service.ts:243-258` — niespójność akceptacji SOCIAL.** Recovery wysyła `accept` dla `RINGING` SOCIAL, a ścieżka na żywo (`incoming-call-alert.service.ts:360-385` + `social-contact.component`) go nie wysyła (grep: `markAccepted`/`acceptContact` tylko w `email-contact`). Albo ścieżka na żywo ma lukę (monitor re-kolejkuje SOCIAL `ASSIGNED`), albo recovery akceptuje więcej, niż zakłada ticket (e-mail/czat). Do potwierdzenia z BE (`accept` dla SOCIAL, `ContactAssignmentMonitor`) i ujednolicenia w jednym miejscu.
- **MINOR-2 limity** — spójność z magazynem potwierdzona: `tabLimitReason` jest jedynym źródłem, `checkLimits` go używa, SOCIAL liczy się tylko do `MAX_TOTAL` (jak `asyncTabCount`), ACW zajmuje slot PHONE (jak w `openTab`). Brak uwag poza tym, że symulacja `counts` zakłada, iż `openTab` nie odmówi; fallback „late race is not fatal” cicho gubi kontakt (nie trafia do overflow) — dopisać go do `overflow`.

### 🔧 Improvements & Suggestions
- **MEDIUM-5 `recovery-overflow-notice.component.html:11-19` — a11y/UX przycisku.** (a) Po udanym „Sprawdź ponownie”, gdy overflow się opróżni, `@if` usuwa sekcję razem z fokusowanym przyciskiem: fokus spada na `<body>` (WP-4). Fix: po zniknięciu sekcji przenieść fokus na aktywną kartę/tablist albo ogłosić wynik i zachować fokus na kontenerze. (b) Gdy wynik się nie zmienia (nadal ten sam overflow), brak jakiejkolwiek informacji zwrotnej: `aria-busy` na `<button>` nie jest ogłaszany, a treść live region jest identyczna. Fix: osobny `role="status"` z „Sprawdzam…” / „Nic się nie zmieniło / otwarto N kart” (wzór z `telephony-error` po FE-145). (c) Dla czytnika tytuł jest czytany dwa razy (sr-only status + widoczny `h2`); dopuszczalne, ale rozważyć ogłaszanie tylko zmiany liczby.
- **MINOR-3 overflow nie odświeża się sam.** Po zamknięciu karty lista nie reaguje, dopóki agent nie kliknie „Sprawdź ponownie” (albo WS się nie połączy). Prosty `effect` na `tabCounts` (debounce, tylko gdy `overflow().length > 0`, współdzielony `inFlight`) usunąłby krok ręczny i rozwiązałby też „kłamiącą” listę (kontakt oddany/zakończony gdzie indziej).
- **MINOR-4 powiadomienie dla czytnika o odtworzonej karcie `callNotRestored`.** Blok `softphone--idle` ma `role="status"`, ale treść jest obecna od montażu, więc zwykle nie jest ogłaszana; karta pojawia się po reloadzie bez żadnego komunikatu. Użyć `announce()` pulpitu przy otwarciu takiej karty. Brak także wizualnego odróżnienia karty w pasku zakładek (wygląda jak żywa rozmowa) — rozważyć znacznik/etykietę.
- **MINOR-5 testy `agent-recovery.service.spec.ts`.** Brakuje: współbieżnych wywołań (jeden request), nieznanego kanału, `noteAssignedDuringRelease`, `SOCIAL_*` jako kanału, PHONE `RINGING` (ścieżka `incomingCall`) jako pozytywnego przypadku, powtórnego recovery bez drugiego `accept` (flaga), ścieżki ACW + żywa sesja, oraz wyścigu z MEDIUM-1. Test „reset() discards” jest dobry; dodać też `loading` po `reset()`. Test i18n sprawdza tylko nowe rooty (`recoveryOverflow`, `callNotRestored`), a nie ogólny parytet 4 plików — jest osobny test parytetu w repo? jeśli nie, dodać.
- **MINOR-6 i18n.** `de.json` używa „Ergebniscode” (`callNotRestored.text`, `phase.WRAP_UP`), a istniejące klucze de nazywają to „Disposition” (`agent.desktop.tabClose.wrapping`/`closeWrapping`, `disposition.codeLabel`): ujednolicić do „Disposition”. Pozostałe: formy `_one/_few/_many/_other` są w komplecie w 4 językach, `pl`: one/few/many/other poprawne, diakrytyki poprawne, forma neutralna płciowo, ASCII „...” zgodne z repo (95:4). Reaktywność zgodna z regułą: `title` w `computed` zwraca tylko klucz + liczbę, `Intl.PluralRules` zależy od `lang()` (toSignal `langChanges$`), tekst w pipe — żadnego `transloco.translate()` w computed.
- **NIT-1** `recovery-overflow-notice.component.scss:8-19` duplikuje globalne `.sr-only` (`styles.scss:319`) — użyć globalnej klasy.
- **NIT-2** `scss` hover przycisku: `color-mix(in oklch, var(--warning) 14%, transparent)` — dopuszczalne (tint, nie `black`, więc poza wzorcem FE-141), ale kontrast `--warning-text` na tle hover nie był mierzony (WP-3/WP-5).
- **NIT-3** softphone: budżet stylów — `softphone.component.scss` 19 915 B (+141 B względem HEAD), ponad ostrzeżeniem 12 kB (już wcześniej, temat FE-138), daleko poniżej błędu 24 kB; wzrost akceptowalny. Zero hexów w nowych/zmienionych plikach; tylko tokeny (`--warning*`, `--text-*`, `--accent`, `--radius-*`).
- **NIT-4** `disposition-panel.component.ts:92`: licznik ACW liczy `Date.now() - wrapUpStartedAt` — przy rozjeździe zegara (klient/serwer) pokaże błędny czas; po stronie backendu dodać `serverNow` w odpowiedzi albo zaakceptować (ACW to wartość orientacyjna, zob. R1 w tickecie).

### ✅ Positive Observations
- Jeden request, kolejność `assignedAt` zachowana przy otwieraniu i na liście overflow; plan slotów (otwarte przed ACW) jest przemyślany i pokryty testem.
- `generation` + `inFlight = null` w `reset()` poprawnie zamykają wyścig logout → login, a `loading` nie jest nadpisywany przez starszy bieg; błąd/timeout nigdy nie odrzuca promise (`SKIP_ERROR_TOAST`, `timeout`, podwójny `catchError`), 404 → legacy z własnym timeoutem.
- Brak podwójnego `accept`: `markAccepted` przed HTTP + `unmarkAccepted` przy błędzie, `markAccepted` bez HTTP dla kart `IN_PROGRESS` (FE-131); powtórne recovery nie duplikuje kart (sprawdzenie po `contactId` przy odczycie bieżących `tabs()` w `apply`).
- Mapowanie faz zgodne z kontraktem BE-157: `RINGING` PHONE → `softphone.incomingCall` (pomijane przy żywej sesji), `WRAP_UP` → `WRAPPING` z `wrappingSince = wrapUpStartedAt`, `IN_PROGRESS` PHONE bez fałszywego ACW (słuszne: PATCH dyspozycji na `ACTIVE` daje 409).
- `tabLimitReason` wyniesione do jednego miejsca i używane przez store; `callNotRestored` czyszczone przy wejściu w ACW.
- Powiadomienie o overflow: live region zawsze w DOM, `aria-disabled` zamiast `disabled` (fokus zachowany), `aria-labelledby`, przewijana lista z limitem wysokości, `overflow-wrap`, tokeny zamiast hexów, klucze plural z `Intl.PluralRules`.

### Opinie w sprawach otwartych implementatora
1. **Przycisk ponowienia na karcie PHONE `callNotRestored`: TAK** (MAJOR-1). Tani (reuse serwisu), a bez niego jedyną drogą do ACW jest F5 — lepiej dołożyć go z lekkim pollingiem, bo agent nie wie, kiedy rozmowa się skończyła.
2. **Overflow `ASSIGNED` (`RINGING`) re-kolejkowany przez `ContactAssignmentMonitor`: nie akceptować — to właściwe zachowanie** (nie zajmujemy kontaktu, którego agent nie widzi; inny agent go obsłuży). Wymaga jednak korekty tekstu: dla `RINGING` hint „nadal przypisane do Ciebie” bywa nieprawdziwy po timeoucie monitora, a lista jest nieodświeżana (MINOR-3). Docelowo: osobna linia „wróci do kolejki, jeśli nie zostanie odebrany” dla `RINGING` i przycisk „Zwróć do kolejki” per pozycja (endpoint `POST /contacts/{id}/release` z BE-160 już jest) dla `IN_PROGRESS` e-mail/social — jako follow-up, nie blokuje.
3. **Deprecacja `assigned-contact`:** dopiero po rozstrzygnięciu MEDIUM-2 (czy fallback działa) i po wdrożeniu BE-157 na wszystkich środowiskach; kontrolery BE już mają adnotację „do wycofania po FE-136” — oznaczyć `@Deprecated` w Swaggerze po merge, usunięcie fallbacku FE i endpointu w osobnym tickecie.

### Summary
**3,5/5.** Solidny, dobrze przetestowany rdzeń (jedno wywołanie, limity spójne ze store, `generation`, brak podwójnego `accept`, i18n zgodne z regułą reaktywności), ale karta `callNotRestored` zostawia agenta w ślepej uliczce zajmującej slot PHONE (MAJOR-1), a odpowiedź może wskrzesić kartę po lokalnej akcji agenta (MEDIUM-1).

**Blokuje commit:** MAJOR-1 (przycisk/polling na karcie `callNotRestored` + test przejścia w ACW) — rekomendowane przed commitem. Rekomendowane też: MEDIUM-1 (zbiór zamkniętych w trakcie runu, szczególnie przed `accept`), MEDIUM-2 (sprawdzić `curl`-em status nieznanej ścieżki na starszym buildzie), MEDIUM-3 (`wrappingSince` z backendu). MEDIUM-4/5 i MINOR-y mogą trafić do osobnego ticketu. Do domknięcia WP-5/WP-3: weryfikacja w przeglądarce (oba motywy, 1366×768, pomiar kontrastu hover przycisku) oraz czytnikiem ekranu nie została wykonana w tym review.

### Runda 2 — FE-136 — 2026-10-31

Zakres: ponowna analiza niezacommitowanego diffu po poprawkach (`agent-recovery.service.ts`, `contact-tab.store.ts`, `softphone.component.{ts,html}`, `recovery-overflow-notice/*`, i18n x4). Uruchomiłem pełny zestaw: 74 pliki / 977 testów zielone (zgodnie z raportem). Bez weryfikacji w przeglądarce, bez czytnika ekranu, bez pomiaru kontrastu. Parytet kluczy pl/en/de/uk sprawdzony skryptem: 0 różnic.

#### Status znalezisk z rundy 1
- MAJOR-1 (karta `callNotRestored`): ZAMKNIĘTE w zasadniczej części (przycisk na karcie, wynik w stałym `role="status"`, polling 20 s tylko przy takiej karcie, przejście w ACW, tekst bez „odśwież stronę”). Zostaje punkt (c) z rundy 1 (zamknięta karta wraca) — patrz MEDIUM-R2-2; oraz restart timera pollingu — MEDIUM-R2-1.
- MEDIUM-1 (migawka): ZAMKNIĘTE. `closeMark()`/`closedSince()` oparte na monotonicznym liczniku `closeSeq`, nie na znacznikach czasu (poprawnie, bez wrażliwości na zegar); wpis także dla `originalContactId`; `delete`+`set` utrzymuje kolejność, mapa ograniczona do 100.
- MEDIUM-2 (500): ZAMKNIĘTE (404 lub 500 → legacy, odpowiedź legacy oznaczona `complete:false` i nie czyści overflow, błąd legacy połknięty). Zob. MINOR-R2-1.
- MEDIUM-3 (`wrappingSince`): ZAMKNIĘTE (`markAsWrapping(id, since?)`, ścieżka dotychczasowa bez `since` zachowuje `Date.now()`, więc żywy tor `CallLifecycleService` bez zmian).
- MEDIUM-4 (ciche gubienie): ZAMKNIĘTE (`UNSUPPORTED_CHANNEL`, `OTHER_CALL_ACTIVE`, przegrany wyścig w `openCard` trafia do overflow).
- MEDIUM-5 (a11y przycisku): ZAMKNIĘTE co do zasady (osobny status z wynikiem, fokus na zaznaczoną zakładkę po opróżnieniu). Uwaga: MINOR-R2-2.
- MINOR-1 (SOCIAL accept): uzasadnione w komentarzu (idempotentny `accept`, luka ścieżki na żywo jako follow-up) — akceptuję, pod warunkiem że follow-up zostanie faktycznie założony. MINOR-3 (odświeżanie overflow), MINOR-4 (ogłoszenie), de „Disposition”, `.sr-only` — ZAMKNIĘTE.

#### Nowe / pozostałe problemy
- **MEDIUM-R2-1 `agent-recovery.service.ts` (konstruktor, `effect`) — timer pollingu jest restartowany przy każdej zmianie `tabs()`.** Efekt czyta `this.tabStore.tabs().some(...)`, więc zależy od całej tablicy: każda zmiana (przełączenie zakładki, `updateTabCustomerInfo`, zmiana statusu innej karty) uruchamia efekt od nowa, `onCleanup` kasuje `setInterval` i zakłada nowy na pełne 20 s. Przy częstych zmianach (agent przełącza karty, lookup nazwy klienta) polling może się nie odpalić, a nigdy nie „głodzi się” całkowicie tylko dlatego, że zmiany bywają rzadkie. Fix: `private readonly hasNotRestored = computed(() => this.tabStore.tabs().some((t) => t.callNotRestored))` i efekt czyta tylko ten computed (przeliczy się wyłącznie przy zmianie wartości boolean). Dodać test: zmiana innej karty w 19. sekundzie nie przesuwa wywołania.
- **MEDIUM-R2-2 zamknięta karta `callNotRestored` wraca (pętla „zamknij → wraca” nie jest domknięta).** `closedSince` chroni tylko biegi w locie. Po zamknięciu karty (`STALE`, bez potwierdzenia) kolejny bieg — `onConnect` WS, odświeżenie overflow po 400 ms (gdy lista niepusta) lub ręczne sprawdzenie — widzi kontakt nadal `ACTIVE` i otwiera kartę ponownie, razem z blokadą slotu PHONE. Polling faktycznie się zatrzymuje (zgodnie z deklaracją), ale agent nie ma jak „odłożyć” takiej karty. Fix: sesyjny zbiór odrzuconych (`dismissedNotRestored`, czyszczony w `reset()`), pomijany w `apply` dopóki odpowiedź mówi `IN_PROGRESS`, a zwalniany, gdy kontakt wejdzie w `WRAP_UP` (wtedy karta ACW jest potrzebna). Jeśli to zachowanie jest zamierzone (kontakt naprawdę jeszcze trwa w BE), etykieta `closeStale` powinna to wprost mówić.
- **MINOR-R2-1 `agent-recovery.service.ts:127-145,168-175` — odpowiedź zastępcza po 500 jest raportowana jako `ok: true`.** Prawdziwy błąd serwera (np. chwilowe 500 z `active-contacts`) uruchamia legacy GET, który się udaje (`complete:false`), więc `lastRun.ok === true`: karta powie „Rozmowa nadal jest oznaczona jako trwająca”, a powiadomienie overflow „Nic się nie zmieniło”, choć właściwego stanu nie poznano (w tym ACW/IN_PROGRESS). Fix: dodać `degraded: boolean` do `RecoverySummary` (= `!fetched.complete`) i traktować jak porażkę w komunikatach (`checkFailed`/`failed`); wtedy 500 nie wprowadza w błąd.
- **MINOR-R2-2 `recovery-overflow-notice.component.ts:`/`.html` — powtórny identyczny wynik nie jest ogłaszany.** `announcement` zwraca nowy obiekt, ale pipe daje ten sam napis, więc Angular nie modyfikuje węzła tekstowego i region live milczy przy drugim „Nic się nie zmieniło”. Karta w softphone robi to dobrze (`checkResult.set(null)` przed await, tekst znika i wraca). Fix: ten sam wzorzec — czyścić wynik na starcie (np. gdy `loading()` = true, `announcement` zwraca `null`). Ponadto fokus jest przenoszony tylko w `retry()`; gdy lista opróżni się przez automatyczne odświeżenie, a fokus był na przycisku, nadal spada na `<body>` (rzadkie).
- **MINOR-R2-3 `contact-tab.store.ts` (`reset()`)** nie czyści `closedLog`/`closeSeq` — w singletonie roota zostają `contactId`-y poprzedniego agenta (identyfikatory, nie dane osobowe, ale to niespójne z komentarzem „nic z poprzedniego agenta nie może zostać”). Dopisać `this.closedLog.clear()` w `reset()`.
- **MINOR-R2-4 `leaveAvailableForAcw()`** — nowy skutek uboczny: wywołanie API zmiany statusu przy odtworzeniu ACW, tylko gdy `AVAILABLE`. Poprawnie: żywy tor (status `BUSY`) nie jest dotykany, błąd połknięty, brak pętli (wywołanie tylko gdy ACW naprawdę dopiero otwarto/przeniesiono, kolejne biegi go nie powtarzają). Dwie uwagi: (a) bieg wyzwolony automatycznie (polling, odświeżenie overflow) może przestawić agenta, który właśnie sam ustawił `AVAILABLE`, na `AFTER_CONTACT` — to spójne z zajętym slotem PHONE, ale zaskakujące, warto to ogłosić (status zmienia się „sam”); (b) `changeStatus` nie ma `SKIP_ERROR_TOAST`, więc błąd może pokazać toast globalny mimo `error: () => undefined` (do sprawdzenia).
- **NIT-R2-1** „co 20 s” jest wpisane na stałe w czterech tłumaczeniach, a wartość żyje w `CALL_NOT_RESTORED_POLL_MS`; zmiana stałej rozjedzie tekst. Albo parametr `{{seconds}}`, albo tekst bez liczby.
- **NIT-R2-2** `someOpened`: „Otwarto kart: {{opened}}” unika pluralizacji (akceptowalne, forma bezosobowa/neutralna).
- **NIT-R2-3** `phoneRank` stawia także martwą kartę `callNotRestored` przed e-mailami w kolejce o slot; zasadne (jeden slot PHONE, ACW nie może czekać), ale `callNotRestored` nie powinno wypierać RINGING e-maila przy `MAX_TOTAL` — w praktyce `MAX_TOTAL` ma 4 sloty, więc ryzyko znikome.

#### Pytania z zadania — odpowiedzi
- **Cykl życia pollingu / wycieki:** `onCleanup` zawsze kasuje interwał; zatrzymanie przy zamknięciu karty, ACW (`callNotRestored: undefined`) i logout (`tabStore.reset()`) działa. Poza restartem z MEDIUM-R2-1 brak wycieków. Wywołanie `recoverAfterReconnect()` współdzieli `inFlight`, a odpowiedź po `reset()` odrzuca `generation`.
- **Efekt odświeżenia overflow × polling:** brak burz żądań i pętli. Odświeżenie reaguje wyłącznie na spadek liczby kart i niepustą listę, `apply` kart nie zamyka, tylko otwiera (liczba rośnie, nie wyzwala), a równoległe wywołania sklejane przez `inFlight`. Najgorszy przypadek to 1 żądanie na zamknięcie + 1 na 20 s. Efekt komponentu żyje tylko przy zamontowanym pulpicie. Jedyny skutek uboczny to MEDIUM-R2-2.
- **`closedSince`:** poprawne (licznik, nie czas). Jedyna luka to brak pamięci „odrzuconych” poza biegiem w locie (MEDIUM-R2-2) i `reset()` (MINOR-R2-3).
- **Regresja toru na żywo:** nie stwierdzono. `CallLifecycleService`, baner telefonii FE-145 i `softphone.service` bez zmian; `updateTabStatus` bez `since` identyczny jak wcześniej; `softphone.component` dołożył tylko gałąź `callNotRestored`. Priorytet slotu PHONE nie wpływa na tor na żywo (dotyczy wyłącznie `apply`).
- **i18n:** reaktywność zgodna z regułą (klucze + parametry w `computed`, tekst w pipe, brak `transloco.translate()` w `computed`), parytet 4 plików, formy plural w komplecie, diakrytyki i forma neutralna poprawne.

#### Summary
**4/5.** Wszystkie MAJOR/MEDIUM z rundy 1 zamknięte poprawnie i z testami (suite 977 zielone); zostały dwa średnie, tanie w naprawie problemy: restart timera pollingu przy każdej zmianie kart (MEDIUM-R2-1) i brak pamięci odrzuconej karty `callNotRestored` (MEDIUM-R2-2).

**Blokuje commit:** nic twardego. Rekomendowane przed commitem: MEDIUM-R2-1 (computed zamiast czytania `tabs()`, kilka linii) oraz MINOR-R2-1 (`degraded` zamiast fałszywego `ok`). MEDIUM-R2-2 i pozostałe MINOR-y mogą pójść do osobnego ticketu, jeśli właściciel potwierdzi, że wskrzeszanie karty jest akceptowalne. Do domknięcia WP-3/WP-5: przeglądarka (oba motywy, 1366×768), pomiar kontrastu hovera przycisków, czytnik ekranu.

### Runda 3 — FE-136 — 2026-10-31

Zakres: weryfikacja poprawek z rundy 2 (`agent-recovery.service.ts`, `agent-status.service.ts`, `recovery-overflow-notice.component.ts`, `agent-desktop.component.ts`, store). Pełny zestaw uruchomiony: 74 pliki / 991 testów zielone. Bez przeglądarki i czytnika ekranu.

#### Status
- MEDIUM-R2-1 (polling): ZAMKNIĘTE. Efekt czyta wyłącznie `computed hasNotRestored` (inicjalizator pola, więc dostępny w konstruktorze mimo kolejności w pliku); timer nie restartuje się przy zmianach innych kart.
- MEDIUM-R2-2 (odrzucona karta): ZAMKNIĘTE co do zasady (zbiór `dismissed`, pomijany przy `IN_PROGRESS`, zwalniany przy `WRAP_UP` przed sprawdzeniem limitów, czyszczony w `reset()`), ale patrz MEDIUM-R3-1.
- MINOR-R2-1 (`degraded`), MINOR-R2-2 (czyszczenie wyniku przy `loading`, fokus w efekcie), MINOR-R2-3 (`reset()` czyści log), NIT (parametr `{{seconds}}`): ZAMKNIĘTE.
- MINOR-R2-4 (status): ZAMKNIĘTE. `statusSince` porównywany z wartością z początku biegu, zmiana statusu przez agenta w trakcie biegu nie jest cofana; wywołanie ciche (`SKIP_ERROR_TOAST`, bez własnego toasta). Akceptuję opisaną lukę (AVAILABLE ustawiony przed biegiem).

#### Weryfikacja pytań
- **`changeStatus(status, options = {})`:** kompatybilne wstecz. Wszystkie dotychczasowe wywołania (`agent-status-switcher`, `call-lifecycle` x2, `disposition-save`, `agent-status.service`) przekazują jeden argument, ścieżka bez `silent` identyczna jak przed zmianą (toast przy błędzie, brak kontekstu HTTP).
- **Cykl życia `dismissed`:** dodawany tylko przy zamknięciu karty `callNotRestored` (`agent-desktop.component.ts:652`), zwalniany przy `WRAP_UP`, czyszczony w `reset()`. Wpis kontaktu, który zniknie z backendu bez przejścia w `WRAP_UP`, zostaje do końca sesji (NIT, znikomy rozmiar).
- **Efekt fokusu:** efekt komponentu działa przed odświeżeniem szablonu, więc przycisk jest jeszcze w DOM i `focus()` trafia na zaznaczoną zakładkę; obejmuje też auto-odświeżenie. Brak uwag.

#### Nowe
- **MEDIUM-R3-1 (`agent-recovery.service.ts:82-86,89`) — odrzucona karta nie wraca w obiecanym momencie.** Polling działa tylko gdy istnieje karta `callNotRestored`. Po jej odrzuceniu `hasNotRestored` jest `false`, polling się zatrzymuje, a nic innego nie sprawdza backendu (WS `onConnect` albo odświeżenie overflow tylko przy niepustej liście). Tooltip obiecuje „Wróci, gdy trzeba będzie zapisać dyspozycję”, tymczasem po zakończeniu rozmowy karta ACW nie pojawi się do F5/reconnectu, a to dokładnie scenariusz, w którym dyspozycja jest wymagana. Fix: trzymać `dismissed` jako sygnał (lub `dismissedCount`) i warunek pollingu `hasNotRestored() || dismissedCount() > 0`; po `WRAP_UP`/`reset()` zbiór się opróżnia, więc polling gaśnie. Dodać test: odrzucenie karty → po 20 s zapytanie → `WRAP_UP` otwiera ACW.

### Summary
**4/5.** Wszystkie wcześniejsze uwagi domknięte poprawnie (991 testów zielone, brak regresji w sygnaturze `changeStatus`), zostaje jedna luka logiczna: po odrzuceniu karty `callNotRestored` polling gaśnie, więc obiecany powrót jako ACW nie następuje bez przeładowania (MEDIUM-R3-1, kilka linii).

**Blokuje commit:** nic twardego; rekomendowane przed commitem MEDIUM-R3-1, bo bez niego odrzucenie karty może zgubić wymaganą dyspozycję do czasu F5. Do domknięcia WP-3/WP-5: przeglądarka (oba motywy, 1366×768), kontrast hovera przycisków, czytnik ekranu.

---

## Review: FE-148 — 2026-11-04

Zakres: `async-contact-accept.service.ts` (+spec), `incoming-call-alert.service.ts`, `agent-recovery.service.ts`, `email-contact.component.ts`, `social-contact.component.ts` + specy. Czesc FE only (BE-161/162 poza zakresem). Uruchomiono: 4 pliki spec / 83 testy zielone, eslint bez bledow (6 starych warningow `no-console`). Bez przegladarki. Dodatkowo odczytano `ContactServiceImpl.acceptContact` + `ContactRepository.acceptIfAssigned`: UPDATE ma `agent_id = ? AND status = 'ASSIGNED'`, wiec spozniony accept po release/reassign nie wskrzesi starego wlasciciela (potwierdzone, tylko odczyt).

### 🐛 Bugs / Critical Issues
- **MAJOR-1 `incoming-call-alert.service.ts:365-368` (`exists` early return) + `async-contact-accept.service.ts:11-13` — nieudany accept na zywo nie jest ponawiany, gdy karta nie jest zamontowana.** Doc serwisu obiecuje "failed request reverts the mark and the next caller retries", ale na torze na zywo "nastepnym wywolujacym" jest tylko mount karty. Renderowana jest wylacznie aktywna karta (`agent-desktop.component.html:279`, `activeTab()`), a nowa karta EMAIL/SOCIAL otwiera sie nieaktywna albo agent jest na innej trasie. Redelivery `CONTACT_ASSIGNED` z `ContactAssignmentMonitor` (jedyny sygnal "backend nadal widzi ASSIGNED") trafia w `if (exists) return;` zanim dojdzie do accept. Wynik: jeden blad sieci/5xx -> kontakt nigdy nie przejdzie w ACTIVE, monitor po `MAX_RETRIES` przekolejkuje kontakt, ktory agent ma na ekranie — czyli dokladnie scenariusz z opisu FE-148. Fix (1 linia): w galezi `exists` wywolac `asyncAccept.accept(id)` dla EMAIL/SOCIAL (guard `markAccepted` czyni to bezpiecznym i bezkosztowym; po sukcesie flaga blokuje kolejne). Kolejnosc: po `noteAssignedDuringRelease`, zeby nie accept-owac kontaktu w trakcie zwrotu.

### ⚠️ Security Concerns
_None identified._ Accept po stronie BE jest przypiety do `agent_id` i `status` (zweryfikowane), spozniony/obcy accept jest odrzucany.

### 🏗️ Architecture / Pattern Violations
- **MEDIUM-1 `agent-desktop.component.ts:723-730` — sciezka "reassigned podczas release" otwiera karte bez accept.** `removeTabKeepingFocus` -> `closeTab` -> `drafts.clear()` zdejmuje flage `accepted`, a potem `tabStore.openFromContactAssigned(reassigned)` otwiera karte (nieaktywna => niezamontowana) z pominieciem `handleAsyncContactAssigned`. Brak accept az do przelaczenia na karte; przy duzo mniejszym oknie niz MAJOR-1, ale to czwarty punkt wejscia, ktorego nie obejmuje deklaracja "jedno miejsce / dokladnie raz". Fix: po `openFromContactAssigned` (reason === null, EMAIL/SOCIAL) wywolac `asyncAccept.accept()`; albo lepiej przeniesc wywolanie accept do jednego miejsca (np. metoda store/serwisu "openAsyncAndAccept") zamiast powtarzac warunek `type === 'EMAIL' || 'SOCIAL'` w kazdym callerze.
- **MEDIUM-2 `async-contact-accept.service.ts:20-24, 31-39` — komentarz "no toast / silent" jest nieprawdziwy.** `ContactService.acceptContact` nie ustawia `SKIP_ERROR_TOAST`, wiec `errorHandlerInterceptor` pokazuje toast (status 0/5xx: ogolny blad; 4xx: komunikat serwera, np. polski "Kontakt zmienil stan lub wlasciciela..." niezaleznie od jezyka UI). Przy tym `unmarkAccepted` dla bledu **nietrwalego** (400/404/409: kontakt juz zwrocony/reassign/zamkniety) powoduje ponowny accept przy kazdym montowaniu karty i kolejny toast. Starszy kod (email, recovery) mial to samo, ale FE-148 jawnie utrwala te semantyke w serwisie wspolnym i dokumentuje ja blednie. Fix: `acceptContact(id, { silent })` z `HttpContext(SKIP_ERROR_TOAST)`; unmark tylko dla `status === 0 || >= 500` (retry), przy 4xx zostawic flage (retry nic nie da) i ewentualnie zamknac/oznaczyc karte jak w `returnToQueue` (404/409).

### 🔧 Improvements & Suggestions
- **Opinia: cichy blad jest akceptowalny tylko z ponawianiem.** Agent widzi kontakt i pracuje, wiec brak toastu przy pierwszym bledzie jest OK (accept to sygnal infrastrukturalny), ale wymaga to realnego retry (MAJOR-1; opcjonalnie 1-2 ponowienia z backoffem dla 0/5xx w serwisie). Bez tego "cichy" = "kontakt moze zniknac bez wiedzy agenta". Jesli retry zostanie, toast przy ostatecznej porazce nie jest potrzebny.
- **MINOR-1 `agent-recovery.service.ts:429-436` vs `incoming-call-alert.service.ts:372` — CHAT niespojny.** Recovery akceptuje kazdy typ != PHONE (w tym CHAT) i dla IN_PROGRESS stawia `markAccepted` dla CHAT, tor na zywo tylko EMAIL/SOCIAL; doc serwisu mowi "EMAIL, SOCIAL". Skoro CHAT nie istnieje w `contact.channel`, ujednolicic do jednego predykatu (np. `isAsyncAcceptable(type)` eksportowany z serwisu), zeby nie rozjechac przy dodaniu kanalu.
- **MINOR-2** `AsyncContactAcceptService.accept` zwraca `boolean`, ktorego zaden caller nie uzywa (poza testami) — albo uzyc (np. do decyzji o toascie), albo `void`.
- **MINOR-3** email-contact/social-contact: wywolanie w `ngOnInit` jest poprawne i bez `takeUntilDestroyed` swiadomie; `HttpClient` konczy sie samo, brak wyciekow. Do rozwazenia: skoro tor na zywo oraz recovery juz akceptuja, wywolanie w mount to tylko siatka bezpieczenstwa (reassign-after-release, bledy) — dopisac to w komentarzu, zeby nikt nie usunal go jako "duplikatu".

### Weryfikacja pytan
- **Dokladnie raz (live/mount/recovery/in-flight):** poprawne. `markAccepted` jest synchroniczny i ustawiany przed requestem, wiec rownolegle wejscia i in-flight sa deduplikowane; flaga jest zdejmowana tylko na bledzie i w `drafts.clear` (zamkniecie/zwrot). Tor recovery->mount i live->recovery (RINGING) nie dubluja.
- **FE-136 (limity/closedSince/dismissed):** accept jest po udanym `openTab` w obu torach (live: po `openFromContactAssigned === null`; recovery: w `openCard` po `openTab`), wiec kontakty odrzucone przez limity / overflow nie sa akceptowane (test limitow to potwierdza). `closedSince`/`dismissed` odfiltrowuja przed `openCard`. IN_PROGRESS nadal tylko `markAccepted` — semantyka FE-131 zachowana.
- **FE-132 (release):** `closeTab` zdejmuje flage po sukcesie release; accept w locie vs release: FE nie blokuje, BE bezpieczny dzieki warunkowemu UPDATE (spozniony accept -> 400 + toast, patrz MEDIUM-2). Luka reassign opisana w MEDIUM-1.
- **Rollback bledu:** `catchError` -> `unmarkAccepted` poprawny; spozniony blad po `clear()` to no-op (brak wycieku). Problem tylko z klasyfikacja bledow (MEDIUM-2).

### Jakosc testow
- `incoming-call-alert.service.spec`: "exactly once, also when the event is re-delivered" przechodzi dzieki guardowi `exists`, nie `markAccepted` — nie sprawdza deduplikacji serwisu; "reverts the mark ... so the re-delivery retries" dowodzi tylko, ze `markAccepted` zwraca `true`, a w rzeczywistosci redelivery **nie** ponawia (MAJOR-1) — nazwa testu wprowadza w blad. Po poprawce MAJOR-1 dopisac test: blad accept -> redelivery -> drugi `acceptContact`.
- Test limitow: asercja `calledTimes(tabs().length)` jest slaba — dodac `expect(opened).toBe(MAX_TOTAL_TABS)` i sprawdzenie, ze ID z wywolan == ID otwartych kart.
- Brak testow: reassign po release (MEDIUM-1), blad 4xx nie powinien odblokowywac retry (MEDIUM-2), integracja live->recovery bez recznego `markAccepted` (spec recovery udaje serwis reczna flaga).
- Dobre: spec serwisu pokrywa in-flight (`Subject`), IN_PROGRESS, retry po bledzie; recovery: dwa biegi = 1 POST.

### ✅ Positive Observations
- Jedno miejsce zamiast trzech kopii `markAccepted/catchError/unmark`; usuniety `acceptOnce` z recovery, ktory mial wlasny `HttpClient` i duplikat logiki.
- Accept wylacznie po udanym `openTab` — odrzucone przez limity kontakty nie sa akceptowane (zgodne z BE-156/FE-136).
- Serwis `providedIn: 'root'`, bez zwiazania z cyklem zycia komponentu: szybki przelacznik kart nie anuluje requestu.
- IN_PROGRESS nadal tylko `markAccepted` (FE-131) — brak zbednego POST po F5.

### WP-1…WP-7
Brak zmian UI/i18n/a11y w tym tickecie; WP-1…WP-7 nie dotycza (do potwierdzenia przez wlasciciela, skoro kryteria ticketu je wymieniaja).

### Summary
**3.5/5.** Konsolidacja i exactly-once sa poprawne i dobrze przetestowane na poziomie store, ale "retry przy nastepnym wywolaniu" nie dziala na torze na zywo dla niezamontowanej karty (redelivery gubi sie na `exists`), a sciezka reassign-po-release omija accept; komentarz o "silent" jest nieprawdziwy (globalny toast, retry na bledach nietrwalych).

**Blokuje commit:** MAJOR-1 (1 linia + test) — rekomendowane przed commitem, bo kryterium ticketu "blad accept nie zostawia karty w stanie zaakceptowany" bez retry nie chroni przed przekolejkowaniem. MEDIUM-1/2 moga pojsc do osobnego ticketu, ale MEDIUM-2 co najmniej poprawic w komentarzu.

### Runda 2 — FE-148 — 2026-11-04

Zakres: weryfikacja poprawek MAJOR-1, MEDIUM-1, MEDIUM-2 i MINOR (`async-contact-accept.service.ts`, `contact-tab.store.ts`, `contact.service.ts`, `incoming-call-alert.service.ts`, `agent-recovery.service.ts`). Uruchomiono 3 specy (84 testy zielone); pelny zestaw wg implementatora 1019 zielonych. Bez przegladarki.

#### Status
- **MAJOR-1: ZAMKNIETE.** Galaz `exists` wola `acceptOpened`; guard `markAccepted` blokuje duplikaty, a po nieudanym accept (flaga cofnieta) redelivery z monitora ponawia.
- **MEDIUM-1: ZAMKNIETE.** Jeden trigger w `ContactTabStore.openFromContactAssigned`, tylko gdy `openTab` zwroci `null` (odrzucone limitem nie sa akceptowane); pokrywa tor live i re-open po release. Recovery uzywa `tabStore.openTab` (nie `openFromContactAssigned`), wiec IN_PROGRESS nadal robi tylko `markAccepted`, a RINGING przechodzi przez `acceptOpened` — zgodnie z FE-131/FE-136.
- **MEDIUM-2: ZAMKNIETE.** `SKIP_ERROR_TOAST` przez `silent`, 0/5xx ponawiane 2x (1 s/2 s) i dopiero wtedy `unmark`, 4xx zachowuje flage + `console.warn` (dozwolone przez eslint). Komentarze poprawione, zbedny `boolean` usuniety.
- **MINOR (CHAT / jeden predykat): ZAMKNIETE.** `isAsyncAcceptable` wspolny dla store i recovery.

#### Weryfikacja pytan
- **Lazy `Injector`:** brak cyklu — `AsyncContactAcceptService` zalezy tylko od `ContactService` (`HttpClient`) i `ContactDraftStore`, zadne nie wstrzykuje `ContactTabStore`. `injector.get` w root-serwisie uzywa root injectora, wywolywane dopiero przy udanym otwarciu karty async, wiec testy store bez `HttpClient` nie wywroca sie dla PHONE (dla EMAIL/SOCIAL/CHAT wymagaja providera `ContactService` — to kosztem ukrytej zaleznosci; akceptowalne, ale warto zostawic komentarz, ktory juz jest).
- **Trigger store vs recovery IN_PROGRESS:** potwierdzone, patrz MEDIUM-1.
- **Timery retry vs logout/reset:** NIE sa anulowane (`retry` + `timer` zyje w subskrypcji bez `takeUntil`; `agent-shell` robi `draftStore.clearAll()` i `tabStore.reset()`, ale bez sygnalu do serwisu).

#### Nowe
- **MINOR-R2-1 (`async-contact-accept.service.ts:60-72`) — retry nie sprawdza, czy kontakt nadal jest "nasz".** Okno to max ok. 3 s. Skutki: (a) po release kontaktu w trakcie backoffu spozniony POST wyjdzie (BE odrzuci 400 przez warunkowy UPDATE `agent_id`+`status`, cicho; brak szkody); (b) po wylogowaniu spozniony POST pojdzie z juz niewazna sesja (401 obsluzy `authInterceptor`, traktowane jako 4xx = final, tylko `console.warn`); (c) koncowy `unmarkAccepted` po transient failure moze zdjac flage nalezaca do nowego przypisania tego samego kontaktu (re-assign po release) — konsekwencja to co najwyzej jeden dodatkowy idempotentny accept. Zadne z tych nie psuje danych (backend chroni), wiec nie blokuje; tanio naprawialne: przed kazdym ponowieniem sprawdzic, czy flaga nadal jest ustawiona (np. `drafts.isAccepted(id)` / `takeWhile`), a `unmark` robic tylko gdy nadal jest. Alternatywnie `takeUntil` na sygnale `reset` z `ContactDraftStore.clearAll`.
- **NIT:** live path akceptuje teraz tez CHAT (zgodnie z wyjasnieniem: nie istnieje w DB) — dokladnie to, czego chcialem (jeden predykat); komentarz "everything except PHONE" jest prawdziwy.
- Zmiana BE-161 w `agent-recovery.service.ts` (fallback tylko na 404, 500 => `ok:false`) poza zakresem tego przegladu; testy zielone.

#### Testy
Zamkniete uwagi z rundy 1: usuniety mylacy test, dodane redelivery-po-bledzie, reopen po release, limity z `MAX_TOTAL_TABS` i zgodnoscia ID, 4xx bez retry, backoff na fake timers, live->recovery bez recznego `markAccepted`, flaga `silent`. Brakuje jedynie testu dla MINOR-R2-1 (retry po release/reset).

#### Summary
**4.5/5.** Wszystkie uwagi z rundy 1 domkniete poprawnie, z testami i bez cyklu zaleznosci; zostaje drobna, niegrozna luka — ponowienia nie sa anulowane przy zwrocie kontaktu/wylogowaniu (MINOR-R2-1, backend chroni dane).

**Blokuje commit:** nic. MINOR-R2-1 opcjonalnie przed commitem (kilka linii) albo do backlogu.

## Review: FE-130 + FE-135 — 2026-11-04

Zakres: `agent-status.service.ts`, `agent-recovery.service.ts`, `status-elapsed.component.ts`, `contact-tab.store.ts`, nowy `contact-message-listener.service.ts`, `contact-tab-marker.ts`, `agent-desktop.component.{ts,html,scss}`, `social-contact.component.ts`, `email-contact.component.ts`, `ws-event.model.ts`, i18n pl/en/de/uk + specy. Kontrakt BE (`statusSince`, `CONTACT_MESSAGE_RECEIVED`) jeszcze poza drzewem — oceniane wg opisu. Uruchomiono 26 plikow specow z `features/agent` (services, models, status-elapsed, agent-desktop): 383/383 zielone. Sprawdzono dodatkowo kolejnosc sortowania w backendzie (`EmailMessageRepository.findByThreadRootMessageId`, `SocialMessageRepository.findByContactId`).

### 🐛 Bugs / Critical Issues
- **MEDIUM-1 (`email-contact.component.ts:~265-280`, `social-contact.component.ts:~143-160`) — odswiezenie "najnowszej strony" opiera sie na niezweryfikowanym kontrakcie sortowania.** E-mail: backend zwraca watek `ORDER BY createdAt ASC` (strona 0 = NAJSTARSZE 20), wiec dla watku > 20 wiadomosci `getThread(..., 0, 20)` nigdy nie zawiera nowej wiadomosci i znacznik/odswiezenie nie zadziala (to samo dotyczy pierwszego ladowania — dlug istniejacy, ale FE-135 go dziedziczy i komentarz "newest thread page" jest nieprawdziwy). SOCIAL: backend zwraca `sent_at DESC` (strona 0 = najnowsze), a UI renderuje kolejnosc z API bez sortowania; `fresh` jest doklejane NA KONIEC i w kolejnosci malejacej (przy > 1 nowej wiadomosci odwrocona), `scrollToBottom` zaklada rosnace. Naprawa: przy odswiezeniu sortowac `fresh` po `sentAt`/`createdAt` rosnaco i wstawiac wg tego klucza (albo scalac i sortowac cala liste); dla e-maila ustalic, ktora strona jest "najnowsza" (ostatnia strona wg `totalPages`, albo sortowanie DESC w API). Zweryfikowac w przegladarce na watku > 20 wiadomosci.
- **MEDIUM-2 (`social-contact.component.ts:~147-153` vs `loadMoreMessages`) — duplikaty po "Zaladuj starsze".** Odswiezenie dokleja k nowych wiadomosci, ale `currentPage` zostaje; backend paginuje listy DESC offsetem, wiec strona `currentPage+1` zawiera teraz k ostatnich wiadomosci strony poprzedniej -> `loadMoreMessages` (`[...response.content, ...current]`, bez dedupe) pokaze duplikaty na styku. Naprawa: dedupe po `messageId` w galezi `!initial` (oraz w e-mailu dla symetrii).
- **MEDIUM-3 (oba komponenty, `if (this.loading()) return;`) — zdarzenie podczas pierwszego ladowania moze zostac zgubione.** Komentarz zaklada, ze "initial load already covers" wiadomosc, ale zapytanie mogło wystartowac PRZED commitem wiadomosci, a odpowiedz wrocic bez niej; zdarzenie jest wtedy odrzucone i wiadomosc pojawi sie dopiero przy kolejnym zdarzeniu. Okno jest krotkie, ale to dokladnie wyscig, ktory ticket ma domknac. Naprawa: zamiast ignorowac, ustawic flage `refreshPending` i po zakonczeniu ladowania wykonac jedno odswiezenie (dedupe po id i tak chroni przed dublem).
- **MEDIUM-4 (`agent-status.service.ts:115-131`, `fetchAndSyncStatus`) — spoznione `/users/me` po nowszym zdarzeniu WS cofa status i zegar.** Re-sync na reconnect (lub pierwszy fetch) moze dojsc po `AGENT_STATUS_CHANGED`; `applyStatus` nie porownuje wersji: inny status -> nadpisuje nowszy starszym (+ `statusEpisode`++), ten sam status ze starszym `statusSince` -> cofa licznik i bumpuje epizod (recovery uzna to za zmiane agenta). Teraz, gdy payload niesie znacznik czasu, mozna to tanio odrzucic: gdy `sinceFromServer && parsed !== null && parsed < current` -> ignoruj caly payload (zarowno dla innego, jak i tego samego statusu). Wymaga testu "stale response after newer WS event".

### ⚠️ Security Concerns
_None identified._ Zdarzenie nie niesie tresci (RODO), stan "nieprzeczytane" tylko w pamieci, `payload.contactId` jest porownywany z otwartymi kartami (brak wycieku miedzy agentami — backend adresuje do agenta).

### 🏗️ Architecture / Pattern Violations
- **MINOR-1 (`agent-status.service.ts:99-107`) — `stopStatus()` nie zeruje `currentStatus`, `statusSince`, `statusEpisode`, `sinceFromServer`.** Przy ponownym logowaniu w tej samej karcie `initStatus` -> `applyStatus('OFFLINE')` jest no-opem, jesli poprzedni status tez byl `OFFLINE` (zostaje stary `statusSince` i flaga `sinceFromServer=true` poprzedniego agenta), a `statusEpisode` nie startuje od 0. Skutek praktyczny maly (nastepny fetch nadpisze), ale komentarz "starts clean" jest nieprecyzyjny. Naprawa: reset czterech pol w `stopStatus()`.
- **MINOR-2 (`contact-message-listener.service.ts:22`) — `takeUntilDestroyed(inject(DestroyRef))` w serwisie `root` nigdy sie nie wyzwoli** (DestroyRef injectora root). To akceptowalne (singleton, jedna subskrypcja, `reset()` czysci stan przy wylogowaniu, brak podwojnej subskrypcji), ale komentarz "lives for the whole agent session (instantiated by the agent shell)" jest mylacy — zyje do zamkniecia aplikacji, a `inject()` w shellu tylko go tworzy. Dopisac w komentarzu.
- **MINOR-3 (`agent-desktop.component.ts` `unreadEffect` + `newContactEffect`) — dwa `announce()` w jednym przebiegu efektow nadpisuja sie** (`announce` czyści i ustawia ostatni tekst). Gdy nowy kontakt i wiadomosc w innej karcie przyjda w tej samej klatce, pierwsze ogloszenie zginie. Rzadkie; ewentualnie kolejka/laczenie tekstow w `announce`.

### 🔧 Improvements & Suggestions
- **MINOR-4 (oba komponenty, `refresh*`)** — brak serializacji zadan: seria zdarzen to N rownoleglych GET-ow, a odpowiedzi moga wrocic w odwrotnej kolejnosci. Uzyc `Subject` + `exhaustMap`/`switchMap` (z flaga pending z MEDIUM-3) zamiast wolnego `subscribe`.
- **MINOR-5 (`contact-tab.store.ts:~68-75`) — aktywna karta nie dostaje znacznika, gdy agent jest "poza" nia inaczej niz przez kalendarz** (np. ukryta karta przegladarki, inna trasa powloki). Komentarz listenera obiecuje oznaczanie "while the agent is on another route", co dla aktywnej karty nie jest prawda. Doprecyzowac komentarz albo uwzglednic `document.hidden`/trase.
- **MINOR-6 — brak resyncu po reconnect WS**: otwarte karty nie odswiezaja watku po ponownym polaczeniu, wiec wiadomosci z okresu rozlaczenia nie pojawia sie ani jako znacznik, ani w watku (zdarzenie to "hint"). Rozwazyc odswiezenie otwartych kart przy `ws.onConnect`.
- **MINOR-7 (`status-elapsed.component.ts` + `agent-status.service.ts` fallback->server)** — gdy zegar przegladarki spieszy sie/spoznia, licznik stoi na 0:00 przez czas rownowazny przesuniecie (clamp) lub ma staly offset; udokumentowane i zgodne z R1 ticketu. Dodatkowo "refine" fallbacku do wartosci serwera moze skokowo zmienic licznik o skew — akceptowalne.
- **NIT (`agent-recovery.service.ts:~156`, `leaveAvailableForAcw(statusMark: number | null)`)** — `statusEpisode()` jest zawsze `number`; typ `| null` zbedny. Komentarz w liniach ~371-375 przekracza 100 znakow.

### ✅ Positive Observations
- `statusEpisode` poprawnie rozdziela "nowy epizod" od rafinacji fallbacku: echo WS wlasnej zmiany (zarowno PATCH->WS, jak i WS->PATCH — drugi `applyStatus` bez `since` wraca na `parsed === null`) nie bumpuje epizodu; re-sync z tymi samymi/`null` wartosciami tez nie. Recovery zachowuje semantyke FE-136 (nie cofa statusu zmienionego w trakcie) — zweryfikowane przegladem logiki i testem.
- `parseServerInstant` odrzuca `NaN`; `elapsedMs` w `status-elapsed` ma `Number.isFinite` + `Math.max(0, …)` — brak `NaN`/ujemnych wartosci w DOM; usunieto adnotacje "w tej sesji".
- `breakDurationHint` usuniety z pl/en/de/uk i nigdzie nie wystepuje (grep `src`+`public`: 0 trafien); klucze `UNREAD`/`unreadAnnouncement` obecne w 4 jezykach; martwy `SOCIAL_MESSAGE_RECEIVED`/`SocialMessageReceivedPayload` usuniety w calosci.
- `calendarReturnEffect` w store: efekt pola w `root` service (kontekst wstrzykiwania OK), odczyty sygnalow sledzone, zapis przez `untracked(syncUnread)` — brak petli; jawne wywolania `syncUnread` w sciezkach store zapewniaja natychmiastowe czyszczenie bez czekania na flush efektu.
- Stan "nieprzeczytane" tylko w pamieci, jedno zrodlo prawdy (marker + ogloszenie z jednego sygnalu), brak dodatkowego regionu live — jedno ogloszenie polite; `aria-label` karty (`tabAriaLabel`) dostaje tekst `tabMarkerSr.UNREAD`; priorytet ACW > Hold > Call > Unread > Draft przetestowany.
- Fallback starego backendu: brak zdarzenia = brak znacznika i bledow; odswiezenia ciche przy bledzie.

### Testy
- Dobre: 9 przypadkow `statusSince` (null/brak, `NaN`, WS, re-sync, nowy epizod, echo), 9 przypadkow store (aktywna/PHONE/kanal, zamkniecie, kalendarz z `TestBed.tick()`), marker, listener, specy refresh e-mail/social (dedupe, inny kontakt/kanal, blad).
- Luki: (1) brak testu spoznionej odpowiedzi `/users/me` po zdarzeniu WS (MEDIUM-4) oraz kolejnosci WS-przed-PATCH; (2) brak testu `stopStatus()`/ponowne logowanie; (3) specy refresh nie pokrywaja: zdarzenia w trakcie `loading` (MEDIUM-3), `loadMore` po odswiezeniu (MEDIUM-2), kilku nowych wiadomosci naraz i kolejnosci (MEDIUM-1), watku > 20; (4) spec listenera nie sprawdza niezgodnego kanalu ani braku podwojnej subskrypcji po ponownym `inject`.

### Summary
**3.5/5.** Logika epizodu statusu i stan "nieprzeczytane" w store sa poprawne i dobrze zaprojektowane (bez petli, bez podwojnych ogloszen), ale warstwa odswiezania watkow w komponentach e-mail/social opiera sie na niezweryfikowanej kolejnosci stron (dla e-maila > 20 wiadomosci nie zadziala), moze dublowac wiadomosci po "Zaladuj starsze" i gubi zdarzenie przy trwajacym ladowaniu.

**Verdykt: changes required (male).** Przed commitem: MEDIUM-1, MEDIUM-2, MEDIUM-3 (wspolna poprawka: sortowanie + dedupe + `refreshPending`), MEDIUM-4 (guard `parsed < current`, ~3 linie + test). MINOR-y do backlogu lub opcjonalnie.

## Review: FE-130 + FE-135 — runda 2 — 2026-11-04

Zakres: poprawki po rundzie 1 (`agent-status.service.ts`, `agent-recovery.service.ts`, `contact-message-listener.service.ts`, `agent-desktop.component.ts`, `social-contact.component.ts`, `email-contact.component.ts` + specy). Uruchomiono 6 plikow specow (status, listener, recovery, agent-desktop.tabs, social-contact, email refresh): 153/153 zielone.

### Status ustalen z rundy 1
- MEDIUM-1: social — zamkniete co do kolejnosci (`mergeChronological`, test wielu nowych wiadomosci), ale patrz R2-1 (regresja przewijania). E-mail — refresh czyta ostatnia strone (probe `getThread(root,0,1)` -> `totalElements`), czyli samo odswiezenie jest poprawne; patrz R2-2 (pogorszenie przy watku > 20 przez dlug w pierwszym ladowaniu).
- MEDIUM-2 (duplikaty po "Zaladuj starsze"): zamkniete — dedupe po `messageId` (social) i `id` (e-mail) + test "load older after a refresh".
- MEDIUM-3 (zdarzenie w trakcie ladowania): zamkniete — `refreshPending` + flush po initial load, test w obu komponentach.
- MEDIUM-4 (spozniony `/users/me`): zamkniete czesciowo — guard `sinceFromServer && parsed < current` dziala dla poczatku pochodzacego z serwera, patrz R2-3.
- MINOR-1 (`stopStatus` reset): zamkniete + test. MINOR-2: zamkniete (komentarz). MINOR-3 (laczenie ogloszen): zamkniete; lacznik ". " bezpieczny — wszystkie stringi `newContactAnnouncement`/`unreadAnnouncement` koncza sie ")" (pl/en/de/uk), `tabClose.wrapping` bez kropki, wiec brak "..". MINOR-4 (serializacja): zamkniete flagami `refreshInFlight`/`refreshPending` (zamiast exhaustMap — akceptowalne, testy "serializes refreshes"). MINOR-5: udokumentowane jako dlug. MINOR-6 (resync po reconnect WS): NADAL OTWARTE (nie zglaszane jako naprawione) — do ticketu. NIT (`number | null`): zamkniete.

### 🐛 Nowe ustalenia
- **R2-1 MEDIUM (`social-contact.component.ts:100-115`, `loadMessages`) — po przejsciu na kolejnosc chronologiczna pierwsze ladowanie nie przewija na dol.** Wczesniej API zwracalo DESC (najnowsze na gorze) i `scrollTop=0` pokazywal najnowsze; teraz lista jest rosnaca, a `scrollToBottom()` jest wolane tylko po wysylce i w refreshu (`HEAD` mial je tylko w WS i send). Agent otwierajacy karte z > ~1 ekranem wiadomosci zobaczy NAJSTARSZE z 20 na gorze, a najnowsze poza widokiem. Naprawa: `if (initial) this.scrollToBottom()` po `messages.update`. Przy "Zaladuj starsze" prepend nad `scrollTop≈0` nie ma kotwiczenia (Chrome wylacza scroll anchoring przy offsecie 0) — zapamietac `scrollHeight` przed i skorygowac `scrollTop += nowy - stary` po renderze. Test: initial load wola scroll na dol.
- **R2-2 MEDIUM (`email-contact.component.ts` `requestRefresh` + znany dlug `loadThread` initial) — refresh pogarsza dlug "pierwsza strona = najstarsze" dla watkow > 20.** Pierwsze ladowanie pokazuje wiadomosci 1-20 (`hasMore` odwrocone = false, wiec brak przycisku). Refresh dokleja OSTATNIA strone na koniec: dla watku 25 wynik jest ciagly (1-20 + 21-25, przypadkiem), ale dla > 40 powstaje niewidoczna luka (np. 1-20 + 41-45) bez zadnego sygnalu, a nowa wiadomosc wyglada, jakby nastepowala bezposrednio po 20. Bez refreshu bylo "nic sie nie pojawia"; teraz "pojawia sie z luka" — mylace dla agenta. Do ticketu osobnego (naprawa pierwszego ladowania: ostatnia strona + poprawne `hasMore = page > 0`); do tego czasu ewentualnie ograniczyc doklejanie do przypadku `lastPage <= currentPage + 1`. Znacznik nieprzeczytanych (store) dziala niezaleznie.
- **R2-3 LOW (`agent-status.service.ts:~123`, guard) — guard stale nie dziala, gdy obecny poczatek jest fallbackiem klienta (`sinceFromServer=false`).** Okno: PATCH sukces (fallback `Date.now()`), potem spozniony `/users/me` wyslany przed PATCH (starszy status + starszy `statusSince`) wchodzi, bo guard wymaga `sinceFromServer`; cofa status do czasu echa WS. Waskie okno (echo WS zwykle w ms), ale M4 nie jest domkniete w 100%. Opcja: dla payloadu z serwerem porownywac `parsed < current` takze przy fallbacku, ale tylko dla ROZNEGO statusu i z tolerancja skew; albo ignorowac `fetchAndSyncStatus` odpowiedz, jesli w trakcie zawolano `changeStatus` (znacznik zadania). Przypadek odwrotny — guard blednie odrzucajacy poprawna korekte serwera — nie znaleziony: przy `sinceFromServer=true` starszy znacznik serwera jest z definicji nieaktualny; jedyne ryzyko to skew zegarow miedzy instancjami BE (zmiany statusu w obrebie ms), pomijalne.
- **R2-4 LOW (oba komponenty, `finalize` -> `flushPendingRefresh`/`requestRefresh`) — flagi nie sa resetowane przy destroy.** `takeUntilDestroyed` konczy strumien przy zniszczeniu, `finalize` odpala sie i, gdy `refreshPending`, probuje zaczac nowy refresh na zniszczonym `DestroyRef` (kolejne `takeUntilDestroyed` — w Angularze rzuca NG0911/albo pelna subskrypcja; blad polyka `error: () => undefined`, ale to zbedna praca/ryzyko wycieku). Naprawa: flaga `destroyed` ustawiana w `destroyRef.onDestroy` i guard na poczatku `requestRefresh`. Przy zmianie kontaktu flagi sa per instancja komponentu (karta = instancja), wiec problem dotyczy tylko destroy. Zweryfikowac testem (unmount z `refreshPending=true`).
- **R2-5 LOW (`email-contact.component.ts` `requestRefresh`) — probe + odczyt = 2 GET-y na zdarzenie i wyscig granicy strony:** gdy miedzy probe a odczytem dojdzie wiadomosc przekraczajaca wielokrotnosc 20, `lastPage` jest za male i najnowsza nie jest odczytana do nastepnego zdarzenia. Mozna odczytywac `lastPage` i `lastPage+1` albo `totalPages` z odpowiedzi i ponowic przy rozbieznosci. Niskie.
- **NIT (`social-contact.component.ts` `mergeChronological`)** — remisy `sentAt` zachowuja kolejnosc DESC z API (odwrocona w obrebie remisu); dodac drugorzedny klucz (np. kolejnosc wstawienia odwrocona dla wiadomosci z jednej strony) lub `messageId`. Nieparsowalny `sentAt` -> 0 -> na samej gorze.

### ⚠️ Security Concerns
_None identified._

### ✅ Pozytywy
- Dedupe + `refreshPending`/`refreshInFlight` poprawnie resetowane w `finalize` (takze po bledzie); test serializacji i zdarzenia w trakcie ladowania.
- `statusEpisode` rozdzielone od `statusSince`; recovery uzywa epizodu; test "stale /users/me after WS", "WS echo before PATCH", `stopStatus` reset — pokrywaja luki z rundy 1.
- Laczenie ogloszen bezpieczne dla i18n; kolejka czyszczona w callbacku przed guardem `destroyed`.

### Summary
**4/5.** Wszystkie MEDIUM z rundy 1 domkniete lub zlagodzone, testy zielone; zostaje regresja UX w social (brak scroll-to-bottom przy pierwszym ladowaniu — R2-1) i swiadomie niedomkniety dlug e-mail > 20 (R2-2), plus drobne luki R2-3/R2-4.

**Verdykt: approve z poprawkami.** Przed commitem: R2-1 (1-2 linie + test). Do ticketu: R2-2 (z naprawa pierwszego ladowania), MINOR-6, R2-3, R2-4, R2-5.

---

## Review: FE — podgląd całego wątku e-mail + EML per wiadomość (BE-164) — 2026-11-04

Scope: contact-detail-modal (ts/html/scss/spec), contact.model.ts, contact.service.ts (+spec), i18n pl/en/de/uk. Verdict: 3.5/5, approve with fixes.

### Bugs / Critical Issues
- **[MAJOR] contact-detail-modal.component.ts (getEmailPreview / getEmailMessageEmlUrl; contact.service.ts:71-76 and the preview method)** Neither new call passes `SKIP_ERROR_TOAST`, while the component's `catchError` also calls `notifications.error(...)`. `error-handler.interceptor` already toasts on 404/403/5xx/other 4xx. Result: double toast on every failure (known recurring anti-pattern, 2nd+ occurrence). It gets more visible now that the backend returns real 404/400/503 and the agent gets 409 for a foreign contact: the user sees the interceptor warning plus the component error. Fix: add `{ context: new HttpContext().set(SKIP_ERROR_TOAST, true) }` to both service methods, as `getContact` does. Add a test that the context token is set.
- **[MAJOR] emailTruncated wording is inaccurate for the backend contract (pl/en/de/uk.json)** Backend returns the NEWEST 100 in ASC order, so what is hidden is specifically the OLDER messages. EN says "The remaining messages are not displayed" (ambiguous), PL says "Starsze lub pozostałe" (hedged), DE/UK the same as EN. Suggested: "Showing the latest {{shown}} of {{total}} messages. Older messages are not displayed." and translate that in all four languages. Also consider putting the notice at the top (it is) and making clear the thread starts mid-conversation.
- **[MINOR] Stale guard is by contactId only** (`loadEmailPreview`, `downloadMessageEml`). Closing and reopening the same contact lets a late response from the first open pass the guard (same id). For EML this could trigger a download the user did not just click. Use a per-request token or `takeUntil(reset$)` / `switchMap` on a subject, which also cancels the HTTP request. Unsubscribing would also remove the need for the guard.
- **[MINOR] `triggerDownload`** creates an `<a target=_blank>` and clicks it after an async gap. Presigned S3 URLs are cross-origin, so `download` is ignored and the browser navigates a new tab; popup blockers may block it, and `message/rfc822` may render or be ignored. Make sure the backend presigned URL sets `ResponseContentDisposition=attachment; filename=...`. Same pre-existing popup-blocker risk in `downloadEmailAttachment` (`window.open` after async). Appending the anchor to the DOM is the safer pattern for older Firefox.
- **[MINOR] Dead i18n keys** `sectionEmail`, `downloadEmlBtn`, `previewHtml`, `emailFrom`, `emailDate`, `errorEmlSubject` have 0 references in src after this change but remain in the JSON files. Remove them (or confirm they are used elsewhere) to avoid translation drift.

### Security Concerns
- **[HIGH, pre-existing, not weakened] Stored XSS via inbound e-mail HTML** — `contact-detail-modal.component.ts` `safeEmailHtmlById`: `bypassSecurityTrustHtml(m.bodyHtml)` on raw inbound HTML. I searched backend: no sanitizer (jsoup/Safelist/OWASP) anywhere in the e-mail ingest or `ContactServiceImpl` preview path (`m.getBodyHtml()` is returned verbatim). Compared with develop: the same bypass existed for the single message, so nothing is weakened, but the blast radius grew (up to 100 untrusted bodies auto-loaded on open — previously the agent had to click "preview"; now any agent/supervisor opening an EMAIL contact renders attacker HTML immediately, so the click-to-opt-in mitigation is gone). `<img onerror>`, `<svg onload>`, `<a href="javascript:">` all execute in the app origin (JWT access). Also `<style>` inside the bypassed HTML is not encapsulated and can restyle the whole app (overlay/phishing). The JSDoc "Sanitised HTML bodies ... same bypass path as before" is misleading: nothing sanitizes. Fix options (pick one, ideally both): (a) sanitize server-side with an allowlist (jsoup Safelist, drop script/style/iframe/form/on*/javascript:, rewrite or strip remote images) before storing or in the preview mapper; (b) render in `<iframe sandbox="" srcdoc=...>` (no allow-scripts, no allow-same-origin) with a CSP meta. Minimum for this PR: stop using the bypass and let Angular's built-in sanitizer handle `[innerHTML]` with a plain string, or DOMPurify before bypass. Open as a separate blocker ticket if not fixed here. Remote images also leak tracking pixels (agent IP/open event) — block by default.
- **[LOW]** `a.rel = 'noopener noreferrer'` on the download anchor and `noopener` in the template are fine; `fileName` comes from the backend and is only used as `download` hint (safe).

### Architecture / Pattern Violations
- **[MINOR] SCSS budget (anyComponentStyle 15.58 kB vs 12 kB warning, 24 kB error)** The new block is about 92 lines (~2 kB); the file was already near or over the limit before. Not a blocker (warning only, error at 24 kB), but this modal is a god-component (ts + 600-line html). Recommend extracting the e-mail thread into a standalone `app-email-thread` component (inputs: messages, truncated, totalMessages; outputs: downloadEml, downloadAttachment) with its own scss and spec. That also fixes the budget, removes `emlStates`/`safeEmailHtmlById` from the modal, and shortens the template. Do not raise the budget.
- **[MINOR]** Comment in `emailMessages` ("backend order is re-asserted defensively") plus client sort of up to 100 items is fine, but `[...messages].sort` runs on each preview change only (computed) — OK.
- Model: `receivedAt: string | null` is no longer displayed anywhere (UI uses `messageAt`); fine, but then unused in the model — keep for contract parity.

### Improvements & Suggestions
- **a11y / headings**: `<h3>` per message sits under a section whose label is a `<span>` (not a heading), so the heading level jumps from the modal title straight to h3. Make the section label an `h2` (or use `role=heading aria-level=2`) or demote to avoid skipped levels. The `<h3>` content (direction + sender + time) is a decent accessible name for the `<article aria-labelledby>`.
- **a11y / EML button**: `aria-label` overrides the visible text, so the state changes (loading text, "Retry") are never announced, and the visible label "Retry"/"Loading..." is not contained in the accessible name (WCAG 2.5.3 Label in Name). Compose the label from state: loading -> "Downloading EML ..."; error -> "Retry download EML ...". Also `aria-busy` together with `disabled` loses focus context on the button; consider `aria-disabled` and keeping focus.
- **a11y / live regions**: `role="status"` on `.email-thread__notice` inserted together with its content is often not announced; render the container always and update text, or keep as static text (it is static info anyway, plain `<p>` is fine). Per-message `role="alert"` inline errors are OK, but together with the toast announce twice.
- **Direction** is conveyed by text label plus color: good (not color-only).
- **Performance with 100 messages**: `bypassSecurityTrustHtml` x100 in one `computed` is cheap; the real cost is 100 full innerHTML bodies, each typically containing the quoted history (quadratic text growth in long threads) rendered at once in an `overflow: hidden` dialog. Recommend: collapse all but the latest 1-3 messages by default (expand on click, render body lazily), or at least `content-visibility: auto; contain-intrinsic-size` on `.email-preview`. OnPush is on and `track msg.messageId` is correct. `emlStates` spreads a Record per update: fine. Inside `@for`, `emlState(msg.messageId)` is called 3x and the date pipe twice per row: negligible.
- `track att.s3Key`: duplicates possible if the same key appears twice in one message (Angular warns); use `track $index` or `s3Key + filename`.
- Date format `'dd.MM.yyyy HH:mm'` is hardcoded and ignores the active language (pre-existing pattern; en/de/uk users get PL format). Use `date: 'short'` or Transloco locale.
- `emailMessages().length === 0` shows `emailEmpty` which is the same key as the "no body" fallback; use a dedicated "no messages" string.
- Error handling for the new backend statuses: preview shows a generic error + retry for every status; retry is pointless for 404/409 (foreign contact). Consider hiding retry for 4xx and showing a specific message for 409/403.

### Positive Observations
- Per-message EML state keyed by `messageId` with disabled + `aria-busy` guard against double-click; isolation between messages is tested ("one failing EML download does not break the others").
- Semantic `<ol>/<li>/<article>/<h3>` structure, `aria-labelledby` on each article, `downloadEmlFor` label names sender and date in all 4 languages.
- Stale-response guard added, state reset on contact change and on close (`emlStates`), OnPush kept, previously hardcoded Polish strings ("Załączniki", attachment error) now moved to i18n with all 4 languages (8 keys each, parity verified: same 8 keys in pl/en/de/uk, placeholders `{{shown}} {{total}} {{count}} {{sender}} {{date}}` consistent).
- PHONE path unchanged and covered by a regression test; EMAIL no longer shows the contact-level recording section.
- Service spec verifies URL + method for both endpoints.

### Tests
- No test for the stale-response guard (stated as a deliberate decision, yet untested): add a Subject-based test (open c1, switch to c2, emit c1 response, assert not rendered / no download).
- Truncated-notice test only checks that textContent contains '1' and '150' (weak; would pass on any text containing those digits). Use the exact expected pl string and assert it says older messages are omitted.
- `clickSpy` count only; assert the created anchor's `href`, `download`, `target`, `rel` (spy on `click` with `this`, or capture via `document.createElement` spy).
- Missing: XSS regression test (bodyHtml with `<img onerror>`/`<script>` must not produce live handlers — currently it would FAIL, which is the point), 409/404/503 error behaviour, sorting with equal `messageAt`, `emlAvailable: false` already covered, retry after EML error, attachment download.
- Service spec does not assert `SKIP_ERROR_TOAST` (will be needed after the fix above).
- Only `pl` loaded in TranslocoTestingModule; no key-parity test across 4 languages (parity checked manually here).

### Summary
3.5/5 — solid structure, per-message state isolation and i18n parity are good, but the double error toast, the inaccurate truncation wording and (pre-existing, now more exposed because preview auto-loads) unsanitized inbound HTML via `bypassSecurityTrustHtml` need action; SCSS budget overage is acceptable as a warning but argues for extracting an `app-email-thread` component.


### Runda 2 — 2026-11-04 (weryfikacja poprawek FE po review BE-164)

Scope: `shared/components/email-thread/*`, `shared/utils/email-srcdoc.util.ts`, `contact-detail-modal` (ts/html/scss/spec), `contact.service.ts` (+spec), `email-thread-message.component.ts`, i18n x4. Ran `ng test` for the modal and service specs: 20/20 green. Verdict: **APPROVE with minor follow-ups, 4.5/5**. All original MAJOR/HIGH findings are fixed.

Status of round-1 findings
- Stored XSS (HIGH): FIXED. Body is sanitized (Angular `SecurityContext.HTML`), rendered in `<iframe sandbox="allow-same-origin">` without allow-scripts, with CSP `default-src 'none'; img-src data:; style-src 'unsafe-inline'`. The host DOM never receives message HTML. A regression test exists (modal spec ~l.242-262).
- Double toast: FIXED (`SKIP_ERROR_TOAST` on both calls, asserted in the service spec).
- Truncation wording: FIXED in pl/en/de/uk ("newest N of total; older not displayed").
- Stale guard: FIXED with `contactChange$` + `takeUntil` (cancels the HTTP call), re-open test added.
- Dead i18n keys: FIXED. grep over src and public has 0 hits for sectionEmail, downloadEmlBtn, previewHtml, emailFrom, emailDate, errorEmlSubject. Shared keys (`retry`, `errorEml`, ...) are still referenced.
- h2 section, persistent role=status, EML aria-disabled/aria-busy with state-following name, aria-expanded/aria-controls, default collapse, track $index, 4xx no-retry, empty state: verified in code.
- Extraction of app-email-thread: done. SCSS budget is now a warning only (12.82 kB); acceptable.

### Findings (severity-ranked)

**MEDIUM — `email-thread.component.ts` `srcdocs` computed reloads every iframe on each toggle.** The computed reads `isExpanded()` -> `toggled()`. Expanding or collapsing any message rebuilds `SafeHtml` for all expanded messages. Angular compares the new wrapper objects by reference, so every open iframe gets `srcdoc` re-set, reloads, flickers, and loses its scroll position. Fix: memoise per messageId (a `Map<messageId, {html, SafeHtml}>` cache keyed by the source body), or build the srcdoc from a per-message computed or pure pipe that depends only on that message.

**MEDIUM — links inside the frame (UX/phishing, not script execution).** Sanitized `<a href>` survives. With sandbox lacking allow-popups and no `<base target>`, a click navigates the iframe itself to the remote URL. That page then renders inside the modal (script-less), which is a phishing surface that looks like the application's own content. The iframe's `load` handler will also hit a cross-origin document (caught). Fix options: strip `href` or rewrite it to plain text, or add `<base target="_blank" rel="noopener">` in the doc with `sandbox="allow-same-origin allow-popups"` (popups inherit the sandbox; do NOT add `allow-popups-to-escape-sandbox`). Document the decision either way.

**LOW — `buildEmailSrcdoc` text path escapes only `<`, not `&`.** There is no XSS (`<` is escaped, and the text lands in a `<pre>` text context), but a plain-text body that contains `&lt;b&gt;` or `&amp;` renders decoded (fidelity bug). Escape `& < >` in that order. The unchanged text branch also lives in the agent-desktop path (shared change, same output as before, so not a regression).

**LOW — `noContentLabel` is interpolated unescaped.** It comes from transloco (trusted i18n), so it is safe today. Because the util is generic and its output is later passed to `bypassSecurityTrustHtml`, escape it anyway (defence in depth, trivial). Nothing else is interpolated into the template: subject, from and to are rendered through Angular bindings outside the frame, and the util only receives `bodyHtml`, `bodyText` and the label. No injection route from sender or subject into the doc.

**LOW — sandbox analysis.** `allow-same-origin` without `allow-scripts` is safe: no script can run (including via srcdoc inheriting the origin). The parent needs same-origin only to read `scrollHeight`. Risk is only future drift: adding `allow-scripts` alongside `allow-same-origin` would let the frame remove its own sandbox. Recommend a unit assertion (already present for "no allow-scripts") plus a code comment, which exists. Forms are absent from Angular's allow-list, `<meta refresh>` and `<base>` are stripped by the sanitizer, and CSP `default-src 'none'` blocks remote loads. `form-action`/`base-uri` are not needed given the sanitizer, but add `base-uri 'none'; form-action 'none'` to the CSP for belt and braces (cheap).

**LOW — fidelity trade-off, worth knowing.** Angular's sanitizer removes `<style>` and `style` attributes, so rich e-mails (layout tables, colours) render plain, and `style-src 'unsafe-inline'` only serves the util's own template CSS. Remote images are silently dropped with no "load images" affordance. Acceptable for a read-only agent preview; mention in the PR notes. The dev console will log "sanitizing HTML stripped some content" per message (noise only).

**LOW — `onFrameLoad` height.** `documentElement.scrollHeight` is never less than the viewport (initial 160 px), so short messages get roughly 168 px and there is no shrink. It is a one-time measurement, so there is no loop. Optionally measure `body.scrollHeight`/`offsetHeight` instead.

**LOW — tests.** `app-email-thread` has no own spec (the modal spec covers it indirectly: collapse, XSS, EML states). Add a small spec for toggle/aria-expanded, default expansion (newest only), `emlAriaLabel` per state, and the srcdoc cache (once the MEDIUM above is fixed, assert the srcdoc reference is stable across a toggle of another message). Still no key-parity test across 4 languages (parity checked manually: the keys above exist in all four).

**INFO — syncDialogState double-fetch guard.** Correct. `reset()` (called when `contactId` becomes null/closed) sets `currentContactId` to null, so re-opening the same id passes the guard and refetches; in-modal navigation to a related contact updates `currentContactId` and `fetchContact` calls `contactChange$.next()` first. Refresh edge case: if the parent re-passes an identical id without first nulling it, nothing happens (as it did before, since `ngOnChanges` does not fire). Residual risk: a parent that sets the input from A to B directly while the user navigated internally to B skips the refetch (harmless). `takeUntil` before `takeUntilDestroyed` ordering is fine. A cancelled preview does not leave state stuck, because `fetchContact`/`reset` reset it to idle.

**INFO — agent-desktop `EmailThreadMessageComponent.getSrcdoc`.** Delegation to the util with default options is output-identical to the removed inline template (no CSP when `blockRemoteResources` is off; same style block, `<pre>` and fallback `<p>`). No behaviour change. Note that this path still passes raw `bodyHtml` with `sandbox="allow-same-origin"` and no CSP/sanitizer (pre-existing, outside this PR). Its remote images and tracking pixels still load, and its links navigate the frame. Consider enabling `blockRemoteResources` and sanitizing there too, as a follow-up ticket.

**INFO — `emailPreview` error flow.** Toast plus inline retry now is intentional (SKIP_ERROR_TOAST means only the component toast fires); no double toast.

### Positive observations
- Clean separation: untrusted HTML never touches the host DOM; defence in depth (sanitize + sandbox without scripts + CSP) with comments explaining why the bypass is acceptable.
- Lazy iframe creation for collapsed messages, 480 px cap, persistent live region, label-in-name EML button that keeps focus (aria-disabled instead of disabled), i18n parity in 4 languages with the corrected truncation text.
- Request cancellation via `contactChange$` removes the late-response/download race instead of just guarding it.
- Specs for service (URL, method, SKIP_ERROR_TOAST) and modal (XSS, re-open, EML isolation) pass.

### Summary
4.5/5 — every earlier blocker (XSS, double toast, wording, stale responses, dead keys, a11y) is resolved with a solid sandbox+sanitizer+CSP design; remaining items are the iframe reload on toggle (srcdoc not memoised), link navigation inside the frame, minor escaping hardening and a missing own spec for `app-email-thread`.

---

## Review: FE-150, FE-153, FE-157, FE-159 (email-contact paging/refresh, email-thread-message sanitization, error-handler.interceptor) — 2026-11-05

Zakres: `git diff develop -- frontend/` + nowe specy (paging, email-thread-message, error-handler.interceptor).

### 🐛 Bugs / Critical Issues
- **[MEDIUM] email-contact.component.ts `readTail` / `requestRefresh` (~l.300-320, 364-380)** Zmniejszenie się wątku (usunięcie/anonimizacja wiadomości, `totalPages` spada) nie jest obsłużone. `readTail(newestPage)` dostaje pustą stronę z mniejszym `totalPages`, gałąź `last <= page` zwraca `{from: page, responses:[pusta]}` i `newestPage` zostaje zawyżony. Nowa wiadomość, która wyląduje na niższej stronie niż stale `newestPage`, nie zostanie już nigdy pobrana przez refresh (a to jest właśnie cel FE-153). Fix: w `readTail`, gdy `res.totalPages - 1 < page`, ponownie czytaj `max(0, totalPages-1)` i ustaw `newestPage` na tę wartość (clamp). Dodać test „40 -> 39 wiadomości, potem +1".
- **[LOW-MEDIUM] email-contact.component.ts `loadThread` error path + `readTail`** Po błędzie początkowego ładowania `newestPage=0`, `oldestPage=0` (wątek = [root]). Pierwszy refresh robi `readTail(0)`, który przez `forkJoin` pobiera WSZYSTKIE strony 1..last naraz (nieograniczony fan-out dla długiego wątku) i wciąga cały wątek do widoku. Funkcjonalnie się „leczy", ale bez limitu i bez ustawienia `oldestPage`. Fix: przy błędzie nie wywoływać refreshu (lub ograniczyć `readTail` do np. 3 stron / ponowić `loadThread`).
- **[LOW] loadMoreMessages — przesunięcie offsetów przy wstawieniu wiadomości z przeszłości.** Komentarz „older messages never move" jest prawdziwy tylko dla appendu. Wstawienie wiadomości starszej niż `oldest loaded` (createdAt wsteczny, np. import/EML z datą z nagłówka) przesuwa offsety i jedna wiadomość na granicy stron nie zostanie nigdy załadowana (dedup chroni przed duplikatem, nie przed luką). Niskie ryzyko; zweryfikować, czy backend sortuje po `createdAt` z tie-breakerem (`id`) — bez niego równe `createdAt` na granicy strony dają luki/duplikaty także w normalnym przepływie.

### ⚠️ Security Concerns
- **[MEDIUM] email-thread-message.component.ts `srcdoc` (l.~58-70) — `target` przeżywa sanitizer.** Angular sanitizer ma `target` na allowliście atrybutów. Mail z `<a href=... target="_self">` nadpisuje `<base target="_blank">` i nawiguje iframe (zdalna strona renderowana wewnątrz UI aplikacji = powierzchnia phishingowa; CSP dokumentu nie obejmuje nowego dokumentu). `_top` jest blokowany przez sandbox, `_self` nie. Fix: po sanitizacji usunąć/nadpisać `target`: `.replace(/<a\s/gi, '<a target="_blank" rel="noopener noreferrer nofollow" ')` nie wystarczy (pierwszy atrybut wygrywa, więc działa tylko jeśli nasz jest pierwszy — OK, a duplikaty ignorowane; ale dodać test z `target="_self"` i asercją na zachowanie), albo wprost `replace(/\starget\s*=\s*("[^"]*"|'[^']*'|[^\s>]+)/gi,'')`. Ta sama luka jest w `shared/components/email-thread/email-thread.component.ts:86` (wzorzec FE-156) — poprawić oba w jednym miejscu (patrz Improvements).
- **[LOW-MEDIUM] sandbox `allow-same-origin allow-popups`:** okno otwarte z linku dziedziczy sandbox (bez `allow-scripts`), więc docelowe strony (logowanie, SPA) pokażą się bez JS — dla agenta linki z maili będą często „zepsute". Bezpieczne (nie dodawać `allow-popups-to-escape-sandbox` bez decyzji), ale świadomie udokumentować kompromis lub zamiast tego przechwytywać klik w rodzicu (np. kopiuj link / otwórz z `noopener`). `allow-same-origin` bez `allow-scripts` jest OK; asercja w specu chroni przed dryfem.
- **[LOW] sanitizer + `bypassSecurityTrustHtml`:** schemat poprawny (sanitize -> CSP `default-src 'none'` + `base-uri 'none'` + `form-action 'none'` -> sandbox bez skryptów). `SecurityContext.HTML` usuwa `<script>`, `on*`, `javascript:`, `<meta refresh>`, `<form>`, `<base>`, `<style>`. Regex `<a\s` nie trafi w tekst (sanitizer koduje `<`). Bypass jest uzasadniony. Brak obserwacji na XSS.
- **[MEDIUM] error-handler.interceptor.ts `extractServerMessage` — gałąź `typeof error.error === 'string'` (l.~92) omija limit 300 znaków i `trim`.** 4xx z proxy/nginx/WAF zwracający stronę HTML (string) pokaże cały dokument w toaście; limit dotyczy tylko obiektów. Fix: ten sam guard (`trim && length <= MAX`) dla stringa, najlepiej odrzucać też treść zaczynającą się od `<`. Pre-existing, ale ticket dodaje właśnie cap jako zabezpieczenie.
- **[LOW] wyciek przez `detail`:** `GlobalExceptionHandler` ustawia `detail = ex.getMessage()` m.in. dla `IllegalArgumentException` (422, l.~438), `ResourceNotFound/EntityNotFound` (404, nie dochodzi do FE — 404 zwraca wcześniej), `ResourceLimitExceeded` (422), `InvalidToken` (401 — pominięty). Dla 422/`IllegalArgumentException` komunikat pochodzi z kodu domenowego/bibliotek i może zawierać szczegóły techniczne (nazwy kolumn/klas); 300 znaków tego nie filtruje. Rekomendacja: po stronie BE ograniczyć do kontrolowanych wyjątków domenowych; FE nie może tego rozstrzygnąć. Kolejność `message -> detail -> error` jest zgodna z kształtami body (ProblemDetail: `detail`; `ResourceLimitExceeded`: `error="RESOURCE_LIMIT_EXCEEDED"` jest kodem — słusznie za `detail`); odchylenie od ticketu uzasadnione, zapisać w TASKS-FRONTEND.
- **[INFO]** Walidacja 422 (`errors[]` z polami) nadal pokazuje tylko ogólny `detail` „Żądanie zawiera nieprawidłowe lub brakujące pola" — brak szczegółów dla użytkownika (UX, poza zakresem).

### 🏗️ Architecture / Pattern Violations
- **[LOW] duplikacja logiki sanitizacji:** blok `sanitize + replace(<a) + buildEmailSrcdoc + bypass` jest skopiowany 1:1 między `email-thread-message.component.ts` a `shared/components/email-thread/email-thread.component.ts`. Wyciągnąć do `email-srcdoc.util.ts` jako `buildSafeEmailSrcdoc(sanitizer, html, text, label): SafeHtml` — jedna poprawka (np. `target` powyżej) zamiast dwóch.
- **[LOW] `escapeHtml` w utilu eksportowany i używany; `noContentLabel` escapowany — OK.** Brak naruszeń multi-tenancy/guardów (zmiany tylko w widoku).

### 🔧 Improvements & Suggestions
- **email-contact.component.ts `loadThread`:** dla wątków >=41 wiadomości są 3 sekwencyjne żądania (page 0 -> last -> last-1); strona 0 jest pobierana „tylko jako sonda" (20 rekordów). Tańsza sonda `size=1` zrównoważyłaby koszt (page 0 jest ponownie używana tylko w przypadku totalPages==2). Opcjonalnie, nie blokuje.
- **Weryfikacja matematyki stron (potwierdzona analitycznie + specami):** totalPages 0 (pusty wątek) -> `{from:0}`, fallback na root, `hasMore=false` OK; 1 -> OK; 2 (partial last) -> reuse pageZero bez dodatkowego żądania OK; 2 (pełna last) -> tylko page 1, `hasMore=true` OK; 3+ -> `from = last-1`, `newestPage = from + len - 1` poprawne także gdy readTail dociągnął dodatkowe strony; `hasMore = oldestPage > 0` poprawne; brak off-by-one w `loadMoreMessages` (`oldest-1 < 0` guard). Race loadMore vs refresh: rozłączne zmienne (`oldestPage` vs `newestPage`), merge po `id` — brak duplikatów; stale po zniszczeniu: `takeUntilDestroyed` + `destroyed` guard; komponent jest per-kontakt (ngOnInit), więc przełączenie kontaktu = nowa instancja. OK.
- **Scroll:** brak kodu przewijania. Po otwarciu na najnowszej stronie widok jest na górze (najstarsza z załadowanych), najnowsza wiadomość jest na dole listy i agent musi przewijać. Przycisk „starsze" jest nad listą, więc prepend nie psuje pozycji (brak regresji względem poprzedniego zachowania), ale cel FE-150 („agent widzi najnowsze") wymaga `scrollIntoView` ostatniej wiadomości po `loadThread` (i opcjonalnie przy refreshu, gdy agent był na dole). Zweryfikować w UI, ticket tego nie wymaga wprost.
- **error-handler.interceptor.ts:** komentarz „5xx, 401, 403, 404 and status 0 return earlier" zgodny z kodem; `value.trim()` OK. Rozważyć wspólny helper `isUsableServerText()` dla string/obiekt.
- **Testy:** 
  - paging.spec: dobre (20/21/40/41, kolejność, no-extra-request), ale brak: `totalPages:0`/pusty wątek w specu paging (jest tylko fallback w refresh), shrink (patrz Bug 1), błąd loadMore (`error` + `loadingMore=false` w finalize), loadMore podczas refreshu, rzeczywisty `totalPages` zwracany przez fake `Math.max(1, ...)` — maskuje realny kontrakt Spring Page (pusta strona => `totalPages=0`); dodać wariant z 0.
  - Testy wołają `loadMoreMessages()` synchronicznie na `of(...)` — nie sprawdzają wyścigów (Subject).
  - email-thread-message.spec: brak testu `target="_self"`, brak testu stabilności referencji `srcdoc` przy zmianie innego inputu (ticket: computed memo), brak testu `javascript:` href; test „blocks remote" sprawdza obecność CSP, nie to, że `<img src=https>` jest nadal w doc (nieszkodliwe dzięki CSP — ok).
  - interceptor.spec: brak przypadku string-body >300 znaków / HTML (Security 4), brak przypadku `detail` nie-string, brak `ResourceLimitExceeded` (`error` code + `detail` -> detail).
  - Komentarz i18n: `agent.emailContact.loadOlder` jest nadal używany gdzie indziej? (`loadOlderLabel` dodany we wszystkich 4 językach — OK; zweryfikować, że stary klucz `loadOlder` nie stał się martwy w email-contact.)

### ✅ Positive Observations
- Czytelny model `ThreadTail` (ciągły zakres stron) eliminuje warunek ciągłości z FE-135; `readTail` weryfikuje `totalPages` odpowiedzi i dociąga brakujące strony jednym `forkJoin` (bez pętli), a `fillToFullPage` ponownie używa page 0 bez dodatkowego żądania.
- Serializacja `refreshPending`/`refreshInFlight` zachowana; zdarzenie w trakcie ładowania nie ginie; test race granicy 40->41 jest trafny.
- Defense in depth dla treści maila (sanitize + CSP + sandbox bez `allow-scripts` + noopener), `computed` na `message()` daje stabilną referencję SafeHtml (bez przeładowania iframe).
- Interceptor: uzasadnione odchylenie kolejności, komentarz wyjaśnia dlaczego; cap 300 znaków; detail tylko dla 4xx.
- a11y: `aria-busy`, osobna etykieta `loadOlderLabel` w 4 językach.

### Summary
3.5/5 — **APPROVE WITH FIXES**: matematyka stron i serializacja refreshu są poprawne dla typowych przypadków, ale do poprawy przed merge: (1) clamp `newestPage` przy kurczącym się wątku, (2) `target="_self"` omijający `<base target>` (także w FE-156), (3) brak limitu/trim dla body typu string w interceptorze; reszta to testy i scroll-to-newest.


## Review: FE-164 — ping obecności + komunikat o automatycznym OFFLINE (`websocket.service.ts`, `agent-status.service.ts`, `ws-event.model.ts`, `presence-offline-notice`, `agent-desktop`, i18n pl/en/de/uk, specy) — 2026-11-08

Zakres: niezacommitowane zmiany na gałęzi `fix/etl-watermark-and-agent-presence`. Ocena statyczna (nie uruchamiano npm/testów). Kontrakt z BE zweryfikowany z kodem: ramka `WebSocketEvent{eventType, tenantId, payload, timestamp}` → `payload{agentId,status,statusSince,reason}` (`reason` pomijany, gdy null; wartość `PRESENCE_TIMEOUT`) — front czyta właściwe pola (`payload.agentId/status/reason`), a `statusSince` jako ISO-8601. AGENT_STATUS_CHANGED dociera do agenta przez `sendToUser` → `/topic/user/{id}/events` (to, co front subskrybuje). Zachowanie po reconnect: `BREAK`/`AFTER_CONTACT` były i są w `ACTIVE_STATUSES` (poprzednio także zachowywane); zmienił się wyłącznie przypadek serwerowego `OFFLINE` (kiedyś auto-AVAILABLE, teraz serwer wygrywa) — zgodnie z decyzją właściciela.

### 🐛 Bugs / Critical Issues
- **[RESOLVED 2026-11-08 — okresowa resynchronizacja `GET /users/me` co 60 s (bez nakładania, z ochroną `statusSeq`, ciche błędy) + resync na wake-up; `heartbeatIncoming` bez zmian, bo BE (simple broker bez schedulera) nie wysyła heartbeatów] Połączenie „półotwarte” po stronie klienta: serwer ogłasza OFFLINE, a agent o tym nie wie i nie wraca do sieci.** `heartbeatIncoming: 0` i `PONG` w próżnię (patrz niżej) oznaczają, że klient nie ma żadnego sygnału życia serwera; `client.publish` na martwy socket „udaje się”. Gdy łącze zdechło bez `close` (zmiana sieci, uśpienie laptopa), po 90 s serwer przełącza agenta na OFFLINE, zdarzenie nie dociera, a `onConnect` (jedyny trigger resynchronizacji) nie wystąpi, dopóki przeglądarka sama nie wykryje zerwania TCP — agent wygląda w UI jako AVAILABLE, nie dostaje kontaktów i nie widzi komunikatu. Fix (jedno z): ustawić `heartbeatIncoming` (np. 20000) razem z heartbeatem brokera po stronie BE, albo dodać subskrypcję `/user/events` (PONG) i traktować brak PONG przez ~2 interwały jako zerwanie (`client.forceDisconnect()` → reconnect → resync), albo okresowo (co ping) wołać lekki `GET /users/me`. Bez tego scenariusz „komunikat + droga powrotu” działa tylko przy zerwaniu wykrytym przez przeglądarkę.

### ⚠️ Security Concerns
_None identified._ Ping nie niesie danych (`{}`), kanał uwierzytelniony JWT w CONNECT; nic wrażliwego w komunikacie ani logach.

### 🏗️ Architecture / Pattern Violations
- **[RESOLVED 2026-11-08 — dodatkowy ping (debounce 500 ms) na `visibilitychange`→visible, `online`, `focus` + resync statusu; Web Worker rozważony, nie wdrożony; ręczny test „karta w tle 10 min” nadal do wykonania w ticketcie] Timer pingu w karcie w tle (throttling) vs karencja 90 s — nieudowodnione.** `setInterval(30 s)` w głównym wątku: Chrome po ~5 min w tle włącza „intensive throttling” (budzenie raz na minutę, dla łańcuchów timerów), a przy zamrożeniu karty (Page Lifecycle/Memory Saver) timer staje całkowicie. Przy 60 s okresie zapas względem karencji to tylko 30 s — jedno opóźnione wybudzenie = agent z ważnym połączeniem (np. praca w innym oknie/aplikacji CRM obok) dostaje auto-OFFLINE. Wyjątek (rozmowa WebRTC/audio) chroni tylko podczas połączenia. Fix: wysyłać ping dodatkowo na `visibilitychange` (→ visible), `online` i `focus`; rozważyć timer w Web Workerze (nie podlega intensywnemu throttlingowi) albo wydłużyć karencję BE; w ticketcie dodać ręczny test „karta w tle 10 min, AVAILABLE” — nie jest ujęty w specach (vitest z fake timers nie odtworzy throttlingu).
- **[WONTFIX 2026-11-08 — detekcja martwego łącza zrealizowana przez GET /users/me, więc PONG po stronie FE niepotrzebny; decyzja o usunięciu PONG należy do BE-210] `PONG` jest wysyłany na `/user/{id}/events`, a front subskrybuje `/topic/user/{id}/events` — potwierdzone, brak wpływu na obecność** (serwer liczy ramkę `/app/ping`, nie odpowiedź klienta), ale PONG nie ma odbiorcy, więc nie można go wykorzystać do detekcji martwego łącza (patrz should-fix wyżej). Zdecydować: albo odbierać (dodać subskrypcję), albo zrezygnować z PONG po stronie BE (CR-BACKEND BE-210).

### 🔧 Improvements & Suggestions
- **[RESOLVED 2026-11-08 — fokus przechodzi na przełącznik statusu (`data-agent-status-trigger`) tylko po faktycznym zniknięciu sekcji; ogłoszenie skrócone do tytułu, bez duplikacji treści, jawnego aria-live nie dodano] A11y: fokus ginie po kliknięciu „Ustaw status Dostępny”.** Po sukcesie `autoOffline` → false, sekcja znika razem z fokusowanym przyciskiem, fokus spada na `body` (czytnik traci kontekst). Przenieść fokus na przełącznik statusu (lub nagłówek strony) po `resume()`; sam komunikat jest OK (osobny region `role="status"` zawsze w DOM, `sr-only`, tekst wstawiany dopiero przy pojawieniu się — dobry wzorzec). `role="status"` ma domyślne `aria-live="polite"` i `aria-atomic="true"`, więc jawny `aria-live` nie jest wymagany; dodanie `aria-live="polite"` jest nieszkodliwe i pomaga starszym kombinacjom AT/przeglądarka — opcjonalne. Przy okazji: tekst ogłoszenia (`announcement`) i widoczna sekcja powtarzają treść — przy nawigacji czytnikiem agent usłyszy to dwukrotnie; rozważyć krótszy tekst ogłoszenia (sam fakt + akcja).
- **[RESOLVED 2026-11-08 — `/users/me` nie zwraca powodu, więc nowy sygnał `autoOfflineCause`: `PRESENCE_TIMEOUT` (zdarzenie) vs `UNKNOWN` (resync) z łagodniejszym tekstem `bodyUnknown`; zdarzenie podnosi UNKNOWN do PRESENCE_TIMEOUT] Heurystyka `wasActive` przy resynchronizacji daje fałszywy komunikat „utracono połączenie”**, gdy OFFLINE ustawił ktoś inny (druga karta/urządzenie agenta, supervisor, wylogowanie w innej karcie) — front nie zna powodu, bo `/users/me` nie zwraca `reason`. Skutek kosmetyczny (nic nie psuje, droga powrotu poprawna). Jeśli ma być precyzyjnie, wystawić `lastStatusReason` w `UserResponse` albo pominąć komunikat przy resync bez zdarzenia.
- **[OPEN — DO DECYZJI WŁAŚCICIELA 2026-11-08; zachowanie loginu/reloadu celowo niezmienione] Ścieżka pierwszego ładowania (`fetchAndSyncStatus(false)`) nadal ustawia AVAILABLE, gdy serwer ma OFFLINE** — po auto-OFFLINE i odświeżeniu strony agent wraca do AVAILABLE bez komunikatu (reload = nowa sesja, spójne z logowaniem i z decyzją „bez powrotu po reconnect”), ale warto potwierdzić z właścicielem, że reload ma być traktowany jak świadome wejście. Dodatkowo pierwsze `onConnect` uruchamia drugi `GET /users/me` równolegle z początkowym (wcześniej istniejące zachowanie; sekwencjonowanie `statusSeq` chroni przed wyścigiem — zweryfikowane przypadki: PATCH przed/po GET, zdarzenie WS przed/po GET).
- **[RESOLVED 2026-11-08 — „zbyt długo” / „too long” / „zu lange” / „надто довгий час”, parytet kluczy pl/en/de/uk zachowany; klucz `announcement` usunięty, dodany `bodyUnknown`] Komunikat „dłużej niż minutę”** jest zahardkodowany w 4 językach, a próg po stronie BE to konfigurowalne 90 s (i 10 min dla BUSY bez rozmowy) — przy zmianie `agent.presence.grace-period-ms` tekst się zdezaktualizuje. Użyć sformułowania bez liczby („na zbyt długo”/„for too long”).
- **[RESOLVED 2026-11-08 — dodane testy onStompError, onWebSocketError, braku publish przy cichym zerwaniu oraz wake-up] `onStompError`/`onWebSocketError` zatrzymują ping, ale nie ma na to testów** (spec pokrywa `onConnect`, `onWebSocketClose`, `disconnect()` i podwójne `onConnect`) — dodać dwa krótkie przypadki; dodać też test „publish nie jest wołany, gdy `client.connected=false`” w trakcie interwału (ping po cichym zerwaniu).

### ✅ Positive Observations
- Timer pingu bez wycieków i bez duplikatów: `startPresencePing` zawsze najpierw `stopPresencePing`, zatrzymanie w każdej ścieżce (`onDisconnect`, `onStompError`, `onWebSocketError`, `onWebSocketClose`, `disconnect()`), natychmiastowy ping po połączeniu, i spec z fake timerami dowodzi: brak pingu przed połączeniem, jeden timer po reconnect, brak stackowania przy podwójnym `onConnect`, stop po `disconnect()`.
- Resynchronizacja po reconnect jest jawna i odporna na wyścigi dzięki `statusSeq` (stara odpowiedź GET odrzucana); `autoOffline` czyszczone przy wyjściu z OFFLINE, w `stopStatus()` i nie ustawiane przy świadomym OFFLINE (test „reconnect while already OFFLINE by choice”).
- `PresenceOfflineNoticeComponent`: standalone, `OnPush`, prefiks `cc-`, sygnały, `aria-disabled` zamiast `disabled` (fokus nie ucieka podczas zmiany), `aria-labelledby`, sensowna lokalizacja pod toolbarem; kontrakt `reason` jako wąski typ unii (`AgentStatusChangeReason`) i opcjonalne pole zgodne ze starym backendem.
- i18n: pełny parytet pl/en/de/uk, polskie znaki diakrytyczne zachowane, spójne klucze `agent.presenceOffline.*`; specy zależne od `AgentStatusService` zaktualizowane o `autoOffline` (dialog-escape, desktop, copy/landmarks/remount/tabs).

### Podsumowanie rozstrzygnięć
- **must-fix (OPEN):** brak.
- **should-fix (OPEN):** wykrywanie martwego łącza po stronie klienta (heartbeatIncoming/PONG/probe) — bez tego agent przy półotwartym sockecie nie widzi OFFLINE ani nie wraca; ping w karcie w tle (visibilitychange/online/focus, Worker, ręczny test 10 min w tle).
- **nit (OPEN):** PONG bez odbiorcy, fokus po `resume()` i powtórzenie komunikatów, fałszywy komunikat przy OFFLINE ustawionym gdzie indziej, auto-AVAILABLE przy reloadzie (do potwierdzenia), twardy próg „minuta” w tekście, brak testów ścieżek błędów pingu.

### Summary
**Rating: 4/5 ⭐** — **APPROVE WITH FIXES.** Implementacja jest czysta, zgodna z kontraktem BE i dobrze przetestowana na poziomie timera i serwisu statusu, ale sama obecność opiera się na timerze, który przeglądarka może spowolnić w karcie w tle, i klient nie ma jak wykryć martwego łącza, więc w tych dwóch scenariuszach agent dostaje OFFLINE bez wiedzy o tym.

---

## Review: FE-163 — uzgodnienie limitów kart z BE-156, lista nadmiaru z promocją i „Zwróć do kolejki”, obsługa 409 (BE-209) (`contact-tab.store.ts`, `agent-recovery.service.ts`, `incoming-call-alert.service.ts`, `contact-conflict.service.ts`, `disposition-save.service.ts`, `contact.service.ts`, `email-contact.component.ts`, `recovery-overflow-notice`, `agent-desktop`, i18n pl/en/de/uk, specy, `documentation/agent-desktop-tab-limits.md`) — 2026-11-08

Zakres: niezacommitowane zmiany na gałęzi `fix/etl-watermark-and-agent-presence`; zmiany FE-164 pominięte (zrecenzowane wcześniej). Sprawdzone też po stronie BE (tylko odczyt): `ContactServiceImpl.acceptContact/releaseContact/abandonContact`, `ContactRepository.countOpenAsyncContactsByAgents`, `DefaultRoutingEngine.filterAgentsUnderAsyncLimit`. Testów nie uruchamiano (zakaz npm/mvn); oceniam ich treść.

### 🐛 Bugs / Critical Issues
- **[MUST-FIX, RESOLVED 2026-11-08] `agent-recovery.service.ts` `apply()` (`this.overflow.set(next)`, ok. l. 495–505) kasuje wpisy zaparkowane na żywo w trakcie trwającego recovery.** Przed FE-163 lista nadmiaru była wyłącznie pochodną odpowiedzi recovery, więc nadpisanie całej listy było poprawne. Teraz `parkAssigned` (zdarzenie WS) dodaje wpisy lokalnie. Scenariusz: `recoverAfterReconnect()` startuje (ręczne „Sprawdź ponownie”, reconnect, odświeżenie po zamknięciu karty po 400 ms, `ContactConflictService`, polling co 20 s), w trakcie żądania przychodzi `CONTACT_ASSIGNED` bez miejsca → `parkAssigned` robi wpis i `accept` (kontakt jest już `ACTIVE` w BE). Odpowiedź, wygenerowana przed przydziałem, go nie zawiera, a przebieg jest `complete` → `overflow.set(parked)` usuwa wpis. Skutek: kontakt `ACTIVE` u agenta, bez karty i bez wiersza na liście (nie ma też wyjścia „Zwróć do kolejki”); wraca dopiero przy następnym udanym recovery. `closedSince` chroni tylko kontakty zamknięte lokalnie, nie dodane. Ten sam mechanizm: wiersz w trakcie zwrotu (`beginRelease`) — `apply` pomija go przez `noteAssignedDuringRelease` (nie trafia do `parked`), więc wiersz znika, a gdy `release` skończy się błędem 5xx, wiersz „zostaje na liście” tylko w komentarzu — w rzeczywistości już go nie ma (ścieżka `failed` nic nie przywraca). Poprawka: przy `complete` scalać — zachować lokalne wpisy dodane po starcie przebiegu (znacznik `parkSeq`/`closeMark` analogiczny do `closedSince`, albo „wpis młodszy niż start przebiegu przeżywa”), a wpisy w trakcie zwrotu zostawić. Dodać test: park w trakcie `await` żądania recovery (deferred HTTP), potem odpowiedź bez tego kontaktu → wiersz nadal jest.

### ⚠️ Security Concerns
- _None identified._ Brak nowych powierzchni; `accept`/`release` korzystają z istniejących endpointów, a BE weryfikuje własność (`acceptIfAssigned`, `releaseToQueue` z `agentId`).

### 🏗️ Architecture / Pattern Violations
- **[SHOULD-FIX, RESOLVED 2026-11-08] `agent-recovery.service.ts` konstruktor, efekt promocji: `returningIds` czytane w `untracked`, więc zmiana tego sygnału nie uruchamia efektu.** Wiersz w trakcie zwrotu jest pomijany w `promoteFromOverflow`; gdy `release` kończy się błędem 5xx (wiersz zostaje), a miejsce na karcie jest wolne, nic już nie wyzwala promocji — kontakt czeka na liście mimo wolnego slotu aż do następnej zmiany `tabs`/`overflow` albo odświeżenia. Poprawka: czytać `this.returningIds()` w części śledzonej efektu (obok `tabs()` i `overflow()`), albo po błędzie jawnie wywołać `promoteFromOverflow()`. Test: błąd release przy wolnym slocie → wiersz staje się kartą.
- **[SHOULD-FIX, RESOLVED 2026-11-08] Obsługa 409 obiecuje „odświeżyliśmy stan”, a `recoverAfterReconnect()` nie odświeża istniejących kart** (`contact-conflict.service.ts`, i18n `agent.contactConflict.disposition/abandon`). `apply()` dla kontaktu z istniejącą kartą robi tylko `refreshExisting` (ACW PHONE); karta kontaktu zamkniętego/przepiętego w BE zostaje, a kontakt, którego BE już nie zwraca, nie jest z niej usuwany („contact vanished” nie ma tu realizacji). Skutek: agent z kartą kontaktu, który w BE jest już cudzy lub terminalny, dostaje przy każdym zapisie dyspozycji ten sam 409 i ten sam komunikat, bez drogi wyjścia innej niż ręczne zamknięcie karty (a formularz dyspozycji ACW nie ma zamknięcia) — pętla 409, o którą pytał właściciel. Poprawka: po 409 pobrać stan (`active-contacts`), a dla otwartej karty, której kontakt nie jest już na liście agenta, pokazać „Kontakt nie jest już Twój — zamknij kartę” z akcją zamknięcia (z zachowaniem szkicu/notatek do skopiowania); minimum: usunąć twierdzenie „odświeżyliśmy” z tekstów, jeśli odświeżenie nic nie zmienia. Dodatkowo `recoverAfterReconnect()` dołącza do trwającego przebiegu (`inFlight`), który mógł wystartować przed konfliktem — odświeżenie bywa nieaktualne; rozważyć wymuszenie nowego przebiegu po zakończeniu bieżącego.
- **[SHOULD-FIX, RESOLVED 2026-11-08] Promocja z nadmiaru ufa lokalnej liście, bez rewalidacji, i gubi czas rozpoczęcia** (`promoteFromOverflow`). (a) Kontakt zaparkowany na żywo może w BE być już zamknięty/przepięty (klient rozłączył czat, nadzorca przepiął, timeout) — brak zdarzenia WS, które usuwałoby wpis z listy (zdarzenia dla kart też nie istnieje, ale karta kończy się dyspozycją/zamknięciem przez agenta); promocja otwiera martwą kartę, a `accept` jest wstrzymany przez strażnik `markAccepted`, więc 4xx nigdy nie wróci. Poprawka: przed promocją (albo równolegle) uruchomić `recoverAfterReconnect()` i promować tylko to, co BE nadal zwraca, albo traktować pierwszy błąd 4xx/404 z karty jak usunięcie. (b) `startedAt: new Date()` — zegar karty startuje w chwili promocji, a nie przydziału (recovery używa `assignedAt`); `OverflowContact` nie niesie `assignedAt`/`startedAt`. Dodać pole przy parkowaniu (`new Date()` z chwili przydziału) i użyć go w promocji.
- **[SHOULD-FIX, RESOLVED 2026-11-08] Rezerwa 1 z 4 miejsc dla PHONE** (`tabLimitReason`) — kierunek rozsądny (przychodzące połączenie nie jest wypierane przez karty async, a przy domyślnym limicie 3 na kolejkę agent z jedną kolejką nigdy nie trafia do nadmiaru), ale: (1) jest bezwarunkowa — agent z kolejkami wyłącznie EMAIL/CHAT traci czwartą kartę bez powodu, a jego nadmiar rośnie; (2) w tym kształcie `MAX_TOTAL_TABS` dla async to w praktyce 3, więc dokument i komentarz o „4 kartach” wprowadzają w błąd; (3) w dokumencie wiersz oznaczony „decyzja FE” bez znacznika „do potwierdzenia przez właściciela”, mimo że wykonawca sam wskazał to jako otwartą decyzję. Rekomendacja: warunkować rezerwę tym, czy agent ma uprawnienie/kolejkę telefoniczną (albo flagą), a do czasu decyzji dopisać w dokumencie i w tickecie „DO POTWIERDZENIA”.
- **[OPEN — do BE, nie blokuje; bez zmian po stronie FE 2026-11-08] Semantyka `accept` kontaktu bez karty.** Zweryfikowane: `acceptContact` przenosi ASSIGNED → ACTIVE warunkowym `acceptIfAssigned`, idempotentnie, a `countOpenAsyncContactsByAgents` liczy `ASSIGNED`+`ACTIVE`+`ON_HOLD` per kolejka, więc zaparkowany kontakt dalej zajmuje slot BE-156 — to jest zgodne z założeniem i potwierdza, że parkowanie bez `accept` nie ma sensu (monitor zwróciłby kontakt do kolejki po 3 próbach). Nieustalone w kodzie FE/BE przeczytanym w tym przeglądzie: czy `ACTIVE` uruchamia czas obsługi/pierwszej odpowiedzi/timeouty nieaktywności i widoczne obciążenie agenta u nadzorcy (agent „obsługuje” 6 kontaktów, widzi 3). Proponuję krótką notkę w dokumencie kontraktu i potwierdzenie z `backend-dev-expert`, czy metryki mają odróżniać „ACTIVE bez karty”. Ryzyko metryk jest zaakceptowaną konsekwencją decyzji właściciela.

### 🔧 Improvements & Suggestions (nit, OPEN)
- **[NIT, RESOLVED 2026-11-08] Fokus przy promocji i odświeżeniu listy** (`recovery-overflow-notice.component.ts`): efekt oddający fokus obsługuje tylko opróżnienie listy; gdy promocja lub odświeżenie usuwa wiersz z fokusowanym przyciskiem „Zwróć do kolejki”, a lista nie jest pusta, fokus spada na `<body>`. Spójnie z `returnToQueue()` przenieść fokus na sąsiedni wiersz albo „Sprawdź ponownie”.
- **[NIT, RESOLVED 2026-11-08] Etykieta fazy dla zaparkowanego kontaktu async** — `parkAssigned` wpisuje `phase: 'RINGING'`, co w liście czyta się „oczekuje na odebranie”, choć kontakt jest już przyjęty (ACTIVE). Wpisać `IN_PROGRESS` po udanym `accept`, albo osobną etykietę „czeka na miejsce”. Wiąże się z tym zachowanie promocji (gałąź `RINGING` ponawia `accept`, gdy poprzedni się nie udał — to zostawić).
- **[NIT, WONTFIX 2026-11-08] Komunikat poza pulpitem** — gdy agent jest na innej trasie, `parkedOverflow` odsyła do „listy nad kartami”, której nie widać, i nie ma banera z przejściem (jak dla kart). Dodać akcję „Przejdź do pulpitu” albo skrócić tekst.
- **[NIT, RESOLVED 2026-11-08] Lawina toastów** — przy serii przydziałów: jedno ostrzeżenie na zaparkowany kontakt + jedno `info` na promocję. Zagregować (jedno „X kontaktów czeka…”) albo ograniczyć do jednego aktywnego.
- **[NIT, RESOLVED 2026-11-08] `email-contact.component.ts` `cancelReply`** — przy 409/błędzie karta jest już zamknięta, a szkic odrzucony; odświeżenie może otworzyć kontakt ponownie bez szkicu. Rozważyć zamykanie karty dopiero po odpowiedzi albo komunikat uwzględniający utratę szkicu.
- **[NIT, RESOLVED 2026-11-08] `updateContact`** — brak wywołania we froncie (deklaracja wykonawcy zgodna ze stanem: `grep` potwierdza tylko `setDisposition`, `abandonContact`, `releaseContact`); dokument to odnotowuje, więc 409 dla `updateContact` należy uznać za „nie dotyczy”, a punkt zamknąć w tickecie jawnie.
- **[NIT, RESOLVED 2026-11-08] Dokument `documentation/agent-desktop-tab-limits.md`** — tabela zgodna z BE (statusy `ASSIGNED`/`ACTIVE`/`ON_HOLD`, per kolejka, SOCIAL wliczany), ale brakuje: (a) rozmiaru nadmiaru (do `liczba_kolejek × limit − 3` przy rezerwie) i uwagi, że autorytatywnym strażnikiem jest atomowe `assignIfQueued`, a filtr w `DefaultRoutingEngine` jest fail-open, więc przekroczenie limitu przez BE jest możliwe w wyścigu; (b) ostrzeżenia o trybach awarii (wpis zaparkowany a recovery — patrz must-fix); (c) kroku 5 „zapisana dyspozycja” — kontakty async nie mają ACW, to dotyczy tylko PHONE/zamknięcia karty.
- **[NIT, RESOLVED 2026-11-08] Dostępność listy** — `max-height: 7.5rem` z przewijaniem: przy wierszach z przyciskami nawigacja klawiaturą działa, ale wiersze bez przycisku (PHONE, nieobsługiwany kanał) nie dają fokusowalnego elementu w obszarze przewijanym; dodać `tabindex="0"` na liście, gdy pojawia się pasek przewijania, lub zostawić — niski priorytet.

### Rozstrzygnięcia poprawek (2026-11-08)
- **must-fix RESOLVED:** `apply()` przy pełnej odpowiedzi zachowuje wpisy zaparkowane po starcie żądania (`parkSeq`/`parkedAtSeq` vs znacznik z początku przebiegu) i wiersze w trakcie zwrotu (`returningIds`); 5xx przy release zostawia wiersz. Testy z odroczonym żądaniem (Subject) dla obu wyścigów.
- **should-fix 1 RESOLVED:** `returningIds()` czytane w śledzonej części efektu promocji; test: nieudany release przy wolnym slocie od razu daje kartę.
- **should-fix 2 RESOLVED:** 409 idzie przez `AgentRecoveryService.reconcileContact` (`GET /contacts/{id}`, nie dołącza do starszego przebiegu): kontakt cudzy/zamknięty/oddany do kolejki/404 zamyka kartę (tekst z formularza/szkicu do schowka), własny aktualizuje kartę (zakończona rozmowa → ACW), brak możliwości sprawdzenia nic nie zmienia. Teksty i18n (pl/en/de/uk) odpowiadają trzem wynikom (`gone`/`goneNotesCopied`/`stillYours`/`unverified`).
- **should-fix 3 RESOLVED:** promocja rewaliduje kontakt (martwy znika z jedną informacją na serię); `OverflowContact` ma `assignedAt` i `queueId`, karta po promocji używa czasu przydziału. Zdarzenie BE `CONTACT_ASSIGNED` jeszcze nie niesie `assignedAt`/`queueId` (pola opcjonalne w `ContactAssignedPayload`, fallback „teraz”): wpisy z recovery mają realny `assignedAt`.
- **should-fix 4 RESOLVED (decyzja właściciela 2026-11-08):** rezerwa 1 z 4 dla PHONE: TAK. Warunkowanie pominięte, bo front nie ma wiarygodnego sygnału zdolności telefonicznej (JWT i `/users/me` bez kolejek/kanałów); opisane w dokumencie jako możliwe zadanie BE+FE.
- **nity:** fokus (efekt śledzący znikający fokusowany wiersz), etykieta „przyjęty, czeka na miejsce”, agregacja toastów (okno 5 s i promocje per seria), `cancelReply` przy 409 zachowuje kartę i szkic, `updateContact` nie dotyczy (zamknięte), dokument uzupełniony (rozmiar nadmiaru, `assignIfQueued`, fail-open, tryby awarii, ACW tylko PHONE), lista z `tabindex="0"`. **WONTFIX:** komunikat poza pulpitem — lista jest tylko na pulpicie, baner z przejściem to osobny zakres (powiązane z FE-151); toasty są zagregowane.
- **OPEN do BE:** czy `ACTIVE` bez karty uruchamia czas obsługi/SLA/metryki supervisora i obciążenie widoczne dla nadzorcy.

### ✅ Positive Observations
- Czysta zmiana modelu: usunięte `MAX_ASYNC_TABS`/`asyncTabCount`/`MAX_ASYNC`/`limitMaxAsync`, SOCIAL liczony tak jak EMAIL/CHAT w jednej funkcji `tabLimitReason`; grep nie pokazuje martwych referencji.
- Semantyka `accept` przy parkowaniu jest poprawna i zgodna z BE: idempotentna (`markAccepted` jako strażnik, `parkAssigned` ponowione dostawy tylko ponawia nieudany accept), a promocja nie wysyła drugiego `accept`.
- Efekt promocji jest bezpieczny: `untracked` wokół zapisów, kończy się po jednej dodatkowej iteracji, brak pętli i brak kradzenia aktywnej karty (`openTab` dodaje nieaktywną); w `promoteFromOverflow` symulacja `counts.total++` zapobiega przekroczeniu pojemności w jednej pętli.
- `returnToQueue`: strażnik `generation` na zakończenie sesji, `beginRelease`/`endRelease` chroni przed ponownym przydziałem w trakcie zwrotu, 404/409 traktowane jako „już nie Twój”, `markContactClosed` zapobiega wskrzeszeniu przez spóźnioną odpowiedź recovery.
- i18n: 2837 kluczy w pl/en/de/uk, brak różnic w zestawach (sprawdzone skryptem), polskie znaki zachowane, klucze nowego przepływu przetłumaczone na wszystkie języki.
- Lista nadmiaru: `aria-disabled`/`aria-busy` zamiast `disabled` (fokus nie ucieka), pełna nazwa dostępna przycisku z nazwą kontaktu, sensowne przekazanie fokusu po zwrocie wiersza, `role="status"` pozostaje w DOM.
- 409: wspólny serwis, jeden komunikat (przez `SKIP_ERROR_TOAST`/`silent`, bez podwójnego toastu), formularz i szkic dyspozycji nietknięte; test w `disposition-save.service.spec.ts` obejmuje 409 i „inne błędy”.

### Testy — luki
- Brak testu wyścigu „park w trakcie trwającego recovery” (patrz must-fix) i „błąd release przy wolnym slocie” (patrz should-fix).
- Test „2 kolejki × 3” w `agent-recovery.service.spec.ts` dowodzi liczb (3 karty + 3 w nadmiarze, 6 `accept`, 0 `release`) przez ścieżkę recovery; ścieżka na żywo (CONTACT_ASSIGNED) jest pokryta w `contact-tab.store.spec.ts`/`incoming-call-alert.service.spec.ts` ogólnym przypadkiem, bez modelowania kolejek — to wystarczy jako dowód logiki FE, ale nazwa sugeruje więcej, niż test sprawdza.
- Brak testu, że PHONE w nadmiarze nie jest promowany ani zwalniany, oraz testu rezerwy PHONE z perspektywy `incoming-call-alert` (połączenie przychodzące przy 3 kartach async).
- Test 409 nie dowodzi, że odświeżenie cokolwiek zmienia dla istniejącej karty (patrz should-fix o pętli 409).

### Podsumowanie rozstrzygnięć
- **must-fix (OPEN):** 1 — recovery kasuje wpisy zaparkowane/zwracane w trakcie żądania.
- **should-fix (OPEN):** 4 — `returningIds` poza efektem promocji; 409 bez realnego odświeżenia karty (pętla 409); promocja bez rewalidacji i `startedAt`; rezerwa PHONE bezwarunkowa i niepotwierdzona.
- **nit (OPEN):** 8 (fokus, etykieta fazy, komunikat poza pulpitem, toasty, `cancelReply`, `updateContact`, dokument, przewijanie listy). Pytanie do BE o metryki `ACTIVE` bez karty (OPEN).

### Summary
**Rating: 3.5/5 ⭐** — **APPROVE WITH FIXES (po poprawce must-fix).** Kierunek jest właściwy i zgodny z decyzjami właściciela (backend jako źródło prawdy, `accept` przy parkowaniu poprawny względem BE-156, efekty Angulara bez pętli, pełny parytet i18n), ale lista nadmiaru stała się stanem lokalnym, który recovery nadal nadpisuje w całości, co przy współbieżnym przydziale gubi przyjęty kontakt, a obsługa 409 obiecuje odświeżenie, którego dla istniejących kart nie wykonuje.

---

## Review: FE-165 — wskaźnik żywotności ETL w panelu admin-metrics (`admin-metrics-page.component.{ts,html,scss,spec.ts}`, i18n pl/en/de/uk) — 2026-11-12

### Zakres i weryfikacja
- Przeczytano diff frontendu, ticket FE-165 oraz powiązane metody (`etlVisualStatus`, `formatRelativePast`, polling `timer(0, 30s)`). `prettier --check` dla zmienionych plików: zielony. Testów/lintu nie uruchamiano w tej recenzji.

### must-fix
_Brak._

### should-fix
1. **Testy nie dotykają szablonu.** Wszystkie nowe przypadki wołają metody komponentu; nic nie dowodzi, że w DOM: (a) ERROR ma pierwszeństwo przed stale, (b) ikona ma `aria-hidden`, (c) `title` jest ustawiony tylko dla ERROR z `errorMessage`, (d) wiersz `ok` nie renderuje `.etl-liveness`. Dodać 2–3 testy renderujące tabelę (ERROR z długim komunikatem, stale, ok).
2. **Brakujące przypadki brzegowe w testach**, choć implementacja je obsługuje i ticket/opis je obiecuje: data z przyszłości (nie oznaczana), dokładnie 5:00 (`>` czyli ok) i 5:01 (stale), `RUNNING` + stary `lastRunAt`, `IDLE` + stary `lastRunAt`, komunikat dokładnie 120 znaków (bez `…`) i z samymi białymi znakami. Zależność od `vi.useFakeTimers()` z `createFixture` jest niejawna — `vi.setSystemTime` zadziała tylko dzięki temu; dopisać komentarz albo jawne `vi.useFakeTimers()` w `beforeEach` zagnieżdżonego `describe`.
3. **Pełny `errorMessage` w `title` jest niedostępny dla klawiatury i czytników ekranu** (`title` na niefokusowalnym `<p>`; brak na dotyku). Skrócone 120 znaków jest widoczne, ale reszta tylko myszą. Opcje: (a) rozwijany `<details>`/przycisk "pokaż pełny komunikat", (b) fokusowalny element z `aria-describedby` wskazującym ukryty pełny tekst, (c) zostawić `title` i uznać 120 znaków za wystarczające (wtedy świadomie odnotować). Dodatkowo `title` jest ustawiany także gdy komunikat nie został skrócony — duplikuje treść (czytniki mogą czytać dwa razy); ustawiać tylko gdy `length > 120`.
4. **Stale obok zielonego "Gotowe" (otwarty punkt z opisu) — jest mylące.** Przy `status = DONE`, lag 0 i `lastRunAt` sprzed 5–30 min badge pokazuje zielone "Gotowe", a pod nim czerwone "Zadanie nie działa". Dwa sprzeczne sygnały w jednej komórce. Rekomendacja: przy `liveness === 'stale'` nie pokazywać zielonego stanu "done" — albo zmienić badge na `warning` (jak przy lagu) z tekstem żywotności pod spodem, albo zmienić sformułowanie na neutralne ("Brak uruchomienia od {{ago}}"). Co najmniej: ustalić z właścicielem i opisać decyzję w tickecie. Analogicznie przy ERROR badge już mówi "Błąd", a linia powtarza "Zadanie zakończone błędem" — redundancja; wystarczyłby sam komunikat błędu.
5. **Semantyka `lastRunAt` dla `RUNNING`.** Nie zweryfikowałem po stronie BE, czy `lastRunAt` jest ustawiane na starcie czy na końcu cyklu. Jeśli na końcu, długo trwający `RUNNING` (>5 min) będzie fałszywie "zastały". Potwierdzić z BE-212 (alert `JOB_STALE` stosuje ten sam warunek?) i ewentualnie nie flagować `RUNNING`.

### nit
1. **Odświeżanie "teraz":** `etlLiveness(row)` jest wywoływane w szablonie, ale komponent jest `OnPush`; przeliczenie następuje tylko przy zmianie sygnału `etlStatuses` (polling co 30 s, `set(data)` tworzy nowe tablice) lub zdarzeniu w komponencie. Opóźnienie flagi stale ≤ ~30 s — akceptowalne, zgodne z pollingiem. Przy błędzie pollingu dane i flaga zamarzają (to samo dotyczy reszty panelu). Czystsze rozwiązanie: `computed()` mapujące wiersze na view-model `{row, liveness, shortError}` zamiast trzech wywołań metod na wiersz przy każdym CD (tanie, ale konwencja projektu to signals/computed). Jeśli zostaje metoda, dopisać komentarz, że "teraz" odświeża się z pollingiem.
2. **Kolor:** stale i error używają tego samego `--danger-text`. Stale to raczej ostrzeżenie — rozważyć token ostrzegawczy (`--warning-text`, jeśli istnieje) dla odróżnienia; nośnikiem poza kolorem są ikona (wykrzyknik vs zegar) i tekst, więc WCAG 1.4.1 spełnione. Fallback `var(--text-2, var(--danger-text))` zbędny — `--text-2` jest zdefiniowany globalnie w obu motywach. Wszystkie kolory to tokeny — OK.
3. **Brak regionu live** dla zmiany stanu po pollingu (admin nie dostanie komunikatu czytnika o nowym błędzie ETL). Opcjonalnie `role="status"` na kontenerze listy — ale uwaga na hałas co 30 s; tylko przy zmianie stanu.
4. **Obcięcie `slice` po jednostkach UTF-16** może przeciąć parę zastępczą (emoji w komunikacie). Marginalne; `Array.from(msg)` jeśli zależy.
5. **Próg 5 min vs `formatRelativePast` (`Math.round`):** tuż po przekroczeniu progu tekst pokaże "5 min temu" — poprawne, ale mało informatywne; dla >24 h `formatRelativePast` używa na sztywno `'pl-PL'` (przedwcześnie istniejące, nie z tego ticketu) — dla de/en/uk format daty w polskim stylu.
6. **Zegar klienta (R2):** przesunięcie zegara >5 min oznaczy wszystkie tabele jako stale naraz. Komentarz w kodzie to uczciwie opisuje; docelowo osobny mały ticket BE: pole `stale`/`livenessThresholdMs`/`serverTime` w `EtlTableStatus` (usuwa też drift stałej FE, R1). `export type EtlLiveness` jest eksportowany bez konsumenta zewnętrznego — można zdjąć `export`.
7. **i18n:** pl/en/de/uk poprawne, diakrytyki zachowane, sformułowania neutralne rodzajowo (rzeczownik "zadanie"/"Job"/"Завдання"). Uwaga merytoryczna: "Zadanie nie działa" / "Job inaktiv" / "Завдання не виконується" sugerują twierdzenie o stanie, którego FE nie zna (wiemy tylko, że od >5 min nie było uruchomienia) — lepsze: "Brak uruchomienia zadania od …" / "Kein Joblauf seit …" / "Завдання не запускалося: …". Klucz `etlLivenessErrorTitle` dobrze osadza `message` w interpolacji (Transloco nie renderuje HTML w `title`). Sprawdzić, że istniejący test parytetu kluczy obejmuje 3 nowe klucze (ticket wymaga).

### Zgodność z kryteriami akceptacji
- ERROR pokazuje stan błędu + komunikat (obcięty, pełny w `title`): spełnione (z zastrzeżeniem a11y pkt should-fix 3).
- `lastRunAt` > 5 min → stale; świeża tabela bez `lastRunAt` / nieprawidłowa / przyszła data → nieoznaczona: spełnione (przyszła data bez testu).
- Brak regresji `lagMinutes` (null/0/>30): spełnione, test dodany (de facto test nieruszonej funkcji).
- Klucze i18n w 4 językach, prettier zielony: spełnione; `npm test` i `lint` nie uruchamiano w recenzji.

### ✅ Pozytywne
- Czysta separacja: lag (badge, bez zmian) vs żywotność (osobna linia), ERROR ma pierwszeństwo przed stale, brak flagowania tabel bez `lastRunAt`/z niepoprawną datą (odporność na `NaN`).
- Ikona `aria-hidden` + `focusable="false"`, informacja przenoszona tekstem; tylko tokeny kolorów; `overflow-wrap: anywhere` chroni układ przed długim komunikatem.
- Stała progu z komentarzem o powiązaniu z `etl.sync.liveness-threshold-ms` i świadome odnotowanie ryzyk R1/R2 w kodzie.
- `@let` + `@if` z nowej składni Angulara, standalone, OnPush zachowany.

### Summary
**Rating: 4/5 ⭐ — APPROVE (bez must-fix), z poprawkami should-fix.** Implementacja spełnia kryteria akceptacji i jest poprawna funkcjonalnie, ale testy nie obejmują szablonu ani przypadków brzegowych, pełny komunikat błędu jest niedostępny z klawiatury, a stale obok zielonego "Gotowe" wysyła sprzeczne sygnały.


## Review: FE-168 + FE-160 — 2026-11-12

Zakres: `admin-metrics-page.component.{ts,html,spec.ts}`, `admin-metrics.model.ts`, i18n pl/en/de/uk, nowy `core/i18n/i18n-key-parity.spec.ts`. Kontrakt zweryfikowany z `EtlTableStatus.java` (working tree). Uruchomiono (read-only): `ng test` dla obu specow (60/60 zielone), prettier i eslint zielone.

### Kontrakt FE <-> BE-223
- `stale: Boolean`, `lastActivityAt: Instant`, `livenessThresholdMs: Long` — model FE (`?: ... | null`) zgodny. `default-property-inclusion: non_null` => pole nieobecne == null; FE obsluguje (`!== true`, `??`). Instant jako ISO string tak samo jak istniejace `lastRunAt`.
- Wdrozenie FE przed BE: `stale` undefined => zawsze "ok", detekcja zastoju cicho znika (akceptowane w R1 ticketu, ale warto jedno zdanie w PR).

### must-fix
_Brak._

### should-fix
1. **AC1 FE-168 spelnione tylko czesciowo / literalnie.** Kryterium: "brak stalej progu i zegara klienta w komponencie". Stala progu usunieta, ale `Date.now()` zostaje w `etlLiveness()` do liczenia N min. To jest zgodne z zakresem pkt 1 ("tekst liczony z `lastActivityAt`"), ale liczba N pochodzi z zegara przegladarki, wiec przy skosie zegara >0 widac np. "Brak aktywnosci od 0 min" obok flagi stale=true (`Math.max(0, ...)` maskuje, nie rozwiazuje) albo N rozjechane z progiem serwera. Propozycja: gdy `minutes * 60000 < livenessThresholdMs` (czyli klient jest niespojny z serwerem) pokazac wariant `etlLivenessStaleUnknown`, a `livenessThresholdMs` wreszcie uzyc (dzis pole w modelu bez konsumenta). Alternatywnie dopisac do ticketu, ze zegar klienta do tekstu jest swiadomie dozwolony.
2. **Region aria-live: brak testow na scenariusze z review-checklisty.** Testy pokrywaja: pierwsze ladowanie (cisza), 1 tabela stale/ok/error, brak ponownego `set`. Brakuje: (a) 2+ tabel zmieniajacych stan w jednym pollingu (asercja na tresc zlaczona `'. '` i na przekazany `{ table }` — obecnie test widzi tylko klucz, bo TranslocoTestingModule zwraca klucz, wiec param `table` w ogole nie jest weryfikowany), (b) polling z bledem miedzy pollingami (brak ogloszenia, `previousLiveness` nie resetowane), (c) tabela znikajaca/pojawiajaca sie, (d) przejscie stale->error i error->ok. Spy na `signal.set` testuje implementacje, nie zachowanie — lepiej asercja na `textContent` przed/po.
3. **Zachowanie regionu przy wielu tabelach.** Ogloszenia sa lepione w jeden `aria-atomic` komunikat ("A: ... . B: ..."). Przy awarii ETL (wszystkie tabele stale naraz, realistyczny scenariusz — ten sam cykl) czytnik odczyta liste N zdan. Rozwazyc agregacje ("Synchronizacja nieaktywna dla N tabel") powyzej progu np. 3 tabel. Nie blokuje.
4. **Tabela pojawiajaca sie po pierwszym ladowaniu juz jako stale/error nie jest ogloszona** (`before === undefined` => continue). Swiadomy wybor (unika szumu), ale to realna luka: nowa tabela CDC z bledem od startu jest niema. Ogloszenie przy `before === undefined && liveness !== 'ok'` jest bezpieczne.

### nit
1. **Tekst ogloszenia zostaje w regionie bez konca.** Region nie jest czyszczony; dla czytnikow w trybie przegladania stary komunikat pozostaje w drzewie. Powtorzony identyczny tekst nie jest re-ogloszony (signal z ta sama wartoscia nie zmienia DOM) — w praktyce tu nie wystepuje, bo kolejne komunikaty tej samej tabeli sie naprzemiennie roznia (stale/ok), ale przy 2 tabelach A: stale->ok i B: ok->stale w roznych pollingach tez sie roznia. Bezpieczne; opcjonalnie wyczysc po ~10 s.
2. **`role="status"` + `aria-live="polite"` + `aria-atomic`** — redundantne (status ma implicit polite+atomic), nieszkodliwe; region jest renderowany poza `@if`, co jest poprawne (musi istniec przed zmiana tresci). `sr-only` istnieje globalnie w `styles.scss`.
3. **Wyciek pamieci / pamiec stanu:** brak. `previousLiveness` jest podmieniane w calosci (`current`) przy kazdym udanym pollingu, wiec usuniete tabele znikaja; po bledzie pollingu (`catchError -> EMPTY`) mapa zostaje z ostatniego sukcesu, wiec po powrocie moga byc ogloszone przejscia, ktore zaszly w czasie awarii — poprawne.
4. **`getActiveLang()`** zwraca `'pl'|'en'|'de'|'uk'` — poprawne znaczniki BCP-47, `toLocaleString` je przyjmuje (test `en` vs `de` to potwierdza). Reaktywnosc na zmiane jezyka: metoda jest wywolywana w szablonie, a pipe `transloco` w tym samym widoku oznacza OnPush jako dirty przy zmianie jezyka, wiec data przerenderuje sie razem z tekstami; brak testu na przelaczenie jezyka w DOM (test tylko mockuje `getActiveLang`). Nit: brak sledzenia sygnalu — gdyby szablon przestal uzywac pipe w tym widoku, data zostanie w starym jezyku.
5. **Odstepstwo tekstowe od ticketu:** ticket mowi "Brak uruchomienia od N min", wdrozono "Brak aktywnosci od N min" (slusznie — heartbeat, nie uruchomienie). Zaktualizowac opis ticketu / AC.
6. **Normalizacja plural-root:** sufiks regex `_(zero|one|two|few|many|other)$` — w repo 19 kluczy z sufiksem, wszystkie to prawdziwe formy mnogie; zero kolizji (zaden rdzen nie istnieje jednoczesnie jako zwykly klucz). Ryzyko przyszle: klucz nie-pluralny konczacy sie np. `_other` (`reason_other`) zostanie potraktowany jako plural i jego brak w jezyku zamaskuje inny `reason_one`; mala, ale warto dopisac w komentarzu. Slabsza strona: parytet na poziomie rdzenia nie wykryje braku `_few/_many` w pl/uk (dokladnie ten przypadek R1 ticketu FE-160 swiadomie akceptuje — rozwazyc osobna asercje "pl/uk maja `_few` i `_many` dla kazdego rdzenia z `_one`").
7. **Test parytetu:** `findMissingKeys` czysta i testowana negatywnie (4 przypadki, w tym plural i wyjatki) — dobrze. `ALLOWED_MISSING` pusta, parytet 2851/2851 potwierdzony. Drobne: `flattenKeys` — pusty obiekt `{}` nie daje liscia (klucz-kontener znika), a lisc `null` jest liczony; pusta tresc tlumaczenia (`""`) nie jest wykrywana (parytet kluczy, nie jakosci — poza zakresem). Tylko komplet 4 jezykow w `describe`; brak asercji, ze liczba jezykow == `availableLangs` z `app.config.ts`.
8. **i18n:** diakrytyki zachowane (pl: "aktywnosci"/"synchronizacja dziala ponownie" ok), tresci rodzajowo neutralne we wszystkich 4 jezykach (rzeczownik "Tabela/Tabelle/Таблиця", orzeczniki przy "synchronizacja"). de: "Synchronisierung inaktiv" / "läuft wieder" ok. uk: "знову працює" ok. Uwaga: ogloszenie czyta surowa nazwe tabeli (np. `contact`), ok dla admina.
9. **Statusy w TASKS-FRONTEND.md** FE-168 i FE-160 nadal ⬜ — do zamkniecia razem (zgodnie z dopiskiem w FE-160).

### Zgodnosc z kryteriami akceptacji
- FE-168 AC1 (tylko pola serwera, brak stalej/zegara): stala usunieta, decyzja stale/ok wylacznie z serwera — spelnione; zegar tylko do tekstu (patrz should-fix 1).
- AC2 zawieszony RUNNING wg serwera = stale: spelnione + test.
- AC3 ogloszenie zmiany w aria-live z testem DOM: spelnione (luki w scenariuszach — should-fix 2).
- AC4 `formatRelativePast` na jezyku aktywnym: spelnione + test.
- AC5 testy FE-165 zaktualizowane, test/lint/format zielone: spelnione (zweryfikowano dla zakresu).
- FE-160: test negatywny jest, rozjazdow brak, wyjatki jawnie (pusta lista), zielone — spelnione.

### Pozytywne
- Czysta funkcja `findMissingKeys` wyeksportowana i przetestowana negatywnie; globalny test zamiast per-komponent.
- Liveness jako czyste `computed()` bez efektow ubocznych; side-effect (ogloszenie) w subskrypcji pollingu, `takeUntilDestroyed`, pierwszy load bez ogloszenia (`previousLiveness === null`).
- Odpornosc na `undefined/null` z BE (kompatybilnosc wsteczna), `NaN` w dacie.

### Summary
**4/5 — APPROVE (brak must-fix).** Poprawna, zgodna z BE-223 i kryteriami implementacja; do dopracowania: testy scenariuszy aria-live (wiele tabel, param `table`, blad pollingu), spojnosc N min z zegarem klienta oraz ogloszenie nowej tabeli juz zastalej.

---

## Review: FE-169 + FE-170 — 2026-11-14

Zakres: `core/services/websocket.service.ts` (+spec), `agent-status.service.ts` (+spec), `ws-banner` (input `rejection`), `agent-desktop` (isOffline / wsRejection), `public/i18n/{pl,en,de,uk}.json`. Porownane z `StompDestinationAuthorizationInterceptor`, `WebSocketAuthInterceptor`, `JwtParser`.
Wyniki: `npm run lint` 0 bledow (10 warningow no-console, istniejace), `npm run format:check` OK, `npm test` 87 plikow / 1259 testow zielone.

### Must-fix
- **M1 `websocket.service.ts` (callbacki `onWebSocketClose`/`onStompError`/`onConnect` w `connect()`, ok. l.150-180)** Callbacki konfiguracji Client nie sa zwiazane z konkretnym klientem — czytaja `this.client`. `disconnect()` robi `deactivate()` i `client = null`; zamkniecie gniazda starego klienta przychodzi asynchronicznie i wywoluje `onWebSocketClose` (stompjs wola callback takze po `deactivate()`). Jesli w miedzyczasie `connect()` utworzyl NOWEGO klienta (wylogowanie → szybkie logowanie, zmiana roli, `agent-shell` destroy/init), stare zdarzenie: ustawia `DISCONNECTED` i `scheduleReconnect()` na NOWYM `this.client` → `deactivate()` zdrowego polaczenia + reconnect po backoffie (wczesniej skutek byl tylko kosmetyczny). Fix: w `connect()` zlap `const client = new Client(...)` i w kazdym callbacku `if (this.client !== client) return;` (albo generacja/epoka).
- **M2 `websocket.service.ts:connect()` + `scheduleReconnect()` (l.185, 262)** `connect()` nie wola `clearReconnectTimer()`. W oknie backoffu klient jest zdeaktywowany (`active=false`), wiec guard `if (this.client?.active) return` nie zadziala, a `supervisor-dashboard.component.ts:66` wola `connect()` dokladnie gdy stan == `DISCONNECTED` (czyli w backoffie). Powstaje nowy Client, stary timer (do 30 s) nadal trzyma `reconnectTimer !== null`, wiec `scheduleReconnect()` nowego klienta wraca na pierwszej linii — jesli nowy klient padnie w tym oknie, nie wroci nigdy (stan DISCONNECTED na stale). Fix: `clearReconnectTimer()` na poczatku `connect()` (+ test: drop → connect() → drop → oczekiwany activate).
- **M3 `features/supervisor/pages/users/user-list/user-list.component.ts:169` (+ `supervisor-dashboard.component.html:2`)** Nowe stany terminalne FORBIDDEN/SESSION_EXPIRED nie sa uwzglednione: polling fallback filtruje tylko `DISCONNECTED`/`ERROR`, wiec po terminalnym odrzuceniu supervisor nie ma ani WS, ani pollingu (dane stoja). Dashboard pokazuje generyczny „Disconnected” dla kazdego != CONNECTED i `connect()` odpala tylko dla `DISCONNECTED` (nie wznowi z FORBIDDEN). Fix: wspolny helper/computed `isDown`/`isTerminal` w serwisie, uzyc w obu miejscach; grep po wszystkich uzyciach `connectionState()` przy zmianie unii typu.

### Should-fix
- **S1 `websocket.service.ts:handleStompError` (TOKEN) → `this.auth.refresh()`** Omija single-flight z `TokenRefreshService`/`auth.interceptor`. Rownolegle 401 z HTTP i ERROR z WS = dwa `POST /auth/refresh` z tym samym refresh tokenem; przy rotacji drugi dostaje 401 → `auth.refresh()` robi `logout()` → agent wylogowany przez wyscig. Fix: wspolna metoda w `AuthService`/`TokenRefreshService` (shareReplay w trakcie lotu), z niej korzysta interceptor i WS.
- **S2 `handleStompError` (async refresh vs `disconnect()`/`connect()`)** Subskrypcja `refresh()` nie jest anulowana w `disconnect()`. Scenariusz: ERROR TOKEN → refresh w locie → logout/disconnect → login/connect (nowy Client) → stary refresh sie konczy: `next` sprawdza tylko `!this.client` (nowy klient jest non-null) → `scheduleReconnect(true)` zdeaktywuje i zrestartuje nowego klienta, a `error` → `halt('SESSION_EXPIRED')` ubije nowa sesje. Fix: trzymaj `Subscription`/epoke i anuluj w `disconnect()`/`connect()`; w `next`/`error` porownuj z epoka.
- **S3 `handleStompError` (OTHER) l.~254** Przejsciowy ERROR ustawia tylko `ERROR` i liczy na to, ze serwer zamknie sesje (potem `onWebSocketClose` → reconnect). Spring po ERROR nie gwarantuje zamkniecia gniazda; jesli zostanie otwarte, klient zostaje w `ERROR` bez timera (stompjs z `reconnectDelay:0` tez sie nie podniesie). Fix: w galezi OTHER wywolac `scheduleReconnect()` bezposrednio (idempotentne dzieki guardowi na timerze). Do potwierdzenia w przegladarce (AC5 nie wykonane — patrz nizej).
- **S4 backoff vs wake/online (`listenForWake`)** `online`/`visibilitychange` nie przyspieszaja reconnectu. Po powrocie sieci agent moze czekac do 30 s (wczesniej ≤1 s) — dla stanowiska kontaktowego to regresja czasu odzyskania. Fix: na `online` (i widocznosc) jesli jest timer backoffu — `clearReconnectTimer()`, `reconnectAttempt = 0`, natychmiastowe `scheduleReconnect(true)`.
- **S5 `handleStompError` (TOKEN), stan UI** W galezi TOKEN `halted=true` blokuje `onWebSocketClose`, wiec `connectionState` zostaje `CONNECTED`/`CONNECTING` na czas refreshu (przy wolnej sieci sekundy–timeout) mimo martwego polaczenia. Ustaw `DISCONNECTED` (lub `CONNECTING`) przed refreshem.
- **S6 `ws-banner.component.html:1` aria-live** `role="alert" aria-live="assertive"` + tresc przelaczana miedzy „Laczenie…”/„Utracono polaczenie” przy kazdym cyklu backoffu = czytnik ekranu przerywa agentowi co kilkanascie sekund (przy starym 1 s bylo gorzej, ale problem pozostaje). Fix: `role="status"`/polite dla stanow przejsciowych, `alert` tylko dla `rejection` (terminalne). Dodatkowo oba terminalne komunikaty sa bez akcji: dla SESSION_EXPIRED brak przycisku „Zaloguj ponownie” (w praktyce `auth.refresh()` robi `logout()`, wiec nawigacja nastapi — potwierdz), dla FORBIDDEN tylko tekst „odswiez strone”; ticket opisywal wymuszenie odswiezenia profilu `GET /users/me` zamiast ślepego reconnectu — niezrealizowane (przynajmniej przycisk „Sprobuj ponownie” → `ws.connect()` po refreshu profilu).
- **S7 Testy (`websocket.service.spec.ts`)** Poprawne: fake timers + `Math.random` = 0 (deterministyczny jitter), okno 60 s > 5 s, reset po `onConnect`, brak stackowania timerow, anulowanie w `disconnect()`. Luki: (a) `activate`/`deactivate` zamockowane — nigdy nie testujemy realnego stompjs (callback `onWebSocketClose` wywolywany przez wlasne `deactivate()`, `activate()` w stanie DEACTIVATING); (b) `refresh = of({})` emituje synchronicznie, wiec test TOKEN nie trafia w okno „refresh w locie” (close przychodzi przed/po resolve) — brak testow dla S2, M1, M2, S3; (c) brak testu terminalnego → `connect()` wznawia (stan i `halted`), brak testu AC3 (AGENT nie subskrybuje `/supervisor`; `registerTopic` robi to dopiero `SupervisorMetricsService` — warto test kontraktowy), (d) brak testow `ws-banner` dla `rejection` (spec nie ruszony) i `agent-desktop` (`isOffline`/`wsRejection`). Test `jitter` ma asercje 15000 dla attempt 5 z random=0 — OK.
- **S8 AC5 FE-169** „Weryfikacja w przegladarce na local-demo” (sztuczna zabroniona subskrypcja → jeden ERROR, brak petli) — brak sladu wykonania; wymagane zwlaszcza dla S3 i dla klasyfikacji po tekscie (patrz nizej).

### Klasyfikacja po tekscie `message` — analiza (pkt 1)
Rzeczywiste teksty backendu:
- `StompDestinationAuthorizationInterceptor.reject()` — JEDEN tekst „Brak uprawnień do wskazanej destynacji STOMP” dla wszystkich sciezek: SUBSCRIBE (no_principal, no_destination, foreign_user/tenant, insufficient_role, destination_not_allowed), SEND (no_principal, destination_not_allowed), default-deny komend (BEGIN/COMMIT/ABORT, server-only, brak komendy). Wszystkie → „uprawnie” → FORBIDDEN. Poprawne, takze dla SUPER_ADMIN bez tenanta (foreign_tenant). Ale `no_principal` (sesja bez zaufanego principala) to de facto blad sesji, nie roli — klient pokaze „brak uprawnien” zamiast prob odnowienia.
- `WebSocketAuthInterceptor` — „Brak tokenu uwierzytelniającego. …” oraz „Nieprawidłowy token JWT: …” (+ `JwtParser`: „Token JWT wygasł”, „Nieprawidłowy podpis tokenu JWT”, „Brak wymaganego claim '…' w tokenie JWT”) → wszystkie zawieraja „token” → TOKEN. OK. Dziura: `JwtParser.extractUuid*`: „Nieprawidłowy format UUID w claim '…'” bez „token” → OTHER → petla reconnectow ze zlym tokenem bez refreshu/zatrzymania (rzadkie, ale to ten sam brak kontraktu).
- Kruchosc: (1) zalezy od jezyka i brzmienia (zmiana tekstu/i18n backendu cicho psuje klienta — test FE trzyma kopie tekstu, wiec nie wykryje rozjazdu z BE); (2) kolejnosc sprawdzen: dowolny tekst jjwt doklejony w „Nieprawidłowy token JWT: <e.getMessage()>” zawierajacy „uprawnie” bylby FORBIDDEN; (3) „token” jako szeroki podciag moze zlapac przejsciowe bledy brokera/kanalu wspominajace token; (4) zalezy od tego, czy Spring faktycznie wystawia tekst naszego wyjatku w naglowku `message` — przy opakowaniu w `MessageDeliveryException` ("Failed to send message to ExecutorSubscribableChannel…") klasyfikacja zwroci OTHER i petla 1 req/s (teraz backoff) wroci; trzeba potwierdzic wywolaniem na zywym BE (S8). Przejsciowe bledy (broker/Redis/transient) zostaja OTHER → retry — to jest bezpieczny kierunek; ryzyko jest odwrotne (terminal tam, gdzie powinien byc retry) tylko przez pkt 2/3.
- **Follow-up BE (propozycja, np. BE-236):** stabilny kod w natywnym naglowku ERROR: `registry.setErrorHandler(new StompSubProtocolErrorHandler() {...})` z nadpisana `handleClientMessageProcessingError` — rozpakowac `MessageDeliveryException`, mapowac wlasne wyjatki (`StompRejectedException(code)`) na `accessor.setNativeHeader("code", …)`; kody: `WS_FORBIDDEN` (SUBSCRIBE/SEND/komenda), `WS_NO_SESSION` (no_principal), `WS_TOKEN_MISSING`, `WS_TOKEN_EXPIRED`, `WS_TOKEN_INVALID`, `WS_INTERNAL` (reszta/transient). `message` zostaje czytelny dla czlowieka. FE: `classifyStompError` czyta `headers['code']` jako zrodlo prawdy, podciagi tylko jako fallback na okres przejsciowy; osobny kod dla wygaslego tokenu pozwala od razu odswiezyc, a dla `WS_TOKEN_INVALID` nie ma sensu refreshowac. Dopisac test kontraktowy BE (kod w ramce) i FE (kody ↔ klasy).

### Pozostale uwagi
- **FE-170** — usuniecie `ws.publish('/app/agent/status')` + komentarza poprawne; grep nie znajduje innych publikacji na `/app/*` poza `/app/ping`; test „REST only” dobry. Mozna zamknac; potem BE moze usunac wyjatek legacy. Pozostal `ws` w `agent-status.service` — sprawdzic czy wstrzykniecie nadal potrzebne (subskrypcje zdarzen) — nit.
- **i18n** — klucze `wsForbidden`/`wsSessionExpired` w pl/en/de/uk, parytet OK, diakrytyki poprawne (uk: „Сесія закінчилась” — ok). Nit: pl „Utracono połączenie – próba reconnect” (istniejace) miesza jezyki.
- **Nit** `RECONNECT_*`/`computeReconnectDelay` wyeksportowane i gotowe do reuse przez FE-155 — dobrze; upewnic sie w FE-155, ze nie powstaje drugi timer. `reconnectAttempt++` zuzywane tez przy sciezce `immediate` — nieszkodliwe.
- **Nit** `halt()` robi `void this.client?.deactivate()` bez czyszczenia `this.client` — po terminalnym stanie `connect()` dziala tylko dzieki temu, ze `active=false`; warto jawny test.

### ✅ Pozytywne
- Czysta, czysto testowalna funkcja `computeReconnectDelay` (injectable `random`), equal jitter zgodny ze spec, pulap 30 s.
- Jeden timer + guard `reconnectTimer !== null` przeciw podwojnemu `onWebSocketClose`; sprawdzenie `this.client !== client || this.halted` w timerze.
- `beforeConnect` czyta swiezy token przy kazdej probie; jednorazowy refresh na outage (`tokenRefreshTried` resetowany po sukcesie) — brak petli refreshy.
- Bezpieczny kierunek klasyfikacji: nieznany ERROR = retry z backoffem; log tylko naglowka `message`, nie calej ramki (bez wyciekania body).
- Rozdzielenie typow stanow (transport vs terminal) + komentarz kontraktu; i18n w 4 jezykach.

### Summary
**3.5/5 — APPROVE WITH FIXES (3 must-fix).** Sam algorytm backoffu i klasyfikacja sa poprawne i dobrze przetestowane na poziomie jednostkowym, ale izolacja cyklu zycia klienta (callbacki niezwiazane z instancja, timer nieczyszczony w `connect()`, refresh poza single-flight) zostawia realne wyscigi, a nowe stany terminalne psuja polling fallback u supervisora.

---

## Re-review: FE-169 + FE-170 — 2026-11-14

Wyniki: `npm run lint` 0 bledow (10 warningow no-console, istniejace), `npm run format:check` OK, `npm test` 87 plikow / 1273 testy zielone (+14).

### Status punktow z poprzedniego review
| Punkt | Status | Uwagi |
|---|---|---|
| M1 callbacki niezwiazane z klientem | zamkniety | `if (this.client !== client) return;` w onConnect/onDisconnect/onStompError/onWebSocketError/onWebSocketClose; test „late close of a replaced client”. |
| M2 `connect()` nie czyscil timera | zamkniety | `clearReconnectTimer()` + `cancelRefresh()` na poczatku `connect()`; test. |
| M3 polling/dashboard a stany terminalne | zamkniety (uwaga N4) | `isDown`/`isTerminal` w serwisie, `user-list` uzywa `ws.isDown()`; dashboard ma tekst i role dla terminalnych. |
| S1 refresh single-flight | czesciowo (dziala, ale bez testow, N1/N2) | Interceptor (`auth.interceptor.ts:76`), guard i WS ida przez ten sam `authService.refresh()`. |
| S2 refresh vs disconnect/connect | zamkniety | `refreshSub` anulowany w `connect()`/`disconnect()`/przed nowym refreshem; test. Anulowanie subskrypcji nie przerywa HTTP (refCount:false) — poprawnie. |
| S3 OTHER polega na close | zamkniety | `scheduleReconnect()` wprost; test. |
| S4 wake podczas backoffu | zamkniety | tylko `online`/`visibilitychange` (nie `focus`), nie z `halted`/terminal, reset attempt; testy. Nit: kazdy powrot na karte w czasie awarii serwera zeruje backoff (akcja uzytkownika). |
| S5 stan podczas refreshu | zamkniety | `DISCONNECTED` przed refreshem; test. |
| S6 aria-live + akcje | zamkniety | role/aria-live zaleznie od `rejection`, przyciski retry/signIn, `retry`→`resumeAfterRejection()`, `signIn`→`logout()`. Nit: `min-height: 1.75rem` (28 px) to maly cel dotykowy. |
| S7 testy | czesciowo | Dodane: M1, M2, S2–S5, wake x3, resume z terminala, `isDown`, AC3, banner, agent-desktop. Nadal: realny stompjs zamockowany; BRAK testow single-flight w `auth.service.spec.ts`/`auth.interceptor.spec.ts` (bez zmian); brak testu `resumeAfterRejection`. |
| S8 AC5 przegladarka | otwarty | Brak sladu weryfikacji na local-demo (realny ERROR z BE). |
| klasyfikacja / BE-236 | czesciowo | „claim” → TOKEN zamyka dziure UUID; `TODO(BE-236)`. Ticket BE na naglowek `code` nadal do zalozenia. |

### Analiza S1 (`auth.service.ts:98-120`)
- Kolejnosc `tap → catchError → finalize → shareReplay({refCount:false})` jest poprawna. `logout()` leci raz na lot (catchError zrodla, przed multicastem). `finalize` zeruje `refreshInFlight$`, wiec kolejne `refresh()` tworzy swiezy request. Po bledzie shareReplay sie resetuje, ale pole jest juz wyczyszczone — nowi wolajacy nie dostaja starej referencji.
- Wyscig finalize vs nowy refresh: `finalize` biegnie po dostarczeniu `next/complete`, wiec handler `next` wolajacy `refresh()` synchronicznie w tym samym stosie dostalby jeszcze stary obserwabl. Handlery (retry HTTP, `scheduleReconnect`) sa asynchroniczne — brak realnego wplywu, ale warto zerowac pole w `tap`/`catchError`.
- **N1 (should-fix)** `refreshInFlight$` ustawiane przy WYWOLANIU, a request startuje przy pierwszej subskrypcji; `refreshToken` czytany przy wywolaniu. Wolajacy bez subskrypcji zostawia pole na stale i kolejne `refresh()` zwroci obserwabl ze STARYM tokenem. Dzis wszyscy subskrybuja od razu, wiec to ryzyko, nie aktywny blad. Fix: `defer(() => http.post(...))` z odczytem tokenu wewnatrz.
- **N2 (should-fix)** Brak testow: 2 rownolegle `refresh()` → 1 POST i 1 `handleTokens`; blad → 1 `logout()`; wywolanie po zakonczeniu → nowy POST; interceptor 401 + WS rownolegle. Istniejace testy `refresh()` (spec l.238–270) i interceptora przechodza — brak regresji.
- Interceptor nadal wola `authService.logout()` we wlasnym `catchError` obok logout z `refresh()` (podwojny logout, wzorzec sprzed zmiany; drugi no-op po wyczyszczeniu tokenow). Nit.

### `resumeAfterRejection()`
- Nie omija guardow `connect()`: po `halt()` klient nieaktywny → powstaje nowy; gdy aktywny → return. Wielokrotne klikniecie: kazde robi osobny `GET /users/me` (brak debounce/disabled), ale koncza sie jednym aktywnym klientem, a po pierwszym `connect()` stan = CONNECTING i baner znika. Brak petli.
- **N3 (should-fix, maly)** Galaz `error: () => this.connect()` nie sprawdza sesji: przy 401 interceptor robi `logout()`, a callback i tak otwiera WS (zamknie go dopiero `disconnect()` z niszczenia shella). Fix: laczyc w `error` tylko gdy `auth` ma sesje; przycisk disabled w trakcie GET. Brak testu `resumeAfterRejection`.

### Nowe uwagi
- **N4 (nit)** `supervisor-dashboard.component.html` uzywa kluczy `agent.desktop.wsForbidden/wsSessionExpired` (cross-feature); dashboard dla terminala nie ma akcji ponowienia, a KPI zalezne od WS nie maja pollingu — tylko komunikat.
- **N5 (nit)** „claim” to szeroki podciag; usunac razem z fallbackiem po BE-236.
- **N6 (nit)** `agent-desktop.component.ts`: `isOffline` duplikuje `ws.isDown()` (z wyjatkiem CONNECTING — komentarz „same rule” jest nieprecyzyjny); `onWsRetry` wstawiona miedzy pola.
- i18n `wsRetry`/`wsSignIn` w 4 jezykach, parytet OK.

### ✅ Pozytywne
- Closure-guard klienta i anulowanie refreshu to minimalne, czyste rozwiazanie wyscigow; kazdy ma test regresyjny.
- Reuse `refresh()` w jednym miejscu zamiast osobnego mechanizmu w WS.
- Polityka aria-live: polite dla przejsciowych, alert tylko dla wymagajacych akcji; test na atrybuty.

### Summary
**4.5/5 — APPROVE (brak must-fix).** M1–M3 i S2–S6 domkniete poprawnie i z testami; S1 dziala, ale single-flight nie ma wlasnych testow i ma lenisty-capture tokenu (N1/N2), a AC5 (realny ERROR z BE w przegladarce) pozostaje otwarty.

---

## Review FE-171 — 2026-11-19 (tura 80, zmiany niezacommitowane na `feature/epic33-ivr-plugins-ws-error-code`)

Zakres: `frontend/src/app/core/services/websocket.service.ts` + `.spec.ts` (klasyfikacja po `headers['code']`, fallback po `message` tylko bez `code`, usuniety podciag „claim", `Object.hasOwn`). Weryfikacja zgodnosci z BE-236 (`WsErrorCode`, `StompErrorCodeHandler`, interceptory) i petli w `handleStompError`. Testow nie uruchamiano.

### Must
- _Brak._

### Should
- **S1 (`websocket.service.ts:53`) — `WS_NO_SESSION` -> `'TOKEN'` jest niezgodne z tym, kiedy backend go wysyla.** Backend wysyla `WS_NO_SESSION` wylacznie z `StompDestinationAuthorizationInterceptor` przy `no_principal`, czyli gdy SUBSCRIBE/SEND przyjdzie w sesji WS bez udanego CONNECT (blad kolejnosci ramek / klient pisze przed `CONNECTED`). Token JWT NIE wygasl i nie jest zly — wygasniecie przy CONNECT daje `WS_TOKEN_EXPIRED`, a w trakcie sesji STOMP w ogole nie jest sprawdzane. Konsekwencje przy mapowaniu na TOKEN: (1) zbedny `POST /auth/refresh` (obraca refresh-token bez powodu), (2) przy powtorce `tokenRefreshTried` nie jest zerowany (tylko w `onConnect`), wiec drugi `WS_NO_SESSION` konczy sie `halt('SESSION_EXPIRED')` i baner „sesja wygasla / zaloguj sie" — mylacy komunikat dla bledu protokolu. Petli NIE ma (refresh jednorazowy do udanego `onConnect`, potem halt), wiec to nie blocker. Poprawka: `WS_NO_SESSION: 'OTHER'` (zwykly reconnect z backoffem — nowe CONNECT i tak uwierzytelnia sesje), ewentualnie osobny rodzaj bez refreshu; zaktualizowac JSDoc (l. 43) i test `maps WS_NO_SESSION to ...`. W dokumentacji BE dopisac, ze `WS_NO_SESSION` to nie sygnal do odswiezania tokenu (BE-236 N4).
- **S2 (`websocket.service.spec.ts`) — brak testu przeplywu przez `onStompError`.** Testy klasyfikatora sa dobre (tabela kodow, nieznany kod, `toString` vs `Object.hasOwn`, `code` ma pierwszenstwo przed `message`), ale nie ma testu, ze ramka z `code: WS_FORBIDDEN` faktycznie daje stan `FORBIDDEN` bez reconnectu, a `WS_TOKEN_EXPIRED` — jeden refresh, potem halt przy powtorce (petla: dwa kolejne bledy `TOKEN` bez `onConnect` pomiedzy). Dopisac 2 testy na serwisie z mockiem klienta (istniejacy blok `WebSocketService reconnect (FE-169)`).

### Nit
- **N1 (`websocket.service.ts:57-63`)** — `if (code)` odrzuca pusty string (przejdzie do fallbacku — OK), ale `code` z wielkosci liter/bialymi znakami (`' ws_forbidden'`) trafi do `OTHER`; backend zawsze wysyla dokladna nazwe enuma, wiec wystarczy. Dla jasnosci mozna dodac komentarz.
- **N2 (`websocket.service.ts:210`)** — `console.error('[WS] STOMP error:', frame.headers?.['message'] ?? frame)`: przy ramce z `code` warto logowac `code` (diagnostyka: `WS_INTERNAL` ma generyczny `message` „Wewnętrzny błąd przetwarzania ramki STOMP", wiec dzis w konsoli nic z niego nie wynika).
- **N3 (`websocket.service.ts:67-77`)** — fallback po `message` jest poprawnie zawezony (usuniety „claim", test: `"Nieprawidłowy format UUID w claim 'sub'"` -> `OTHER`, a z prefiksem „Nieprawidłowy token JWT:" -> `TOKEN`). Zdjecie fallbacku zalezy od wdrozenia BE-236 na wszystkich instancjach — zostawic `TODO(FE-171)` i dopisac date/warunek (np. „po wdrozeniu BE-236 na prod") w TASKS-FRONTEND.md zamiast niejawnego „okres przejsciowy".
- **N4 (`WsErrorKind`)** — nieznany przyszly kod terminalny (np. `WS_RATE_LIMITED`) bedzie traktowany jak `OTHER` -> nieskonczony reconnect z backoffem do 30 s; zgodne z kontraktem BE („nieznany = WS_INTERNAL"), ale warto miec metryke/log przy trafieniu w galaz „nieznany kod".

### Zgodnosc z kontraktem BE-236
- Nazwa naglowka `code` i 6 kodow (`WS_FORBIDDEN`, `WS_NO_SESSION`, `WS_TOKEN_MISSING`, `WS_TOKEN_EXPIRED`, `WS_TOKEN_INVALID`, `WS_INTERNAL`) zgodne 1:1 z `WsErrorCode`. `WS_FORBIDDEN` -> terminalny, `WS_TOKEN_*` -> jeden refresh, `WS_INTERNAL`/nieznany -> reconnect: poprawnie. Wyjatek: `WS_NO_SESSION` (S1).
- Zalozenie fallbacku „brak `code` = stary backend" nie zawsze zachodzi: BE-236 nie dodaje `code` do ramek ERROR przechodzacych przez `handleErrorMessageToClient` (BE-236 S2 w CR-BACKEND.md) — takie ramki pojda sciezka po `message`.

### Pozytywne
- `Object.hasOwn` zamiast `in`/indeksowania zamyka wyciek z prototypu (`toString`, `constructor`) — pokryte testem; `Readonly<Record<...>>` + domyslne `OTHER` = bezpieczne dla nieznanych kodow.
- Jasny podzial: klasyfikacja po `code` jest jedyna prawda, `message` nigdy jej nie nadpisuje (test `ignores the message text when a code is present` obejmuje 4 kombinacje).
- Brak petli: refresh jednorazowy (`tokenRefreshTried`), `halted` blokuje plain retry w trakcie refreshu, klient-guard w closure.

### Summary
**4/5 — APPROVE (brak must-fix).** Implementacja zgodna z kontraktem poza jednym mapowaniem (`WS_NO_SESSION` -> TOKEN jest semantycznie bledne: wywoluje zbedny refresh i mylacy baner „sesja wygasla", ale bez petli); do dorobienia test przeplywu przez `onStompError`.

## Re-review FE-171 — 2026-11-19 (tura 80, poprawki po pierwszej rundzie; zmiany niezacommitowane)

Zakres: `frontend/src/app/core/services/websocket.service.ts` + `.spec.ts`; weryfikacja punktow z wpisu „Review FE-171” powyzej i zgodnosci z poprawionym BE-236 (`WsErrorCode`, `StompErrorCodeHandler`). Bez ponownego uruchamiania testow (pelny verify zielony wg zlecenia, FE 1295 testow).

### Status punktow

| Punkt | Status | Uwagi |
|---|---|---|
| S1 `WS_NO_SESSION` -> `TOKEN` | **Naprawione** | Mapowanie `WS_NO_SESSION: 'OTHER'`, JSDoc (l. 43-46) opisuje powod (blad kolejnosci ramek, nie tokenu); test `WS_NO_SESSION is a plain reconnect without a token refresh` (brak refresh, 1 `activate`). Zgodne z BE (N4 w CR-BACKEND, doc: „NIE sygnal do odswiezania tokenu”). |
| S2 test przeplywu `onStompError` | **Naprawione** | 3 testy na serwisie z mockiem klienta: `WS_FORBIDDEN` (stan `FORBIDDEN`, brak reconnectu i refresh), dwa `WS_TOKEN_EXPIRED` bez `onConnect` (1 refresh, potem `SESSION_EXPIRED`, 1 `activate`), `WS_NO_SESSION` (reconnect bez refresh). Pokrywa petle, o ktora pytalem. |
| N1 wielkosc liter/spacje | **Naprawione** | Komentarz „Exact, case-sensitive match”. |
| N2 log `code` w `onStompError` | **Naprawione** | `console.error('[WS] STOMP error:', code ?? '(no code)', message ?? frame)`. Bez testu na log — nie wymagany. |
| N3 warunek zdjecia fallbacku | **Naprawione** | `TODO(FE-171)` z warunkiem (po wdrozeniu BE-236 na KAZDEJ instancji, nie data). Ticket w `TASKS-FRONTEND.md` nadal mowi „po okresie przejsciowym” — przy zamknieciu ujednolicic z komentarzem. |
| N4 nieznany kod | **Naprawione** | `warnedUnknownCodes` + `console.warn` raz na kod; test `warns once per unknown code`. |

### Nowe uwagi (po poprawkach)

**Must / Should** — brak.

**Nit**
- **N-1 (`websocket.service.ts` JSDoc `classifyByMessageText`, ostatnie zdanie)** — „frames from the backend's generic error path (handleErrorMessageToClient) may lack `code` even on a new backend and rely on this fallback” jest juz nieprawdziwe: BE-236 S2 zostal naprawiony i `handleErrorMessageToClient` dopisuje `WS_INTERNAL`. Usunac zdanie, zeby TODO o zdjeciu fallbacku nie sugerowalo, ze nowy backend moze wysylac ramki bez `code`.
- **N-2 (`websocket.service.ts`, `warnedUnknownCodes`)** — Set na poziomie modulu: zywotnosc = zywotnosc strony, wartosci pochodza z serwera (nie od uzytkownika), wiec praktycznie ograniczony; ale stan modulowy utrzymuje sie miedzy testami (dzisiejsze testy uzywaja unikalnych kodow `WS_WARN_ONCE`, wiec brak interferencji). Opcjonalnie ograniczyc rozmiar (np. max 20 wpisow) lub trzymac Set w serwisie.
- **N-3 (`websocket.service.spec.ts`)** — test `ignores the message text...` zawiera przypadek `WS_INTERNAL` + „Brak uprawnien”: dobry. Brakuje przypadku `code` pustego/`''` + `message` (powinno przejsc do fallbacku po tekscie) — drobna luka dla gałęzi `if (code)`.

### Zgodnosc z kontraktem BE-236
- 6 kodow zgodnych 1:1 z `WsErrorCode`; `WS_NO_SESSION` poprawnie jako `OTHER`. Ramki z `handleErrorMessageToClient` maja teraz `code` (`WS_INTERNAL` -> `OTHER`), wiec nie trafiaja juz niepotrzebnie w fallback po `message`.

### Pozytywne (nowe)
- Testy przeplywu sprawdzaja zachowanie obserwowalne (stan, liczba `activate`/`refresh`), nie implementacje; scenariusz „dwa wygasniecia bez `onConnect`” dowodzi braku petli refresh.
- Komentarz przy fallbacku zapisuje warunek wycofania (wdrozenie na kazdej instancji), a nie date.

### Summary
**4.5/5 — APPROVE (brak Must/Should).** S1 i S2 domkniete poprawnie, N1-N4 wdrozone; zostaja nity: nieaktualne zdanie o `handleErrorMessageToClient` w JSDoc (N-1) i drobna luka w tescie galezi pustego `code` (N-3).


---

## Review: FE-173 — Klient WS po BE-233 (refresh odporny na 5xx, SKIP_ERROR_TOAST, renewingSession) — 2026-11-26 (tura 82)

Zakres: `auth.service.ts`, `auth.interceptor.ts`, `websocket.service.ts`, `agent-desktop.component.ts`, i18n `auth.sessionEnded` (pl/en/de/uk), specy (w tym nowy `auth.service.refresh-policy.spec.ts`). Weryfikacja: `npm test` 89 plików / 1312 testów zielone, `npm run lint` 0 błędów (10 ostrzeżeń, wszystkie sprzed zmiany), prettier OK.

**Ocena: 3,5/5 — wymaga drobnych poprawek przed merge (W1, W2).** Rdzeń (polityka 401/403 vs transient, single-flight, loop guard 30 s) jest poprawny i dobrze przetestowany; główne luki to nasilenie wiszących żądań w interceptorze oraz nieobsłużone statusy 4xx po stronie WS.

### W — ważne

- **W1. `auth.interceptor.ts:81-89` + `token-refresh.service.ts` — wiszące żądania nasilone przez FE-173.** Przy nieudanym refresh interceptor robi `refreshTokenSubject.next(null)`, a kolejkowane żądania czekają na `filter(token !== null), take(1)` — nigdy nie dostają ani tokenu, ani błędu. Wcześniej `logout()` + nawigacja niszczyły komponenty i hung requesty znikały. Teraz przy 5xx/sieci/timeoucie (do ~35-40 s: 3 × 10 s + backoff) nie ma ani logoutu, ani nawigacji, więc komponenty zostają na ekranie z wiecznym spinnerem / zablokowanym `forkJoin`, a po końcu retry nic ich nie odblokowuje. Scenariusz: 3 równoległe GET-y dostają 401 po wygaśnięciu tokenu, refresh dostaje 503 → pierwszy request dostaje błąd, dwa pozostałe wiszą na zawsze. Poprawka: kolejka ma dostawać wynik, nie tylko token — np. osobny `Subject<{token?: string; error?: unknown}>` (nie wolno `BehaviorSubject.error()`, bo zabija singleton) i `switchMap(r => r.error ? throwError(() => r.error) : next(addToken(req, r.token)))`. Dodać test interceptora: refresh 503 → kolejkowane żądanie kończy się błędem.
- **W2. `websocket.service.ts:~412-419` — nieklasyfikowany błąd refresh (np. 400, 404, 429, `Error('No refresh token')`) → `halt('SESSION_EXPIRED')` BEZ logoutu i bez komunikatu.** Warunek `!isRefreshDenied && isRefreshTransient` pomija pozostałe statusy; komentarz mówi „refusal (AuthService already showed the notice and logged out)", co jest prawdą tylko dla 401/403. Scenariusz: rate limit 429 na `/auth/refresh` w burzy po masowym zamknięciu → klient pokazuje baner SESSION_EXPIRED, tokeny zostają w sessionStorage, brak komunikatu — stan niespójny (to dokładnie ten błąd, który FE-173 miał usunąć). Poprawka: 429 (i 408) traktować jako transient w `isRefreshTransient`; dla pozostałych 4xx zdecydować jawnie (logout z komunikatem albo zostawić z błędem) i napisać test. Poprawić komentarz.

### R — ryzyka

- **R1. Pętla przy przejściowym błędzie refresh (`websocket.service.ts:~400-410`).** Brak nieskończonej pętli bez opóźnienia (reconnectAttempt rośnie → backoff do 30 s, każdy refresh trwa do ~40 s), ale cykl „transient → ponownie uzbrojony refresh → reconnect ze starym, znanym jako wygasły tokenem → ERROR → refresh…" jest nieograniczony w czasie. Reconnect ze starym tokenem jest bezcelowy i generuje ERROR po stronie serwera przy każdej próbie. Lepiej: po przejściowym błędzie ponowić samo `refresh()` po backoffie, a reconnect robić dopiero po sukcesie; ewentualnie limit N cykli → `ERROR` z banerem. Dodatkowo `renewingSession=false` + `ERROR` pokazuje baner „offline" po ~35 s — to akceptowalne i zgodne z intencją.
- **R2. Stale `connectedAt` (`websocket.service.ts:~375`).** Pole nie jest zerowane przy zwykłym zamknięciu (`onWebSocketClose`/`onDisconnect`), tylko przy TOKEN ERROR. Połączenie żyje 1 s, zwykły drop, backoff 30 s, handshake odrzucony TOKEN → `Date.now() - connectedAt ≥ 30 s` → „stabilne", refresh przysługuje. Pętla nadal wymaga udanego `onConnect` w każdym cyklu, więc nie jest to tight loop, ale warunek nie mierzy tego, co deklaruje (czas życia połączenia). Poprawka: zerować `connectedAt` w `onWebSocketClose` po policzeniu czasu życia albo zapisywać `lastLifetimeMs`.
- **R3. `auth.guard.ts:22-25` — przejściowy błąd refresh przy odświeżeniu strony.** `catchError → createUrlTree(['/auth/login'])` bez czyszczenia tokenów (zgodne z polityką „nie wylogowuj"), bez komunikatu. Użytkownik na chwilowo niedostępnym backendzie ląduje na loginie z nienaruszoną sesją; po wejściu na chronioną trasę guard znów spróbuje refresh, więc stan jest spójny, ale mylący (brak informacji „serwer niedostępny"). Rozważyć komunikat/ retry zamiast cichego redirectu. Odmowa (401/403) w guardzie poprawnie: jeden toast + logout.
- **R4. Burza refreshów po masowym zamknięciu.** Jitter 0–3 s dotyczy tylko reconnectu; sam `POST /auth/refresh` leci natychmiast z każdego klienta w momencie ERROR. Przy deployu/dezaktywacji tenanta backend dostaje N równoległych refreshy naraz (dla dezaktywacji tenanta i tak 403). Rozważyć jitter przed refresh dla `WS_TOKEN_EXPIRED`. Kryterium „jitter potwierdzony testem" jest spełnione dla reconnectu, nie dla refresh.
- **R5. Brak `retry` dla żądań użytkownika po sukcesie refresh po stronie WS vs. interceptor** — ok; ale brak ograniczenia łącznego czasu: `refresh()` może blokować interceptor ~40 s (3 próby × 10 s + 1-2 s + 2-4 s). Skrócić timeout lub liczbę prób dla ścieżki interceptora albo pokazać użytkownikowi stan (powiązane z W1).

### N — nity

- **N1. `auth.service.ts` (`refresh()` catchError)** — `warning` + `logout()` przy 401 także wtedy, gdy użytkownik sam się wylogował, a opóźniona odpowiedź refresh przyszła po `logout()` (`tokenService.clearAll()` → kolejny refresh z `null` → 401 → toast „Sesja zakończona"). Scenariusz wąski (WS reconnect w trakcie klikania Wyloguj; `ws.disconnect()` w `ngOnDestroy` shella zwykle go ubija), ale tanie zabezpieczenie: nie pokazywać komunikatu, gdy `getRefreshToken()` jest już null / `currentPayload` null.
- **N2. Testy (`websocket.service.spec.ts`)** — brak testów: (a) `disconnect()` w trakcie `renewingSession`/oczekiwania na jitter (czy `renewingSession` i timer są czyszczone, refresh anulowany), (b) logout w trakcie backoffu, (c) `connect()` w trakcie refresh. Kod to obsługuje (`cancelRefresh`, `clearReconnectTimer`), ale kryterium „bez pętli/wyścigów" nie jest tym pokryte.
- **N3. `agent-desktop.component.spec.ts`** — zmiana to jedna linia (mock `renewingSession`); brak testu, że baner jest ukryty przy `renewingSession()=true` i widoczny przy `false`. Kryterium 3 („bez banera") ma pokrycie tylko na poziomie flagi serwisu.
- **N4. Brak testu interceptora** potwierdzającego, że po odmowie refresh jest dokładnie jedno `logout()` i jeden toast (podwójne wylogowanie usunięto, ale bez testu regresji). Kod jest poprawny: `logout()` raz w `refresh()`, interceptor tylko propaguje błąd; 401 jest pomijany przez error-handler, 403 z refresh ma `SKIP_ERROR_TOAST`.
- **N5. Test timeoutu (`auth.service.refresh-policy.spec.ts`, „a hung request")** — kończy się na `mock.match(...).length === 1` po pierwszym retry, nie sprawdza stanu końcowego (trzy timeouty → błąd transient, brak logoutu). Test „5xx exhausted" tego częściowo broni, ale dla timeoutu brak.
- **N6. `error-handler.interceptor.spec.ts`** — nowy test ręcznie ustawia `SKIP_ERROR_TOAST`; faktyczne ustawienie kontekstu na `/auth/refresh` weryfikuje dopiero `refresh-policy.spec` (OK, ale komentarz w teście by to wskazał).
- **N7. `auth.service.ts` `isRefreshTransient`** — `err.name === 'TimeoutError'`: rxjs `TimeoutError` ma to pole, OK; użyć `instanceof TimeoutError` z rxjs jest czytelniej.
- **N8. Komunikat `auth.sessionEnded`** — poziom `warning`, spójne we wszystkich 4 językach (diakrytyki PL poprawne). Brak rozróżnienia przyczyn (dezaktywacja vs. limit 12 h); do FE-172/BE-249.

### Odpowiedzi na pytania zlecenia

1. **Pętla refresh → reconnect → ERROR → refresh:** po udanym refresh zabezpiecza ją loop guard (zamknięcie < 30 s od `onConnect`, lub odrzucenie handshake'u, → `SESSION_EXPIRED`; potwierdza test). Ścieżka przejściowego błędu uzbraja refresh ponownie, więc jest długim, ale ograniczonym tempem (backoff ≤ 30 s + czas refresh) cyklem — patrz R1.
2. **401/403 → jeden komunikat + jeden logout:** tak dla interceptora, WS i guarda (single-flight + `catchError` raz w strumieniu współdzielonym; interceptor nie woła już `logout()`). Wyjątek braku komunikatu: W2 (inne 4xx) i N1.
3. **Wyścigi:** równoległe refreshe — jedno POST (shareReplay, test single-flight istnieje i przechodzi); `disconnect()` w trakcie jittera/backoffu — czyści timer i subskrypcję, `renewingSession=false`, guard `this.client !== client`; logout w backoffie — shell niszczy komponent → `disconnect()`. Poprawne, ale nieprzetestowane (N2).
4. **Wiszące żądania w interceptorze:** problem się nasilił — W1.
5. **AuthGuard przy błędzie przejściowym:** redirect na login bez czyszczenia tokenów, spójny, ale cichy (R3).
6. **Jakość testów:** fałszywy zegar używany poprawnie (`advanceTimersByTimeAsync`, `Math.random` zamockowany, jitter potwierdzony granicami −1/+1 ms); pokrycie kryteriów dobre dla auth/WS, luki w interceptorze i banerze (N2-N5).

### Pozytywy

- Czysta klasyfikacja błędów wyeksportowana (`isRefreshDenied`/`isRefreshTransient`) i użyta zarówno w serwisie, jak i WS — jedno źródło prawdy.
- `timeout` przed `retry` (limit na próbę), backoff wykładniczy z jitterem, 401/403 nieretryowane (test).
- Lazy `Injector.get(TranslocoService)` — bez zbędnego zależności przy budowie.
- Loop guard mierzony czasem życia połączenia, z testami dla obu stron granicy; `renewingSession` zerowane we wszystkich ścieżkach wyjścia (connect/disconnect/halt/onConnect/transient).
- `SKIP_ERROR_TOAST` na `/auth/refresh` i test, że komunikat jest jeden.

### Rekomendacja

**Wymaga poprawek przed merge:** W1 (wiszące żądania — realna regresja UX wprowadzona przez brak logoutu) i W2 (nieklasyfikowane 4xx/429 → niespójny stan). R1-R4 do decyzji / osobnych ticketów (R1 można zamknąć razem z W2). Pozostałe N-y opcjonalne. Kryterium „weryfikacja w przeglądarce" (ostatni punkt akceptacji) pozostaje otwarte do wdrożenia BE.


---

## Re-review: FE-173 — poprawki po review (W1, W2, N1, R1-R4, N2-N5) — 2026-11-26 (tura 82)

Weryfikacja: `npm test` 90 plików / 1328 testów zielone, lint 0 błędów (10 ostrzeżeń sprzed zmiany), format OK (wg zgłoszenia i ponownego uruchomienia testów/lintu).

**Ocena: 4,5/5 — gotowe do merge** (bez blockerów; zostają uwagi niskiego priorytetu, z czego jedna istniejąca wcześniej luka interceptora warta osobnego ticketu).

### Weryfikacja poprawek

- **W1 — zamknięte.** `refreshOutcome$` (zwykły `Subject`, błąd jako wartość) działa poprawnie. Pytanie o wyścig subskrypcji: nie ma go, bo kolejkowane żądanie subskrybuje się w `handle401` synchronicznie, gdy `isRefreshing === true`; `isRefreshing = false` i `outcome$.next(...)` są w jednym synchronicznym bloku, więc 401 który dotrze po zakończeniu rundy startuje nową rundę, a nie czeka na emisję, której już nie będzie. Test `refresh-failure.spec` (3 żądania, stałe 503, `mock.verify()`) i test 403 (jeden `logout()`, jeden toast) pokrywają regresję.
- **W2 — zamknięte.** `isRefreshTransient` (0/408/429/5xx/`TimeoutError`) i `isRefreshDenied` (reszta 4xx + `NoRefreshTokenError`) są rozłączne i kompletne; brak „szarej strefy" z poprzedniego review. `NoRefreshTokenError` w `defer` poprawnie zastępuje wcześniejszy bail-out w interceptorze (teraz z komunikatem — zmiana UX na plus).
- **N1 — zamknięte dla ścieżki błędu** (`sessionGeneration` w `catchError`). Patrz N-A poniżej dla ścieżki sukcesu.
- **R1/R4 — zamknięte.** `renewSession(attempt)`: jitter przed refresh, reconnect dopiero po sukcesie, limit 5. Licznik `attempt` jest parametrem rekurencji, więc resetuje się z definicji przy każdym nowym TOKEN ERROR (`renewSession(0)`); po sukcesie reconnect (`scheduleReconnect(0)`), a ponowne uzbrojenie wymaga połączenia żyjącego ≥ 30 s (`noteConnectionEnded`). Wyczerpanie limitu → `SESSION_EXPIRED` z zachowanymi tokenami (zgodnie z deklaracją).
- **R2 — zamknięte.** `noteConnectionEnded()` wołane w `onDisconnect`, `onWebSocketError`, `onWebSocketClose` i TOKEN ERROR; `connectedAt` zerowane przy każdym końcu połączenia.
- **R3 — zaakceptowane** (komentarz; cichy redirect bez zmiany).
- **Nowe wyścigi w `renewSession`:** nie znalazłem. `renewTimer` i `refreshSub` są czyszczone w `cancelRefresh()` (wołane z `connect()`, `disconnect()` i na początku TOKEN), podczas oczekiwania `halted = true`, więc zamknięcie gniazda nie planuje zwykłego reconnectu; `halt()` nie czyści `renewTimer`, ale wejście do niego w trakcie renewal jest nieosiągalne (FORBIDDEN wymaga żywego połączenia, a drugi TOKEN przy `tokenRefreshTried` nie następuje bez połączenia).

### Pozostałe uwagi

- **R-A (istniejące wcześniej, nie wprowadzone przez FE-173; osobny ticket).** `auth.interceptor.ts` `handle401`: jeśli żądanie-inicjator zostanie anulowane (zmiana trasy, `switchMap` w komponencie) w trakcie refresh, jego potok nie dojdzie do `switchMap/catchError`, więc `isRefreshing` zostaje `true` na zawsze, a wszystkie kolejne 401 czekają w kolejce bez końca (refresh sam dochodzi do końca dzięki `shareReplay`, ale nikt nie zwalnia flagi i `outcome$` nie emituje). Poprawka: `finalize(() => refreshState.isRefreshing = false)` plus emisja wyniku niezależna od subskrypcji inicjatora (np. subskrypcja `authService.refresh()` w osobnym `.subscribe` zasilającym `outcome$`, a inicjator dołącza do `outcome$` jak pozostałe). Przy braku logoutu po 5xx ryzyko jest teraz bardziej widoczne niż wcześniej.
- **N-A.** `auth.service.ts` `tap(tokens => handleTokens)`: `sessionGeneration` chroni tylko ścieżkę błędu. Jeśli użytkownik wyloguje się w trakcie refresh, a odpowiedź 200 przyjdzie później, `handleTokens` zapisze tokeny i payload ponownie po wylogowaniu (użytkownik znów „zalogowany" na stronie logowania). Poprawka: w `tap` sprawdzić `generation === this.sessionGeneration`, inaczej odrzucić (`throwError`/ignorować). Wąski wyścig, ale tania poprawka.
- **N-B.** Komentarz w `refresh()` (JSDoc) ma jedną zbyt długą linię (formatowanie przeszło, ale czytelność): „…WITHOUT a logout: a short outage…" — złamać wiersz.
- **N-C.** Najgorszy czas odnowienia po przejściowych błędach to ok. 5 × (3 próby × 10 s + backoffy) plus backoffy WS, czyli kilka minut do `SESSION_EXPIRED`; w tym czasie baner „offline" jest widoczny (poprawnie). Warto udokumentować w tickecie jako świadomy kompromis.
- **R-B.** `AuthGuard` (R3) nadal bez komunikatu przy przejściowym błędzie — decyzja zespołu, nie blokuje.

### Rekomendacja

**Gotowe do merge.** R-A i N-A rekomenduję założyć jako osobne drobne tickety (R-A średni priorytet — dotyczy każdej awarii refresh, nie tylko FE-173). Otwarte pozostaje kryterium weryfikacji w przeglądarce po wdrożeniu BE.


### Re-review 2: FE-173 — N-A, R-A, N-B — 2026-11-26 (tura 82)

Weryfikacja: `npm test` 90 plików / 1330 testów zielone, lint 0 błędów.

**Ocena: 5/5 (zakres tej tury) — gotowe do merge.** Brak W; dwa nity.

- **N-A — zamknięte.** `mergeMap` w `auth.service.ts` odrzuca późne 200 po `logout()` (`generation !== sessionGeneration` → `SessionEndedError`), tokeny nie są zapisywane. `SessionEndedError` nie jest ani `isRefreshTransient`, ani `isRefreshDenied`, więc nie daje komunikatu ani drugiego `logout()`. Obsługa wywołujących: WS → `halt('SESSION_EXPIRED')` (poprawnie, sesja i tak skończona); guard → `catchError` → redirect na login; interceptor → żądanie kończy się tym błędem (nie wisi).
- **R-A — zamknięte.** Refresh na własnej subskrypcji `take(1)`; `isRefreshing` zawsze zwalniane w `next`/`error`, niezależnie od anulowania inicjatora. Inicjator dołącza do `outcome$` jak reszta.
  - Wycieki: brak. Subskrypcja refresh kończy się sama (timeout 10 s × 3 próby + backoff, max ok. 40 s), więc przy logoutcie/zamknięciu aplikacji nie zostaje nic wiszącego. `ReplaySubject` jest tworzony na rundę, nigdy niekończony, ale każdy waiter używa `take(1)`, więc po emisji nie ma subskrybentów, a stary subject zbiera GC po wymianie referencji w `refreshState`.
  - Brak wyścigu przy synchronicznym błędzie (`NoRefreshTokenError`): `outcome$` jest przypisany do `refreshState` przed `subscribe`, a `ReplaySubject(1)` odtwarza wynik waiterowi subskrybującemu po emisji.

### Nity
- **N-1.** `SessionEndedError` trafia jako zwykły `Error` do wywołującego żądania HTTP z interceptora; komponenty z generycznym `catchError → toast` mogą pokazać „nieznany błąd" tuż po wylogowaniu. Wąski przypadek (logout w trakcie refresh), do rozważenia: w interceptorze potraktować go jak anulowanie (`EMPTY`).
- **N-2.** `refreshTokenSubject` (`BehaviorSubject`) jest już tylko zapisywany, nikt go nie czyta w kodzie produkcyjnym (grep) — martwy stan; usunąć przy okazji (sprawdzić specy).
- **R-1 (niski).** Logout → szybki ponowny login, gdy stary refresh jeszcze leci: `refreshInFlight$` ma `generation` starej sesji, a nowe `refresh()` dołączy do tego strumienia i dostanie `SessionEndedError`. Wymaga logout+login w ≤ 40 s z jednoczesnym 401; można zerować `refreshInFlight$` w `logout()`.

### Rekomendacja
**Gotowe do merge.** N-1/N-2/R-1 opcjonalne, bez blokady.

---

## Review: logout bez toastu (FE-173 follow-up) — 2026-11-28

Zakres (tylko nowy fragment): `core/services/auth.service.ts` (`logout()` → `POST /auth/logout` z `SKIP_ERROR_TOAST`), `core/interceptors/auth.interceptor.refresh-failure.spec.ts` (testy „revoked access token” i `it.each([401,403,0,500])`). Nie uruchamiano npm test (równoległy /verify).

### 🐛 Bugs / Critical Issues
_None identified._ Pętla refresh/logout przy 401 z `/auth/logout` jest wykluczona: `isAuthEndpoint()` (auth.interceptor.ts:56-62) pomija `/auth/logout` zanim zadziała `catchError` → 401 nie wywołuje `handle401`, więc nie ma refreshu ani rekurencyjnego `logout()`; dodatkowo `logout()` wywołuje `.pipe(catchError(() => []))`, co połyka błąd. Spec to potwierdza (`mock.verify()` bez drugiego `/auth/refresh`).

### ⚠️ Security Concerns
_None identified._ Token nadal wysyłany ręcznie w nagłówku (interceptor go nie dołącza), a po stronie BE unieważniony token daje teraz 401 zamiast 403, więc `error-handler.interceptor` (401 → bez toastu, l. 44-47) i tak by nie pokazał toastu; `SKIP_ERROR_TOAST` chroni głównie przed 403/0/5xx.

### 🏗️ Architecture / Pattern Violations
_None identified._

### 🔧 Improvements & Suggestions
- **[auth.service.ts:~250-258]** (N) Komentarz „401/403/0/5xx … już unieważniony” jest nieco nieaktualny po poprawce BE (unieważniony → 401). Można doprecyzować: „401 po unieważnieniu; 403 tylko dla starszych BE; 0/5xx — sieć”.
- **[auth.service.ts logout()]** (N) Ręczne `Authorization` + wyjątek w `isAuthEndpoint` to ukryte sprzężenie; krótki komentarz w `isAuthEndpoint` („logout dołącza token sam”) zapobiegnie przyszłemu „uproszczeniu”.
- **[auth.interceptor.refresh-failure.spec.ts:126-145]** (N) Test „revoked access token” łączy kilka asercji (1 notice, 1 logout, brak error-toastu, brak drugiego refreshu); rozważ rozbicie, żeby awaria wskazywała dokładną przyczynę. Etykiety „W1/N4/R-A/N-1” bez kontekstu będą niezrozumiałe poza tą turą — użyj opisowych nazw.
- **[auth.interceptor.refresh-failure.spec.ts:147-162]** (N) `it.each` dla 401/403/0/500 jest dobry; brak przypadku 429/408 (trywialny, ale spójny z `isRefreshTransient`) — opcjonalnie.
- **[error-handler.interceptor.ts:44-52]** (R, poza zakresem, informacyjnie) Po poprawce BE każdy 403 oznacza już realny brak uprawnień — warto, żeby toast „errorForbidden” nie był maskowany; obecnie działa poprawnie.

### ✅ Positive Observations
- `SKIP_ERROR_TOAST` zastosowany spójnie z `refresh()` (ten sam mechanizm `HttpContext`), brak nowego kanału flag.
- Test ustawia realistyczny stos (`authInterceptor` + `errorHandlerInterceptor` + prawdziwy `AuthService`), dzięki czemu sprawdza efekt użytkownika (brak toastu, jedno powiadomienie `sessionEnded`, jeden logout), a nie szczegół implementacji; `mock.verify()` wyłapuje zbłąkane żądania.
- Logout lokalny jest niezależny od wyniku best-effort POST (zachowana semantyka), a `sessionGeneration`/zwolnienie slotu refreshu zapobiegają wskrzeszeniu sesji.

### Summary
⭐⭐⭐⭐½ (4,5/5) — Mała, poprawna zmiana z solidnym testem na realnym stosie interceptorów; brak uwag wymaganych (W) i rekomendowanych (R) dotyczących tej poprawki, tylko nity (komentarz o 403, nazewnictwo testów, sprzężenie z `isAuthEndpoint`).

---

## Review fix/plugin-jar-checksum-verify (FE) — 2026-11-28

Zakres: `plugin-admin.service.ts`, `plugins-page.component.{ts,html,scss,spec.ts}` (git diff -- frontend/). Testy: `npx ng test --watch=false --include=.../plugins/**` -> 17/17 zielone (uwaga: `npx vitest run` bezposrednio nie dziala — brak globali, trzeba `ng test`).

### Bugs / Critical Issues
- **W1 — plugins-page.component.ts `errorMessage()` + `SKIP_ERROR_TOAST` na enable/disable/rollback: regresja w obsludze 401/403/0/404/400.** Po pominieciu globalnego toastu komponent dla WSZYSTKIEGO poza 409/422/429/503 pokazuje generyczne "Nie udalo sie zmienic stanu pluginu". Skutki: (a) 403 traci "Brak uprawnien" (`common.errorForbidden`), (b) status 0 traci "Brak polaczenia" (`common.errorNetwork`), (c) 400/404 traca komunikat serwera, (d) **401 po nieudanym refreshu** (interceptor auth przekierowuje na /login i celowo NIE pokazuje toastu) teraz daje dodatkowy, mylacy toast bledu przed/po przekierowaniu. Nic nie jest "polykane po cichu" (toast zawsze jest), ale komunikat jest gorszy niz przed zmiana. Fix: nie dublowac logiki — albo (preferowane) usunac `SKIP_ERROR_TOAST` z enable/disable/rollback (globalny interceptor juz dla 4xx pokazuje `detail`, patrz W2) i w komponencie tylko cofac checkbox; albo w komponencie zwracac `null`/brak toastu dla 401 i delegowac 0/403/404 do tych samych kluczy `common.*`.
- **W2 — przesłanka zmiany jest nieaktualna: globalny interceptor JUZ pokazuje `detail`.** `error-handler.interceptor.ts` `extractServerMessage` czyta `message -> detail -> error` dla kazdego 4xx (409/422/429 -> warning z detail; 5xx -> `common.errorServer`). Komentarze w `plugin-admin.service.ts` ("globalny interceptor nie czyta pola detail", takze przy `uploadJar`) sa wiec nieprawdziwe. Dwa toasty z testu przegladarkowego to byl 5xx/422 z generycznym detail + toast komponentu — rozwiazaniem jest jeden mechanizm, nie kopiowanie logiki. Obecnie logika sanity (300 znakow, `<`) jest zduplikowana, a kolejnosc kluczy rozna (komponent: detail->message, interceptor: message->detail). Fix: wyeksportowac `extractServerMessage`/`usableServerText` z interceptora (lub wspolny util) i uzyc w komponencie; poprawic komentarze w serwisie.

### Security Concerns
- **Brak XSS.** `toast-container.component.ts` renderuje `{{ toast.message }}` (interpolacja, escapowana) i `role="alert"`; brak `[innerHTML]`. Filtr `startsWith('<')` jest tylko kosmetyczny (stronki WAF), nie zabezpieczenie — OK. `detail` z backendu (generyczny) nie wycieka stack trace'ow dzieki limitowi 300 i whitelistcie statusow; 5xx slusznie ida przez fallback.
- Uwaga (N): 503/429 `detail` z infrastruktury (np. nginx JSON) moze byc po angielsku/technicznie; whitelista statusow to akceptuje.

### Architecture / Pattern Violations
- Standalone + `ChangeDetectionStrategy.OnPush` + signals (`installations`, `pendingActionIds`) zachowane; `takeUntilDestroyed` uzyty. Brak naruszen. Jedyna uwaga: bezposrednia mutacja DOM (`checkbox.checked = ...`) w komponencie — akceptowalna jako obejscie natywnego stanu checkboxa, ale patrz N1 (alternatywa deklaratywna).

### Improvements & Suggestions
- **Poprawnosc revertu (wszystkie sciezki):** sukces — model `enabled = !enabled`, `[checked]` zgodny z natywnym stanem (OK, test "sukces"); blad enable i disable — `checkbox.checked = installation.enabled` przywraca stan (OK, 2 testy). Uwaga: `installation` to domkniete stare obiekt; jesli w trakcie lotu `loadInstallations()` podmieni liste, revert uzywa starej wartosci (marginalne, N).
- **N1 — galaz `isPending` jest praktycznie martwa:** `[disabled]="isPending(...)"` uniemożliwia zdarzenie `change` na wylaczonym inpucie; wejscie do galezi wymagaloby kliku miedzy `setPending` a CD. Nie szkodzi, ale nie ma na nia testu (brak pokrycia). Albo usunac, albo dodac test przez bezposrednie wywolanie `toggleEnabled(inst, fakeEvent)` z pending.
- **N2 — alternatywa deklaratywna:** `(click)`+`$event.preventDefault()` i sterowanie `[checked]` wylacznie z modelu (pesymistycznie) eliminuje reczne cofanie i problem rozjazdu DOM/modelu u zrodla; wtedy checkbox zmienia sie dopiero po sukcesie (spojne z tekstem etykiety "Wlaczony/Wylaczony", ktory tez zalezy od modelu). Obecnie podczas lotu suwak pokazuje nowy stan, a etykieta/aria-label stary — niespojnosc wizualna do konca requestu.
- **N3 — a11y:** po revercie natywny stan `checked` jest poprawny, wiec stan czytany przez SR zgodny; jednak `aria-label` zmienia sie wraz ze stanem ("Wylacz X"/"Wlacz X") na checkboxie — zla praktyka (nazwa + stan podwajaja informacje, SR czyta "Wylacz X, zaznaczone"). Stala nazwa ("Plugin X aktywny") + natywny stan jest bezpieczniejsza (pre-existing). Dodatkowo `disabled` na fokusowanym inpucie w trakcie lotu odbiera fokus klawiaturze — rozwaz `aria-disabled`/`aria-busy` zamiast `disabled`, albo zwrot fokusu po zakonczeniu. Toast ma `role="alert"`, wiec blad jest oglaszany.
- **N4 — SCSS (`.pp-toggle { position: relative }` + `top/left: 0` na inpucie):** hipoteza jest wiarygodna. Absolutny input bez `top/left` ma "static position", a bez `position:relative` na rodzicu containing block to najblizszy pozycjonowany przodek (np. karta/kontener ze scrollem); `focus()` na klik scrolluje przeglad do tego elementu (stad skok "w gore"). Zmiana naprawia klasyczny problem visually-hidden checkbox. Zalecam jednak wzorzec pelny: `margin:-1px; overflow:hidden; clip: rect(0 0 0 0); white-space:nowrap; pointer-events:none` oraz weryfikacje w przegladarce (przed/po) — bo scroll-shift mogl pochodzic tez z zniknieciu/pojawieniu toastu (kontener `position:fixed`?), a nie tylko z fokusa. Nie potwierdzone testem — oznacz jako hipoteze w commicie.
- **N5 — testy (jakosc dobra, luki):** testy uzywaja prawdziwego klikniecia DOM i sprawdzaja `input.checked`, wiec realnie lapia regresje bledu #1 (zweryfikowane logicznie: bez revertu `checked` zostaje true). Brakuje: (a) testu 401/403/status 0 (potwierdzilby W1 — dzis oczekiwany wynik to fallback), (b) testu sciezki pending, (c) testu `detail` nie-string / >300 znakow (jest tylko HTML), (d) spec serwisu dla `SKIP_ERROR_TOAST` na `enable/disable/rollback` (jest tylko dla uploadJar, `plugin-admin.service.spec.ts:77`), (e) testu "jeden toast" na prawdziwym stosie interceptorow (obecnie mockowany serwis — nie dowodzi braku dubletu z interceptora). Test "permission toggle" ma ten sam wzorzec, ale nie dotyczy tej zmiany (dobry dodatek).
- **N6 — i18n detailu serwera:** `detail` jest w jezyku serwera (PL, "user-oriented Polish copy" wg komentarza interceptora). Dla UI wielojezycznego (pl/en/de) to akceptowalne jako stan przejsciowy, ale docelowo backend powinien zwracac stabilny kod (`errorCode`/`type`) mapowany na klucze Transloco; przy generycznym detail dla `PluginActivationException` (422) i tak fallback i18n bylby lepszy niz tekst serwera. Do zapisu jako dlug techniczny.
- **N7 — drobne:** `[409,422,429,503].includes` jako stala modulu (`HANDLED_STATUSES`); `event?: Event` opcjonalny — template zawsze go przekazuje, mozna uczynic wymaganym i uproscic.

### Positive Observations
- Test na realnym DOM (`input.click()` + `detectChanges`) odtwarza dokladnie blad z przegladarki, zamiast mockowac sygnaly.
- `takeUntilDestroyed`, `setPending` w obu galeziach (next/error), brak wyciekow stanu pending.
- Sanity filtry (dlugosc, HTML) i bezpieczne renderowanie w toascie; zero `innerHTML`.
- Sensowna diagnoza przyczyny (natywny stan checkboxa vs. niezmienione bindowanie przy OnPush).

### Summary
⭐⭐⭐½ (3,5/5) — Rewert checkboxa jest poprawny i dobrze przetestowany, ale `SKIP_ERROR_TOAST` + wlasny `errorMessage` dubluja istniejaca logike interceptora (ktory juz pokazuje `detail`) i pogarszaja komunikaty dla 401/403/0/400; wymagane W1/W2 przed merge.

### Re-review (W1–W2) — 2026-11-29

Zakres: `git diff -- frontend/` (service + spec, plugins-page ts/html/scss/spec). Bez uruchamiania testów (verify: lint 0, format OK, 1348 testów).

#### Weryfikacja poprawek
- **W1 — zamknięte.** `enable/disable/rollback` nie mają już `SKIP_ERROR_TOAST` (spec serwisu `it.each` potwierdza `false`), więc 401 (cisza), 403, status 0, 404, 5xx i 4xx z `detail` obsługuje wyłącznie interceptor. Komponent nie ma własnych toastów błędów.
- **W2 — zamknięte.** `errorMessage()` usunięte, zero duplikacji `extractServerMessage`. Komentarze w serwisie poprawione (uploadJar: 409 inline + toast komponentu dla reszty — zgodne z kodem; enable: błąd pokazuje interceptor).
- Ścieżka błędu: `setPending(false)` + `checkbox.checked = installation.enabled` — poprawna dla enable i disable (testy klikają natywny input, nie mockują sygnałów). Rollback po błędzie: tylko `setPending(false)`, brak zmiany modelu, lista nie jest przeładowywana — stan UI spójny.
- Testy używają prawdziwego serwisu + `errorHandlerInterceptor` przez `HttpTestingController`, więc dowodzą "dokładnie jeden toast" (500/422/429) i braku toastu przy 401.
- SCSS: pełny wzorzec visually-hidden + `input:focus-visible + &__track` (kompiluje się poprawnie do `.pp-toggle__track`, ten sam wzorzec co istniejące `input:disabled + &__track`). `event` jest teraz wymagany (zamknięte N7b).

#### Bugs / Critical Issues
_None identified._ Brak uwag W.

#### Uwagi (N, nieblokujące)
- **N1 — martwe klucze i18n.** `supervisor.settings.plugins.errorToggle` i `errorRollback` nie są już nigdzie używane (grep po `src/` — tylko `public/i18n/{pl,en,de,uk}.json:2520/2524`). Usuń z 4 plików lub zostaw świadomie; nie robi to szkody, ale to martwy tekst do utrzymania.
- **N2 — fokus (z N3 poprzedniego review, nadal otwarte).** `[disabled]="isPending(...)"` na sfokusowanym inpucie odbiera fokus użytkownikowi klawiatury na czas żądania, a po zakończeniu fokus nie wraca (ani po sukcesie, ani po błędzie — po Space użytkownik "gubi się" na `body`). Rozwiązanie: po zakończeniu (`next`/`error`) `checkbox?.focus()` jeśli `document.activeElement` jest `body`, albo `aria-disabled` + ignorowanie zmiany zamiast `disabled`. Nowy `:focus-visible` na tracku tego nie rozwiązuje (wskaźnik jest, ale po disable znika).
- **N3 — test: wyciek mocka prototypu.** Test "permission toggle" przypisuje `HTMLDialogElement.prototype.showModal/close = vi.fn()` bez przywracania (spec:365), co zostaje w środowisku do końca pliku/workera. Użyj `vi.spyOn(HTMLDialogElement.prototype, 'showModal').mockImplementation(...)` + `afterEach(vi.restoreAllMocks)`. Dodatkowo test dotyczy innej zmiany (permission toggle) niż poprawka W1/W2 — OK jako dodatek, ale ogranicza spójność describe'a.
- **N4 — luki w pokryciu.** Brak testów dla 403 i status 0 (przez interceptor — wystarczyłby jeden `it.each`), oraz gałęzi `isPending` w `toggleEnabled` (nadal praktycznie nieosiągalna przez DOM przy `disabled`; wywołanie bezpośrednie z atrapą `Event` by ją pokryło lub usunąć gałąź). Test sukcesu nie sprawdza braku dodatkowego `HttpTestingController` żądania (verify w afterEach to pokrywa — OK).
- **N5 — stale closure przy revercie** (bez zmian, marginalne): przy `loadInstallations()` w locie revert używa starej wartości `installation.enabled`; przy wyścigu z rollbackiem tej samej instalacji nie jest to osiągalne (oba blokowane przez pending).
- **N6 — SCSS:** `clip: rect(0,0,0,0)` jest deprecated (zastępuje je `clip-path`, który już jest) — można usunąć; brak `pointer-events: none` jest nieszkodliwy (1px, kliknięcie obsługuje label).
- Nadal otwarte jako dług z poprzedniego review: stała nazwa a11y zamiast zmieniającego się `aria-label` (N3-a11y), `detail` serwera nielokalizowany (N6-i18n).

#### Positive Observations
- Jeden mechanizm obsługi błędów (interceptor) zamiast dwóch; komponent robi tylko sprzątanie stanu UI.
- Testy na realnym stosie HTTP + interceptor + natywny klik DOM — wiarygodnie wyłapują oba pierwotne błędy (podwójny toast, rozjazd DOM/model).
- Spec serwisu przypina kontrakt "enable/disable/rollback bez SKIP_ERROR_TOAST", co chroni przed powrotem W1.

### Summary (re-review)
⭐⭐⭐⭐½ (4,5/5) — W1 i W2 skutecznie zamknięte bez regresji; zostają tylko nity (martwe klucze i18n, utrata fokusu przy `disabled`, wyciek mocka prototypu w teście); można mergować.

## Review: FE-178 — obsługa statusu `FAILED` w listach callbacków (agent + supervisor) — 2026-12-03

Zakres: `git diff -- frontend/` (callback.model.ts, 2 strony callbacków ts/html/scss, i18n pl/en/de/uk) + 2 nowe specy. Bez zmian poza zakresem (BE/DB, "zaplanuj ponownie" nietknięte).

#### Wymagane
_Brak blokerów._

#### Do rozważenia
- **W1 — typ nieszczery wobec drutu.** `callback.model.ts:88` i `:52` (`status: CallbackStatus`) obiecują zamknięty zbiór, a ticket sam mówi, że backend może wysłać nieznany status. Ścieżka "unknown" w komponentach jest więc nieosiągalna w typach (stąd `status: string` w helperach i rzutowanie `as CallbackListItem` w specach). Działa poprawnie w runtime (`isCallbackStatus` nie przecieka — to jest guard, nie cast), ale typ DTO kłamie. Opcja: `status: CallbackStatus | (string & {})` w DTO odpowiedzi (a `CallbackStatus` zostawić dla `CallbackListParams.status`, czyli requestu), wtedy spec nie potrzebuje rzutowań. Komentarz w l. 1-5 przyznaje to ("not exhaustive on the wire"), więc rozbieżność jest świadoma — ale wtedy typ powinien ją odzwierciedlać.
- **W2 — duplikacja helperów etykiet.** `agent-callbacks-page.component.ts:173-179` i `supervisor-callbacks-page.component.ts:211-218` mają identyczne `getStatusLabel`/`getStatusClass` różniące się tylko prefiksem i18n (`agent.callbacksPage.statusLabels` vs `supervisor.callbacks.statusLabels`; oba słowniki mają identyczne wartości w pl/en). Wspólny helper `callbackStatusLabel(transloco, status, keyPrefix)` w modelu lub wspólny klucz `common.callbackStatus.*` usunąłby 2x4 duplikaty tłumaczeń i ryzyko rozjazdu przy kolejnym statusie. Nie blokuje, ale to trzeci taki ticket w tym obszarze.
- **W3 — cross-feature i18n (potwierdzone).** Strona agenta czyta `supervisor.callbacks.status*` w filtrze (`agent-callbacks-page.component.html:29-33`), a strona supervisora `agent.callbacks.filterStatusLabel` (`supervisor-callbacks-page.component.html:26`) — to drugie to NOWE sprzężenie dodane w tym diffie (wcześniej twardy polski string). Pierwsze jest pre-existing i diff tylko je rozszerza o `statusFailed`, więc nie jest to regres; ale warto wynieść do `common.*` (razem z W2) zamiast pogłębiać. Jedyny drugi `statusFailed` w repo (`supervisor.settings.dataRetention.history`) to inny kontekst — brak kolizji.
- **W4 — `isEditable()` nadal porównuje do literału** (`agent-...ts:192`, `supervisor-...ts:230`). Poprawne i testowane (FAILED i nieznany → disabled), ale nie wykorzystuje nowego typu; `status === 'PENDING'` nie ma ochrony kompilatora przed literówką. Drobiazg.
- **W5 — testy: duplikat 1:1 między dwoma specami** (cały plik skopiowany, ~100 linii). Rozważ współdzielony `describe` factory. Poza tym testy są behawioralne (render DOM, klasa badge, tekst, disabled na przyciskach) i asercja `toHaveBeenLastCalledWith(expect.objectContaining({ status: 'FAILED' }))` faktycznie weryfikuje parametr przekazany do serwisu — ale to granica serwisu (mock `listCallbacks`), nie URL `?status=FAILED`. Test `callback.service` na query-param nie dodany; `callback.service.ts` nie ma w ogóle speca (sprawdzone) — serializacja `status` do query-param nie jest nigdzie testowana (luka względem kryterium "przekazuje go do API"). Brak też bezpośrednich testów jednostkowych `isCallbackStatus`/`callbackStatusBadgeClass` (pokryte pośrednio).
- **W6 — brak testu parytetu kluczy i18n** w tym diffie; ticket go wymaga ("test parytetu kluczy zielony"). Globalny `core/i18n/i18n-key-parity.spec.ts` istnieje i pokrywa pliki (diff dodaje klucze we wszystkich 4 plikach, 3 miejsca, wartości sprawdzone: Nieudane/Failed/Fehlgeschlagen/Невдале) — W6 zamknięte.

#### Nity
- `supervisor-callbacks-page.component.html:117` i agent `:100`: `aria-label` na `<span>` bez roli jest ignorowany/niezalecany przez czytniki (ARIA: naming prohibited on generic) i dubluje widoczny tekst; tekst `Nieudane` w badge już zapewnia a11y "nie tylko kolor". Pre-existing wzorzec; można usunąć zamiast przenosić do i18n.
- `getStatusLabel` zwraca surową wartość (`:174`/`:212`) — zgodne z ticketem; surowy `MYSTERY` w UI jest akceptowalny jako diagnostyka.
- `*.scss`: `&--red` dopisane po `&--grey` w obu plikach (duplikat reguł badge w 2 SCSS — pre-existing). Tokeny `--danger-soft`/`--danger-text` istnieją w `styles.scss:155-156` (light) i `:215-216` (dark), brak hex i fallbacków. OK.
- `agent-callbacks-page.component.ts:75`: `isCallbackStatus(status) ? status : null` — poprawnie zastępuje rzutowanie; `|| null` dla pustego stringa zachowane semantycznie.

#### Positive Observations
- `isCallbackStatus` jako prawdziwy type guard + `Record<CallbackStatus, CallbackBadgeClass>` daje wyczerpalność w czasie kompilacji (nowy status bez klasy = błąd kompilacji), a nieznany → `badge--grey` bez wyjątku.
- Nieznana wartość filtra nie trafia do API (test `BOGUS → null`).
- Dwa twarde polskie aria-label w supervisorze przeniesione do i18n (efekt uboczny, ale zgodny z konwencją).
- Zakres dyscyplinowany: brak ruszania BE/DB ani "zaplanuj ponownie".

### Summary
⭐⭐⭐⭐ (4/5) — Poprawna, bezpieczna typowo i dobrze przetestowana zmiana bez blokerów; zostają do rozważenia nieszczery typ DTO (W1), duplikacja helperów/i18n między stronami (W2/W3) i brak potwierdzenia testu serializacji `status` w serwisie (W5).

#### Re-review FE-178 (W1-W5 + helper testowy) — 2026-12-03

- **W1-W6 zamknięte.** `CallbackStatusWire` w odpowiedziach (`CallbackListItem`), `CallbackListParams.status` zostaje `CallbackStatus`; `callbackStatusLabel`/`callbackStatusBadgeClass`/`isCallbackEditable` w modelu; wspólny namespace `common.callbackStatus.*` + `common.callbackStatusFilterLabel` usuwa sprzężenie agent<->supervisor; martwy `aria-label` ze `<span>` usunięty; nowe `callback.service.spec.ts` (query `status=FAILED`, pominięty dla null) i `callback.model.spec.ts`.
- **Helper `callback-status-page.spec-helper.ts` — nie wycieka do bundla, ale jest w programie TS aplikacji (N1, nit).** `tsconfig.app.json` ma `include: src/**/*.ts`, `exclude: src/**/*.spec.ts`, więc plik `*.spec-helper.ts` jest kompilowany z aplikacją. Do bundla nie trafia (esbuild idzie od `main.ts`, nikt z kodu aplikacji go nie importuje). Sprawdzone: `tsc`/`ngc -p tsconfig.app.json --noEmit` czyste, a typy vitest wchodzą tylko przez jawny import (`types: []`). Ryzyka: (a) type-check aplikacji zależy od devDependency vitest/@angular/core/testing i importu JSON z `public/` — kruche przy zmianie tsconfig; (b) w repo nie ma konwencji dla helperów testowych (brak innych `*.spec-helper.ts`/`testing/`), więc to nowy precedens. Zalecenie: dodać `"src/**/*.spec-helper.ts"` do `exclude` w `tsconfig.app.json` i do `include` w `tsconfig.spec.json` (lub zmienić nazwę na `*.spec-helper.spec.ts`-bezpieczny wzorzec); wtedy helper jest typowany tylko pod testami. Nie blokuje.
- Pozostałe: brak nowych uwag; `isCallbackEditable` z typowaną stałą domyka W4.

### Summary (re-review)
⭐⭐⭐⭐½ (4,5/5) — wszystkie uwagi zaadresowane, brak must-fix; zostaje drobny nit z wyłączeniem helpera testowego z kompilacji aplikacji.

## Review FE-179 + FE-180 — 2026-12-03

Zakres: `git diff -- frontend/` + untracked (chunk-load-error, app-update.service, app-update-banner, app-error-handler.spec, manual-campaign-panel.spec), nginx-spa.conf, i18n x4. Uruchomiono: `npm test` (99 plików / 1425 testów zielone), eslint (0 błędów), prettier --check (OK). Parytet kluczy pl/en/de/uk zweryfikowany ręcznie (komplet).

### 🐛 Bugs / Critical Issues
- **manual-campaign-panel.component.ts:~190 (`handleCallError`, gałąź `else if (err.status !== 401)`)** Dla 500 (np. nieznany wynik Twilio, BE-266: połączenie MOGŁO zostać zestawione) pokazywany jest `callError` = "Spróbuj ponownie". Komunikat zachęca do ponownego wybrania numeru, co przy niepewnym wyniku grozi drugim połączeniem do klienta (zasada właściciela: nic nie dzwoni dwa razy). Nie jest to automatyczny retry, więc nie blokuje, ale to jedyne miejsce w FE-180, gdzie treść komunikatu sprzeciwia się intencji. Sugestia: osobny komunikat dla 5xx != 503 ("Nie można potwierdzić wyniku połączenia — sprawdź status przed ponowną próbą") i odświeżenie listy rekordów.

### ⚠️ Security Concerns
- **app-update.service.ts:~88 / PAGE_RELOADER `window.location.assign(url)`** `url` pochodzi z `NavigationError.url` (znormalizowany przez router, zaczyna się od `/`), więc realne ryzyko open-redirect jest niskie. Dla pewności (defence in depth) dodać `url.startsWith('/') && !url.startsWith('//')` przed `assign`, inaczej `reload()`.

### 🏗️ Architecture / Pattern Violations
- **campaign-contacts.component.ts:290-305 (supervisor)** Zmiana `SKIP_ERROR_TOAST` w `DialerService.manualCall` zmienia zachowanie również tutaj. Wynik sprawdzony po statusach: 503 -> jeden toast `callFailed` (OK, wcześniej 2: `errorServer` + `callFailed`); 0 -> jeden `callFailed` (wcześniej `errorNetwork` + `callFailed`; teraz traci informację "brak połączenia"); 401 -> `callFailed` (wcześniej też, bo komponent nie wyklucza 401 — a przy odświeżeniu sesji/przekierowaniu na login to zbędny toast; wcześniej bez zmian); 403 -> `callFailed` (traci "Brak uprawnień"); 409 -> `err.error.message ?? callFailed` (traci fallback na `detail` z interceptora, a 409 z problem+json bez `message` dostanie ogólny błąd). Każdy status daje dokładnie jeden komunikat, a podwójne toasty zniknęły, więc nie blokuje merge, ale jakość komunikatów supervisora lekko spadła. Rekomendacja (osobny drobny commit w tej gałęzi lub follow-up): wyciągnąć `handleCallError` do wspólnego helpera (np. `features/agent/services/manual-call-error.ts`) lub przynajmniej dodać 0/403/401 i `detail` w komponencie supervisora. Brak spec dla tej ścieżki błędu — dodać.
- **app-update.service.ts:~123 `hasUnsavedForm()` (`form.ng-dirty`)** Heurystyka widzi tylko `<form>` z FormsModule/ReactiveForms. Pola poza `<form>` (samodzielne `FormControl`, `ngModel` bez formularza, stan w signalach, edytory w modalach/portalach) nie blokują reloadu. R2 z ticketa jest spełnione tylko częściowo; udokumentować to w komentarzu (jest "heuristic") i rozważyć rejestrację przez `RELOAD_BLOCKERS` (dirty-guard) zamiast DOM query.

### 🔧 Improvements & Suggestions
- **manual-campaign-panel.component.ts:~211 (`startCooldown`)** Odliczanie przez `setInterval(1000)` dryfuje/jest dławione w tle (karta nieaktywna -> przeglądarka może spowolnić do 1/min, cooldown trwa dłużej niż `Retry-After`). Przechowywać `until = Date.now() + s*1000` i liczyć `Math.ceil((until-now)/1000)`. Timer jest poprawnie czyszczony w `onDestroy` i przed ponownym startem; brak auto-retry potwierdzony (grep: jedyne wywołanie `manualCall` w panelu to `callRecord`, wywoływane wyłącznie z `(click)`).
- **manual-campaign-panel.component.html:~156** Literał `{{ cooldownSeconds() }} s` nie jest przetłumaczony (uk używa "с" w kluczu `callRetryIn`). Wynieść do klucza i18n (`agent.manualCampaign.secondsShort`) albo usunąć jednostkę z widocznego tekstu.
- **manual-campaign-panel.component.ts:~190 (409 bez `error`)** `body['message'] ?? body['detail']` – pusty string w `message` przesłania `detail`. Użyć kolejnych kandydatów z walidacją (jak `usableServerText` w interceptorze) i wyciągnąć tę funkcję do wspólnego miejsca zamiast duplikować logikę (limit 300, `<`).
- **manual-campaign-panel.component.html:~141** Po 503 wyłączane są przyciski wszystkich wierszy, a fokus znika przy `disabled` (powtórka uwagi z FE-178). Rozważyć `aria-disabled` + blokadę w `callRecord` (guard już jest), co zachowuje fokus klawiatury.
- **app-update.service.ts:~74** `lastHandled` odrzuca tylko ten sam obiekt błędu. Jeśli router (NavigationError) i globalny handler dostaną inne obiekty (opakowanie), drugie wywołanie trafi w gałąź "slot zajęty" -> baner + log ERROR tuż przed reloadem. Dodatkowo równoległe 2 chunki (dwa lazy `import()`) dają ten sam efekt. Skutek kosmetyczny (brak pętli), ale łatwo odciąć: po przyznaniu slotu ustawić flagę `reloading = true` i ignorować dalsze błędy chunków do końca życia strony.
- **app-update-banner.component.ts** Baner `top:1rem` + `z-index:9998` i toast kontener (`z-index:9999`) mogą się zachodzić na 1366 px. Host ma `role=status aria-live=polite` stale w DOM — dobrze (live region istnieje przed treścią). Brak testu a11y i brak zarządzania fokusem (ok dla polite, ale przyciski dostępne dopiero po tabowaniu od początku strony).
- **nginx-spa.conf:17-21** Reguła `location = /index.html` jest poprawna: (a) w pliku nie ma żadnego `add_header` na poziomie `server`, więc dziedziczenie nie gubi nagłówków bezpieczeństwa (żadne nie istnieją w repo — grep po całym repo: jedyne `add_header` to te dwa w tym pliku); (b) exact match ma pierwszeństwo nad regexem, a fallback `try_files ... /index.html` oraz `index index.html` to wewnętrzne redirecty, które ponownie dopasowują lokalizację, więc deep-linki też dostają `no-cache`; (c) 404 brakującego chunku przechodzi przez `try_files $uri =404` w regexie `.js` (bez `immutable`, bo `add_header` bez `always` nie dotyczy 404). Uwagi: dodać komentarz "add_header w location nadpisuje dziedziczone — przy dodaniu nagłówków bezpieczeństwa na poziomie `server` powtórzyć je tutaj"; `public/i18n/*.json` (niehashowane) nie podpadają pod regex i nie mają polityki cache — po wdrożeniu mogą być serwowane heurystycznie z cache (osobny ticket).
- **chunk-load-error.ts:~42** Rozwijanie `.error` obejmuje też `HttpErrorResponse.error` (ciało odpowiedzi) — string z treścią pasującą do wzorców (np. strona błędu proxy) zostałby uznany za chunk error. Ryzyko znikome, ale można ograniczyć rozwijanie `.error` do `ErrorEvent`/nie-`HttpErrorResponse`. Wzorzec "failed to load module script" jest szerszy niż sam chunk (każdy module script) — akceptowalne, ale udokumentować. Zwykłe "Failed to fetch" (HTTP) nie pasuje — potwierdzone testem.
- **Testy** (a) brak testu integracyjnego wiringu `app.config` (`withNavigationErrorHandler` + `RELOAD_BLOCKERS` z leniwym `SoftphoneService`) — najlepiej test routera z `loadComponent` rzucającym błąd chunka, sprawdzający pojedynczy reload i jedno wywołanie `ErrorHandler`; (b) brak testów dla statusów 0/401/403/404 i nie-`HttpErrorResponse` w panelu oraz dla `callRecord` podczas cooldownu; (c) test "no automatic retry" używa `expectNone` bez końcowego `http.verify()`; (d) brak spec supervisora po zmianie `SKIP_ERROR_TOAST`; (e) `chunk-load-error.spec` nie sprawdza `Failed to load module script` MIME z realnym komunikatem Chromium.

### ✅ Positive Observations
- Jeden punkt wejścia `AppUpdateService` dla routera i `ErrorHandler`, deduplikacja po `Object.is`, log raz (WARN przy reloadzie, ERROR tylko przy banerze); `AppErrorHandler` upraszczony, brak zdublowanych logów.
- Guard przed pętlą: znacznik czasu zapisywany PRZED reloadem; `sessionStorage` null/rzucający -> baner (fail safe), rzucający blocker -> traktowany jako blokujący; brak reloadu podczas żywego połączenia (`isCallInProgress` obejmuje ringing/active/hold), wstrzyknięty leniwie przez `Injector` (core nie zależy od feature'a).
- Seams (`PAGE_RELOADER`, `RELOAD_GUARD_STORAGE`, `RELOAD_BLOCKERS`) dają deterministyczne testy bez mockowania `window`.
- FE-180: wybór wariantów po polu `error`, nie po tekście; `parseRetryAfterSeconds` obsługuje datę HTTP/zero/ujemne i clampuje do 30 s; brak automatycznego ponowienia; timer czyszczony w `onDestroy`; test z prawdziwym `errorHandlerInterceptor` dowodzi pojedynczego toastu; zamieniono hardcodowany polski `aria-label` na i18n.
- i18n pl/en/de/uk kompletne, z polskimi diakrytykami; standalone + OnPush + signals; prefiks `cc-` dla shared; lint i prettier czyste.

### Summary
⭐⭐⭐⭐ (4/5) — Solidna, dobrze przetestowana implementacja bez blokerów (brak pętli reloadu, brak auto-dial, nginx poprawny); do poprawy komunikat 5xx sugerujący ponowne wybranie przy niepewnym wyniku, regresja jakości komunikatów w widoku supervisora oraz luki testowe wiringu routera.

### Re-review (FE-179 + FE-180) — 2026-12-03

Zweryfikowano: `npm test` 101 plików / 1446 testów zielone; eslint 0 błędów; prettier OK dla src i i18n (nginx-spa.conf poza parserem prettiera — bez znaczenia).

Zaadresowane (potwierdzone w kodzie i testach): 5xx != 503 -> `callOutcomeUnknown` + odświeżenie listy (mapowane w jednym miejscu: `manual-call-error.ts`, współdzielone przez panel i supervisora, z testem supervisora dla 503/409/detail/401); `usableServerText` wyeksportowany i użyty (pusty `message` nie przesłania `detail`); cooldown oparty o deadline (`setInterval(500)` + `Math.ceil`), czyszczony przy destroy; `aria-disabled` w trakcie cooldownu zamiast `disabled` (fokus zachowany, `callRecord` ma guard, hover wyłączony przez `:not(.btn-call--cooldown)`, test "ignores callRecord during the cooldown"); sekundy przez i18n (`cooldownSeconds`); `reloading` flag + test; guard same-origin w `PAGE_RELOADER`; `isChunkLoadError` zwraca false dla `HttpErrorResponse` i nie rozwija `.error`; `chunkLoadNavigationErrorHandler` + spec routera (reload raz, żywe połączenie -> baner, błąd niezwiązany); komentarz nginx i R2; baner przeniesiony do lewego dolnego rogu (brak kolizji z toastem).

Regresje: brak.

Pozostałe nity (nie blokują):
- `manual-call-error.ts` (case 503 bez kodu): bramkowe 503 z proxy (żadne żądanie nie dotarło do backendu) dostaje tekst "połączenie mogło zostać zainicjowane" — konserwatywne i zgodne z zasadą "nigdy nie dzwoń drugi raz", ale może straszyć; akceptowalne.
- Supervisor nie ma cooldownu po 503 (tylko komunikat) — spójne z zakresem FE-180 (panel agenta).
- Brak testów jednostkowych samego `mapManualCallError` dla 0/403/404 (pokryte pośrednio tylko 401/503/409 w supervisorze) — opcjonalne.

Ocena po re-review: ⭐⭐⭐⭐½ (4,5/5) — wszystkie should-fix i nity zamknięte, bez regresji; można mergować. Brak must-fix i should-fix.

## Review: FE-152 (resync zakładek email/social po reconnect WS) — 2026-12-04

Zakres: websocket.service.ts, agent-shell, contact-resync.service.ts, contact-thread-sync.store.ts, contact-tab.store.ts, email/social service (`silent`), email-contact / social-contact + specy. Testy (5 plików, 89 testów) przechodzą (`ng test --include`; goły `vitest run` nie działa w tym repo). Prettier OK.

### Bugs / Critical Issues
_Brak Critical._

- **Major — contact-resync.service.ts:~118 (`hasNewInboundEmail`)** `lastPage > mark.newestPage` zwraca `true` bez czytania stron. Wątek, który urósł o stronę z samymi OUTBOUND (odpowiedź z innego kanału/sesji, auto-reply), daje fałszywe UNREAD, wbrew regule "tylko INBOUND" z ticketu/komentarza. Dokumentowane jako świadome, ale kosztuje 1 GET więcej, nie jest to "niemożliwe": przy `lastPage > newestPage` odczytać stronę `lastPage` (jedna dodatkowa GET tylko w tym rzadkim przypadku) i sprawdzić INBOUND. Brak testu na ten wariant (test "more pages count as news" utrwala zachowanie).

### Security Concerns
_None identified._ Żądania idą istniejącymi endpointami z JWT (tenant/agent po stronie BE); `silent` to tylko `SKIP_ERROR_TOAST`. Flaga jest opcjonalna i domyślnie `false`, więc zwykłe przepływy nadal pokazują błędy.

### Architecture / Pattern Violations
- **Minor — contact-resync.service.ts:55 / agent-shell** Serwis jest `providedIn: 'root'`, a `DestroyRef` to root injector: `unregister` i subskrypcja `run$` żyją do końca aplikacji, nie do zniszczenia shella/wylogowania. Funkcjonalnie bezpieczne (po logout `tabs` puste, `threadSync.clear()`), ale trwające odpytywanie (timer jittera / probe w locie) nie jest anulowane przy `ngOnDestroy` shella. Dodać `reset()`/`cancel()` (np. `run$.next` z flagą lub osobny `Subject` w `switchMap`) wołane z shella obok `threadSync.clear()`.
- **Minor — contact-thread-sync.store.ts `refresh$`** Zwykły `Subject`: żądanie wysłane, zanim świeżo zamontowana karta zdąży zasubskrybować w `ngOnInit`, ginie. Skutek łagodny (montaż ładuje świeży wątek), ale warto to skomentować.

### Improvements & Suggestions
- **Minor — websocket.service.ts:276** `onReconnect` odpala też przy cichym odnowieniu tokenu i `resumeAfterRejection` (gdy wiadomości mogły nie zginąć) — akceptowalne (koszt: 1 GET/kartę, jitter 0-1,5 s, concurrency 3), ale zasługuje na jawną wzmiankę w JSDoc (jest) i ewentualny próg "luka > X s" w przyszłości. Wyjątki w callbackach (`forEach`) przerwałyby kolejne callbacki — owinąć w try/catch.
- **Minor — email/social `requestRefresh`** Logika `pendingSilent` jest poprawna (zdarzenie live = głośne, resync = ciche, reset do `true` po pobraniu kolejki, przekazanie w `finalize`/po `loadThread`), ale **brak testu** na downgrade/upgrade przez `refreshPending` (resync w trakcie lotu + live event => następny GET nie jest silent). Dodać.
- **Minor — social-contact.component.ts** Kolejka `refreshPending` jest sprawdzana tylko w `finalize`/po `loadMessages`; przy błędzie `loadMessages(initial)` oczekująca flaga zostaje — to samo w mailu (`!root`). Bez wpływu na UX.
- **Nit — contact-resync.service.spec.ts** Jitter nie jest stubowany (`Math.random`), testy przesuwają zegar o pełne `RESYNC_JITTER_MS` — deterministyczne i nie flaky, ale test "second reconnect cancels" polega na 10 ms przed jitterem, co przy `Math.random()≈0` mogłoby odpalić run wcześniej (praktycznie niemożliwe, jednak `vi.spyOn(Math,'random')` by to wykluczył).
- **Nit — email.service.ts / social-contact.service.ts** Import `SKIP_ERROR_TOAST` w social po `@angular/common/http`, a przed `rxjs` (kolejność importów niespójna z email). Zduplikowany ternary `silent ? getThread(...,true) : getThread(...)` w `readTail`/`requestRefresh` służy tylko zgodności z istniejącymi spy w testach — uprościć do `getThread(..., silent)`.
- **Nit — contact-thread-sync.store.ts** `ThreadMark` zapisywany przez efekt przy każdej zmianie sygnałów (także `loadMore` starszych stron) — tanie, ale `note` mógłby pomijać identyczne wartości.

### Weryfikacja punktów z prośby
- **Kierunek stronicowania:** email (oldest-first, `newestPage` z `FE-150`) oraz social (newest-first, `slice(0, idx)`) obsłużone poprawnie; wątek o >1 stronę większy = news (patrz Major wyżej); social bez znanego `newestId` => cała strona nowa (OK).
- **Baseline po wysłaniu/live:** karta zamontowana aktualizuje znacznik przez `effect` po każdym refreshu/wysyłce (social dopisuje `sent`; email po wysłaniu zamyka kartę). Dla nieaktywnej karty baseline jest zamrożony do chwili ostatniego pokazania; live INBOUND ustawia UNREAD, a kolejny reconnect ustawia je ponownie (idempotentne), po otwarciu karty znacznik się odświeża — brak fałszywych UNREAD po przeczytaniu.
- **Wyścigi:** probe porównuje ze znacznikiem sprzed żądania, ale `markUnread` ponownie sprawdza `isActive`/istnienie zakładki w momencie `tap` — karta aktywowana/zamknięta w trakcie nie dostaje flagi. `resyncTab` odczytuje stan zakładki w chwili przetwarzania (po jitterze). `switchMap` anuluje poprzedni przebieg.
- **Wyciek subskrypcji:** karty używają `takeUntilDestroyed`; usługa — root DestroyRef (patrz wyżej); `onReconnect` zwraca funkcję wyrejestrowującą; `hasConnectedOnce` resetowany w `disconnect()`.
- **Testy:** pokrycie ticketu (reconnect, brak nowych, błąd nie blokuje, concurrency, anulowanie, calendar, PHONE) dobre; luki: pendingSilent oraz scenariusz "OUTBOUND-only na nowej stronie".

### Positive Observations
- Czyste rozdzielenie: store bez zależności od WS, usługa orkiestrująca, karty reużywają ścieżki FE-153 (jedno GET, bez skeletonu).
- Ograniczony fan-out (jitter + `mergeMap(…,3)` + `switchMap`) i `catchError(()=>EMPTY)` per karta; `markUnread` współdzielone z `noteMessageReceived` (jedne reguły).
- `silent` opcjonalne i domyślnie wyłączone — brak ukrywania błędów w normalnych przepływach.
- Czyszczenie `threadSync.clear()` przy zniszczeniu shella; `prune` nieistniejących zakładek.

### Summary
⭐⭐⭐⭐ (4/5) — solidna, dobrze ograniczona implementacja zgodna z ticketem; do poprawy: fałszywe UNREAD przy dodatkowej stronie OUTBOUND (Major, tani fix), anulowanie przebiegu przy wylogowaniu oraz brakujący test przełączania `pendingSilent`.

## Re-review: FE-152 — 2026-12-04

Zweryfikowano poprawki po pierwszym review. Testy (5 plików) zielone, Prettier OK.

### Bugs / Critical Issues
_None identified._ Major (fałszywe UNREAD przy nowej stronie OUTBOUND) zamknięty: `threadGrewToPage` + dokładnie jedna dodatkowa cicha GET strony najnowszej, UNREAD tylko przy INBOUND; `hasNewInboundEmail` obsługuje wyłącznie tę samą stronę. Kompromis (przy wzroście o >1 stronę strony pośrednie nie są czytane) jest świadomy, ograniczony i opisany w komentarzu.

### Architecture / Pattern Violations
_None identified._ Refaktor `command$` + `cancel()`: zewnętrzny `switchMap` unsubskrybuje zarówno timer jittera, jak i wewnętrzny `resyncAll` (probe w locie, w tym drugi GET), więc anulowanie jest kompletne (wcześniej drugi switchMap probe'ów nie anulował). `cancel()` w `ngOnDestroy` shella + `tabStore.reset()` + `threadSync.clear()`: po ponownym logowaniu serwis (singleton) przyjmuje kolejny `start`, bo `switchMap` nie kończy się po `EMPTY`. `onReconnect` rejestrowane raz w konstruktorze singletona. Ścieżka "stary stan": reconnect po zniszczeniu shella uruchamia przebieg na pustym `tabs` (no-op); żaden probe nie przeżywa `cancel()`, więc nie ma zapisu `markUnread` do nowej sesji.

### Improvements & Suggestions
- **Nit** `note()` porównuje przez `JSON.stringify` — poprawne i tanie przy tak małym obiekcie.
- **Nit** Ternary `silent ? ... : ...` zostawiony świadomie (kompatybilność `toHaveBeenCalledWith`) — akceptowalne.
- **Nit** Anulowanie nie obejmuje zgłoszonego już `requestRefresh` do zamontowanej karty (karta ginie razem z shellem — bez znaczenia).

### Positive Observations
- try/catch per callback `onReconnect` z testem; stub `Math.random`; testy cancel, pojedynczej rejestracji, pendingSilent i wariantów OUTBOUND/INBOUND/brak wzrostu.

### Summary
⭐⭐⭐⭐⭐ (5/5) — wszystkie uwagi zaadresowane poprawnie, brak regresji; można mergować.

## Review: FE-182 + FE-172 — 2026-12-04

`ng test --include websocket.service.spec.ts` - 83/83 zielone.

### Blocker
_None identified._

### Major
_None identified._

### Minor
- **websocket.service.ts:257 (beforeConnect) / :311** `errorHandled` jest zerowany w `beforeConnect`. Ścieżka ERROR (OTHER) planuje reconnect od razu, nie czekając na close; jeśli opóźniony close starego gniazda dotrze PO `beforeConnect` nowej próby (backoff krótszy niż zamknięcie transportu), jego `reason` zostanie zaklasyfikowany jako zdarzenie NOWEGO połączenia (np. stary WS_FORBIDDEN zatrzyma świeże połączenie, które jeszcze nie zawiodło; WS_TOKEN -> dodatkowy refresh). Wcześniej opóźniony close dawał tylko zbędne scheduleReconnect. Mitigacja: numeruj próbę (`attemptId` inkrementowany w `beforeConnect`, a w onWebSocketClose porównuj z id gniazda/`event.target`) albo ignoruj close, gdy `connectionState()==='CONNECTING'` i połączenie nie było jeszcze nawiązane. Ryzyko niskie, ale test "next attempt classified afresh" nie obejmuje tej kolejności.
- **websocket.service.ts:316-323** Ścieżka reason dla `OTHER` (WS_INTERNAL, fallback każdego 1002) ustawia stan `ERROR` (baner offline) i pomija `halted`/DISCONNECTED, w przeciwieństwie do zwykłego dropu. Zmiana zachowania dla niezdekodowanej ramki / 1002 z innego powodu. Akceptowalne (to ten sam efekt co ERROR bez kodu), ale warto wiedzieć; test `close with WS_INTERNAL` to pokrywa.
- **spec** Brak testu dla zdublowanego `noteConnectionEnded` w ścieżce TOKEN przez close (loop guard FE-173: stabilne połączenie >= STABLE_CONNECTION_MS zamknięte z reason WS_TOKEN_* nie powinno sumować `tokenRefreshTried`). Logika jest poprawna (handleStompError(TOKEN) sam wywołuje noteConnectionEnded, a wyjątek `!== 'TOKEN'` unika podwójnego), ale bez testu regresyjnego łatwo ją zepsuć. Dodaj: connectedAt stabilny -> close('WS_TOKEN_EXPIRED') -> drugi cykl dostaje nowy refresh.

### Nit
- **classifyStompError** i **classifyCloseReason** duplikują lookup `Object.hasOwn(WS_ERROR_CODE_KIND, ...)`; wyciągnij `kindOfCode(code)`.
- Komentarz "TOKEN ends the connection itself" - dobry; dodaj, że ERROR+close TOKEN wywołuje `noteConnectionEnded` dwa razy (drugi no-op).

### Weryfikacje (bez uwag)
- Dedup ERROR+close: `errorHandled` ustawiane w onStompError i w ścieżce reason; testy dla token (jeden refresh) i forbidden. ERROR z kodem ma pierwszeństwo przed innym reason.
- Brak podwójnego refreshu: `renewSession` używa współdzielonego single-flight `auth.refresh()`; `halted=true` blokuje zwykły retry w kolejnym close.
- Exact match po `trim()`, `Object.hasOwn` (test 'toString' chroni przed prototypem); nieznany/pusty reason -> null -> dotychczasowy plain drop.
- FE-172: usunięcie `classifyByMessageText` zgodne z BE-236 N1 (stały message); ERROR bez code -> OTHER/reconnect z backoffem. Ryzyko rolling-deploy ze starym backendem (bez code) świadomie zaakceptowane - upewnij się, że BE-236 jest wdrożone na wszystkich instancjach przed wydaniem FE.

### Positive Observations
- Testy przepisane na kody zamiast tekstów, osobny `describe` FE-182 z `it.each` dla reasonów nieznanych/pustych.

### Summary
⭐⭐⭐⭐ (4/5) - poprawna, dobrze przetestowana zmiana; jedyne realne ryzyko to opóźniony close starego gniazda klasyfikowany w nowej próbie połączenia.

## Re-review: FE-182 + FE-172 — 2026-12-04

`ng test --include websocket.service.spec.ts` - 86/86 zielone.

- Stale close: `onWebSocketClose` ignoruje zdarzenie, gdy `event.target !== client.webSocket` (przy braku `target` zachowanie jak dotąd) - domyka opisany wyścig; test na dokładną kolejność dodany.
- Testy FE-173 na ścieżce close-reason TOKEN, wspólny `kindOfCode`, komentarz OTHER->ERROR - zaadresowane.
- Nit: guard działa tylko gdy `client.webSocket` istnieje; zdarzenia bez `target` (stare mocki) nie są filtrowane - w produkcji stompjs zawsze ustawia target.

### Summary
⭐⭐⭐⭐⭐ (5/5) - wszystkie uwagi zaadresowane, można mergować.

---

## Review: FE report channel filters (BE-201) — 2026-12-04

Zakres: `report.model.ts` (+spec), `reports.service.channel.spec.ts`, `contacts-report.component.{ts,html}`, `reports-placeholder.component.{ts,html,scss}`, `contact.service.ts`, i18n (en/pl/de/uk). Uruchomiono: `report.model.spec.ts` + `reports.service.channel.spec.ts` - 7/7 zielone.

### Blocker
_None identified._

### Major
_None identified._

### Minor
- **contacts-report.component.ts:164-167 / reports-placeholder.component.ts:147-150** Sanityzacja `toReportChannel(params['channel'])` odbywa sie przy patchowaniu formularza z URL, ale `queryParams['channel'] = v.channel` (contacts-report.ts:204) czyta juz wartosc z formularza - spojne. Jednak uzytkownik z zakladka `?channel=CHAT` dostaje po cichu "wszystkie kanaly" bez zadnej informacji (lista pokazuje wszystko, a URL nadal zawiera `channel=CHAT` do pierwszego odswiezenia filtra). Fix: po sanityzacji zsynchronizowac URL (`router.navigate(..., { replaceUrl: true })`) albo pokazac toast; w najmniejszej wersji - zignorowac.
- **Brak specow komponentow** `contacts-report` i `reports-placeholder` (w katalogach nie ma `*.spec.ts`), wiec sanityzacja URL, mapowanie rodzin w badge'ach (`isSocial`, `channelFamily`, `channelLabelKey`) i klasa `--call` -> PHONE sa pokryte tylko posrednio przez `report.model.spec.ts`. Dodaj spec: `?channel=CHAT` -> pusty select; wiersz `SOCIAL_WHATSAPP` -> klasa `channel-badge--social` i etykieta "Social Media".
- **reports-placeholder.component.html:~165** `[attr.aria-label]="'Kanal: ' + row.channel"` pokazuje surowa wartosc (np. `SOCIAL_WHATSAPP`) zamiast etykiety i jest zahardkodowane po polsku bez diakrytykow (powtarzajacy sie wzorzec, tu pre-existing). Fix: uzyc `channelLabelKey(row.channel) | transloco` + klucz i18n `supervisor.contactsReport.channelPrefix` jak w contacts-report.
- **contacts-report.component.ts:`getChannelLabel`/`isSocial`** Etykieta dla `SOCIAL_FACEBOOK/INSTAGRAM/WHATSAPP` jest teraz zawsze "Social Media" - tracona jest informacja o platformie w tabeli (wczesniej wyswietlano surowy kod `SOCIAL_FACEBOOK`, wiec to zmiana widoczna dla uzytkownika). Akceptowalne wg ticketu, ale rozwaz etykiety per platforma jako follow-up.
- **Select w reports-placeholder.component.html** `aria-label="Filtruj po kanale"` zahardkodowany obok `<label for>` - redundantny i nieprzetlumaczony; label wystarcza.

### Nit
- `ContactFilterParams.channel?: ReportChannel` w `agent/services/contact.service.ts` importuje typ z `features/supervisor/models` - zaleznosc feature agent -> supervisor. Lepiej przeniesc `ReportChannel`/`REPORT_CHANNELS` do `core/models` (bo `/api/contacts` jest wspoldzielone).
- `toReportChannel(v.channel) || undefined` przy buildowaniu filtrow jest podwojna sanityzacja (formularz juz zawiera tylko opcje z selecta); nieszkodliwe.

### Weryfikacja punktow z zadania
- **Sanityzacja URL**: `toReportChannel` zwraca `''` dla wszystkiego poza `PHONE|EMAIL|SOCIAL` (w tym `CALL`, `CHAT`, `SOCIAL_FACEBOOK`, nie-string) - poprawne, bo select oferuje tylko rodziny. Backend przyjmuje tez `SOCIAL_*`, wiec zakladka z `channel=SOCIAL_FACEBOOK` zostanie zignorowana (dopuszczalne).
- **Inne ekrany wysylajace CALL/CHAT**: grep po `frontend/src` - jedyni nadawcy parametru `channel` to `contact.service.ts:141` i `reports.service.ts:49`, oba typowane `ReportChannel`. `CALL`/`CHAT` zostaly tylko w typach agent desktop (`ContactType 'CHAT'` w `contact.model.ts:9`, `customer-profile.model.ts:13`) - swiadomie poza zakresem (follow-up), nie wysylane jako filtr. `agent-recovery.service.ts` tylko mapuje channel z odpowiedzi.
- **i18n parity**: `channelChat` usuniety w 4 jezykach; klucze `channelPhone/channelEmail/channelSocial` istnieja w en/pl/de/uk; brak pozostalych odwolan do `channelChat` w `src`/`public`. `reports-placeholder` korzysta z kluczy `supervisor.contactsReport.*` (krzyzowy namespace) - dziala, ale sprzega dwa ekrany.
- **Slug `validation-failed` vs `validation-error`**: FE nie ma logiki zalezne od sluga (brak odwolan w interceptorze/serwisach), wiec roznica nie ma wplywu; interceptor opiera sie na statusie/`detail`. Uwaga: eksporty CSV/XLSX raportow ida przez blob - przy 400 body jest Blobem, wiec komunikat walidacji nie zostanie wyswietlony (pre-existing, zmniejszone ryzyko, bo select nie wysle blednej wartosci).

### ✅ Positive Observations
- Jedno zrodlo (`REPORT_CHANNELS` -> typ unii -> opcje selecta), wiec literowka w kanale to blad kompilacji; `reportChannelFamily` czysto mapuje `SOCIAL_*`.
- Naprawiony ukryty blad: badge telefonu byl kluczowany na `'CALL'`, a backend zwraca `PHONE`.
- Usuniete martwe style `--chat` i klucze i18n we wszystkich 4 jezykach.

### Summary
⭐⭐⭐⭐ (4/5) — zmiana poprawna i spojna z backendem, bez regresji; do domkniecia brak specow komponentow dla sanityzacji URL/badge'y oraz drobne kwestie a11y/i18n (aria-label) i kierunek zaleznosci agent -> supervisor.

### Re-review: FE report channel filters (BE-201) — 2026-12-04

Testy (foreground, `ng test`): `report-channel.model.spec`, `reports.service.channel.spec`, specy obu komponentow - 4 pliki, 15/15 zielone. `filterChannelLabel` usuniety z kodu i i18n (brak odwolan).

**Blocker / Major:** _None identified._

**Weryfikacja poprawek**
- Stale `channel` -> `dropInvalidChannelFromUrl` z `replaceUrl` i `queryParamsHandling: 'merge'`: poprawnie; po usunieciu param jest `undefined`, wiec brak petli nawigacji (puste `channel=` tez jest czyszczone raz). Naprawione.
- `aria-label` badge'a: `channelPrefix` + etykieta rodziny (fallback surowa wartosc). Naprawione. Redundantny `aria-label` selecta usuniety. Naprawione.
- Typy w `core/models/report-channel.model.ts` (zaleznosc agent -> supervisor usunieta), podwojna sanityzacja usunieta (`const channel = toReportChannel(v.channel)`). Naprawione.
- Specy komponentow dodane dla obu stron. Naprawione.

**Nit:** `npx tsc -p tsconfig.app.json` zglasza tylko brak wygenerowanego `environments/version` (artefakt builda, niezwiazany ze zmiana). Etykieta platformy SOCIAL_* wciaz zbiorcza "Social Media" (swiadoma decyzja).

### Summary
⭐⭐⭐⭐⭐ (5/5) — wszystkie uwagi zaadresowane, testy zielone, brak regresji.

---

## Review: FE-185 + FE-184 (kanały: martwy CHAT, etykiety podkanałów social) — 2026-12-05

Zakres: `git diff -- frontend` w worktree `channel-followups` (36 plików frontendu: 32 w `src`, 4 i18n; +115/−153; backend poza zakresem). Weryfikacja: `npm run lint` 0 błędów (10 ostrzeżeń sprzed zmian), `format:check` OK, `npm test` 108 plików / 1509 testów zielone.

### 🐛 Bugs / Critical Issues
_None identified._ Brak referencji do usuniętych kluczy i18n (`chatPlaceholder*`, `tabChat`, `channels.CHAT`, `channelLabels.CHAT`) ani klas `--chat` / `.chat-placeholder` w `src` i szablonach. Dynamiczne klucze (`contactDetailModal.channelLabels.${…}`, `supervisor.customerDetail.channelLabels.${…}`, `channel-badge--` + `toLowerCase()`) sprawdzone: CHAT nie jest już produkowany (CHECK `chk_contact_channel` w V025 dopuszcza tylko PHONE/EMAIL/SOCIAL_*).

### ⚠️ Security Concerns
_None identified._

### 🏗️ Architecture / Pattern Violations
- **[Minor] `agent-desktop.component.scss:495-519`** Po usunięciu `.chat-placeholder` mixin `%contact-placeholder-base` nie ma już żadnego `@extend` (grep: tylko definicja), a nad nim został komentarz `// Chat placeholder`. Martwy SCSS dokładnie w duchu FE-185. Poprawka: usunąć placeholder wraz z komentarzem.
- **[Minor] `public/i18n/{pl,en,de,uk}.json:252` (`agent.desktop.tabLimitAsync`)** Komunikat dla agenta nadal mówi „limit 3 kontaktów chat/email" (PL/EN/DE/UK), choć to limit kart asynchronicznych EMAIL+SOCIAL, a CHAT nie istnieje. Użytkownik widzi nieprawdziwą nazwę kanału. Poprawka: „email/social" we wszystkich 4 językach (+ ewentualnie test treści).

### 🔧 Improvements & Suggestions
- **[Minor] `shared/components/contact-detail-modal/contact-detail-modal.component.ts:94,419` oraz `supervisor/pages/customers/customer-detail/customer-detail.component.ts:223`** `translate('…channelLabels.' + channel)` bez fallbacku: nieznany kanał (SOCIAL_FACEBOOK/INSTAGRAM/WHATSAPP już dziś, ewentualny stary CHAT w archiwum) wyświetla surową ścieżkę klucza. Ta zmiana nie pogarsza SOCIAL_*, ale usunięcie `channelLabels.CHAT` (poza listą ticketu) czyni ten sam efekt możliwym dla CHAT. Poprawka: fallback na surową wartość (`translated === key ? channel : translated`, jak w `getStatusLabel`) lub wykorzystanie `reportChannelLabelKey()` ze współdzielonego modelu — dałoby to spójne nazwy Facebook/Instagram/WhatsApp też w modalu i historii klienta (rozszerzenie FE-184).
- **[Minor] `customer-panel.component.html:165-169`** Klasa `cp__history-channel--{{ item.channel | lowercase }}` i `@switch (item.channel)` bez `@default`: kontakt o nieznanym kanale (np. `SOCIAL_FACEBOOK`, stary CHAT) dostaje badge bez tonu i pustą ikonę SVG (`aria-label` zostaje, więc dostępność nie cierpi). Wcześniej CHAT miał własny wariant. Poprawka: `@default` z ikoną neutralną lub normalizacja kanału (`SOCIAL_*` → `SOCIAL`) przed renderem; zawęzić typ `ContactHistoryItem.channel` świadomie albo zostawić `string`, bo wąski union nie odzwierciedla danych z API.
- **[Nit] komentarze z „chat"** `agent/services/contact.service.ts:107` („EMAIL or CHAT"), `incoming-call-alert.service.ts:26,367` („email / chat / social"), `recovery-overflow-notice.component.ts:149` („e-mail/social/chat"). Nie są logiką, ale AC1 mówi o braku martwych odniesień; dopisać do sprzątania w tym ticketcie. Komentarze „(e.g. CHAT)" w `contacts-report`/`reports-placeholder` oraz `report-channel.model.ts:3` są uzasadnione (CHAT = 400).
- **[Nit] `report-channel.model.ts` `reportChannelLabelKey`** Poprawne i czyste: sub-kanał → własny klucz, inne → rodzina, nieznany → `null` (wywołujący pokazują surową wartość). Nieznany `SOCIAL_TIKTOK` dostaje etykietę rodziny — udokumentowane testem. Jedna sugestia: klucze etykiet duplikują się z `REPORT_CHANNEL_OPTIONS`; wystarczy komentarz, że nowy podkanał wymaga wpisu w obu miejscach.
- **[Nit] `reports-placeholder.component.html:164-166` / `contacts-report.component.html:226-228`** Klasy tonu badge liczone raz po rodzinie, raz po `=== 'PHONE'` — niespójne (sprzed zmiany), bez wpływu na FE-184; do ujednolicenia przy okazji.
- **[Nit] CSV `contacts-report.component.ts:~325`** eksport dalej zapisuje surowe `c.channel` (nie etykietę) — spójne z R2 FE-184 (ta sama wartość co backend), więc OK; warto tylko zanotować, że eksport nie zmienia się razem z etykietami tabeli.

### ✅ Positive Observations
- Diff bez szumu Prettiera: zmiany w liniach wyłącznie związane z CHAT/FE-184; `format:check` czysty; w nowych liniach brak literałów hex (usunięte `#dcfce7/#15803d` w `customer-panel.component.scss` to tylko wycięty wariant `--chat`); tokeny `var(--…)` bez zmian.
- Recovery: `toContactType('CHAT')` → `null` → `park(item, 'UNSUPPORTED_CHANNEL')` (klucz i18n „kanał nieobsługiwany" istnieje w 4 językach), dołożony test negatywny z asercją na overflow — nieznany kanał nie gubi kontaktu i nie dostaje karty; obsługa nieznanego kanału nie pogorszyła się (R1/R2 z ticketu spełnione).
- Testy FE-184 sprawdzają tekst badge, klasę social i `aria-label` („Kanał: WhatsApp") dla trzech podkanałów, gołego SOCIAL i PHONE; test jednostkowy helpera obejmuje `null`, `FAX`, `SOCIAL_TIKTOK`. Parytet i18n pl/en/de/uk zachowany (klucze usunięte i dodane symetrycznie, test parytetu zielony). Filtr kanału bez zmian zgodnie z decyzją BE-201.
- Usunięto test placeholdera CHAT razem z funkcjonalnością, wraz z nieużywanym importem `ContactTabStore`.

### Summary
⭐⭐⭐⭐ (4/5) — poprawny, dobrze przetestowany refactor bez blockerów i bez szumu formatowania; do domknięcia drobne resztki (martwy `%contact-placeholder-base`, tekst „chat/email" w `tabLimitAsync`, komentarze) oraz brak fallbacku etykiety kanału w modalu/historii klienta.

---

## Re-review: FE-185 + FE-184 — 2026-12-05

Weryfikacja: `npm run lint` 0 błędów, `format:check` OK, `npm test` 108 plików / 1512 testów zielone. Brak referencji do `getChannelIcon`, `LowerCasePipe`/`lowercase` w customer-panel, `%contact-placeholder-base` ani "chat/email" w `src` i i18n.

### Status poprzednich uwag
- Martwy `%contact-placeholder-base`: usunięty. OK.
- `tabLimitAsync`: "email/social" w 4 językach. OK.
- Fallback etykiety kanału (modal, customer-detail, customer-panel): `resolveChannelLabel` — kolejność własny namespace, potem `reportChannelLabelKey`, potem surowa wartość. Gdy namespace ma klucz (PHONE/EMAIL/SOCIAL/VOICE), zwracany jest dokładnie dotychczasowy tekst, więc istniejące etykiety się nie zmieniają. SOCIAL_* dostaje Facebook/Instagram/WhatsApp zamiast surowego klucza. Zabezpieczone testami `resolveChannelLabel`.
- customer-panel: `channelTone()` po rodzinie, `@default` z neutralną kropką, usunięte `getChannelIcon` i `LowerCasePipe`. Test sprawdza klasy `--social/--phone/--other`. OK.
- Nity (komentarze "chat", wskazówki przy `REPORT_CHANNEL_OPTIONS` i `SOCIAL_SUBCHANNEL_LABEL_KEYS`): wprowadzone.

### 🐛 Bugs / Critical Issues
_None identified._

### 🏗️ Architecture / Pattern Violations
- **[Nit] `core/models/report-channel.model.ts` (`resolveChannelLabel`)** Funkcja przyjmuje `translate` jako callback, jest czysta i bez zależności od Angulara, więc nie łamie modelu; nazwa pliku sugeruje jednak "raporty", a używają jej teraz agent, modal i customer-detail. Opcjonalnie przenieść do `core/models/channel-label.ts` z reeksportem (bez pilności).

### 🔧 Improvements & Suggestions
- **[Minor] `customer-panel.component.scss:~327-352` (`--other`)** Klasa `cp__history-channel--other` nie ma stylu: kafelek bez tła, kropka `currentColor` dziedziczy kolor tekstu rodzica. Kontrast kropki wobec tła panelu jest więc wystarczający (tekst podstawowy), ale element jest wizualnie niespójny z kafelkami phone/email/social, a przy wymuszonym kolorze rodzica może się zlać. To czysto dekoracyjna ikona (`aria-hidden`) z poprawnym `aria-label`, więc WCAG 1.1.1/1.4.11 nie jest naruszone. Poprawka: dodać wariant `&--other { background: var(--surface-2); color: var(--text-muted); }` (tokeny wg DESIGN.md, bez hex) i sprawdzić kontrast ≥3:1 dla grafiki.
- **[Nit] `resolveChannelLabel`** Jeśli `translate` zwróci pusty string lub klucz, funkcja przechodzi dalej — poprawne. Warto zostawić komentarz, że opiera się na zachowaniu Transloco "brak klucza = zwrot klucza" (to samo założenie co `getStatusLabel`).

### ✅ Positive Observations
- Zmiana jest zwarta, bez dryfu zakresu; jedna funkcja zastępuje trzy lokalne `translate(...)` i usuwa surowe ścieżki kluczy w UI.
- Testy pokrywają ścieżki: klucz własny, podkanał, fallback do surowej wartości, ton `--other` w customer-panel.

### Summary
⭐⭐⭐⭐½ (4.5/5) — wszystkie uwagi zaadresowane poprawnie i bez regresji etykiet; do domknięcia tylko brakujący neutralny styl wariantu `--other`.

---

## Review: FE-181 (pozostałości FE-179/FE-180) — 2026-12-05

Weryfikacja: `npm run lint` 0 błędów (10 ostrzeżeń no-console, nie z tego diffu), `format:check` OK, `npm test` 110 plików / 1545 testów zielone, `nginx -t` (nginx:1.26-alpine) OK. Zakres: punkty (a)-(f) z ticketu.

### 🐛 Bugs / Critical Issues
- **[Major] `app-update.service.ts` (`requestReload`/`confirmingReload`, ~l.76-121)** Stan potwierdzenia nigdy nie wygasa ani nie jest weryfikowany ponownie. Gdy rozmowa się skończy (albo formularz zostanie zapisany) po pierwszym kliknięciu, baner dalej straszy „przerwie trwającą rozmowę", a przycisk to „Odśwież mimo to". Kolejne kliknięcie przeładuje, ale komunikat jest już nieprawdziwy. Poprawka: `confirmingReload` jako `computed`/efekt zależny od `isReloadBlocked() || hasUnsavedInput()` (blockery to zwykłe funkcje, więc sensowniej sprawdzać przy każdym kliknięciu i dodatkowo zerować flagę timerem ~10 s), albo w `requestReload` przy flagi=true ponownie sprawdzić blockery i jeśli zniknęły, od razu przeładować.
- **[Minor] `app-update-banner.component.ts` (przycisk ×, ~l.30-40) + `dismiss()`** W trybie potwierdzenia przycisk z etykietą „Anuluj odświeżenie" wywołuje `dismiss()`, czyli zamyka cały baner (`updateAvailable=false`). Użytkownik, który się rozmyślił, traci informację o nowej wersji do następnego błędu chunka. Etykieta obiecuje coś węższego niż robi kod; test to utrwala (`updateAvailable` false). Poprawka: osobna metoda `cancelReload()` zerująca tylko `confirmingReload` (baner wraca do „Odśwież"); „Zamknij komunikat" zostaje wyłącznie w trybie normalnym.
- **[Minor] `app-update-banner.component.ts` (przycisk akcji)** Dwuklik (albo ponowne kliknięcie w tym samym miejscu, bo przycisk zmienia tylko tekst) natychmiast potwierdza i przeładowuje, czyli zabezpieczenie jest łatwe do obejścia przez odruch. Poprawka: ignorować kolejne kliknięcie przez ~400-500 ms od wejścia w potwierdzenie albo przenieść fokus na „Anuluj" (bezpieczniejszy domyślny wybór).

### ⚠️ Security Concerns
_None identified._ Nagłówki: `nginx-spa.conf` nie ma dziś `add_header` na poziomie `server`, więc nowy `location ^~ /i18n/` nic nie wyłącza z dziedziczenia (CSP/HSTS ustawia warstwa wyżej — sprawdź, czy nie ingress/proxy przed kontenerem; w tym repo `Dockerfile.frontend` kopiuje tylko ten plik). Komentarz w pliku o pułapce `add_header` jest trafiony; warto go rozszerzyć o `/i18n/`.

### 🏗️ Architecture / Pattern Violations
- **[Minor] `features/agent/services/dial-cooldown.ts`** Klasa jest używana przez supervisora (`import ../../../../../features/agent/...`), czyli import cross-feature (ten sam wzorzec co `mapManualCallError`). Przenieść oba do `shared/` lub `core/` przy najbliższej okazji (nie blokuje).
- **[Minor] `dial-cooldown.ts` — brak własnego specu** Cała logika (restart `start()` w trakcie, wyczyszczenie interwału na `onDestroy`, zejście do 0 i `clear()`, deadline vs. tick) jest testowana tylko pośrednio przez spec supervisora. Brak testu wycieku: „po destroy komponentu nie zostaje aktywny interwał" (`vi.getTimerCount() === 0`). Dodać `dial-cooldown.spec.ts` na fake timers.
- **[Nit] `dial-cooldown.ts:17-27`** `start()` po `onDestroy` założyłby nowy interwał bez właściciela. W obu komponentach chroni to `takeUntilDestroyed` w `callRecord`, więc ryzyko teoretyczne, ale tani guard (`destroyed` flaga) zamyka klasę.

### 🔧 Improvements & Suggestions
- **[Minor] `app-update.service.ts` `hasUnsavedInput` (~l.157-166)** Fałszywe trafienia: `input.ng-dirty` obejmuje także pola filtrów/wyszukiwarek (dirty po wpisaniu), a wstępnie wypełniony edytor `contenteditable` (np. cytat odpowiedzi w `email-contact.component.html:259`, `adhoc-email-modal.component.html:236`) blokuje reload mimo braku zmian użytkownika. Konsekwencja jest łagodna (baner zamiast auto-reloadu, zgodnie z komentarzem), ale reload jest wtedy zawsze ręczny na stronie e-mail; zaakceptowalne, warto odnotować w tickecie. Brak trafień dla ukrytych/zamkniętych komponentów jest poprawny, bo `@if`/`@defer` nie trzyma ich w DOM; natomiast elementy w `<dialog>` zamkniętym, ale wyrenderowanym, i `hidden`/`display:none` będą liczone (DOM-only) — dodać `:not([hidden])` nie ma sensu bez `checkVisibility()`, więc zostawić i udokumentować.
- **[Minor] `hasUnsavedInput`** Selektor `[contenteditable="true"]` pomija `contenteditable=""`, `contenteditable` bez wartości i `plaintext-only` (też edytowalne). Użyć `[contenteditable]:not([contenteditable="false"])`. Koszt dwóch `querySelectorAll` jest pomijalny (wywoływane tylko przy błędzie chunka i kliknięciu), więc bez obaw o wydajność.
- **[Minor] `campaign-contacts.component.html:~172-195` (fokus)** `[disabled]="callingRecordId() !== null"` nadal jest ustawione w trakcie żądania, więc przycisk, który wywołał błąd, w części przeglądarek traci fokus zanim zacznie się cooldown; `aria-disabled` zachowuje fokus tylko w samym cooldownie. Kryterium „fokus zachowany" jest więc spełnione połowicznie. Poprawka: w trakcie żądania też użyć `aria-disabled` + guard w `callRecord` (już jest) zamiast `disabled`, albo po `finalize` przywrócić fokus na przycisk wiersza (`recordId`). Dotyczy także panelu agenta (zachowanie sprzed zmiany, nie regresja).
- **[Minor] Dostępność odliczania** Plusem: tekst „N s" jest `aria-hidden`, a `aria-label` zmienia się co sekundę bez regionu `aria-live`, więc czytnik nie jest spamowany. Minus: zmiana nazwy sfokusowanego przycisku bywa w NVDA/JAWS doczytywana, a ogłoszenie początku pauzy opiera się wyłącznie na toaście ostrzeżenia. Rozważyć stały `aria-label` w trakcie pauzy („Wybieranie wstrzymane, spróbuj za chwilę") i jeden komunikat na starcie, a licznik zostawić tylko wizualnie.
- **[Minor] Supervisor: cooldown jest globalny dla wszystkich wierszy** (jeden `DialCooldown` na komponent, przyciski w każdym wierszu liczą w dół jednocześnie i każdy ma własny `aria-label` odświeżany co sekundę). To poprawne semantycznie (blokada agenta jest per konto), ale przy 50-100 wierszach to 50-100 aktualizacji DOM/s; sensowne jest ograniczenie renderu licznika do wiersza, który wywołał błąd, a pozostałym dać tylko `aria-disabled` bez licznika.
- **[Nit] `nginx-spa.conf:11-17`** `try_files $uri =404` jest domyślnym zachowaniem prefiksowego location ze `root`, ale zmiana jest dobra: brakujący `/i18n/xx.json` zwraca 404 zamiast `index.html` z 200 (wcześniej Transloco dostawał HTML i błąd parsowania). `^~` jest poprawne (regex `\.(js|css|...)$` nie obejmuje `.json`, więc konfliktu nie ma). `gzip` działa (`application/json` jest na liście), ETag/Last-Modified domyślnie włączone, więc `no-cache` daje 304. Dodać do komentarza, że `/i18n/` bez końcowego `/` spada do SPA fallback (bez znaczenia, nikt tak nie woła).
- **[Nit] Testy `app-update.service.spec.ts`** Test (f) sprząta `document.body.innerHTML` na końcu, ale nie w `finally`/`afterEach`; przy nieudanej asercji zaśmieci kolejne testy. Przenieść do `afterEach`. Brak testu „blokada znika między kliknięciami" (patrz Major wyżej) oraz asercji, że `requestReload` w trybie potwierdzenia nie przeładowuje po `dismiss()`.
- **[Nit] i18n** Parytet 4 języków zachowany (`confirmMessage/confirmRefresh/cancel`), forma bezosobowa/bezpośrednia spójna z resztą. PL: „Odświeżyć mimo to?" OK. Diakrytyki poprawne.

### ✅ Positive Observations
- (d) świadomie bez rozróżnienia 503 proxy vs problem+json: decyzja zgodna z zasadą właściciela (wynik nieznany = nie dzwonić ponownie), z testem i komentarzem — słuszne, bo content-type łatwo podrobić/utracić przez proxy.
- Przepięcie panelu agenta na `DialCooldown` jest behawioralnie równoważne (ten sam deadline, ten sam interwał 500 ms, ta sama kolejność: start cooldownu przed toastem); testy FE-180 zielone bez zmian. Kolejność pól (`destroyRef` przed `new DialCooldown(...)`) poprawna w obu komponentach.
- `callRecord` guarduje po `cooldownSeconds() > 0`, więc `aria-disabled` nie jest jedyną blokadą; test sprawdza brak żądania i brak automatycznego ponowienia.
- `manual-call-error.spec.ts` pokrywa granice `parseRetryAfterSeconds` (0, ujemne, ułamek, data HTTP, limit 30) niezależnie od komponentów.
- Nginx: `nginx -t` przechodzi, `^~` poprawnie wybrane, komentarz o pułapce `add_header`.

### Summary
⭐⭐⭐⭐ (4/5) — poprawny, zwarty zakres z dobrymi testami i bez regresji panelu agenta; do poprawy przed zamknięciem głównie stan potwierdzenia reloadu (nieaktualny komunikat po zniknięciu blokera, „Anuluj" zamyka cały baner, podatność na dwuklik) oraz brak specu `DialCooldown` i niepełne zachowanie fokusu.

---

## Re-review: FE-181 — 2026-12-05

Weryfikacja: `npm run lint` 0 błędów (10 ostrzeżeń no-console spoza diffu), `format:check` OK, `npm test` 111 plików / 1553 testy zielone. Brak odwołań do usuniętego klucza `callRetryIn` (tylko `callPaused`, parytet pl/en/de/uk OK, stary import `agent/services/manual-call-error` nigdzie nie został).

### Status poprzednich uwag
- Major (nieaktualne potwierdzenie): naprawione — `requestReload` przy każdym kliknięciu sprawdza blokery (brak blokad → reload od razu), TTL 10 s zerowany przez `cancelReload()`. OK.
- × w trybie potwierdzenia: `cancelReload()`, baner zostaje. OK. Ponowne kliknięcie „Odśwież" po anulowaniu wchodzi w potwierdzenie od nowa (timer czyszczony, `confirmEnteredAt` ustawiany ponownie) — spójne.
- Dwuklik: 500 ms okna ignorowania. OK.
- `aria-disabled` zamiast `disabled`: klawiatura (Enter/Space) i klik nadal wywołują `callRecord`, ale blokują go guardy (`callingRecordId`, `cooldownSeconds`, w panelu agenta także `isAvailable`). Przyciski są `type="button"`, poza `<form>`, więc submit nie wchodzi w grę. W panelu agenta `[disabled]="!isAvailable()"` zostaje (świadomie). OK.
- Stały `aria-label` (`callPaused`), licznik tylko w wierszu z 503 (`cooldownRecordId`), przeniesienie do `shared/utils` z `dial-cooldown.util.spec.ts` i guardem `destroyed`: OK.

### 🐛 Bugs / Critical Issues
_None identified._

### 🔧 Improvements & Suggestions
- **[Minor] `app-update.service.ts` konstruktor (listener `input`)** Listener na `document` w fazie capture nigdy nie jest zdejmowany. Dla serwisu `providedIn: 'root'` w aplikacji to akceptowalne (życie = życie strony), a koszt to jedno `closest()` na zdarzenie `input` (pomijalny). Problem jest w testach: każdy `TestBed.resetTestingModule()` tworzy nowy serwis i dokłada kolejny listener na ten sam globalny `document` (wyciek między testami, test (f) robi to w pętli). Poprawka: `inject(DestroyRef).onDestroy(() => doc.removeEventListener('input', handler, true))` z nazwaną funkcją.
- **[Minor] `app-update.service.ts` (`confirmTimer`)** Timer 10 s nie jest czyszczony przy destroy serwisu (tylko w testach istotne) i przy ścieżce „blokady zniknęły → `reload()`" po wcześniejszym `cancelReload` nie ma stale timera — OK; przy `dismiss()` czyszczony. Wystarczy dopisać cleanup w tym samym `onDestroy`.
- **[Minor] `hasUnsavedInput` + `editedEditors`** Edytor liczy się dopiero po zdarzeniu `input`, więc kopia robocza przywrócona programowo (np. z autozapisu/localStorage) nie blokuje auto-reloadu — świadomy kompromis, wart jednej linijki w komentarzu. `data-reload-safe` nie jest nigdzie użyty (martwy punkt rozszerzenia); dodać go na polach filtrów list albo usunąć do czasu użycia.
- **[Nit] `campaign-contacts.component.ts`** `cooldownRecordId` nie jest zerowane po końcu odliczania; bez skutku (warunek wymaga `cooldownSeconds() > 0`), ale czytelniej zerować razem z licznikiem.
- **[Nit] Stan „w trakcie żądania" z `aria-disabled`** Czytnik nie dostaje już natywnego „niedostępny" na pozostałych wierszach w trakcie żądania, tylko `aria-disabled`; to poprawne, a wiersz wywołujący ma `aria-busy`.

### ✅ Positive Observations
- Wszystkie poprzednie uwagi (Major + 3 Minor + nity) zaadresowane, każda z testem; brak dryfu zakresu.
- Guardy w `callRecord` pokrywają `aria-disabled` w obu komponentach, więc nie ma obejścia przez klawiaturę.
- Styl `[aria-disabled='true']` spójny z `:hover:not(...)`; kontrast wiersza z cooldownem zachowany.

### Summary
⭐⭐⭐⭐½ (4.5/5) — poprawki są kompletne i poprawne, bez blockerów; do domknięcia drobny cleanup listenera `input`/timera w `onDestroy` serwisu (głównie dla izolacji testów).

---

## Review: FE-155 (odporność klienta WebSocket) — 2026-12-05

Zakres: `core/services/websocket.service.ts` (+spec), `agent-desktop.component.ts` + 5 specow, `supervisor-dashboard.component.html` (gałąź `feature/fe-155-be-274-ws-heartbeat`, zmiany niezacommitowane). Zgodność z BE-274 sprawdzona (`WebSocketConfig`, `application.yml`, `04-backend.md`, `nginx-local-demo.conf`). Weryfikacja: `npm run lint` 0 błędów (10 istniejących ostrzeżeń), `format:check` OK, `npm test` 109 plików / 1526 testów zielone. Bez weryfikacji w przeglądarce.

### 🐛 Bugs / Critical Issues
_Brak blokerów._ Zweryfikowane i poprawne:
- `heartbeatOutgoing=30000` / `heartbeatIncoming=10000` / `heartbeatToleranceMultiplier=3` zgodne z CONNECTED `heart-beat:10000,30000` (stompjs 7.3.0 `stomp-handler.js`: pinger co `max(30000, sy=30000)`, ponger co `max(10000, sx=10000)`, zamknięcie po `delta > 30 s`, czyli realnie 30-40 s). Serwer zamyka po 90 s ciszy klienta = 3 pingi zapasu. `sx=0` wyłącza kontrolę (stary backend bez pętli rozłączeń).
- Zamknięcie przez ponger idzie ścieżką `onWebSocketClose` → `noteConnectionEnded` → `scheduleReconnect` (test z prawdziwym `Client` i fałszywym socketem to potwierdza).
- Nazwy pól payloadu (`messageId`, `agentId`, `status`, `statusSince` jako ISO string przy `write-dates-as-timestamps: false`) zgodne z backendem.

### ⚠️ Security Concerns
_None identified._

### 🏗️ Architecture / Pattern Violations
- **[Major] Odpowiedź na pytanie agenta o `CALL_INCOMING` / `CONTACT_ASSIGNED` (`incoming-call-alert.service.ts:171-205`, `:342-364`, `contact-tab.store.ts:191` `openTab`)** Zdublowane zdarzenia bez klucza NIE są w pełni bezpieczne:
  - `CALL_INCOMING` (`handleCallIncoming`): drugi egzemplarz trafia w `applyEnrichedDataIfTabExists` (istnieje karta PHONE o tym contactId) i tylko aktualizuje nazwę: brak drugiej karty/dzwonka. OK dopóki karta istnieje. Jeśli karta została już zamknięta (zakończona rozmowa, ACW zapisane), spóźniony duplikat otwiera nową kartę i uruchamia dzwonek dla zakończonego połączenia.
  - `CONTACT_ASSIGNED` PHONE (`handleContactAssigned`): brak jakiegokolwiek sprawdzenia istnienia. `openTab` nie deduplikuje po `contactId`, a `softphoneService.incomingCall` bezwarunkowo ustawia sesję na `RINGING` (`softphone.service.ts:336`), więc duplikat w trakcie rozmowy dałby drugą kartę i zresetowanie sesji ACTIVE → RINGING plus dzwonek. Gałąź async (`handleAsyncContactAssigned`) ma `exists` i jest idempotentna.
  - Ocena: to luka istniejąca przed FE-155, a głównym źródłem duplikatów było podwójne subskrybowanie (teraz naprawione) oraz re-delivery z `ContactAssignmentMonitor`. Nie blokuje FE-155, ale warto założyć OSOBNY ticket (P2, S): idempotentny `handleContactAssigned` (guard `tabs().some(contactId)` lub aktywna sesja softphone dla tego contactId, jak w gałęzi async) i guard w `handleCallIncoming` na zamknięty contactId (`ContactTabStore.closedLog` już istnieje). Nie dodawać klucza dedupe dla tych typów w `wsEventDedupeKey` (po `contactId`): wzbogacone drugie `CALL_INCOMING` jest legalne i musi przejść.

### 🔧 Improvements & Suggestions
- **[Minor] `websocket.service.ts:~355` (konfiguracja klienta) — `heartbeatStrategy`** Nie ustawiono (domyślnie `TickerStrategy.Interval`). Pinger klienta to `setInterval` w wątku strony: w ukrytej karcie (intensive throttling Chrome, ~1 timer/min po 5 min) ping idzie co ~60 s, czyli zapas względem progu 90 s to tylko ~30 s (jeden zgubiony/opóźniony ping = zamknięcie sesji agenta z aplikacją w tle). Ponger (`setInterval`) nie ma wariantu Worker w 7.3.0, ale on tylko opóźnia wykrycie (ramki serwera i tak aktualizują `_lastServerActivityTS`). Poprawka: rozważyć `heartbeatStrategy: TickerStrategy.Worker` (pinger w workerze, bez throttlingu); w repo nie ma CSP (`grep` po nginx i `index.html` pusty), ale gdyby CSP doszło, Worker z blob wymaga `worker-src blob:`. Sprawdzić w przeglądarce (karta w tle >10 min) przed decyzją; udokumentować wybór w komentarzu przy stałych.
- **[Minor] `websocket.service.ts:~528` `unregisterTopic`** Mapa `subscriptions` per sesja pozwala dziś bezpiecznie anulować uchwyt (anulowanie dotyczy bieżącej sesji; mapa jest czyszczona przy zmianie sesji). Zostawianie żywej subskrypcji do rozłączenia (zdarzenia dalej płyną do `events$`, wyciek do końca sesji) jest teraz zbędne. Propozycja: `unregisterTopic` robi `this.subscriptions.get(d)?.unsubscribe()` + `delete`. Brak wycieku między sesjami (map czyszczona w `onConnect`/`disconnect()`; logout→login OK, `disconnect()` czyści `subscriptions`, `deduper`, `_extraTopics`) — to uwaga o czystości, nie o błędzie.
- **[Minor] `websocket.service.ts:~374` `resetSubscriptions(this.connectedAt !== null)`** Poprawne (UNSUBSCRIBE idzie przed ponownym subskrybowaniem, więc restart `sub-0` nie anuluje nowych; sprawdzone w kodzie stompjs), ale zależy od niejawnej inwariantu "`connectedAt` jest null po zakończeniu sesji" (`noteConnectionEnded` na każdej ścieżce, w tym TOKEN i zignorowane zamknięcie starego klienta). Nawet przy złamaniu inwariantu skutek jest łagodny (zbędny UNSUBSCRIBE na pustej sesji). Dodać do komentarza, że kolejność "reset przed subscribe" jest kluczowa, i test na nią (patrz niżej).
- **[Minor] `wsEventDedupeKey` (`websocket.service.ts:~73-92`) — `AGENT_STATUS_CHANGED`** Klucz `agentId+status+statusSince` nie zawiera `reason` (BE-210, np. `PRESENCE_TIMEOUT`) ani `statusSince` jest pochodną DB. A→B→A: `statusSince` różni się przy każdej zmianie, więc nic nie ginie; różni agenci: `agentId` w kluczu, OK. Ryzyko pozostaje tylko wtedy, gdy backend wyśle ten sam status z tym samym `statusSince`, ale inną `reason` (kolejne zdarzenie z innym powodem zostanie zgubione). Dodać `reason ?? ''` do klucza (tanie, bezpieczne) albo potwierdzić w BE, że to niemożliwe.
- **[Minor] Testy — `websocket.service.spec.ts` (blok `heartbeat`, ~linia 81 diffu)** Test "heartbeat" sprawdza tylko wartości konfiguracji na mocku klienta. Test z prawdziwym `Client` i `FakeSocket` (dobry pomysł, fałszywy zegar poprawnie użyty) sprawdza tylko stronę odbiorczą; `FakeSocket.send()` ignoruje ramki, więc nie ma asercji, że klient FAKTYCZNIE wysyła `\n` co 30 s (to jest druga połowa kontraktu z BE-274: bez tego serwer zamknie sesję po 90 s). Dodać: zapis ramek w `FakeSocket.send`, po CONNECTED z `heart-beat:10000,30000` przesunąć zegar o 30 s i oczekiwać `'\n'`; oraz asercję nagłówka `heart-beat:30000,10000` w ramce CONNECT. Dodać też przypadek `heart-beat:0,0` (brak zamknięcia po długiej ciszy).
- **[Minor] Testy — `displayState` w komponentach** `supervisor-dashboard.component.html` przeszedł na `displayState()`, ale nie ma testu banera w komponencie nadzorcy (ani debouncowanego `isOffline` w agent-desktop z prawdziwym serwisem); mocki `displayState` w 5 specach tylko dopasowują typ. Dodać jeden test supervisora (`displayState` DISCONNECTED → baner `role="status"`, FORBIDDEN → `role="alert"`).
- **[Nit] `supervisor-dashboard.component.html:3-4` i `agent-desktop.component.ts:~162`** Mieszanie źródeł: `isTerminal()`/`renewingSession()` czytają surowy stan, a treść banera `displayState`. W praktyce różnica trwa <= 1,5 s i terminalne stany są natychmiastowe (poprawnie: `setState` omija debounce), więc bez skutku, ale warto dodać jeden komentarz przy `isTerminal`, albo wystawić `displayTerminal` obok `displayState`.
- **[Nit] `setState` (`websocket.service.ts:~766`)** Timer czyta `connectionState()` w chwili odpalenia, więc może pokazać `CONNECTING` bez wcześniejszego `DISCONNECTED` ("łączenie..." zamiast "utracono połączenie"): zachowanie sensowne, ale nieopisane w Javadoc `displayState`. Timer nie ma cleanupu przy zniszczeniu serwisu (root, żyje z aplikacją) i `disconnect()`/każdy stan nieprzejściowy go czyści; setTimeout poza strefą jest zgodny z zoneless (zapis signala).
- **[Nit] `TASKS-FRONTEND.md`** Wiersz FE-155 (linia ~123) nadal ⬜, a wpis FE-152 już odwołuje się do "FE-155 ✅"; zaktualizować po zamknięciu ticketu. W `application.yml` komentarz BE-274 zaleca "incoming 20000": klient ma 10000 (poprawnie, 10 s = `sx`), więc zaktualizować komentarz po stronie BE.
- **[Nit] Prettier/konwencje** Format OK, standalone/signals zachowane (`displayState` jako `asReadonly()`, brak BehaviorSubject), brak nowych ostrzeżeń lint w zmienionych plikach.

### ✅ Positive Observations
- `EventDeduper`: ograniczony (500 kluczy + okno 5 min), kolejność wstawiania jako LRU, odświeżanie wygasłego klucza przesuwa go na koniec; `clear()` przy `disconnect()` zapobiega przeciekowi między tenantami/logowaniami.
- `subscribeOnce` + mapa per sesja eliminuje podwójne handlery (przyczynę duplikatów) bez ryzyka anulowania nowej subskrypcji przez stary uchwyt `sub-0`; komentarz wyjaśnia dlaczego.
- Pojedynczy zapis `connectionState` przez `setState`, debounce tylko w stronę "pogorszenia", wszystko inne natychmiast; logika (`isDown`, fallback na polling, `ngOnInit` supervisora) celowo zostaje na surowym stanie, co jest zgodne z wymaganiem.
- Kontrakt `onReconnect` z FE-152 opisany w komentarzu; brak drugiego sygnału, więc resync nie odpala się podwójnie.
- Testy używają fałszywego zegara, a test martwego łącza używa prawdziwego klienta stompjs (nie tylko mocka): prawdziwa wartość regresyjna.

### Summary
⭐⭐⭐⭐ (4/5) — poprawna, zgodna z BE-274 implementacja heartbeatu, subskrypcji i debounce bez blokerów; do domknięcia: test wysyłanego PING-a klienta, decyzja o `TickerStrategy.Worker` dla kart w tle oraz osobny ticket na idempotencję `CONTACT_ASSIGNED` (PHONE) / `CALL_INCOMING` po zamknięciu karty.

---

## Re-review: FE-155 (po poprawkach) — 2026-12-05

Zakres: `websocket.service.ts` + spec, `supervisor-dashboard.component.spec.ts` (nowy), `supervisor-dashboard.component.html`. Testy ukierunkowane przez `npx ng test --watch=false --include=...` (surowy `vitest run` nie działa bez buildera Angulara): 2 pliki, 109 testów zielone.

### Weryfikacja poprawek
1. `heartbeatStrategy: TickerStrategy.Worker` — OK, komentarz o CSP `worker-src blob:` i fallbacku jest poprawny. Ścieżka Worker NIE jest pokryta testem (jsdom nie ma `Worker`), patrz uwaga M1.
2. `unregisterTopic` — OK: `get(d)?.unsubscribe()` w try/catch + `delete`, temat nie wraca po reconnect, ponowny `registerTopic` działa (test to sprawdza).
3. Klucz dedupe z `reason` (pusty string gdy brak) — OK, test z innym `reason`.
4. Komentarz przy `resetSubscriptions` o kolejności "reset przed subscribe" — OK, wyjaśnia restart id od `sub-0`.
5. Javadoc `displayState` (CONNECTING bez wcześniejszego DISCONNECTED) — OK.
6. Nowe testy (unregisterTopic, `invocationCallOrder`, dedupe/reason, kontrakt BE-274 na prawdziwym `Client` + `FakeSocket`: CONNECT `heart-beat:30000,10000`, pierwszy ping po ~30 s, `0,0` bez zamknięcia po 10 min) — OK, merytoryczne.
7. `supervisor-dashboard.component.spec.ts` — OK (CONNECTED ukryty mimo surowego DISCONNECTED; role/aria-live dla DISCONNECTED i FORBIDDEN).

### 🐛 Bugs / Critical Issues
_None identified._

### ⚠️ Security Concerns
_None identified._

### 🏗️ Architecture / Pattern Violations
_None identified._ (Duplikaty CALL_INCOMING/CONTACT_ASSIGNED — poza zakresem, FE-186.)

### 🔧 Improvements & Suggestions
- **[Minor] M1 — ścieżka `TickerStrategy.Worker` bez weryfikacji.** Jedyna realna zmiana funkcjonalna tej rundy nie ma żadnego testu ani ręcznej weryfikacji w przeglądarce (test kontraktu działa na fallbacku Interval). Przed merge: jedna ręczna próba w Chrome (karta w tle >5 min, w DevTools widać worker z blob, brak zamknięcia sesji po ~90 s). Opcjonalnie test z atrapą `globalThis.Worker`.
- **[Minor] M2 — asercja `expect(typeof Worker).toBe('undefined')`** w teście kontraktu jest krucha (padnie, gdy środowisko testowe kiedyś dostarczy `Worker`); wystarczy komentarz albo `vi.stubGlobal('Worker', undefined)`.
- **[Nit] N1 — `unregisterTopic` dla destynacji pokrywającej się z kanałem użytkownika** (`/topic/user/{id}/events`, `/topic/tenant/{id}/agents`) anulowałby subskrypcję rdzenną (mapa `subscriptions` jest wspólna). Dziś nikt tak nie robi; ewentualnie guard lub zdanie w Javadoc.
- **[Nit] N2 — dokumentacja niezamknięta:** `TASKS-FRONTEND.md` (FE-155 nadal ⬜) oraz komentarz BE-274 w `application.yml` ("incoming 20000" vs klient 10000) — zaktualizować przy zamknięciu ticketu.

### ✅ Positive Observations
- Wszystkie 7 poprawek zaimplementowano dokładnie i z testami, w tym test kolejności przez `invocationCallOrder` i test "nowa sesja nie robi unsubscribe starych uchwytów".
- Test kontraktu BE-274 sprawdza obie połowy (nagłówek CONNECT i faktyczny ping co 30 s) oraz przypadek `0,0`.

### Summary
⭐⭐⭐⭐½ (4,5/5) — wszystkie uwagi z pierwszego przeglądu domknięte poprawnie i z testami; zostaje niezweryfikowana w przeglądarce ścieżka Worker (minor) i drobne nity.

## Review FE-187 — WS Instant: epoch seconds + ISO (core/utils/server-instant.ts + consumers) — 2026-12-06

Zakres: uncommitted diff vs develop (14 plików + server-instant.ts/spec + queue-state.service.spec). Uruchomione: server-instant.spec, websocket.service.spec, queue-state.service.spec (121 testów zielone), prettier --check na zmienionych plikach (OK).

### 🐛 Bugs / Critical Issues
_None identified._ Helper poprawny dla formatów z golden files (1793787330.123456000 -> 1793787330123, ISO .123456Z -> .123 przez Date.parse; ten sam klucz dedupe). -0, 0, ujemne, Infinity, NaN, granica 1e11 obsłużone bez wyjątków.

### ⚠️ Security Concerns
_None identified._

### 🏗️ Architecture / Pattern Violations
- **queue-state.service.ts:19 / queue-panel.component.ts:71** (major) Cichy fallback `waitingSince -> new Date()`: element kolejki, którego czasu nie da się sparsować, pokazuje się jako "0:00" i przy każdym QUEUE_UPDATE licznik startuje od nowa. Agent widzi fałszywy, zaniżony czas oczekiwania (dla wiadomości w SLA to zła informacja), a regresja formatu (np. Jackson 3 zmieni kształt na coś nieoczekiwanego) będzie niewidoczna. Fix: `console.warn` (raz na batch/typ błędu) w QueueStateService + rozważyć render "—" zamiast 0:00 (QueueItem.waitingSince: Date | null). Fallback jest zdublowany w panelu (`?? this.now()`), po normalizacji w serwisie panel nigdy go nie dotknie — usunąć jedno z dwóch.
- **queue-panel.component.ts:70** (minor) `getWaitingTime(waitingSince: unknown)` kasuje typowanie, mimo że `QueueItem.waitingSince` jest już `Date`. Zostawić `Date`.
- **server-instant.ts:7 (`ServerInstant = string | number`)** (minor) Typ niczego nie wymusza: helper przyjmuje `unknown`, a nic nie blokuje `new Date(x)` / `as string` na polu `ServerInstant`. Rzeczywista ochrona to przejście przez normalizację w jednym punkcie (jak w QueueStateService). Rozważyć branded type albo ESLint `no-restricted-syntax` na `new Date(<ServerInstant>)`; przynajmniej sygnatura `parseServerInstant(value: ServerInstant | Date | null | undefined)` zamiast `unknown`.

### 🔧 Improvements & Suggestions
- **server-instant.ts:12 (NUMERIC_STRING)** (minor) Akceptacja numerycznych stringów jest niepotrzebna (Jackson pisze liczbę, nie string) i zmienia semantykę: `"2026"` (które `Date.parse` czyta jako rok 2026) staje się 2026 sekund = 1970-01-01T00:33:46Z. Backend nie wysyła takich ISO, więc ryzyko niskie, ale to nowa niespodzianka w publicznym helperze. Usunąć gałąź (YAGNI) albo ograniczyć do ciągów z kropką/>=9 cyfr.
- **server-instant.ts:49** (nit) `Math.round(n*1e6)` zaokrągla w górę sub-µs (np. .9999996 -> kolejna ms), a `Date.parse` ISO obcina. Dla Instant z µs (Linux/Java 21) różnica nie występuje (ns=000), double i tak nie niesie ns. Dodać do komentarza, że to świadome i że równoważność z ISO obowiązuje dla precyzji do µs.
- **supervisor-dashboard.component.ts:86** (minor) Garbage `break_started_at` -> 0 min bez śladu. Źródło to REST (ISO), więc niski priorytet, ale `console.warn` jak wyżej.
- **Kompletność konsumentów** (info) Golden files mają jeszcze daty: `timestamp` (każda koperta), `receivedAt` (CONTACT_MESSAGE_RECEIVED), `lastContacts[].startedAt` (CALL_INCOMING). W FE brak konsumentów runtime (grep: tylko typy), więc nic nie pominięto; `lastContacts[].startedAt` i `WsEvent.timestamp` warto otypować jako `ServerInstant`, żeby przyszły konsument nie zrobił `new Date()`. `core/models/contact.model.ts` i modal kontaktu to REST (ISO), poza zakresem.
- **Testy** (minor) Stałe z golden są przepisane ręcznie; brak przypadku `1793787330.123456000` (statusSince z `-reason.json`) i `receivedAt` 1793787329.000123 oraz testu, że wartości w specu = pliki golden (np. kopia JSON fixture). Brak testu queue-state dla garbage (fallback) i testu regresji FE-155 z wejściem `number` w parze z `string` jest — OK (websocket.service.spec).
- **Styl** (nit) supervisor-metrics.model.ts: brak pustej linii po imporcie; websocket.service.ts: dziwnie złamany docblock ("+\n *    `reason`").

### ✅ Positive Observations
- Heurystyka sekundy/ms z uzasadnieniem w komentarzu, zaokrąglenie do µs przed ×1000 rozwiązuje realny błąd float (…122.9998), potwierdzone testem.
- Klucz dedupe po normalizacji do ms: number i ISO dają ten sam klucz w oknie przejściowym; dwa momenty w tej samej ms to zamierzona kolizja (ten sam epizod).
- Helper nie rzuca, zwraca null; AgentStatusService zachowuje logikę "późna odpowiedź nie cofa statusu".
- Konsolidacja trzech lokalnych parserów w jeden moduł; testy 121/121 zielone, Prettier czysty.

### Summary
⭐⭐⭐⭐ (4/5) — Poprawny, dobrze przetestowany helper i komplet konsumentów; do poprawy cichy fallback "0:00" w kolejce (major, brak sygnału błędu), luźne typy i zbędna ścieżka numerycznych stringów. Brak blockerów; gotowe do /verify po poprawce majora (lub świadomej akceptacji).

## Re-review FE-187 — po poprawkach — 2026-12-06

Uruchomione: server-instant, websocket.service, queue-state.service, queue-panel specs (137/137 zielone); `npm run lint` 0 errors (10 warningów no-console, wszystkie pre-existing).

### Status uwag
- Major (cichy fallback 0:00): ZAMKNIĘTE. `waitingSince: Date | null`, jeden warn na batch (N/M + próbka <=40 znaków), panel "—" (aria-hidden) + sr-only "Czas oczekiwania nieznany", styl muted. Jeden fallback.
- Typ `getWaitingTime(Date | null)`: ZAMKNIĘTE. Sygnatura `ServerInstant | Date | null | undefined`: ZAMKNIĘTE.
- Numeric strings -> null: ZAMKNIĘTE. Typy `WsEvent.timestamp`, `lastContacts[].startedAt`: ZAMKNIĘTE.
- Fixtures vs golden: ZAMKNIĘTE (sprawdzone: receivedAt 1793787329.000123, lastContacts 1793692800.25 / 1793363445, waitingSince 1793787240.25 / 1793787000, statusSince .5 i .123456 - zgodne).
- Nity (komentarz zaokrąglenia, linia, docblock): zamknięte.

### 🔧 Uwagi nowe (wszystkie nit/minor)
- **eslint.config.js:42** Reguła `no-restricted-syntax` nie daje false positive (lint 0 errors), komunikat czytelny. Ograniczenie: łapie tylko bezpośrednie `new Date(x.prop)`; destrukturyzacja/zmienna pośrednia ją omija - to guardrail, nie gwarancja. Nazwy pól `receivedAt`/`assignedAt` są też w REST (ISO) - jeśli ktoś tam użyje `new Date(m.receivedAt)`, reguła go zablokuje (fałszywy alarm tylko teoretycznie; dziś brak trafień). Komunikat mógłby wspomnieć o `// eslint-disable-next-line` dla REST.
- **websocket.service.ts:87** Cast `statusSince as ServerInstant | null | undefined` jest bezpieczny (parser waliduje typ w runtime, `unknown` i tak by przeszedł), ale pozorny - można go usunąć, jeśli parametr zostanie `unknown`; zostawienie nie szkodzi.
- **i18n** Klucz `agent.desktop.queueWaitUnknown` w pl/en/de/uk, parytet OK. Tłumaczenia poprawne gramatycznie ("Czas oczekiwania nieznany", "Wait time unknown", "Wartezeit unbekannt", "Час очікування невідомий"); uk "невідомий" (m.) zgodne z "час" (m.).
- **Usunięty test panelu** (surowe wartości do panelu) uzasadniony: kontrakt panelu to teraz `Date | null`, a normalizację pokrywa queue-state.spec (golden, ISO, garbage + 1 warn); dodany test dla "—" i sr-only.
- **queue-state.service.ts:23** `raw[items.findIndex(...)]` czytelnością ustępuje prostemu `find`; nit.

### Summary
⭐⭐⭐⭐⭐ (4.5/5) — Wszystkie uwagi domknięte, brak blockerów i majorów; zostały tylko nity. Gotowe do /verify.

---

## Review: FE-188 top-navbar sun icon SVG path — 2026-12-07

### 🐛 Bugs / Critical Issues
_None identified._ (`frontend/src/app/shared/components/top-navbar/top-navbar.component.html:205`) Poprawka jest właściwa: po łuku `a.996.996 0 000-1.41` brakowało komendy `c` przed `-.39-.39-1.03-.39-1.41 0z`, więc parser SVG traktował kolejne liczby jako niejawne powtórzenie łuku (zniekształcony ostatni promień słońca). Nowy fragment `...000-1.41c-.39-.39-1.03-.39-1.41 0z` jest identyczny z oryginalnym wzorem Material i symetryczny do pozostałych promieni. To jedyne wystąpienie tego wzorca w `frontend/src` (grep). Trzeci promień ma `a.996.996 0 000-1.41-.996.996 0 00-1.41 0z` (niejawny drugi łuk z ujemnym rx) — to oryginalna, poprawna notacja Material (rx jest brane jako wartość bezwzględna), nie wymaga zmiany.

### ⚠️ Security Concerns
_None identified._

### 🏗️ Architecture / Pattern Violations
_None identified._

### 🔧 Improvements & Suggestions
- **top-navbar.component.html:204** Ikona dekoracyjna ma `aria-hidden="true"` — OK; upewnić się, że przycisk nadrzędny ma `aria-label` (poza zakresem diffu).
- Wizualna weryfikacja w przeglądarce (motyw jasny/ciemny, ikona słońca) nie została wykonana w tym przeglądzie — warto rzucić okiem przy /verify.

### ✅ Positive Observations
- Zmiana minimalna (jeden znak), bez efektów ubocznych.

### Summary
⭐⭐⭐⭐⭐ 5/5 — poprawna, minimalna poprawka ścieżki SVG.

---

## Review: FE-189 sekrety webhooka Meta (social-integrations component/service/model, i18n pl/en/de/uk, specs) — 2026-12-07

### 🐛 Bugs / Critical Issues
_None identified._ Kontrakt z BE-299 zgodny: `PUT /api/integrations/{id}/webhook-secrets`, body `{appSecret, verifyToken}` (null = bez zmian, "" = wyczysc), odpowiedz 200 + `SocialIntegrationDto` (flagi `appSecretConfigured`/`verifyTokenConfigured`), limit 512 (`maxlength`), ADMIN; WhatsApp connect wysyla `appSecret`/`verifyToken` tylko gdy niepuste.

### ⚠️ Security Concerns
_None blocking._ Sekrety: tylko w sygnalach `*Input`/`whatsapp*`, zerowane przy `close` dialogu i po sukcesie, nigdy w URL/toastach/console; `autocomplete="new-password"`, nigdy nie prefillowane; SKIP_ERROR_TOAST + generyczny toast bledu.

### 🏗️ Architecture / Pattern Violations
- **social-integrations.component.ts:~300 (openSecretsDialog) + html:~558** [Wazne, a11y] `showModal()` jest wolane synchronicznie zaraz po `secretsIntegration.set(...)`, a cala zawartosc dialogu (w tym `<h2 id="secrets-dialog-title">`) jest w `@if (secretsIntegration())` i renderuje sie dopiero przy nastepnym CD. Skutki: (1) przy pierwszym otwarciu fokus ladowal na "Anuluj" (jedyny wtedy fokusowalny element), nie na pierwszym polu; (2) `aria-labelledby` wskazuje na nieistniejacy element w chwili otwarcia, wiec czytnik nie ogloszy nazwy dialogu; (3) przy kolejnym otwarciu przez chwile widac stara integracje. Testy tego nie lapia, bo `showModal` jest zamockowany. Fix: renderowac tytul/formularz bez `@if` (z `integration?.`), albo wywolac `showModal()` po CD (`afterNextRender`/`ChangeDetectorRef.detectChanges()` przed `showModal`) i ustawic `autofocus` na pierwszym polu; zerowac `secretsIntegration` w `onSecretsDialogClosed`.

### 🔧 Improvements & Suggestions
- **component.ts:`secretsRequest`** [Drobne] Trimowanie: dla App Secret (token Meta, bez spacji) i przy wklejaniu z konsoli (koncowy newline/spacja) jest pragmatyczne i poprawne. Dla Verify token ("dowolny ciag") trim zmienia wartosc wzgledem tego, co uzytkownik wpisze w konsoli Meta, jesli celowo uzyl spacji na brzegach (malo prawdopodobne). Input z samych bialych znakow daje cicho `null` (bez zmian), Save zostaje disabled bez komunikatu. Akceptowalne; dodac krotka wzmianke w hincie ("biale znaki na brzegach sa usuwane") albo walidacje. Test dla whitespace-only brakuje.
- **html: przyciski oka (3-4 miejsca)** [Drobne, a11y] Jednoczesna zmiana `aria-label` ("Pokaz/Ukryj wartosc") i `aria-pressed` daje podwojny stan ("Ukryj wartosc, wcisniety"). Uzyc stalej etykiety + `aria-pressed`, albo zmiennej etykiety bez `aria-pressed`. Dwa przyciski w tym samym dialogu maja identyczna nazwe — dodac nazwe pola ("Pokaz App Secret"). Wzorzec zgodny z istniejacym przyciskiem access tokena, wiec spojnosc vs poprawnosc — do decyzji.
- **html:~575 `<code aria-labelledby=...>`** [Drobne] `aria-labelledby` na elemencie bez roli jest ignorowane; uzyc `role="textbox" aria-readonly` albo `<input readonly>` (latwiejsze zaznaczanie), lub zwykly tekst.
- **component.ts:`copyWebhookUrl`** [Drobne] `setTimeout` bez czyszczenia (zmiana sygnalu po zniszczeniu komponentu — nieszkodliwe); zmiana etykiety przycisku bez regionu live (czesciowo pokryta toastem).
- **component.ts:`webhookUrl()`** [Drobne] URL oparty na `window.location.origin` jest poprawny tylko, gdy UI jest serwowane z tego samego publicznego hosta co API (w dev = localhost:4200, za proxy moze byc inny host niz publiczny dla Meta). DTO ma pole `webhookUrl` — rozwazyc preferowanie go, gdy niepuste, albo dodac w hincie, ze adres musi byc publicznie dostepny (HTTPS). Sciezki `/api/webhooks/{facebook|instagram|whatsapp}` zgodne z `SocialWebhookController`.
- **html: ostrzezenie `config-warning`** [Drobne] Widoczne tez dla rol bez akcji naprawczej (isAdmin() false). Praktycznie GET jest ADMIN-only, wiec nieistotne; mozna ukryc dla nie-adminow.
- **maxlength** [Drobne] `[attr.maxlength]` ucina wklejone >512 znakow bez komunikatu; walidacja `trim().length > 512` w formularzu WhatsApp jest martwa przy tym atrybucie.
- **i18n de.json** [Drobne] "Geheimnis/Webhook-Geheimnisse/Integrationsgeheimnis" brzmi sztucznie; w kontekscie Meta naturalniej "Webhook-Secrets", "Kein Secret fuer die Integration" (spojnie z "App Secret"). PL/EN/UK poprawne i spojne; parytet 27 kluczy OK; `common.optional` istnieje w 4 jezykach. Kosmetyka: "Speichern..." vs istniejaca konwencja wielokropka.
- **Testy** [Drobne] Brak: whitespace-only -> null; wipe na `onSecretsDialogClosed()`; oba pola wyczyszczone naraz; sciezka bez `navigator.clipboard`; asercja `SKIP_ERROR_TOAST` w service spec; `Object.defineProperty(navigator, 'clipboard')` nie jest przywracany (przeciek miedzy testami). Testy dialogu a11y/fokus nieobecne (mock `showModal`).

### ✅ Positive Observations
- Poprawna semantyka null/""/wartosc w jednym `computed` (`secretsRequest`), `clear` ma pierwszenstwo nad wpisanym tekstem i zeruje input; checkbox "Usun zapisany sekret" tylko gdy skonfigurowany; Save disabled bez zmian.
- Wskaznik konfiguracji = ikona + tekst (nie sam kolor); ostrzezenie `role="note"`.
- Blokada zamkniecia (Esc/Cancel) w trakcie zapisu; `takeUntilDestroyed`; OnPush + signals + standalone; brak hardkodowanych tekstow.
- Wipe sekretow na `close` (takze Esc), WhatsApp connect nie psuje istniejacego flow (pola opcjonalne `undefined`).

### Wyniki weryfikacji
- `npm run build` (z `version:generate`): OK (tylko istniejace ostrzezenia budzetu/CommonJS, zadne z social-integrations; scss 10.6 kB < 12 kB).
- `ng test --include='src/app/features/integrations/**/*.spec.ts'`: 3 pliki, 42 testy zielone.
- eslint + prettier --check dla `features/integrations` i `public/i18n`: czysto.

### Summary
⭐⭐⭐⭐ (4/5) — Zgodne z kontraktem BE-299, poprawna semantyka sekretow i higiena danych; do poprawy a11y dialogu (render po `showModal`, fokus/nazwa) oraz drobne luki w testach.

### Re-review FE-189 — 2026-12-07

- **W1 (a11y dialogu)**: ZAMKNIETE. `cdr.detectChanges()` przed `showModal()`, tytul/powloka poza `@if`, fokus na `#secrets-app-secret`, `secretsIntegration` zerowane w `onSecretsDialogClosed`. Powrot fokusu: karty sa `@for ... track card.platform`, a zapis sekretow nie wola `loadIntegrations()`, wiec przycisk-wyzwalacz nie jest re-renderowany (element w DOM zostaje) — fokus wraca poprawnie (dodatkowo natywny powrot z `<dialog>`). Test kolejnosci (tytul + input istnieja wewnatrz mocka `showModal`) realnie asertuje zachowanie.
- **Drobne**: ZAMKNIETE — hint trim/whitespace, staly `aria-label` + `aria-pressed`, `<input readonly>` z labelem, timer czyszczony w `destroyRef.onDestroy`, URL z DTO z fallbackiem na origin, hint HTTPS, walidacja >512 (`role=alert`, blokuje Save/connect), DE, nowe testy.
- **Regresje**: klucze `showSecretLabel`/`hideSecretLabel` — brak odwolan w `src` i `public` (grep czysty). Feedback kopiowania dla widzacych: nadal widoczny (etykieta przycisku "Kopiuj" -> "Skopiowano" na 2 s) + sr-only live region; usuniecie toasta OK. Blad kopiowania nadal toastem.
- **Weryfikacja**: testy integracji 3 pliki / 53 zielone; eslint i prettier czyste; `npm run build` OK (chunk social-integrations 53,7 kB, bez nowych ostrzezen).
- **Uwaga (nit, nie blokuje)**: test "wipe on close" wola handler bezposrednio (mock `close` nie emituje zdarzenia `close`), wiec wiring `(close)` w szablonie nie jest pokryty.

### Summary (re-review)
⭐⭐⭐⭐⭐ 4.5/5 — wszystkie uwagi domkniete, brak blockerow; zostal jeden nit testowy.

## Review: FE-190 — panel "Kontekst z bota" (niezacommitowane, feature/elevenlabs-poc) — 2026-12-08

### Bugs / Critical Issues
_Brak blockerow._
- **[Low] `ElevenLabsEscalationService.Enqueue.advance` + `voicebot-context.component.ts`** — kontekst eskalacji jest zapisywany przed redirectem i zakolejkowaniem (OK), ale `outcome=FALLBACK` (i etap VOICEBOT, gdy register-call padl) powstaje PO `updateQueueId` (status QUEUED). Routing poll moze przydzielic kontakt w tym oknie (szerszym przy retry zapisu etapow, 1-30 s); panel pobiera raz na montaz, wiec komunikat o awarii bota nie pojawi sie do przelaczenia karty. Fix: w BE zapisac outcome przed `updateQueueId` albo w FE jeden refetch po odebraniu.
- **[Low] `voicebot-context.component.ts` `apply`** — retry zakonczony brakiem kontekstu lub 4xx ukrywa panel razem z fokusowanym przyciskiem; fokus spada na `body`.

### Security Concerns
_Brak nowych po stronie FE._ Stringi bota tylko przez interpolacje, `dir=auto` + `unicode-bidi: isolate`; cudzy kontakt nie jest renderowany (`view()` porownuje contactId, `switchMap` anuluje, remount po `current.id`). Istniejace (BE): `getContactEvents` przepuszcza dowolnego agenta, gdy `contact.agentId == null`, a metadane zawieraja teraz PII rozmowy.

### Architecture / Pattern Violations
_Brak._

### Improvements & Suggestions
- **[Follow-up] `agent-desktop.component.html` (komentarz przy `app-voicebot-context`)** — transfer tworzy nowy kontakt (`transferredFromContactId`) bez etapu VOICEBOT, wiec odbiorca transferu nie zobaczy kontekstu takze po bridge. Poza AC FE-190; osobny ticket i doprecyzowanie komentarza.
- **[Low] layout** — panel pojawia sie po odpowiedzi, czyli w trakcie dzwonienia zweza softphone (do 24rem), przyciski sie przesuwaja; przy wolnym zadaniu wiersz ladowania miga takze dla polaczen bez bota.
- **[Low] a11y** — `role="status"` wstawiany razem z trescia bywa nieogloszony; pojawienie sie kontekstu nie jest anonsowane.
- **[Low] testy** — brak: bindowania `null` dla karty konsultacji, `SKIP_ERROR_TOAST` w `ContactService.getContactEvents({silent})`, przekazania fokusu po retry, klasyfikacji 408/429. Zbedna pusta linia w `agent-desktop.tabs.spec.ts` przy `let getContactEvents`.
- Niezweryfikowane: uklad w przegladarce (wymagane przez DoD).

### Positive Observations
- Ochrona przed stale data dwuwarstwowa (computed `view` + `switchMap`) i pokryta testami, takze przed tickiem.
- Opozniony wiersz ladowania, timeout, rozroznienie bledow trwalych; parytet i18n pl/en/de/uk.
- Skroty klawiszowe (Ctrl+Alt, `?`, Esc) i fokus softphone bez zmian.

### Summary
4/5 — mozna commitowac; specy celowane 85/85, prettier czysty; ticket zamknac dopiero po sprawdzeniu na zywo.

## Review: FE-191 sekcja „Transkrypt” w contact-detail-modal (niezacommitowane, feature/elevenlabs-poc) — 2026-12-08

Uruchomione: specy modala i `ContactService` 35/35, ESLint i Prettier czyste na zmienionych plikach. Bez sprawdzenia w przeglądarce.

### Bugs / Critical Issues
_None identified._

### Security Concerns
_None identified._ Treść idzie przez `textContent`; `contactChange$` anuluje spóźnione odpowiedzi.

### Architecture / Pattern Violations
_None identified._

### Improvements & Suggestions
- **[Low] [component.html, stan loading]** `role="status"` montowany razem z `aria-label`, bez treści: czytnik zwykle nic nie ogłosi. Tekst `loadingTranscript` powinien trafiać do stałego `.transcript-notice`.
  - **Status:** ✅ Naprawione (2026-12-08). Live region `.transcript-live` (`sr-only`, `role="status"`) montowany razem z dialogiem, przed stanami transkryptu; ogłasza ładowanie, stan pusty i brak uprawnień. Czytnika ekranu nie sprawdzano ręcznie.
- **[Low] [component.html]** `section` i wewnętrzny `role="region"` mają tę samą nazwę (dwa punkty orientacyjne „Transkrypt”). Można użyć `role="group"` na obszarze przewijanym.
  - **Status:** ✅ Naprawione (2026-12-08). Obszar przewijany to `role="group"` z własną nazwą (`transcriptContent`).
- **[Low] [component.ts loadTranscriptions]** 404 i inne trwałe 4xx pokazują „Ponów” (email preview rozróżnia to przez `emailPreviewRetryable`).
  - **Status:** ✅ Naprawione (2026-12-08). Wspólne `isRetryableStatus` z email preview: trwałe 4xx bez „Ponów”, 408/429/5xx/0 z ponowieniem.
- **[Low] [i18n transcriptEmpty]** „nie powstał lub został usunięty” jest nieprecyzyjne dla świeżej rozmowy, zanim dojdzie webhook post-call lub transkrypcja nagrania.
  - **Status:** ✅ Naprawione (2026-12-08). Tekst obejmuje świeżą rozmowę (pl/en/de/uk).
- **[Low] testy** Nowe `takeUntil` dla events i related nie mają testu (mocki zwracają `of([])`); przetestowane jest tylko nagranie i transkrypt.
  - **Status:** ✅ Naprawione (2026-12-08). Testy anulowania `events` i `related` przy przejściu na powiązany kontakt.

### Co widzi AGENT
- Kontakt własny: transkrypt. Kontakt bez agenta: modal się otwiera, sekcja pokazuje brak uprawnień, ale nagranie tej rozmowy nadal można odtworzyć (reguła `/recording`, poza zakresem ticketu). Cudzy kontakt (z historii klienta lub „ostatni kontakt”): `getContact` zwraca 409, więc cały modal jest w stanie błędu, z dwoma toastami (istniało wcześniej).

### Positive Observations
- `takeUntil(contactChange$)` na events, related i recording jest poprawne (przed `catchError`); naprawia realne ryzyko pokazania nagrania poprzedniego kontaktu. Pozostawiony `relatedLoading=true` po anulowaniu jest niewidoczny i nadpisywany.
- Obsługa `speaker=null` i `language=null` zgodna z kontraktem; 403/409 bez ponawiania i bez toastu.
- Klucze i18n kompletne w pl/en/de/uk; testy sprawdzają dokładny tekst, brak HTML, spóźnioną odpowiedź i fokus po ponowieniu.

### Summary
4/5 — można commitować; ticket zamknąć po sprawdzeniu w przeglądarce (także 640x480).

---

## Review: FE-192 (sidenav rekurencyjne podmenu, supervisor.routes.ts, strona-szkielet Voicebot, i18n pl/en/de/uk) — 2026-12-09

Uruchomiono: `ng test --include=**/sidenav.component.spec.ts` (12 testów zielone), `prettier --check` (zmienione pliki + i18n) i `eslint` (sidenav, routes, strona voicebot) — czyste.

### 🐛 Bugs / Critical Issues
- **F1 (średni, prawdopodobny) `supervisor.routes.ts` trasa `ai-config` → dziecko `path: ''` bez własnego `data`** — dziecko z pustą ścieżką dziedziczy `data` rodzica (rodzic jest bezkomponentowy; `paramsInheritanceStrategy: emptyOnly`), a więc także `breadcrumb: 'nav.settingsAiConfig'`. `BreadcrumbService.buildBreadcrumbs` dopisuje okruszek dla każdej trasy z `data.breadcrumb`, więc na starym adresie `/supervisor/settings/ai-config` powstanie zdublowany „Konfiguracja › Konfiguracja AI › Konfiguracja AI”. Strona „Podsumowania rozmów” nie ma też okruszka o własnej nazwie. Poprawka: dziecku `''` nadaj `data: { breadcrumb: 'nav.settingsAiSummaries', roles: ['ADMIN'] }` (wtedy ścieżka to „Konfiguracja AI › Podsumowania rozmów”). Do weryfikacji w przeglądarce, bo nie ma testu okruszków dla tej trasy.

### ⚠️ Security Concerns
- **Role (zweryfikowane w kodzie):** rodzic `settings` (`SUPERVISOR`,`ADMIN`) → `ai-config` (`ADMIN` + `roleGuard`) → `voicebot` (własne `roles:['ADMIN']` + `roleGuard`). SUPERVISOR wpisujący adres bezpośrednio trafia na `/forbidden` na poziomie rodzica `ai-config`; dziecko `''` nie ma własnego guarda, ale jest chronione guardem rodzica (Angular uruchamia go przy aktywacji rodzica). Stary adres `/supervisor/settings/ai-config` działa (`pathMatch: 'full'`). Backend i tak egzekwuje ADMIN (BE-321, `/api/supervisor/ai-config`), więc to defense-in-depth. SUPER_ADMIN nie wchodzi w `/supervisor/settings` (rodzic nie ma tej roli) — spójne z OD-14.
- Filtr nawigacji (`filterNavItemsByRole`) jest rekurencyjny, więc SUPERVISOR nie widzi ani grupy, ani linku Voicebot.

### 🏗️ Architecture / Pattern Violations
- **F2 (średni) testy nie wykryją usunięcia guarda ani roli z trasy:** brak jakiegokolwiek testu tras (`supervisor.routes`). Kryterium akceptacji „SUPERVISOR na `/…/voicebot` zostaje przekierowany” oraz „stary adres nadal otwiera podsumowania” nie są pokryte; usunięcie `canActivate: [roleGuard]` z `ai-config` lub `voicebot` zostawia wszystkie testy zielone. Dodaj `RouterTestingHarness`/`Router.navigateByUrl` ze stubem `AuthService.getUserRole()`: SUPERVISOR → `/forbidden` dla `/supervisor/settings/ai-config` i `/…/voicebot`, ADMIN → komponenty (lazy), stary adres → `AiConfigComponent`.
- **F3 (niski) pusta asercja w teście „SUPERVISOR sees neither…”:** `navItems()` zawiera klucze i18n (`label: 'nav.configuration'`), nie napisy „Konfiguracja”, więc `nav.find(i => i.label === 'Konfiguracja')` zwraca `undefined`, lista `labels` jest pusta i `not.toContain('Konfiguracja AI')` przechodzi zawsze. Realnie działa tylko `JSON.stringify(nav)).not.toContain('voicebot')` (łapie trasę z małej litery). Napraw: szukaj po `'nav.configuration'`/`'nav.settingsAiConfig'`. Brak też testu DOM dla SUPERVISOR i testu trybu zwiniętego.

### 🔧 Improvements & Suggestions
- **F4 (niski) aktywnej gałęzi nie da się zwinąć:** `aria-expanded = isSectionExpanded || isChildActive`, więc na `/voicebot` kliknięcie grupy, ArrowLeft i Escape są efektem pustym (wpis w zbiorze znika, ale `isChildActive` trzyma gałąź otwartą, `aria-expanded` pozostaje `true`). Zachowanie odziedziczone z poziomu 1, ale przy trzech poziomach jest bardziej widoczne; Escape „zwróć fokus na grupę” działa, „zwiń” nie. Zaakceptuj świadomie albo trzymaj stan „ręcznie zwinięte” oddzielnie od automatycznego rozwijania.
- **F5 (niski) klawiatura:** `onNavKeydown` ok (strzałki góra/dół, prawo/lewo na grupie, Escape; stan zwinięty nie renderuje podmenu, więc nie ma ukrytych celów fokusu). Brakuje: ArrowLeft na liściu → fokus na grupę-rodzica (wzorzec drzewa WAI-ARIA), Home/End, `aria-controls`. Handler opiera się na selektorach DOM i `.click()` — kruche przy zmianie klas BEM. Escape zbiera najbliższe `.sidenav__submenu`, więc na liściu poziomu 2 zwija grupę poziomu 2 (właściwie).
- **F6 (niski) zwinięty sidenav:** podmenu (każdy poziom) nie jest renderowane w trybie ikon, jak dotąd; ikony „Konfiguracja” podświetla `section-active` także dla gałęzi zagnieżdżonej (rekurencyjne `isChildActive`). Nie da się jednak wejść na Voicebot bez rozwinięcia sidenava (kliknięcie przycisku grupy cicho przestawia zbiór `expandedSections`, bez widocznego skutku) — jak inne grupy, ale kryterium „aktywna pozycja w zwiniętym sidenavie” spełnione tylko na poziomie grupy. Brak testu.
- **F7 (niski) strona-szkielet w buildzie produkcyjnym:** ADMIN zobaczy aktywną pozycję „Voicebot” prowadzącą do pustej strony z samym nagłówkiem, dopóki FE-193 nie wejdzie. Wydawać razem z FE-193 albo ukryć pozycję (flaga) do tego czasu. Strona nie ma stanu pustego/opisu.
- **F8 (niski) i18n:** klucze `nav.settingsAiSummaries` i `nav.settingsAiVoicebot` są w komplecie we wszystkich czterech plikach (pl, en, de, uk), w tych samych miejscach. Uwagi: (a) uk „Голосовий бот” jest poprawne, ale reszta pliku uk zostawia „voicebot” po angielsku (`voicebotContext`, hinty konfiguratora przepływów, ok. linii 1961), więc terminologia jest niespójna — uzgodnić jedną nazwę; (b) tytuł strony „Konfiguracja AI” (`supervisor.settings.aiConfig.title`) nie pasuje już do pozycji menu „Podsumowania rozmów” — rozważyć zmianę tytułu/okruszka; (c) niemiecka etykieta „Gesprächszusammenfassungen” jest długa jak na wcięcie trzeciego poziomu (16 px + ikona) — sprawdzić ucinanie przy szerokości sidenava na 1366 px.
- Logika aktywności: zastąpienie `RouterLinkActive` w podmenu przez `isLinkActive()` (odczyt `currentUrl()` wymusza re-ewaluację w OnPush, `router.isActive(..., exact)`) zachowuje semantykę dotychczasowego `exact: true`; regresji dla innych grup nie widzę (liście bez `children` renderują się tak samo, `isChildActive` dalej oparte na dokładnym dopasowaniu). Linki poziomu 1 nadal używają `RouterLinkActive` — dwa mechanizmy obok siebie; rozważ ujednolicenie.

### ✅ Positive Observations
- Rekurencyjny `ng-template` z `ngTemplateOutlet` zastępuje powielony markup, głębokość sterowana kontekstem `level`; `expandActiveBranch` rozwija całą ścieżkę do aktywnej trasy.
- Stary adres zachowany przez dziecko `''` z `pathMatch: 'full'`; ścieżka `voicebot` ładowana leniwie z własnym `roleGuard`.
- Testy faktycznie sprawdzają `aria-expanded`, `aria-current` (dokładnie jedna aktywna pozycja), rozwijanie obu poziomów i przepływ klawiaturowy (ArrowRight → ArrowDown → Escape z fokusem).
- Selektor `app-voicebot-page`, OnPush, standalone, Transloco — zgodnie z zasadami frontendowymi.

### Summary
⭐⭐⭐½ (3.5/5) — działająca, czytelna implementacja z poprawną ochroną ról; do poprawy przed zamknięciem: zdublowany okruszek na starym adresie (F1) oraz testy tras/guardów (F2) i pusta asercja (F3).

### Status poprawek FE-192 (2026-12-09)
- **F1 — ✅ naprawione.** Dziecko `''` trasy `ai-config` ma własne `data: { breadcrumb: 'nav.settingsAiSummaries', roles: ['ADMIN'] }`. Test (`supervisor.routes.spec.ts`) sprawdza `BreadcrumbService`: stary adres → `role.supervisor › nav.configuration › nav.settingsAiConfig › nav.settingsAiSummaries`, voicebot → `… › nav.settingsAiVoicebot`.
- **F2 — ✅ naprawione.** Nowy `frontend/src/app/features/supervisor/supervisor.routes.spec.ts` (prawdziwy `Router`, stub `AuthService.getUserRole`): SUPERVISOR → `/forbidden` dla `ai-config` i `ai-config/voicebot`; ADMIN dociera do obu; stary adres rozwiązuje się do `AiConfigComponent`, voicebot do `VoicebotPageComponent`.
- **F3 — ✅ naprawione.** Asercja szuka po kluczach i18n (`nav.configuration`, `nav.settingsAiConfig`), sprawdza że lista dzieci nie jest pusta oraz brak linków `ai-config` i przycisku grupy w DOM dla SUPERVISORA. Test trybu zwiniętego nadal brak (patrz F6).
- **F4 — ✅ naprawione.** Stan „zwinięte ręcznie” (`manuallyCollapsed`) jest oddzielony od automatycznego rozwijania; `isGroupOpen()` steruje `aria-expanded`, chevronem i renderem. Kolejna nawigacja ponownie otwiera gałąź z aktywną trasą. Ryzyko regresji niskie: grupy bez aktywnej trasy działają jak dotąd; test dla grupy z aktywną trasą (zwiń/rozwiń).
- **F5 — ✅ naprawione.** ArrowLeft na liściu → fokus na przycisk grupy-rodzica, Home/End → pierwsza/ostatnia widoczna pozycja, `aria-controls` na przyciskach grup (tylko gdy grupa otwarta, `id` na `<ul>` submenu). Testy dodane. Handler nadal opiera się na selektorach DOM (świadomie, bez refaktoru).
- **F6 — ⏸ bez zmian kodu.** Zwinięty sidenav nie renderuje podmenu (dla wszystkich grup, zachowanie istniejące); flyout to osobny zakres. Notatka dopisana w FE-193.
- **F7 — ⏸ bez zmian kodu.** Strona-szkielet Voicebot musi zostać zastąpiona przed merge gałęzi (pozycja widoczna dla ADMIN-ów tenanta). Notatka dopisana w FE-193.
- **F8 — ⏸ częściowo.** Nic nie przemianowano; pytanie o tytuł strony („Konfiguracja AI” vs „Podsumowania rozmów”) dopisane w FE-193. Uwagi (a) terminologia uk i (c) długość etykiety de przy 1366 px pozostają do sprawdzenia w przeglądarce.

---

## Review: FE-193 (strona Voicebot, serwis, dialog sekretu, i18n) — 2026-12-09

Zakres: `voicebot-config.service.ts` (+spec), `pages/settings/voicebot/*`, klucze `voicebotConfig.*` (pl/en/de/uk), zmiany w TASKS-FRONTEND.md. Kontrakt: BE-321 + BE-322. Testy: 53/53 zielone (`ng test --include 'src/app/features/supervisor/**/*voicebot*.spec.ts'`), ESLint i Prettier czyste, parytet i18n 119/119 kluczy w czterech językach, zgodne placeholdery.

### 🐛 Bugs / Critical Issues
- **[voicebot-tool-secret-dialog.component.ts:217, 264]** (M1, prawdopodobny) `(cancel)="$event.preventDefault()"` nie gwarantuje, że `<dialog>` nie zamknie się natywnie. Chrome pozwala anulować `cancel` tylko raz bez aktywacji użytkownika; kolejny Esc zamyka dialog bez zdarzenia `closed`. Efekt: `revealed()` zostaje z sekretem, a `<input [value]="secret()">` pozostaje w DOM (ukryty), strona znów aktywna. To łamie wymóg „sekret nie zostaje w DOM po zamknięciu". Poprawka: nasłuchiwać `(close)` i emitować `closed` (albo ponownie wołać `showModal()`); dodać test wywołujący `dialog.close()` bezpośrednio. Obecny test (spec:424) sprawdza tylko `preventDefault`.
- **[en/pl/de/uk.json `secrets.rotateConfirmPrevious`; en.json:3344]** (M2) Kopia obiecuje „unieważni go od razu / invalidates it at once", a BE-322 mówi: na innych instancjach do `voicebot.config-cache.ttl` (maks. 5 min). Wzmianka w nawiasie łagodzi, ale „od razu" zostaje; zmienić na „wkrótce (na wszystkich serwerach do kilku minut)". Analogicznie `endPreviousConfirm` („krótką chwilę") i `limit.hint` („działa od następnej rozmowy") — doprecyzować do „do kilku minut".
- **[en/pl/de/uk.json `secrets.rotateConfirm`]** (M3) „Obecny będzie działał jeszcze 24 godziny" jest zaszyte na stałe, a okno to właściwość platformy (`voicebot.platform.tool-secret-grace`). Nie mówić liczby; wskazać datę z `previousToolSecretValidUntil` po rotacji (dialog już ją pokazuje).

### ⚠️ Security Concerns
- Sprawdzone, bez zastrzeżeń: sekret rotacji żyje tylko w `revealed` (signal) i `[value]` inputu dialogu; brak `localStorage`/`sessionStorage`, brak logowania (`LoggingService`/`ErrorHandler` nie dostają ciała odpowiedzi ani żądania), `onDestroy` czyści sygnał, serwis nie cache'uje, a `HttpErrorResponse` nie niesie ciała żądania. Klucz API i sekret webhooka są write-only (pole `password`, `autocomplete="new-password"`, reset po zapisie, nigdy nie wypełniane z GET).
- **[voicebot-page.component.ts:483, 576–593; .ts:467]** (S1, niski) Pole sekretu webhooka nie jest czyszczone po `deleteConfig`/`reload()` ani po 409 (zostaje w pamięci i w polu). Wywołać `webhookSecret.reset('')` w `load()`/`applyConfig(c, true)` oraz przy `ngOnDestroy`.
- **[copy-to-clipboard.ts:19–28]** (S2, niski) Fallback `execCommand` dokleja `<textarea>` do `document.body`, a przy otwartym modalnym `<dialog>` reszta strony jest `inert`; kopiowanie może się nie udać w kontekście niezabezpieczonym. Doklejać textarea do `document.activeElement?.closest('dialog') ?? body`. Schowek systemowy po kopiowaniu sekretu pozostaje poza naszą kontrolą; warto dodać zdanie w ostrzeżeniu dialogu.

### 🏗️ Architecture / Pattern Violations
- **[voicebot-page.component.ts:405–417, 503–511]** (A1) Po pierwszej rotacji w stanie pustym lokalny `config` jest łatany, a potem `applyConfig(c, false)` nie resetuje formularza. Formularz pokazuje limit 1 (domyślny), a serwer utworzył konfigurację bez limitu (`unlimited`); `isConfigured && !dirty` wyłącza „Zapisz" do pierwszej edycji. Admin może więc uznać, że limit 1 obowiązuje. Po pierwszym refreshu z `configured` zmieniającym się false→true wywołać `applyConfig(c, true)`, gdy formularz jest pristine.
- **[voicebot-page.component.ts:287]** (A2) Nieznany `region` z serwera jest po cichu zamieniany na `US` i przy zapisie nadpisany. Lepiej zachować wartość i dodać ją jako opcję albo pokazać błąd.
- **[voicebot-page.component.ts:610–612, html:37–41]** (A3) Przycisk „Wczytaj ponownie" przy 409 kasuje niezapisane zmiany bez dodatkowego potwierdzenia (kopia banera o tym informuje, więc akceptowalne). Rozważyć zachowanie edycji i pokazanie różnic.
- **[voicebot-page.component.ts:221–224]** (A4) `urlsMissing` zapala się tylko gdy oba adresy są `null`; gdy brakuje jednego, wiersz znika bez wyjaśnienia (spec:534 pokrywa tylko oba). Pokazywać komunikat per wiersz.
- **[voicebot-page.component.html:445–462]** (A5) Przycisk „Usuń konfigurację" jest aktywny także przy `aiAgentsAllowed=false` (reszta formularza read-only). Czy BE to dopuszcza, jest niezweryfikowane; jeśli tak, zostawić, jeśli nie, ukryć.

### 🔧 Improvements & Suggestions
- **[voicebot-page.component.ts:655–660]** (I1) Odliczanie 429: `setTimeout` jest czyszczony w `onDestroy` (OK, brak wycieku), ale: brak ogłoszenia dla czytników po odblokowaniu przycisku, `seconds*1000` > 2^31 ms przepełniłoby się (zabezpieczyć `Math.min`), a po odświeżeniu strony blokada znika (kolejny klik daje kolejne 429 i zużywa limit; BE liczy też nieudane próby). Zapisać `retryAfter` w stanie strony jest wystarczające, trwałość niepotrzebna.
- **[voicebot-page.component.ts:620]** (I2) Fallback `3600` s przy braku `Retry-After`/`retryAfterSeconds` to zgadywanie; komunikat „za około 60 min" może wprowadzać w błąd. Użyć wariantu bez liczby.
- **[voicebot-tool-secret-dialog.component.ts:240–242, 264]** (I3) A11y: Esc zablokowany świadomie (uzasadnione), ale warto dodać `aria-describedby` także na hint nagłówka oraz dopisać w `secretDialog.warning`, że Esc nie zamyka. Fokus po zamknięciu wraca na „Generuj/Rotuj" (dobrze), lecz gdy przycisk jest wtedy `disabled` (np. 429 tuż po), fokus ginie; fallback na nagłówek strony.
- **[voicebot-page.component.html:15, 6–10]** (I4) Dwa regiony `role=status` (strona i dialog) oraz pill statusu; OK, ale `announcement` na stronie jest ustawiany także dla `notify()` z toastem, więc czytnik może ogłaszać dwukrotnie (toast + live region). Sprawdzić `NotificationService`.
- **[voicebot-page.component.ts:64–99]** (I5) Cztery prawie identyczne funkcje walidujące (`noWhitespaceOrControl`, `headerSafe`, `noControlChars`, `integerValue`) — wynieść do wspólnego pliku z testami jednostkowymi.
- **[voicebot-page.component.html]** (I6) Linie > 100 znaków w szablonie (Prettier nie sprawdza HTML w tym repo); zgodnie z regułą `printWidth: 100` warto sformatować.
- **[TASKS-FRONTEND.md]** (I7) Status 🔧 jest poprawny, liczniki spójne (1/1/2). Notatka „nie oglądane w przeglądarce" — zostaje otwarte kryterium akceptacji. Ścieżka agenta w tickecie (`pages/voicebot-config/`) różni się od faktycznej (`pages/settings/voicebot/`) — poprawić.

### ✅ Positive Observations
- Wersja traktowana wyłącznie przez `?? null`, nigdy truthiness; test na `version: 0` (spec:208) i `version null` w stanie pustym.
- Limit: `unlimited` XOR liczba jest budowany z `getRawValue()`; 0 zostaje 0 (nie `null`); pole liczby wyłączane w trybie „Bez limitu"; walidacja całkowita 0–1000; stany `limitIsZero` i `effectiveNote`.
- Wszystkie żądania z `SKIP_ERROR_TOAST` i jedna klasyfikacja błędów (`classifyVoicebotError`): 409 (3 kody), 400 z mapą pól (komunikaty serwera nie są pokazywane), 429 z `Retry-After`/`retryAfterSeconds`; brak automatycznych ponowień, testy to potwierdzają.
- Podwójne zatwierdzenie zablokowane; `takeUntilDestroyed` na każdym strumieniu; `OnPush`, standalone, signals, selektor `app-`.
- `aiAgentsAllowed=false`: formularz wyłączony, sekcja sekretów ukryta (zgodnie z uwagą BE-322), ostrzeżenie `AI_AGENTS_NOT_ALLOWED` nie jest duplikowane.
- Dobre a11y bazowe: etykiety, `aria-invalid`, `aria-describedby`, fokus na pierwsze błędne pole, nazwy przycisków kopiowania z treścią, jeden `h1`.
- Parytet i18n 4 języków (w tym ukraiński) bez braków, kopia oparta na kodach ostrzeżeń z fallbackiem `warnings.unknown`.

### Summary
⭐⭐⭐⭐ (4/5) — solidna, dobrze przetestowana implementacja bez blokerów architektonicznych; do poprawy przed merge: natywne zamknięcie dialogu z sekretem (M1) oraz niedokładna kopia o natychmiastowym unieważnieniu i stałych 24 h (M2, M3). Nie zweryfikowano w przeglądarce (rzeczywiste zachowanie Esc w Chrome/Firefox, kontrast, 1366 px).

## Review: FE-194 Voicebot (test połączenia, karta wykorzystania) — 2026-12-10

Zakres: niezacommitowane zmiany na `feature/tenant-voicebot-config` (strona voicebota, dwa nowe komponenty, serwis, SCSS, i18n x4). Kontrakty BE-329/BE-330 porównane z kodem backendu. Uruchomione: 2 pliki spec (95/95 zielone), eslint i prettier --check na zmienionych plikach bez uwag. Bez `ng build` (budżety) i bez przeglądarki.

### 🐛 Bugs / Critical Issues
- **[voicebot-connection-test.component.ts:80–86; voicebot-page.component.ts:249, 672]** (M1, Major) Przeterminowany wynik testu po zmianie ZAPISANEJ konfiguracji. Wynik jest czyszczony tylko, gdy zmieni się `request`/`disabled`, a dla wartości zapisanych request to `{apiKey:null, agentId:null, region}`. Usunięcie konfiguracji (region `US` przed i po) zostawia „Połączenie działa: klucz ma dostęp do agenta” przy pustym formularzu. Tak samo po `reload()` po 409 (inny admin zmienił klucz/agenta) i po zapisie nowego limitu (`AGENT_LIMIT_BELOW_OURS` zostaje). Poprawka: input `configKey` (np. `usageRefreshKey()`/`version`) czyszczący `result`/`failure` i unieważniający żądanie w locie (`sent` porównywać także z kluczem). Dodać test „delete po udanym teście” i „zmiana wartości w trakcie żądania”.

### ⚠️ Security Concerns
_None identified._ Klucz trafia wyłącznie do ciała POST/PUT, brak storage i logów, `SKIP_ERROR_TOAST`, `hint` backendu nie jest renderowany, reguła zmiany regionu zgodna z backendem.

### 🏗️ Architecture / Pattern Violations
_None identified._

### 🔧 Improvements & Suggestions
- **[voicebot-page.component.spec.ts:728]** (m1) Asercja fokusu `toMatch(/vb-api-key|^$/)` przechodzi także, gdy fokus nie został przeniesiony (body ma puste id). Oczekiwać dokładnie `vb-api-key` po `await fixture.whenStable()`.
- **[voicebot-usage-card.component.ts:108; .html:11–16]** (m2) Każdy automatyczny poll (15 s) pokazuje spinner w „Odśwież” (zmiana szerokości przycisku, `aria-disabled` miga), a kliknięcie w trakcie jest po cichu ignorowane (`:85`). `loading` ustawiać tylko dla odświeżenia ręcznego; klik w trakcie pollu powinien oznaczyć je jako ręczne.
- **[voicebot-connection-test.component.html:8]** (m3, a11y) Przy 429 natywne `disabled` zabiera fokus z przycisku, a odblokowanie nie jest ogłaszane. Użyć `aria-disabled` (guard w `run()` już jest). Stan „Testowanie...” też nie jest w live region.
- **[voicebot-usage-card.component.html:111]** (m4) `role="alert"` dla błędu z tła przerywa czytnik; przy migotaniu błąd/sukces powtarza się. Dla `stale` wystarczy `role="status"`.
- **[voicebot-usage-card.component.spec.ts]** (m5) Brak testów: `refreshKey` anuluje żądanie w locie i czyta od razu, `allowed` true→false czyści dane, timeout 10 s, ogłoszenie po ręcznym odświeżeniu, pułap backoffu. W spec strony (:885–895) `useRealTimers()` przenieść do `afterEach`.
- **[public/i18n/en.json, uk.json]** (m6) en miesza „organisation” (nowe teksty) z „organization” (istniejące); uk miesza „Voicebot вимкнено” z „бота”/„голосового бота”.
- **[voicebot-usage-card.component.ts]** (m7, nit) Gdy interceptor zwróci `EMPTY` (`SessionEndedError`), `inFlight`/`loading` zostają true; dziś nieszkodliwe (nawigacja niszczy komponent), `finalize` byłby odporniejszy.

### ✅ Positive Observations
- Polling: brak nakładania żądań (flaga niezależna od `Subscription`), sprzątanie timera, żądania i listenera w `onDestroy`, pauza przy ukrytej karcie, backoff z pułapem, 401 od razu na 5 min.
- Błąd żądania testu jest oddzielony od wyniku testu; blokada 429 przeżywa zmianę wartości.
- `equal` w `testRequest` zapobiega kasowaniu wyniku przez niezwiązane zdarzenia formularza.
- i18n: 171 kluczy w każdym z 4 języków, zgodne placeholdery; nieznane kody ostrzeżeń i błędów mają fallback.

### Summary
⭐⭐⭐⭐ (4/5) — solidna implementacja bez blokerów bezpieczeństwa; przed merge poprawić M1 (przeterminowany wynik testu), reszta drobna. Werdykt: APPROVE po poprawieniu M1.

## Review: FE-195 przełącznik „Agenci AI” w panelu platformy — 2026-12-10

Zakres: niezacommitowane zmiany w `features/tenants/` (nowy `tenant-ai-agents-toggle`, add/edit modal, lista, model, spec) i i18n x4. Kontrakt BE-320 porównany z kodem. Uruchomione: `tenant-ai-agents.spec.ts` (10/10), eslint i prettier --check bez uwag. Bez `ng build` i bez przeglądarki.

### 🐛 Bugs / Critical Issues
- **[tenant-edit-modal.component.ts, `save()` → `catchError`]** (M1, Major) Po nieudanym zapisie przełącznik jest cofany do `tenant().aiAgentsEnabled`, a toast mówi „Spróbuj ponownie”. Ponowne „Zapisz” nie ma już zmiany: brak potwierdzenia, pole pominięte w PATCH, toast sukcesu, agenci AI nadal włączeni (lub wyłączeni przy próbie włączenia). Administrator może uznać, że wyłączył uprawnienie. Przy błędzie sieci/timeoucie „wartość z serwera” jest ponadto tylko przypuszczeniem. Poprawka: usunąć `setValue` w `catchError` (lista nie jest odświeżana, więc stan w UI się nie zmienia; ponowienie znów pyta o potwierdzenie) i zmienić test „restores the server value…”. Jeśli cofnięcie ma zostać, toast musi mówić, że przełącznik przywrócono i zmianę trzeba zaznaczyć ponownie.

### ⚠️ Security Concerns
_None identified._ Endpoint `SUPER_ADMIN`, pole pomijane bez zmiany, nazwa tenanta w potwierdzeniu interpolowana bezpiecznie.

### 🏗️ Architecture / Pattern Violations
_None identified._

### 🔧 Improvements & Suggestions
- **[i18n/en.json, de.json: `admin.tenants.aiAgents.help`, `confirmDisable`]** (m1) „new calls go to agents” / „neue gehen an Agenten” tuż po „AI agents” / „KI-Agenten” czyta się jak „trafią do agentów AI”. Użyć „human agents” / „menschliche Agenten” (pl i uk mają „konsultantów”).
- **[shared/components/confirm-dialog]** (m2, a11y, zastane) `<dialog>` bez `aria-labelledby`/`aria-describedby`; fokus ląduje na „Zostaw włączonych”, więc czytnik może nie odczytać skutków. Dodać id na `.confirm-dialog__message` i `aria-describedby`.
- **[tenant-ai-agents-toggle.component.scss]** (m3, a11y) Natywny input jest ukryty, a tor i kciuk to same tła: w `forced-colors: active` przełącznik i jego stan znikają. Dodać `@media (forced-colors: active)` z `border`/`background: CanvasText|Highlight`.
- **[tenant-ai-agents-toggle.component.scss:1]** (m4) Tokeny motywu wewnątrz modala z zakodowanym białym tłem: w ciemnym motywie ciemny box w białym oknie. Czytelne; do obejrzenia na local-demo.
- **[tenant-ai-agents.spec.ts]** (m5) Brak: błąd po potwierdzonym wyłączeniu + ponowne „Zapisz” (ujawniłoby M1); zdarzenie `cancel` na dialogu potwierdzenia (test Escape sprawdza tylko, że host nie robi `preventDefault`); Escape bez potwierdzenia zamyka modal; przełączenie dwa razy pomija pole; `afterEach(() => http.verify())`.
- **[tenant-edit-modal.component.ts]** (nit, zastane) 5xx daje dwa toasty (interceptor + komponent, brak `SKIP_ERROR_TOAST`).
- Poza zakresem FE (BE-320): `Tenant` nie ma `@Version` ani `@DynamicUpdate`, więc równoległy `PATCH /{id}/config` może przywrócić stare `ai_agents_enabled` (wąski wyścig, do osobnej weryfikacji).

### ✅ Positive Observations
- PATCH wysyła `aiAgentsEnabled` tylko przy zmianie; wyłączenie wymaga potwierdzenia, anulowanie przywraca przełącznik i nic nie wysyła.
- Escape trafia do dialogu potwierdzenia i nie zamyka modala edycji.
- Natywny checkbox z `role="switch"`, etykieta, `aria-describedby`, widoczny fokus, `prefers-reduced-motion`.
- Komplet 8 kluczy w pl/en/de/uk, nazwy menu zgodne z `nav.*`; lista z backendu zawiera `ai_agents_enabled`.

### Summary
⭐⭐⭐⭐ (4/5) — czysta, mała implementacja zgodna z kontraktem; przed merge poprawić M1. Werdykt: APPROVE po poprawieniu M1.

## Review: FE-196 edytor IVR, węzeł VOICEBOT wg trybu bota — 2026-12-12

Zakres: niezacommitowany diff `frontend/` + `ivr-editor.component.spec.ts`; porównane z `IvrEngineServiceImpl`, `ElevenLabsEscalationService`, `ElevenLabsStreamEndService`. Uruchomione: spec 13/13, eslint i prettier (ivr) bez uwag, parytet kluczy i placeholderów pl/en/de/uk (176 kluczy, zgodne). Bez `ng build` i przeglądarki.

### 🐛 Bugs / Critical Issues
- **[ivr-editor.component.ts, `canReachQueue`]** (Medium) Fałszywe ostrzeżenie `warnVoicebotEscalateNoQueue`. Po `escalate` backend kolejkuje także bez węzła `QUEUE_TRANSFER`: `PLAY_AUDIO` bez `next` (`IvrEngineServiceImpl:1635-1641`, `endAfterBot:1039-1041`; tak wygląda nowo dodany węzeł audio), `SET` bez `next` (`:1959-1962`), puste cele MENU/IF/SWITCH (`:1553-1558`), cykl (`StackOverflowError` w `resumeAfterBot`). Rozmówcę traci tylko `HANGUP` (OD-21). Poprawka: ostrzegać, gdy nie ma drogi do `QUEUE_TRANSFER` ORAZ osiągalny jest `HANGUP`. Implementacja jest zgodna z literą ticketu.
- **[backend, IvrEngineServiceImpl.java:2126]** (poza zakresem FE, potwierdzone) `escalate` sprawdzane tylko `!= null`; edytor zapisuje `""` (`ivr-editor.component.ts:492-497`), więc `transitionToNextNode("")` → `fallbackToDefaultQueue`, a `queue_id` węzła jest pomijane. Poprawka: `hasTarget(escalateOpt)`; razem z nią zmienić `ASR_NLU.queueHint`, `ASR_NLU.escalate` i `warnVoicebotNoEscalate` w 4 językach.

### ⚠️ Security Concerns
_None identified._ Brak `innerHTML`, znaczniki usunięte z tłumaczeń.

### 🏗️ Architecture / Pattern Violations
_None identified._

### 🔧 Improvements & Suggestions
- **[i18n `ASR_NLU.queueHint`]** (Low) Sugeruje, że kolejka węzła działa przy podłączonym `escalate`. W drzewach z edytora w trybie `ASR_NLU` nie jest używana wcale (`:2126-2130` tylko przy braku opcji).
- **[ivr-editor.component.html, textarea promptu]** (Low) W `ASR_NLU` podpowiedź `$` nadal otwiera listę zmiennych, choć zmienne nie są podstawiane.
- **[i18n `ELEVENLABS_AGENT.queueHint`]** (Low) Pomija, że po bocie kolejka węzła ma pierwszeństwo także przy ślepych końcach drzewa (`botQueueId`).
- **[ivr-editor.component.ts, `voicebotWarnings` default]** (nit) Zapis w trakcie ładowania lub po błędzie trybu nie ostrzega o pustych wyjściach (świadome).
- **[spec]** (Low) Brak testów: ślepy koniec `PLAY_AUDIO`/IF/SWITCH, zerwane odwołanie w środku ścieżki, `ASR_NLU` z podłączonymi wyjściami, `SKIP_ERROR_TOAST` w `getVoicebotMode`.

### ✅ Positive Observations
- Teksty trybu `ELEVENLABS_AGENT` zgodne z backendem (next/escalate/fallback, komunikat, powrót do 3 sesji).
- Nieznane pola węzła (`bot_variables`) przechodzą przez spread w mapowaniu i edycji.
- Przejście grafu odporne na cykle i zerwane odwołania; `aria-describedby` i `<dl>` poprawne.

### Summary
⭐⭐⭐⭐ (4/5) — bez blokerów; do poprawy fałszywe ostrzeżenie o ścieżce `escalate`.

## Re-review: FE-196 poprawki — 2026-12-12

- Ostrzeżenie `escalate` (HANGUP osiągalny i brak kolejki), teksty ASR_NLU x4, brak `$` w prompcie ASR_NLU, testy: poprawne (spec 22/22, eslint, prettier). Uwag blokujących brak. ⭐⭐⭐⭐⭐ (5/5).

## Review: FE-197 (zmienne `bot_*` w edytorze IVR, adres `save_data`) — 2026-12-13

### 🐛 Bugs / Critical Issues
_None identified._

### ⚠️ Security Concerns
_None identified._ Brak `innerHTML`; ostrzeżenie o danych osobowych przy `bot_input_variables` jest.

### 🏗️ Architecture / Pattern Violations
_None identified._

### 🔧 Improvements & Suggestions
- **[bot-name-list.component.ts:55-65, Low]** Nazwa odrzucona walidacją zostaje w polu, a "Zapisz" (blur, `change`, błąd) zapisuje drzewo bez niej i pokazuje sukces. Warto dodać ostrzeżenie przy zapisie albo nie czyścić uwagi użytkownika toastem sukcesu.
- **[ivr-editor.component.ts, openModal/onSaveFailed, Low]** Po 400 przycisk "Zapisz" jest jeszcze `disabled`, więc `document.activeElement` to zwykle `body` i zamknięcie dialogu nie przywraca fokusu. Zapamiętać element przed `doSave()`.
- **[ivr.service.ts:43-48, Low]** `SKIP_ERROR_TOAST` wycisza też status 0/403 i `detail` innych 4xx/5xx; zostaje tylko ogólne `errorSave`. Dla błędów bez pól `nodes.*` pokazać `detail` (`usableServerText`) lub komunikat sieci/uprawnień.
- **[ivr-editor.component.spec.ts, Info]** Brak testu Escape/focusout listy `$` i powrotu fokusu z dialogu.

### ✅ Positive Observations
- Reguły kluczy i nazw wejściowych oraz jedyna blokada zapisu (`MATCHES_REGEX` + `${bot_`) zgodne 1:1 z `BotIvrVariables`; `bot_` odrzucany tylko przy dodawaniu.
- Listy zachowane w trybie `ASR_NLU`/nieznanym; pusta lista nie jest wysyłana.
- `setBotNames` po `nodeId`; lista `$` obsługiwana klawiaturą.
- 127/127 testów dwóch spec, Prettier czysty, lint 0 błędów (10 ostrzeżeń).

### Summary
⭐⭐⭐⭐ (4.5/5) — bez blokerów; trzy drobne uwagi UX. Nie sprawdzono w przeglądarce (DoD).

## Review: FE-198 (dane z IVR i od bota, voicebot-context) — 2026-12-14

### 🐛 Bugs / Critical Issues
- **[voicebot-context.component.ts, apply(), Medium]** Gdy na ekranie są dane, a kolejna odpowiedź jest `incomplete`, cały nowy wynik jest odrzucany. Scenariusz: 1. odczyt: etapy OK, handover 500 (widać dane bota); "Spróbuj ponownie": etapy 500, handover OK; pobrane dane IVR przepadają i panel dalej pokazuje stare. To samo przy odświeżeniu po CONTACT_ASSIGNED. Handover 403 (dostęp odebrany) razem z etapami 500 też zostawia stare dane. Poprawka: trzymać ostatnią wartość osobno dla każdego źródła (dla bieżącego `contactId`); błąd przejściowy zachowuje wartość źródła, 4xx ją czyści, sukces nadpisuje; scalać po tym. Dodać test.

### ⚠️ Security Concerns
_None identified._ Brak wycieku między kontaktami (switchMap + `view()` filtrujące po contactId + remount per karta), brak console/storage/innerHTML, `SKIP_ERROR_TOAST`, backend daje `no-store`.

### 🏗️ Architecture / Pattern Violations
_None identified._

### 🔧 Improvements & Suggestions
- **[component.ts, konstruktor, Low]** 403 przy dzwonieniu leczy tylko CONTACT_ASSIGNED. Jeśli `agentId` zostanie ustawione dopiero przy odebraniu (`AgentCallController` -> `assignAgent`, bez eventu; CALL_INCOMING bez agentId), panel nie zapyta ponownie do przełączenia kart. Rozważyć reload przy przejściu karty w ACTIVE. Niezweryfikowane w działającym systemie.
- **[component.html, .vbc__partial, Low]** Ostrzeżenie i retry są na końcu przewijanego panelu; przy długim streszczeniu konsultant nie zobaczy, że brakuje danych. Przenieść na górę `vbc__body`. `role="status"` wstawiany razem z treścią bywa nieodczytywany.
- **[component.ts, apply(), Low]** Retry ze stanu `error` zakończony częściowym sukcesem: `retried` jest false przez `!applied.incomplete`, przycisk znika, fokus spada na `body`.
- **[model.ts, toHandoverContext + html, Low]** Zapisany `reason/summary` (także z wcześniejszej sesji/transferu) ukrywa notę o awarii bota (`fallback && !hasText`), którą FE-190 pokazywał zawsze przy fallbacku.
- **[component.ts, load(), Info]** CONTACT_ASSIGNED w stanie `loading` chowa wiersz ładowania na 400 ms i restartuje timeout.
- **[model.ts / scss, Info]** Zmiana zachowania FE-190: klucze `collected_data` nie są już humanizowane, wszystkie wartości w foncie mono. Potwierdzić, że zamierzone.
- **[spec, Info]** Brak testów: częściowy błąd z zamianą źródeł, dwa 500, 403 na handover przy odświeżeniu, spóźniona odpowiedź handover poprzedniego kontaktu.

### ✅ Positive Observations
- Izolacja błędów źródeł (`source()` + forkJoin), anulowanie starych żądań, subskrypcja WS z `takeUntilDestroyed` filtrowana po contactId.
- Kontrakt zgodny z BE-345 (204 -> null, pola opcjonalne), klucze i18n spójne w pl/en/de/uk.
- 37/37 testów spec, Prettier czysty, ESLint bez uwag dla komponentu.

### Summary
⭐⭐⭐⭐ (4/5) — bez blokerów i bez ryzyka pomieszania klientów; przed commitem warto naprawić scalanie częściowych odpowiedzi.

---

## Review: FE-200 — 2026-12-16

Scope: auth.service.ts, auth.interceptor.ts, error-handler.interceptor.ts, auth-incomplete.ts, login/change-password components, websocket.service.ts, i18n. Specs run via `ng test` (10 files, 218 tests green). Note: plain `npx vitest` fails ("initTestEnvironment") for Angular specs, use `ng test --include`.

### Bugs / Critical Issues
- **[Medium] [auth.service.ts verifyMfa map() ~L225 / login.component.onSubmitMfa]** Verify can return a token that is still `pending: PASSWORD_CHANGE` (admin forced a reset after this login started, BE returns only `{accessToken}`). The client stores it as a full session and navigates to the dashboard; the first API call gets 403 PASSWORD_CHANGE_REQUIRED -> `endIncompleteSession` -> notice -> login. Not a security issue (backend enforces) but a confusing bounce and the old session is destroyed. Fix: decode the `pending` claim of the returned token (the client already parses the JWT) and send the user to `/auth/change-password` instead of storing as authenticated, or have the backend add `passwordResetRequired` to the verify body (preferred, contract change).
- **[Medium] [auth.service.ts refresh() ~L316-324 / auth.interceptor.ts L48-51]** `IncompleteSessionError` is not mapped to `EMPTY` in `handle401` (only `SessionEndedError` is), so the initiating request and queued requests surface a raw non-HTTP error to component `catchError`/`error:` handlers on top of the "sign-in not completed" notice (extra "unknown error" text or toast). Treat it like `SessionEndedError`.
- **[Low-Medium] [login.component.onSubmitMfa]** Pending token expires after 15 min; verify then gets 401 (expired JWT) and the UI says "invalid code" forever. Distinguish: on 401 decode `exp` of the pending token, or on a second 401 call `backToCredentials()` with `mfaSessionLost`.

### Security Concerns
- Pending MFA tokens are held only in a private field and a boolean signal, never in TokenService/sessionStorage: verified in code and specs. Verify sends the explicit Bearer; `/auth/mfa/verify` is excluded from the interceptor, so its 401 never triggers refresh. OK.
- **[Low] [endIncompleteSession for PASSWORD_CHANGE]** The pending password-change token is stored with `refreshToken: ''`, so `revokeOnServer` (needs both) is skipped; the pending token lives its 15 min server-side. Low impact (it can only change the password); revoke with the access token alone.
- **[Pre-existing, confirmed]** Wrong current password in a forced change returns 401 -> `handle401` -> refresh with empty refresh token -> `NoRefreshTokenError` -> logout. The user loses the change-password page on a typo. Fix: add `/auth/change-password` to the interceptor's 401-skip list (or pass a SKIP flag) so the 401 reaches the form; not made worse by this PR but now more visible because the forced path is the only way in.

### Architecture / Pattern Violations
- **[Low]** Mixed responsibility: `endIncompleteSession` in AuthService calls `injector.get(TranslocoService)` lazily; acceptable (cycle avoidance), keep the comment.

### Improvements & Suggestions
- 403 MFA_REQUIRED / PASSWORD_CHANGE_REQUIRED: one notice via idempotent `endIncompleteSession` (hadSession guard + generation bump), `notifyHttpError` returns early so no second "forbidden" toast; WS `AUTH_INCOMPLETE` halts without refresh/reconnect (spec covers both ERROR frame and close reason). Good.
- Forced reset then MFA path: change-password clears local state, begins pending MFA, login page opens on the code step; verify marks the same sid family. Correct; component spec covers navigation. `backToCredentials` falls back to the email step when no email is known: good.
- After deploy, MFA users with live sessions are bounced once at refresh with the notice; users with `password_reset_required=true` and a live session too. Mention in release notes (ticket already asks).
- i18n: PL strings have diacritics; confirm de/uk keys for `sessionIncomplete`, `mfaSessionLost`, `mfaTooManyAttempts` are really translated, not copied (not checked line by line).
- Specs missing: verify returning a PASSWORD_CHANGE-pending token; IncompleteSessionError reaching a component.

### Positive Observations
- Contract fields fixed (`mfaRequired`, no `mfaToken`), code input sanitises paste, focus management and `aria-invalid`/`aria-describedby`, in-flight double-submit guard, pending login revoked on leave/destroy, ownership check (`this.pendingMfa === pending`) against races.

### Summary
⭐⭐⭐⭐ (4/5) — secure handling of pending tokens and clean 403/AUTH_INCOMPLETE paths; the PASSWORD_CHANGE-after-verify edge and the leaked `IncompleteSessionError` should be fixed before merge.

## Re-review: BE-315 + BE-316 + BE-361, część frontendowa — 2026-12-16

Zakres: `ai-summary.service.ts` (+spec), `ai-summary-panel` (ts/html/spec), `softphone.service.ts`, `call-lifecycle.service.ts` (+spec), i18n pl/en/de/uk. Testy celowane (`ng test --include`): 4 pliki, 60 testów, zielone. Nie uruchamiano w przeglądarce.

### Bugs / Critical Issues
_None identified._

### Security Concerns
_None identified._

### Architecture / Pattern Violations
_None identified._ Standalone, signal/computed, `takeUntilDestroyed`; `answerRefused$` jako Subject w tym samym stylu co `answered$`.

### Improvements & Suggestions
- **[Should-fix] [call-lifecycle.service.ts, subskrypcja `answerRefused$`]** Po odmowie status agenta jest ustawiany na sztywno na `AVAILABLE`. Agent na przerwie (BREAK), w trakcie ACW albo mający inny kontakt dostanie `AVAILABLE`, bo optymistyczne ACTIVE przestawiło go na BUSY, a poprzedni status nie jest zapamiętany. Zapamiętaj status sprzed odebrania (w `answerCall` / w efekcie ACTIVE -> BUSY) i przywróć właśnie ten; albo nie zmieniaj statusu, jeśli przed odebraniem agent nie był AVAILABLE.
- **[Should-fix, zależne od BE-235] [incoming-call-alert.service.ts `handleCallIncoming`]** Dopóki backend rozsyła `CALL_INCOMING` bez `agentId` do wszystkich agentów, każdy agent dzwoni przy każdym połączeniu przychodzącym, zajmuje jedyną kartę telefonu (`MAX_PHONE_TABS = 1`) i po odebraniu dostaje 409 + wymuszone AVAILABLE. Rollback jest dobrą siatką bezpieczeństwa, ale nie zastępuje usunięcia rozgłoszenia (patrz sekcja w CR-BACKEND.md). Po BE-235 dodać też test: `CALL_INCOMING` nie dzwoni u nie-agenta.
- **[Low] [softphone.service.ts `rollbackRefusedAnswer`]** Każde 4xx (także 404 przy zakończonym połączeniu, 403) kasuje sesję i kartę. To zamierzone, ale 404 po rozłączeniu klienta powinno raczej iść ścieżką `remoteHangup` (ACW), a nie zamykać kartę bez dyspozycji; sprawdzić, czy kontakt zakończony przez klienta nadal wymaga dyspozycji.
- **[Low] [ai-summary-panel]** Przycisk zostaje zablokowany do końca życia komponentu po 409 (`notAllowed`); przy zmianie `contactId` na wejściu stan błędu powinien być zerowany (sprawdzić, czy komponent jest odtwarzany per karta).
- **[Low]** `SKIP_ERROR_TOAST` na hold/mute/hangup: poprawne (UI kończy lokalnie), ale błąd `hold`/`mute` nie ma żadnej informacji dla agenta; rozważyć cofnięcie optymistycznego stanu przy 4xx tak jak w `answerCall`.

### Positive Observations
- 409 mapowany na osobny błąd z własnym komunikatem (klucz we wszystkich czterech językach), przycisk wyłączony (ponowna próba nie ma sensu) i brak podwójnego toasta dzięki `SKIP_ERROR_TOAST`.
- Rollback odebrania jest ograniczony do sesji o tym samym `contactId` (`current?.contactId !== contactId`), więc spóźniona odpowiedź nie skasuje innej rozmowy; `answered$` nie jest emitowane po odmowie.
- Testy pokrywają odmowę, brak rollbacku przy 5xx i mapowanie 409.

### Summary
⭐⭐⭐⭐ (4/5) — zmiana poprawna i przetestowana; do poprawy sztywne `AVAILABLE` po odmowie, a właściwe usunięcie "dzwoniących wszystkich agentów" wymaga BE-235.

---

## Review: FE-204 + FE-205 — 2026-12-16

Zakres: `features/account/security/*`, `core/services/mfa.service.ts`, `auth.service.ts#completeMfaSetup`, navbar, trasy `account/security` (admin/supervisor/agent), `admin-user-list` i `user-list` (reset MFA), i18n pl/en/de/uk, specy. Weryfikacja: 9 plików specowych (162 testy) zielone, `npm run lint` 0 błędów (10 warningów sprzed zmian), Prettier OK, klucze i18n zgodne we wszystkich 4 językach.

### Must-fix
- **account-security.component.ts:92-105 (+ html:129-138)** `codeInvalid` / `codeErrorMessage` to `computed()` bez żadnej zależności sygnałowej (`codeControl` zwraca stałą kontrolkę, a `ctrl.invalid/dirty/touched` nie są sygnałami). Wartość zostaje zapamiętana przy pierwszym odczycie (przed dotknięciem pola, czyli `false`/`null`), więc komunikat „kod 6 cyfr” i `aria-invalid` z walidacji lokalnej nigdy się nie pojawią. Test z linii 200 sprawdza tylko brak requestu, nie komunikat, więc tego nie wykrywa. Ten sam wzorzec jest w `login.component.ts:140` (do sprawdzenia osobno). Poprawka: sygnał z `statusChanges`/`events` (`toSignal`) albo zwykłe metody wywoływane w szablonie (OnPush odświeża się po zdarzeniach `input`/`submit`); dopisać test na widoczność błędu po `submitCode()` z `'12'`.

### Should-fix
- **auth.service.ts:277-279** Gałąź `passwordResetRequired` zapisuje `refreshToken: ''` i nadpisuje w sessionStorage prawdziwy refresh token w pełni zalogowanej sesji. Po stronie serwera token zostaje żywy (osierocony), a klient traci możliwość jego unieważnienia przy `logout`. Zachowaj istniejący refresh token (jak w gałęzi sukcesu) albo jawnie unieważnij go przed nadpisaniem.
- **auth.service.ts:262-266 + account-security.component.ts:248-249** `isTokenExpired` bez marginesu: token ważny jeszcze 1-2 s przejdzie jako „świeży”, a `mfa/verify` jest pominięty w interceptorze (brak retry), więc 401 zostanie pokazany jako „nieprawidłowy kod”. Tak samo token unieważniony po stronie serwera (np. reset hasła/sesji) daje wieczne „zły kod” bez wylogowania. Dodaj skew (np. 30 s) przy decyzji o odświeżeniu i przy 401 z `verify` jedno wywołanie przez interceptor (`GET /users/me`), żeby odróżnić martwą sesję od złego kodu.
- **admin-user-list.component.ts:~187 / user-list.component.ts (confirmMfaReset)** Po sukcesie przycisk „Zresetuj MFA” znika z DOM (lista się przeładowuje, `mfaEnabled=false`), a dialog zamknięty — fokus ucieka na `body`. Przywróć fokus na wiersz/ przycisk akcji (np. nagłówek tabeli albo przycisk „Zresetuj hasło” tego wiersza) po `loadUsers()`.
- **admin-user-list.component.ts / user-list.component.ts (`confirmMfaReset`)** Brak testu na wyścig: `loadUsers()` po 409 `MFA_NOT_ENABLED` i `notFound` oraz blokady `mfaResettingId` przy drugim kliknięciu w innym wierszu. Specy `*.mfa-reset.spec.ts` obejmują 5-6 przypadków; dopisz te dwa.
- **top-navbar.component.ts:~96-101** Obsługa `<a href>` + `navigateByUrl` jest poprawna (Ctrl/Meta/środkowy przycisk zostają natywne, `<base href="/">`), ale to dodatkowa logika zamiast `RouterLink`. Akceptowalne wobec specyfikacji bez `ActivatedRoute`; jeśli `provideRouter([])` w specach jest tani, rozważ `RouterLink` + `routerLinkActive` i usunięcie `accountSecurityActive`/`onOpenAccountSecurity`.

### Nit
- **pl.json / en.json / de.json / uk.json `mfaReset.badge`** Klucz nieużywany w żadnym szablonie (martwy tekst); usuń albo użyj jako znacznika MFA w liście.
- **account-security.component.html:165 + .ts:207** Po aktywacji komunikat jest ogłaszany podwójnie (toast `success` + `role="status"` w panelu). Zostaw jedno.
- **account-security.component.ts:268-270** Komentarz mówi `queueMicrotask`, kod używa `setTimeout` — popraw komentarz.
- **account-security.component.html:100-103** Dwa elementy z `copyStatus` (sr-only z `aria-live` i widoczny `aria-hidden`) — poprawne, ale miejsce `aria-live` powinno istnieć w DOM przed zmianą tekstu (jest) — bez uwag, tylko do wiadomości.
- **mfa.service.ts** `GET /auth/mfa/setup` ma efekt uboczny (nowy sekret) i niesie sekret w odpowiedzi; upewnij się po stronie BE, że odpowiedź ma `Cache-Control: no-store`.

### Odpowiedzi na decyzje implementującego
- Link w navbarze jako `<a href>` + `navigateByUrl`: **akceptuję** (patrz wyżej, nit-poziom).
- Trasa `account/security` pod każdym shellem roli: **akceptuję**. Shell zostaje żywy, więc WebSocket i otwarta rozmowa agenta nie są rozłączane; guardy ról na rodzicu (`app.routes.ts`) są zachowane, ADMIN trafia pod `/supervisor`, SUPER_ADMIN pod `/admin`. Brak regresji w nawigacji agenta.
- `completeMfaSetup` (odświeżenie wygasłego tokenu, podmiana access tokenu, refresh zostaje): **akceptuję z poprawkami** z sekcji Should-fix (skew, gałąź `passwordResetRequired`). `sessionGeneration` poprawnie chroni przed wskrzeszeniem sesji po wylogowaniu w trakcie; `SessionEndedError` i `IncompleteSessionError` są obsłużone w komponencie; podwójne kliknięcie blokują `verifying()`/`starting()`.

### Pozytywy
- Sekret i QR tylko w sygnale `setup`, czyszczone przy sukcesie, anulowaniu, `IncompleteSession` i `ngOnDestroy`; brak logów i zapisu do storage (test `never writes the secret…`). Kontrakt 409/429/Retry-After i `SKIP_ERROR_TOAST` obsłużone; `classifyMfaResetFailure` mapuje 409 po `code`, 422 jako „nie znaleziono”.
- `canResetMfa` odpowiada kontraktowi (nie własne konto, ADMIN nie widzi SUPER_ADMIN); klucze i18n kompletne w 4 językach z polskimi znakami.
- Dostępność: fokus po zmianie widoku, `role="alert"` dla błędów, `aria-busy`, `aria-current`, etykiety `aria-label` z nazwą użytkownika.

### Ocena
⭐⭐⭐⭐ (4/5) — dobra, bezpieczna implementacja; blokuje jedynie martwa walidacja lokalna kodu (computed bez zależności) i do poprawy gałąź `passwordResetRequired`.

---

## Re-review: FE-204 + FE-205 — 2026-12-16

Weryfikacja: 5 plików specowych (71 testów: auth.service.mfa, login, account-security, oba `*.mfa-reset`) zielone; `npm run lint` 0 błędów (10 warningów sprzed zmian).

### Status wcześniejszych punktów
- **Must-fix: martwa walidacja** — ZAMKNIĘTE. `account-security.component.ts` (`codeEvents = toSignal(...controls.code.events)`) oraz `login.component.ts` (`formEvents` z merge trzech formularzy, zadeklarowany po `emailStepForm`/`credentialsForm`/`mfaForm`, więc kolejność inicjalizacji jest poprawna). Zmiana w loginie jest czysto addytywna (tylko odczyt sygnału w computed), przepływy FE-200 niezmienione, spec loginu zielony.
- **`passwordResetRequired` kasowało refresh token** — ZAMKNIĘTE (zachowany istniejący token w obu gałęziach).
- **Skew i 401 z `mfa/verify`** — ZAMKNIĘTE. Skew 30 s (`isExpiringSoon`, token bez payloadu traktowany jako wygasły), 401 rozstrzygane przez `GET /users/me` (martwa sesja -> `SessionEndedError`, w tym pusty strumień przez `defaultIfEmpty`).
- **Fokus po resecie** — ZAMKNIĘTE dla ścieżki sukcesu (wiersz -> pierwszy aktywny przycisk, w przeciwnym razie `h1[tabindex=-1]`), z testami.
- **Testy 409/422 + `mfaResettingId`** — ZAMKNIĘTE.
- **Nity** (martwy klucz i18n, podwójne ogłoszenie, komentarz) — ZAMKNIĘTE.

### Analiza ponownej próby (punkt ryzyka)
Pętli nie ma: retry (`post$` w `mergeMap`) leży wewnątrz `catchError`, więc jego błąd nie wraca do tej samej obsługi; maksymalnie 1 ponowne wysłanie. Retry następuje tylko gdy `GET /users/me` żyje ORAZ token zmienił się względem `usedToken`, czyli gdy 401 prawdopodobnie dotyczył tokenu, a nie kodu. Zły kod przy żywym, niezmienionym tokenie = brak retry (test 276). Brak podwójnego wysłania w zwykłych ścieżkach (blokada `verifying()`).

### Nowe ustalenia
- **[Low] auth.service.ts, retry po `token !== usedToken`** Warunek jest heurystyką: jeśli inne żądanie odświeży token równolegle z błędnym kodem, ten sam (już oceniony) kod poleci drugi raz i zużyje kolejną z 5 prób. Rzadkie (rotacja tokenu w oknie kilkuset ms), skutek niewielki. Ewentualnie ograniczyć retry do przypadku, gdy to sam `GET /users/me` wywołał refresh (flaga), albo dopisać test dokumentujący zachowanie.
- **[Low] auth.service.ts** 401 z ponowionego `mfa/verify` nie przechodzi ponownie przez rozstrzyganie sesji i trafia do UI jako „zły kod”, także gdy sesja umarła w międzyczasie. Akceptowalne (kolejna próba użytkownika ją wykryje), ale warto w komentarzu.
- **[Low] admin-user-list / user-list `confirmMfaReset`** Ścieżki 409 `notEnabled` i `notFound` wywołują `loadUsers()` bez przywracania fokusu (przycisk kliknięty przed dialogiem znika po przeładowaniu, fokus wraca na `body`). Użyj tego samego `focusRowAfterReload`. Dodatkowo `setTimeout` po `loading.set(false)` może wyprzedzić render tabeli w trybie zoneless/OnPush (tabela jest pod `@if (loading())`); w testach działa, ale warto zweryfikować ręcznie lub użyć `afterNextRender`.

### Konwencje
Standalone, signals, `takeUntilDestroyed`, OnPush, Prettier i lint bez uwag.

### Ocena
⭐⭐⭐⭐½ (4,5/5) — wszystkie punkty z poprzedniego review zamknięte, brak blokerów; zostały trzy drobne uwagi (heurystyka retry, fokus na ścieżkach błędu).

---

## Review: BE-374 frontend (disposition-save.service, disposition-panel) — 2026-12-17

Ran `ng test --include` for `disposition-save.service.spec.ts` and `disposition-panel.component.spec.ts`: 31/31 green.

**Score: 4/5.** No must-fix.

### Correctness
- `isContactAnonymized` requires `status === 409` AND `err.error.error === 'CONTACT_ANONYMIZED'`; matches the backend ProblemDetail (`error` property from `invalidOperationResponse`). Branch order is right: anonymised first, then plain 409 reconcile via `ContactConflictService`, then generic. A plain 409 (no/other code, null body, string body) falls through correctly; specs cover the regression.
- Disposition call already uses `SKIP_ERROR_TOAST`, so the warning toast is the only one.

### Should-fix / nits
- **S1: state flag lifecycle.** `anonymizedIds` is cleared only by `dismissNotesRefused` (clear button or blanking the text). It is not cleared on a successful save, so the id stays in the singleton's set until reload. Harmless (contactIds are unique, set is tiny) but trivial to fix: dismiss in the `next` handler. No cross-contact leak: the flag is keyed by `contactId`.
- **S2: a11y.** (a) `aria-describedby="disposition-notes-refused"` is set whenever `notesRefused()` is true, but the element renders only when notes are also non-blank, so the textarea can point at a missing id; use the same condition. (b) The notice is not an announced live region: add `role="alert"` (or `aria-live="polite"`) on the notice; the warning toast partially covers screen-reader users but is transient. Focus moves to the textarea after "clear notes" (good). Button is a real `<button type="button">` with visible text and focus-visible style.
- **S3 (nit):** the notice hides when the agent blanks the text by hand (`onNotesChange` dismisses): consistent. If the agent edits to different non-blank text, the notice persists until the next save attempt, which is correct (it would still be refused).
- **S4 (nit):** `.btn--secondary` is added inside the panel's scss only; fine, but the hover fallback colour is hard-coded; prefer a token.
- i18n keys exist in pl/en/de/uk (checked pl, en); texts are clear and use the proper Polish diacritics.

### Positive
- Dedicated machine-code branch instead of overloading the race-conflict path; the draft is kept; toast + inline remedy gives the agent a way to finish wrap-up.

### Summary
4/5: correct and well tested; tidy the flag reset on success and the aria-describedby/live-region details.

---

## Review: słownik zmiennych w edytorze IVR (variable-dictionary, variable-suggest, ivr-editor) — 2026-12-17

### 🐛 Bugs / Critical Issues
- **[MEDIUM] ivr-editor.component.ts:183-188, pl/en/de/uk `supervisor.ivr.voicebot.ASR_NLU.promptHint`** Backend (`buildVoicebotRecordTwiml`) podstawia teraz `${...}` w prompcie VOICEBOT, a `promptVariables` dla ASR_NLU nadal zwraca `[]`, komentarz i podpowiedź mówią, że zmienne nie są podstawiane. Usunąć `promptVariables`, poprawić 4 tłumaczenia i spec.

### ⚠️ Security Concerns
- **[HIGH] ivr-editor.component.ts:205-212** `inputSuggestions` proponuje `customer_*` jako zmienne wejściowe bota (ElevenLabs) bez ostrzeżenia. Zależne od decyzji w CR-BACKEND.

### 🏗️ Architecture / Pattern Violations
_None identified._

### 🔧 Improvements & Suggestions
- **[LOW] `supervisor.ivr.variables.customFieldsHint`** Nie mówi o limitach: 50 pól, 500 znaków; na wejście bota tylko klucze `[A-Za-z0-9_]` do 24 znaków; w polu nazwy zmiennej (maxlength 50) klucz do 34 znaków.

### ✅ Positive Observations
- Jedno źródło słownika, nazwy `customer_*`, `voicebot_*`, `bot_*` zgodne z backendem; goły prefiks `customer_custom_` odrzucany; nasłuchy sprzątane w `DestroyRef`.

### Summary
⭐⭐⭐⭐ — czysta unifikacja; do poprawy rozjazd z backendem dla promptu ASR_NLU.

---

## Review: FE-199 — 2026-12-17 (call-unload-guard.service.ts, agent-shell.component.ts, specs)

**Score: 4/5.** Clean, small, lifecycle correct (verified by reading and by running the specs: 6/6 green, prettier and eslint clean). The only substantive gap is the choice of signal, which misses the dialing window and differs from the predicate used by `RELOAD_BLOCKERS` in `app.config.ts`.

### Must-fix
_None._

### Should-fix
- **S1 [call-unload-guard.service.ts:23] The source is narrower than the existing "call in progress" predicate.** `app.config.ts:45` (RELOAD_BLOCKERS) uses `SoftphoneService.isCallInProgress()` = `callInProgress() || activeCall != null`. `activeCall` is a plain field set in `handleIncomingCall` while `session` is still `null`. This covers the outbound dialing phase: POST `/api/telephony/calls/outbound` -> Twilio rings the agent's device -> `session` is `null` until the `CALL_OUTBOUND` WS event arrives (up to the 1.5 s timer in `handleIncomingCall`). In that window F5 kills the call without a warning. The window is short, but the ticket explicitly lists outbound calls. Fix: make `activeCall` observable (private `signal` mirrored by `activeCall` or an `activeLeg = signal(false)`), and expose one computed (e.g. `anyCallLeg`) used by both the guard and RELOAD_BLOCKERS. The effect cannot use `isCallInProgress()` directly, because `activeCall` is not a signal, so it would not re-run. Alternatively the customer tab can set a short-lived "dialing" flag after the POST.
- **S2 [spec] Shell integration is not tested.** `agent-shell.component.spec.ts` replaces the service with `{}`, so nothing checks that the shell instantiates the guard. Removing `inject(CallUnloadGuardService)` from the constructor would leave every test green. Add one test: provide a stub with a constructor spy/counter and assert it was created via `createComponent`. The spec for the real service also does not use the real `SoftphoneService.callInProgress` (state mapping RINGING/ACTIVE/ON_HOLD/TRANSFERRING true, ENDED false, null false). A mock signal is OK for the guard, but the mapping that the ticket relies on has no test.
- **S3 [ticket report] Missing report on what happens to the contact after a disconnect.** The ticket asks for it ("opisać to w raporcie"). From the code: `agent-recovery.service` sets `callNotRestored = true` for `PHONE` + `IN_PROGRESS` (call not restored after reload); a `RINGING` contact is re-offered via `incomingCall`. Please confirm this in the report and in the ticket (the backend is out of scope).

### Nice-to-have
- **N1 [spec:35-50]** Assert the actual contract: `event.defaultPrevented === true` and `event.returnValue === ''` (currently only the `preventDefault` spy; `returnValue` is untested, although it is the legacy half of the cross-browser combination). A spy on `preventDefault` with `Event` also does not exercise the real default-prevented flag.
- **N2 [spec:55-62]** `vi.spyOn(window, 'removeEventListener')` is not restored (check `restoreMocks` in the vitest config, otherwise `vi.restoreAllMocks()` in `afterEach`). The "destroy" test uses `TestBed.resetTestingModule()`; it works, but `fixture.destroy()` of a host or `TestBed.inject(EnvironmentInjector).destroy()` expresses "component destroyed" better. Counting `addEventListener` calls would also prove "no double registration" after several `set(true)` / `set(false)` cycles.
- **N3 [service:21]** No test for the no-window guard (`DOCUMENT` with `defaultView = null`); the guard is correct, cheap to cover.
- **N4 (UX, decision)** The guard also fires for `RINGING` before "Odbierz". For an incoming call that is still only offered, a reload loses nothing but a re-offer (RINGING is restored by recovery), so the prompt can be seen as noise. For an outbound call (agent leg ringing) it is justified, and the session state does not distinguish the two (`direction` is on the tab, not on the session). Keeping the prompt is the safer choice; just state it as a conscious decision in the report.
- **N5** The existing `LoggingService` (`core/services/logging.service.ts:28`) registers its own `beforeunload`; no conflict (it does not call `preventDefault`).

### Verified, no issue
- **Lifecycle / double registration:** `callInProgress` is a `computed<boolean>`, so transitions ACTIVE -> ON_HOLD -> TRANSFERRING do not re-run the effect; one listener per ENDED-to-active transition, cleanup via `onCleanup` on each re-run and on injector destruction. `effect` in the constructor of a component-level `@Injectable()` is bound to the node injector, so it is destroyed with `AgentShellComponent`. Works with zoneless change detection (effects flush in the CD tick; the delay between `session.set` and listener registration is one tick, negligible).
- **Logout:** soft navigation destroys the shell (`ngOnDestroy` -> `resetForLogout` -> `session.set(null)`), the listener is gone. No `location.href`/`assign` in the logout path (the only ones are `app-update.service` guarded by RELOAD_BLOCKERS, and `social-integrations` OAuth redirect in the admin area, not agent). Note: a hard-navigation logout would still prompt.
- **Scope of shells:** `SoftphoneService` is imported only from `features/agent/**` and `app.config.ts`; `/agent` is the AGENT role only, supervisor/admin shells never hold a softphone call, so scoping to `AgentShellComponent` is correct. All agent routes are children of the shell, so no call outside its lifetime.
- **SSR/no window:** `DOCUMENT.defaultView` null guard is correct and better than a direct `window`.
- **Browsers:** `preventDefault()` + `returnValue = ''` is the standard cross-browser combination (modern Chrome/Firefox/Safari: preventDefault; older Chrome/Edge legacy: returnValue). The prompt appears only after a user gesture on the page, always true during a call. Text is ignored by browsers. A `beforeunload` listener disables bfcache only during a call. `returnValue` is deprecated in typings, but eslint reports nothing.
- **Conventions:** standalone, `inject()`, signals, component-level provider like `AgentHotkeysService`, English comments, prettier/eslint clean.

---

## Re-review: FE-199 — 2026-12-17

**Score: 4.5/5.** S1, S2, S3 and all nice-to-haves are addressed. No must-fix. Verified: targeted run of `features/agent/services/*.spec.ts`, `agent-shell.component.spec.ts`, `app-update.service.spec.ts` = 22 files / 385 tests green; prettier and eslint clean on all changed files.

### Behaviour-preservation check of the `activeCall` getter/setter -> signal
- **Setter/getter semantics:** the ~20 assignments `this.activeCall = x` keep working; a signal write is synchronous, so read-after-write (`this.activeCall = call; ... if (this.activeCall === call)`, `rejectIncomingCall` followed by reads) is unchanged. `signal` default equality is `Object.is`, so re-assigning the same leg or `null` over `null` is a no-op and notifies nobody.
- **Newly reactive reads:** no effect/computed reads `activeCall` indirectly in a way that changes behaviour. The only reactive readers are `callOrLegActive` (guard effect, RELOAD_BLOCKERS is a plain call) and `isCallInProgress()`. The latter is called only from `retryTwilioDevice()` (event handler) and from `doInitializeTwilioDevice` after an `await` (outside any reactive context). `AgentShellComponent.twilioDeviceEffect` calls `initializeTwilioDevice()`, whose synchronous part only writes `twilioDeviceInitializing`, so it does not subscribe to the leg. `endedEffect`, `activeEffect` and `ringingEffect` read session/state signals and wrap the rest in `untracked`, so they do not pick up the leg.
- **Signal writes in reactive contexts:** the setter is called only from Twilio callbacks, timers, HTTP callbacks and user methods. `resetForLogout()` (called from `ngOnDestroy`) and `destroyTwilioDevice()` write the signal, but not from a computed; writes from effects are allowed in this Angular version anyway.
- **Test seam:** the spec still sets `service.activeCall` through the private accessor, which works.
- **RELOAD_BLOCKERS:** `callOrLegActive()` = old `isCallInProgress()` expression (`callInProgress() || activeCall != null`), so the semantics are identical; the "intended outbound window" is now covered in the guard only because the guard becomes reactive to the leg. `isCallInProgress()` is kept as a thin delegate, so the other callers are unchanged. `app-update` spec green.

### Must-fix
_None._

### Should-fix
- **S4 [softphone.service.ts, `handleIncomingCall` / no `call.on('disconnect'|'cancel'|'reject')`] A stale leg is now more costly.** The code never listens to the leg's own lifecycle events; `activeCall` is nulled only by explicit service paths. Where a leg ends without one of those paths (e.g. the remote side cancels during the 1.5 s timeout and `call.reject()` on the already-cancelled call throws before `this.activeCall = null` at the line after it, in the `setTimeout` of `handleIncomingCall`), `activeCall` stays non-null with `session === null`. Before, this only blocked auto-reload; now it also keeps the `beforeunload` prompt on for the whole tab lifetime, and the agent cannot clear it. This is the pre-existing risk, amplified by the new guard, and the case is rare. Cheap fix: in `handleIncomingCall` register `call.on('cancel'|'disconnect'|'reject', () => { if (this.activeCall === call) this.activeCall = null; })` (guarded by identity), or put the `activeCall = null` in a `finally` around `call.reject()` at the timeout branch. Not a blocker; can be a follow-up ticket.

### Nice-to-have
- Add a spec for that stale-leg path (leg set, `reject` throws, `callOrLegActive` ends false) once S4 is done.
- `call-unload-guard.service.ts` doc comment: one line exceeds the prettier width inside the comment ("deliberate: the customer is already waiting on this tab, and a reload drops them. The listener exists only while") — reflow for readability (prettier does not enforce comments).

---

## Re-review 2: FE-199 — 2026-12-17

**Final score: 5/5.** S4 is closed correctly. Targeted run: `features/agent/services/*.spec.ts` + `agent-shell.component.spec.ts` = 21 files / 370 tests green; prettier clean, eslint 0 errors (only the existing `no-console` warnings).

- **Listener leak:** none. `cancel`/`disconnect`/`reject` handlers are registered on the Twilio `Call` object, one set per `handleIncomingCall`; the closure references only the service and the call, so both go away with the call. No handler is registered on `Device` or `window`.
- **Identity guard:** `clearIfCurrent` nulls `activeCall` only when it is still that very call, so a late event of an old leg cannot drop a newer one (consult/transfer: the second leg replaces `activeCall`, the first leg's `disconnect` then is a no-op). It never touches the session.
- **Consult / transfer flows:** `hangupCall` and the cancel/hangup paths prefer `twilioDevice.disconnectAll()` and use `activeCall.disconnect()` only when there is no device, so an `activeCall` cleared early by a leg event does not stop hangup from working. The session lifecycle is still owned by the WS and hangup flows. Remaining effect: if a leg ends by itself while the session is still RINGING, `acceptIncomingCall` logs its existing "brak aktywnego połączenia" warning, which is correct because the call is gone. The guard prompt then stays on until the session ends via WS, as before.
- **`finally` clearing** in the 1.5 s timeout and in `rejectIncomingCall()` closes the stale-leg case from S4; `reject()` throwing no longer leaves a leg behind.

Must-fix: none. Should-fix: none.

---

## Review: FE-186 + FE-162 (uncommitted changes, worktree `fe186`) — 2026-12-17

**Verdict: APPROVE WITH FIXES. No blockers. Score 4/5.** Targeted run (`incoming-call-alert`, `softphone`, `email-thread*` specs): 4 files / 105 tests green; eslint 0 errors (5 pre-existing `no-console` warnings), prettier clean. Browser behaviour of CSP / referrer was not exercised in a real browser (jsdom only).

### 🐛 Bugs / Critical Issues
- **[Medium] `incoming-call-alert.service.ts`, `handleContactAssigned`, the `tab?.status === 'WRAPPING' && session() === null` branch.** No backend path re-offers an existing `contactId` to a card in ACW. `contact.assigned` comes from routing (`QUEUED` only), from direct transfer (new `contactId`) and from `ContactAssignmentMonitor` (only while `ASSIGNED`); transfer to agent/queue mints a new `contactId`, as the service's own comment says. So for this branch a `CONTACT_ASSIGNED` is in practice a stale resend (the monitor reads the list, then sends without re-checking) or a contact stuck in `ASSIGNED`. The cost of acting on it is high: the card goes back to `ACTIVE` and rings a dead call; answering gets 404, `call-lifecycle.service.ts` `answerRefused$` calls `closeTab`, which runs `drafts.clear`, so the unsaved disposition and notes are lost and the ACW card disappears. `rejectCall` or `CALL_HANGUP` while ringing end the same way. The comment "typed drafts stay" holds only if the call is answered. The window is narrow. Fix: drop the branch (a known card then only gets a data refresh), or revive only after `/agent/me/active-contacts` confirms phase `RINGING`.

### ⚠️ Security Concerns
- No CSP or sanitizer bypass found. Checked: Angular's allow-list has no `svg`, `style`, `link`, `meta`, `input`, `iframe`, `ping` or `style=`; only `img-src` is relaxed; before consent the policy is unchanged (`data:` only); detection runs on inert documents; relative, backslash and control-character URLs fail closed once consent is given; `srcset`/`sizes` removed; meta, `img` and iframe referrer policy set; a new message id resets consent; the preview `messageId` is a DB UUID, so a sender cannot collide consent through `Message-ID`.
- **[Low] `email-srcdoc.util.ts`, `toHttpsImageUrl`.** After consent an absolute `https://` URL pointing at this application (or an intranet host) is requested from the agent's browser. GET only, no `Authorization` header, cookies may apply. Optionally drop URLs whose host equals `location.host`.
- **[Low] `email-thread.component.ts`, `imagesShown`.** Consent is forgotten only on a manual collapse. When a newer message arrives in `messages()`, the previously last one collapses implicitly and keeps consent, so re-expanding it loads images without a click. Same message only.

### 🏗️ Architecture / Pattern Violations
_None identified._

### 🔧 Improvements & Suggestions
- **[Low] `handleContactAssigned`.** A genuine same-contact offer arriving during the 2 s `ENDED` window with the card already `WRAPPING` is ignored (`applyDataIfCallKnown` finds the tab). Moot if the branch above is removed.
- **[Low] `handleCallOutbound`.** A late enriched `CALL_OUTBOUND` after a quick hang-up and close can still open a ghost card and ring; `closedWithin` is applied to `CALL_INCOMING` only. Outside the ticket's two events.
- **[Low] `email-thread.component.ts`, `withRemoteImages`.** Sanitizes and parses every message of the thread (up to 100), including collapsed ones, and expanded ones twice. A cheap string pre-check (`/<img|poster|background/i`) would avoid most of it.
- **[Low] `email-srcdoc.util.ts`.** An `<img srcset>` without `src` gets no bar and stays broken after consent. `[background]` on elements that ignore it (e.g. `div`) shows a bar that loads nothing.
- **[Low] `email-thread-message.component.ts`, `imagesShown`.** `linkedSignal` recomputes on every new `message` object, not only on an id change, so a thread reload with the same ids re-hides images. Fails in the safe direction; correct the "as long as this component shows this message" comment if relevant.

### ✅ Positive Observations
- Consent lives in memory only, is per message, and the blocking policy stays the default of the shared builder for both views.
- A new iframe per toggle avoids history entries; one toggle button keeps keyboard focus.
- `softphone.incomingCall` idempotency guards the ACTIVE to RINGING regression at the state owner; `closedWithin` is correctly limited to `CALL_INCOMING`, so re-offers through `CONTACT_ASSIGNED` are not suppressed.

### Summary
4/5. Both features meet their criteria; the one thing worth fixing before merge is the speculative wrap-up revive, whose only realistic trigger destroys the agent's drafts.
## Review: BE-235 (FE) — 2026-12-17

**Werdykt: APPROVE, 4,5/5** (kod FE); ryzyko wdrożeniowe starego bundla opisane jako B1 w CR-BACKEND.

### Bugs / Critical Issues
_None identified._ Subskrypcja wg roli czytana przy każdym `onConnect`; reconnect, odświeżenie tokenu, zmiana użytkownika (`disconnect()` czyści tematy) i degradacja roli (`ROLE_CHANGED` -> nowy token) wybierają temat zgodny z aktualnym tokenem. Nieznana rola nie subskrybuje.

### Security Concerns
_None identified._ `QueueStateService.reset()` w `ngOnDestroy` shella usuwa dane poprzedniego tenanta.

### Architecture / Pattern Violations
_None identified._

### Improvements & Suggestions
- **[Low] `core/services/websocket.service.ts:808`** — komentarz „it carries colleagues' statuses” jest nieprawdziwy: na temacie `agents` idzie tylko `QUEUE_UPDATE`.
- **[Low] `features/agent/agent-shell.component.ts:58,139`** — brak testu wczesnego utworzenia `QueueStateService` i wywołania `reset()`; usunięcie obu nie wywróci żadnego testu.
- **[Low] `transfer-agent-list.component.html:29`** — po „Ponów” przycisk znika i fokus spada na `body` (panel w trakcie rozmowy, obsługa klawiaturą); przenieść fokus na listę/wyszukiwarkę.

### Positive Observations
- Testy ról (AGENT, SUPERVISOR, ADMIN, SUPER_ADMIN, null, degradacja) i retry padłyby bez zmiany.
- `transfer-agent-list` i `agent-calendar` nie tracą źródła danych (REST / własny status).
- Uruchomione: `websocket.service`, `queue-state.service`, `transfer-agent-list`, `agent-shell` — 132 testy zielone. Lint/pełnego zestawu nie uruchamiano.

### Summary
4,5/5 — mała, poprawna zmiana z dobrymi testami.

---

## Re-review: BE-235 (FE, temat `queue`) — 2026-12-17

**Werdykt: APPROVE, 5/5** w zakresie kodu.

- Wcześniejsze Low zamknięte: błędny komentarz o statusach kolegów usunięty; test shella (wczesne utworzenie `QueueStateService` + `reset()`); fokus po „Ponów” trafia w pole wyszukiwania (input jest poza `@if`) i jest asertowany.
- `subscribeCore` poprawnie chroni `queue` przed `unregisterTopic`; bez `tenantId` brak subskrypcji tenantowych; reconnect i degradacja roli pokryte testami.
- Kolejność wdrożenia (BE przed FE) — patrz R1 w CR-BACKEND.
- **[Low]** subskrypcja `agents` dla SUPERVISOR/ADMIN jest martwa (brak producenta) — usunąć razem z BE w następnym wydaniu.
- Uruchomione: 4 pliki spec, 134 testy zielone; eslint i prettier dla zmienionych plików czyste.

---

## Review: rebranding KMNSoftware (branch feature/rebranding-kmn, niezacommitowane, vs develop) — 2026-12-22

Zakres: styles.scss (tokeny DS + aliasy), `_controls.scss`, ~90 plików SCSS po skryptowym przepisaniu kontrolek, cc-logo, top-navbar, ekrany auth, index.html, brand.ts, email-srcdoc.util.ts, DESIGN.md/PRODUCT.md. Pominięto .env.local-demo, .claude/, .vscode/, .mcp.json.
Zweryfikowane uruchomieniem: `ng build` OK, prettier OK na zmienionych plikach, eslint (logo, navbar, auth, brand) czysty, specy logo + navbar + auth (144 testy) zielone.

### 🐛 Bugs / Critical Issues
_None identified._ Skrypt: brak `@include controls.*` po deklaracjach, które nadpisuje, w tym samym bloku; wszystkie ścieżki `@use` rozwiązują się (build); żaden `var(--x)` w repo nie jest niezdefiniowany poza `--platform-color` (ustawiany inline w social-contact.html:69, z fallbackiem). Oba motywy mają identyczny zestaw tokenów.

### ⚠️ Security Concerns
_None identified._ email-srcdoc.util.ts (iframe srcdoc, CSP bez zdalnych zasobów) nadal używa literalnych kolorów, bo zmienne CSS tam nie docierają. Zmiana linku na #0c54a0 jest poprawna (iframe zawsze jasny).

### 🏗️ Architecture / Pattern Violations
- **frontend/src/index.html:2** `lang="pl"` na sztywno, a aplikacja ma pl/en/de/uk i przełącznik języka. Nic nie aktualizuje `document.documentElement.lang` (grep: brak). Dla użytkowników EN/DE/UK czytniki ekranu dobiorą zły głos (WCAG 3.1.1); wcześniej było `en`, więc nie jest to nowe, ale teraz jest jawnie błędne dla większości. Ustawiać `lang` w subskrypcji `langChanges$` Transloco.
- **frontend/src/app/shared/components/top-navbar/top-navbar.component.html:28** `<cc-logo variant="tile" [label]="brand.fullName">` stoi tuż przed tekstem „Contact Center / KMN Software". Czytnik ekranu odczyta „KMNContactCenter, obraz" i zaraz potem nazwę. Logo przy widocznym tekście powinno być dekoracyjne (`aria-hidden`), albo cc-logo powinno mieć wejście `decorative`. Jednocześnie `brand.name` („Contact Center") różni się od `fullName` – widoczna nazwa produktu w nagłówku to nie „KMNContactCenter"; potwierdzić, że to świadome.
- **frontend/src/app/shared/components/logo/logo.component.html:12** geometria kafelka (`32`, `32`, `rx=6`) wpisana w szablon, choć `LOGO_TILE_SIZE` istnieje w logo-geometry.ts; rx=6 to `--radius-sm` ręcznie. Użyć stałych (`[attr.width]="tileSize"`), żeby geometria miała jedno źródło.
- **frontend/src/app/shared/components/logo/logo.component.scss:43** literalne `#fff` (kolor łodygi na kafelku brand). Uzasadnione komentarzem, ale warto dodać token `--logo-brand-on-tile`, żeby uniknąć wyjątku od zasady „tylko tokeny".

### 🔧 Improvements & Suggestions
- **frontend/src/app/features/agent/pages/agent-desktop/social-contact/social-contact.component.scss:388** `.send-btn` był okrągły (`border-radius: 50%`, 2.5rem), po przepisaniu to kwadrat 36 px z `radius-sm` (mixin ustawia promień, a lokalnego nadpisania brak). Jeśli okrągły przycisk wysyłania był zamierzony, przywrócić; jeśli nie, OK, ale to zmiana wizualna poza „rebrandingiem skali".
- **icon-buttony 30/32/40 px → 28 px** (admin-user-list.component.scss:456, contacts-report, phone-numbers, routing-rules .scss): zgodne z DS i ≥24 px (WCAG 2.5.8), ale zmniejsza cel dotykowy względem poprzednich; przy EPIC-36 (mobile) pamiętać o wariancie 36/44.
- **frontend/src/app/features/auth/login/login.component.scss:213** `.btn-ghost` miał `padding: 0.5rem 0` (tekst wyrównany do krawędzi), mixin `button` daje `0 12px` – link „Wróć/Zmień" przesuwa się o 12 px względem pól formularza. Dodać `padding-inline: 0` po `@include`.
- **login/change-password .scss** pola mają teraz 14 px (było 16 px). Na iOS Safari fokus pola <16 px powoduje auto-zoom; dla ekranów auth rozważyć 16 px na wąskich viewportach.
- Kontrast (policzony z tokenów): `--connected` jasny #4b9971 na #faf8f5 = 3,25:1 – wystarczy dla kropek (używane tylko jako tło wskaźników, ok), ale NIE wolno użyć go jako koloru tekstu; dopisać do DESIGN.md. Logo-chevron `--accent` na `--accent-soft` (kafelek jasny) = 4,1:1, pomarańcz marki na kafelku ciemnym `#14414f` = 3,3:1 – oba ≥3:1 dla grafiki, ok.
- **brak manifestu** (`site.webmanifest`): są favicon SVG, ico (16/32/48), apple-touch-icon 180 i `theme-color`, więc dla przeglądarki wystarczy; manifest opcjonalny dopiero przy PWA.
- Test logo (logo.component.spec.ts) sprawdza dokładny string transformacji `translate(5.808 7) scale(0.225)` – kruche przy korekcie geometrii; asercja na stałe z logo-geometry.ts byłaby trwalsza.
- Pre-existing: globalne `:focus-visible { border-radius: 4px }` (styles.scss) nadpisuje promień 6 px pól/przycisków w momencie fokusu (krótkie „skurczenie" rogów). Po usunięciu `outline:none` i `box-shadow` z pól auth ten efekt jest teraz widoczny; rozważyć usunięcie `border-radius` z reguły globalnej.

### ✅ Positive Observations
- `_controls.scss` jest czytelny i zgodny z DESIGN.md (28/36/44, `icon-button($size)`), a skrypt nie wprowadził błędów kolejności ani niezdefiniowanych zmiennych – sprawdzone mechanicznie dla ~255 użyć mixinów.
- Usunięcie ~296 fallbacków jest bezpieczne: każdy używany token istnieje w obu motywach, a aliasy (`--bg-*`, `--text-1..3`, `--color-*`) są zadeklarowane na każdym selektorze motywu, więc `var()` rozwiązuje się względem właściwego motywu.
- cc-logo: standalone, OnPush, wejścia `input()`, `computed`, `role="img"` + `aria-label`, kolory z tokenów (działa w obu motywach), sensowne testy; `public/brand` trafia do builda (angular.json `glob **/*` z `public`).
- Paleta marki rozdzielona od palety aplikacji (`palette="app|brand"`), pomarańcz tylko w logo; ekrany auth przeniesione z literałów Sass na tokeny.
- Kontrasty tokenów tekstowych w normie (`on-accent-soft` 6,3:1 jasny / 7,8:1 ciemny, `success` 7,9:1, `text-muted` ≥4,8:1).

### Summary
4/5 — spójny, dobrze zweryfikowany rebranding bez blokerów; do poprawy: `lang` dokumentu, dekoracyjność logo obok tekstu, kilka drobnych zmian wizualnych po skrypcie (send-btn, btn-ghost).

---

## Review: MOB-004 szkielet `mobile/` (Expo 57 / RN 0.86, branch feature/epic36-mobile-skeleton) — 2026-12-24

Zakres: wszystkie pliki pod `mobile/` (nieśledzone), poza `node_modules/` i `android/`. Uruchomione: `npm run lint` (0 błędów), `npx tsc --noEmit` (0 błędów), `npm run format:check` (czysto), `npm test` (6 suites / 66 testów, zielone), `npm audit`. Nie uruchamiano `expo-doctor` (kryterium z ticketu, wymaga sieci; do potwierdzenia przez autora).

### 🐛 Bugs / Critical Issues
_None identified._ Brak blokerów.

### ⚠️ Security Concerns
- **Repo publiczne, lista plików do commita** (`git status --porcelain --untracked-files=all mobile`, bez node_modules i android/): 54 pliki, wszystkie źródła/konfiguracja/testy/README/`package-lock.json`. Żaden nie jest sekretem; `.gitignore` poprawnie pokrywa `android/` (zawiera `debug.keystore`, nie trafi do repo), `*.keystore`, `*.jks`, `*.p8`, `*.p12`, `*.pem`, `*.key`, `google-services.json`, `.env*`, `*.apk/aab`. Brak sekretów w kodzie (grep). Uwaga: `package-lock.json` jest śledzony (słusznie, ADR-16), ale jest w `.prettierignore` – OK.
- **mobile/src/services/api/http-client.ts:92** `fetch` domyślnie podąża za redirectami (w tym https→http). OkHttp zdejmuje `Authorization` przy zmianie hosta, ale nie przy downgrade na ten sam host w tym samym schemacie portu/ścieżki; backend nie wystawia redirectów API, więc ryzyko niskie. Rozważyć odrzucanie odpowiedzi, której `response.url` nie zaczyna się od `baseUrl` (jedna linia, test), albo `redirect: 'error'` jeśli RN je wspiera. Token nie wyjdzie na obcy host przez `path` (walidacja `/` + `//` + sklejanie z `baseUrl` – poprawne, przetestowane).
- **mobile/app.config.ts:99 / debug manifest szablonu** `usesCleartextTraffic="true"` jest w manifeście **każdego** buildu Debug (także staging/production Debug). Zabezpieczeniem jest tylko wymuszenie https w `resolveApiBaseUrl` (poprawne i fail-fast). Release: brak `network_security_config` i brak `usesCleartextTraffic` = Android 9+ blokuje cały HTTP (potwierdzone w wygenerowanym manifeście). Dobrze. Skutek uboczny do udokumentowania: Release wariantu `development` nie połączy się z `http://localhost`. Przy MOB-010 (Twilio, własne połączenia WS/HTTP SDK) pamiętać, że debug-APK stagingu ma cleartext.
- **Podpis Release** (`android/app/build.gradle:111,116` wygenerowany szablon): `signingConfig signingConfigs.debug` także dla `release`. Plik jest ignorowany, ale `scripts/build-apk.sh Release` produkuje APK podpisany kluczem debug – nie do dystrybucji. Dopisać ostrzeżenie w README/skrypcie, a w MOB-005/release dodać config plugin podpisu z sekretów CI (nie z repo).
- **npm audit**: 11 (8 high) łącznie, 6 przy `--omit=dev`. Realnie: `decode-uri-component` (przez `expo-router → query-string 7`) trafia do bundla – DoS przy złośliwym deep linku (scheme `kmnagent*`), wpływ niski; reszta (`minimatch`, `@expo/fingerprint`, `parse5/jsdom` przez `jest-expo`) to narzędzia buildu/testów. Brak poprawki bez breaking change (`expo-router@58`). Zapisać jako znane ryzyko w README/PROGRESS i sprawdzić przy kolejnym SDK; nie blokuje.
- `no-console` zezwala na `warn`/`error` (eslint.config.js:13). `console.error(err)` na `HttpError` nie wycieka tokenu (komunikaty sterylne, test to potwierdza), ale przy MOB-006 (tokeny, voice token) rozważyć zakaz całkowity lub `no-restricted-syntax` na `console.*` z argumentami nie-literalnymi.

### 🏗️ Architecture / Pattern Violations
- **Rozbieżność z ticketem**: kryterium „startuje na emulatorze przeciw staging” zastąpione ustaleniem „telefon USB + lokalne demo” (decyzja właściciela) – OK, ale TASKS-MOBILE.md MOB-004 nadal ma stare brzmienie; zaktualizować przy zamknięciu.
- **Zależności natywne bez użycia** (package.json): `react-native-reanimated 4.5.1`, `react-native-worklets 0.10.1`, `react-native-gesture-handler`, `expo-font`, `expo-linking`(wymagane przez router – OK), `expo-system-ui` (OK dla `userInterfaceStyle` na Androidzie). W `src/` nic nie importuje reanimated/worklets/gesture-handler/expo-font; dla `expo-router 57` reanimated i gesture-handler to **opcjonalne** peery. Reanimated 4 + worklets dokładają natywny C++ (New Architecture), czas budowy na 4 CPU i ryzyko konfliktu `libc++_shared.so` / `pickFirst` z `@twilio/voice-react-native-sdk` w MOB-010 – bez żadnej korzyści teraz. Zalecenie: usunąć reanimated, worklets, gesture-handler, expo-font do czasu faktycznej potrzeby (Expo Go nie jest używany, więc nic ich nie wymaga). Jeśli zostają, uzasadnić w README i sprawdzić czy W0-spike z Twilio SDK 1.9.0 budował się z nimi (z opisu: spike nie miał ich).
- **Wersje**: pin dokładny tylko dla `expo`, `react*`, `react-native`, reanimated, worklets; reszta `~`. Zgodne z `expo install` – akceptowalne. `@types/jest 29.5.14` + `jest ~29.7` spójne.
- Commitlint: `commitlint.config.js` to samo `config-conventional` bez `scope-enum`, więc scope `mobile` przechodzi bez zmian. Prettier (`mobile/.prettierrc`) = root minus override `*.html`; printWidth 100, singleQuote – zgodne.

### 🔧 Improvements & Suggestions
- **mobile/src/shared/i18n/api-error-message.ts:45** każdy 422 → „Popraw zaznaczone pola”. Backend zwraca 422 także dla `ResourceLimitExceeded` (type `resource-limit-exceeded`, bez `errors`) – komunikat byłby fałszywy. `isValidationError` (api-error.ts, ~linia 118) sprawdza tylko status. Zawęzić: `status === 422 && problemTypeSlug(problem) === 'validation-failed'` (lub niepuste `errors`); reszta 422 → `errors.unexpected`/dedykowany klucz. Dodać test.
- **api-error-message.ts:41-42** 401 → „Sesja wygasła”, także dla błędnego hasła przy logowaniu (`bad-credentials`, 401). MOB-006 ma to nadpisać (komentarz tak mówi) – dopilnować w ticketach MOB-006 (kryterium: login rozróżnia 401 bad-credentials od wygaśnięcia). 403 `account-disabled` vs ogólne „brak uprawnień” – analogicznie, rozważyć mapowanie po `problemTypeSlug`.
- **Brak testów `app.config.ts`**: walidacja wariantów i https (jedyny strażnik przed cleartext w staging/prod) nie ma testu; logika jest czysta – wydzielić `resolveVariant/resolveApiBaseUrl` do modułu i dać testy (http dla staging → błąd; http://evil.com w dev → błąd; URL ze ścieżką → błąd; `10.0.2.2` w dev → OK). Plugin `withEmbeddedDebugBundle.js` też bez testu (min. test na fixture build.gradle: wstawia raz, idempotentny, rzuca gdy brak bloku `react {`).
- **mobile/src/services/api/http-client.ts:103** nagłówek `Content-Type` sprawdzany tylko dla błędów; 2xx z `text/html` (portal captive) i poprawnym JSON-em przejdzie – akceptowalne, ale `InvalidResponseError` dla HTML już działa. OK.
- **http-client.ts:155** `buildUrl`: ścieżka zawierająca `#` dostanie parametry po fragmencie (`?` dopisane po `#...`). Nieużywane dziś, ale tanio odrzucić `#` w `path` obok `//`.
- **http-client.ts** komunikaty błędów zawierają `path`; jeśli kiedyś ktoś wstawi ID klienta/numer w ścieżkę (PII), trafi do logów/raportów. Tylko adnotacja w README: identyfikatory w ścieżce, nie dane osobowe (zgodne z backendem).
- **problem-detail.ts:73** `stringRecord` pisze `result[key]` na zwykłym obiekcie; klucz `__proto__` z JSON-a jest ignorowany przez silnik (prymityw), więc bezpieczne; `Object.create(null)` albo `Map` byłoby czystsze.
- **LanguagePicker** – wybór języka nie jest zapamiętany (opisane w komentarzu); dopisać ticket/kryterium (MOB-006/007), żeby nie zginęło. `accessibilityRole="radiogroup"` + `radio` + `checked` – poprawnie.
- **Button.tsx:30** `accessibilityLabel={label}` powiela etykietę widoczną (zbędne, TalkBack i tak czyta Text); nie szkodzi. `alignSelf: 'flex-start'` – przycisk nie rozciąga się na szerokość; dla głównej akcji na telefonie rozważyć pełną szerokość (decyzja designu).
- `README`/`build-apk.sh`: ścieżka JDK17 hardkodowana (`/usr/lib/jvm/java-17-openjdk-amd64`) z nadpisaniem przez `CC_GRADLE_JAVA_HOME` – OK; doprecyzować w README że Release = podpis debug (patrz wyżej).
- Brak testu kontraktowego modeli względem backendu (wiernie przepisane ręcznie – sprawdziłem `LoginResponse`, `MobileConfigResponse`, `MobileDeviceResponse`, `VoiceEndpointResponse`, `MobileVoiceTokenResponse`, `RegisterMobileDeviceRequest`: pola i nullowalność zgodne; `expiresIn` w backendzie `long` nie-null, a w TS opcjonalne `expiresIn?` – lekko luźniej, bezpiecznie). `RegisterMobileDeviceRequest` w backendzie nie ma `installationId` (jest w ścieżce) – model zgodny.

### ✅ Positive Observations
- Walidacja wariantu/URL w `app.config.ts` fail-fast (https wymagane dla staging/prod, cleartext tylko dev + allow-lista hostów, origin bez ścieżki) plus druga linia obrony w `readAppEnv` w runtime; `allowBackup: false`, zablokowane uprawnienia storage/overlay.
- Klient HTTP: token nigdy w komunikatach błędów, ścieżka musi zaczynać się od pojedynczego `/` (brak wycieku tokenu na obcy host), timeout + abort rozróżnione (`TimeoutError` vs `RequestAbortedError`), parsowanie `Retry-After` (sekundy i data HTTP) zgodne z RFC 9110 i z nagłówkiem + polem `retryAfterSeconds` backendu, body błędu HTML od proxy nie jest parsowane ani pokazywane, `parseProblemDetail` odrzuca pola o złym typie.
- Mapowanie ProblemDetail zgodne z backendem: `application/problem+json`, `type` = `https://contactcenter.io/errors/<slug>`, `code` dla `MobileAccessDeniedException`, `errors` jako mapa pole → komunikat w 422 (BE-273), `retryAfterSeconds`.
- i18n pl/en/de/uk: 35 kluczy w każdym pliku, zero różnic zestawu kluczy, typowane klucze (`i18next.d.ts`), polskie znaki poprawne, ukraiński i niemiecki kompletne (formalne „Sie”).
- Dostępność: `accessibilityRole="header"`, `accessibilityLiveRegion="polite"` na statusie, cele dotyku 48 dp, `accessibilityState` busy/disabled, radiogroup z `accessibilityLanguage`.
- Testy: 66 zielonych, w tym testy bezpieczeństwa klienta (brak tokenu w błędzie, publiczny endpoint bez tokenu), smoke na prawdziwych trasach `renderRouter`, fetch mock z obsługą problem+json.
- `.gitignore` obejmuje sekrety i artefakty; `android/` generowany (`expo prebuild --clean`), nie commitowany (ADR-16).

### Summary
4/5 — solidny, bezpieczny szkielet bez blokerów; do poprawy przed merge: usunąć nieużywane natywne zależności (reanimated/worklets/gesture-handler/expo-font), zawęzić mapowanie 422, dodać testy `app.config.ts`; zapisać znane ryzyka (npm audit, podpis Release kluczem debug).

### Re-review MOB-004 (Expo 58.1.5 / RN 0.88.2) — 2026-12-24

Zakres: poprawki po pierwszym przeglądzie + zmiana na Expo 58. Uruchomione w `mobile/`: `npm run lint` (0), `npx tsc --noEmit` (0), `npm test` (8 suites / 106 testów, zielone). Nie budowano APK.

**Werdykt: zatwierdzone, bez blokerów. 4,5/5.** Wszystkie uwagi z pierwszego przeglądu zamknięte (reanimated/worklets/gesture-handler/expo-font usunięte, 422 zawężone, testy `app.config`/pluginu, `#` w ścieżce, redirect, README o podpisie Release i audycie).

#### 1. Autolinking `exclude` — bezpieczny
- `expo-router/build`: `react-native-gesture-handler` importuje tylko `react-navigation/stack/views/GestureHandlerNative.js` (osiągalny wyłącznie przez `JSStack`/`StackClient` JS-owy stos) oraz `react-navigation/drawer` i `layouts/Drawer*`; `reanimated` poza tym tylko `testing-library/mocks.js` (w `try/catch`, tylko Jest). `build/index.js`, `exports.js`, `layouts/Stack.js`, `StackClient.js` nie odwołują się do JSStack/Drawer; natywny `Stack` idzie przez `fork/native-stack` + `react-native-screens`.
- `react-native-screens`: moduły `reanimated/` i `gesture-handler/` nie są `require`-owane z żadnego innego pliku paczki (tylko przez jawne subścieżki `react-native-screens/reanimated|gesture-handler`, których nic w `expo-router` nie importuje). `ScreenStack` używa wyłącznie kontekstu, bez natywnego GH.
- Żadna z pozostałych paczek (`expo-*`, safe-area-context) nie robi `require` na te trzy moduły.
- Dowód empiryczny: `android/build/generated/autolinking/autolinking.json` (11:56, po zmianie package.json) zawiera tylko `expo`, `react-native-safe-area-context`, `react-native-screens`.
- Uwaga: pakiety nadal są w `node_modules` (peery `expo-router`, `"peer": true` w lockfile) — to potrzebne Jestowi/Metro i jest OK; native strona jest wyłączona. Ryzyko przyszłe: dodanie `expo-router/drawer`, `JSStack`, `@react-navigation/stack` lub `react-native-screens/reanimated` da crash dopiero w runtime na telefonie (brak natywnego modułu), nie w tsc/Jest.

#### 2. Twilio Voice RN SDK 1.9.x
Pakiet nie jest zainstalowany (`node_modules/@twilio` brak; zgodnie z planem dopiero MOB-010), więc zgodności z RN 0.88 / compileSdk 37 **nie da się zweryfikować lokalnie**; opiera się wyłącznie na twierdzeniu z README paczki przytoczonym w `mobile/README.md` (Expo 52–58, RN ≤ 0.88.2). Zalecenie: pierwszy build po dodaniu SDK w MOB-010 = bramka (compileSdk 37 + `libc++_shared`/pickFirst + New Architecture); powtórzyć podzbiór MOB-026 na Expo 58 (już w README).

#### 3. Nowy kod i testy
Poprawne: `config/app-variant.js` (https wymagane poza dev+allowlista hostów, brak credentiali/ścieżki/query/hash, `Object.hasOwn` odsiewa `__proto__`/`toString`, `scheme`/package spójne), `embedDebugBundle` (idempotentny, rzuca przy braku `react {`), mapowanie 422 (`validation-failed` lub niepuste `errors`), odrzucanie `#` w ścieżce, odpowiedź z innego originu odrzucona. Testy pokrywają te przypadki.

- **Low — http-client.ts `originOf`/`baseOrigin`**: regex hosta `[^/?#:]+` nie obsługuje IPv6 (`[::1]`) → `null`. Gdy `baseOrigin === null`, każda odpowiedź z niesparsowalnym `url` przechodzi (`null !== null` = false). Przy walidowanym `apiBaseUrl` nieosiągalne, ale `createHttpClient` powinien rzucić od razu, gdy `originOf(baseUrl) === null` (jedna linia + test).
- **Low — kolejność kontroli redirectu**: sprawdzenie origin następuje po wysłaniu żądania, więc to obrona przed *użyciem* odpowiedzi, nie przed wysłaniem tokenu; wyciekowi na inny host zapobiega OkHttp (zdejmuje `Authorization` przy zmianie hosta/schematu). Dopisać to jednym zdaniem w komentarzu, żeby nikt nie uznał kontroli za gwarancję.
- **Low — testy `app-variant`**: dodać przypadki `http://localhost.evil.com`, `http://localhost@evil.com`, `http://[::1]:8080` (dev; dziś odrzucone, ale niepokryte) i `HTTP://LOCALHOST:8080` (normalizacja).
- **Info — `AUDIT`**: README podaje 24 pozycje dev-only; potwierdzone, że `decode-uri-component` z `query-string` zniknął z listy runtime na Expo 58 nie sprawdzałem (brak sieci/`npm audit`) — do potwierdzenia przez autora.

#### 4. Nic wrażliwego w nieśledzonych plikach
61 plików pod `mobile/` (po odfiltrowaniu `node_modules`), żaden z `android/`, kluczy, `.env*`, APK, `google-services.json`; `.gitignore` obejmuje `/android/` (w tym `debug.keystore`) i wzorce sekretów. Grep na klucze/tokeny/ścieżki domowe: czysto (jedyne trafienie to typ `password: string` w `auth.model.ts`).

#### 5. Wersje i lockfile
`expo/bundledNativeModules.json` vs `package.json`: zero rozbieżności. `npm ls --depth=0` bez błędów, `react 19.3.0`/`react-native 0.88.2`/`expo 58.1.5` zdeduplikowane, 1368 wpisów `resolved` wszystkie z `registry.npmjs.org`. Piny: dokładne tylko dla `expo`, `react*`, `react-native` (reszta `~`, zgodne z `expo install`). Nie uruchamiano `expo-doctor`/`expo install --check` (sieć).

#### Pozostałe zalecenia (nieblokujące)
1. Reguła ESLint `no-restricted-imports` na `expo-router/drawer`, `**/layouts/JSStack`, `@react-navigation/stack`, `react-native-screens/(reanimated|gesture-handler)`, `react-native-reanimated`, `react-native-gesture-handler`, `react-native-worklets` — zamienia ryzyko runtime-crash (pkt 1) w błąd lintu; przy tym uzasadnienie `exclude` w README.
2. Poprawki Low z pkt 3.
3. Zaktualizować `TASKS-MOBILE.md` MOB-004 (kryterium emulator → telefon USB + demo lokalne; Expo 58).

---

## Review: MOB-005 CI dla `mobile/` (branch feature/epic36-mobile-ci, niezacommitowane, vs develop 8ab9597b) — 2026-12-24

**Werdykt: APPROVE WITH FIXES, 4/5.** `actionlint` i `shellcheck` (mobile/scripts/*.sh) czyste, 40 testów `__tests__/config` przechodzi. Filtr `changes` jest bezpieczny (fail-safe: nieznana baza = uruchom wszystko, wartości z `github.*` tylko przez `env:`), uprawnienia minimalne, brak `pull_request_target`, sekrety nie trafiają do logów ani plików, keystore w `RUNNER_TEMP` kasowany w `if: always()`. Dwa realne problemy do poprawy przed merge: przypięta do wersji z 2020 akcja emulatora i fałszywie negatywna kontrola ABI przez SIGPIPE.

### Findings

1. **High** — `ci.yml:258` `reactivecircus/android-emulator-runner@e93c997… # v2.9.0`. SHA zgadza się z tagiem v2.9.0, ale to wydanie z 2020-05-29 (najnowsze: v2.38.0, `a421e43855164a8197daf9d8d40fe71c6996bb0d`). Akcja z ery Node 12, sprzed API 35/`google_apis` na obecnych obrazach i sprzed lat poprawek (cmdline-tools, boot, KVM). Job emulatora jest jedynym niezweryfikowanym przebiegiem (nie da się go uruchomić lokalnie), więc to największe ryzyko "czerwone od pierwszego PR". Fix: przypiąć v2.38.0 (SHA powyżej, komentarz `# v2.38.0`), zweryfikować jednym przebiegiem CI.
2. **Medium** — `ci.yml:218` `unzip -l "$apk" | grep -q " lib/${abi}/" || …`. Bash w GitHub Actions działa z `-eo pipefail`: `grep -q` kończy się po pierwszym trafieniu, `unzip` dostaje SIGPIPE (141) przy listingu >64 KB (APK z RN to tysiące wpisów) i pipeline zwraca błąd, więc gałąź `||` zgłasza "APK has no lib/x86_64" mimo że biblioteka jest. Flaky false negative. Fix: `unzip -Z1 "$apk" | grep -c "^lib/${abi}/" >/dev/null` albo `list="$(unzip -Z1 "$apk")"; grep -q … <<< "$list"`.
3. **Medium** — brak bramki agregującej (`ci.yml`, całość nowych jobów). Skipped job w wymaganym checku przechodzi: jeśli `changes` padnie (flake checkout) albo `mobile-android` padnie, to `Mobile (emulator start check)` jest "skipped" = zielony. Gdyby wymagany check ustawić tylko na ten job, błąd mobilny zostałby zamaskowany. Backend PR nie zostanie zablokowany (joby Backend/Frontend bez filtra i bez `needs`; `skipped` nie blokuje). Fix: jeden job `mobile-gate` (`if: always()`, `needs: [changes, mobile, mobile-android, mobile-emulator]`), który kończy się błędem, gdy `contains(needs.*.result, 'failure') || contains(needs.*.result, 'cancelled')`; w branch protection wymagać `Detect changed areas` + gate.
4. **Medium** — `ci-emulator-smoke.sh:69-79` uiautomator. `uiautomator dump` na emulatorze swiftshader często zwraca "could not get idle state" przy animowanym ekranie (aplikacja w trakcie sprawdzania połączenia ma spinner/animację), a wtedy kontrola UI jest tylko ostrzeżeniem, czyli pusty ekran lub overlay RN przechodzi (false negative, najczęściej akurat wtedy, gdy jest co sprawdzać). Fix: 3 próby z `sleep 3`; dopiero po wyczerpaniu ostrzeżenie. Dodatkowo `:72` `text="[^"]+"` powinno być ograniczone do węzła z `package="$PKG"` (np. `grep -E "package=\"$PKG\"[^>]*text=\"[^\"]+\""` nie zadziała z powodu kolejności atrybutów, więc raczej `grep -o '<node [^>]*>'` + filtr po pakiecie), inaczej tekst z innego okna przejdzie.
5. **Medium** — `mobile-release.yml:83-90` i `:43`: sekrety w repo secrets dostępne dla workflow z dowolnej gałęzi. `workflow_dispatch` może uruchomić każdy z prawem zapisu na dowolnej gałęzi, w tym z zmodyfikowanym workflow, który wyśle keystore. Dodatkowo hasła `CC_UPLOAD_*` są w env całego `build-apk.sh`, czyli także `npx expo prebuild` (kod pluginów/zależności z node_modules). Nieistotne dopóki nie ma sekretów (stan dziś: test build), ale to wymaganie na MOB-020. Zalecenie w pkt (c) poniżej.
6. **Low** — `ci.yml:100` `git diff --name-only "$base" "$GITHUB_SHA"` dla PR: `base.sha` z payloadu może być starszy niż baza zmergowana w `GITHUB_SHA`, więc diff zawiera też cudze zmiany `mobile/**` z `develop` (tylko fałszywie pozytywne, nigdy fałszywie negatywne). Dokładniej: `git diff --name-only --no-renames "${GITHUB_SHA}^1" "$GITHUB_SHA"` dla `pull_request` (merge commit; `^1` = baza). `--no-renames` dla przypadku przeniesienia pliku z `mobile/` na zewnątrz. Zerowy SHA (nowa gałąź) i force push obsłużone poprawnie przez `git cat-file -e`; `merge_group` (nieużywany) też trafia w fail-safe (pusty `before`).
7. **Low** — `ci.yml:100-103` zmiana samych `mobile/**/*.md` (README) uruchamia 20-60 min budowy APK. Rozważyć wykluczenie `mobile/**.md` z filtra.
8. **Low** — brak `permissions:` na poziomie workflow w `ci.yml` (jobs Backend/Frontend używają domyślnego tokenu repo, na pushu do develop może być write). Nowe joby mają `contents: read`; dodać `permissions: contents: read` na górze pliku (jedna linia, dotyczy też starych jobów).
9. **Low** — `ci.yml` concurrency `cancel-in-progress: true` dla pushy do `develop`: kolejny push anuluje trwający build, który miał zasilić cache Gradle (`cache-read-only` tylko dla PR). Cache dla PR może się nigdy nie wypełnić przy gęstych mergach. Rozważyć `cancel-in-progress: ${{ github.event_name == 'pull_request' }}`.
10. **Low** — `ci-emulator-smoke.sh:50-53` kontrola pierwszego planu: systemowy dialog "System UI isn't responding"/ANR launchera na wolnym emulatorze bez KVM-owego snapshotu przejmuje fokus i daje false positive (job czerwony bez winy aplikacji). Przed sprawdzeniem `adb shell input keyevent KEYCODE_HOME` nie pomoże (zabierze fokus aplikacji); sensowniej: jedno ponowienie całego sprawdzenia przy niepowodzeniu samego warunku foreground. Do obserwacji po pierwszych przebiegach, nie blokuje.
11. **Low** — `ci-emulator-smoke.sh:63` `E ReactNativeJS` zgodnie z opisem w README łapie też ostrzeżenia Reacta (React 19 raportuje przez `console.error`). To świadoma decyzja, ale po MOB-006 (formularze) łatwo o false positive; dopisać wyjątek konfigurowany `CC_SMOKE_IGNORE_JS` lub przejść na łapanie tylko `Unhandled JS Exception|Invariant Violation`. Bez zmian teraz.
12. **Low** — `with-release-signing.test.ts` "never writes a secret value": regex `storePassword '(?!android')` nigdy nie zadziała na wygenerowanym kodzie (wartości idą przez `ccUploadSigning.storePassword` bez cudzysłowu), więc test jest tautologią. Lepiej asercja, że w wyniku nie ma literału po `storePassword`/`keyPassword` innego niż `android` lub `ccUploadSigning.…`. Faktyczna ścieżka podpisu (Gradle + `apksigner`) nie została wykonana nigdzie; ryzyko przed MOB-020: jednorazowy przebieg `mobile-release` z tymczasowym keystorem (`keytool -genkeypair`) wstawionym jako sekrety w forku/gałęzi testowej.
13. **Low** — `mobile-release.yml`: AAB tylko arm64 (domyślne `CC_ANDROID_ARCHS`). Dla Google Play OK (64-bit), ale warto świadomie to zapisać w README; częściowo ustawione sekrety (np. hasła bez keystore) kończą się cichym buildem testowym, bo `HAS_UPLOAD_KEY` zależy wyłącznie od keystore. Dodać krok-strażnik: jeśli któryś `ANDROID_UPLOAD_*` jest ustawiony, a keystore nie, błąd.
14. **Info** — `build-apk.sh`: zachowanie lokalne bez zmian (fallback `${CC_GRADLE_JAVA_HOME:-${JAVA_HOME_17_X64:-…}}`; domyślne zadanie `:app:assemble${VARIANT}`; dysk/`nice` jak wcześniej). Jedyna różnica to końcowy listing przez `find` (także .aab i ewentualne inne .apk), kosmetyczna. `withReleaseSigning.js`: idempotentny (MARKER), Groovy poprawny (zmienna `def` widoczna w domknięciach `android {}`, escape `\${name}` daje `${name}`, brak wartości sekretów w pliku, częściowe env → `GradleException` z samą nazwą zmiennej), regexy dopasowują szablon Expo 58 i rzucają przy zmianie szablonu.

### Opinie na pytania implementera

- **(a) `actions/*@v4` vs bump:** zostawić `@v4` (spójność z resztą repo), bump wszystkich akcji (setup-node, setup-java, checkout, upload/download-artifact → aktualne majory) osobnym chore-ticketem razem z `dependabot.yml` dla `github-actions` (dziś brak `.github/dependabot.yml`). Akcje stron trzecich zostają przypięte do SHA (dobrze), ale popraw wersję emulatora (pkt 1).
- **(b) expo-doctor:** przypiąć jako devDependency w `mobile/package.json` (lockfile) i wołać `npx expo-doctor`; `npx --yes expo-doctor` z latest czyni merge zależnym od dnia wydania nowej reguły i od sieci. Doctor i tak robi zapytania sieciowe do API Expo, więc rozważyć `continue-on-error` tylko na błędy sieciowe lub zostawić blokujący, ale przypięty.
- **(c) sekrety:** na MOB-020 przenieść do GitHub Environment (`android-release`) z wymaganym recenzentem i ograniczeniem do gałęzi `main`/`develop`, job `build` z `environment: android-release`. Bez tego każdy z prawem zapisu może z własnej gałęzi wydobyć klucz uploadu. Dziś (test build bez sekretów) wystarczy obecny stan; nie dodawać `environment:` teraz, bo wymusiłby zatwierdzanie buildu testowego.

### Co zrobione dobrze
- Wszystkie wartości `github.*`/`inputs.*` w krokach `run:` idą przez `env:` (żadnej interpolacji inline), `inputs.variant` to `choice`.
- Joby mobilne `contents: read`, `cache-read-only` na PR, retencja 7 dni, artefakt debug bez sekretów (wariant development), gradle/actions przypięty do SHA (v4.4.4, zweryfikowane z tagiem).
- Release: kontrola podpisu odpowiada trybowi (upload key kontra debug), nazwa artefaktu i podsumowanie jawnie oznaczają TEST, keystore `umask 077` + usunięcie w `always()`.
- Fail-safe filtra (nieznana baza = pełny przebieg) i brak filtra na Backend/Frontend zachowuje dotychczasowe wymagane checki.

### Re-review MOB-005 (delta po poprawkach) — 2026-12-24

**Werdykt: APPROVE, 4,5/5.** actionlint i shellcheck czyste. `expo-doctor@1.21.9` istnieje i jest aktualnym `latest`. Prettier na README.md przechodzi.

Status findings:
1. emulator-runner: ZAMKNIĘTE (`a421e438…` = v2.38.0, ci.yml:257). Pierwszy przebieg CI nadal jest jedyną weryfikacją.
2. ABI/SIGPIPE: ZAMKNIĘTE (`unzip -Z1` do zmiennej, `grep -q <<<` czyta z pliku tymczasowego, brak SIGPIPE).
3. Bramka: ZAMKNIĘTE, logika poprawna dla wszystkich kombinacji: `changes` != success (failure/cancelled/skipped) → błąd; mobile=true wymaga 3x success (skipped/failure/cancelled → błąd); mobile=false wymaga 3x skipped; pusty output (changes padł) obsłużony przed sprawdzeniem; `if: always()` więc gate nie jest pomijany; anulowanie runa (concurrency) daje gate cancelled, nie zielony. Push do develop/main: `changes` działa tak samo.
4. uiautomator: ZAMKNIĘTE (3 próby, porażka = fail, węzły ograniczone do pakietu przez `tr '>' '\n'`).
5. Sekrety/Environment: ZAMKNIĘTE jako dokumentacja (MOB-020); wrapper `env -u` ogranicza ekspozycję haseł do kroku Gradle (Gradle/Metro/autolinking i tak uruchamiają node z tym env, ale to nieuniknione).
6. `${GITHUB_SHA}^1`: ZAMKNIĘTE, poprawne. Dla `pull_request` GITHUB_SHA to zawsze merge commit (bez konfliktów workflow się nie uruchamia), `^1` = baza; dla `push` używane jest `event.before` (inna gałąź kodu). Workflow nasłuchuje tylko `push` i `pull_request`. `--no-renames` nie dodano (patrz niżej, praktycznie nieistotne).
7. Wykluczenie `.md`: ZAMKNIĘTE z jednym zastrzeżeniem (nowe finding A). Brak importów `*.md` w kodzie ani konfiguracji mobile; edycja ci.yml nadal wyzwala.
8. `permissions: contents: read` na poziomie workflow: ZAMKNIĘTE (release.yml jest osobnym plikiem, nie dotyczy).
9. cancel-in-progress tylko dla PR: ZAMKNIĘTE.
10. Retry foreground: ZAMKNIĘTE. 11. `CC_SMOKE_JS_ERROR_ALLOW`: ZAMKNIĘTE (puste = brak wyjątków; gdy wszystko dopuszczone, `grep -v` zwraca 1 i `|| true` łapie). 12. Test sentinelowy: ZAMKNIĘTE (test prawdziwy; przywraca `process.env`). Realny przebieg z keystorem nadal do zrobienia przed MOB-020 (udokumentowane). 13. Guard częściowych sekretów + arm64-only w README: ZAMKNIĘTE (krok w mobile-release.yml ~:80, sekrety tylko w env tego kroku).

`build-apk.sh`: `env -u … "$@"` działa lokalnie (zmienne i tak nieustawione; GNU env), `set -u` bez wpływu. Plugin `withReleaseSigning` nie czyta env przy prebuild (tylko wstrzykuje Groovy), więc `env -u` go nie psuje.

Nowe findings:
- A. **Low** — `ci.yml:105` (`grep -vE '^mobile/.*\.md$'`): `npm run format:check` (`prettier --check .`) obejmuje `mobile/README.md` (nie ma go w `.prettierignore`). PR zmieniający tylko README ze złym formatowaniem przejdzie bez sprawdzenia, a błąd wyskoczy dopiero w następnym PR dotykającym mobile. Akceptowalne (dziś README jest zgodny z Prettierem); alternatywa: dodać `mobile/**/*.md` do `.prettierignore` albo zostawić świadomie.
- B. **Info** — `ci-emulator-smoke.sh:97`: rozbicie `tr '>' '\n'` zakłada brak `>` w wartościach atrybutów; w uiautomator `>` w tekście jest kodowane jako `&gt;`, więc OK.

---

## Review: MOB-006 logowanie, organizacja, MFA, zmiana hasła i sesja (`mobile/`, branch feature/epic36-mobile-login, niezacommitowane, baza develop 8ab9597b) — 2026-12-24

Zakres: `mobile/src/services/auth/*`, `src/services/voice/voice-session.ts`, `src/features/auth|account`, `src/app/{_layout,index,session,verify-code,change-password,sign-in/*}`, `src/shared/ui/*`, `src/shared/i18n/*` (polyfill, zapamiętany język), testy. Kontrakt sprawdzony z kodem backendu w tym worktree (`AuthController`, `AuthServiceImpl`, `GlobalExceptionHandler`, `MobileDeviceServiceImpl`, `PublicController`). Uruchomione w `mobile/`: `npx tsc --noEmit` (0), `npm run lint` (0), `npm test` (15 suites / 203 testy, zielone). Nie budowano APK, nie używano emulatora ani telefonu.

**Werdykt: APPROVE WITH FIXES, 4/5.** Brak blokerów bezpieczeństwa; maszyna stanów jest przemyślana (generacje, single flight, zapis przed użyciem, czyszczenie po utracie sesji), kontrakt z backendem zgadza się co do pól i kodów. Do poprawy przed merge: M1 (decyzja o zachowaniu przy utraconej odpowiedzi refresh + ticket BE), M2 (zawężenie reguły „4xx kończy sesję”), M3 (kryterium „tenant bez flagi” niespełnione, jawnie przenieść do MOB-010). Reszta może iść jako follow-up.

### 🐛 Bugs / Critical Issues
- **[Medium] M1 — `session-manager.ts:403-424` (`runRefresh`), `:428-460` (`adoptRefreshed`), backend `AuthServiceImpl.java:322-334`.** Rotacja refresh tokenu nie ma na backendzie okna tolerancji: token już obrócony daje 401 (`REVOKED_TOKEN`), a rodzina zostaje żywa (`revokeDeviceOfDeadFamily`: „family that is still alive leaves the device alone”). Aplikacja ponawia refresh (2 próby, 1 s / 2 s) tym samym tokenem także po timeout/błędzie sieci. Gdy serwer przetworzył pierwsze żądanie, a odpowiedź zginęła (typowe w sieci komórkowej), ponowienie dostaje 401, aplikacja kończy sesję („sesja wygasła”, Keystore wyczyszczony), a serwerowa rodzina i wiązanie urządzenia zostają żywe do 7/30 dni. To samo: proces ubity po odpowiedzi serwera, a przed `store.save` (Android zabija aplikacje w tle), oraz 200 z nieczytelnym ciałem (`loginTokens` rzuca `InvalidResponseError` po rotacji, token stracony; komentarz „treated as transient” jest nieprawdziwy, bo następny refresh użyje już obróconego tokenu). Skutek: niespodziewane wylogowania agentów w słabym zasięgu i „martwe” urządzenie z żywym wiązaniem. Zalecenie: ticket BE (okno tolerancji rotacji, np. 30–60 s: ponowne okazanie świeżo obróconego tokenu zwraca ten sam następnik albo jest idempotentne), po stronie aplikacji dopisać test „serwer obrócił, odpowiedź zginęła” (dziś test timeoutu zakłada, że serwer nic nie zrobił) i poprawić komentarze w `session-lifecycle.ts`/README o „serwer traktuje urządzenie jako martwe” (nieprawdziwe w tym scenariuszu).
- **[Medium] M2 — `session-manager.ts:645-653` (`isRefreshRefused`).** Każde 4xx poza 408/429 kończy sesję i kasuje Keystore. Ticket mówi „401 lub 403”. Odpowiedzi 404/407/421/426/451 z WAF-a, proxy firmowego, captive portalu albo źle skonfigurowanego ingressu (zdarza się przy deployu) trwale wylogują wszystkich agentów, mimo że to nie decyzja serwera aplikacji. Zalecenie: kończyć sesję tylko dla 401 i 403 (oraz 400/422 jako „token nie do przyjęcia”), resztę 4xx traktować jak przejściową (ekran „unreachable”, Keystore zostaje). Zaktualizować test `it.each` (dziś tylko 401/403) o 404 i 407.
- **[Medium] M3 — spec pkt 4 i kryterium „tenant bez flagi dostaje czytelny komunikat”.** Zgłoszone odstępstwo (a) potwierdzone w kodzie: `POST /api/auth/login` nie zna flagi `mobile_app_enabled`; `MOBILE_APP_DISABLED` zwraca tylko `MobileVoiceTokenService` (`MobileAccessDeniedException`), a `PUT /api/agent/me/mobile-devices/{id}` rzuca zwykłe `AccessDeniedException` (`MobileDeviceServiceImpl.java:413-425`) → `GlobalExceptionHandler:226` odpowiada 403 bez pola `code`, identycznie dla „aplikacja wyłączona” i „użytkownik nie jest AGENT-em”. Po wyłączeniu flagi serwer ubija rodzinę, więc agent widzi ogólne „sesja wygasła”, loguje się ponownie (login przechodzi) i dopiero rejestracja urządzenia (MOB-010) da nierozróżnialne 403. Kod aplikacji (`observe`, `api-error-message`) jest gotowy, ale nie ma czym go uruchomić. Kryterium MOB-006 nie jest spełnione, więc nie odhaczać go; przenieść wprost do MOB-010 i założyć ticket BE (S): `requireMobileAppEnabled` rzuca `MobileAccessDeniedException(MOBILE_APP_DISABLED)`, `requireActiveAgent` osobny kod (np. `MOBILE_ROLE_NOT_ALLOWED`); opcjonalnie `mobileAppEnabled` w `TenantDto` z `tenants-by-email`, żeby zablokować przed hasłem (nie ujawnia nic ponad listę organizacji, którą endpoint już zwraca).

### ⚠️ Security Concerns
- **[Low] S1 — `jwt.ts:22-37`, `session-manager.ts:348-366`.** Dekodowanie JWT bez weryfikacji podpisu jest tu akceptowalne: role gate to tylko UX (backend egzekwuje role i `pending` na każdym żądaniu, a rejestracja urządzenia sprawdza rolę AGENT po stronie serwera), a podmiana własnego tokenu w pamięci telefonu nikomu nie szkodzi. Ale `claims.pending` jest czytane i nigdzie nieużywane: decyzja „pending czy pełna sesja” opiera się wyłącznie na `mfaRequired`/`passwordResetRequired` z ciała odpowiedzi. Gdyby odpowiedź nie miała flag, a token był `pending`, aplikacja zapisałaby do Keystore refresh rodziny niezweryfikowanej i pokazała „zalogowany” z samymi 403. Użyć `claims.pending !== null` jako dodatkowego źródła prawdy (fail closed do kroku pending).
- **[Low] S2 — `jwt.ts:44-46`, `session-manager.ts:333`, `getAccessToken`.** Wygaśnięcie liczone z `exp` względem zegara telefonu. Zegar spieszący o ponad ok. 15 min: token pending zawsze „wygasły” (`signInTimedOut`, agent nigdy nie skończy MFA ani zmiany hasła, bez wyjaśnienia), a zwykły token „wygasa” przy każdym żądaniu (refresh + rotacja na każde wywołanie). Zalecenie: liczyć wygaśnięcie jako `momentOdbioru (performance.now/Date.now przy odpowiedzi) + expiresIn` albo korygować przesunięciem z nagłówka `Date` odpowiedzi.
- **Potwierdzone poprawne:** refresh tylko w SecureStore (klucz `cc.session.refreshToken`, Android Keystore, AES-GCM; `requireAuthentication` domyślnie wyłączone zgodnie z decyzją „bez biometrii”, `keychainAccessible` dotyczy tylko iOS), `allowBackup: false` w `app.config.ts:49`, access i tokeny pending tylko w pamięci, `no-console: error` bez wyjątków i brak `console.*`/AsyncStorage/MMKV w `src` (grep), test, który pilnuje, że żaden `console.*` nie jest wołany w ścieżkach sesji, test, że w Keystore ląduje wyłącznie refresh po zakończonym logowaniu, `auth: false` + jawny Bearer dla `/login|/change-password|/mfa/verify|/logout|/refresh` (ich 401 nigdy nie startuje refreshu), 403 nigdy nie startuje refreshu, odrzucenie odpowiedzi z obcego origin, brak tokenów w komunikatach błędów. Nie ma reuse-detection z unieważnieniem rodziny na backendzie (tylko 401 dla obróconego tokenu), więc „aplikacja ubita w trakcie rotacji” nie odcina rodziny; skutek to M1.

### 🏗️ Architecture / Pattern Violations
- **[Low] A1 — `session-manager.ts:183-205` (`restore`/`runRestore`).** `restore()` bezwarunkowo podbija `generation`, zeruje `tokens` i `refreshFlight`. Wołane jest tylko z `useEffect` w `_layout.tsx`, ale remount layoutu (StrictMode, odtworzenie trasy) przy zalogowanej sesji i trwającym refreshu porzuci udaną rotację (odpowiedź odrzucona przez sprawdzenie generacji, nowy token nigdy niezapisany), a `store.load()` poda już obrócony token → trwałe wylogowanie. Zabezpieczyć: `restore()` ma być no-op, gdy stan to nie początkowe `restoring` (albo gdy `tokens !== null`).
- **[Low] A2 — `session-manager.ts:462-474` (`endRefused`), `:516-528` (`runSignOut`).** `setState('signedOut')` następuje dopiero po `runHook` (do 5 s) i `/logout` (do 5 s), a `tokens` są już `null`. Przez ten czas UI jest „zalogowany”, a każde żądanie dostaje `NoSessionError`, którego `auth-failure.ts:common()` nie zalicza do cichych (`SessionEndedError` tak). Zalecenie: najpierw przejść do stanu końcowego (lub osobnego `signingOut`), potem sprzątanie w tle; w `authorizedRequest` (`:545-556`) spójnie rzucać `SessionEndedError` także, gdy sesja skończyła się po wysłaniu żądania.
- **[Low] A3 — pkt „zgodność ze specyfikacją”.** Spec pkt 7 wymaga przy wylogowaniu także `DELETE` urządzenia; jest to w hooku `SessionLifecycle` i czeka na MOB-010 (zgodne z opisem). Kryterium 30-dniowego, przesuwnego TTL z BE-354 działa tylko dla rodziny związanej z aktywnym urządzeniem (`mobileExpiryOrNull` → `lockActiveBoundToSession`); przed MOB-010 sesja ma TTL webowy 7 dni. Nie obiecywać 30 dni w README/ręcznych testach tego ticketu.

### 🔧 Improvements & Suggestions
- **Wylogowanie offline (odstępstwo b), `session-manager.ts:493-514`.** Akceptowalne dla v1, ale z dopiskiem do MOB-010. Po lokalnym wylogowaniu bez `/logout` nikt nie może użyć refresh (usunięty z Keystore), więc ryzykiem nie jest kradzież sesji, tylko żywa rodzina i wiązanie urządzenia przez do 7/30 dni bez bezczynności; `voice.unregister` offline też nie zadziała (potrzebuje świeżego tokenu Voice z serwera, ADR-22). Rekomendacja: dla MOB-010 trzymać w SecureStore osobny klucz „do unieważnienia” (sam refresh, usuwany po udanym `/logout`) i ponawiać przy następnym starcie/powrocie sieci; alternatywnie przy znanym braku sieci pokazać potwierdzenie „nadal możesz być osiągalny dla rozmów do czasu połączenia”. Dodatkowo: stan `unreachable` pomija sieć całkiem (`:496`), choć sieć mogła wrócić; jedna próba `/logout` z timeoutem 5 s jest tania.
- **Czas wylogowania.** Najgorszy przypadek przycisku „Wyloguj” na `index.tsx:66` to refresh 10 s + hook 5 s (+ `withTimeout` 5 s w `VoiceSession`, więc dolna granica to 5 s, nie suma) + logout 5 s, ok. 20 s spinnera. Sprawdzić na urządzeniu; rozważyć krótszy timeout refreshu w ścieżce wylogowania.
- **`use-auth-action.ts:19-27`.** Ochrona przed podwójnym wysłaniem opiera się na stanie `busy` z domknięcia; dwa dotknięcia w tej samej klatce przejdą oba. Dodać `useRef` jako blokadę. Dodatkowo `editable={!busy}` przełącza pole: na Androidzie zmiana `editable` potrafi zdjąć fokus i schować klawiaturę (`verify-code.tsx` po błędnym kodzie, `password.tsx:97` z `autoFocus`); zweryfikować na telefonie, ewentualnie użyć `readOnly`/`showSoftInputOnFocus` albo zostawić pole aktywne i blokować tylko submit.
- **`use-countdown.ts:11-31`.** `current` nie jest odświeżany po osiągnięciu terminu, więc po drugim 429 na tym samym ekranie przez jedną klatkę licznik liczy od starej wartości (mignięcie za dużej liczby). Zainicjować `current` przy zmianie `until`.
- **A11y.** `Notice` (`accessibilityLiveRegion` na kontenerze montowanym razem z treścią) bywa na TalkBacku nieogłaszany, bo region „żywy” zmontowany z gotową treścią nie jest zmianą. Dla błędów po submit dodać `AccessibilityInfo.announceForAccessibility`. Reszta jest dobra: etykiety, `aria-invalid`, role `alert`/`header`, minimalne cele dotyku, `flexShrink` etykiet przycisków przy dużej czcionce, `ScrollView` na ekranie `session` dla skali 200 %, licznik `m:ss` ukryty przed czytnikiem.
- **Testy, luki.** Nie są tautologiczne: 27 `it` + 2 `it.each` (6 przypadków) w `session-manager.test.ts` i 11 w `sign-in-flow.test.tsx` potwierdza zapowiedź (32+ i 11), a asercje dotyczą kolejności operacji (zapis przed użyciem), liczby żądań i zawartości Keystore. Brakuje: (1) „serwer obrócił token, odpowiedź zginęła” (M1) i 404/407 na refreshu (M2); (2) timeoutu `hookTimeoutMs`/`VoiceSession.withTimeout` (zawieszony `unregister` nie ma żadnego testu, a spec go obiecuje); (3) `restore()` w trakcie lotu refreshu (A1); (4) ekranu `unreachable` z licznikiem (jest tylko test managera); (5) `FakeServer` jest pisany ręcznie, więc kontrakt z backendem nie jest testowany automatycznie. Dla (5) sprawdziłem ręcznie: pola `accessToken/refreshToken/mfaRequired/passwordResetRequired`, `mfa/verify` zwraca tylko `accessToken` (+ `passwordResetRequired`), 401 złe dane/kod/hasło, 403 `account-disabled`, 422 walidacja i słabe hasło (`BusinessValidationException`), 429 `Retry-After`, `tenantId` pusty = próba konta globalnego (`login`, `StringUtils.hasText`) zgadzają się z kodem aplikacji. Fake timers `renderRouter` nie dają niestabilności, a `sleep`/`setTimer` w managerze są wstrzykiwane.
- **i18n.** Brak rozjazdów kluczy między pl/en/de/uk (sprawdzone skryptem); en/de mają tylko `_one/_other` (poprawnie dla tych języków), pl/uk komplet `_one/_few/_many/_other`; polyfill ma test, który usuwa natywny `Intl.PluralRules`, więc test nie jest pusty. Czytanie języka z SecureStore synchronicznie przy imporcie (`language-store.ts`) dodaje odszyfrowanie Keystore na wątku JS przy starcie (rzędu milisekund); akceptowalne przy decyzji „bez AsyncStorage”.
- **Odstępstwo (c): `.impeccable/config.json` (nieśledzony, repo root).** Zacommitować razem z MOB-006. Katalog `.impeccable/` jest już śledzony (`design.json`, `critique/*`), plik to konfiguracja wykrywacza reguł designu z uzasadnieniem (`GeistMono` = nazwa rodziny Androida), bez sekretów, a bez niego kolejny przebieg `impeccable` zgłosi fałszywy błąd `design-system-font`. Najlepiej w osobnym commicie `chore(design)` lub w tym samym PR z jasnym opisem.
- **Ryzyko konfliktu z MOB-005 (PR #163, `feature/epic36-mobile-ci`), tylko do sygnalizacji.** `mobile/app.config.ts`: MOB-005 dopisuje `./plugins/withReleaseSigning.js` na końcu `plugins`, MOB-006 wstawia `expo-secure-store` i `expo-font` na początku listy; hunki są rozdzielone blokiem `expo-build-properties`, więc merge powinien przejść czysto, ale sprawdzić kolejność pluginów. `mobile/README.md`: oba dopisują sekcje, możliwy konflikt tekstowy. `CR-FRONTEND.md`, `TASKS-MOBILE.md`, `PROGRESS.md`: MOB-005 zmienił je na swojej gałęzi, więc dopisywanie na końcu obu plików da pewny konflikt (łatwy w rozwiązaniu: zachować obie sekcje). `ci.yml`, `build-apk.sh`, `ci-emulator-smoke.sh` są tylko po stronie MOB-005. Smoke emulatora sprawdza start, brak crasha i `E ReactNativeJS` oraz węzeł z tekstem (nie szuka „Serwer odpowiada.”), a przy pustym Keystore aplikacja nie robi żadnego żądania i pokazuje ekran e-mail, więc MOB-006 go nie psuje; dochodzą natomiast natywne zależności (`expo-secure-store`, `expo-font` z fontami) w buildzie CI, co potwierdzi dopiero pierwszy przebieg.

### ✅ Positive Observations
- Generacje (`generation`) chronią przed spóźnionymi odpowiedziami po końcu sesji, a `persist()` po zapisie sprawdza generację i sam sprząta Keystore; zapis nowego refresh przed użyciem access jest pokryty testem kolejności.
- Single flight na refreshu (także dla `restore`, kilku równoległych 401 i wylogowania) i ponowne użycie tokenu obróconego przez równoległe żądanie (`current !== token`).
- Rozdzielenie 401 logowania (zawsze „złe dane”, nigdy „sesja wygasła”) od 401 refreshu; pending tylko w pamięci, 5 s zapasu i osobny `SignInExpiredError`, żeby 401 po wygaśnięciu pending nie wyglądał jak zły kod; `Stack.Protected` z jednym ekranem na stan sesji.
- `cancelPendingSignIn` unieważnia pending po stronie serwera, `roleNotAllowed` unieważnia także tokeny konta, które nie jest AGENT-em; `SessionCleanup` izoluje błędy zadań (bez logowania PII), a szkic logowania (e-mail) jest czyszczony razem z sesją.
- Kod ekranów: czytelny podział (`auth-failure`, `use-auth-action`, `FormScreen`), brak pętli renderowania, `useSyncExternalStore` do stanu sesji, cleanup efektów (`AbortController`, timery), `BackHandler` na krokach pending, KeyboardAvoidingView z uzasadnieniem edge-to-edge, odliczanie 429 z `Retry-After` ogłaszane raz.

### Summary
4/5, APPROVE WITH FIXES: solidna, dobrze przetestowana maszyna stanów, zgodna z kontraktem backendu; do domknięcia luka „odpowiedź refresh zginęła” (potrzebne okno tolerancji na backendzie), zbyt szeroka reguła „4xx kończy sesję” oraz jawne przeniesienie kryterium „tenant bez flagi” do MOB-010 z ticketem BE.

### Re-review MOB-006 (po rebase na develop c5a43f03, commit eb0ab77c) — 2026-12-24

Uruchomione w `mobile/`: `npx tsc --noEmit` (0), `npm run lint` (0), `npm test` (18 suites / 245 testów, zielone). Nie budowano APK. Zmiany MOB-005 w `.github/`, `scripts/`, `plugins/` nietknięte przez MOB-006 (`git diff c5a43f03..HEAD` pusty dla tych ścieżek). Kolejność pluginów w `app.config.ts`: `expo-router`, `expo-localization`, `expo-secure-store`, `expo-font`, `expo-build-properties`, `withEmbeddedDebugBundle`, `withReleaseSigning` (zgodna z oczekiwaną). `react-native-svg 15.16.0` = wartość z `expo/bundledNativeModules.json`. Geometria logo: `logo-geometry.ts` jest identyczny ze źródłem webowym (diff: tylko dopisany nagłówek i brak stałych kafelka `LOGO_TILE_*`, ścieżki bajt w bajt).

**Werdykt: APPROVE, 4,5/5.** Wszystkie uwagi z pierwszego przeglądu zamknięte albo świadomie przeniesione (M1 → BE-406, M3 → BE-407/MOB-010). Nowe uwagi niżej to Low.

| Uwaga | Status |
|---|---|
| M1 utracona odpowiedź refresh | Po stronie klienta zamknięte: nieczytelne 200 nie jest ponawiane i nie kończy sesji (`session-manager.ts` `runRefresh`, `adoptRefreshed`), komentarze poprawione, test przypięty do BE-406. Przyczyna (brak okna tolerancji) czeka na BE-406, przed MOB-010. |
| M2 szeroka reguła 4xx | Zamknięte: `isRefreshRefused` tylko 401/403 (`session-manager.ts`, koniec pliku), testy 404/407/400/422. |
| M3 tenant bez flagi | Przeniesione do MOB-010 + BE-407. Nie odhaczać w MOB-006. |
| S1 `claims.pending` | Zamknięte: `pendingStepOf` (flagi ciała albo claim, fail closed; nieznany krok → `/logout` + `InvalidResponseError`, nic nie trafia do Keystore). |
| S2 zegar telefonu | Zamknięte: wygaśnięcie = moment odbioru + (`exp` − `iat`) (`localExpiry`); backend ustawia `iat` (`JwtService.java:127`); fallback na `exp` bez `iat`. |
| A1 `restore()` | Zamknięte: idempotentne (`restoreStarted`, `restoreFlight`, tylko stan `restoring`). |
| A2 kolejność końca sesji | Zamknięte: stan końcowy najpierw, sprzątanie w tle (`endSession`, `inBackground`), `NoSessionError` ciche w `auth-failure.ts`, `SessionEndedError` dla spóźnionych odpowiedzi. |
| A3 / TTL 7 dni | Zamknięte w README. |
| UI: ref guard, `editable`, licznik, announce | Zamknięte (`use-auth-action.ts`, `use-countdown.ts` z `from`, `Notice.announcement`, brak przełączania `editable` w ekranach logowania). |
| Wylogowanie offline (b) | Zaakceptowane w v1, kolejka ponawiania w MOB-010. |

**Sprawdzenia, o które prosiłeś**
- **Wyścigi sprzątania w tle.** Poprawne. `dropSession()` podbija generację synchronicznie, więc spóźniony refresh jest odrzucany przed `adoptRefreshed`, a `persist()` po zapisie sprawdza generację i czyści Keystore. `signIn` czeka na `closing`, więc czyszczenie Keystore starej sesji nie skasuje nowego tokenu. Logout w trakcie lotu refreshu: backend unieważnia całą rodzinę po `sid` z access tokenu (`AuthServiceImpl` logout → `revokeBySessionId`), więc następnik, którego aplikacja nie zobaczy, też ginie. Jedyny wyjątek to wygasły access token: `tokensForLogout` robi wtedy refresh starym (już obróconym) tokenem, dostaje 401 i kończy lokalnie, czyli ten sam skutek co zaakceptowane wylogowanie offline.
- **Pending nigdy do Keystore.** Potwierdzone: `persist()` wywoływane tylko, gdy `pendingStepOf === null`, w `adoptSignIn` i `adoptRefreshed` (tam dodatkowo `clearStore()` przy pending); `verifyMfa` przechodzi tę samą ścieżkę.
- **Warm-up w `beforeAll`.** To artefakt zimnego cache transformacji Babel w Jest (`react-native-svg` z `transformIgnorePatterns`), nie problem wydajności aplikacji. Zostawić jest akceptowalne: celowany, z komentarzem i limitem 120 s, a globalne podniesienie `testTimeout` ukryłoby prawdziwie wolne testy. Low: zduplikowany w dwóch plikach (`app.smoke.test.tsx`, `sign-in-flow.test.tsx`); jeśli pojawi się trzeci plik ekranowy, wynieść do małego helpera.

**Nowe uwagi**
- **[Low] N1 — `session-manager.ts` `signIn` (`await this.closing`).** Logowanie czeka na całe tło poprzedniej sesji, w tym `tokensForLogout` (do 5 s), hook Voice (do 5 s) i `/logout` (do 5 s); po wylogowaniu przy słabej sieci spinner „Zaloguj” może trwać ok. 15 s, zanim wyjdzie `POST /login`. Do bezpieczeństwa wystarczy poczekać tylko na `clearStore()` i `cleanup.run()` (pierwsze dwa kroki zadania); resztę (sieć) można zostawić w tle. Rozdzielić `closing` na `localCleanup` i `remote`.
- **[Low] N2 — `adoptRefreshed`, gałąź `step === 'unknown'`.** Po udanej rotacji po stronie serwera nowy token jest wyrzucany (błąd przejściowy), więc następny refresh jest odrzucany (do BE-406). Zachowanie spójne z M1 i udokumentowane; do rozważenia: przy nieznanym `pending` zakończyć sesję zamiast „unreachable”, bo to nie jest problem sieci.
- **[Info] N3 — `persist()`/`clearStore()` w tle.** Teoretyczny wyścig wolnego `store.save` starej sesji z `login` nowej (czyszczenie po zapisie mogłoby trafić po nowym zapisie) wymaga, by zapis do Keystore trwał dłużej niż cały `POST /login`; pomijalne.
- **[Info] N4 — `Notice.announcement`.** Komunikat może być odczytany podwójnie (live region + `announceForAccessibility`); sprawdzić na TalkBacku, ewentualnie zostawić tylko jedno z dwóch.

---

## Review: MOB-007 zakładki, status agenta i zdarzenia na żywo STOMP `/ws-native` (`mobile/`, branch feature/epic36-mobile-status, 74d6d4c3 + 9418abce vs a8c4f2b6) — 2026-12-25

**Werdykt: ZATWIERDZONE Z UWAGAMI (bez blokerów). Ocena: 4/5.** Klient realtime jest poprawnie zbudowany: generacje, jeden refresh po `WS_TOKEN_*`, brak drugiej ścieżki wylogowania, porządek zakończenia sesji nienaruszony, timery sprzątane. Brak Critical i High. Są drobne luki w ponownym uzbrajaniu strażnika tokenu, w resync po reconnect i w teście z flake'iem.

Wyniki (w `mobile/`): `npm run lint` czysto, `npx tsc --noEmit` czysto, `npm run format:check` czysto, `npx jest --ci` x2: 25 suites / 392 testów, 0 porażek (13 s i 17 s); `__tests__/features/auth` x3 oddzielnie: 18/18. `npx expo export --platform android` buduje bundle Hermes (.hbc 3.2 MB), czyli twierdzenie z README się zgadza. Brak nowych zależności natywnych (jedyna nowa paczka to czysto JS `@stomp/stompjs ~7.5.0`; `react-native-svg` już był). Reguła ESLint zakazująca reanimated/worklets/gesture-handler nienaruszona (`eslint.config.js:40-47`). `console.*` w `mobile/src`: brak. `debug` stompjs wyłączony, a token jest tylko w nagłówku CONNECT i nigdzie nie jest logowany.

### Critical
_None identified._

### High
_None identified._

### Medium

- **M1 `__tests__/features/auth/use-auth-action.test.tsx:73-85` + `src/features/auth/use-countdown.ts:28` (flake, istniejący, nie z MOB-007).** Test `useCountdown › uses from…` działa na prawdziwych timerach. Efekt hooka planuje `setTimeout(tick, 0)`, który wywołuje `now()` (=1_000_000) i podmienia `reading` na `{until, at: 1_000_000}`. Wynik zmienia się wtedy z 90 na 1090. `await rerender(...)` oddaje pętlę zdarzeń, więc pod obciążeniem (równoległe workery Jest) tick może wejść przed `expect`. Plik testu i hook nie są zmienione od MOB-006 (`git diff a8c4f2b6..HEAD` pusty), a nowy kod nie ma tu udziału: test nie importuje realtime, polyfilla ani AppState. Seria 5 przebiegów nie powtórzyła flake'a. Poprawka: w tym teście `jest.useFakeTimers()` przed `renderHook` (ticki 0 ms nie odpalą się bez `advanceTimersByTime`) albo asercja po `await act(async () => jest.advanceTimersByTime(0))` z oczekiwaną wartością 1090/90 zależnie od intencji. Wartość to ryzyko losowo czerwonego CI na gate `Mobile (gate)`.

- **M2 `src/services/realtime/realtime-client.ts:387` (`renewSession`) – wymuszony refresh bez sprawdzenia, czy token już się zmienił.** Ścieżka REST w `session-manager.ts:633-634` używa najpierw `tokens.access`, jeśli różni się od użytego (równoległy request już rotował). Ścieżka WS zawsze woła `refreshSession()` po jitterze 0-3 s. Jeśli w tym czasie REST lub proaktywna rotacja odświeżyła token, dochodzi druga, zbędna rotacja refresh tokenu. Bez grace window z BE-406 każda taka rotacja to kolejna szansa na zgubioną odpowiedź i wylogowanie. Poprawka: zapamiętać token użyty przez gniazdo (`attempt` ma go w zmiennej `token`) i w `renewSession` najpierw sprawdzić `session.getAccessToken()`. Jeśli zwróci inny niż odrzucony, użyć go bez `refreshSession()`. Dodać test "WS_TOKEN po rotacji REST nie rotuje drugi raz".

### Low

- **L1 `realtime-client.ts:408-416` (`onTokenRefreshed`).** Zerowanie `connectedAt = null` bez `noteConnectionEnded()` powoduje, że `tokenRefreshTried` nie jest nigdy uzbrajany ponownie przez sam fakt udanej rotacji. Scenariusz: po awarii tokenu (`tokenRefreshTried=true`) połączenie jest stabilne godzinami, ale każda rotacja zeruje licznik stabilności. Jeśli kolejny `WS_TOKEN_*` przyjdzie w ciągu 30 s od ostatniego połączenia po rotacji, klient przechodzi od razu w `sessionExpired` bez próby refresh. Poprawka: w `onTokenRefreshed` wywołać `this.noteConnectionEnded()` zamiast zerować ręcznie albo ustawić `tokenRefreshTried = false` (udana rotacja to dowód, że sesja żyje). Dodać test na kombinację "błąd tokenu -> stabilnie -> rotacja -> błąd tokenu".

- **L2 `realtime-client.ts:408-416`.** Podczas proaktywnej rotacji gniazdo jest zamknięte, a `state` zostaje `connected` do czasu nowego CONNECT (`connected()` ustawia go ponownie). Przy powolnym handshake UI pokazuje "Połączono na żywo" bez gniazda do 15 s (`connectionTimeoutMs`). Ping jest już zatrzymany. Rozważyć `setState('connecting')` (z opóźnionym wyświetleniem 1.5 s, jak przy reconnect), żeby `getState()` mówił prawdę, a `displayState` pozostał spokojny.

- **L3 `realtime-client.ts:269-277` (`attempt`, catch).** Błąd inny niż przejściowy i inny niż koniec sesji (np. nieoczekiwany wyjątek z `getAccessToken`) zostawia stan `connecting` na zawsze, bez timera i bez komunikatu. Poprawka: dla nieznanego błędu `halt('sessionExpired')` albo `scheduleReconnect()` z limitem.

- **L4 `src/features/status/agent-status-store.ts:406-410`.** `sync('reconnect' | 'poll')` jest pomijany, gdy `syncInFlight`. Odpowiedź GET, który wystartował przed zerwaniem, może przyjść ze stanem sprzed luki (zdarzenia z luki zgubione, `statusSeq` bez zmian) i zostanie zastosowana. Pominięty sync po `onConnect` nie nadrobi tego do następnego odpytania (do 60 s). Wymaga zbiegu okoliczności i ma ten sam kształt co web, więc tylko Low. Poprawka: przy `reconnect` zapisać `resyncPending = true` i po zakończeniu bieżącego GET powtórzyć raz.

- **L5 `src/app/(tabs)/index.tsx:53-72, 94-98`.** Zmiany statusu z zewnątrz (zdarzenie od supervisora albo z weba) nie są ogłaszane przez TalkBack: `CurrentStatus` nie ma live region, a `Notice tone="warning"` dla auto-offline nie dostaje `announcement`. Ogłaszane są tylko własne zmiany (`announceForAccessibility`). Poprawka: `announcement={t('status.autoOfflineTitle')}` w Notice auto-offline i `accessibilityLiveRegion="polite"` na `current-status`.

- **L6 `src/shared/i18n/locales/pl.json` / `uk.json` – tekst `status.foregroundOnly`.** Komunikat "po ok. półtorej minuty w tle" jest sztywno wpisany, a wartość pochodzi z `grace-period-ms` (90 s, konfigurowalne po stronie serwera). Przy zmianie konfiguracji tekst skłamie. Opcja: sformułować bez liczby ("po krótkim czasie w tle") albo zostawić z notatką w README o powiązaniu z `AgentPresenceProperties`.

- **L7 `src/services/realtime/text-codec.ts` (polyfill, Hermes).** Algorytm dekodera jest zgodny z WHATWG (maksymalne niepoprawne podciągi, granice `E0/ED/F0/F4`, pary zastępcze, chunkowane `fromCharCode`). Testy porównują z natywnym kodekiem Node. Dwie drobiazgowe różnice: (a) brak obsługi BOM-u (natywny `TextDecoder` go zjada, ten nie; frame STOMP go nie ma) i (b) brak trybu strumieniowego (`stream: true`), którego stompjs 7.5 nie używa (parser dekoduje całe linie/ciała). Polyfill nie jest wykonywany w Jest, bo Node ma natywne kodeki, więc faktycznie przetestowane są tylko funkcje `encodeUtf8/decodeUtf8`, a nie ścieżka "global brak". To do potwierdzenia na urządzeniu (Redmi lub S24), nie blokuje.

- **L8 stompjs `forceBinaryWSFrames: true` (`realtime-client.ts:295`).** Zgodne z zaleceniem stompjs dla React Native. RN `WebSocket.send(Uint8Array)` bywa wrażliwy na `byteOffset` widoków. Stompjs wysyła pełny bufor, więc powinno być bezpiecznie, ale warto, by test na urządzeniu obejmował PUBLISH `/app/ping` (nie tylko CONNECT/SUBSCRIBE) widoczny po stronie serwera jako presence.

- **L9 CI (`.github/workflows/ci.yml:104-108`).** Regex jest poprawny: `^(mobile/|backend/app/src/test/resources/golden/websocket/.*\.json$|\.github/workflows/ci\.yml$)`, a `grep -vE '^mobile/.*\.md$'` nadal wyklucza markdown. `README.md` w katalogu golden nie wyzwala jobów (kończy się na `.md`, nie `.json`), co jest właściwe. Skutek uboczny: zmiana goldena uruchamia też ciężki job `mobile-android` (APK, do 60 min), choć potrzebny jest tylko job testów. Opcjonalnie osobny output `mobile-contract` dla `mobile` (testy) bez APK. Nie blokuje.

### Sprawdzone i w porządku (bez uwag)

- **Łączenie tylko z pełnym tokenem.** `wanted()` wymaga `signedIn`, a `getAccessToken()` odrzuca `pending` (`IncompleteSessionError`). `AUTH_INCOMPLETE` mapowany na zatrzymanie samego gniazda, bez ruszania sesji.
- **Generacje i późne ramki.** `open()` i `close()` zwiększają `generation`. Callbacki stompjs porównują `this.client !== client`. `attempt()` po `await getAccessToken()` sprawdza generację i `wanted()`. Teardown zatrzymuje `reconnectTimer`, `renewTimer`, ping i klienta. `dropClient` używa `deactivate({force:true})` z `.catch`. W StrictMode `start/stop/start` jest idempotentne (`started`), a `startLiveStatus()` startuje store przed klientem.
- **Jeden refresh po `WS_TOKEN_*`.** `tokenRefreshTried` + `halted` zapobiegają pętli i podwójnemu retry. Odrzucony refresh kończy sesję tylko w MOB-006 (`endRefused`), a klient przy `state.kind !== 'signedIn'` nic nie robi. Brak drugiej ścieżki wylogowania.
- **`onTokenRefreshed` a niezmienniki MOB-006.** Powiadomienie następuje po `await this.persist(...)` (write-before-use zachowane), po przypisaniu `this.tokens` i po ewentualnym `setState`, bez nowego `await`, więc nie psuje single-flight. Nie jest wołane przy loginie, `pending`, `restoring/unreachable` ani końcu sesji (`renewed` liczone przed `setState`). Wyjątek listenera jest połykany, więc nie psuje refresh dla innych. Wywołanie synchroniczne `attempt()` -> `getAccessToken()` zwraca świeży token albo dołącza do bieżącego flight, więc brak deadlocka. Rotacja podczas własnego `renewSession` jest ignorowana (`state !== 'connected'`).
- **AppState.** `background` zamyka gniazdo, `inactive` nie. Powrót otwiera nowe z nową generacją, a store robi `sync('poll')`. Timer 60 s i ping 30 s są zatrzymywane przy tle i teardownie.
- **Parytet statusów z webem i backendem.** `SELECTABLE_STATUSES = ALL_AGENT_STATUSES` (AVAILABLE, BUSY, BREAK, AFTER_CONTACT, OFFLINE) zgodne z `ALLOWED_AGENT_STATUSES` w `UserServiceImpl` (OFFLINE jest dozwolony, mimo komentarza Javadoc "ACTIVE/INACTIVE"). Obsługa `statusSince` poza kolejnością (`stale` + `accepted`), odpowiedź PATCH używana tylko gdy `status` się zgadza, odrzucanie odpowiedzi GET starszej niż zdarzenie/PATCH (`statusSeq`), PRESENCE_TIMEOUT i cause `UNKNOWN` przy wykryciu OFFLINE przez resync: zgodne z `agent-status.service.ts`. Świadoma różnica: brak automatycznego AVAILABLE po otwarciu aplikacji, dobrze opisana w komentarzu.
- **Zakładki.** `expo-router/js-tabs`, `backBehavior="firstRoute"`, `animation: 'none'`, `homeOf` -> `(tabs)`, `Stack.Protected` dla każdego stanu, `+not-found` zachowany. Wysokość paska skaluje się z `fontScale` (limit 1.5, `maxFontSizeMultiplier`), a ikony są ukryte dla TalkBack (`NavIcon`). Brak nowego natywnego modułu.
- **i18n.** pl/en/de/uk mają identyczny zestaw kluczy (jedyne różnice to oczekiwane `_few/_many` w pl/uk dla pluralizowanych tekstów z MOB-006, bez nowych kluczy z liczbą mnogą w MOB-007: `durationMinutes` i `durationHours` są bezosobowe). Tokeny `time`/`timeSoft` w `theme.ts` dostępne w jasnym i ciemnym motywie z kontrastowymi wartościami.
- **Golden contract test.** Czyta pliki bezpośrednio z `backend/app/src/test/resources/golden/websocket/*.json` przez `golden-files.js` (bez typów Node w programie TS). Test wymusza wiersz oczekiwań dla każdego nowego `AGENT_STATUS_CHANGED` oraz parsowanie ISO `timestamp` dla wszystkich plików, a nowe typy zdarzeń przechodzą dalej (konsumenci wybierają znane). Dobra ochrona przed cichym zepsuciem formatu.
- **Testy.** Realtime i store używają fake timers (`jest.useFakeTimers` w `beforeEach`, `useRealTimers` w `afterEach`), a prawdziwy stompjs `Client` jest sterowany przez `FakeStompServer`, więc testowane są realne ramki (CONNECT, nagłówek `Authorization`, PUBLISH `/app/ping`). Pokryte: pending bez połączenia, backoff z jitterem i limit 30 s, opóźnione "reconnecting" 1.5 s, timeout handshake 15 s, tło/inactive, rotacja tokenu (także dwie pod rząd), pojedynczy refresh i `sessionExpired`, `retry()`, FE-182 (kod w `reason`), wylogowanie z ignorowaniem późnych ramek, zmiana użytkownika, `stop()`.
- **Luki w testach (do dopisania razem z L1/M2).** Brak: rotacji tokenu po wcześniejszym błędzie tokenu (L1), `WS_TOKEN` po rotacji REST (M2), nieprzejściowego błędu `getAccessToken` (L3) i `sync('reconnect')` pomijanego przy locie (L4).

### Poprawki po review (2026-12-25)

- **M1:** test `useCountdown › uses from…` działa na fake timers. Pierwszy tick 0 ms nie wchodzi już przed asercją. Test sprawdza też kolejne odczyty zegara (90, potem 89). Reszta pliku nie ma timerów na prawdziwym zegarze: test „two taps” timerów nie używa, a test 429 ma już fake timers.
- **M2:** `renewSession` pamięta token odrzuconego gniazda (`socketToken`). Najpierw pyta `getAccessToken()`, a gdy sesja ma już inny token (rotacja przez REST), łączy się z nim bez `refreshSession()`. Test: „WS_TOKEN po rotacji REST łączy z tym tokenem, bez drugiego refreshu”.
- **L1:** udana rotacja (`onTokenRefreshed`) ponownie uzbraja `tokenRefreshTried`. Test: błąd tokenu, rotacja, błąd tokenu, czyli drugi refresh zamiast `sessionExpired`.
- **L2:** podczas podmiany gniazda po rotacji `getState()` zwraca `connecting`. Ekran przez 1,5 s pokazuje „Połączono”, więc szybka podmiana jest niewidoczna. Test na oba stany.
- **L3:** nieprzejściowy błąd `getAccessToken()` przy zalogowanej sesji daje `sessionExpired` z „Połącz ponownie” zamiast wiecznego `connecting`. Test.
- **L4:** `sync('reconnect')` w trakcie innego odczytu ustawia `resyncPending` i powtarza odczyt raz po jego zakończeniu. Dotyczy także powrotu sieci, ale nie zwykłych odpytań co 60 s. Test.
- **L5:** każda zmiana statusu po pierwszym odczycie, własna i z zewnątrz, jest ogłaszana TalkBackowi. Notice auto-offline ma `announcement` i wtedy jest jedynym komunikatem. Zostało jawne `announceForAccessibility` zamiast live region na karcie, bo etykieta karty zawiera tykający czas trwania i live region czytałby ją co minutę. RN 0.88 nie oznacza tej metody jako przestarzałej, a projekt używa jej też w `Notice` i `TextField`.
- **L6:** tekst `status.foregroundOnly` (pl/en/de/uk) nie podaje już liczby („po krótkim czasie w tle”). README wiąże go z `grace-period-ms`.
- **L7–L9:** bez zmian w kodzie (L7 i L8 do sprawdzenia na telefonie, L9 zaakceptowane).
- **Decyzje właściciela 2026-12-25:**
  - Ręcznie tylko Dostępny, Przerwa i Offline (`SELECTABLE_STATUSES`). Zajęty i Po kontakcie są pokazywane tylko do odczytu, z notką „ustawia system”, a trzy wybory zostają aktywne. Backend (`UserServiceImpl.updateStatus`) nie ogranicza przejść z BUSY ani z AFTER_CONTACT. Odmowa serwera (4xx) ma osobny komunikat `status.changeRefused`.
  - Dalej bez automatycznego „Dostępny” przy wejściu.
  - Dodany NetInfo `@react-native-community/netinfo` 12.0.1. Bez sieci klient przechodzi w stan `offline`: nie ponawia, a ekran pokazuje „Brak sieci”. Po powrocie sieci łączy się od razu (backoff od nowa), a store czyta status ponownie. Odnowienie tokenu bez sieci czeka na sieć i nie zużywa 5 prób. Używany jest tylko `isConnected`, bez sond osiągalności i bez SSID. Mock NetInfo jest w `jest.setup.ts`.

### Re-review MOB-007 (c5bd6500 vs 9418abce) — 2026-12-25

**Werdykt: ZATWIERDZONE (bez blokerów). Ocena: 4,5/5.** Wszystkie uwagi M1, M2, L1-L6 zamknięte poprawnie, decyzje właściciela wdrożone zgodnie z założeniem. Wyniki: `npm run lint`, `npx tsc --noEmit`, `npm run format:check` czysto; `npx jest --ci` x2: 25 suites / 410 testów, 0 porażek. Różnica w `package-lock.json` to wyłącznie NetInfo (reanimated/worklets/gesture-handler obecne w locku jako opcjonalne peery innych paczek, bez zmian; reguła ESLint nienaruszona).

**Zamknięte:** M1 (fake timers w teście countdown), M2 (`renewedToken`: najpierw `getAccessToken()`, `refreshSession()` tylko gdy token ten sam co odrzucony), L1 (`tokenRefreshTried=false` po rotacji), L2 (`setState('connecting')` przy podmianie, ekran trzyma "connected" 1,5 s), L3 (`halt('sessionExpired')` zamiast wiecznego `connecting`), L4 (`resyncPending` tylko dla `reconnect`), L5 (ogłaszanie zmian statusu + `announcement` w Notice auto-offline), L6 (tekst bez liczby).

**Decyzja (a), trzy ręczne statusy:** poprawna. `change()` ignoruje BUSY/AFTER_CONTACT w store (nie tylko w UI), picker pokazuje trzy wiersze, a systemowy status ma notkę. Backend nie ogranicza przejść z BUSY/AFTER_CONTACT, więc agent nie utknie. 4xx ma osobny komunikat (`changeRefused`). Brak zaznaczonego wiersza dla BUSY/AFTER_CONTACT jest akceptowalny dzięki notce.

**Decyzja (b), NetInfo 12.0.1:**
- Wersja zgodna z `expo/bundledNativeModules.json` (12.0.1). Mock w `jest.setup.ts` z biblioteki. README opisuje moduł jako natywny (wymaga nowego APK) i uprawnienia.
- `reachabilityShouldRun: () => false` i `shouldFetchWiFiSSID: false` ustawione w `realtime.ts`; używane tylko `isConnected` (`null` = online, więc decyduje samo połączenie). Brak sond do zewnętrznych adresów.
- Logika offline w klientcie jest spójna: `attempt()` i `scheduleReconnect()` przy braku sieci przechodzą w `offline` bez timerów; powrót sieci zeruje backoff i łączy od razu; `connected` i stany terminalne (`forbidden`, `sessionExpired`) nie są ruszane; odnowienie tokenu bez sieci czeka (`renewalAwaitsNetwork`) i nie zużywa 5 prób. Store czyta status po powrocie sieci. Testy pokrywają te ścieżki (`realtime-client.test.ts` ~695-760, `status-screen.test.tsx`).
- Uprawnienia: manifest paczki dodaje `ACCESS_NETWORK_STATE` (wymagane) i `ACCESS_WIFI_STATE`. Ten drugi jest opcjonalny: kod biblioteki sprawdza `isAccessWifiStatePermissionGranted` przed każdym użyciem `WifiManager` (`ConnectivityReceiver.java:144,214`), a SSID i tak jest wyłączone. Można go usunąć (patrz L-N1).

**Nowe uwagi (wszystkie Low):**
- **L-N1 `mobile/app.config.ts:52-56` (`blockedPermissions`).** Dodać `'android.permission.ACCESS_WIFI_STATE'`, żeby manifest nie niósł zbędnego uprawnienia (zasada najmniejszych uprawnień, brak funkcji potrzebującej Wi-Fi). Biblioteka zadziała bez niego (tylko `details.isWifiEnabled` nie będzie dostępne, a aplikacja go nie czyta). Zweryfikować w `AndroidManifest` po prebuild i w README poprawić wiersz o uprawnieniach. Wymaga tak czy inaczej nowego APK.
- **L-N2 `realtime-client.ts` `networkChanged` (powrót sieci).** Gdy nastąpi `WS_TOKEN_*`, renew timer już odpalił, a `refreshSession()` jest w locie (stan `offline`/`reconnecting`, `renewTimer === null`), powrót sieci wywołuje `attempt()` równolegle z `.then` odnowienia. `attempt()` nie sprawdza `halted`/trwającego odnowienia, więc przy `WS_TOKEN_INVALID` z jeszcze "używalnym" tokenem może połączyć się odrzuconym tokenem, dostać drugi błąd i przejść w `sessionExpired`. Wąski przypadek (zbieg błędu tokenu i zaniku/powrotu sieci). Poprawka: w `networkChanged` pominąć `attempt()` także gdy `this.halted` (odnowienie samo połączy), albo trzymać flagę `renewing`.
- **L-N3 `agent-status-store.ts` (podwójny odczyt po powrocie sieci).** Powrót sieci wywołuje `sync('reconnect')`, a chwilę później `onConnect` robi to samo; dzięki `resyncPending` drugi odczyt jest tylko jednym dodatkowym GET. Kosmetyka.
- **L-N4 ogłaszanie statusu (`useStatusAnnouncement`).** Ocena decyzji autora: **akceptuję** jawne `announceForAccessibility` zamiast live region na karcie. Etykieta karty zawiera tykający czas, więc live region czytałby ją co minutę; ogłaszanie tylko przy zmianie statusu (z pominięciem pierwszego odczytu i auto-offline, które ogłasza Notice) jest właściwe i spójne z `Notice`/`TextField`. Uwaga informacyjna: `View.announceForAccessibility` jest oznaczone jako przestarzałe od Androida 16 (API 36), ale działa; do obserwacji przy zmianie `targetSdk`/RN. Ogłoszenie leci też na innej zakładce (ekran pozostaje zamontowany), co uważam za pożądane.

**Do potwierdzenia na telefonie (nowy APK, build debug lokalnie już przeszedł):** tryb samolotowy -> "Brak sieci" bez spinnera, wyłączenie -> połączenie i odczyt statusu w ciągu sekund; zmiana Wi-Fi/LTE przy aktywnym gnieździe; PUBLISH `/app/ping` widoczny jako obecność (L8).

**Poprawki po re-review (2026-12-25):**
- **L-N1:** `ACCESS_WIFI_STATE` trafił do `blockedPermissions`. `expo config --type introspect` pokazuje dla niego `tools:node="remove"`, tak samo jak dla już usuwanych uprawnień do pamięci. Doszedł test `__tests__/config/blocked-permissions.test.ts` i poprawiony README.
- **L-N2:** `networkChanged` nie woła `attempt()`, gdy trwa odnowienie (`halted`). Test na `WS_TOKEN_INVALID` z zanikiem i powrotem sieci; bez poprawki nie przechodzi.
- **L-N3:** odczyt statusu po powrocie sieci czeka 3 s (`NETWORK_RESYNC_GRACE_MS`) i jest anulowany przez `onConnect`, więc wychodzi jeden GET. Bez ponownego połączenia live (np. odmowa) odczyt i tak się odbywa. Test.

---

## Review: MOB-008 — wyszukiwanie klienta i karta klienta z historią (mobile/, commity b187dd5c + af478346) — 2026-12-25

**Werdykt: ZATWIERDZONE z uwagami (bez blokerów). Ocena: 4/5.** Zakres: `git diff 74d6d4c3..HEAD` (szkielet zakładek MOB-007 poza zakresem). Kontrakt z backendem zgodny z kodem (`CustomerResponse`/`AgentCustomerResponse`/`ContactResponse`, `search_customers` V024, `PagedResponse` dla `q`), R36-05 spełnione i przetestowane. Uwagi dotyczą okna czyszczenia po wylogowaniu (Medium), dopasowania numerów telefonu (Medium) i drobnych luk.

Wyniki: `npm run lint` czysto; `npx tsc --noEmit` czysto; `npm run format:check` czysto; `npx jest --ci` 26/26 suites, 334/334 testów za drugim razem. Za pierwszym razem 1 test padł: `__tests__/features/auth/use-auth-action.test.tsx` (`useCountdown › uses from for the first frame…`, oczekiwane 90, otrzymane 1090). Plik jest poza diffem, test przechodzi osobno (2x) i w drugim pełnym przebiegu, więc to wcześniej istniejący flake zależny od obciążenia/czasu, nie regresja MOB-008 (patrz L7).

### 🐛 Critical
_None identified._

### High
_None identified._

### Medium

- **M1 — `mobile/src/services/auth/session-manager.ts:549-554` (`endSession`) — okno `signedOut` → czyszczenie jest nieograniczone w czasie.** `cleanup.run()` (a z nim `customerMemory.clear()`) wykonuje się dopiero po `await this.clearStore()` (usuwanie z Keystore, natywne, async) i po `closingLocal` poprzednich zadań lokalnych. Do tego czasu w pamięci zostają `previews` (do 100 klientów z telefonami i e-mailami, `customer-memory.ts:28`), a zawieszone/wolne `SecureStore.deleteItemAsync` oznacza, że dane nie znikną wcale (nowe logowanie i tak czeka na `closingLocal`, więc kolejny użytkownik ich nie zobaczy, ale kryterium „dane znikają po wylogowaniu” nie ma górnej granicy czasu). Ekrany odmontowują się przy `setState(signedOut)`, więc ryzyko praktyczne jest małe (heap dump / debugger), ale poprawka jest tania. **Fix:** w `endSession` uruchomić czyszczenie synchronicznie zaraz po `setState`, niezależnie od Keystore, np. `const wiped = this.cleanup.run();` przed `inBackground`, a w `local` zrobić `await Promise.all([this.clearStore(), wiped])` (kolejność: stan → czyszczenie pamięci, równolegle z Keystore). `clear()` jest synchroniczne i nie rzuca, więc ekrany jeszcze zamontowane dostaną `idle` (karta renderuje pusty `Centered`, to już obsłużone w `[id].tsx:~75`). Okno „state → clear” w obrębie jednego ticka jest akceptowalne; okno „po awaitach Keystore” nie. Dodać test: `store.clear` zawieszony (`deferred`), a `customerMemory.preview()` i tak null po `signOut()`.

- **M2 — `mobile/src/services/customers/customers-api.ts:42-47` (`normalizeSearchQuery`) — numer krajowy i zapis `00…` nigdy nie znajdą klienta; e-mail porównywany z uwzględnieniem wielkości liter.** Backend szuka numeru wyłącznie dokładnie (`phone @> to_jsonb(p_query)`, V024), a numery są przechowywane w E.164 (`+48…`; import waliduje `^\+[1-9]\d{0,14}$`, `CustomerImportServiceImpl:87`). Agent, który wpisze `600 100 200` albo `0048 600 100 200`, dostaje „Brak wyników” — a komunikat `customers.search.emptyDescription` mówi tylko „wpisz pełny numer telefonu”, bez słowa o prefiksie `+` (podpowiedź `phoneHint` w stanie idle ma `+48`, ale znika po pierwszym znaku). Podobnie `Jan.Kowalski@Example.com` nie trafi w `email @> …`, jeśli adresy są zapisane małymi literami (import: `raw.trim().toLowerCase()`, `CustomerImportServiceImpl:1316` — zweryfikować, że to ścieżka e-mail, i że tworzenie przez API też normalizuje). **Fix:** (1) w `normalizeSearchQuery` zamieniać wiodące `00` na `+` w zapytaniach „phone-like”; (2) dla zapytania zawierającego `@` robić `toLowerCase()`; (3) dopisać do `emptyDescription` (4 języki) „z kodem kraju, np. +48…”; (4) testy w `customers-api.test.ts`. Bez zgadywania kodu kraju po stronie klienta.

### Low

- **L1 — `customers-api.ts:46` — `slice(0, MAX_SEARCH_LENGTH)` może uciąć parę zastępczą (emoji) w połowie.** Lone surrogate → `encodeURIComponent` w `http-client.ts:~168` rzuca `URIError` → użytkownik widzi ogólny błąd wyszukiwania i „Spróbuj ponownie” w pętli. `maxLength` na TextInput tego nie gwarantuje na wszystkich platformach. **Fix:** po cięciu odrzucić końcowy lone high surrogate (`/[\uD800-\uDBFF]$/`) albo ciąć przez `Array.from(phrase).slice(0, 100).join('')`; test z `'a'.repeat(99) + '😀'`.

- **L2 — `use-customer-search.ts:~86-92` (`setInput`) — każda zmiana frazy zastępuje listę wyników szkieletem** (`status: 'loading'` bez poprzednich wyników), więc przy pisaniu „Kowal” → „Kowals” lista miga (debounce 300 ms + sieć), a klawiatura jest otwarta. **Fix (opcjonalny UX):** trzymać poprzednie `customers` w stanie `loading` (stale-while-revalidate) i pokazywać cienki pasek/`aria-busy`; ryzyko stale-wyników jest już zamknięte przez epokę (`run`), więc zmiana jest bezpieczna.

- **L3 — `mobile/src/app/(tabs)/customers/[id].tsx:~49-55` — historia i karta ładują się równolegle bez względu na wynik karty.** Dla klienta 404/zanonimizowanego (`notFound`) wywołanie `GET /api/contacts/customer/{id}` i tak wychodzi (backend zwraca pustą stronę, nie 404), co jest zbędnym żądaniem. Wynik jest ukryty, więc to wyłącznie koszt. **Fix:** przekazać do `useCustomerHistory` opcję `enabled` (np. start dopiero gdy karta `ready`/ma `preview`) albo zostawić świadomie (szybszy pierwszy render) i opisać w komentarzu.

- **L4 — `[id].tsx:49-55` — `useCallback` z zależnościami `[card, history]`**: oba to nowe obiekty w każdym renderze (`return { state, retry, reload }` / `{ ...state, … }`), więc memoizacja nic nie daje. **Fix:** zależności na konkretne funkcje (`card.reload`, `history.reload`, `history.loadMore`, `history.hasMore`, `history.error`) albo usunąć `useCallback`.

- **L5 — `customers/index.tsx:~45-50` — ogłoszenie liczby wyników tylko przy zmianie `count`.** Nowa fraza z tą samą liczbą wyników nie jest ogłaszana; `empty`/`error`/`loading` polegają wyłącznie na `liveRegion` komponentów `EmptyState`/`ListSkeleton` (skeleton ma `polite`, OK; sprawdzić, że `EmptyState` ma live region, bo wynik „Brak wyników” jest kluczowy dla TalkBack). **Fix:** zależność efektu od `result` (query + count) zamiast samego `count`; `announceForAccessibility` jest oznaczone jako przestarzałe od Androida 16 — rozważyć `accessibilityLiveRegion` na nagłówku listy (do sprawdzenia na S24 w teście TalkBack).

- **L6 — `customer-memory.ts:44-45` — rejestracja `sessionCleanup.register(...)` jako efekt uboczny importu.** Działa, bo dane powstają dopiero po załadowaniu modułu (importują go hooki), ale rejestracja zależna od kolejności importów jest krucha dla przyszłych konsumentów (MOB-013/017 mogą trzymać dane klienta bez importu tego pliku). **Fix:** zaimportować `customer-memory` w `mobile/src/app/_layout.tsx`/bootstrapie sesji (jawna rejestracja) i dodać test „po starcie aplikacji `sessionCleanup` ma zadanie klientów”; obecny test (`customer-session-end.test.tsx`, ostatni `it`) importuje moduł sam.

- **L7 — testy.** (a) `__tests__/features/customers/customer-ui.test.tsx:49-51` — `'2026-11-04T10:15:32…Z'` w strefie UTC+14 to już 5 listopada (`/4 lis/` padnie); ustawić `process.env.TZ` w jest (globalSetup) lub użyć środka dnia UTC (12:00Z). (b) StrictMode pokryty tylko dla karty (`use-customer-card.test.tsx`); brak dla `useCustomerSearch` (timer + `resume`) i `useCustomerHistory` (`resume` z `loadingMore`/`refreshing`). (c) Brak testu „reload w trakcie lecącego `loadMore`” (`use-customer-history.ts:~71-77`, logika poprawna, ale niepokryta). (d) Flake `useCountdown` poza diffem (patrz wyżej): `useCountdown(until, from, now)` miesza wstrzyknięty `now` z `Date.now()` — do osobnego ticketu.

- **L8 — weryfikacja na urządzeniu (Hermes).** `lastContactAt`/`startedAt` z mikrosekundami (`…32.999999999Z` w fixture, produkcyjnie 6 cyfr) parsuje `Date.parse` w `server-instant.ts`; w Node/V8 działa, na Hermesie (S24) sprawdzić, że data karty nie jest `—` / „Brak kontaktów” (fallback `formatServerDateTime` zwraca `null` dla niesparsowanej daty). Dodać do ręcznego testu bazowego. `Intl.DateTimeFormat` z jawnymi polami + fallback ISO — dobre rozwiązanie.

- **L9 — informacja (bez zmiany w MOB-008).** Klient wysyła `%`/`_` surowo; backend nie escapuje (`ILIKE p_query || '%'`), więc `%%` (2 znaki) omija minimum i zwraca pierwsze 20 klientów. To dokładnie pozycja z nowych ticketów BE (zgłoszona wcześniej); po stronie mobile nie ma sensu escapować (backend tego nie rozumie). `limited = length >= limit` daje fałszywy alarm przy dokładnie 20 trafieniach — świadomy kompromis, backend nie zwraca flagi.

### ⚠️ Security Concerns
- R36-05 zweryfikowane w kodzie: dane klienta tylko w pamięci (`CustomerMemory`, kontrolery); brak `console.*`, `AsyncStorage`, `SecureStore` w `features/customers`, `services/customers`, `app/(tabs)/customers`; w trasie tylko UUID (`/customers/[id]`, `isCustomerId` przed żądaniem); fraza wyszukiwania jako query param (klient HTTP nie wkłada jej do błędów). Test sprawdza, że w SecureStore nie ma `Kowal|example.test` po cyklu.
- Okno wylogowania: patrz M1.
- Dane testowe w diffie wyraźnie fałszywe (`+48000000000`, `*@example.test`, `Jan Kowalski`, UUID-y `0c0c0c0c-0000-…`, `11111111-2222-…`); brak sekretów.
- Backend nadal zwraca agentowi `notes`/`recordingUrl` w historii i pełne `CustomerResponse` w liście (znane, w ticketach BE); aplikacja kopiuje pole po polu i odrzuca `recordingUrl`, `customFields`, `gdprConsent`, ale **wyświetla `notes`** (`ContactHistoryItem.tsx`, `selectable`) — zgodne z kryteriami, do ponownej oceny po ticketach BE.

### 🏗️ Architecture / Pattern Violations
_None identified._ `server-instant.ts` jest bajt w bajt identyczny z `frontend/src/app/core/utils/server-instant.ts` (`diff` czysty). Usunięty `shared/models/customer.model.ts` nie ma pozostałych użytkowników (`tsc` czysto).

### 🔧 Improvements (zob. Low)
Zob. L1–L9. Dodatkowo: `CustomerRow` przy skali czcionki 1.3 przycina linię kontaktu (`numberOfLines={1}`, mono) — pełna wartość jest w `accessibilityLabel` i na karcie; akceptowalne.

### ✅ Positive Observations
- Kontrakt: nazwy pól (`phone`/`email` jako tablice → `phones`/`emails`), brak pól przy `non_null`, `last`/`totalElements` z `PagedResponse`, wyszukiwanie bez stronicowania (jedna strona, limit = `size`, max 100), 404/400/403 → stan `notFound` bez retry, nieznane `channel`/`status` → `OTHER`/`SOCIAL`, element bez id pomijany, duplikaty id w liście usuwane.
- `CustomerController` w `controller-base.ts`: epoka + generacja pamięci sprawdzane w `run()` (`current()`), `cancel()` w `clearData()`/`detach()`, `attach()` po wyczyszczeniu w czasie odmontowania czyści dane (`isCurrent`), `resume()` poprawnie wznawia pracę po StrictMode; wyjątek jednego holdera nie blokuje reszty (`clear()`); `useSyncExternalStore` z stabilnym `getSnapshot`; brak setState w renderze, lint react-hooks v7 czysty; timer debounce czyszczony w `cancel()`.
- Historia: deduplikacja po `contactId` przy przesuwaniu stron offsetowych, `loadMore` blokowany przy `loadingMore`/`refreshing`/błędzie, błąd następnej strony zachowuje listę, `reload` zastępuje listę dopiero po odpowiedzi i anuluje lecący `loadMore`.
- i18n: 4 języki, identyczne zestawy kluczy; brak zduplikowanego `customers` po rebase (sprawdzone parserem tokenów, jeden obiekt `customers`, usunięty stary placeholder); formy mnogie zgodne z CLDR (pl/uk: `_one/_few/_many/_other`; en/de: `_one/_other` — brak `_few/_many` jest poprawny).
- Ekrany: stos zachowuje wyszukiwanie po Back, guard podwójnego tapnięcia 800 ms, `keyboardShouldPersistTaps="handled"`, wiersz jako jeden przycisk dla TalkBack z etykietą i hintem, `Intl.DateTimeFormat` z cache i fallbackiem, brak twardych kolorów (tokeny motywu), `selectable` na danych do skopiowania.
- Testy deterministyczne (fake server, `deferred`, fałszywe timery tam, gdzie potrzeba), test „odpowiedź w oknie między stanem a czyszczeniem” oraz ścieżki 401/`MOBILE_APP_DISABLED`.

### Summary
⭐⭐⭐⭐ (4/5) — solidna, dobrze przetestowana warstwa danych i ekrany zgodne z kontraktem backendu i R36-05; do poprawy: czyszczenie pamięci przed czekaniem na Keystore (M1) i dopasowanie numerów/e-maili do tego, jak backend je przechowuje i porównuje (M2).

### Poprawki po review (2026-12-25)
- **M1** — `endSession`: `cleanup.run()` startuje zaraz po końcowym `setState`, część lokalna czeka na `Promise.all([clearStore(), wiped])` (logowanie nadal czeka na nią). Test z zawieszonym `store.clear`: zadanie czyszczenia wywołane synchronicznie, nowe logowanie czeka na Keystore.
- **M2** — wiodące `00` → `+` w frazie telefonicznej; podpowiedź „z kodem kraju, np. +48…” w 4 językach. E-maili **nie** zmieniamy na małe litery: backend zapisuje je tak, jak przyszły (`CustomerServiceImpl.createCustomer/updateCustomer`, import `splitMultiValue` tylko `trim`), a `search_customers`/`findByEmail` porównują dokładnie (`email @> to_jsonb(q)`), z rozróżnianiem wielkości liter. To ustalenie dla backendu (nowy ticket BE).
- **L1** — przycinanie po code pointach, samotne surogaty usuwane; `searchCustomers` normalizuje ponownie (fraza zawsze przechodzi przez `encodeURIComponent`), `size` ograniczone do 100.
- **L2** — `loading.previous`: przy doprecyzowaniu frazy zostaje poprzednia lista i cienki wiersz „Szukam…” ze spinnerem; szkielet tylko bez poprzednich wyników.
- **L3** — `useCustomerHistory({ enabled })`: historia idzie razem z kartą tylko gdy jest wiersz z wyszukiwania, inaczej po karcie; nigdy dla `notFound` (test: 0 żądań historii dla 404).
- **L4** — `useCallback` w `[id].tsx` zależy od stabilnych metod kontrolerów i wartości `hasMore`/`error`.
- **L5** — stały live region (`accessibilityLiveRegion="polite"`) pod polem: liczba wyników, „Szukam…”, „Brak wyników”, błąd (dla pustego/błędu tylko dla czytnika). Bez `announceForAccessibility`; szkielet wyszukiwania nie ogłasza się podwójnie. `EmptyState` (wspólny, MOB-007) bez zmian.
- **L6** — rejestracja `customerMemory.clear` przeniesiona do `src/bootstrap/session-data.ts`, importowanego w `src/app/_layout.tsx`; test aplikacji „po starcie `sessionCleanup` czyści pamięć klientów”.
- **L7** — test dat niezależny od strefy (sprawdzony w UTC, UTC+14, UTC−12, Europe/Warsaw); StrictMode/remount dla wyszukiwania i historii; reload w trakcie `loadMore`.
- **L9** — prośba o `limit + 1`, pokazujemy `limit`; `limited` tylko gdy przyszło więcej (testy: 20 → bez komunikatu, 21 → komunikat i 20 wierszy).
- Wyniki: lint, `tsc`, `format:check` czysto; `npx jest --ci` 26/26 suites, 352/352 testów w dwóch kolejnych przebiegach.

### Re-review (2888f916, 2026-12-25)

**Werdykt: ZATWIERDZONE. Ocena: 4,5/5.** Wszystkie uwagi M1, M2 i L1-L9 zamknięte poprawnie; brak nowych uwag Medium ani wyższych.

Wyniki: `npm run lint`, `npx tsc --noEmit`, `npm run format:check` czysto; `npx jest --ci` 26/26 suites, 352/352 testów w drugim przebiegu. W pierwszym pełnym przebiegu znów padł ten sam wcześniej istniejący flake `useCountdown › uses from for the first frame…` (`use-auth-action.test.tsx`, plik poza diffem; `setTimeout(tick, 0)` czyta wstrzyknięte `now` w zależności od obciążenia, więc na zimnym cache jest niestabilny). Osobny ticket, nie blokuje MOB-008.

- **M1 zamknięte (`session-manager.ts` `endSession`).** `cleanup.run()` startuje po `setState(signedOut)` i przed pierwszym `await`; `SessionCleanup.run` wywołuje zadania synchronicznie w `map`, więc `customerMemory.clear()` wykonuje się w tym samym ticku. Niezmienniki MOB-006 zachowane: stan końcowy najpierw; część lokalna = `Promise.all([clearStore(), wiped])`, więc nowe logowanie nadal czeka na Keystore i na czyszczenie; część zdalna w tle z `noNewSession()` (generacja `ended` odczytana po `dropSession`, bez zmian); `cleanup.run()` nigdy nie odrzuca (każde zadanie w try/catch). Test z zawieszonym `store.clear` sprawdza synchroniczne wywołanie zadania i oczekiwanie logowania na Keystore.
- **M2 zamknięte.** `00` → `+` tylko dla fraz telefonicznych (po usunięciu separatorów), podpowiedzi w 4 językach zawierają „kod kraju”. Decyzja o braku `toLowerCase()` dla e-maili przyjęta: backend porównuje dokładnie, przeniesione do ticketu BE (nie jest defektem mobile).
- **L1 zamknięte.** Cięcie po code pointach (`Array.from`), samotne surogaty usuwane przed `encodeURIComponent`.
- **L2 zamknięte.** `loading.previous` zachowuje poprzednie wyniki; `retry` ustawia `previous: null`; `clearData` zeruje stan razem z poprzednimi wynikami (R36-05 bez zmian).
- **L3 zamknięte.** `enabled` w `useCustomerHistory`: kontroler tworzony wyłączony, `attach` (efekt 1) potem `setEnabled(true)` (efekt 2) → `resume()`; StrictMode poprawny (`enabled` zostaje, `attach` po remoncie wznawia). Dla `notFound` żądań historii brak (test: 0 wywołań).
- **L4, L6, L7, L9 zamknięte.** Stabilne zależności `useCallback`; jawna rejestracja w `src/bootstrap/session-data.ts` importowanym w `_layout.tsx` z testem na pełnej aplikacji; test dat niezależny od strefy; `limit + 1` z `Math.min(…, MAX_SEARCH_SIZE)` i `limited` liczone poprawnie także dla `limit = 100`.
- **L5 częściowo (do weryfikacji na urządzeniu).** Stały live region `polite` pod polem zastępuje przestarzałe `announceForAccessibility` i ogłasza także „Brak wyników”/błąd. Ryzyko: w wariancie „niewidocznym” (`visuallyHidden`: `position: absolute`, 1x1 px, `overflow: hidden`) potomny `Text` jest w całości obcięty i Android może pominąć go w drzewie dostępności, więc TalkBack nie przeczyta „Brak wyników”/błędu.

Nowe, drobne (Low):
- **N1 — `customers/index.tsx` (`SearchStatus`, styl `visuallyHidden`).** Zweryfikować na S24 z TalkBack, że ogłaszane są: liczba wyników, „Szukam…” bez poprzednich wyników, „Brak wyników” i błąd. Jeśli nie: zamiast kontenera 1x1 użyć pełnowymiarowego wiersza o `height: 0`/`opacity: 0` bez `overflow: hidden` albo pokazywać wiersz zawsze (też dla `empty`/`error`; duplikuje tekst `EmptyState`, ale to czytelniejsze).
- **N2 — `customer-memory.ts:16-20`.** Komentarz po edycji ma linię >100 znaków (Prettier nie łamie komentarzy); kosmetyka.

### Summary (re-review)
⭐⭐⭐⭐½ (4,5/5) — poprawki zamykają M1 i M2 oraz wszystkie Low z zachowaniem niezmienników sesji MOB-006 i R36-05, z testami; zostaje do sprawdzenia na telefonie ogłaszanie stanów wyszukiwania w TalkBack (N1) oraz Hermes/`Date.parse` z ułamkami sekund (L8).

---

## Review: FE-209 — 2026-12-25

Zakres: `public-tenant.service.ts` (+ nowy spec), `login.component.{ts,html,scss}` (+ spec), `i18n/{pl,en,de,uk}.json` (niezatwierdzone zmiany w worktree `fe209`, baza develop 290a1ee9).

**Werdykt: ZATWIERDZONE Z POPRAWKAMI. Ocena: 4/5.** Brak uwag Must. Wszystkie kryteria akceptacji spełnione; poniżej uwagi Should (luka w klasyfikacji błędów i fokus) oraz Nice.

Wyniki: `npm test -- --include='src/app/features/auth/**/*.spec.ts'` 3 pliki, 40/40 zielone; `eslint src/app/features/auth` czysto; `prettier --check` (auth + i18n) czysto. (Uwaga: `npx vitest run` bez buildera Angulara pada masowo, trzeba `npm test`.)

### Bugs / Critical Issues
_Brak Must._

### Should
- **S1 — `public-tenant.service.ts` `catchError` (gałąź "other").** Odpowiedź ze statusem < 400, której nie da się sparsować jako JSON, też trafia do `catchError`: Angular daje wtedy `HttpErrorResponse` ze statusem 200 (np. proxy/WAF/SPA-fallback zwracający HTML 200 zamiast JSON). Taki błąd omija obie gałęzie (`429`, `0 || >= 500`), `notifyHttpError` nic nie robi dla statusu 200 i serwis zwraca cichą pustą listę, czyli dokładnie bug, który ticket miał usunąć (użytkownik z kilkoma organizacjami bez wyboru, potem 401). Poprawka: `if (err.status === 0 || err.status >= 500 || err.status < 400)` -> `unavailable`; dodać test (flush z błędem parsowania / `status: 200` z `HttpErrorResponse`).
- **S2 — fokus po błędzie i po "Ponów" (`login.component.html:11-21`, `ts:190-193`).** `onSubmitEmail` zaczyna od `errorMessage.set(null)`, więc przycisk "Ponów" (który właśnie miał fokus) znika z DOM; to samo dla "Dalej" (`[disabled]="loading()"` na elemencie z fokusem). Użytkownik klawiatury i czytnika ekranu ląduje na `<body>` i po błędzie musi tabować od początku strony. Kryterium "dostępność z klawiatury" jest spełnione formalnie (przycisk jest `<button type="button">`, osiągalny Tab-em), ale nie ma zarządzania fokusem. Poprawka: po błędzie przenosić fokus na pole e-mail (analogicznie do istniejącego `mfaCodeInput().nativeElement.focus()`) albo na "Ponów" dla 5xx; w teście sprawdzić `document.activeElement`.
- **S3 — brak strażnika podwójnego submitu w `onSubmitEmail` (`ts:187`).** Ochroną jest tylko `disabled` na przyciskach; samo wywołanie metody (np. szybki Enter przed detectChanges, klik "Ponów" i "Dalej" w jednym ticku) nie sprawdza `loading()`, a subskrypcja nie jest anulowana (brak `switchMap`/`takeUntilDestroyed`). Dwa równoległe żądania zużywają limit 5 r/s / 10 na e-mail oraz mogą się wyprzedzić, a wolniejsza odpowiedź (np. 429) nadpisze stan po wcześniejszym sukcesie (`step` już `credentials`, banner błędu pojawia się na kroku 2). Poprawka: `if (this.loading()) return;` na początku oraz test z dwoma wywołaniami; opcjonalnie `takeUntilDestroyed`.
- **S4 — baner nie jest czyszczony przy edycji e-maila.** Po 429 ("za 11 min") zmiana adresu nie zdejmuje komunikatu, który dotyczy limitu (per IP/per e-mail), więc zostaje wiarygodny; to akceptowalne, ale przy 5xx baner z "Ponów" zostaje obok zmienionego pola. Retry używa bieżącej wartości pola (`emailValue`), więc działa poprawnie, zatem to tylko spójność. Zalecenie: albo czyścić `errorMessage`/`canRetryLookup` na `valueChanges` pola, albo świadomie zostawić i dopisać test dokumentujący decyzję.

### Nice
- **N1 — `public-tenant.service.ts` `retryAfterSeconds()`.** Brak górnego limitu: `Retry-After: 86400` daje "1440 min". Rozważyć cap (np. >= 60 min -> tekst ogólny) albo komunikat w godzinach. `Retry-After: 0` poprawnie schodzi do pola z ciała, a HTTP-date jest ignorowana (przetestowane; nginx i tak nie wysyła nagłówka, więc ścieżka jest teoretyczna, ale bezpieczna).
- **N2 — test HTML-owego 429 (`public-tenant.service.spec.ts`).** Test flushuje surowy string; w rzeczywistości Angular (responseType json) zwraca `error = { error: SyntaxError, text }`. Kod radzi sobie z tym (`'retryAfterSeconds' in body` fałsz -> `null`), ale test nie odwzorowuje realnego kształtu; dodać wariant z takim obiektem (lub `HttpErrorResponse` konstruowanym ręcznie).
- **N3 — dostępna nazwa i rozmiar "Ponów" (`html:15`, `scss:134-141`).** Nazwa "Ponów" bez kontekstu jest mało opisowa dla czytnika; można dodać `aria-describedby` na `.error-text` (nie `aria-label`, żeby nie łamać label-in-name). `min-height: 0; padding-block: 0` zmniejsza obszar kliknięcia do wysokości linii (< 24 px, WCAG 2.5.8); dać `min-height: 24px` lub padding.
- **N4 — dwa sygnały (`errorMessage` + `canRetryLookup`) opisują jeden stan.** Można zamodelować jako jeden `computed`/union, żeby nie dało się zostawić `canRetryLookup=true` przy innym błędzie (obecnie każdy start submitu go zeruje, więc poprawne). `errorMessage` jest tłumaczone w chwili ustawienia (zmiana języka nie odświeża banera) - zachowanie istniejące w całym komponencie, nie regresja.
- **N5 — proces.** Raport implementera przyznaje, że `harden.md`/`clarify.md` skilla impeccable nie zostały przeczytane, a kryterium ticketu wymaga ich użycia dla komunikatu UI. Treść komunikatów i tak jest dobra; do uzupełnienia, jeśli właściciel pilnuje tego kryterium.
- **N6 — checkboxy w `TASKS-FRONTEND.md` (FE-209) i `PROGRESS.md`** niezaktualizowane (zwykle robione w osobnym kroku docs).

### Weryfikacja punktów z zadania
- **Klasyfikacja:** status 0 i 5xx -> `unavailable`; 429 bez ciała/HTML-owy -> `rate-limited` z `null` (generyczny tekst); `Retry-After` jako HTTP-date lub `0` ignorowany, potem pole `retryAfterSeconds`; błąd nie-`HttpErrorResponse` (np. timeout) -> `unavailable`. Luka: status < 400 z błędem parsowania (S1).
- **422/inne 4xx bez zmian:** `notifyHttpError` jest wyciągniętą z interceptora (bez zmiany logiki) funkcją tą samą co dawniej; toast leci dokładnie raz (interceptor pomija przez `SKIP_ERROR_TOAST`, serwis woła raz). 401 dalej bez toastu, 403/404 jak wcześniej (404 tylko dla `/api/`). Zwracana wartość to ta sama pusta lista. Brak duplikatów dla 429/5xx/0: interceptor pominięty, serwis nie woła `notifyHttpError`. Żaden inny interceptor (auth/error) nie obsługuje 429.
- **Enumeracja:** komunikaty zależą wyłącznie od klasy błędu i `Retry-After`, nigdy od e-maila; test "identical for different e-mails" pokrywa oba rodzaje. Wyjątek bez zmian: toast 422 z komunikatem serwera (dotyczy formatu e-maila).
- **role=alert / powtórzenia:** baner jest usuwany przy starcie submitu i tworzony po odpowiedzi (inny tick), więc powtórny identyczny błąd jest ponownie ogłaszany; przycisk wewnątrz alertu jest czytany razem z treścią (akceptowalne). Zob. S2 co do fokusu.
- **i18n:** 4 języki, klucze identyczne. Pluralizacja: pl/uk/de/en używają niezmiennych skrótów ("s", "min", "с", "хв", "Sek."), więc jeden szablon jest gramatycznie poprawny dla każdej liczby (świadomie bez pełnych słów, które wymagałyby form mnogich pl/uk). Poprawne polskie znaki i ukraiński tekst.
- **Sygnały / standalone / prefiksy:** zgodne z CLAUDE.md; brak NgModules; Prettier OK.

### Positive Observations
- Typowany `TenantLookupError` z `kind` zamiast sprawdzania statusów w komponencie; komponent nie zna HTTP.
- Zachowanie 422/4xx zachowane przez ponowne użycie wyeksportowanej `notifyHttpError`, bez kopiowania logiki toastów.
- Parsowanie `Retry-After` defensywne (tylko cyfry, `Number.isFinite`, `Math.ceil`), spec obejmuje 8 przypadków serwisu włącznie z asercją `SKIP_ERROR_TOAST` na żądaniu.
- Użytkownik nie jest już przepuszczany do logowania z pustą listą po awarii; "Dalej" pozostaje aktywne (brak licznika), co upraszcza stan.

### Summary
⭐⭐⭐⭐ (4/5) — poprawna, przetestowana klasyfikacja błędów i zachowany kontrakt 422/4xx; do domknięcia: cicha pusta lista dla odpowiedzi < 400 z błędem parsowania (S1), brak zarządzania fokusem po błędzie (S2) i brak strażnika podwójnego submitu (S3).

## Re-review: FE-209 — 2026-12-25

Zakres: login.component.{ts,html,scss,spec.ts}, public-tenant.service.ts (+spec), i18n x4. `npm test` (auth/**): 48/48 zielone; `npm run lint`: 0 errors (10 warnings, istniejące, poza zakresem).

### Status wcześniejszych ustaleń
- **S1** (2xx bez JSON -> pusta lista): ZAMKNIĘTE. `public-tenant.service.ts` — `status < 400` -> `TenantLookupError('unavailable')`; test jest.
- **S2** (fokus): ZAMKNIĘTE. `focusEmailInput()` w ścieżce błędu i w `retryLookup()` (przed `onSubmitEmail`, więc fokus nie spada na <body> po zniknięciu przycisku). `aria-describedby` na inpucie wskazuje `login-error-text` tylko gdy `errorMessage()` jest prawdziwe, a baner (z tym id) renderuje się dokładnie przy tym samym warunku, poza blokiem kroku — brak wiszącego id. Pole błędu walidacji ma pierwszeństwo przed tekstem banera (sensowne).
- **S3** (podwójny submit/anulowanie): ZAMKNIĘTE. Guard `loading()`, subskrypcja trzymana i anulowana przy edycji e-maila i destroy; subskrypcja `valueChanges` sprzątana przez `takeUntilDestroyed`. Edycja e-maila w trakcie udanego zapytania odrzuca wynik — akceptowalne (wynik dotyczył starego e-maila, stan i tak byłby nieaktualny; zapytanie nadal liczy się do limitu, co jest ok). Strażnik `step() !== 'email'` chroni przed anulowaniem w krokach credentials/MFA; nic nie robi `patchValue` na e-mailu poza krokiem e-mail.
- **S4** (baner po edycji): ZAMKNIĘTE (`valueChanges` czyści baner i `canRetryLookup`).
- **N1** ZAMKNIĘTE (>86400 s ignorowane). **N2** ZAMKNIĘTE. **N3** ZAMKNIĘTE (aria-describedby, min-height 1.5rem = 24 px). **N4** pominięte świadomie — akceptuję. **N5** ZAMKNIĘTE (copy bez powtórzenia). **N6** poza zakresem.

### Regresje MFA / credentials
Brak. `errorMessage` współdzielony, ale przycisk Ponów wymaga `canRetryLookup() && step()==='email'`; `backToEmail` zeruje oba sygnały; `backToCredentials` zeruje tylko errorMessage (canRetryLookup i tak false poza krokiem e-mail). Listener `valueChanges` nie dotyka kroków 2/3.

### Nowe ustalenia (wszystkie Low / nit, nieblokujące)
- **N7 login.component.ts:~258 (`error` handler)** `focusEmailInput()` jest wywoływane bezwarunkowo po odpowiedzi — jeśli użytkownik w trakcie oczekiwania (loading) przeniósł fokus gdzie indziej (np. przełącznik języka), fokus zostanie mu odebrany. Edycja e-maila jest już obsłużona (anulowanie), więc to tylko przypadek „kliknął gdzie indziej”. Opcjonalnie: przenosić fokus tylko gdy `document.activeElement` to <body> lub przycisk submit / Ponów.
- **N8 login.component.html:14-27** Przycisk Ponów jest wewnątrz `role="alert"` + `aria-live="assertive"`: przy zmianie komunikatu czytniki odczytają także etykietę przycisku. Zwykle akceptowalne; ewentualnie wyodrębnić przycisk poza live region.
- **N9 login.component.html:~24** `[disabled]="loading()"` na Ponów jest martwy — przy `loading()===true` baner jest już wyczyszczony (`errorMessage.set(null)` w `onSubmitEmail`), więc przycisk nigdy nie jest widoczny w stanie disabled. Nieszkodliwe, można usunąć.
- **N10 login.component.ts:`cancelLookup`** w `onDestroy` ustawia sygnał `loading` po zniszczeniu — nieszkodliwe; wystarczyłoby `unsubscribe()`.
- **N11 testy** Brak fake timers i zależności od zegara; asercje `document.activeElement` działają, bo TestBed podpina fixture do dokumentu — stabilne (48/48). Brak testu: edycja e-maila w trakcie udanego zapytania (decyzja projektowa wyżej) — warto dodać jedną asercję dokumentującą to zachowanie.

### Pozytywne
Czysta klasyfikacja błędów w serwisie (`TenantLookupError`), brak danych pochodnych od e-maila w komunikacie (brak enumeracji kont), pokrycie testami cancel/late-429/destroy/focus.

### Summary
⭐⭐⭐⭐½ (4.5/5) — wszystkie S1–S4 i N1–N5 domknięte poprawnie, brak regresji w krokach MFA/credentials; zostają wyłącznie drobne nity (N7–N11). Werdykt: APPROVE.

---

## Review: MOB-009 — dyspozycja po rozmowie (ACW) i odtworzenie zaległej po restarcie (`mobile/`, branch feature/epic36-mobile-disposition, niezacommitowane, baza develop 290a1ee9) — 2026-12-25

**Werdykt: ZATWIERDZONE z uwagami (bez blokerów). Ocena: 4/5.** Zakres: `git diff` + pliki nieśledzone (`src/features/disposition/`, `src/services/contacts/`, `src/app/acw/[id].tsx`, `src/shared/time/use-clock.ts`, testy). Kontrakt z backendem sprawdzony w kodzie: `ActiveContactResponse` (faza WRAP_UP = COMPLETED + PHONE + brak dyspozycji, okno 12 h, max 20), `DispositionRequest` (kod do 50, notatka do 5000, `isBlank` przy RODO), `POST /api/contacts/{id}/callback` (`@Future Instant`, bez limitu górnego, brak idempotencji), `setDispositionIfNotActive` (PATCH jest idempotentny: zapis na zakończonym kontakcie przechodzi ponownie), `AvailableDispositionDto` (tony positive/negative/warning/neutral jak w web). Kody awaryjne i ich kolejność = `DISPOSITION_CODES` z web. R36-05 spełnione (brak `console`/`AsyncStorage`/`SecureStore`/pliku w nowym kodzie; w trasie tylko UUID; czyszczenie w `sessionCleanup` i w `evaluate()` przy zmianie użytkownika, przerywa lecące żądania, odrzuca spóźnione odpowiedzi przez `generation`).

Wyniki: `npm run lint` czysto; `npm run typecheck` czysto; `npm test -- acw disposition` 29/29 bez ostrzeżeń `act`. Pełnego przebiegu (532) nie powtarzałem, zgodnie z deklaracją implementera.

### 🐛 Critical / High
_None identified._

### Must
_None identified._ (Poniższe Should są istotne, ale żadne nie gubi danych ani nie narusza R36-05.)

### Should

- **S1 — `acw-store.ts:376-390` (+ `acw-store.ts:621-630`) — oddzwonienie bez idempotencji: dublet przy niejednoznacznej awarii i po ubiciu aplikacji.** Backend nie deduplikuje (`saveCallback` = `repository.save`). Dwie drogi do drugiego oddzwonienia dla tej samej rozmowy: (a) `POST /callback` kończy się `TimeoutError`/siecią/5xx po stronie klienta, choć serwer go zapisał → ścieżka `failed/callback` (komunikat „Nie zaplanowano oddzwonienia, więc wynik nie został zapisany” jest wtedy nieprawdziwy), `scheduled` zostaje `null`, ponowienie wysyła drugi POST; (b) callback utworzony, PATCH nie przeszedł, aplikacja ubita / sesja zakończona → `scheduled` (tylko w pamięci, słusznie wg R36-05) znika, po starcie ACW wraca i agent planuje oddzwonienie jeszcze raz. W web nie ma tego sprzężenia (oddzwonienie to osobny modal), więc to nowe ryzyko wprowadzone przez „callback + dyspozycja jednym zapisem”. Telefon na słabej sieci to dokładnie ten scenariusz. Test „retry never sends it twice” pokrywa tylko przypadek udanego POST. **Fix (jedna z dróg):** przed ponowieniem POST (gdy poprzedni zakończył się niejednoznacznie albo `scheduled === null` a wpis jest po restarcie) wywołać istniejące `GET /api/contacts/{id}/related` i szukać elementu typu CALLBACK/CHILD z `status=PENDING` o tym samym `scheduledAt` i numerze; jeśli jest, uznać za utworzony. Albo zgłosić ticket BE na `Idempotency-Key`/unikalność (`origin_contact_id`, `scheduled_at`, `phone`). Minimum: nie twierdzić „nie zaplanowano”, gdy błąd jest niejednoznaczny (inny tekst: „Nie wiemy, czy oddzwonienie zostało zaplanowane; sprawdź w kalendarzu”), plus test z `networkDown` na POST i ponowieniem.

- **S2 — `acw-store.ts:417-432` — BREAK po zapisie nie respektuje tego, co agent zrobił w międzyczasie ani stanu OFFLINE po zimnym starcie.** Web ma strażnika (`leaveAvailableForAcw`: nie rusza, gdy agent sam zmienił status — `statusEpisode`) i przy przywróceniu ACW najpierw ustawia AFTER_CONTACT. Tu `changeStatus(BREAK)` jest bezwarunkowe: (a) po ubiciu aplikacji status agenta to zwykle OFFLINE (presence timeout), więc zapis zaległego wyniku zmienia OFFLINE → BREAK, czyli status wymagający żywej obecności (BE-210), i agent „wraca z przerwy” bez woli; (b) agent mógł w trakcie formularza ręcznie ustawić inny status na zakładce Status albo mieć równolegle rozmowę w web (BUSY) i dostaje wymuszone BREAK; (c) `agentStatus.change` wraca cicho, gdy `changing !== null` (inna zmiana w locie — web na to czeka, patrz komentarz w `DispositionSaveService.returnToAvailable`), wtedy `changeStatus` zwraca `false` i ekran mówi „Nie udało się ustawić statusu” mimo że nic nie zawiodło. **Fix:** ustawiać BREAK tylko gdy bieżący status ∈ {AFTER_CONTACT, AVAILABLE} i nie zmienił się od startu zapisu (znacznik jak `statusSeq`); dla OFFLINE/BUSY/BREAK nic nie zmieniać i pokazać „Status bez zmian: {{status}}”; poczekać na `changing === null` (subskrypcja store) zanim wywołasz `change`. Potwierdzić z właścicielem zachowanie dla OFFLINE (decyzja „po zapisie BREAK” była podjęta z myślą o AFTER_CONTACT).

- **S3 — `acw-store.ts:233-244`, `app/acw/[id].tsx:64`, `:346-358` — nieudany pierwszy odczyt listy to nieskończony spinner na deep linku i brak śladu na Statusie.** `loaded` ustawia tylko sukces; błąd odczytu jest cichy („the next trigger reads again”). Efekty: (a) wejście w `/acw/[id]` (np. z przyszłego powiadomienia MOB-011/023 albo po `router.push` z listy, gdy lista właśnie padła) pokazuje „Wczytuję kontakt…” bez końca i bez „Spróbuj ponownie”; (b) agent po zimnym starcie bez sieci nie widzi, że lista ACW nie została odczytana (kryterium „po ubiciu aplikacji zaległy ACW pojawia się po starcie” zależy wtedy od późniejszego `onConnect`). Mitygacja istnieje (każdy (re)connect i foreground odczytują ponownie), ale bez informacji dla agenta. **Fix:** dodać `loadFailed: boolean` do `AcwSnapshot` (ustawiane na błędzie, zerowane na sukcesie), w `MissingView` pokazać błąd z przyciskiem `acw.refresh()`, a na Statusie cienki `Notice` „Nie udało się sprawdzić wyników kontaktów” z „Spróbuj ponownie”. Test: `networkDown` na pierwszym `active-contacts`, `loaded=false`, `loadFailed=true`, retry → lista.

- **S4 — `locales/*.json` `acw.saved.set` (pl: „Gdy będziesz gotowy na kolejny kontakt, zmień go na Dostępny.”) — komunikat przeczy decyzji właściciela.** Do MOB-010 telefon nie odbiera połączeń; to był powód BREAK zamiast AVAILABLE. Tekst zachęca agenta do ręcznego Dostępny, czyli do wejścia w routing, który i tak nie zadzwoni. **Fix:** do MOB-010 neutralny tekst („Status Przerwa. Zmieniaj status na zakładce Status.”) albo wariant zależny od flagi „telefon odbiera” (po MOB-010 wróci obecny tekst). Zmienić w 4 językach.

### Nice

- **N1 — `callback-picker.ts:23-31`/`CallbackFields.tsx:81-88` — natywne okno zostaje po końcu sesji/odmontowaniu ekranu.** `DateTimePickerAndroid.open` nie jest anulowane; po wylogowaniu lub redirekcie (`Stack.Protected`) okno daty/godziny może zawisnąć nad ekranem logowania, a wynik trafi do `setCallbackTime` bez efektu (wpis już nie istnieje). Bez wycieku danych (data nie jest PII), ale dziwne UX. **Fix:** `useEffect` cleanup w `CallbackFields` wołający `DateTimePickerAndroid.dismiss('date')`/`dismiss('time')` (wersja 9.2.1 ma `dismiss(mode)`; mock w `jest.setup.ts` już go zawiera).
- **N2 — `CallbackFields.tsx:82-87` — zamknięcie przez `callback.at` ze starego renderu.** `withDay(callback.at, …)` używa wartości z chwili otwarcia dialogu; jeśli w międzyczasie zmieniła się (np. drugi dialog), nadpisuje nowszą. Praktycznie nieosiągalne (jeden dialog naraz), ale bezpieczniej `acw.setCallbackDay(id, picked)` / `setCallbackTimeOfDay(id, picked)` w store, które składają wartość z aktualnego stanu. Przy okazji DST: `withDay` na dzień z luką czasu letniego przesuwa godzinę o 1 h bez ostrzeżenia (parytet z web, tylko do wiadomości).
- **N3 — `(tabs)/_layout.tsx:42-44` — licznik na zakładce liczy także wpisy `gone`** (rozmowa, która już nie czeka na wynik, tylko notatka do odczytu), a etykieta mówi „wyniki kontaktu do zapisania”. **Fix:** liczyć `!e.gone`, a wpisy `gone` oznaczyć w liście, ale nie w liczniku (albo osobna etykieta).
- **N4 — `acw-store.ts:455` — `getPendingAcw` w `failSave('verify')` bez `AbortSignal`.** Chronione `generation`, więc poprawne; dla porządku podpiąć do `refreshRequest`/osobnego kontrolera, żeby `clear()` przerywało i to żądanie (R36-05: spóźniona odpowiedź i tak jest odrzucana).
- **N5 — `acw-store.ts:404` `savedIds` i `saved` rosną do końca sesji** (nazwisko klienta zostaje w `saved[contactId].customerName` także po wyjściu ekranu hardware-Back, bo `forgetSaved` jest tylko na przycisku). Wyczyści `sessionCleanup`, ale lepiej `forgetSaved` przy odmontowaniu `SavedView` (po ogłoszeniu) i nie trzymać `customerName` po zapisie.
- **N6 — `callback-rules.ts:203` / `acw-store.ts:380` — numer wysyłany surowo (`+48 000-000-000`, `(22) 123 45 67`).** Parytet z web (`phone.trim()`), ale dialer zapewne oczekuje E.164; to sprawa backendu (normalizacja) — dopisać do ticketu BE razem z S1. `phoneInvalid` mówi „7–20 cyfr”, regex liczy też spacje i znaki (`[\d\s\-()]{7,20}`), więc `"+1 2 3 4"` przechodzi mimo 4 cyfr. Wiernie z web, ale komunikat jest nieprecyzyjny.
- **N7 — README: tabela zależności przeformatowana w całości** (zmiana szerokości kolumn przez Prettiera) — diff 3× większy niż treść; dodać nowy wiersz bez przeszerzania istniejących (albo zostawić; to tylko szum w review).
- **N8 — `DispositionChoices.tsx` powiela `shared/ui/ChoiceList.tsx`** (wiersze 56 dp, radiogroup). Różnica (kropka tonu) uzasadnia osobny komponent, ale `ChoiceList` mogłoby przyjąć opcjonalny `renderLeading`; do rozważenia przy MOB-013.
- **N9 — testy.** (a) `changeStatus` jest mockiem w testach store, więc wczesne wyjścia prawdziwego `agentStatus.change` (S2) nie są pokryte — dodać test integracyjny z prawdziwym `AgentStatusStore`. (b) Brak testów: `clear()` w trakcie `save()` (callback utworzony, PATCH w locie), POST callback z `networkDown` (S1), pierwszy odczyt nieudany (S3), `AGENT_STATUS_CHANGED` innego agenta z AFTER_CONTACT, StrictMode `start/stop/start`. (c) Test debounce (`emit(hangup)` ×2) sprawdza „raz”, ale nie to, że okno jest odnawiane (drugie zdarzenie po 1 s opóźnia odczyt) — zamierzone czy nie, warto zapisać w teście. (d) `acw-screen.test.tsx` nie sprawdza wejścia w `/acw/[id]` dla kontaktu spoza listy po załadowaniu (jest tylko stan ładowania), czyli `MissingView` z `loaded=true` jest nieprzetestowany na ekranie.

### ⚠️ Security Concerns
- R36-05: zweryfikowane — dane (nazwa, numer, notatka, wersja robocza oddzwonienia) wyłącznie w `AcwStore`; brak `console.*`, brak zapisu na dysk, brak PII w trasie i w błędach klienta HTTP (`describeApiError` nie pokazuje `detail`). `clear()` przerywa odczyty i wybory kodów, `generation` odrzuca spóźnione odpowiedzi, `save()` po `clear()` nie zapisuje stanu (kontrolowane po każdym `await`). Jedyna uwaga: żądanie PATCH/POST w locie nie jest przerywalne po `clear()` (klient `session.client` nie dostaje sygnału w `save`), więc zapis może dojść do serwera po wylogowaniu; to świadomie bezpieczniejsze dla integralności (agent chciał zapisać), ale warto to opisać w komentarzu przy `save`.
- Deep link `/acw/[id]` dla cudzego/nieistniejącego kontaktu: ekran szuka tylko w pamięci wpisów tej sesji; nigdy nie wysyła żądania dla niewylistowanego id (`ensureChoices` wymaga wpisu, `contactPath` wymaga UUID). Brak ryzyka IDOR po stronie aplikacji; serwer i tak egzekwuje własność (`setDisposition` + `AccessDenied` dla callbacku).
- Dane testowe fałszywe (`Jan Kowalski`, `+15550100`, `example.com`, UUID-y `…a001`); brak sekretów.

### 🏗️ Architecture / Pattern Violations
_None identified._ Store z wstrzykiwanymi zależnościami (`http`, `session`, `realtime`, `appState`, `changeStatus`, `now`), rejestracja czyszczenia jawnie w `bootstrap/session-data.ts` (lekcja z MOB-008 L6), `useClock` wydzielony do `shared/time` (zamiast kopii), zero nowych subskrypcji STOMP, `assigned-contact` słusznie pominięty (deprecated, kontakty ASSIGNED to zakres MOB-011).

### 🔧 Uwagi szczegółowe (odpowiedzi na pytania z zadania)
- **Parytet kodów/kolejności:** zgodny (serwer = kolejność `ordinal`, fallback identyczny z web, notatka 1000 znaków, kod spoza listy zerowany po przeładowaniu listy).
- **Strefy czasowe i horyzont:** web buduje `new Date('YYYY-MM-DDTHH:mm')` w strefie przeglądarki i wysyła `toISOString()`; mobile robi to samo z czasu urządzenia. Brak górnego limitu po obu stronach i w backendzie (`@Future`). Różnica: web wymusza minuty co 5 (selekty), natywny dialog Androida pozwala na dowolną minutę (`minuteInterval` Android nie wspiera) — nieszkodliwe, ale odstępstwo od „domyślnie co 5”. Sekundy ucinane (`withTime`). Minimalny wyprzedzenie 5 min vs serwerowe „> now”: bufor 5 min pokrywa dryf zegara urządzenia tylko do 5 min; telefon z zegarem spóźnionym o >5 min dostanie 422 → obsłużone jako `callbackPast` (dobrze), ale komunikat „co najmniej 5 minut od teraz” wprowadzi w błąd; rozważyć dodanie wskazówki „sprawdź datę i godzinę w telefonie”.
- **Kolejność callback → PATCH:** słuszna (odwrotna kolejność gubiłaby oddzwonienie po wyjściu kontaktu z ACW), ale patrz S1.
- **Wyścig odświeżenia z zapisem:** poprawny (`savedIds` filtruje odpowiedź listy, która wystartowała przed zapisem; `saving` zachowuje wpis; `refreshAgain` łączy nakładające się odczyty). Po zapisie lista nie jest odczytywana ponownie, ale `savedIds` + zdarzenie `AFTER_CONTACT`/foreground wystarczą.
- **Wykrywanie WRAP_UP:** zgodne z backendem (faza + `PHONE`); `wrapUpStartedAt ?? endedAt`; `customerName` backendu ma już fallback na `customerIdentifier`, więc `callerOf` pokaże numer jako „nazwę” — wygląda dobrze, tylko `unknownCaller` praktycznie nie wystąpi.
- **401/session-manager:** użyty `session.client` (odświeżenie raz, ponowienie raz); `SessionEndedError`/`NoSession`/`IncompleteSession` traktowane jako ciche (`isSilent`), `saving` zwalniane. Ponowienie POST po 401 jest bezpieczne (401 = nie przetworzono).
- **A11y:** radiogroup + role `radio` z `checked`, pola dat jako przyciski z etykietą „Data: …” i podpowiedzią, live regiony dla błędów, `announceForAccessibility` tylko raz na nowy wpis; plural PL/UK (`_one/_few/_many/_other`) i EN/DE (`_one/_other`) kompletne, zestawy kluczy `acw.*` identyczne w 4 językach (64 klucze). Do sprawdzenia na telefonie: skala czcionki 1.3 (dwa pola data/godzina w jednym wierszu z `flexWrap`), fokus i przewijanie do notatki przy klawiaturze (KeyboardAvoidingView `padding` + edge-to-edge targetSdk 36 + ScrollView bez auto-scroll do fokusu).
- **Zależność:** `@react-native-community/datetimepicker` 9.2.1 (peer `expo >=52`, jedyna zależność `invariant`), moduł natywny → nowy APK (README to mówi), bez config pluginu, `is24Hour` domyślnie z ustawień urządzenia (źródło biblioteki: `DateFormat.is24HourFormat`), autolinking exclude bez zmian (paczka nie wymaga reanimated/gesture-handler). Wpływ na APK znikomy (kilka klas Java/Kotlin). Odnotować Material wariant (`design: 'material'`) jako opcję, nieużywaną (decyzja: bez pluginu).

### ✅ Positive Observations
- Formularz jako stan w store (nie w ekranie): wyjście z ekranu, błąd sieci, odświeżenie sesji nie gubią notatki; kryterium „błąd zapisu nie gubi notatki” spełnione i przetestowane (ekran + store).
- Rozdzielenie błędów zapisu (`anonymized` → przycisk „Usuń notatkę”, `conflict` vs `gone` przez ponowny odczyt listy jak `ContactConflictService`, `callbackPast`, `callbackForbidden`), `gone` zachowuje notatkę do odczytu zamiast ją po cichu wyrzucić.
- `applyChoices` zeruje wybrany kod spoza nowej listy (parytet z web), `ensureChoices` nie utrzymuje fallbacku (kolejne wejście pyta znów).
- Parser odporny na kształt (`parsePendingAcwList`, `parseDispositionOptions`: duplikaty, brak kodu, nieznany ton → neutral), UUID guard na ścieżce, `clipNotes` bez dzielenia pary zastępczej.
- Testy deterministyczne (fake server, fałszywe timery, `flush`), kontrakt zasilany realistycznym `activeContact()` z pól `ActiveContactResponse`, test „odpowiedź po `clear()`” sprawdza brak PII w snapshotcie.

### Do sprawdzenia na telefonie (S24 + drugie urządzenie, TalkBack, skala czcionki 1.3)
1. Zimny start po ubiciu aplikacji z istniejącym ACW (ze zwykłej rozmowy w web): blok na Statusie, licznik na zakładce, ogłoszenie TalkBack; jaki status ma agent po starcie (OFFLINE?) i co się z nim dzieje po zapisie (S2).
2. Zapis dyspozycji: lista kodów kampanii vs kolejki vs systemowa (zgodność z web dla tego samego kontaktu), notatka 1000 znaków z emoji, klawiatura nie zasłania pola ani przycisku (KeyboardAvoidingView + edge-to-edge).
3. Oddzwonienie: dialog daty (min = dziś), dialog godziny (12/24 h wg ustawień telefonu), cofnięcie (Back) bez zmiany, wybór dziś + za wczesna godzina → błąd pola; zmiana strefy czasowej/trybu samolotowego w trakcie; po zapisie sprawdzić w web kalendarz agenta (godzina zgodna z lokalną, jedna sztuka).
4. Tryb samolotowy w trakcie zapisu: komunikat błędu, formularz z notatką i kodem nietknięty, po powrocie sieci ponowienie zapisuje; sprawdzić, czy powstało dokładnie jedno oddzwonienie (S1).
5. Zapis tej samej rozmowy równolegle w web: telefon pokazuje „kontakt nie czeka już na wynik” z notatką do skopiowania; po zamknięciu wpis znika z listy i licznika.
6. 409 `CONTACT_ANONYMIZED` na zanonimizowanym kliencie: komunikat + „Usuń notatkę” + zapis (TalkBack czyta komunikat raz).
7. Wylogowanie z otwartym formularzem i z otwartym dialogiem daty: dane znikają, dialog nie wisi nad logowaniem (N1); nowe logowanie na to samo konto — formularz pusty.
8. Po zapisie: status Przerwa (zakładka Status i web), ekran „Wynik zapisany”, komunikat nie każe wracać do Dostępny (S4).
9. TalkBack: grupa kodów jako przełączniki radio, etykiety pól daty/godziny, plural licznika (1, 2, 5, 22 w PL i UK), fokus po błędzie walidacji.

### Summary
⭐⭐⭐⭐ (4/5) — solidny, dobrze przetestowany store z czystym R36-05 i wiernym parytetem kodów/reguł oddzwonienia z web; do poprawy: brak idempotencji oddzwonienia przy niejednoznacznej awarii i po ubiciu aplikacji (S1), bezwarunkowe BREAK ignorujące bieżący status (S2), cichy błąd pierwszego odczytu listy (S3) i komunikat „zmień na Dostępny” sprzeczny z decyzją o BREAK do MOB-010 (S4).

---

## Re-review: MOB-009 — 2026-12-26 (poprawki po review z 2026-12-25; niezacommitowane, `mobile/`)

Weryfikacja: `npm test` 553/553 zielone (35 suite), `npm run lint` i `npm run typecheck` czyste. Kontrakt `/related` sprawdzony w backendzie (`RelatedItem`, `ContactController.getRelatedContacts`, `ScheduledCallbackRepository.findByOriginContactId`).

### Status wcześniejszych ustaleń
- **S1 (idempotencja oddzwonienia) — ZAMKNIĘTE.** `acw-store.ts:433-463`: przed każdym POST `findScheduledCallback`; błąd odczytu = brak POST (`callbackCheck`, `callbackError` 5xx/408/siec/nieczytelne 201 = `callbackUnknown`, ponowienie znów sprawdza). Zgodność z DTO: pola `itemType`, `relationType`, `callbackStatus`, `callbackId`, `scheduledAt` zgadzają się z `RelatedItem`; CHILD+CALLBACK to dokładnie callbacki z `origin_contact_id = ten kontakt`. Kolejność „najnowszy pierwszy" potwierdzona: `ORDER BY created_at DESC` (repozytorium) i kontroler nie sortuje ponownie. Agent z obcym kontaktem dostaje `[]` (BE-315), potem POST → 403 `callbackForbidden` (poprawnie). Statusy w backendzie: PENDING, PROCESSING, COMPLETED, FAILED, CANCELLED.
- **S2 (BREAK tylko z AFTER_CONTACT) — ZAMKNIĘTE.** `statusAfterSave`/`statusSettled` (`acw-store.ts:508-551`). Brak zakleszczenia: oczekiwanie kończy się, gdy `changing === null` i pierwszy odczyt nie trwa; oba stany są ograniczone 15 s timeoutem HTTP (`DEFAULT_TIMEOUT_MS`) i resetowane w obu gałęziach `AgentStatusStore` (sukces/błąd); `status === null && loading === false` (nieudany odczyt) nie blokuje, wynik `unchanged`. `clear()` zwalnia oczekujące (`statusWaits`) i generacja unieważnia ciąg dalszy; test „the end of the session while waiting" z wiszącym PATCH. Brak podwójnego PATCH: `change()` wywoływane tylko po `settled` i tylko z AFTER_CONTACT, a `AgentStatusStore.change` i tak ignoruje wywołanie przy `changing`; testy sprawdzają dokładną listę PATCH-y na prawdziwym `AgentStatusStore`.
- **S3 (cichy błąd pierwszego odczytu) — ZAMKNIĘTE.** `loadFailed` ustawiane tylko gdy lista nigdy nie została wczytana i błąd nie jest „cichy"; ponowienie przełącza z powrotem na loading; Notice + „Spróbuj ponownie" na zakładce Status i błąd + przycisk na `/acw/[id]` (`[id].tsx:69`, `PendingAcwList.tsx`).
- **S4 (tekst „zmień na Dostępny") — ZAMKNIĘTE.** Teksty zależą od realnego wyniku (`set/unchanged/failed/changing`).
- **N1 — zamknięte** (`useEffect(() => dismissCallbackPickers, [])`, `CallbackFields.tsx:51`, + sessionCleanup). **N2 — zamknięte** (`changeCallbackTime` liczy z bieżącego stanu, test łączenia dnia i godziny). **N3 — zamknięte** (odznaka bez `gone`). **N4 — zamknięte** (AbortSignal w `getPendingAcw`/`getAvailableDispositions`/`findScheduledCallback`/weryfikacji; `clear()` je przerywa; test „clear() aborts the verification read"). **N5 — zamknięte** (`SavedAcw` bez `customerName`). **N6 — zamknięte** (trim tylko przy wysyłce jak web). **N7 — zamknięte** (README). **N8 — zamknięte z uwagą** (patrz niżej, Nowe/N-A). **N9 — zamknięte** (nowe testy: S1, S2, loadFailed, N2, N4).

### 🐛 Bugs / Critical Issues
_None identified._

### ⚠️ Security Concerns
_None identified._ Ścieżka tylko z UUID (`contactPath`), brak logowania danych, `SavedAcw` bez danych klienta, `clear()` przerywa wszystkie odczyty zapisu.

### 🏗️ Architecture / Pattern Violations
_None identified._

### 🔧 Improvements & Suggestions (nowe, wszystkie Low)
- **N-A (Low) `contacts-api.ts:~120` (`findScheduledCallback`) — odstępstwo CANCELLED: bezpieczne i poprawne.** Pomijanie samego CANCELLED jest właściwe: anulowane oddzwonienie nie będzie wykonane, więc agent ma prawo zaplanować nowe, a blokada zostawiłaby klienta bez oddzwonienia bez drogi naprawy z aplikacji. Lista „odrzucaj tylko CANCELLED" (deny-list) jest też bezpieczniejsza niż allow-list: nowy nieznany status w backendzie daje „już zaplanowano" (brak duplikatu), nie duplikat. Pozostałe statusy końcowe: COMPLETED i FAILED liczą się jako „zaplanowane". W ACW (kilka godzin okna, `scheduledAt` w przyszłości o >= minimum) oba są praktycznie nieosiągalne, więc nie wymagają zmiany; jeśli kiedyś powstanie FAILED przy natychmiastowym oddzwonieniu (np. wyłączony tenant), agent zobaczy „zaplanowane" mimo że klient nie zostanie wywołany. Do rozważenia: traktować FAILED jak CANCELLED (jedna linia + test) albo zostawić z komentarzem. Brak testu na COMPLETED/FAILED, dokumentuje to dopiero komentarz — warto dodać test dokumentujący wybór.
- **N-B (Low) `acw-store.ts:449-462, 484` — znalezione oddzwonienie wygrywa po cichu.** Gdy istnieje już oddzwonienie z tego kontaktu (np. z weba lub sprzed restartu), telefon/czas wpisane teraz w formularzu są odrzucane bez słowa; widok sukcesu pokazuje czas istniejącego. Dla agenta to może wyglądać jak zapis jego własnych danych. Rozważ krótką adnotację w widoku sukcesu („Oddzwonienie było już zaplanowane na …") — wymaga flagi w `SavedAcw` (np. `callbackExisting`). Zgodne z decyzją właściciela, więc tylko sugestia.
- **N-C (Low) `ChoiceList.tsx` — stan nieprawidłowy tylko kolorem ramki.** `invalid` zmienia wyłącznie `borderColor/borderWidth`; czytnik ekranu nie dostaje informacji (RN nie ma `aria-invalid` dla radiogroup; `accessibilityState` nie ma pola invalid). Akceptowalne, o ile komunikat „wybierz kod" jest ogłaszany jako Notice/tekst — w `[id].tsx` pole z błędem jest tekstowe (nie sprawdzano ogłaszania fokusu; zostaje z N-9 z poprzedniej rundy). Znacznik tonu (kropka) ma `importantForAccessibility="no"` — ton nie jest dostępny dla TalkBack, ale etykieta kodu niesie znaczenie, więc OK.
- **N-D (Nit) `ChoiceList.tsx` `marker.marginRight: -space[1]`** — ujemny margines jako sztuczka do zbliżenia kropki do etykiety; czytelniej zmniejszyć odstęp przez `gap` kontenera niż ujemny margines.
- **N-E (Nit) `statusSettled`** — oczekiwanie jest nieograniczone czasowo własnym limitem (polega na 15 s timeoutach HTTP statusu). Poprawne dziś; jeśli `AgentStatusStore` kiedyś doda ponowienia, ogranicz oczekiwanie własnym timerem (np. 20 s → `unchanged`), żeby ekran „Zapisuję status" nie wisiał.

### Regresja wyboru organizacji (ChoiceList)
Brak regresji: `organization.tsx` nie przekazuje `invalid`, wiersze dostają nowe testID `sign-in-organizations-<id>` (stare testy używają `getByRole('radio', {name})` — zielone), `accessibilityRole="radiogroup"/"radio"` i etykieta bez zmian, `accessibilityState={{disabled}}` na grupie jest addytywne, ramka 1 px→hairline bez zmiany dla `invalid=false`. Brak bezpośredniego testu `ChoiceList` (marker/invalid/disabled/testID) — pokrycie tylko przez ekran ACW i logowanie; dodanie małego testu komponentu byłoby tanie (Low).

### ✅ Positive Observations
- Sprawdzenie `/related` przed każdym POST z uczciwym rozróżnieniem „nie wysłano" vs „nie wiadomo" i komunikatami dopasowanymi do obu; 4xx (poza 408) poprawnie jako „nie utworzono".
- Testy na prawdziwym `AgentStatusStore` (kolejność PATCH-y, zwycięstwo wyboru agenta, awaria zmiany w locie → BREAK bez fałszywego błędu, clear() w trakcie oczekiwania).
- `clear()` systematycznie czyści wszystkie nowe zasoby (saveRequests, statusWaits) — R36-05 utrzymane.

### Summary
⭐⭐⭐⭐½ (4,5/5) — wszystkie S1–S4 i N1–N9 zamknięte poprawnie i z testami, brak blokerów; zostają tylko uwagi Low (statusy COMPLETED/FAILED w `findScheduledCallback`, ciche pominięcie danych agenta gdy oddzwonienie już istnieje, brak testu komponentu `ChoiceList`). Werdykt: zatwierdzone do commitu.

---

## Review: MOB-010 — rejestracja Voice, urządzenie, przejęcie kanału, kolejka `/logout` (`mobile/`, `.github/workflows/ci.yml`, `mobile-release.yml`, branch feature/epic36-mobile-voice-client, niezacommitowane, baza develop 5f07512c) — 2026-12-26

**Werdykt: ZATWIERDZONE Z POPRAWKAMI. Ocena: 4/5.** Zakres: `git diff` + pliki nieśledzone (`src/features/voice/`, `src/services/mobile-device/`, `src/services/voice/twilio-voice-client.ts`, `src/services/auth/revocation-queue.ts`, `plugins/withGoogleServicesFile.js`, `scripts/write-placeholder-google-services.sh`, testy). Nie otwierałem żadnego `google-services.json`, `~/secrets` ani katalogów `android/`.

Weryfikacja: `npx jest` 42 suity / 675 testów zielone; `tsc --noEmit` i `eslint src __tests__` czyste. Kontrakt z backendem sprawdzony w kodzie (`AgentMobileDeviceController`, `MobileVoiceTokenController`, `AgentVoiceEndpointController`, `MobileDeviceServiceImpl.register`): ścieżki, metody, body (`platform`, `installationId`, `endpoint`), kody 403/404/409/422/502/503 i pola `code` zgadzają się co do znaku; DELETE idempotentny (204), `MOBILE_ROLE_NOT_ALLOWED` także przy DELETE. Żywotność urządzenia w bazie zależy od rodziny refresh, nie od `last_seen_at`, więc pominięcie PUT przy ponowieniu po 502 jest bezpieczne. SDK przypięte dokładnie (`"1.9.0"` w `package.json` i lockfile, `@twilio/voice-errors` 1.8.0 jako tranzytywna), `expo-crypto` ~58.0.9.

### 🐛 Critical / High
_None identified._ Maszyna rejestracji nie ma pętli: `register()` serializuje próby (`running`/`again`), każda próba jest ograniczona generacją (`check()` po każdym `await`), 403 `NOT_ACTIVE`/`SESSION_MISMATCH` rejestruje urządzenie ponownie najwyżej raz na próbę, 422 odświeża token najwyżej raz na próbę (potem lokalne wylogowanie), 502/5xx/429/sieć idą w backoff 2→5→15→30→60 s (+0–20 % jitteru) bez ponownego PUT, w tle nic się nie ponawia.

### Must (przed pushem)

- **M1 — `scripts/write-placeholder-google-services.sh:26-28` — klucz zastępczy ma dokładnie format klucza Google API (`AIza` + 35 znaków `[0-9A-Za-z_-]`).** Policzone: `PLACEHOLDER-NOT-A-REAL-FIREBASE-KEY` = 35 znaków, więc cały ciąg pasuje do wzorca skanerów sekretów (GitHub secret scanning / push protection dla „Google API Key” oraz skanery typu gitleaks/trufflehog). Repo jest PUBLICZNE: w najlepszym razie fałszywy alert i zgłoszenie do Google, w najgorszym zablokowany push tej gałęzi (nie sprawdzałem, czy push protection jest włączone w tym repo). Komentarz w skrypcie wprost zaleca ten format („Firebase checks only the format”). Backendowe testy mają `AIzaSecret…`, ale to < 39 znaków, więc wzorca nie spełniają. **Fix (tanio):** złożyć wartość w czasie działania skryptu, tak żeby w repozytorium nie było ciągu pasującego do wzorca, np. `API_KEY="AI""zaPLACEHOLDER-NOT-A-REAL-FIREBASE-KEY"` albo `API_KEY="$(printf 'AI%s' 'zaPLACEHOLDER-NOT-A-REAL-FIREBASE-KEY')"`; test `with-google-services-file.test.ts` sprawdza wynik działania skryptu, więc nie wymaga zmiany. Przed pushem uruchom lokalnie `git diff | grep -E 'AIza[0-9A-Za-z_-]{35}'` (dziś zwróci trafienie).

### Should

- **S1 — `session-manager.ts:597-613` + `session-lifecycle.ts:61-84` + `voice-session.ts:68-111` — hook wylogowania nie jest „odcięty” po starcie nowej sesji; wyścig wyloguj → zaloguj szybko.** `noNewSession()` jest sprawdzane tylko RAZ, przed uruchomieniem hooka. Sam hook to sekwencja: POST token (≤4 s) → `voice.unregister` (≤5 s, plus ≤5 s `registerSettled`) → DELETE urządzenia (≤4 s). Gdy agent wyloguje się i od razu zaloguje (ten sam telefon, ten sam `installationId`, ten sam użytkownik), nowa sesja robi PUT urządzenia, token, `voice.register`, a stary hook dokańcza: `voice.unregister(świeży token)` zdejmuje właśnie założone powiązanie push (ten sam adres FCM), a DELETE ze starym tokenem dostępu unieważnia właśnie zarejestrowany wiersz urządzenia i przełącza kanał na WEB. Skutek: UI nowej sesji mówi „zarejestrowany”, a telefon nie dzwoni (do następnego PUT przy foreground / odnowienia tokenu; `registered` nie wróci samo, bo nikt nie wie, że powiązanie zniknęło). `VoiceSession.registerSettled` porządkuje tylko „register w toku, potem unregister”, nie odwrotnie. Okno realnie wymaga słabej sieci (timeouty), ale kosztuje cichą utratę połączeń. **Fix:** przekazać do hooka `isCurrent: () => boolean` (`noNewSession`) i sprawdzać go przed `unregisterWith` i przed `unregisterDevice`; albo (czystsze) bramka: `VoiceRegistrationStore` nie zaczyna próby, dopóki trwa hook poprzedniej sesji (`session.closing`). Dodać test: wylogowanie, hook wiszący na tokenie, nowe logowanie, hook wraca → brak `unregister` i DELETE.
  - Powiązane: `hookTimeoutMs: 12_000` (`session.ts`) < sumie najgorszych czasów hooka (4+5+5+4 = 18 s). `runHook` robi `Promise.race` i NIE przerywa hooka, więc po 12 s `/logout` rusza dalej, a hook dalej wysyła DELETE już po wylogowaniu (401, nieszkodliwe, ale to ten sam wyciek z S1). Albo zmniejszyć limity per żądanie (np. 3 s), albo podnieść limit hooka.

- **S2 — `voice-registration-store.ts:103-105` (`isReadyForCalls`) — gotowość do rozmów ignoruje uprawnienia.** Decyzja właściciela mówi „MOBILE + rejestracja Voice zakończona sukcesem”, ale agent mógł po przejęciu kanału cofnąć mikrofon lub powiadomienia w ustawieniach Androida (albo kanał MOBILE został z poprzedniej sesji). Wtedy `evaluateEntry` ustawia AVAILABLE, ACW po zapisie ustawia AVAILABLE, a SDK pomija połączenie (31401, brak dzwonka): klient trafia do agenta, który nie usłyszy telefonu. Karta „Rozmowy” ostrzega o braku uprawnień, ale automat statusu nie bierze tego pod uwagę. Snapshot ma `permissions` (sprawdzane przy starcie sesji i każdym foreground, `evaluate` L382, `onForeground` L388). **Fix:** w `isReadyForCalls` dodać `snapshot.permissions === null || canTakeCalls(snapshot.permissions)` (null = jeszcze nie sprawdzone: w `evaluateEntry` poczekać na wynik `checkPermissions`, w ACW traktować jak „nie gotowe” dopiero po sprawdzeniu). Test: MOBILE + registered + mikrofon `denied` → brak `change('AVAILABLE')`, ACW daje BREAK. To zdecyduje o scenariuszu testu na telefonie („cofnij mikrofon, wejdź do aplikacji”).

- **S3 — `acw-store.ts:503, 518, 541-560` — cel statusu po zapisie jest zamrożony PRZED oczekiwaniem na `statusSettled`.** `target = postDispositionStatus()` liczone jest w chwili zapisu, potem `statusAfterSave` czeka (do ~15 s timeoutów HTTP) na zakończenie trwającej zmiany statusu, i dopiero wtedy wysyła `change(target)`. Jeśli w tym czasie kanał spadł na WEB (VOICE_ENDPOINT_CHANGED, `DEVICE_UNAVAILABLE`) albo rejestracja przeszła w `retrying`, aplikacja ustawia AVAILABLE telefonowi, który nie dzwoni; widok sukcesu pokazuje `targetStatus` zamrożony wcześniej. Test „decides the target at the moment of the save (ready, then not)” pinuje to zachowanie jako zamierzone. Moim zdaniem zamierzone było „decyzja przy zapisie” dla notatki w formularzu, ale bezpieczny wariant to ponowna ocena tuż przed `change()`. **Fix:** po `statusSettled` ponownie `readyForCalls()`; jeśli cel miał być AVAILABLE, a już nie jest gotowe, zejść do BREAK (i uaktualnić `targetStatus` w `saved`); test odwrócić na „ready, then not → BREAK”.

- **S4 — `voice-registration-store.ts:380, 635-657` — automatyczne AVAILABLE tylko raz na start sesji, nie „przy wejściu do aplikacji”; wymaga potwierdzenia właściciela przed testem na telefonie.** TASKS: „Wrócić do automatycznego «Dostępny» przy wejściu do aplikacji”. Implementacja: `entryUntil` uzbrajane przy `evaluate()` (start sesji = logowanie albo zimny start z odtworzoną sesją), 2-minutowe okno, jednorazowo; test „Only once per session start: a later foreground does not set it again” utrwala to wprost. Ale `status.foregroundOnly` w UI mówi, że po krótkim czasie w tle serwer ustawia Offline. Scenariusz: agent odkłada telefon, serwer daje OFFLINE, agent wraca do aplikacji (to samo „wejście do aplikacji” z perspektywy użytkownika) i zostaje OFFLINE z działającym telefonem, dopóki ręcznie nie kliknie „Ustaw status Dostępny”. Być może tak chciał właściciel (powód jednorazowości: nie nadpisywać świadomego OFFLINE), ale tekst ticketu i decyzji można czytać obydwoma sposobami. **Fix/decyzja:** zapytać właściciela; jeśli „każde wejście”, uzbrajać `entryUntil` także w `onForeground` po przejściu background→active (warunek OFFLINE zostaje; różnicę „świadomy OFFLINE” widać po `statusSince` / zdarzeniu AUTO_OFFLINE, jeśli backend je odróżnia). Jeśli jednorazowo, dopisać to do TASKS-MOBILE i do README, żeby test na telefonie nie uznał tego za błąd.

### Nice

- **N1 — `voice-registration-store.ts:264-272, 532-553` — 403 `NOT_ACTIVE`/`SESSION_MISMATCH` po ponownej rejestracji ponawia się w nieskończoność (backoff do ~72 s), z dwoma PUT + dwoma POST na cykl.** Ticket mówi „ponowić raz”; „raz” dotyczy jednej próby (spełnione, test „no loop”), ale kolejna próba z timera znów rejestruje urządzenie i znów pyta o token, bez końca, dopóki aplikacja jest na pierwszym planie. To pętla wolna, nie ciasna, więc nie bloker. Rozważ po np. 5 kolejnych niepowodzeniach tego samego kodu przejście do `blocked/failed` z ręcznym „Spróbuj ponownie” (dla 502 backoff bez końca jest zgodny z kontraktem BE-352). Też `fail()` L542-549: oba warianty `if (wasRegistered)` robią to samo (`scheduleRetry(wasRegistered)`), uprościć.
- **N2 — `session-manager.ts:601-603` — kolejność „najpierw `clearStore`, potem `enqueue`”: okno utraty tokenu przy ubiciu procesu.** Ubicie aplikacji między wyczyszczeniem Keystore a zapisem do kolejki gubi token (sesja na serwerze żyje do TTL, do 30 dni dla rodziny powiązanej z urządzeniem). Odwrotna kolejność jest gorsza (restore wczytałby ten sam token i drain by go odwołał), więc obecny wybór jest uzasadniony; dopisać komentarz o tym kompromisie i o tym, że przy >3 oczekujących sesjach najstarsza jest po cichu wycinana (`revocation-queue.ts:73`) i żyje do końca TTL. Żadnych tokenów w logach: OK.
- **N3 — kolejka `/logout` (`revocation-queue.ts`) — zgodna ze specyfikacją i bezpieczna; drobiazgi.** Zweryfikowane: klucz SecureStore o dozwolonych znakach, ograniczona do 3, dedup, `read-modify-write` serializowane łańcuchem `writes`, następca zapisywany PRZED `logout` (stary token martwy po rotacji), usunięcie po 204 / 401 / 403 obu wywołań, zatrzymanie przy pierwszym braku odpowiedzi (brak pętli), jeden bieg naraz, drain przy starcie (`runRestore`) i po powrocie sieci (`drainOnReconnect`, nie na pierwszym sygnale). Nice: (a) `closedOnServer` zalicza 403 z `refresh` jako „zamknięte”, zgodnie z BE (`account-disabled`); (b) brak drainu przy powrocie na pierwszy plan (sieć mogła wrócić w tle bez sygnału): `onForeground` w store mógłby wołać `session.drainRevocations()`; (c) test integracyjny „drain równolegle z trwającym wylogowaniem tego samego tokenu” (obecnie bezpieczne dzięki oknu BE-406, ale niepokryte).
- **N4 — `twilio-voice-client.ts:29-33` — `invites`/`calls` (customParameters z `contactId`, `from`/`to`) nie są czyszczone przy końcu sesji (R36-05).** Wpisy znikają po reject/accept/disconnect, więc dziś to wąskie; guard odrzuca zaproszenia bez sesji. Do MOB-011: zarejestrować w `sessionCleanup` czyszczenie map (po odrzuceniu oczekujących) albo `reset()` w kliencie. `VoiceSession.token` poprzedniego agenta zostaje w pamięci, gdy hook został pominięty z powodu nowej sesji (nadpisze go dopiero `register` nowej); `forget()` przy starcie nowej rejestracji byłoby spójniejsze.
- **N5 — `__tests__/services/voice/twilio-voice-client.test.ts:85, 94` — numer `+48 000-000-000` (w teście: numer w polskim formacie komórkowym) wygląda jak realny polski numer komórkowy (publiczne repo).** Zamienić na wyraźnie fikcyjny `+15550100` (jak w testach MOB-009) w obu miejscach. Poza zakresem tego diffu: fixture’y `+48…` w `__tests__/support/customers.ts` i testach klientów (z wcześniejszych ticketów); warto je przejrzeć jednym przebiegiem.
- **N6 — `status-screen.test.tsx:81-83` (obejście) — popraw błąd izolacji, nie ustawiaj kolejności.** Przyczyna (L421-447): `jest.spyOn(AppState, 'addEventListener')` na mocku z presetu RN, a `mockRestore()` zdejmuje także implementację presetu, więc kolejny `AppState.addEventListener` zwraca `undefined` i każdy późniejszy subskrybent (store’y wywołujące `.remove()`) dostaje psującą się subskrypcję. Przestawienie `describe('Calls card')` przed `describe('Status screen')` chroni tylko dziś: każdy nowy test dopisany pod koniec pliku (albo przeniesiony) zawiedzie w mylący sposób. **Fix (3 linie):** przed spy zapamiętać `const original = AppState.addEventListener;` i w `finally` `addListener.mockImplementation(original)` zamiast `mockRestore()`, albo użyć `mockImplementationOnce`/lokalnego `jest.replaceProperty`. Po naprawie przywrócić naturalny układ describe (Calls card po Status screen) i usunąć komentarz.
- **N7 — luki testowe (ważne ścieżki, które przechodzą bez pokrycia).** (a) Brak testu wylogowania w trakcie trwającej próby rejestracji (gałąź `Stop`/`generation`, `voice.register` kończące się po końcu sesji): dziś pokryte tylko `voiceSession`-owym „unregister waits for register”. (b) Odnowienie tokenu: test sprawdza tylko ms zaplanowanego timera, nie że po odpaleniu `register('renew')` pobiera nowy token i NIE robi PUT. (c) Wyścig `refreshEndpoint`: starszy GET nie nadpisuje nowszej odpowiedzi (`endpointSeq`). (d) Test „refused again after the new registration” nie sprawdza, że późniejsze ponowienie faktycznie następuje i jest ograniczone. (e) `status-screen` sprawdza przejęcie kanału, ale nie `useWeb`→`WEB` po zdarzeniu. Brak testów próżnych w nowym kodzie: sprawdziłem warunki negatywne (`not.toHaveBeenCalled`) i zawsze towarzyszy im asercja pozytywna z tego samego scenariusza.
- **N8 — wyścig przy pierwszym przejęciu kanału (do sprawdzenia na telefonie).** `takeCalls()` (L299-322) pokazuje systemowe okna uprawnień; na Androidzie okno uprawnień wstrzymuje aktywność, więc `AppState` przechodzi background→active, co uruchamia `onForeground` → `register('foreground')` w trakcie `switching`. Końcowy `refreshEndpoint()` tej próby ma nowszy `seq` niż PUT, więc jeśli serwer obsłuży GET przed PUT, a odpowiedź GET dotrze po PUT, UI na chwilę wróci do „WEB”, dopóki `VOICE_ENDPOINT_CHANGED` nie wywoła kolejnego GET (samonaprawa przez zdarzenie). Na telefonie: pierwsze „Odbieraj na tym urządzeniu” z nieprzyznanymi uprawnieniami, obserwować kartę „Rozmowy”. Opcjonalnie: nie rejestrować ponownie przy foreground, gdy `asking`/`switching` trwa.
- **N9 — uprawnienia z opisu ticketu.** Ticket wymienia „pełny ekran”; kod prosi o mikrofon, powiadomienia (API 33+) i Bluetooth (API 31+) przez `PermissionsAndroid`, a pełnoekranowe powiadomienie (`USE_FULL_SCREEN_INTENT`, od Androida 14 dostęp specjalny, nie da się go poprosić przez `PermissionsAndroid`) nie jest obsłużone. Zakładam, że to MOB-011/MOB-024; potwierdzić w ticketach i wpisać w TASKS, żeby nie zginęło.
- **N10 — `.gitignore`.** Wyjątek na `google-services.json` jest tylko w `mobile/.gitignore`. Dodaj `**/google-services.json` do głównego `.gitignore` (plik położony przez pomyłkę w korzeniu repo albo w `backend/` nie byłby ignorowany). Dziś `git ls-files` nie zawiera żadnego prawdziwego pliku (tylko skrypt i testy).
- **N11 — `mobile-release.yml`.** Podpisany kluczem uploadu APK/AAB z placeholderem Firebase to artefakt „wygląda jak wydanie, ale nie dzwoni”. Wiersz w podsumowaniu jest, ale rozważ sufiks nazwy artefaktu (np. `-nopush`) i zakaz wysyłania takiego AAB do Play (komentarz w nagłówku już to mówi o MOB-020; wzmocnić w nazwie).
- **N12 — 429 bez `Retry-After` (nginx), `sign-in/index.tsx` + `use-auth-action.ts`.** Przycisk zostaje aktywny (blokada wyłącznie z odliczania), więc agent może klikać i dokładać żądań do limitu (backend 10/e-mail/15 min). Brak pętli automatycznej: kryterium spełnione. Nice: minimalna blokada klienta (np. 10 s) także bez nagłówka.
- **N13 — drobiazgi.** `jest.setup.ts:62` odwołuje się do nieistniejącego `__tests__/support/fake-voice-sdk.ts` (komentarz do poprawy: testy używają lokalnych `FakeEmitter` w teście). `(tabs)/index.tsx` komentarz nagłówka przekracza 100 znaków (Prettier go nie łamie w komentarzu). Karta „Rozmowy” w stanie `retrying` mówi „Ponowimy próbę za chwilę” bez czasu (`retryAt` jest w snapshotcie, a niewyświetlany).

### ⚠️ Security Concerns
- **Sekrety i dane osobowe: czysto.** Brak `console.*`/`__DEV__` w nowym kodzie; `toVoiceError` przepuszcza tylko kod Twilio (test sprawdza, że komunikat SDK z tokenem i numerem nie wycieka); token Voice tylko w pamięci (`VoiceSession`); `installationId` to losowy UUID (nie dane osobowe); model urządzenia i wersje bez numerów seryjnych; ścieżka urządzenia przez `encodeURIComponent`; kolejka odwołań w SecureStore (Keystore), nie w AsyncStorage, bez tokenów w komunikatach błędów (`HttpError` niesie metodę i ścieżkę, nie ciało).
- **ADR-22 / odrzucanie zaproszeń bez sesji: zgodne.** `NoSessionInviteGuard` odrzuca zaproszenia w stanach `signedOut` i `pending`, zostawia je w `restoring`/`unreachable` (sesja może być ważna), odrzuca oczekujące (zimny start z pusha) przy każdej zmianie na „brak sesji”; sukces `unregister` nigdzie nie jest traktowany jako dowód (test „a successful unregister is not proof”). Pozostaje znane ograniczenie natywne: dzwonek przed startem JS (MOB-011).
- **Świeży token przed `unregister`: zgodne** (`session-lifecycle.ts:61-84`, test pinuje kolejność `token → unregister:fresh → delete`, a wygasły ostatni token nie jest nawet próbowany). Świadome wylogowanie bez sieci: czyszczenie lokalne natychmiast, token do kolejki przed jakąkolwiek wysyłką.
- **Placeholder Firebase w CI: bezpieczny w działaniu** (zapis do `$RUNNER_TEMP`, `umask 077`, odmowa zapisu w repozytorium przez porównanie `pwd -P`, brak echo zawartości, artefakt zawiera tylko APK); jedyne zastrzeżenie to M1 (wzorzec klucza). Wtyczka `withGoogleServicesFile` czyta tylko nazwy pakietów i nie drukuje zawartości pliku; `googleServicesFileFor` przekazuje do Expo tylko istniejący plik, więc komunikat błędu jest zawsze nasz. Prawdziwy plik nigdzie w repo, CI ani artefaktach (sprawdzone `git ls-files` + diff workflowów).

### 🏗️ Architecture / Pattern Violations
- **R36-05 (sessionCleanup): spełnione dla nowego stanu pamięciowego.** `sessionCleanup.register(() => voiceRegistration.reset())` (`voice.ts:360`) czyści timery, generację, endpoint, status uprawnień i nasłuch wejścia (`entryCancel`); `reset()` wywoływane także przez `evaluate()` przy zmianie sesji. Persistentna kolejka odwołań jest z założenia poza cleanupem (przeżywa wylogowanie). Luki Low: N4.
- Wstrzykiwane zależności i brak singletonów w logice (store testowalny z zegarem, timerami, `random`), UI przez `useSyncExternalStore`, typy ProblemDetail/`ProblemCode` rozszerzone zamiast stringów rozsianych po kodzie. Zgodne z konwencją MOB-007/009.

### 🔧 Improvements — pozostałe obserwacje bez numeru
- i18n: pl/en/de/uk mają identyczny zestaw kluczy (sprawdzone skryptem, z normalizacją końcówek liczby mnogiej); brzmienie `appDisabled`/`tooManyLookups` jednakowe dla każdego e-maila, nie zdradza istnienia konta. `PublicTenant.mobileAppEnabled` blokuje tylko `=== false` (brak pola = przepuszcza, poprawnie wobec starszego serwera); blokada występuje przed hasłem i dla jednej organizacji (krok e-mail), i dla wielu (po wyborze, z opisem pod nazwą).
- Dostępność: wiersz organizacji z opisem ma `accessibilityLabel` „nazwa, opis”; stan kanału (`accessibilityLiveRegion="polite"`), `Notice.announcement` dla problemów i ostrzeżeń, przyciski mają `accessibilityHint` tam, gdzie dotyczy uprawnień; znacznik zielony/szary nie jest jedynym nośnikiem (tekst obok). Brak uwag.
- 429 przy `tenants-by-email`: ten sam tekst dla każdego e-maila (test z dwoma adresami), odliczanie z `Retry-After`, blokada przycisku do końca, brak przejścia dalej, brak automatycznych ponowień (test sprawdza dokładną liczbę żądań).

### ✅ Positive Observations
- Kontrakt z backendem odwzorowany co do kodu błędu; osobne klasy problemów (`appDisabled`, `roleNotAllowed`, `forbidden` dla 403 bez `code`, `pushNotConfigured` dla każdego `PUSH_*`, `telephonyNotConfigured`) z instrukcją dla agenta i bez przycisku „spróbuj ponownie” tam, gdzie to bez sensu.
- Serializacja prób + generacja + `again` dają bezpieczne zbieganie się zdarzeń (sign-in, restore, foreground, reconnect STOMP, `VOICE_ENDPOINT_CHANGED`, wylogowanie); GET jest źródłem prawdy, a numerowanie `endpointSeq` odrzuca spóźnione odpowiedzi.
- `VoiceSession.register` śledzi trwające `voice.register`, a `unregister` czeka na nie (ograniczone timeoutem), więc późny register nie odtwarza powiązania po jego usunięciu (S1 dotyczy tylko odwrotnej kolejności).
- Kolejka odwołań zaprojektowana z uwagą na rotację (następca zapisywany przed `logout`), 429/5xx nie kasują wpisu, 401/403 tak, ograniczona do 3 wpisów.
- Testy: 675 zielonych, w tym test na rzeczywistym `AgentStatusStore` (ACW), test skryptu placeholder w katalogu poza repo, test wtyczki Firebase z brakami pliku/JSON/pakietu.

### Które ustalenia przed którym etapem
- **Przed pushem / PR:** M1 (wzorzec klucza w repo publicznym).
- **Przed testem na telefonie:** S4 (decyzja właściciela, bo od niej zależy oczekiwany wynik „wracam do aplikacji po czasie”), S2 (scenariusz cofniętych uprawnień da inny wynik niż oczekiwany przez właściciela); S1 i S3 poprawić przed lub razem z tym testem, N8 obserwować w trakcie testu.
- **Może poczekać (następny ticket / drobne):** N1–N7, N9–N13.

### Summary
⭐⭐⭐⭐ (4/5) — rejestracja Voice, odrzucanie zaproszeń bez sesji, świeży token przed `unregister`, kolejka `/logout`, 429 i blokada `mobileAppEnabled` są zgodne z backendem i dobrze przetestowane, bez pętli i bez wycieku sekretów; do poprawy zostaje klucz zastępczy pasujący do wzorca Google API (M1), wyścig starego hooka wylogowania z nową sesją (S1), pomijanie uprawnień w „gotowości do rozmów” (S2, S3) oraz niejednoznaczna reguła „przy wejściu” (S4); stały błąd izolacji `AppState` w `status-screen.test.tsx` warto naprawić od razu, a nie obchodzić kolejnością (N6).

---

## Re-review: MOB-010 — 2026-12-26 (poprawki po review z 2026-12-26; niezacommitowane, `mobile/`, `.github/`, `.gitignore`)

**Werdykt: ZATWIERDZONE do testu na telefonie. Ocena: 4,5/5.** Weryfikacja: `npx jest` 42 suity / 698 testów zielone, `tsc --noEmit` czysto, `eslint src __tests__` czysto, `prettier --check` czysto; `grep -E 'AIza[0-9A-Za-z_-]{35}'` po repozytorium bez trafień. Nie otwierałem `google-services.json`, `~/secrets`, `android/`.

### Status wcześniejszych ustaleń
- **M1 — ZAMKNIĘTE.** `write-placeholder-google-services.sh:29-30` składa klucz z `API_KEY_PREFIX="AI"` + `zaPLACEHOLDER-…`; w repozytorium nie ma ciągu pasującego do wzorca, a wygenerowany plik (poza repo, `$RUNNER_TEMP`) go zawiera, więc build nadal przechodzi.
- **S1 — ZAMKNIĘTE (z drobną uwagą R3).** Trzy warstwy: (a) `runHook` daje hookowi bramkę `gate = open && noNewSession()`, zamykaną przez nowe logowanie ORAZ przez timeout hooka (`finally { open = false }`), więc hook, który „utknął”, nie dotknie już powiązania następnej sesji; (b) `deviceSessionLifecycle` sprawdza bramkę po pobraniu tokenu, przed `unregister` i przed DELETE; (c) `VoiceRegistrationStore` przy `reason === 'start'` czeka na `session.settled()` (maks. 20 s), więc nowa rejestracja zaczyna się dopiero po końcu poprzedniej sesji. Liczby spójne: najgorszy hook 3 + 5 + 5 + 3 = 16 s < `hookTimeoutMs` 17 s < 20 s oczekiwania nowej sesji; po 17 s bramka jest zamknięta, więc 20 s nie otwiera okna wyścigu. Testy: „fast sign-out and sign-in leaves the new binding alone”, „new session started while the token was fetched / during the unregister”, „closed gate skips the unregister…”, „sign-in right after sign-out waits”, „hanging end delays at most 20 s”.
- **S2 — ZAMKNIĘTE.** `isReadyForCalls` wymaga `canTakeCalls(permissions)`, a `permissions === null` liczy się jako „nie gotowe”; `evaluateEntry` czeka, aż uprawnienia zostaną odczytane dla bieżącego wejścia (`permissionsEntry === entry`), więc nie ma decyzji na podstawie danych sprzed tła. Testy: „not when the microphone or notifications were taken away”, `isReadyForCalls needs the permissions read and granted`.
- **S3 — ZAMKNIĘTE.** `acw-store.ts` liczy `target = postDispositionStatus()` PO `statusSettled` i tuż przed `change(target)`; `targetStatus` wraca z `statusAfterSave` (widok sukcesu pokazuje to, co faktycznie ustawiono).
- **S4 — ZAMKNIĘTE (R2 poniżej).** Model „wejścia”: `armEntry()` na starcie sesji (zimny start i logowanie) i w `onForeground` przy KAŻDYM powrocie; `entry++`, okno 2 min, `statusReadsAtEntry`. `evaluateEntry` zadziała dopiero, gdy dla TEGO wejścia znane są: rejestracja (`registered`), kanał (`endpointEntry`), uprawnienia (`permissionsEntry`) i świeży odczyt statusu (`readCount > statusReadsAtEntry`, czyli nie status sprzed tła). Warunki: tylko z OFFLINE, `readyForCalls()` ponownie w chwili decyzji, `!manualOffline()`, w oknie czasu; kolejne `armEntry` anuluje poprzednie nasłuchy (`cancelEntry`), `generation`/`entry` odrzucają spóźnione callbacki. `AgentStatusStore`: `choose()` (jedyna ścieżka kliknięć w zakładce Status) zapamiętuje własne OFFLINE tylko gdy serwer je przyjął (`snapshot.status === status`), `reset()` zeruje; zwykłe `change()` (ACW, auto) i OFFLINE od serwera NIE ustawiają flagi, zgodnie z decyzją właściciela. `countRead()` wołane przy każdej odpowiedzi, także przestarzałej. Testy odwzorowują decyzję (powrót po auto-OFFLINE, ręczne OFFLINE do następnego własnego wyboru, odczyt po powrocie, nowa sesja zapomina).
- **N1 — ZAMKNIĘTE.** `DEVICE_REFUSED_LIMIT = 5`: po pięciu kolejnych odmowach `NOT_ACTIVE`/`SESSION_MISMATCH` stan `blocked` z problemem `deviceRefused` (tekst w 4 językach, wpis w `PROBLEM_TEXT`), „Spróbuj ponownie” zeruje licznik; licznik zerowany po sukcesie i w `reset()`. `fail()` uproszczone.
- **N2 — ZAMKNIĘTE (z uwagą R1).** `enqueue` PRZED `clearStore` (kolejność zamieniona; test „token queued BEFORE the Keystore forgets it”), a `runRestore` nie wznawia tokenu z kolejki (`isQueuedForRevocation` → `clearStore`, `stored = null`), test „killed between the queue and the clear: next start revokes, never resumes”. Okno utraty tokenu zniknęło.
- **N5 — ZAMKNIĘTE** (`+15550100`, `\+1555`). **N6 — ZAMKNIĘTE** (zapamiętana implementacja presetu i przywrócenie przez `mockImplementation`, `describe('Calls card')` przeniesiony na koniec pliku; nie zależy już od kolejności). **N7 — ZAMKNIĘTE** (nowe testy: odnowienie tokenu bez PUT, wylogowanie w trakcie próby, `endpointSeq`, limit odmów, czekanie na poprzednią sesję). **N10 — ZAMKNIĘTE** (`**/google-services.json` w głównym `.gitignore`). **N11 — ZAMKNIĘTE** (`…-${label}-no-push` w nazwie artefaktu i kroku `label`, ostrzeżenie „NO PUSH” w podsumowaniu i w komentarzu nagłówka). **N12/N13 — zamknięte** (komentarz w `jest.setup.ts` bez nieistniejącego pliku; lock przy 429 bez `Retry-After` zweryfikowany w teście `sign-in-flow`). **N4/N9 — odroczone przez koordynatora, TODO(MOB-011) / TODO(MOB-011 / MOB-024) są w `twilio-voice-client.ts:31` i `call-permissions.ts:12`.** **N8 — do obserwacji na telefonie** (pozostaje bez zmian).

### 🐛 Critical / High
_None identified._

### Must przed testem na telefonie
_None identified._

### Nowe ustalenia (wszystkie Low)
- **R1 — `session-manager.ts` `runRestore` (L263-277) — wyścig drainu z kontrolą „czy token jest w kolejce”.** `void this.drainRevocations()` startuje PRZED `store.load()` i `isQueuedForRevocation(stored)`. Drain może w tym czasie zrobić `refresh` tokenu T (rotacja do T') i `replace(T, T')`; jeśli zrobi to przed `contains(T)` (wolny Keystore, szybka sieć), restore uzna T za „niekolejkowany”, wznowi sesję rotowanym tokenem (okno BE-406 60 s zwróci tego samego następcę) i za chwilę drain ją odwoła (`logout`), więc agent zobaczy „sesja wygasła” zamiast ekranu logowania. Rzadkie (normalnie `contains` wygrywa o rząd wielkości), ale tanie do wykluczenia. **Fix:** wywołać `drainRevocations()` dopiero PO sprawdzeniu `isQueuedForRevocation(stored)` (albo sprawdzić kolejkę przed startem drainu).
- **R2 — `agent-status-store.ts` `offlineChosen` — flaga nie wygasa, gdy status zmieni się inaczej niż własnym wyborem w aplikacji.** Scenariusz: agent wybiera OFFLINE w aplikacji, potem ktoś/coś (web, supervisor, zdarzenie `AGENT_STATUS_CHANGED`) ustawia AVAILABLE, aplikacja idzie w tło i serwer daje auto-OFFLINE; po powrocie flaga nadal tłumi AVAILABLE, choć to OFFLINE od serwera (decyzja właściciela mówi, że nie powinno tłumić). **Fix:** zerować `offlineChosen`, gdy obserwowany status (odczyt lub zdarzenie) jest inny niż OFFLINE. Dodać test.
- **R3 — `voice-registration-store.ts` `previousSessionSettled` — do 20 s „Przygotowuję telefon…” po szybkim wyloguj → zaloguj na słabej sieci.** To świadomy koszt S1 i mieści się w oknie wejścia (2 min), ale okno wejścia jest liczone od `armEntry` (start sesji), więc 20 s już z niego zjada; przy dwóch kolejnych opóźnieniach (token, GET) AVAILABLE może się nie ustawić. Nic do zmiany teraz; do sprawdzenia na telefonie przy szybkim przełączaniu kont. Dodatkowo `VoiceSession.unregisterWith/BestEffort` czekają na `registerSettled` PO sprawdzeniu bramki; po S1(c) nowa rejestracja i tak nie startuje wcześniej niż po `settled`, więc luka jest zamknięta w praktyce.
- **R4 — informacja do testu na telefonie.** Każdy powrót na pierwszy plan (także po zamknięciu systemowego okna uprawnień przy „Odbieraj na tym urządzeniu”, wyborze godziny itp.) uzbraja wejście i robi PUT urządzenia; z OFFLINE (np. po auto-OFFLINE) skutkuje to AVAILABLE zgodnie z decyzją. Jeśli agent chce zostać Offline po powrocie, musi wybrać Offline ręcznie w aplikacji (OFFLINE ustawiony na webie nie liczy się jako ręczny w aplikacji). Warto to napisać w README/TASKS przy MOB-010, żeby test nie uznał tego za błąd.

### ⚠️ Security Concerns
_None identified._ Brak nowych logów ani trwałych kopii tokenów; kolejka odwołań nadal tylko w SecureStore; placeholder nie ma wzorca klucza Google; `.gitignore` chroni prawdziwy plik w każdym katalogu; artefakt release z `-no-push` i ostrzeżeniem.

### ✅ Positive Observations
- Poprawki S1/S4 są zrobione warstwowo i z testami na każdej warstwie (bramka hooka, timeout, czekanie nowej sesji), a liczby timeoutów zostały uzgodnione i opisane w komentarzach.
- Model „wejścia” w S4 jest odporny na typowe pułapki: nie ufa statusowi sprzed tła (`readCount`), czeka na uprawnienia i kanał dla TEGO wejścia, ponownie sprawdza gotowość w chwili decyzji i nie dubluje nasłuchów.
- Kolejność enqueue → clear z zabezpieczeniem po stronie restore zamyka okno utraty tokenu bez ryzyka wznowienia wylogowanej sesji.

### Summary
⭐⭐⭐⭐½ (4,5/5) — wszystkie ustalenia M1, S1–S4, N1, N2, N5–N7, N10–N13 zamknięte poprawnie i z testami (698 zielonych, lint/typecheck/format czyste), bez regresji i bez blokerów; zostają cztery drobne uwagi Low (R1 kolejność drainu w `runRestore`, R2 wygasanie flagi ręcznego OFFLINE, R3/R4 obserwacje do testu). Werdykt: można przejść do testu na telefonie; R1 i R2 warto poprawić przy okazji, niczego nie trzeba przed testem.

---

## Re-review 2: MOB-010 — 2026-12-27 (poprawki F1 i F2 po teście na S24; `voice-registration-store.ts` + testy + README)

**Werdykt: ZATWIERDZONE, bez must-fix. Ocena: 4,5/5.** Weryfikacja: testy `features/voice` i `app` zielone, `tsc` i `eslint` czyste; przeczytany cały diff store.

### F1 — spójność PUT urządzenia (debounce)
- **Czy debounce może zablokować potrzebną rejestrację: NIE.** Tłumi wyłącznie gałąź `onForeground` (`!byOwnDialog && !devicePutPending && !recentPut`). Pozostałe drogi do PUT omijają `onForeground`: 403 `NOT_ACTIVE`/`SESSION_MISMATCH` (`issueToken` → `registerDeviceOnServer`), 409 `NO_ACTIVE_DEVICE` (`register('noDevice')`), nowa sesja (`reset()` zeruje `lastDevicePutAt`, `devicePutPending`, `backgroundForPermissions`), `retry`/`manual`. `VOICE_ENDPOINT_CHANGED` i tak nie robi PUT (tylko GET), a po nieudanym odnowieniu tokenu `retry`/`renew` z założenia pomijają PUT. W oknie 30 s powrót nadal czyta kanał, ponawia `retrying` i odnawia token bliski końca.
- `lastDevicePutAt` ustawiane tylko po PUT przyjętym (L578), także po ponownej rejestracji z `issueToken`. `devicePutPending` czyszczone w `finally` i w `reset()`; jedyna ścieżka „utknięcia” (wyjątek przed `registerDeviceOnServer` inny niż `Stop`) nie jest realna (`installationId.get` łapie błędy, `previousSessionSettled` nie odrzuca), a i tak każda kolejna próba nadpisuje flagę.
- Powrót z własnego okna uprawnień: flaga ustawiana przy przejściu w tło, gdy trwa prośba (`permissionRequests > 0`), zużywana w `onForeground`, przepisywana przy kolejnym tle, więc nie „zalega”. Skutek uboczny (akceptowalny): faktyczne opuszczenie aplikacji podczas systemowego okna też zostanie potraktowane jak własne okno (bez PUT, z odczytem kanału i uzbrojeniem wejścia).

### F2 — AVAILABLE po „Odbieraj na tym urządzeniu”
- **Czy może ustawić AVAILABLE tam, gdzie nie wolno: NIE.** Ścieżka przechodzi przez ten sam `evaluateEntry`/`decide`: tylko ze statusu OFFLINE, `readyForCalls()` sprawdzane ponownie w chwili decyzji (MOBILE + registered + uprawnienia), `!manualOffline()`, w oknie czasu. Ręczne OFFLINE, BREAK, AFTER_CONTACT, BUSY zostają bez zmian (testy „after a hand-picked OFFLINE, or from BREAK”). Odmowa przełączenia (409 `CALL_IN_PROGRESS`, 503, `NO_ACTIVE_DEVICE`) nie daje stanu `MOBILE`, więc `isReadyForCalls` jest fałszywe (test „a refused take-over sets nothing”); rozmowa w toku to status BUSY, który i tak nie jest ruszany. Odmowa uprawnień kończy się przed `armEntry`.
- `evaluateEntry` nie decyduje podczas `switching !== null`, a `endpointEntry` ustawia dopiero odpowiedź PUT/GET po przełączeniu, więc odczyt kanału z reconnectu („still says WEB”) nie zużywa wejścia (test „a channel read during the take-over does not spend its entry”). `armEntry` anuluje poprzednie nasłuchy i zwiększa `entry`, więc spóźnione `decide` poprzedniego wejścia są odrzucane.

### Uwagi (Low, bez wpływu na test)
- **L1:** `armEntry({ statusReadAgain: false })` ufa bieżącemu statusowi w pamięci (`statusReadsAtEntry = -1`). Jeśli powrót z tła i klik „Odbieraj” nastąpią, zanim wróci odczyt statusu po powrocie, decyzja zapadnie na starej wartości (np. OFFLINE sprzed zmiany z weba). Okno bardzo wąskie, skutek: ewentualne AVAILABLE z nieaktualnego OFFLINE; ewentualnie wymusić `statusReadAgain` gdy `status.loading`/ostatni odczyt jest starszy niż powrót.
- **L2:** po ręcznym OFFLINE jawne „Odbieraj na tym urządzeniu” nie ustawia AVAILABLE (zgodnie z decyzją „tylko z nie-ręcznego OFFLINE”); warto to jedną linijką opisać w README, bo agent może oczekiwać, że świadome przejęcie kanału go „włącza”.
- R1 (kolejność drainu w `runRestore`) i R2 (wygasanie `offlineChosen`) z poprzedniego re-review nie były w zakresie tej poprawki i zostają otwarte (Low).

### Summary
⭐⭐⭐⭐½ (4,5/5) — F1 i F2 są wąskie, dobrze ograniczone i przetestowane (debounce tłumi tylko powrót na pierwszy plan, a każda droga rejestracji z powodu błędu lub nowej sesji go omija; AVAILABLE po przejęciu przechodzi przez te same bramki co wejście). Brak must-fix.

---

## Review: MOB-029 — sygnał obecności (heartbeat) przy powrocie na pierwszy plan — 2026-12-28

Zakres: `mobile/src/features/voice/presence-heartbeat.ts` (nowy), `voice-registration-store.ts`, `voice.ts`, `device-api.ts` + testy. Jest `presence-heartbeat` + `voice-registration-store`: 98 zielonych; `npm run lint` i `typecheck` czyste.

**Werdykt: ZATWIERDZONE z poprawkami, bez must-fix. Ocena: 4/5.**

### 🐛 Bugs / Critical Issues
_None identified._ Kształt błędu zgodny z backendem (`GlobalExceptionHandler` → 403 + `code` = `MOBILE_DEVICE_NOT_ACTIVE`, parsowanie przez `hasProblemCode`). Generacja, single-flight i czyszczenie przy zmianie sesji/stopie są poprawne; opóźnione odpowiedzi po wylogowaniu są odrzucane.

### ⚠️ Security Concerns
- Brak logowania, brak tokenów i `installationId` w logach; test pilnuje spy na `console.*`. OK.

### 🏗️ Architecture / Pattern Violations
- **S1 (SHOULD-FIX) `voice-registration-store.ts:616` + `heartbeatRefused` (≈L480)** — licznik N1 (`deviceRefusals`) zeruje się przy każdej udanej rejestracji, a po `heartbeatRefused` kolejna próba (`retry`) kończy się sukcesem (PUT + token), więc licznik nigdy nie dojdzie do `DEVICE_REFUSED_LIMIT=5`. Jeśli serwer stale odpowiada heartbeatowi 403 `NOT_ACTIVE` mimo świeżego PUT, powstaje nieskończony cykl (heartbeat 403 → PUT → heartbeat 403 → backoff → PUT + token Voice), tempo ograniczone tylko powrotami i timerem 5 min. Nie jest to ciasna pętla, ale zapowiedziany stop N1 nie działa dla tej ścieżki. Fix: osobny licznik odmów heartbeatu zerowany dopiero po przyjętym heartbeacie (nie po PUT), albo nie zerować `deviceRefusals` w ścieżce `retry` wywołanej przez `heartbeatRefused`; dodać test „5 kolejnych odmów → `deviceRefused`”.
- **S2 (SHOULD-FIX) `voice-registration-store.ts` `onForeground` (L524–541) + `heartbeatRefused`** — po podwójnej odmowie PUT jest świeży (`lastDevicePutAt`), `retryTimer` jest anulowany w tle, więc powrót w ciągu 30 s (debounce F1) nie rejestruje urządzenia, a rejestracja jest nadal `registered` (nie `retrying`) → `deviceRegistered=false`, brak timera i brak heartbeatu do czasu kolejnego powrotu po 30 s. Test „after a refusal the returns send no heartbeat…” opisuje to wprost jako zamierzone. Skutek jest ograniczony (następny powrót > 30 s lub timer ponownej próby na pierwszym planie), ale agent w tym oknie nie odświeża obecności. Fix: w `heartbeatRefused` wyzerować `lastDevicePutAt = null`, żeby debounce F1 nie tłumił rejestracji po odmowie.

### 🔧 Improvements & Suggestions
- **N1 (NIT) `presence-heartbeat.ts:onAppState` (≈L109)** — heartbeat traktuje `inactive` jak nie-aktywny (anuluje timer, a powrót do `active` wysyła kolejny), a store uznaje `inactive` za pierwszy plan (`state !== 'background'`). Na Androidzie `inactive` praktycznie nie występuje, więc to kosmetyka; ujednolić albo skomentować. Okna uprawnień (własne dialogi) też generują powroty i po heartbeacie każdy — serwer tłumi zapis do 60 s, więc tylko koszt żądania.
- **N2 (NIT) `presence-heartbeat.ts:beat` catch (≈L146)** — `catch {}` połyka także nieoczekiwane wyjątki (np. z `registerDeviceAgain`, mimo kontraktu „never rejects”). Komentarz mówi tylko o `installationId`; rozszerzyć albo zawęzić try wokół `installationId.get()`.
- **N3 (NIT) `presence-heartbeat.ts:schedule`** — `lastSentAt` jest ustawiane przy każdej próbie (także nieudanej), więc nieudany heartbeat po powrocie (np. brak sieci) opóźnia tick o ≥60 s wg `MIN_GAP`; przy interwale 5 min bez znaczenia. OK.
- **N4 (NIT) test `presence-heartbeat.test.ts` `flush()`** — 15 × realny `setTimeout(0)`: deterministyczne, ale zależne od liczby mikrotasków; stabilniejsze byłoby czekanie na warunek (`waitFor`/licznik wywołań serwera). Brak flaky w kilku przebiegach.
- **N5 (brakujące testy)** — brak testu: 403 z innym kodem (np. `MOBILE_APP_DISABLED`/`SESSION_MISMATCH`) nie wywołuje `registerDeviceAgain` (obecnie tylko niejawnie przez `isNotActive`); tick timera przy `isDeviceRegistered()=false` nic nie wysyła; heartbeat w locie przy zmianie użytkownika A→B (nie A→wylogowany).
- **Timer 5 min vs limit ciszy 15 min / throttle 60 s** — sensowny: 3 okresy zapasu do minimalnego limitu, ≥5× throttle serwera (każdy tick realnie zapisuje `last_seen_at`). Koszt: 1 żądanie/5 min tylko z aplikacją na pierwszym planie, brak budzenia w tle. W tle (ekran zablokowany, Android zatrzymuje JS) obecność odświeża dopiero powrót — to zamierzone w BE-358/ticketie (domyślny limit 8 h); minimalny limit 15 min dotyczy tenantów, którzy świadomie go skrócili.
- **Zakres** — minimalny; `putDevice`/`devicePut` w store to małe, uzasadnione dołożenie (dołączenie do PUT w locie), `registerDeviceAgain` poprawnie wyzerowuje `deviceRegistered`, a `refreshEndpoint` po nowej rejestracji pokazuje stan serwera.

### ✅ Positive Observations
- Wstrzyknięte porty (`HeartbeatDevicePort`, `AppStateSource`, zegar i timery), więc testy nie używają fałszywych timerów Jest, a `stop()` w `afterEach` oraz asercja „nic nie zalogowano” sprzątają i pilnują prywatności.
- Dołączanie do PUT w locie (`devicePut`) zamyka wyścig z własnym PUT store'a przy powrocie; wynik joinu sprawdza generację i `deviceRegistered`.
- Dokładnie jedna ponowna próba, brak ponowień przy sieci/5xx/429, odmowa druga trafia na ścieżkę błędu MOB-010 (backoff) zamiast własnej pętli; inne 403 zostają obserwatorowi sesji (wylogowanie) — brak podwójnej obsługi.
- Domyślny timeout HTTP 15 s chroni single-flight przed zawieszeniem na martwym żądaniu.

### Summary
⭐⭐⭐⭐ (4/5) — poprawna, wąska i dobrze przetestowana implementacja z bezpiecznym 403 bez pętli; do poprawy dwie słabsze strony ścieżki odmowy (N1 nie zadziała dla odmów heartbeatu, okno 30 s bez rejestracji) i kilka brakujących testów brzegowych.

### Re-review: MOB-029 — poprawki S1/S2 i NIT — 2026-12-28

**Werdykt: ZATWIERDZONE, bez must-fix. Ocena: 4,5/5.** Testy `presence-heartbeat` + `voice-registration-store`: 105 zielonych; lint i typecheck czyste.

- **S1 zamknięte.** Stop jest osiągalny: `heartbeatRefusals` zeruje tylko `heartbeatAccepted()` (204), `retry()` i `reset()`; udany PUT/token go nie zeruje (`voice-registration-store.ts` ok. L255, L494–506), więc po 5 kolejnych podwójnych odmowach `stopRefused()` daje `blocked/deviceRefused`, a `isDeviceRegistered()` zwraca false, więc heartbeaty ustają. `retry()` z `deviceRefused` wraca czysto: liczniki 0, `register('manual')` → PUT + token → `registered` (guard nie odpala).
- **Guard w `attempt()` bez wyścigu:** `stopRefused` jest idempotentne, a brak `await` między sprawdzeniem a `set`. Odmowa nr 5 w trakcie trwającej próby: stop ustawia `blocked`, a jej sukces go ponawia zamiast nadpisać `registered`. Stale `beat` po `retry()` doliczy co najwyżej 1 do wyzerowanego licznika.
- **S2 zamknięte:** `lastDevicePutAt = null` w `heartbeatRefused` — powrót w oknie 30 s rejestruje od razu; ograniczone licznikiem do 5.
- **NIT-y zamknięte:** `isForeground` spójne ze store, try zawężony do `installationId.get()`, `.catch(() => false)` na porcie, nowe testy brzegowe.

Pozostałe (nic nie blokuje):
- **NIT `voice-registration-store.ts` `stopRefused` (ok. L511):** anuluje tylko `retryTimer`, nie `renewTimer`. Zaplanowane odnowienie tokenu odpali jeszcze `register('renew')` (PUT + token + Voice), po czym guard znów ustawi stop. To samo zachowanie ma istniejąca ścieżka `fail()` → `blocked`, więc spójne, ale w stanie „stopped” telefon przez jakiś czas dalej odświeża `last_seen_at` i rejestruje Voice. Rozważyć `cancelTimers()` zamiast `cancelRetry()` w `stopRefused` (i ewentualnie w `fail`).
- **NIT:** zero-cost, ale `heartbeatRefused` nadal wywołuje `fail()` (które liczy też `deviceRefusals`); oba liczniki są niezależne i zgodne, więc bez skutku — warto jednym zdaniem w komentarzu.

### Summary
⭐⭐⭐⭐½ (4,5/5) — stop N1 dla odmów heartbeatu jest osiągalny, odwracalny przez „try again” i odporny na wyścig z trwającą próbą; zostaje drobna uwaga z niecancelowanym `renewTimer` po stopie.

---

## Review: FE-210 — błędy transferu w softphone (`softphone.service.ts`, `transfer-error-message.ts`, `call-lifecycle.service.ts`, `error-handler.interceptor.ts`, i18n; branch fix/softphone-transfer-errors, niezacommitowane, baza develop a40e8bb0) — 2026-12-28

Weryfikacja: `ng test` dla 4 specow zmienionego kodu — 105 zielonych; `npm run lint` 0 błędów (10 istniejących ostrzeżeń); `format:check` czysty. (`npx vitest run` nie działa w tym projekcie — testy idą przez `ng test`.)

**Werdykt: ZATWIERDZONE z poprawkami, bez must-fix. Ocena: 4/5.**

### 🐛 Bugs / Critical Issues
- **S1 (SHOULD-FIX) `transfer-error-message.ts:36-45`** — najczęstsza odmowa dla numeru to 422: `TransferCallRequest.phoneNumber` ma `@Pattern` E.164, a UI przepuszcza każdy ciąg od 3 znaków (`softphone.component.ts:95-97`), np. `XXXXXXXXX` albo `+48 XXX XXX XXX`. `GlobalExceptionHandler` zwraca wtedy `detail` = „Żądanie zawiera nieprawidłowe lub brakujące pola” i `errors.phoneNumber`. Agent nie dowiaduje się, że chodzi o format, a w en/de/uk widzi polski tekst. Fix: `if (error.status === 422 && targetType === 'PHONE' && body.errors?.phoneNumber) return { severity: 'warning', key: KEY + 'invalidPhone' }` (4 języki) + test.
- **S2 (SHOULD-FIX) `transfer-error-message.ts:20-24`** — 404 to nie tylko „cel niedostępny”: `TelephonyException` (brak sesji, zły stan, błąd Twilio) i `EntityNotFoundException` (brak kontaktu) też dają 404. Po rozłączeniu klienta agent usłyszy „Sprawdź numer” albo „Wybierz innego agenta”. Kopia dla kolejki to uwzględnia; dodać „albo połączenie już się zakończyło” do `agentUnavailable` i `phoneFailed`.

### ⚠️ Security Concerns
_Brak._ UUID usuwane z `detail`, 404/5xx nie pokazują tekstu serwera.

### 🏗️ Architecture / Pattern Violations
_Brak._ Wzorzec `Subject` + `takeUntilDestroyed` jak `answerRefused$`; `SKIP_ERROR_TOAST` + jeden toast lokalny. Tłumaczenie kodów w interceptorze dotyka dziś tylko odbioru (jeden toast: `answerRefused$` pokazuje własny tylko przy 404).

### 🔧 Improvements & Suggestions
- **S3 (SHOULD-FIX) `softphone.service.spec.ts`** — refaktor obu metod ATTENDED nie ma żadnego testu (w repo brak speców na `AttendedTransfer`/`secondLegCallId`/`cancelTransfer`). Dodać: sukces zapamiętuje `secondLegCallId` i zostaje w `TRANSFERRING`; odmowa wraca do `ACTIVE`; body dla AGENT i PHONE. Dla strażnika: odpowiedź błędu po zmianie `contactId` nie rusza nowej sesji.
- **N1 (NIT) `softphone.service.ts:860-861`** — `secondLegCallId = null` wykonuje się przed strażnikiem, więc spóźniony błąd może skasować nogę nowszej konsultacji. Przenieść do gałęzi strażnika. Strażnik po `contactId` + `TRANSFERRING` nie odróżnia też: transfer → Anuluj → drugi transfer → błąd pierwszego (przywraca `ACTIVE` w trakcie drugiego); licznik prób zamknąłby oba przypadki.
- **N2 (NIT, istniejące) `softphone.service.ts:824-835`** — ścieżka sukcesu blind nie sprawdza `contactId`; spóźnione 200 po rozłączeniu i nowym dzwonku ustawi nowej sesji `ENDED`. Ten sam strażnik co w `failTransfer`.
- **N3 (NIT) `transfer-error-message.ts:44-47`** — `detail` 409 jest po polsku także w en/de/uk i bywa techniczny („aktualny status: WRAPPING”). Zgodne z kryterium ticketu; docelowo kody w backendzie.

### Follow-upy (połykane błędy poza zakresem)
1. **Wysoki:** `completeAttendedTransfer` (L735-749) — po błędzie bridge sesja i tak przechodzi w `ENDED`; globalny toast jest, ale klient zostaje bez obsługi w UI.
2. **Średni:** `cancelTransfer` (L752-764) — błąd hangupu drugiej nogi niewidoczny; dodatkowo Anuluj przed odpowiedzią transferu (`secondLegCallId` jeszcze null) zostawia dzwoniącą nogę, a spóźniony sukces zapisuje jej id do sesji `ACTIVE`.
3. **Średni:** `hangupCall` (L494-501) — tylko `console.error` (`SKIP_ERROR_TOAST`), klient może zostać na linii.
4. **Niski:** `rejectCall`, odświeżanie tokenu (tu globalny toast istnieje, więc nie jest w pełni ciche), `toggleHold`/`toggleMute` (cofają stan bez komunikatu).

### ✅ Positive Observations
- Pięć kopii żądania zastąpione dwoma helperami; ścieżka sukcesu bez zmian.
- Strażnik nie wskrzesza rozłączonej rozmowy (z testem); kopia dla sieci/5xx każe sprawdzić, czy klient jest na linii.
- Komplet kluczy w 4 językach z testem parytetu; polska kopia jasna i mówi, co zrobić.

### Summary
⭐⭐⭐⭐ (4/5) — właściwa i oszczędna naprawa; przed merge warto domknąć komunikat 422 dla numeru, kopię 404 i testy ATTENDED.

### Re-review: FE-210 — poprawki S1–S3 i NIT — 2026-12-28

**Werdykt: ZATWIERDZONE, bez must-fix i should-fix. Ocena: 4,5/5.** Weryfikacja: `ng test` dla 7 plików spec — 133 zielone; lint 0 błędów (10 istniejących ostrzeżeń); `format:check` czysty. Pełnego zestawu nie uruchamiałem.

- **S1 zamknięte:** `E164` w `softphone.component.ts` jest identyczny z `@Pattern` w `TransferCallRequest`; 422 + PHONE + `errors.phoneNumber` → `invalidPhone` w 4 językach; spec przycisku i `aria-invalid`.
- **S2 i S3 zamknięte:** kopia 404 mówi o zakończonym połączeniu; testy ATTENDED dla AGENT i PHONE.
- **NIT-y zamknięte:** licznik `transferAttempt`, `secondLegCallId = null` po strażniku, strażnik sukcesu blind przy odpowiedzi i w timerze 1,5 s. Ścieżka sukcesu bez regresji.

Pozostałe (nic nie blokuje):
- **NIT `softphone.service.ts` `blindTransfer` (ok. L829-831):** strażnik po numerze próby pomija też spóźniony *sukces* blind po sekwencji „Anuluj → drugi transfer”, choć serwer już przełączył klienta; UI może wrócić do `ACTIVE` po odmowie drugiej próby. Dla sukcesu blind wystarczyłby strażnik po `contactId`. Okno bardzo wąskie.
- **Follow-up (poza zakresem, bez zmian):** Anuluj, potem spóźniony sukces ATTENDED zapisuje `secondLegCallId` do sesji `ACTIVE` (Anuluj nie podbija licznika); noga konsultacyjna zostaje.

## Review: FE-218 powód przerwy po nieodebranym połączeniu (switcher, user-list, AgentStatusService) — 2026-12-29

**Ocena: 4/5. Bez must-fix.** Zweryfikowane: 3 pliki spec (37 testów) zielone, lint 0 błędów (10 istniejących ostrzeżeń), `format:check` czysty. Pełnego zestawu i przeglądarki nie uruchamiałem.

### SHOULD-FIX
- **S1 `user-list.component.ts:234-266`** — brak refetch po (re)connect. Zdarzenia z okna łączenia i z przerw krótszych niż polling giną, a po tej zmianie polling staje przy działającym WS (wcześniej lista sama odświeżała się co 30 s). Fix: `const off = this.ws.onConnect(() => <cichy getUsers bez skeletonu, jak w pollingu>)`, `destroyRef.onDestroy(off)`; `onConnect` pokrywa też pierwsze połączenie. Dodać `onConnect` do mocków w spec.
- **S2 `agent-status-switcher.component.scss:31-37`** — powód dokłada do 11rem + gap do navbara w elemencie `flex-shrink: 0` (FE-134 miał już overflow ok. 945px). Niezmierzone w przeglądarce. Sprawdzić 1366/1024/900/768px w de i uk; poniżej progu `bp.down(lg)` ograniczyć do ok. 7rem albo przenieść pod pigułkę/do menu (tekst musi zostać dostępny dla czytnika).

### NIT
- `public/i18n/en.json` `UNREACHABLE`: "Phone unreachable for a call" -> "Phone was unreachable for the call".
- `user-list.status-reason.spec.ts`: brak przypadku `connectionState !== 'DISCONNECTED'` (nie wołać `connect`).
- `agent-status.service.reason.spec.ts`: brak testu, że spóźniona (starsza `statusSince`) odpowiedź `/users/me` nie nadpisuje powodu.
- Switcher: przy serwerowym BREAK czytnik słyszy sam powód, bez informacji o zmianie statusu (akceptowalne).

### Zweryfikowane jako poprawne
- Czyszczenie powodu: zdarzenie bez pola, własna zmiana, `stopStatus`, strażnik starej odpowiedzi stoi przed ustawieniem powodu. `reason` (presence) i `statusReason` nie są mieszane.
- Connect/disconnect w user-list: router niszczy stary komponent przed aktywacją nowego, więc dashboard -> users -> dashboard nie dubluje klienta ani nie kasuje tematu nowego widoku. WS nie ma ref countingu, ale widoki są rozłączne.

### Follow-upy
1. **Wysoki, błąd istniejący, potwierdzony w kodzie:** `app.routes.ts` `canActivate: [authGuard, roleGuard]` — Angular uruchamia oba równolegle; `roleGuard` czyta `currentRole() === null` przed końcem silent refresh i po `authGuard === true` zwraca `/forbidden`. Fix: jeden guard sekwencyjny (refresh, potem rola) + test z opóźnionym refresh.
2. Średni: powód w tabeli dashboardu supervisora (pole w `SUPERVISOR_METRICS`, BE + FE).
3. BE-443: jeśli ustawi `REJECTED` dla agenta web, tekst "na telefonie" będzie mylący; rozstrzygnąć w tym tickecie.

### Re-review: FE-218 (poprawki S1, S2 i NIT) — 2026-12-29

**4,5/5. Bez must-fix i should-fix.** 4 pliki spec (51 testów) zielone, lint 0 błędów (10 ostrzeżeń), `format:check` czysty. Pomiarów szerokości nie powtarzałem.

- S1, S2 i NIT zamknięte. `switchMap` poprawnie anuluje trwający poll przy reconnect; cleanup (`onConnect` off, `takeUntilDestroyed`) poprawny.
- NIT `user-list.component.ts:295-309`: odpowiedź refetch nadpisuje całą listę, więc zdarzenie WS, które przyszło w trakcie requestu (po odczycie z bazy), może zostać cofnięte do następnego zdarzenia lub reconnect. Okno ok. jednego RTT. Opcjonalny fix: zbierać zdarzenia w trakcie requestu i nałożyć je na odpowiedź.
- NIT (istniejące dla pollingu) `user-list.component.ts:295-309` vs `loadUsers` (`:345`): dwa niezależne strumienie; spóźniony cichy refetch ze starą stroną/filtrem może nadpisać nowszy wynik.


## Review: FE-219 — ustawienia aplikacji mobilnej (mobile-app-settings) — 2026-12-29

**Ocena: 4/5.** Brak MUST-FIX. Kontrakt z backendem zgodny (`GET /tenants/{id}/config` zwraca `TenantResponse` z `mobileAppEnabled` i trzema wartościami; nazwy pól PATCH i zakresy 10-60 / 15-1440 / 0-600 jak w DTO). Trasa ADMIN-only. Weryfikacja: 2 spec (29 testów) zielone, lint 0 błędów (ostrzeżenia poza nowym kodem), `format:check` czysty; `auth.interceptor.refresh-failure.spec.ts` 3x po 10/10.

### Bugs / Critical Issues
- **SHOULD-FIX** `tenant-edit-modal.component.html:282-290` — stopkowe „Zapisz” zamyka modal, porzuca niezapisaną wartość mobilną i pokazuje toast sukcesu tenanta; żądanie w locie jest też przerywane (`takeUntilDestroyed`). Fix: `hasUnsavedChanges()` w dziecku + `viewChild` w modalu, potwierdzenie (`ConfirmDialogComponent`) przed zapisem stopki. Odrzucenie przez „Anuluj” jest akceptowalne.
- **SHOULD-FIX** `mobile-app-settings.component.ts:128` — trzy wiersze można zapisywać równocześnie, a `Tenant` nie ma `@Version` ani `@DynamicUpdate` (UPDATE całego wiersza), więc dwa nakładające się PATCH mogą cofnąć wartość (wniosek z kodu, nie odtworzony). Fix: blokować wszystkie przyciski, gdy którykolwiek wiersz się zapisuje; osobno `@DynamicUpdate`/`@Version` w backendzie.

### Security Concerns
_None identified._ Tenant z JWT, backend weryfikuje (`assertSameTenantUnlessSuperAdmin`).

### Architecture / Pattern Violations
_None identified._

### Improvements & Suggestions
- **SHOULD-FIX** `mobile-app-settings.component.html:46` — `[disabled]` na przycisku z fokusem (w trakcie i po zapisie) gubi fokus klawiatury. Fix: `aria-disabled` (guard w `save()` już jest) albo przeniesienie fokusu na input.
- **SHOULD-FIX** testy — brak speca `MobileAppPageComponent` (tenantId z JWT, komunikat o wyłączonej aplikacji), brak przypadków: wpisanie w trakcie zapisu, podwójny submit, sekcja w modalu (walidacja i submit głównego formularza bez zmian).
- **NIT** `mobile-app-settings.component.ts:143` — 422 dla starej wartości przypina się do nowo wpisanej; ustawiać błąd tylko gdy `control.value === value`.
- **NIT** `mobile-app-settings.component.html:3` — na stronie ADMIN brak `h1` (inne strony ustawień go mają).
- **NIT** `mobile-app-settings.component.html:47` — stały `aria-label` ukrywa przed czytnikiem stan „Zapisywanie”.
- **NIT** tekst 422 z serwera jest po polsku z nazwą pola (zgodny z AC, praktycznie nieosiągalny dzięki walidacji klienta).
- **NIT** pozycja sidenav widoczna przy wyłączonej aplikacji (strona pokazuje komunikat) — potwierdzić z właścicielem.

### Positive Observations
- Osobne formularze i endpointy; po zapisie odświeżany tylko własny wiersz, niezapisane pola przeżywają.
- `SKIP_ERROR_TOAST` + błąd przy polu; sekcja poza formularzem modala nie wpływa na jego walidację.
- Komplet 27 kluczy w 4 językach z testem parytetu.

### Summary
4/5 — solidnie; przed merge warto domknąć porzucanie wartości przez stopkę modala i równoległe zapisy.

### Re-review: FE-219 — poprawki S1–S4 i NIT — 2026-12-29

**Werdykt: ZATWIERDZONE, bez must-fix i should-fix. Ocena: 4,5/5.** Weryfikacja: 4 pliki spec (tenants + mobile-app-page) — 43 zielone; lint 0 błędów (10 ostrzeżeń); `format:check` czysty. Pełnego zestawu nie uruchamiałem.

- Potwierdzenie przed zapisem stopki działa i łączy się poprawnie z potwierdzeniem wyłączenia agentów AI.
- Enter i podwójne kliknięcie przy `aria-disabled` zatrzymuje guard w `save()` (`busy()` ustawiane synchronicznie).
- Escape: przy otwartym potwierdzeniu trafia do niego, potem działa jak dotąd.

Pozostałe (nie blokują):
- **NIT `tenant-edit-modal.component.ts:223`** — potwierdzenie przy zapisie mobilnym w locie: PATCH tenanta nakłada się z mobilnym, żądanie jest przerywane przy zamknięciu, a serwer mógł już zapisać wartość, choć komunikat mówi o odrzuceniu. Okno bardzo wąskie (backend: BE-465).
- **NIT `tenant-edit-modal.mobile.spec.ts`** — brak testu Escape przy otwartym potwierdzeniu.


## Review: FE-222 — twarde przeładowanie przenosi na /forbidden (`role.guard.ts`, `auth.guard.ts`, `restore-session.ts`, `session-restore.guards.spec.ts`; branch fix/fe222-reload-forbidden, niezacommitowane, baza develop f65ecca3) — 2026-12-30

**Ocena: 4/5.** Brak MUST-FIX. Poprawka usuwa wyścig i nie zmienia zachowania dla użytkownika bez roli ani przy błędach refresha. Do domknięcia jeden niestabilny test.

### MUST-FIX
_Brak._

### SHOULD-FIX
- **`frontend/src/app/core/guards/session-restore.guards.spec.ts:30` (i `:65`) — test niestabilny pod obciążeniem.** `vi.waitFor` czeka do 10 s, ale limit testu to domyślne 5 s. Pierwszy przypadek reload płaci za pierwszy lazy import tras. W 1 z 6 przebiegów `src/app/core/**` (równolegle działał build Mavena) padł z `Test timed out in 5000ms` ("a reload keeps the AGENT on /agent/desktop"); w jeszcze jednym, wcześniejszym przebiegu był też 1 błąd, którego nazwy nie zapisałem. Fix: `describe('route guards during session restore (FE-222)', { timeout: 20_000 }, () => {`.

### NIT
- **`session-restore.guards.spec.ts:97` — brak przypadku przejściowego (0/503).** To tu najłatwiej o regresję "krótka awaria wylogowuje". Sprawdziłem sondą na kopii (przeszło): 3 próby, `/auth/login`, `refresh_token` zostaje, `notifications.warning` niewywołane, jeden `NavigationEnd`. Warto dodać jako test; przy okazji w przypadku 401/403 asertować jeden `NavigationEnd`.
- **`restore-session.ts:19-22` (istniejące wcześniej):** przy awarii backendu strażnik trzyma pusty ekran przez 3 próby z backoffem (do ok. 35 s przy timeoutach), potem pokazuje logowanie bez komunikatu i bez `returnUrl`. Poza zakresem.

### Follow-up (poza zakresem FE-222)
- **`frontend/src/app/core/guards/role-redirect.guard.ts:14`** — twarde przeładowanie `/` (i nieznanego adresu przez `**`) przy ważnym refresh tokenie kończy się na `/auth/login`. Kryterium akceptacji mówi o trasach agenta, supervisora i administratora, a na `/` użytkownik nigdy nie "zostaje", więc nie blokuje ticketu. Błąd nie prowadzi na `/forbidden` i jest starszy niż zmiana. Tani fix (osobny mały ticket albo tu, decyzja właściciela): gdy `!isAuthenticated()` i jest refresh token, `return restoreSession(authService, router).pipe(map(r => r === true ? redirectByRole() : r));` plus test na `/`.

### Zweryfikowane jako poprawne
- Współbieżność: router 21.2.4 (`prioritizedGuardValue`) stosuje wyniki w kolejności tablicy, więc `authGuard` ma pierwszeństwo. Oba strażniki współdzielą single-flight `refresh()` (jeden POST; `expectOne` by to wykrył). Przy 401 jeden toast i jedna zakończona nawigacja na `/auth/login` (sonda `NavigationEnd`), mimo `logout()` i `UrlTree` jednocześnie.
- 0/408/429/5xx vs 401/403: wynik jak przed zmianą. Wcześniej `UrlTree` logowania z `authGuard` też wygrywał z `/forbidden` z `roleGuard`. Tokeny zostają przy błędzie przejściowym.
- Trasy potomne w `supervisor.routes.ts` z samym `roleGuard`: `canActivate` dzieci rusza dopiero po sukcesie strażników rodzica, więc rola jest już znana. Gdyby jej nie było, a token istniał, nowy kod i tak go przywróci. Innych użytkowników `roleGuard` nie ma.
- Wygasły access token przy znanej roli: nawigacja wewnątrz sekcji sprawdza rolę od razu, 401 obsługuje interceptor (bez zmian). Przy wejściu do sekcji `authGuard` odświeża i jego wynik ma pierwszeństwo.
- Subskrypcje: router bierze `first()`, brak własnych subskrypcji i wycieków.
- Spec odtwarza wyścig: ze starym `role.guard.ts` (z HEAD, na kopii) 5 przypadków czerwonych, 7 zielonych; z nowym 12/12.

### Testy
- `npx ng test --watch=false --include src/app/core/guards/session-restore.guards.spec.ts` — 12/12.
- `npx ng test --watch=false --include 'src/app/core/**/*.spec.ts'` — 341/341 w większości przebiegów, niestabilność jak w SHOULD-FIX.
- `eslint` i `prettier --check` na `core/guards`, `tsc --noEmit -p tsconfig.app.json` — czyste. Pełnego zestawu i builda nie uruchamiałem.

### Re-review (runda poprawek) — 2026-12-30

**Ocena: 4,5/5** (poprzednio 4/5). Brak MUST-FIX i SHOULD-FIX. Zostały drobiazgi w testach.

**Status poprzednich uwag**
- SHOULD-FIX niestabilny test — **naprawione** (`session-restore.guards.spec.ts:36`, `{ timeout: 20_000 }`). Spec 7/7 razy zielony (25/25) przy load do 11.
- NIT brak przypadku 0/503 — **naprawione** (`:141-167`, `/agent/desktop` i `/`; przypadki 401/403 asertują jedną nawigację). Fake timers nie wyciekają: `vi.useRealTimers()` jest pierwszą instrukcją `afterEach` (`:66`), więc działa też po nieudanym teście. Skoki czasu (2 s, 4 s) pokrywają maksymalny backoff z jitterem i nie przekraczają `REFRESH_TIMEOUT_MS`.
- Follow-up "F5 na `/` i nieznanym adresie przenosi na login" — **naprawione** w tej gałęzi (`role-redirect.guard.ts:30-34`).
- NIT pusty ekran przez czas retry przy awarii backendu (`restore-session.ts`) — **otwarte**, poza zakresem; dotyczy teraz także `/`.

**Zweryfikowane (`roleRedirectGuard` + `**`)**
- Brak pętli: `/forbidden` i `/auth/login` są dopasowane przed `**`; wszystkie cele (`/admin`, `/supervisor`, `/agent`, `/forbidden`, `/auth/login`) to jawne trasy. Strażnik nigdy nie zwraca `true`, więc komentarz w `app.routes.ts` pozostaje prawdziwy.
- Sonda na kopii (30/30): zalogowani AGENT/SUPERVISOR/SUPER_ADMIN trafiają do swojego pulpitu z `/`, `/nope`, `/agent/nope`, `/auth/nope`, `/admin/nope/deeper`; trasy publiczne z refresh tokenem nie uruchamiają strażnika (brak POST /auth/refresh); przywrócona sesja bez roli kończy na `/forbidden` jedną nawigacją.
- Testy wykrywają błąd: ze starym `role-redirect.guard.ts` 9 przypadków czerwonych, 16 zielonych.

**Nowe uwagi (nie blokują)**
- **NIT `session-restore.guards.spec.ts:177`** — brak testu `/` przy już aktywnej sesji oraz gałęzi "brak roli → `/forbidden`" w `roleRedirectGuard` (`role-redirect.guard.ts:23`). Obie działają (sonda), ale nic ich nie pilnuje.
- **NIT `session-restore.guards.spec.ts:165`** — `expect(notifications.error).not.toHaveBeenCalled()` niczego nie sprawdza: TestBed nie rejestruje `errorHandlerInterceptor`, a `AuthService` sam nie wywołuje `error`. Usunąć albo dodać interceptor przez `withInterceptors`.

**Testy**
- `npx ng test --watch=false --include src/app/core/guards/session-restore.guards.spec.ts` — 7 × 25/25.
- `npx ng test --watch=false --include 'src/app/core/**/*.spec.ts'` — 3 × 23/23 plików.
- `eslint` i `prettier --check` na `core/guards`, `tsc --noEmit` dla `tsconfig.app.json` i `tsconfig.spec.json` — czyste. Żaden inny spec nie odwołuje się do strażników ani `app.routes`. Pełnego zestawu i builda nie uruchamiałem.

---

## Review: FE-221 — połknięte błędy akcji rozmowy (`softphone.service.ts`, `call-action-error-message.ts`, `call-lifecycle.service.ts`, `softphone.component.*`, i18n; branch fix/fe221-softphone-swallowed-errors, niezacommitowane, baza develop) — 2026-12-30

**Ocena: 3,5/5.** Kierunek dobry (hangup po potwierdzeniu, guardy na spóźnione odpowiedzi, jeden toast). Jedna ścieżka, na której panel utyka w TRANSFERRING z niebezpiecznym wyjściem.

### MUST-FIX
- **M1 `softphone.service.ts:806-809` (bridge `onError`) i `:840-846` (cancel `onError`) — bridge wykonany na serwerze, odpowiedź utracona (status 0 / timeout 30 s) = brak wyjścia.** Inicjator nie dostaje żadnego eventu WS (`call.bridge_complete` idzie do Agent2; `TwilioTelephonyAdapter.bridgeCalls` publikuje dla inicjatora tylko `publishTransferred`, którego relay nie obsługuje). Ponowne "Przekaż": druga noga nie jest już `CONSULTATION`, więc z odczytu kodu 409 i toast "Nie przekazano. Konsultacja nadal trwa" (nieprawda). "Anuluj": noga należy do Agent2, `CallAccessGuard` daje 403, panel zostaje w TRANSFERRING. `CALL_HANGUP` klienta niesie nowy `contactId` i jest ignorowany. Jedyne wyjście to × na karcie (`closeKindOf` daje `HANGUP`), które wysyła hangup na oryginalny kontakt, a jego SID to SID klienta (`session1`), więc z odczytu kodu rozłącza klienta rozmawiającego już z Agent2. Stan FE potwierdzony sondą na kopii (`TRANSFERRING` po 0 → 409 → 403), odpowiedzi backendu z odczytu kodu. Przed zmianą sesja przechodziła w ENDED.
  Fix: zapamiętać `unconfirmedBridge = contactId` po błędzie 0/5xx; wtedy 409/404 z ponownego bridge albo 403/404 z cancel traktować jak przekazanie (`endCall()` + ostrzeżenie "Połączenie zostało już przekazane"), a hangup w tym stanie nie może wysyłać POST na oryginalny kontakt bez ostrzeżenia. Dodać spec. Docelowo ticket BE: bridge idempotentny i event do inicjatora.

### SHOULD-FIX
- **S1 `softphone.service.ts:650-656` (`restoreToActiveAfterConsultCancel`) i `:818` (`cancelTransfer`)** — `CALL_CONSULT_CANCELLED` przed odpowiedzią cancel zeruje `secondLegCallId`, a noga trafia do `droppedLegs` dopiero w `dropped()`. W tym oknie `CALL_HANGUP` nogi (z `contactId` rozmowy) zakończyłby rozmowę z klientem (sonda: `leg=null, dropped=false`). Obecny backend raczej takiej pary nie wysyła, ale fix jest tani: `droppedLegs.add(leg)` przed wysłaniem żądania i w `restoreToActiveAfterConsultCancel` przed wyzerowaniem.
- **S2 `softphone.service.ts:446-460`, `:559-612`, `:1194` (`incomingCall` / `remoteHangup` / `endCall`)** — `secondLegCallId` przeżywa rozłączenie klienta w trakcie konsultacji i przechodzi na następną rozmowę (sonda: `leg-2` przy `c-9`). Następne "Anuluj" w trakcie żądania transferu uderza w starą nogę i może dostać 403 oraz fałszywy toast. Fix: `this.secondLegCallId = null` w `incomingCall` (obok `handedOverContactId = null`).
- **S3 `softphone.component.html:218-235`, `:491-508`** — hangup czeka do 30 s, a jedyny sygnał to `opacity: 0.7` i kursor; `aria-busy` na przycisku nie jest odczytywane. Fix: przy `isPending('hangup')` tekst "Rozłączanie…" (klucz w 4 językach) i komunikat w regionie `role="status"`.
- **S4 `softphone.component.html:530`** — "Przekaż" ma natywne `disabled` przez `isTransferring()`, więc w trakcie bridge focus spada na `body`; po błędzie (teraz stan TRANSFERRING zostaje) agent klawiatury musi go szukać. Fix: `aria-disabled` + `aria-busy` jak na pozostałych; guard już jest w `completeAttended()`.
- **S5 `softphone.component.ts:129-133`, `:187-215`** — `attendedConnected` nie jest zerowane po `CALL_CONSULT_CANCELLED`, więc następna konsultacja od razu pokazuje "Przekaż" przed odebraniem. Błąd starszy, fix to jedna linia (np. zerowanie w `submitTransfer` i `onAgentSelected`).

### NIT
- `softphone.service.ts:1100-1130` — `retry` ponawia też 401/403/404; 404 (brak konfiguracji Twilio) przy starcie jest cichy, a przy odświeżaniu daje baner. Fix: funkcja `delay`, która dla 4xx rzuca od razu; 401 bez toasta. Żądanie tokenu nie ma `timeout`. Sukces odświeżenia nie przywraca błędu `device`, który `tokenRefresh` nadpisał.
- `softphone.service.ts:1220` — `release()` zeruje klucz bez sprawdzenia, czy nadal należy do tego `contactId`; spóźniona odpowiedź starej rozmowy odblokuje przycisk nowej.
- `softphone.service.ts:419-434`, `:678-690` — po `updateContactId` / `updateSessionAfterBridge` (Agent2) błąd mute/hold w locie jest ignorowany (inne `contactId`): UI może pokazywać wyciszenie, którego nie ma.
- `softphone.component.html:549` — przez 1,5 s po `handOver` "Anuluj" wygląda na aktywny, a nic nie robi.
- Testy: brak przypadku, że `resetForLogout()` przerywa ponowienia tokenu (z kodu przerywa, subskrypcja jest zdejmowana), brak WS `CALL_HANGUP` przed odpowiedzią HTTP na poziomie lifecycle (jeden ACW), brak `CALL_CONSULT_CANCELLED` w trakcie cancel.

### Zweryfikowane jako poprawne
- Rozłączenie przez klienta w trakcie hangup / transferu / bridge kończy rozmowę; spóźnione odpowiedzi nie ożywiają sesji.
- WS `CALL_HANGUP` przed odpowiedzią HTTP: `remoteHangup()` daje ENDED, ACW startuje, sukces HTTP jest no-opem, spinner zwolniony. Hangup nieoptymistyczny jest akceptowalny (błąd 502 zostawia żywe połączenie z możliwością ponowienia), z zastrzeżeniem S3.
- Ponowienia tokenu i timery: `destroyTwilioDevice` zdejmuje subskrypcję (razem z opóźnieniem `retry`) przy logout i destroy; serwis jest `root`, zniszczenie komponentu ich nie dotyczy.
- `SKIP_ERROR_TOAST` na hangup, hold, mute, bridge, transfer i refresh; `answer` celowo zostaje przy globalnym toaście. 401 i niedokończone MFA są ciche.
- Aktywacja z klawiatury przy `aria-disabled` jest blokowana w serwisie (`isPending`).
- i18n: 3282 klucze w pl/en/de/uk, bez różnic; brak numerów telefonów poza placeholderami.
- SCSS 14,93 kB przy budżecie 12 kB; na develop już 14,72 kB (FE-138).

### Poza zakresem — werdykty
- `bridgeCalls` oznacza TRANSFERRED przed przekierowaniem klienta: **ticket BE, Must** (potwierdzone w kodzie; razem z idempotencją i eventem do inicjatora z M1).
- Błąd sieci / 5xx na answer liczony jako odebrane: **ticket FE, Should**.
- Transfer bez timeoutu: **ticket, Could** (jest "Anuluj"; timeout musi dawać komunikat "niepotwierdzone").
- `attendedConnected`: **naprawić w tej gałęzi** (S5).
- Dodatkowo: rozłączenie klienta w trakcie konsultacji nie rozłącza nogi konsultacyjnej: **ticket, Should**.

### Testy
- `npx ng test --watch=false --include 'src/app/features/agent/**/*.spec.ts'` (z 4 specami FE-221) — 66 plików, 1002/1002.
- Te 4 specy na kopii ze starym kodem (z zaślepkami brakujących symboli) — 46 czerwonych, 44 zielonych.
- `eslint src/app/features/agent` — 0 błędów, 6 starych ostrzeżeń `no-console`; `prettier --check` na zmienionych plikach — czysto; `ng build` — OK, ostrzeżenia budżetów.

### Re-review (runda poprawek, 2026-12-30)

**Ocena: 4/5.** Pierwotne M1 i S1-S5 naprawione. Został jeden MUST-FIX w nowej heurystyce (dwa warunki do usunięcia).

**Status:** M1 — naprawione częściowo (patrz M1a); S1, S2, S3, S4, S5 — naprawione; NIT retry 4xx + timeout tokenu, `release()`, brakujące testy — naprawione. Pominięte NIT (błąd `device` po udanym odświeżeniu, mute/hold Agent2 po zmianie `contactId`, "Anuluj" przez 1,5 s) — akceptowalne.

#### MUST-FIX
- **M1a `softphone.service.ts:847` i `:887` — 404 nie oznacza, że przekazanie się udało.** Po udanym bridge ponowny bridge daje 409 (druga noga nie ma już `direction=CONSULTATION`, `ContactServiceImpl.bridgeCalls`), a cancel daje 403 (noga należy do Agent2 / nikogo). 404 to `TelephonyException` (nieudany redirect klienta, noga konsultacji w stanie ENDED przy `validateBridgeable`, błąd Twilio API przy hangup), czyli przekazania nie było. Scenariusz: żądanie ginie w sieci (WS też, więc `CALL_CONSULT_CANCELLED` przepada), cel odkłada, ponowne "Przekaż" → 404 → `endCall()`. `endCall()` nie rozłącza nogi Twilio, a po 2 s zeruje `session` i `activeCall`: klient i agent nadal się słyszą, UI nie ma żadnych przycisków, status przechodzi w ACW. Sonda (bridge 404 i cancel 404): `ENDED`, `session=null`, `disconnectAll=0`, `disconnect=0`.
  Fix: w `:847` zostawić samo `error.status === 409`; w `:887` `gone` = tylko 403 spoza MFA (404 wraca do istniejącej gałęzi `dropped()`). Poprawić specy, dodać "0 potem 404 nie kończy rozmowy". Opcjonalnie dodatkowe potwierdzenie przez `GET /telephony/calls/{contactId}/session` (`status === 'TRANSFERRED'`).

#### Utknięcie w stanie niepotwierdzonym
Brak ścieżki trwałego zablokowania: ponowne "Przekaż" (204/409), "Anuluj" (sukces/403), `CALL_HANGUP` klienta (gdy bridge się nie odbył), `CALL_CONSULT_CANCELLED`, nowe połączenie, logout. Przy trwałym braku sieci lub 5xx karta czeka na powrót serwera (zostaje przeładowanie z ostrzeżeniem). Ręczne "potwierdzam przekazanie" nie jest potrzebne.

#### Błąd starszy (poza tą gałęzią): ticket Must
- **`call-lifecycle.service.ts:392-416` — `CALL_CONSULT_CANCELLED` u inicjatora zamyka kartę PHONE, choć rozmowa wraca do ACTIVE.** Sonda: `state ACTIVE, tabs []`. Dopasowanie `t.contactId === payload.contactId` trafia w kartę klienta (nie tylko fallback). Skutek z odczytu kodu: `closeTab` czyści szkice (notatkę), a po rozłączeniu `endedEffect` nie znajduje karty, więc nie ma formularza ACW przy statusie AFTER_CONTACT; toast mówi o anulowaniu "przez agenta inicjującego". Występuje, gdy cel nie odbiera / jest zajęty / rozłącza się. Ten sam kod jest na develop, gałąź go nie pogarsza. Fix (kilka linii, można dołożyć tutaj): zamykanie karty i toast przenieść do gałęzi `else` (cel konsultacji).

#### NIT
- `agent.desktop.tabClose.transferUnconfirmed` pokazuje się też w trakcie bridge (wtedy "Przekaż"/"Anuluj" są nieaktywne, a przekazanie nie jest jeszcze "niepotwierdzone"); copy do zniesienia.

#### Weryfikacja
- 5 speców FE-221 (w tym `agent-desktop.tabs`) 3× — 5 plików, 170/170 za każdym razem.
- `eslint src/app/features/agent` — 0 błędów, 6 ostrzeżeń; `prettier --check` zmienionych plików — czysto; i18n pl/en/de/uk po 3287 kluczy, bez różnic.
- Sondy na kopii w scratchpadzie (M1a, `CALL_CONSULT_CANCELLED`) — potwierdzone; kod w worktree bez zmian.

### Re-review 2 (2026-12-30)

**Ocena: 4,5/5.** Brak MUST-FIX i SHOULD-FIX dla tej gałęzi.

**Status:** M1a — naprawione (bridge: tylko 409 przy ponowieniu; cancel: tylko 403 spoza MFA, 404 wraca do `dropped()`; spec "0 then 404" jest). `CALL_CONSULT_CANCELLED` u inicjatora — naprawione (karta i szkic zostają, ACTIVE, `consultEnded`). NIT `transferInProgress` — naprawione.

**Rozpoznanie roli po karcie konsultacji — poprawne.** Cel bez karty (po przeładowaniu lub przy odmowie limitu) nie ma też sesji, więc nic nie utyka (sonda). Przy kilku kartach PHONE zamyka się tylko karta konsultacji (sonda). Usunięty fallback nie obsługiwał żadnego prawidłowego przypadku: `payload.callId` to zawsze `contactId` karty konsultacji. Ignorowanie zdarzenia poza TRANSFERRING nie zostawia stanu: `secondLegCallId` jest wtedy zawsze `null`, a `attendedConnected` zeruje się przy następnym transferze.

#### NIT
- `call-lifecycle.service.ts:353` — gałąź inicjatora nie sprawdza, czy zdarzenie dotyczy jego rozmowy; zdarzenie z obcymi `contactId`/`callId` przywraca ACTIVE (sonda). Osiągalne tylko teoretycznie (konsultacja do agenta w trakcie własnego transferu, której karta została odrzucona limitem). Fix: `if (session?.state !== 'TRANSFERRING' || (payload.contactId !== session.contactId && payload.callId !== this.softphoneService.getSecondLegCallId())) return;`.
- `call-lifecycle.service.ts:351-352, 474-476` — komentarze niezgodne z backendem: po własnym "Anuluj" zdarzenie idzie do celu (`agentId` nogi konsultacji), do inicjatora trafia tylko ścieżką webhooka (no-answer / busy / rozłączenie telefonu; ewentualnie wyścig webhooka z `saveSession`). Poprawić opis.

#### Poza zakresem — tickety
- **Ticket FE, Should:** `incoming-call-alert.service.ts:164-166` — `dismissAlert()` przy każdym `CALL_CONSULT_CANCELLED` chowa niezwiązany alert (u inicjatora poza pulpitem znika baner e-mail; sonda: `pendingAlert` = null), także wskaźnik IN_CALL. Tak samo na develop, gałąź nie zwiększa częstości. Fix: `if (this.pendingAlert()?.contactId === payload.callId) this.dismissAlert();`.
- **Ticket BE, Should:** `TwilioTelephonyAdapter.hangupCall` (ok. `:1580-1598`) wysyła `CALL_CONSULT_CANCELLED` tylko do `agentId` nogi, czyli celu. Gdy cel odrzuci lub rozłączy konsultację w aplikacji, inicjator nie dostaje nic (webhook pomijany przez guard `endedAt`) i zostaje w TRANSFERRING do kliknięcia "Anuluj". Z odczytu kodu. Ten sam ticket: cel po własnym rozłączeniu widzi "anulowana przez agenta inicjującego".

#### Weryfikacja
- 5 speców FE-221 3× — 5 plików, 174/174 za każdym razem; `agent/**/*.spec.ts` raz — 66 plików, 1028/1028.
- `eslint src/app/features/agent` — 0 błędów, 6 starych ostrzeżeń; `prettier --check` zmienionych plików — czysto.
- Sondy na kopii w scratchpadzie (kopia usunięta); kod w worktree bez zmian.
