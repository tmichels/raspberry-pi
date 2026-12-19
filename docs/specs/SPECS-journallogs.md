# Specificatie: journallogs in de frontend

## Doel en scope

Dit document specificeert de nog te bouwen frontend-functionaliteit voor
het bekijken van de logs van `button-listener.service`.
Andere journalbronnen, commando-invoer, zoeken, filters en downloaden
vallen buiten deze scope. Er zijn geen backend-API-wijzigingen nodig.

## Navigatie

- Behoud de bestaande login, gebruikersnaam en uitlogknop in het hoofdscherm
  en voeg daar de knop **TomTom Sync Log** toe.
- De knop vervangt het hoofdscherm door een apart, alleen-lezen logscherm
  binnen dezelfde applicatie; dit is geen popup, nieuw browsertabblad of
  paneel onder de bestaande bediening. Navigatie vereist geen extra URL of router.
- Openen van het logscherm voegt een `history`-entry toe (`history.pushState`
  met ongewijzigde URL). De browserterugknop of -gebaar sluit het logscherm
  en werkt als **Terug**, inclusief opruimen van stream en weergavesessie en
  focusherstel. Terug via de knop gebruikt dezelfde history-entry, zodat er geen
  verweesde entry achterblijft. Opnieuw verbinden voegt geen entry toe.
- Bij openen gaat de focus naar de titel van het logscherm. De knop **Terug**
  toont het ongewijzigde hoofdscherm en herstelt de focus op **TomTom Sync Log**.

## Scherm en vormgeving

- Het logscherm vult de volledige beschikbare viewportbreedte en -hoogte
  (`100dvh`), zonder de maximale breedte, buitenmarges en padding van het
  hoofdscherm. Hiervoor is geen browser-fullscreenmodus nodig.
- Een compacte balk bevat de titel **Button-listener logs**, de zichtbare
  verbindingsstatus en de terugknop. Alle bediening en meldingen staan buiten
  het scrollende uitvoervlak en blijven zichtbaar.
- Geef alleen het uitvoervlak een terminaluiterlijk: een vrijwel zwarte
  achtergrond, lichte tekst, een monospace-lettertype en compacte regelafstand.
  Dit blijft gelijk in de lichte en donkere browsermodus.
- Toon journalregels in ontvangstvolgorde, oud bovenaan en nieuw onderaan.
  Voeg geen frontend-tijdstempels, regelnummers of prompts toe aan de ontvangen tekst.
- **Regels lopen nooit terug.** Gebruik voor de logtekst `white-space: pre`,
  zonder woordafbreking, ellipsis of afkappen van lange regels.
- Het uitvoervlak vult alle resterende schermruimte en gebruikt
  `min-height: 0` en `overflow: auto`: verticaal scrollen voor oudere regels
  en horizontaal tot en met het laatste teken van lange regels.
- De pagina zelf krijgt geen scrollbars. Begrens de uitvoerbreedte en gebruik
  waar nodig `min-width: 0` in flex/grid-containers. De layout blijft passend
  bij een viewportbreedte van 320px, resizen en draaien van mobiele toestellen.
- Logtekst is selecteerbaar en kopieerbaar.

## API-contract

Gebruik het bestaande endpoint op dezelfde origin:

```http
GET /api/commands/journal/button-listener
Accept: text/event-stream
Authorization: Bearer <access token>
```

Vraag voor iedere nieuwe verbinding een token op via de bestaande
`getAccessToken()`-functie uit `src/auth.ts`, ook bij Opnieuw verbinden.
Een lopende stream wordt niet actief gecontroleerd op tokenverloop; sluit de
backend de verbinding daardoor, dan geldt **Verbinding verbroken**. Bewaar tokens niet in
local/session storage en stuur ze nooit als queryparameter.
Gebruik streaming `fetch`; de standaard browser-`EventSource` kan geen
Authorization-header meesturen.

Een succesvolle response is HTTP 200 met `Content-Type: text/event-stream`
(eventueel met charset). De eventgegevens zijn **tekst**, geen JSON:

| SSE-event | Data | Frontendgedrag |
|---|---|---|
| `start` | `Journalstream gestart` | Zet de status op **Live**. Voeg dit niet als journalregel toe. |
| `line` | Eén journalregel | Voeg de tekst direct toe, zonder herladen of wachten op het einde van de response. Behoud spaties, tabs, lege regels en Unicode. |
| `exit` | Exitcode als tekst, bijvoorbeeld `0` of `1` | Sluit de verbinding. Toon **Stream beëindigd (exitcode N)**; een niet-nul exitcode is een fout. |
| `error` | `Journalstream mislukt` | Sluit de verbinding en toon de fout. |

Elke verbinding begint met de laatste maximaal 100 beschikbare journalregels
en volgt daarna nieuwe regels. De backend verstuurt ook SSE-commentaarregels
zoals `:heartbeat` (momenteel elke vijf seconden) om de verbinding actief te houden.
De backend staat maximaal vier gelijktijdige streams toe; een extra aanvraag
krijgt HTTP 503.

### Verwerking van de stream

- Decodeer de response incrementeel als UTF-8. Netwerkchunks zijn geen
  eventgrenzen: één event kan over chunks verdeeld zijn, één chunk kan meerdere
  events bevatten en een chunk kan midden in een regel of Unicode-teken eindigen.
- Verwerk het SSE-formaat: CRLF, LF en CR als regeleinden, een lege regel
  als eventgrens en meerdere `data:`-velden samengevoegd met een newline.
  Verwijder uitsluitend de optionele eerste spatie na de dubbele punt,
  niet overige witruimte uit de payload.
- Negeer commentaren, onbekende velden en onbekende eventnamen zonder ze
  weer te geven of de status te veranderen.
  Een onvolledig event bij het einde van de verbinding wordt niet weergegeven.
  Ongeldige gegevens van een bekend event, zoals een niet-numerieke exitcode
  of een `start`-event met andere data dan `Journalstream gestart`,
  geven een zichtbare protocolfout en beëindigen de verbinding. Daarna worden
  geen events of statusupdates meer verwerkt; de foutstatus blijft staan.
- Controleer HTTP-status, contenttype en aanwezigheid van een leesbare
  responsebody voordat de stream wordt verwerkt.
- Render logtekst als tekst, nooit als HTML. Voer geen ANSI-/terminalcodes
  of hyperlinks uit en interpreteer de inhoud niet als opdrachten.

## Verbinding en bediening

Maak bij openen van het logscherm één verbinding; in het hoofdscherm worden
geen logs getoond en is geen journalstream actief.
Tot het `start`-event is de status **Verbinden...**.
Tijdens verbinden of live streamen is **Stoppen**
beschikbaar; na stoppen, na een `exit`-event (ook bij exitcode 0) of na een fout
is **Opnieuw verbinden** beschikbaar. Er is geen automatische reconnect-lus.

Iedere nieuwe verbinding begint een nieuwe weergavesessie: wis oude regels
en meldingen en zet beide scrollposities terug op nul. Voeg sessies niet
samen en ontdubbel regels niet op tekst, want identieke regels kunnen legitiem
zijn. Zo blijven oude regels ook bij een mislukte reconnect niet zichtbaar.

Breek bij beëindigen door de gebruiker of verlaten van het logscherm de fetch
en reader af en ruim callbacks en eventuele timers op.

| Situatie | Vereist gedrag |
|---|---|
| Gebruiker kiest Stoppen | Toon **Gestopt**; dit is geen fout. |
| Gebruiker kiest Terug, de app logt de gebruiker uit (het logscherm heeft zelf geen uitlogknop) of logscherm verdwijnt | Ruim ook de weergavesessie op. Na uitloggen verschijnt het inlogscherm. |
| Gebruiker kiest Opnieuw verbinden | Start een nieuwe verbinding. |
| HTTP 401 of token ophalen mislukt | Toon dat de sessie ongeldig/verlopen is en dat herladen nodig is om opnieuw in te loggen. **Opnieuw verbinden** is hier niet beschikbaar; **Terug** en uitloggen blijven werken. |
| HTTP 503 | Toon **Journalstream niet beschikbaar: maximaal aantal verbindingen bereikt. Probeer later opnieuw.** |
| Andere HTTP-fout | Toon een foutmelding met de HTTP-status, niet de ruwe responsebody. |
| Netwerkfout, onjuist contenttype of ontbrekende body | Toon een concrete foutmelding en bied opnieuw verbinden aan. |
| Verbinding eindigt zonder `exit` of `error` | Toon **Verbinding verbroken**; behandel dit niet als een succesvolle beëindiging. |

Voorkom dubbele actieve verbindingen door dubbelklikken, her-renderen en
React StrictMode. Een geannuleerde oude aanvraag mag geen regels of
statusupdates meer aan de huidige sessie toevoegen.

Na `start`, zolang nog geen `line` is ontvangen, verschijnt
**Nog geen journalregels ontvangen**. Een stille live stream is geen fout.
Stoppen, verbindingsfouten en beëindigingsmeldingen behouden reeds ontvangen regels.
Een verborgen browsertab heeft geen speciaal gedrag: de stream blijft lopen. Wordt de
verbinding daardoor verbroken, dan geldt **Verbinding verbroken**.

## Scrollgedrag en begrenzing

- **Volg nieuwe regels** staat standaard aan. Nieuwe regels scrollen dan
  verticaal naar onderen.
- Zodra de gebruiker verticaal omhoog scrolt, gaat volgen uit. Binnen
  16 pixels van de onderkant geldt als onderaan; horizontaal scrollen
  schakelt volgen niet uit.
- Terwijl volgen uit staat, blijven nieuwe regels binnenkomen, maar springt
  de weergave niet. Toon hoeveel nieuwe regels sinds het pauzeren zijn ontvangen.
- De knop **Naar nieuwste** zet volgen weer aan, wist de teller en scrolt
  verticaal naar onderen.
  Zelf verticaal terugscrollen naar onderen heeft hetzelfde effect.
- Automatisch volgen, hervatten en bufferopschoning behouden de horizontale
  scrollpositie.
- Bewaar maximaal 2.000 ontvangen regels per weergavesessie.
  Verwijder bij overschrijding de oudste regels en toon buiten de logtekst
  hoeveel regels wegens deze limiet zijn verwijderd.
- Bij verwijderen van oude regels blijft, indien nog aanwezig, de zichtbare
  gelezen regel op dezelfde plaats. Als die regel zelf is verwijderd,
  blijft volgen uit en wordt de oudste nog beschikbare regel zichtbaar.
  De verwijderingsmelding maakt dit verlies inzichtelijk.
- Verwerk ontvangen regels gebatcht: maximaal één state-update en render per
  animation frame, in ontvangstvolgorde. Bij stoppen, fouten, einde of verlaten van
  het logscherm worden nog niet verwerkte regels van een beëindigde sessie niet
  meer getoond en wordt de geplande frame-callback geannuleerd. Bij een
  `exit`-event of een fout worden eerst de al ontvangen regels verwerkt en daarna
  de melding getoond.

Alle zichtbare teksten en meldingen van het logscherm staan als constanten
in één bestand; er wordt geen i18n-framework gebruikt.

## Toegankelijkheid

Het uitvoervlak en alle knoppen zijn met het toetsenbord bereikbaar en hebben
zichtbare focus. Het uitvoervlak heeft een toegankelijke naam.
Tekst heeft minimaal contrastverhouding 4,5:1; status is tekstueel herkenbaar
en niet alleen via kleur.

Geef verbindingsstatuswijzigingen via een rustige `role="status"` door aan
hulpmiddelen en fouten via `role="alert"`. Kondig niet elke binnenkomende
journalregel automatisch aan: een drukke stream mag een screenreader niet
overspoelen.

## Acceptatiecriteria

De onderstaande controles moeten voldoen aan de genoemde paragrafen;
die bevatten de vereiste uitkomsten.

| Controle | Normatieve verwijzing |
|---|---|
| Doorloop inloggen, openen, teruggaan en opnieuw openen. | [Navigatie](#navigatie), [Verbinding en bediening](#verbinding-en-bediening) |
| Controleer de layout met korte en lange regels op desktop en mobiel. | [Scherm en vormgeving](#scherm-en-vormgeving) |
| Test de aanvraag, alle SSE-events en de beschreven chunk- en payloadvarianten, inclusief `<script>alert(1)</script>` als logtekst. | [API-contract](#api-contract), [Verwerking van de stream](#verwerking-van-de-stream) |
| Test een lege stream, alle beschreven foutpaden, stoppen, reconnect, unmount, dubbelklikken en StrictMode. | [Verbinding en bediening](#verbinding-en-bediening) |
| Doorloop alle scrollacties en test de buffergrens met 2.001 regels, zowel tijdens volgen als tijdens lezen van oudere regels. | [Scrollgedrag en begrenzing](#scrollgedrag-en-begrenzing) |
| Controleer toetsenbordbediening, focus, contrast en screenreadergebruik. | [Navigatie](#navigatie), [Toegankelijkheid](#toegankelijkheid) |

Gebruik voor geautomatiseerde controles de bestaande Vitest/React Testing
Library-tooling. Voer visuele en toegankelijkheidscontroles uit in een browser;
jsdom bewijst geen daadwerkelijke layout of scrollgedrag. Verifieer het
API-contract ook via de lokale Vite-proxy en de volledige productieproxyketen,
inclusief een stille stream met heartbeats.

## Documentatie

Werk na implementatie `frontend/README.md` bij met alleen de huidige situatie.
Beschrijf daarin uitsluitend wat de gebruiker merkt, beknopt en zonder
vanzelfsprekendheden bij normaal gebruik.
