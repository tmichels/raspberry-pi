# Specificatie: radiobediening in de frontend

## Doel en scope

Dit document specificeert de nog te bouwen frontend-functionaliteit voor het
bedienen van de radio-applicatie (`radio/`) vanuit het hoofdscherm.
De gebruiker kan een willekeurig station afspelen, de radio stoppen en de
actuele status opvragen. Zoeken of kiezen van een specifiek station, volume,
favorieten en periodiek pollen vallen buiten deze scope. Er zijn geen
API-wijzigingen in de radio-applicatie nodig.

## Navigatie

- Voeg onder het kopje **Muziek** in het hoofdscherm, na **Stream** en
  **Denon**, de knop **Radio** toe. Dit is een `<button>`, geen link.
- De knop vervangt het hoofdscherm door een apart radioscherm binnen dezelfde
  applicatie, op dezelfde manier als het logscherm: geen popup, nieuw
  browsertabblad of router, en geen extra URL.
- Openen voegt een `history`-entry toe (`history.pushState` met ongewijzigde
  URL). De browserterugknop of -gebaar sluit het radioscherm en werkt als
  **Terug**. Terug via de knop gebruikt dezelfde history-entry, zodat er geen
  verweesde entry achterblijft.
- Bij openen gaat de focus naar de titel van het radioscherm. **Terug** toont
  het ongewijzigde hoofdscherm en herstelt de focus op **Radio**.
- Hergebruik het bestaande navigatiemechanisme van het logscherm in `App.tsx`;
  het radio- en logscherm zijn nooit tegelijk open.

## Scherm en vormgeving

- De bovenkant heeft dezelfde stijl en indeling als de kopbalk van het
  journallogscherm (`JournalLogView`): links de titel **Radio** met daarnaast
  de status, rechts een groep bedieningsknoppen. Hergebruik de bestaande
  kopbalkstijlen uit `style.css`, inclusief typografie, tussenruimtes, padding
  en onderrand.
- De knopgroep bevat **Play** (of **Ander station**, zie
  [Bediening](#bediening)), **Stop**, **Status** en als laatste **Terug**.
  Net als bij het journallogscherm lopen titel, status en knoppen op smalle
  schermen door naar een volgende regel.
- Een eventuele foutmelding staat direct onder de kopbalk, gevolgd door het
  stationsblok.
- Het stationsblok gebruikt de bestaande stijl van het hoofdscherm; het
  radioscherm krijgt geen terminaluiterlijk. De layout past zonder
  horizontale scrollbar bij een viewportbreedte van 320px en werkt in de
  lichte en donkere browsermodus.
- Lange stationsnamen, titels, tags en URL's lopen terug (`overflow-wrap:
  anywhere`) en worden niet afgekapt.

### Stationsblok

Het stationsblok is alleen zichtbaar als de laatst ontvangen status
`LOADING` of `PLAYING` is en `station` niet `null` is. Toon:

| Gegeven | Bron | Weergave |
|---|---|---|
| Favicon | `station.favicon` | Klein vierkant beeld (bijv. 48×48 px, `object-fit: contain`) met lege `alt`. Alleen tonen bij een `https:`-URL; verberg het beeld bij een laadfout. |
| Naam | `station.name` | Prominent, als koptekst van het blok. |
| Programmatitel | `title` | Label **Titel**. Bij `null` of lege tekst: **Geen titel beschikbaar**. |
| Land | `station.country` | Label **Land**. |
| Taal | `station.language` | Label **Taal**. Komma's gevolgd door een spatie weergeven. |
| Tags | `station.tags` | Label **Tags**. De kommagescheiden tekst weergeven met `, ` als scheiding. |
| Codec en bitrate | `station.codec`, `station.bitrate` | Label **Kwaliteit**, bijvoorbeeld `MP3 · 128 kbit/s`. Laat de bitrate weg als die `null` of `0` is. |
| Website | `station.homepage` | Label **Website**; de URL als link, alleen bij een `http:`- of `https:`-URL; opent in een nieuw tabblad met `rel="noopener noreferrer"`. |
| Stream | `station.urlResolved` | Label **Stream**; de URL als tekst, niet klikbaar. |

Laat een rij met een ontbrekende of lege waarde volledig weg. Render alle
waarden als tekst, nooit als HTML. Overige stationvelden worden niet getoond.

## API-contract

Gebruik de bestaande endpoints van de radio-applicatie via dezelfde origin.
De HTTPS-proxy routeert `/radio/` al rechtstreeks naar `pi-radio`; de
frontend-nginx hoeft hiervoor niets te proxyen.

| Actie | Request | Succes |
|---|---|---|
| Play | `POST /radio/api/radio/play` | `200` met `RadioStatus` |
| Stop | `POST /radio/api/radio/stop` | `204` zonder body |
| Status | `GET /radio/api/radio/status` | `200` met `RadioStatus` |

Elke request krijgt `Authorization: Bearer <access token>`; vraag het token
per request op via de bestaande `getAccessToken()` uit `src/auth.ts`.
Bewaar tokens niet in local/session storage en stuur ze nooit als
queryparameter. JSON-requests sturen `Accept: application/json`; `POST`-requests
hebben geen body.

`RadioStatus` heeft de vorm:

```json
{
  "state": "STOPPED | LOADING | PLAYING",
  "station": { "name": "...", "favicon": "...", "...": "..." },
  "title": "... of null"
}
```

`station` kan `null` zijn; alle stationvelden kunnen `null` zijn. Definieer
in TypeScript alleen de velden die de frontend gebruikt. Een onbekende
`state` of een response die geen geldig `RadioStatus`-object is, geldt als
fout (**Onverwacht antwoord van de radio.**).

Fouten komen als HTTP 500 met `application/problem+json`
(`ProblemDetail`). Play kan tot de serverlimiet van standaard 45 seconden
duren voordat er een antwoord of een timeout-fout volgt. De frontend legt
zelf geen kortere timeout op.

### Lokaal ontwikkelen

Voeg in `vite.config.ts` voor `server` en `preview` een proxy toe voor
`/radio` naar `RADIO_URL` (standaard `http://127.0.0.1:8082`), naast de
bestaande `/api`-proxy. Neem `RADIO_URL` op in `frontend/.env`.

## Bediening

### Openen van het scherm

Bij openen wordt automatisch één keer de status opgehaald, zoals bij een klik
op **Status**. Daarna wordt de status alleen nog op verzoek van de gebruiker
of als resultaat van Play/Stop bijgewerkt; er is geen polling.

### Statusregel

De statusregel toont de laatst bekende toestand als tekst:

| Situatie | Tekst |
|---|---|
| Nog geen status bekend of status wordt opgehaald | **Status ophalen…** |
| Play-verzoek loopt | **Station zoeken… (N s)** met een elke seconde oplopende teller vanaf 0 |
| Stop-verzoek loopt | **Stoppen…** |
| `state` is `STOPPED` | **Gestopt** |
| `state` is `LOADING` | **Station laden…** |
| `state` is `PLAYING` | **Speelt** |
| Status onbekend door een fout | **Status onbekend** |

### Knoppen

Tijdens een lopend verzoek (Play, Stop of Status, inclusief het automatische
ophalen bij openen) zijn **Play/Ander station**, **Stop** en **Status**
uitgeschakeld (`disabled`). **Terug** blijft altijd bruikbaar. Er loopt nooit
meer dan één radioverzoek tegelijk vanuit dit scherm; dubbelklikken,
her-renderen en React StrictMode leiden niet tot extra requests.

| Knop | Label en beschikbaarheid | Actie |
|---|---|---|
| Play | **Play** als de laatst bekende `state` `STOPPED` of onbekend is; **Ander station** bij `LOADING` of `PLAYING`. | Wis direct het stationsblok en eventuele foutmelding, start de secondenteller en roep play aan. Bij succes: toon de ontvangen status. |
| Stop | Uitgeschakeld als de laatst bekende `state` `STOPPED` is; beschikbaar bij `LOADING`, `PLAYING` of een onbekende status. | Roep stop aan. Bij `204`: zet de status op **Gestopt** en verberg het stationsblok, zonder extra statusrequest. |
| Status | Altijd beschikbaar buiten lopende verzoeken. | Roep status aan en toon het resultaat, inclusief een bijgewerkte programmatitel. |

Na afloop van een verzoek gaat de focus niet automatisch naar een ander
element; als de geklikte knop daardoor van label verandert, behoudt hij de
focus.

### Foutafhandeling

| Situatie | Vereist gedrag |
|---|---|
| HTTP 500 met `ProblemDetail` | Toon het `detail`-veld als foutmelding. |
| Andere HTTP-fout of response zonder bruikbaar `detail` | Toon **Radio-actie mislukt (HTTP N).** Toon nooit de ruwe responsebody. |
| HTTP 401 of `getAccessToken()` faalt | Toon dat de sessie ongeldig/verlopen is en dat herladen nodig is (gebruik de melding van `getAccessToken()` waar beschikbaar). |
| Netwerkfout | Toon **Radio niet bereikbaar. Probeer het later opnieuw.** |
| Onverwacht antwoord | Toon **Onverwacht antwoord van de radio.** |

Bij een mislukte **Play** blijft het stationsblok leeg (het is bij de klik al
gewist) en wordt de status **Status onbekend**, omdat de backend mogelijk
het vorige station heeft gestopt. Bij een mislukte **Stop** of **Status**
blijven de laatst bekende status en het stationsblok staan, met de foutmelding
erbij. Een nieuwe actie wist de vorige foutmelding. Er zijn geen automatische
herhalingen.

### Verlaten van het scherm

Bij **Terug**, browser-terug, uitloggen of unmount wordt een lopende `fetch`
afgebroken (`AbortController`) en wordt de secondenteller opgeruimd. Een
afgebroken of verouderd antwoord wijzigt de state niet meer. Een al gestart
play-verzoek kan op de server doorlopen; bij opnieuw openen toont het
automatische statusverzoek de dan actuele situatie.

Alle zichtbare teksten en meldingen van het radioscherm staan als constanten
in één bestand (bijv. `radioMessages.ts`); er wordt geen i18n-framework
gebruikt.

## Toegankelijkheid

Alle knoppen en de homepagelink zijn met het toetsenbord bereikbaar en hebben
zichtbare focus. Uitgeschakelde knoppen zijn als zodanig herkenbaar.
Tekst heeft minimaal contrastverhouding 4,5:1; de status is tekstueel
herkenbaar en niet alleen via kleur.

Geef statuswijzigingen via een rustige `role="status"` door en fouten via
`role="alert"`. De secondenteller tijdens Play wordt niet elke seconde
aangekondigd: kondig alleen het begin (**Station zoeken…**) en het resultaat aan.

## Acceptatiecriteria

| Controle | Normatieve verwijzing |
|---|---|
| Doorloop inloggen, openen via **Radio**, teruggaan (knop en browser-terug) en opnieuw openen, inclusief focus. | [Navigatie](#navigatie) |
| Controleer dat bij openen exact één statusrequest wordt gedaan, ook onder StrictMode. | [Openen van het scherm](#openen-van-het-scherm) |
| Test Play vanuit `STOPPED` en vanuit `PLAYING` (label **Ander station**), inclusief gewist stationsblok, uitgeschakelde knoppen en oplopende teller. | [Knoppen](#knoppen), [Statusregel](#statusregel) |
| Test Stop (beschikbaar/uitgeschakeld per state) en Status met en zonder titel. | [Knoppen](#knoppen) |
| Test alle stationsvelden, ontbrekende velden, een `http:`-favicon, een niet-laadbaar favicon, een `javascript:`-homepage en `<script>alert(1)</script>` als stationsnaam en titel. | [Stationsblok](#stationsblok) |
| Test alle foutpaden, inclusief een play-timeout met `ProblemDetail`. | [Foutafhandeling](#foutafhandeling) |
| Test verlaten tijdens een lopend Play-verzoek: request afgebroken, geen state-updates of timers na unmount. | [Verlaten van het scherm](#verlaten-van-het-scherm) |
| Controleer layout op 320px en desktop, toetsenbordbediening, contrast en screenreadergebruik. | [Scherm en vormgeving](#scherm-en-vormgeving), [Toegankelijkheid](#toegankelijkheid) |

Gebruik voor geautomatiseerde controles de bestaande Vitest/React Testing
Library-tooling met gemockte `fetch` en `auth`. Verifieer het API-contract
ook via de lokale Vite-proxy en de productieproxy op de Pi, inclusief hoorbaar
afspelen en stoppen.

## Documentatie

Werk na implementatie `frontend/README.md` bij met alleen de huidige situatie,
inclusief `RADIO_URL` voor lokaal ontwikkelen. Beschrijf beknopt wat de
gebruiker merkt, zonder vanzelfsprekendheden bij normaal gebruik.
