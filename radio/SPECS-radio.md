# Specificatie: radio-applicatie

## Doel en scope

Dit document specificeert een nieuwe, zelfstandige Spring Boot-applicatie in
`radio/` die de functionaliteit van `radio/radio.sh` overneemt: een willekeurig
internetradiostation kiezen via de Radio Browser-API, dit afspelen en de titel
van het lopende programma tonen. De applicatie biedt hiervoor een beveiligde
REST-API en draait in een eigen container.

De applicatie is niet afhankelijk van andere programma's in deze repository
(backend, frontend, MPD, proxy). Alleen Keycloak wordt als externe
authenticatieserver gebruikt. Een frontend, favorieten, zoeken op naam/land,
volumeregeling en opslag van gegevens vallen buiten deze scope.

## Gedrag van het huidige script

`radio.sh` blijft ook na oplevering behouden als referentie. De applicatie
roept het script niet aan en heeft het niet nodig om te draaien.

| Stap in `radio.sh` | Equivalent in de applicatie |
|---|---|
| Willekeurig station zoeken | `GET /json/stations/search?order=random&limit=1&hidebroken=true` via Spring `RestClient`. |
| Toon `naam \| landcode languagecodes \| homepage` | Gegevens in de API-response en een INFO-logregel in hetzelfde formaat. |
| Start `mocp -S` als de server niet draait | Start `mpv` als het proces niet draait. |
| `mocp -l <url>` | IPC-commando `loadfile <url> replace`. |
| Wacht tot status `PLAY` | Wacht tot mpv daadwerkelijk afspeelt. |
| `mocp -Q %title` | IPC-property `media-title`. |

## Techniek

- Java 27, Spring Boot (zelfde versie als `backend/`), Maven, Lombok waar
  nuttig en records voor DTO's en configuratie.
  Gebruik dezelfde `org.springframework.boot:spring-boot-starter-parent`
  versie `4.1.2` als `backend/pom.xml`.
- Maven-project in `radio/` met `groupId` `nl.pi`, `artifactId` `radio` en
  basispackage `nl.pi.radio`.
- Dependencies: exact de Spring Boot-starternamen zoals in `backend/pom.xml`:
  `spring-boot-starter-webmvc`,
  `spring-boot-starter-security-oauth2-resource-server`, Lombok,
  `spring-boot-starter-webmvc-test` en
  `spring-boot-starter-security-test` voor tests, plus
  `springdoc-openapi-starter-webmvc-ui` versie `3.2.0`. Jackson wordt via
  Spring Boot aangeboden. Gebruik voor Lombok en het Java 27-testproces de
  Maven-configuratie uit `backend/pom.xml` als uitgangspunt.
- Geen database of persistence: de huidige status staat alleen in het geheugen.
- Speler: **mpv**, als extern proces aangestuurd via de JSON-IPC-socket
  (Unix domain socket via `java.nio.channels.SocketChannel` en
  `UnixDomainSocketAddress`). Er wordt geen mocp gebruikt.

## Architectuur

| Package | Klasse | Verantwoordelijkheid |
|---|---|---|
| `controllers` | `RadioController` | REST-endpoints, vertaling naar DTO's. |
| `services` | `RadioService` | Vraagt een station op, start/stopt afspelen en bepaalt de status. |
| `services` | `MpvPlayer` | Start en bewaakt het mpv-proces en verstuurt IPC-commando's. |
| `repositories` | `StationRepository` | Haalt een station op via de Radio Browser-API. |
| `config` | `RadioProperties`, `SecurityConfig` | Configuratie en beveiliging. |
| `models` | `RadioBrowserStation` | Record voor het JSON-responsemodel van Radio Browser. |
| `models` | `Station` | Eigen API-model met alle Radio Browser-velden; bevat geen mpv-status. |
| `models` | `RadioStatus` | Uitgaand statusobject met `state`, `station` en `title`. |

- Constructor-injectie; `StationRepository` kiest een van de ontdekte
  API-servers willekeurig, met een vaste keuze in tests.
- `RadioService` kent geen HTTP- of mpv-details; deze zitten in de controller
  respectievelijk `MpvPlayer`.
- Er is één speler per applicatie. Een nieuw play- of stopverzoek breekt een
  lopende afspeelpoging af; zie [Verwerkingsflow](#verwerkingsflow).

## Configuratie

`RadioProperties` is een record met prefix `radio`, in te stellen via
`application.properties` of environment variabelen:

| Property | Standaard | Betekenis |
|---|---|---|
| `radio.play-timeout` | `45s` | Totale tijdslimiet voor de verwerking van één geldig `play`-verzoek, inclusief opruimen. |
| `radio.browser.discovery-host` | `all.api.radio-browser.info` | DNS-hostnaam voor ontdekking van beschikbare Radio Browser-servers. |
| `radio.browser.user-agent` | `pi-radio/0.0.1` | User-Agent-header, door Radio Browser aangeraden. |
| `radio.browser.discovery-timeout` | `5s` | Maximale duur van één volledige serverontdekking, inclusief reverse DNS. |
| `radio.browser.request-timeout` | `5s` | Maximale duur van één HTTPS-aanvraag per server, inclusief verbinden en lezen. |
| `radio.mpv.executable` | `mpv` | Pad naar mpv. |
| `radio.mpv.socket-path` | `/tmp/mpv-radio.sock` | Pad van de IPC-socket. |
| `radio.mpv.audio-device` | leeg | Waarde voor `--audio-device`; leeg betekent mpv-standaard. |
| `radio.mpv.process-start-timeout` | `5s` | Maximale duur van het opstarten van mpv en wachten op een bereikbare IPC-socket. |
| `radio.mpv.start-timeout` | `5s` | Maximale duur per station vanaf het versturen van `loadfile`, inclusief wachten op IPC tijdens die poging. |
| `radio.mpv.ipc-timeout` | `2s` | Maximale wachttijd per IPC-commando buiten de laadpoging, bijvoorbeeld `stop` of `media-title`. |

Beveiliging gebruikt dezelfde instellingen als de backend:
`spring.security.oauth2.resourceserver.jwt.issuer-uri=https://login.thomasmichels.nl/realms/donna`
en `spring.security.oauth2.resourceserver.jwt.audiences=pi`.

## Radio Browser-API

```http
GET https://{server}/json/stations/search?order=random&limit=1&hidebroken=true
User-Agent: {user-agent}
```

Ontdek vóór de aanvraag de beschikbare servers via DNS-lookup van
`radio.browser.discovery-host`. Voer voor de gevonden IP-adressen reverse-DNS
lookups uit binnen de `discovery-timeout`. Sla adressen zonder reverse-DNS-naam
over, ontdubbel de hostnamen en probeer ze elk eenmaal in willekeurige volgorde
via HTTPS. Gebruik geen vast ingestelde fallbackserver zoals `de1`.

De API kiest met `order=random` een willekeurig station; de applicatie berekent
geen offset. Gebruik het eerste station uit de JSON-array. Probeer de volgende
server bij een netwerkfout, een `request-timeout`, een niet-succesvolle
HTTP-status, ongeldige JSON, een lege array of een station met ontbrekende,
lege of blanco `url_resolved`. Val niet terug op `url`. Pas een bruikbaar
station telt als afspeelpoging. Houd niet bij welke stations eerder in
hetzelfde verzoek zijn geprobeerd: een herhaling telt als gewone poging.
Als er geen servers beschikbaar zijn of geen server een bruikbaar station
levert, mislukt `play`. Leg alle velden van het Radio Browser-station vast,
ook als de API-cliënt ze nog niet gebruikt.

### Radio Browser-responsemodel

Radio Browser levert zelf geen officieel OpenAPI-contract voor deze API.

- Definieer `RadioBrowserStation` als een handgeschreven Java-record in
  `nl.pi.radio.models`; er is geen lokaal OpenAPI-contract of
  OpenAPI Generator-plugin voor de externe API nodig.
- Map alle hieronder vermelde responsevelden met Jackson `@JsonProperty`
  expliciet naar recordcomponenten in camelCase. Velden die ontbreken of door
  Radio Browser als `null` worden teruggegeven blijven nullable; behoud ook
  tijdstempels als strings.
- De Java-typen voor numerieke velden zijn `Integer` voor gehele waarden en
  `Double` voor geografische waarden; `has_extended_info` is `Boolean`.
- `Station` in de eigen API-response bevat dezelfde velden en waarden in
  camelCase, ook als de interface ze nog niet toont. Voeg daarnaast de
  mpv-programmatitel toe als `title` op het buitenste responseobject.
- `url_resolved` wordt intern doorgegeven als de stream-URL in de eigen API en
  aan mpv. `url` blijft ook als apart veld beschikbaar.
- `StationRepository` verzorgt serverontdekking en failover en gebruikt
  `RestClient` voor de HTTP-aanroep. De eigen REST-API wordt apart gedocumenteerd
  met springdoc.
- Definieer `Station` als handgeschreven Java-record in
  `nl.pi.radio.models`. Gebruik exact dezelfde recordcomponenten, Java-types
  en camelCase-namen als in `RadioBrowserStation`; radio-naamspecifieke velden
  worden dus niet verkort in het eigen API-model.
- Definieer `RadioStatus` als Java-record in `nl.pi.radio.models` met:
  `RadioState state`, `Station station` en `String title`. `RadioState` is een
  enum met `STOPPED`, `LOADING` en `PLAYING`. Records scheiden daarmee de
  externe Radio Browser-response van de eigen REST-API en staan daarnaast
  slechts in-memory gebruik toe zonder verplichte database.
- Map bij een stationkeuze `RadioBrowserStation` naar `Station`. Gebruik bij
  ontbrekende velden `null`; zet numerieke, geografische en booleanvelden niet
  onnodig om naar null-waardige of pseudo-lege waarden.

| Radio Browser-veld | Recordcomponent | Java-type |
|---|---|---|
| `changeuuid` | `changeUuid` | `String` |
| `stationuuid` | `stationUuid` | `String` |
| `serveruuid` | `serverUuid` | `String` |
| `name` | `name` | `String` |
| `url` | `url` | `String` |
| `url_resolved` | `urlResolved` | `String` |
| `homepage` | `homepage` | `String` |
| `favicon` | `favicon` | `String` |
| `tags` | `tags` | `String` |
| `country` | `country` | `String` |
| `countrycode` | `countryCode` | `String` |
| `iso_3166_2` | `iso31662` | `String` |
| `state` | `state` | `String` |
| `language` | `language` | `String` |
| `languagecodes` | `languageCodes` | `String` |
| `votes` | `votes` | `Integer` |
| `lastchangetime` | `lastChangeTime` | `String` |
| `lastchangetime_iso8601` | `lastChangeTimeIso8601` | `String` |
| `codec` | `codec` | `String` |
| `bitrate` | `bitrate` | `Integer` |
| `hls` | `hls` | `Integer` |
| `lastcheckok` | `lastCheckOk` | `Integer` |
| `lastchecktime` | `lastCheckTime` | `String` |
| `lastchecktime_iso8601` | `lastCheckTimeIso8601` | `String` |
| `lastcheckoktime` | `lastCheckOkTime` | `String` |
| `lastcheckoktime_iso8601` | `lastCheckOkTimeIso8601` | `String` |
| `lastlocalchecktime` | `lastLocalCheckTime` | `String` |
| `lastlocalchecktime_iso8601` | `lastLocalCheckTimeIso8601` | `String` |
| `clicktimestamp` | `clickTimestamp` | `String` |
| `clicktimestamp_iso8601` | `clickTimestampIso8601` | `String` |
| `clickcount` | `clickCount` | `Integer` |
| `clicktrend` | `clickTrend` | `Integer` |
| `ssl_error` | `sslError` | `Integer` |
| `geo_lat` | `geoLat` | `Double` |
| `geo_long` | `geoLong` | `Double` |
| `geo_distance` | `geoDistance` | `Double` |
| `has_extended_info` | `hasExtendedInfo` | `Boolean` |

## Speler (mpv)

- `MpvPlayer` start mpv bij het eerste afspeelverzoek als het proces nog niet
  draait (equivalent van `mocp -S`), met:
  `mpv --idle=yes --no-video --no-terminal --input-ipc-server=<socket-path> [--audio-device=<audio-device>]`.
- `MpvPlayer` wacht binnen `process-start-timeout` tot de socket bereikbaar is.
  Een al bestaand socketpad krijgt geen aparte afhandeling; als mpv niet
  bereikbaar wordt, geldt de normale opstartfout.
- Commando's en properties via IPC (één JSON-bericht per regel):

| Actie | IPC-bericht |
|---|---|
| Station laden | `{"command":["loadfile","<url>","replace"]}` |
| Stoppen | `{"command":["stop"]}` |
| Speelt het af? | `{"command":["get_property","core-idle"]}` → `false` betekent afspelen |
| Is de speler leeg? | `{"command":["get_property","idle-active"]}` |
| Programmatitel | `{"command":["get_property","media-title"]}` |

- Als `media-title` ontbreekt, `null` is of een lege of uitsluitend uit
  witruimte bestaande string bevat, wordt in `RadioStatus.title` `null`
  teruggegeven. Een normaal niet-leeg resultaat wordt zonder extra transformatie
  behouden. Bij `STOPPED` en `LOADING` wordt nooit een titel opgevraagd en blijft
  `title` `null`. IPC-fouten bij het ophalen van de titel krijgen geen aparte
  afhandeling.
- De deadline per station begint bij het versturen van `loadfile`. Zodra mpv
  dit bevestigt, controleert `MpvPlayer` meteen `core-idle` en daarna elke
  seconde, totdat `false` is ontvangen of de deadline is bereikt. Wachten op
  IPC telt mee; begin geen controle op of na de deadline.
- Speelt het station niet op tijd, stop de laadpoging en kies bij voldoende
  resterende tijd een ander willekeurig station. Probeer maximaal vijf
  stations. Een bezette geluidskaart wordt niet apart herkend en telt als een
  gewone mislukte afspeelpoging. Zodra een station speelt, worden geen verdere
  stations geprobeerd.
- Wacht bij `stop` op bevestiging van mpv. Blijft die uit, beëindig dan alleen
  het eigen mpv-proces en wacht begrensd op procesbeëindiging. Bij `play`
  beëindigt een niet-bevestigde `stop` het verzoek met een fout; probeer in
  datzelfde verzoek geen nieuw station. Een mislukte of afgebroken poging
  mag niet later alsnog afspelen.
- Als het mpv-proces onverwacht stopt, log dit en zet de status op `STOPPED`,
  met `station` en `title` op `null`. Herstart mpv niet automatisch en hervat
  het vorige station niet. Start mpv pas bij een nieuw afspeelverzoek; status
  opvragen of stoppen start geen nieuw proces.
- Bij het afsluiten van de applicatie wordt het mpv-proces beëindigd.

## REST-API

Alle endpoints staan onder `/api/radio` en vereisen een Keycloak bearer
access token. Swagger UI (`/api/swagger-ui.html`) en de OpenAPI-specificatie
(`/api/v3/api-docs`) zijn zonder login bereikbaar, net als in de backend.

### `POST /api/radio/play`

Stopt een eventueel lopend station, kiest en laadt een willekeurig station en
wacht standaard maximaal vijf seconden per station tot het speelt. Zo nodig
wordt een ander station gekozen, tot maximaal vijf stations binnen de totale
tijdslimiet van standaard 45 seconden. Alleen zodra een station speelt volgt
HTTP 200:

```json
{
  "state": "PLAYING",
  "station": {
    "name": "Radio 1",
    "countryCode": "NL",
    "languageCodes": "nl",
    "homepage": "https://www.nporadio1.nl",
    "url": "https://icecast.omroep.nl/radio1-bb-mp3"
  },
  "title": "NOS Journaal"
}
```

Dit is een verkort voorbeeld: `station` bevat alle velden uit de tabel onder
[Radio Browser-responsemodel](#radio-browser-responsemodel), ook als een veld
`null` is of nog niet door de interface wordt gebruikt.

### `POST /api/radio/stop`

Stopt het afspelen. HTTP 204 volgt als mpv `stop` bevestigt of als het eigen
mpv-proces niet meer draait. Stoppen terwijl niets speelt is geen fout.
Kan de applicatie het stoppen of het einde van het proces niet bevestigen,
dan volgt HTTP 500.

### `GET /api/radio/status`

Response HTTP 200 met dezelfde structuur als bij `play`. Bij `PLAYING`
wordt `title` bij iedere aanvraag opnieuw bij mpv opgevraagd, zodat een
gewijzigde programmatitel zichtbaar is. Het natuurlijke einde van een stream
terwijl mpv blijft draaien krijgt geen aparte afhandeling.

| `state` | Betekenis | `station` en `title` |
|---|---|---|
| `STOPPED` | Er speelt niets. | `null` |
| `LOADING` | Een play-verzoek loopt, er speelt nog niets. | `station` gevuld zodra een poging een station heeft, anders `null`; `title` `null` |
| `PLAYING` | Station speelt. | `station` gevuld; `title` bevat de actuele mpv-media-titel als mpv een niet-lege titel levert, anders `null` |

### Beveiliging

Een stateless OAuth 2.0 Resource Server, gelijk aan `backend/`: CSRF uit,
geen sessies. Ontbrekende, verlopen of ongeldige tokens geven HTTP 401
zonder dat er iets wordt afgespeeld of gestopt.

## Verwerkingsflow

Alle verzoeken worden synchroon verwerkt: de client krijgt pas een response
als de hieronder beschreven stappen klaar zijn. Er is geen streaming of
tussentijdse response.

### `POST /api/radio/play`

1. Spring Security valideert het bearer token. Bij een ongeldig of ontbrekend
   token volgt direct HTTP 401; er gebeurt verder niets.
2. `RadioController` roept `RadioService.play()` aan.
3. `RadioService` breekt een eventueel lopende afspeelpoging van een eerder
   play-verzoek af; dat eerdere verzoek krijgt HTTP 409 (zie
   [Gelijktijdige verzoeken](#gelijktijdige-verzoeken)).
4. De status wordt `LOADING`, zonder station. Als mpv al een station afspeelt
   of laadt, stopt `MpvPlayer` dit volgens de stopprocedure.
5. `MpvPlayer` start mpv als het proces niet draait en wacht tot de
   IPC-socket bereikbaar is.
6. Per poging (maximaal vijf):
   1. `StationRepository` ontdekt de servers via DNS, probeert ze in
      willekeurige volgorde en haalt één willekeurig station op.
   2. Het station wordt als huidig station vastgelegd (status `LOADING`) en
      gelogd in het formaat `naam | landcode languagecodes | homepage`.
   3. `MpvPlayer` stuurt `loadfile <url_resolved> replace` en start daarmee de
      deadline per station.
   4. `MpvPlayer` vraagt `core-idle` direct na bevestiging van `loadfile` en
      vervolgens elke seconde op, zolang er tijd over is.
   5. Speelt het station: ga naar stap 7. Zo niet: stop de laadpoging, log de
      mislukte poging en ga alleen bij voldoende tijd door naar de volgende.
7. Het station speelt: de status wordt `PLAYING`. `MpvPlayer` vraagt
   `media-title` op.
8. De controller geeft HTTP 200 terug met `state` `PLAYING`, het volledige
   `station` en `title`.

Het totale tijdsbudget loopt vanaf `RadioService.play()`. DNS, failover,
mpv-opstart, de afspeelpogingen en het opruimen vallen binnen dat budget.
Beperk wachttijden verder tot de resterende tijd. Reserveer vóór het laden van
een station tijd om het zo nodig te stoppen of het eigen mpv-proces te
beëindigen. Is de resterende tijd daarvoor nodig, start dan geen nieuw werk en
beëindig het verzoek met een time-out, ook als nog geen vijf stations zijn
geprobeerd.

Mislukt het verzoek, dan stopt `MpvPlayer` een eventuele laadpoging of
stream volgens de stopprocedure, wordt de status `STOPPED` en het huidige
station gewist, en volgt een foutresponse. Bij annulering door een opvolgend
verzoek gaat het opruimen over naar dat verzoek.

Mogelijke responses van `play`:

| Situatie | HTTP | Body | Status daarna |
|---|---|---|---|
| Een station speelt binnen een van de vijf pogingen | 200 | `state` `PLAYING`, volledig `station` en `title` | `PLAYING` |
| Vijf pogingen zonder afspelen | 500 | Problem Detail, `detail`: "Vijf stations geprobeerd, geen enkele speelt." | `STOPPED` |
| Totale tijdsbudget uitgeput, inclusief gereserveerde stoptijd | 500 | Problem Detail, `detail`: "Afspeelverzoek heeft de maximale wachttijd overschreden." | `STOPPED` |
| Afgebroken door een nieuw play- of stopverzoek | 409 | Problem Detail, `detail`: "Afspeelverzoek is afgebroken." | Bepaald door het nieuwe verzoek |
| Geen bruikbaar station via Radio Browser, mpv niet bereikbaar of `stop` niet bevestigd | 500 | Problem Detail zonder interne details | `STOPPED` |
| Ontbrekend of ongeldig token | 401 | Leeg | Ongewijzigd |

Foutresponses gebruiken het Problem Detail-formaat (RFC 9457,
`Content-Type: application/problem+json`) via
`spring.mvc.problemdetails.enabled=true`, met de velden `type`, `title`,
`status`, `detail` en `instance`. Een foutresponse bevat nooit een station of
titel. Voorbeeld na vijf mislukte pogingen:

```json
{
  "type": "about:blank",
  "title": "Internal Server Error",
  "status": 500,
  "detail": "Vijf stations geprobeerd, geen enkele speelt.",
  "instance": "/api/radio/play"
}
```

### `POST /api/radio/stop`

1. Tokenvalidatie zoals bij play.
2. Een lopende afspeelpoging wordt afgebroken; dat play-verzoek krijgt
   HTTP 409.
3. Als mpv draait, stuurt `MpvPlayer` `stop` en wacht op bevestiging. Bij
   bevestiging blijft mpv draaien. Zonder bevestiging beëindigt de applicatie
   alleen het eigen mpv-proces. Draait mpv niet, dan wordt het niet gestart.
4. Zodra `stop` of het einde van het proces is bevestigd, wordt de status
   `STOPPED`, wordt het huidige station gewist en volgt HTTP 204 zonder body.
   Als geen van beide kan worden bevestigd, volgt HTTP 500 met Problem Detail.

### `GET /api/radio/status`

1. Tokenvalidatie zoals bij play.
2. `RadioService` leest de in-memory status en het huidige station. Dit
   wacht niet op een lopende afspeelpoging.
3. Bij `PLAYING` vraagt `MpvPlayer` direct `media-title` op. Bij `STOPPED`
   en `LOADING` wordt mpv niet aangesproken.
4. Als het mpv-proces onverwacht gestopt is, wordt de status `STOPPED`.
5. HTTP 200 met `state`, `station` en `title` volgens de tabel onder
   [`GET /api/radio/status`](#get-apiradiostatus).

### Gelijktijdige verzoeken

| Lopend | Nieuw verzoek | Gevolg |
|---|---|---|
| play | play | Het lopende verzoek wordt afgebroken en krijgt HTTP 409; het nieuwe verzoek gaat verder vanaf stap 4. |
| play | stop | Het lopende verzoek wordt afgebroken en krijgt HTTP 409; het nieuwe verzoek volgt de stopprocedure. |
| play | status | Status geeft direct `LOADING` met het station van de huidige poging. |

Een afgebroken poging mag daarna geen mpv-commando's meer versturen en de
status niet meer wijzigen.

## Foutafhandeling

Conform de ontwikkelrichtlijnen wordt foutafhandeling beperkt gehouden.
Statuscodes en responsebodies staan bij de verwerkingsflows voor
[`play`](#post-apiradioplay-1) en [`stop`](#post-apiradiostop-1).

- Een play-verzoek dat wordt afgebroken door een nieuw play- of stopverzoek
  geeft HTTP 409 met een melding dat het verzoek is afgebroken.
- Fouten bij Radio Browser of mpv die het verzoek doen mislukken geven HTTP 500
  zonder interne details; de oorzaak wordt gelogd.
- Log mislukte pogingen. `play` geeft HTTP 500 met de bijbehorende melding
  wanneer vijf pogingen zijn mislukt of de totale wachttijd is verstreken.
- De gebruiker zorgt zelf dat de geluidskaart vrij is. De applicatie bedient
  of stopt MPD en andere audiosoftware niet en gebruikt geen dmix of PipeWire.

## Container en deployment

- `radio/Containerfile` volgt de opzet van `backend/Containerfile`:
  build-stage `maven:3-eclipse-temurin-27`, runtime-stage
  `eclipse-temurin:27-jre` met het pakket `mpv` (zonder aanbevolen pakketten),
  tijdzone Europe/Amsterdam en een niet-rootgebruiker.
- `radio/compose.yaml` is een eigen Compose-bestand, los van de root
  `compose.yaml` en zonder het netwerk `pi-app`:
  - service en container `pi-radio`, image `localhost/pi-radio`;
  - `devices: ["/dev/snd:/dev/snd"]` en `group_add: ["keep-groups"]` zodat de
    containergebruiker de geluidskaart via de groep `audio` mag gebruiken;
  - `extra_hosts: login.thomasmichels.nl:host-gateway` voor Keycloak;
  - poort `127.0.0.1:8082:8080`;
  - `restart: unless-stopped`.
- Starten vanuit de repositoryroot: `podman-compose -f radio/compose.yaml up -d --build`.

## Tests

- **Unittests (JUnit 6 + Mockito)** voor `RadioService`: volgorde stoppen/laden/wachten,
  statusbepaling voor alle drie de states, en stoppen zonder lopend station.
  Test ook afspelen bij de eerste en vijfde poging, wisselen na de
  stationdeadline, geen zesde poging, en stoppen met een fout na vijf mislukte
  pogingen of bij de totale tijdslimiet.
  Test het afbreken van een lopende poging door play en door stop: het
  afgebroken verzoek eindigt met een fout en wijzigt de status daarna niet.
- **`StationRepository`**: test DNS-ontdekking zonder live DNS, inclusief
  ontdubbelen en adressen zonder reverse-DNS-naam. Test met
  `MockRestServiceServer` de servervolgorde met een vaste randombron, failover
  bij onder meer een lege array en onbruikbare `url_resolved`, uitputting van
  de serverlijst, URL, queryparameters en User-Agent. Test met een
  Jackson-fixture dat de volledige set velden, inclusief nullwaarden en
  numerieke/booleanvelden, correct naar `RadioBrowserStation` en het eigen
  API-model wordt gemapt.
- **`MpvPlayer`**: met een nep-IPC-server op een tijdelijke Unix-socket de
  verstuurde JSON-berichten, de eerste poll direct na bevestiging en het
  verstrijken van de stationdeadline tijdens wachten op IPC. Test opstart-
  en IPC-time-outs en het beëindigen van alleen het eigen proces als `stop`
  niet wordt bevestigd. Test onverwacht procesverlies:
  status `STOPPED`, geen automatische herstart, en een nieuw proces pas bij
  het volgende afspeelverzoek. Test daarnaast `media-title` als niet-lege
  string, als `null`, als lege string en als string met alleen witruimte.
- **`RadioController`**: `@WebMvcTest` voor de JSON-structuur en HTTP-statussen,
  inclusief alle Radio Browser-velden in `station` en `title: null` als mpv geen
  titel beschikbaar heeft.
- **Beveiliging**: HTTP 401 zonder token; Swagger zonder token bereikbaar.
- Testcontainers is niet nodig: er is geen externe infrastructuur die in
  tests moet draaien. Echte audio-uitvoer wordt handmatig op de Pi gecontroleerd.
  Controleer daarbij dat een bezette geluidskaart geen aparte foutmelding
  oplevert en dat andere audiosoftware niet wordt gestopt.

## Acceptatiecriteria

| Controle | Normatieve verwijzing |
|---|---|
| `POST /api/radio/play` wacht standaard maximaal vijf seconden per station en probeert maximaal vijf stations binnen de totale limiet van standaard 45 seconden. Bij succes volgen alle stationvelden en de titel; na vijf mislukte pogingen of bij een time-out volgt een fout en blijft de speler gestopt. | [REST-API](#rest-api), [Speler (mpv)](#speler-mpv), [Verwerkingsflow](#verwerkingsflow) |
| Opnieuw `play` vervangt het lopende station zonder twee streams tegelijk. | [Speler (mpv)](#speler-mpv) |
| `play` of `stop` tijdens een lopend `play` breekt dat verzoek af met HTTP 409; `status` blijft direct antwoorden. | [Gelijktijdige verzoeken](#gelijktijdige-verzoeken) |
| `status` toont `STOPPED`, `LOADING` en `PLAYING` correct en een actuele titel. | [`GET /api/radio/status`](#get-apiradiostatus) |
| `stop` stopt het geluid, ook bij herhaald aanroepen. Als mpv `stop` niet bevestigt, wordt uitsluitend het eigen mpv-proces beëindigd voordat HTTP 204 volgt. | [`POST /api/radio/stop`](#post-apiradiostop-1) |
| Zonder geldig token geven alle endpoints HTTP 401. | [Beveiliging](#beveiliging) |
| De container speelt geluid af via `/dev/snd` zonder andere services uit deze repository. | [Container en deployment](#container-en-deployment) |

## Documentatie

- De API-documentatie staat primair in de gegenereerde OpenAPI-specificatie.
  Beschrijf endpoints, request- en responsevelden, statussen en foutresponses
  met springdoc-annotaties, zodat ze in Swagger UI zichtbaar zijn.
- `radio/README.md` bevat uitsluitend informatie die niet in de
  OpenAPI-specificatie staat. Wat al in OpenAPI is beschreven, wordt niet in
  de README herhaald; ook installatietips en functionele beschrijvingen horen
  alleen in de README als ze niet in OpenAPI staan.
- De README bestaat vooral uit installatie- en deploymenttips (bouwen, starten
  via Compose, geluidskaart, Keycloak, configuratie) en een korte functionele
  beschrijving van wat de applicatie doet. Verwijs voor endpoints, velden en
  foutresponses naar Swagger UI.
- Vermeld in de README dat `radio.sh` als referentie behouden blijft en niet
  door de applicatie wordt aangeroepen.
- Beschrijf alleen de huidige situatie: geen uitgebreide overwegingen over
  gemaakte keuzes en geen geschiedenis van het ontwikkelproces.
- Voeg een verwijzing naar `radio/README.md` toe aan de lijst
  **Handleidingen** in de root-`README.md`.
